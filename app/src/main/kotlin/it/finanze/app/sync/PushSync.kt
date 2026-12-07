package it.finanze.app.sync

import androidx.room.withTransaction
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CachedImageEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.ImageKind
import it.finanze.app.data.local.LOCAL_ACCOUNT_PREFIX
import it.finanze.app.data.local.LOCAL_TAG_PREFIX
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.local.OutboxEntity
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.PURGE_HISTORY
import it.finanze.app.data.local.PendingPictureEntity
import it.finanze.app.data.local.PictureStatus
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.remote.RemoteSource
import it.finanze.app.data.remote.RemoteWriter
import it.finanze.app.data.remote.applyServer
import it.finanze.app.data.remote.baseHash
import it.finanze.app.data.remote.contentHash
import it.finanze.app.data.remote.flatten
import it.finanze.app.data.remote.toCreateDto
import it.finanze.app.data.remote.toEntity
import it.finanze.app.data.remote.toModifyDto
import it.finanze.app.data.remote.toSnapshot
import it.finanze.app.domain.EzbIcons
import it.finanze.app.domain.pendingDeltas
import it.finanze.app.images.pendingIcon
import it.finanze.app.images.pendingIconPathOf
import it.finanze.ezb.EzbException
import it.finanze.ezb.dto.AccountCreateDto
import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.AccountModifyDto
import it.finanze.ezb.dto.CustomIconDto
import it.finanze.ezb.dto.PictureDto
import it.finanze.ezb.dto.TagDto
import it.finanze.ezb.dto.TemplateType
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * Fine di [PERSON_IN_USE_MESSAGE]: lo riconosce [isPersonInUse], anche nelle righe di prima, che iniziavano con il nome
 * della persona.
 */
private const val IN_USE_TAIL = ": eliminala di nuovo e scegli Elimina storico."

/**
 * Il motivo di una `delete_account` senza "Elimina storico" rifiutata dal server perché la persona ha ancora
 * transazioni (204013): di solito più vecchie della finestra del telefono, che quindi non le conosce. Segue l'etichetta
 * "Persona «nome»", quindi non ripete il nome.
 */
const val PERSON_IN_USE_MESSAGE =
    "ha movimenti sul server più vecchi di quelli sul telefono: eliminala di nuovo e scegli Elimina storico."

/**
 * Il motivo di una `delete_account` ferma perché un modello o una ricorrenza attiva del server usa la persona: il
 * server la rifiuterebbe (204013) anche senza storico. Non è il caso "Elimina storico" ([isPersonInUse] è falso).
 */
const val PERSON_IN_TEMPLATE_MESSAGE =
    "è usata da un modello o una ricorrenza in ezBookkeeping: toglila da lì e riprova."

/** Vero se [row] è una `delete_account` ferma per [PERSON_IN_USE_MESSAGE]: va rifatta con "Elimina storico". */
fun isPersonInUse(row: OutboxEntity): Boolean =
    row.op == OutboxOp.DELETE_ACCOUNT && row.status == OutboxStatus.FAILED && row.lastError?.endsWith(IN_USE_TAIL) == true

/**
 * Le immagini sul telefono (foto degli scontrini, icone personalizzate delle persone) e la sessione della 3a per
 * caricarle. Nei test è finta. La sessione serve solo per il caricamento: il collegamento usa il token API.
 */
interface PictureUploads {
    /** I byte dell'immagine in [path] dell'archivio immagini; null se non si legge (archivio chiuso, file mancante). */
    fun read(path: String): ByteArray?

    /** Toglie l'immagine dal telefono: è sul server e collegata. */
    fun delete(path: String)

    /** Scrive l'immagine [path] nell'archivio (l'icona caricata, al suo percorso definitivo); lancia se è chiuso. */
    fun write(path: String, bytes: ByteArray)

    /** Il token della sessione valida; null senza sessione. */
    fun sessionToken(): String?

    /** Il server ha rifiutato [token]. */
    fun sessionRejected(token: String)
}

/**
 * Porta sul server la coda di invio (design §6.3): prima le icone, poi i negozi nuovi, poi le persone nuove e
 * modificate, poi le creazioni, poi le foto degli scontrini, poi modifiche e cancellazioni, e dentro ogni gruppo in
 * ordine di id.
 * Ogni riga passa a `processing` con una scrittura propria prima della chiamata; l'esito si scrive
 * in una transazione del database, quindi un blocco a metà non lascia dati mezzi scritti.
 *
 * @param clock ora corrente in secondi Unix.
 * @param holdSeconds durata di "Annulla": una spesa più giovane non parte.
 * @param pictures immagini e sessione per caricare le foto degli scontrini e le icone; null = le immagini aspettano.
 */
class PushSync(
    private val db: FinanzeDatabase,
    private val read: RemoteSource,
    private val write: RemoteWriter,
    private val clock: () -> Long,
    private val holdSeconds: () -> Long,
    private val pictures: PictureUploads? = null,
) {

    /** Come prosegue il giro dopo una riga. */
    private sealed interface Step {
        data object Next : Step
        data class Stop(val state: SyncState) : Step
    }

    /** Stato di un solo giro di [push]. */
    private class Round {
        /** Errori scritti in questo giro: se ce ne sono, l'ultimo errore dell'invio resta. */
        var errors = false
    }

    /** Svuota la coda. Done(clock()) anche con righe failed; Offline / TokenInvalid fermano il giro. */
    suspend fun push(): SyncState = try {
        drain()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Rete di sicurezza: es. database chiuso dal blocco durante l'invio
        SyncState.Error("Invio interrotto (${e.javaClass.simpleName})")
    }

    private suspend fun drain(): SyncState {
        resumeInterrupted()
        val round = Round()
        for (row in db.outboxDao().active().sortedWith(compareBy({ opOrder(it.op) }, { it.id }))) {
            val step = when (row.op) {
                OutboxOp.UPLOAD_ICON -> pushIcon(row, round)
                OutboxOp.CREATE_TAG -> pushTag(row, round)
                OutboxOp.CREATE_ACCOUNT -> pushAccount(row, round)
                OutboxOp.UPDATE_ACCOUNT -> pushAccountUpdate(row, round)
                OutboxOp.CREATE_TRANSACTION -> pushTransaction(row, round)
                OutboxOp.UPLOAD_PICTURE -> pushPicture(row, round)
                OutboxOp.MODIFY_TRANSACTION, OutboxOp.DELETE_TRANSACTION -> pushChange(row, round)
                OutboxOp.DELETE_ACCOUNT -> pushAccountDelete(row, round)
                else -> Step.Next
            }
            if (step is Step.Stop) return step.state
        }
        // Una foto che aspetta la sessione non è un errore e non tiene vivo l'ultimo errore
        val waiting = db.outboxDao().active().any { it.op != OutboxOp.UPLOAD_PICTURE }
        if (!round.errors && !waiting) db.metadataDao().delete(MetaKeys.LAST_PUSH_ERROR)
        return SyncState.Done(clock())
    }

    /**
     * Prima le icone (le persone le usano), poi negozi e persone (le transazioni li usano), poi le creazioni, poi le
     * foto (vanno sulle creazioni), poi modifiche e cancellazioni, per ultime le persone da eliminare (aspettano
     * l'eliminazione dei loro movimenti).
     */
    private fun opOrder(op: String): Int = when (op) {
        OutboxOp.UPLOAD_ICON -> 0
        OutboxOp.CREATE_TAG -> 1
        OutboxOp.CREATE_ACCOUNT -> 2
        OutboxOp.UPDATE_ACCOUNT -> 3
        OutboxOp.CREATE_TRANSACTION -> 4
        OutboxOp.UPLOAD_PICTURE -> 5
        OutboxOp.DELETE_ACCOUNT -> 7
        else -> 6
    }

    /**
     * Le righe rimaste `processing` (app chiusa o bloccata a metà invio) tornano `pending`; le creazioni con
     * esito sconosciuto, da quando sono partite.
     */
    private suspend fun resumeInterrupted() {
        for (row in db.outboxDao().active().filter { it.status == OutboxStatus.PROCESSING }) {
            save(ambiguous(row).copy(status = OutboxStatus.PENDING))
        }
    }

    /**
     * Icona personalizzata di una persona (spec 3b.2 §5.4): si carica con la sessione prima della creazione o della
     * modifica della persona, che intanto aspettano ([waitsForIcon]). Come una foto non ferma mai il giro: senza
     * sessione, con la sessione rifiutata o senza rete la riga resta `pending` e non conta come tentativo. Caricata,
     * la persona prende l'id del server con `iconType` 1 e l'immagine passa al percorso delle icone personalizzate.
     * Un rifiuto del server, o [MAX_ICON_ATTEMPTS] altri errori, la tolgono dalla coda ([dropIcon]).
     */
    private suspend fun pushIcon(row: OutboxEntity, round: Round): Step {
        val path = row.clientSessionId
        val account = db.accountDao().byId(row.entityId)
        if (path == null || account == null) {
            // La persona non c'è più sul telefono: l'icona non serve
            db.outboxDao().delete(row.id)
            if (path != null) pictures?.let { deleteQuietly(it, path) }
            return Step.Next
        }
        val uploads = pictures ?: return Step.Next
        val token = uploads.sessionToken() ?: return Step.Next
        val sent = markProcessing(row) ?: return Step.Next
        // Archivio chiuso dal blocco o file mancante: un tentativo in meno
        val bytes = uploads.read(path) ?: return retryIcon(sent, account, path, uploads, "immagine illeggibile", round)
        val icon = try {
            // Lo stesso clientSessionId a ogni invio: un ritentativo non crea un doppione
            read.uploadCustomIcon(bytes, token, clientSessionId = path.substringAfterLast('/').removeSuffix(".png"))
        } catch (_: EzbException.Unauthorized) {
            uploads.sessionRejected(token)
            save(sent.copy(status = OutboxStatus.PENDING))
            return Step.Next
        } catch (_: EzbException.Network) {
            save(sent.copy(status = OutboxStatus.PENDING))
            return Step.Next
        } catch (e: EzbException.Api) {
            if (e.httpStatus >= 500) return retryIcon(sent, account, path, uploads, e.message.orEmpty(), round)
            return dropIcon(sent, account, path, uploads, reasonOf(e), round)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return retryIcon(sent, account, path, uploads, "invio interrotto (${e.javaClass.simpleName})", round)
        }
        try {
            linkIcon(sent, path, bytes, icon, uploads)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // L'icona è sul server: al giro dopo lo stesso clientSessionId la restituisce
            return interrupted(sent, e, mayHaveArrived = false)
        }
        return Step.Next
    }

    /** L'icona riprova al giro dopo; con [MAX_ICON_ATTEMPTS] errori si toglie dalla coda. */
    private suspend fun retryIcon(
        row: OutboxEntity,
        account: AccountEntity,
        path: String,
        uploads: PictureUploads,
        reason: String,
        round: Round,
    ): Step {
        val failures = row.transientFailures + 1
        if (failures >= MAX_ICON_ATTEMPTS) return dropIcon(row, account, path, uploads, reason, round)
        save(row.copy(status = OutboxStatus.PENDING, transientFailures = failures))
        return Step.Next
    }

    /**
     * L'icona non si caricherà: la riga di coda si toglie con l'immagine, e la persona, se indica ancora quest'icona,
     * torna all'icona predefinita, così la sua creazione o modifica parte. Il motivo resta come ultimo errore dell'invio.
     */
    private suspend fun dropIcon(
        row: OutboxEntity,
        account: AccountEntity,
        path: String,
        uploads: PictureUploads,
        reason: String,
        round: Round,
    ): Step {
        db.withTransaction {
            val current = db.accountDao().byId(account.id)
            if (current?.icon == pendingIcon(path)) db.accountDao().update(current.copy(icon = PERSON_ICON, iconType = 0))
            db.outboxDao().delete(row.id)
        }
        deleteQuietly(uploads, path)
        recordError("Persona «${account.name}»", "icona non caricata: $reason", round)
        return Step.Next
    }

    /**
     * L'icona è sul server: l'immagine passa al percorso delle icone personalizzate, con la sua riga nell'indice
     * (così il giro delle immagini la tiene); la persona prende l'id del server, se indica ancora quest'icona; la riga
     * di coda e l'immagine in attesa si tolgono.
     */
    private suspend fun linkIcon(row: OutboxEntity, path: String, bytes: ByteArray, icon: CustomIconDto, uploads: PictureUploads) {
        val target = EzbIcons.customIconPath(icon.id)
        // Senza la copia il giro delle immagini la scarica più avanti
        val copied = try {
            uploads.write(target, bytes)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        db.withTransaction {
            if (copied) db.cachedImageDao().upsert(CachedImageEntity(target, ImageKind.ICON, null, null, bytes.size.toLong(), clock()))
            val current = db.accountDao().byId(row.entityId)
            if (current?.icon == pendingIcon(path)) db.accountDao().update(current.copy(icon = icon.id, iconType = 1))
            db.outboxDao().delete(row.id)
        }
        deleteQuietly(uploads, path)
    }

    /** Vero se la persona [accountId] ha un'icona personalizzata in coda: la sua creazione o modifica la aspetta. */
    private suspend fun waitsForIcon(accountId: String): Boolean =
        db.outboxDao().byEntityOp(accountId, OutboxOp.UPLOAD_ICON)?.status in ACTIVE

    /** Icona e `iconType` da inviare per [account]: un'icona ancora in attesa non arriva mai al server. */
    private fun serverIcon(account: AccountEntity): Pair<String, Int> =
        if (pendingIconPathOf(account.icon) != null) PERSON_ICON to 0 else account.icon.ifEmpty { PERSON_ICON } to account.iconType

    private suspend fun pushTag(row: OutboxEntity, round: Round): Step {
        val tag = db.tagDao().byId(row.entityId) ?: return Step.Next
        val label = "Negozio «${tag.name}»"
        val sent = markProcessing(row) ?: return Step.Next
        val remote = try {
            val sameName = read.tags().filter { sameTagName(it.name, tag.name) }
            val sameGroup = sameName.firstOrNull { it.groupId == tag.groupId }
            when {
                sameGroup != null -> sameGroup
                sameName.isNotEmpty() -> {
                    fail(sent, label, "Esiste già un'etichetta «${tag.name}» in un altro gruppo", round)
                    return Step.Next
                }
                else -> write.addTag(tag.name, tag.groupId)
            }
        } catch (e: EzbException) {
            return outcome(sent, label, e, round)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = e is IOException)
        }
        try {
            linkTag(sent, tag, remote)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = true)
        }
        return Step.Next
    }

    /**
     * Persona nuova (spec 3b.1 §5.4, 3b.2 §6): conto Credito con icona, colore e saldo iniziale del telefono. Il saldo è
     * già con il segno del server e vale dal 2000-01-01 ([INITIAL_BALANCE_TIME]: `balanceTime` serve solo con un
     * saldo diverso da 0). Lo stesso `clientSessionId` a ogni invio evita un doppione; con l'esito sconosciuto da più
     * di [AMBIGUITY_WINDOW] secondi si cerca prima un conto Credito con lo stesso nome.
     */
    private suspend fun pushAccount(row: OutboxEntity, round: Round): Step {
        val account = db.accountDao().byId(row.entityId) ?: return Step.Next
        if (waitsForIcon(account.id)) return Step.Next
        val label = "Persona «${account.name}»"
        val (icon, iconType) = serverIcon(account)
        val sent = markProcessing(row) ?: return Step.Next
        var searching = pastWindow(sent)
        val remote = try {
            val found = if (searching) {
                read.accounts().firstOrNull { it.category == PERSON_CATEGORY && sameTagName(it.name, account.name) }
            } else {
                null
            }
            searching = false
            found ?: write.addAccount(
                AccountCreateDto(
                    name = account.name, category = PERSON_CATEGORY, icon = icon,
                    iconType = iconType, color = account.color.ifEmpty { PERSON_COLOR }, currency = account.currency,
                    balance = account.balanceCents.toString(),
                    balanceTime = if (account.balanceCents != 0L) INITIAL_BALANCE_TIME else 0,
                    clientSessionId = sent.clientSessionId ?: sent.entityId,
                ),
            )
        } catch (e: EzbException) {
            return outcome(sent, label, e, round, searching)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = e is IOException)
        }
        try {
            linkAccount(sent, account, remote)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = true)
        }
        return Step.Next
    }

    /**
     * Modifica di una persona già sul server (spec 3b.2 §5.5): rilegge il conto per rimandare commento e visibilità,
     * che il telefono non cambia (`hidden` è obbligatorio), e invia nome, icona e colore del telefono. Si può
     * ripetere senza danni, quindi non resta mai con esito sconosciuto.
     */
    private suspend fun pushAccountUpdate(row: OutboxEntity, round: Round): Step {
        val account = db.accountDao().byId(row.entityId)
        if (account == null) {
            // La persona non c'è più sul telefono: niente da modificare
            db.outboxDao().delete(row.id)
            return Step.Next
        }
        if (waitsForIcon(account.id)) return Step.Next
        val label = "Persona «${account.name}»"
        val (icon, iconType) = serverIcon(account)
        val sent = markProcessing(row) ?: return Step.Next
        try {
            val server = read.account(account.id)
            write.modifyAccount(
                AccountModifyDto(
                    id = account.id, name = account.name, category = PERSON_CATEGORY,
                    icon = icon, iconType = iconType,
                    color = account.color.ifEmpty { PERSON_COLOR }, comment = server.comment, hidden = server.hidden,
                ),
            )
        } catch (e: EzbException) {
            // Nulla da aggiornare: il server ha già questi valori
            if ((e as? EzbException.Api)?.isNothingWillBeUpdated != true) return outcome(sent, label, e, round)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = false)
        }
        try {
            confirmAccountUpdate(sent, account)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = false)
        }
        return Step.Next
    }

    /**
     * Eliminazione di una persona già sul server (ritocchi dei Debiti). Aspetta che le eliminazioni dei suoi movimenti
     * in coda siano finite. Se un modello o una ricorrenza attiva del server usa la persona ([usedByTemplate]) la riga
     * si ferma con [PERSON_IN_TEMPLATE_MESSAGE] prima di eliminare qualsiasi cosa: il server rifiuterebbe comunque il
     * conto. Con [PURGE_HISTORY] elimina prima sul server ogni transazione della persona tranne le correzioni di saldo,
     * anche quelle che il telefono non ha (solo quelle che usano davvero il conto: un elenco senza filtro non deve
     * svuotare il registro); poi elimina il conto. "Non trovata" vale come fatto
     * (una gamba di un trasferimento già eliminata con l'altra, un conto già eliminato), quindi si può ripetere e non
     * resta mai con esito sconosciuto. Fatto, la persona sparisce dal telefono ([removeAccount]). Senza pulizia, un
     * conto ancora usato sul server (204013) ferma la riga con [PERSON_IN_USE_MESSAGE]: va rifatta con "Elimina storico".
     */
    private suspend fun pushAccountDelete(row: OutboxEntity, round: Round): Step {
        val account = db.accountDao().byId(row.entityId)
        if (account == null) {
            // Il download l'ha già tolta: il server non ce l'ha più
            db.withTransaction { removeAccount(row.entityId) }
            return Step.Next
        }
        if (waitsForMovementDeletes(account.id)) return Step.Next
        val label = "Persona «${account.name}»"
        val sent = markProcessing(row) ?: return Step.Next
        val purge = sent.clientSessionId == PURGE_HISTORY
        try {
            if (usedByTemplate(account.id)) {
                fail(sent, label, PERSON_IN_TEMPLATE_MESSAGE, round)
                return Step.Next
            }
            if (purge) {
                val history = read.transactionsOfAccount(account.id).filter {
                    it.type != TxType.MODIFY_BALANCE &&
                        (it.sourceAccountId == account.id || it.destinationAccountId == account.id)
                }
                for (tx in history) {
                    try {
                        write.deleteTransaction(tx.id)
                    } catch (e: EzbException.Api) {
                        if (!e.isNotFound && e.errorCode != ACCOUNT_NOT_FOUND) throw e
                    }
                }
            }
            try {
                write.deleteAccount(account.id)
            } catch (e: EzbException.Api) {
                if (e.errorCode != ACCOUNT_NOT_FOUND) throw e
            }
        } catch (e: EzbException) {
            if (!purge && (e as? EzbException.Api)?.errorCode == ACCOUNT_IN_USE) {
                fail(sent, label, PERSON_IN_USE_MESSAGE, round)
                return Step.Next
            }
            return outcome(sent, label, e, round)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = false)
        }
        try {
            db.withTransaction { removeAccount(account.id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = false)
        }
        return Step.Next
    }

    /**
     * Vero se un modello, o una ricorrenza attiva, del server usa il conto [accountId]: `DeleteAccount` v2.2.0 lo
     * rifiuta con 204013 come un conto con transazioni (services/accounts.go). Si legge dal server e non dalla copia sul
     * telefono, che si aggiorna solo con il download e non sa di un modello creato dopo.
     */
    private suspend fun usedByTemplate(accountId: String): Boolean =
        (read.templates(TemplateType.NORMAL) + read.templates(TemplateType.SCHEDULE)).any {
            (it.sourceAccountId == accountId || it.destinationAccountId == accountId) &&
                (it.templateType == TemplateType.NORMAL || it.scheduledStatus !in INACTIVE_SCHEDULES)
        }

    /** Vero se un movimento della persona [accountId] ha la sua eliminazione ancora in coda o in invio. */
    private suspend fun waitsForMovementDeletes(accountId: String): Boolean =
        db.transactionDao().withAccount(accountId).any { tx ->
            val out = db.outboxDao().byEntity(tx.localId)
            out?.op == OutboxOp.DELETE_TRANSACTION && out.status in ACTIVE
        }

    /**
     * La persona [accountId] non è più sul server: il conto sparisce dal telefono con le transazioni che lo usano ancora
     * (correzioni di saldo, movimenti in conflitto) e con tutte le loro righe di coda, compresa la `delete_account`.
     */
    private suspend fun removeAccount(accountId: String) {
        for (tx in db.transactionDao().withAccount(accountId)) {
            db.transactionDao().deleteByLocalId(tx.localId)
            db.transactionDao().deleteOutboxOf(tx.localId)
        }
        db.transactionDao().deleteOutboxOf(accountId)
        db.accountDao().delete(accountId)
    }

    private suspend fun pushTransaction(row: OutboxEntity, round: Round): Step {
        // Riga chiusa più indietro in questo giro (es. negozio rifiutato) o tolta nel frattempo
        val current = db.outboxDao().byEntity(row.entityId)
        if (current?.id != row.id || current.status !in ACTIVE) return Step.Next
        val queued = db.transactionDao().byLocalId(row.entityId) ?: return Step.Next
        // "Annulla" ancora aperto: se partisse, annullarla non la toglierebbe dal server
        // createdAt è troncato al secondo: si aspetta un secondo in più, mai meno della conferma
        val hold = holdSeconds()
        if (hold > 0 && clock() - row.createdAt < hold + 1) return Step.Next
        if (waitsForPlaces(current, queued, round) || waitsForPeople(current, queued, round)) return Step.Next
        val sent = markProcessing(row) ?: return Step.Next
        // Si invia la riga com'è ora: [waitsForPeople] può aver riscritto l'id di una persona
        val tx = db.transactionDao().byLocalId(row.entityId) ?: return Step.Next
        // Esito sconosciuto da troppo: l'anti-duplicato del server potrebbe averla dimenticata
        var searching = pastWindow(sent)
        val dto = try {
            val found = if (searching) candidates(tx) else emptyList()
            searching = false
            when (found.size) {
                0 -> write.addTransaction(tx.toCreateDto(sent.clientSessionId ?: sent.entityId))
                1 -> found.single()
                else -> null
            }
        } catch (e: EzbException) {
            return outcome(sent, "Spesa", e, round, searching)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = e is IOException)
        }
        if (dto == null) {
            save(sent.copy(status = OutboxStatus.NEEDS_REVIEW, lastError = MAYBE_SENT))
            recordError("Spesa", MAYBE_SENT, round)
            return Step.Next
        }
        try {
            link(sent, tx, dto)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = true)
        }
        return Step.Next
    }

    /**
     * Vero se la spesa usa un negozio non ancora sul server: aspetta senza contare come errore, oppure,
     * se il negozio è stato rifiutato, la sua riga di coda [row] diventa `failed`.
     */
    private suspend fun waitsForPlaces(row: OutboxEntity, tx: TransactionEntity, round: Round): Boolean {
        val tagId = tx.tagIds.split(",").firstOrNull { it.startsWith(LOCAL_TAG_PREFIX) } ?: return false
        val tagRow = db.outboxDao().byEntity(tagId)
        if (tagRow?.status == OutboxStatus.FAILED) {
            val name = db.tagDao().byId(tagId)?.name.orEmpty()
            fail(row, "Spesa", placeRejected(name, tagRow.lastError.orEmpty()), round)
        }
        return true
    }

    /**
     * Vero se la transazione usa una persona non ancora sul server: aspetta senza contare come errore, oppure,
     * se la persona è stata rifiutata, la sua riga di coda [row] diventa `failed`. Un id locale di una persona che
     * l'invio ha già creato (rimasto in una schermata aperta) si riscrive con quello del server
     * ([MetaKeys.accountLink]) e la transazione parte; senza creazione in coda né collegamento la persona non c'è più,
     * e [row] diventa `failed` con il motivo invece di aspettare per sempre.
     */
    private suspend fun waitsForPeople(row: OutboxEntity, tx: TransactionEntity, round: Round): Boolean {
        var linked = tx
        for (accountId in listOfNotNull(tx.sourceAccountId, tx.destinationAccountId).filter { it.startsWith(LOCAL_ACCOUNT_PREFIX) }) {
            val accountRow = db.outboxDao().byEntityOp(accountId, OutboxOp.CREATE_ACCOUNT)
            if (accountRow?.status == OutboxStatus.FAILED) {
                val name = db.accountDao().byId(accountId)?.name.orEmpty()
                fail(row, "Spesa", personRejected(name, accountRow.lastError.orEmpty()), round)
                return true
            }
            if (accountRow != null) return true
            val remoteId = db.metadataDao().get(MetaKeys.accountLink(accountId))
            if (remoteId == null) {
                fail(row, "Spesa", PERSON_MISSING, round)
                return true
            }
            linked = linked.copy(
                sourceAccountId = if (linked.sourceAccountId == accountId) remoteId else linked.sourceAccountId,
                destinationAccountId = if (linked.destinationAccountId == accountId) remoteId else linked.destinationAccountId,
            )
        }
        if (linked != tx) db.transactionDao().save(linked)
        return false
    }

    /**
     * Foto di uno scontrino (spec 3b.1 §7.3): dopo l'invio della transazione di destinazione si carica con la
     * sessione e si collega con una modifica che rimanda la transazione del server con la foto in più.
     * Non ferma mai il giro e non è mai un errore dell'invio: senza sessione, senza rete o con la transazione
     * non ancora sul server (o con una modifica del telefono in attesa) la riga resta `pending` e riprova al giro
     * dopo, al massimo [MAX_PICTURE_ATTEMPTS] volte. Un rifiuto del server la chiude: la foto resta solo sul telefono.
     * Fa eccezione il token API rifiutato durante il collegamento: ferma il giro come per le altre righe.
     */
    private suspend fun pushPicture(row: OutboxEntity, round: Round): Step {
        val pic = db.receiptDao().picture(row.entityId)
        if (pic == null || pic.status != PictureStatus.PENDING) {
            db.outboxDao().delete(row.id)
            return Step.Next
        }
        val target = db.transactionDao().byLocalId(pic.targetLocalId)
        if (target == null) {
            closePicture(row, pic, PictureStatus.FAILED)
            return Step.Next
        }
        val remoteId = target.remoteId
        if (remoteId == null || target.syncStatus != SyncStatus.SYNCED || target.localChange != null) return Step.Next
        val uploads = pictures ?: return Step.Next
        val token = uploads.sessionToken() ?: return Step.Next
        val sent = markProcessing(row) ?: return Step.Next
        val tried = pic.copy(attempts = pic.attempts + 1)
        val pictureId = tried.pictureId ?: when (val up = upload(tried, uploads, token)) {
            is Upload.Done -> up.pictureId
            is Upload.Retry -> return retryPicture(sent, tried)
            is Upload.Closed -> return closePicture(sent, tried, up.status)
        }
        val uploaded = tried.copy(pictureId = pictureId)
        try {
            // L'id resta anche se il collegamento fallisce: al giro dopo non si ricarica
            db.receiptDao().updatePicture(uploaded)
            val server = read.transaction(remoteId) ?: return closePicture(sent, uploaded, PictureStatus.FAILED)
            val linked = if (server.pictures.any { it.pictureId == pictureId }) {
                server
            } else {
                server.copy(pictures = server.pictures + PictureDto(pictureId)).also { withPicture ->
                    try {
                        write.modifyTransaction(withPicture.toEntity(target.localId, clock()).toModifyDto())
                    } catch (e: EzbException.Api) {
                        if (!e.isNothingWillBeUpdated) throw e
                    }
                }
            }
            linkPicture(sent, uploaded, target.localId, linked)
            deleteQuietly(uploads, pic.path)
        } catch (e: EzbException.Unauthorized) {
            // Lettura e modifica usano il token API: rifiutato, vale per tutto l'invio
            return outcome(sent, "Foto", e, round)
        } catch (e: EzbException.Api) {
            if (e.httpStatus >= 500) return retryPicture(sent, uploaded)
            return closePicture(sent, uploaded, PictureStatus.FAILED)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return retryPicture(sent, uploaded)
        }
        return Step.Next
    }

    private sealed interface Upload {
        data class Done(val pictureId: String) : Upload
        data object Retry : Upload
        data class Closed(val status: String) : Upload
    }

    /** Carica la foto con la sessione; un rifiuto della sessione la segnala e si riprova più avanti. */
    private suspend fun upload(pic: PendingPictureEntity, uploads: PictureUploads, token: String): Upload {
        val ext = pic.path.substringAfterLast('.', "").lowercase()
        val mime = PICTURE_TYPES[ext] ?: return Upload.Closed(PictureStatus.FAILED)
        val bytes = uploads.read(pic.path) ?: return Upload.Closed(PictureStatus.FAILED)
        return try {
            Upload.Done(read.uploadPicture(bytes, "${pic.groupId}.$ext", mime, token, clientSessionId = pic.groupId).pictureId)
        } catch (_: EzbException.Unauthorized) {
            uploads.sessionRejected(token)
            Upload.Retry
        } catch (e: EzbException.Api) {
            when {
                e.httpStatus >= 500 -> Upload.Retry
                // Rotta assente: il server ha le foto spente
                e.httpStatus == 404 -> Upload.Closed(PictureStatus.UNSUPPORTED)
                else -> Upload.Closed(PictureStatus.FAILED)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Upload.Retry
        }
    }

    /** La foto riprova al giro dopo, con la riga di coda di nuovo `pending`; dopo troppi tentativi si chiude. */
    private suspend fun retryPicture(row: OutboxEntity, pic: PendingPictureEntity): Step {
        if (pic.attempts >= MAX_PICTURE_ATTEMPTS) return closePicture(row, pic, PictureStatus.FAILED)
        db.withTransaction {
            db.receiptDao().updatePicture(pic)
            save(row.copy(status = OutboxStatus.PENDING))
        }
        return Step.Next
    }

    /** La foto non si caricherà più: resta sul telefono con [status], la riga di coda si toglie. */
    private suspend fun closePicture(row: OutboxEntity, pic: PendingPictureEntity, status: String): Step {
        db.withTransaction {
            db.receiptDao().updatePicture(pic.copy(status = status))
            db.outboxDao().delete(row.id)
        }
        return Step.Next
    }

    /**
     * La foto è collegata: la transazione prende la versione del server con la foto (e la sua impronta, così il
     * download non vede un conflitto), la foto diventa `linked` e la riga di coda si toglie.
     */
    private suspend fun linkPicture(row: OutboxEntity, pic: PendingPictureEntity, localId: String, server: TransactionDto) =
        db.withTransaction {
            db.transactionDao().byLocalId(localId)?.let { db.transactionDao().save(it.applyServer(server)) }
            db.receiptDao().updatePicture(pic.copy(status = PictureStatus.LINKED))
            db.outboxDao().delete(row.id)
        }

    private fun deleteQuietly(uploads: PictureUploads, path: String) {
        try {
            uploads.delete(path)
        } catch (_: Exception) {
            // Il file in più non fa danni: la foto è già sul server
        }
    }

    /**
     * Modifica o cancellazione di una transazione già sul server (§6.3). Prima rilegge la transazione:
     * se nel frattempo è cambiata sul server non invia nulla e segna un conflitto; se ha già l'impronta della
     * riga locale, la modifica è già arrivata (es. ritentativo dopo un timeout) e non si rimanda.
     */
    private suspend fun pushChange(row: OutboxEntity, round: Round): Step {
        val current = db.outboxDao().byEntity(row.entityId)
        if (current?.id != row.id || current.status !in ACTIVE) return Step.Next
        val deleting = row.op == OutboxOp.DELETE_TRANSACTION
        val label = if (deleting) "Eliminazione" else "Modifica"
        val before = db.transactionDao().byLocalId(row.entityId) ?: return Step.Next
        if (!deleting && (waitsForPlaces(current, before, round) || waitsForPeople(current, before, round))) return Step.Next
        val sent = markProcessing(row) ?: return Step.Next
        // Con la riga processing il telefono non la cambia più: si legge la versione da inviare
        val tx = db.transactionDao().byLocalId(row.entityId) ?: return Step.Next
        val remoteId = tx.remoteId
        if (remoteId == null) {
            fail(sent, label, "Transazione senza id sul server", round)
            return Step.Next
        }
        val server = try {
            read.transaction(remoteId)
        } catch (e: EzbException) {
            return outcome(sent, label, e, round)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = false)
        }
        val serverHash = server?.baseHash()
        val arrived = serverHash != null && serverHash == tx.contentHash()
        try {
            when {
                server == null && deleting -> removeDeleted(sent, tx)
                server == null -> conflict(sent, tx, null)
                arrived && !deleting -> confirmModify(sent, tx)
                !arrived && tx.baseHash != null && serverHash != tx.baseHash -> conflict(sent, tx, server)
                else -> return sendChange(sent, tx, server, label, round)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = false)
        }
        return Step.Next
    }

    /** Invia la modifica o la cancellazione, dopo il controllo di [pushChange]. */
    private suspend fun sendChange(
        sent: OutboxEntity,
        tx: TransactionEntity,
        server: TransactionDto,
        label: String,
        round: Round,
    ): Step {
        val deleting = sent.op == OutboxOp.DELETE_TRANSACTION
        try {
            if (deleting) write.deleteTransaction(server.id) else write.modifyTransaction(tx.toModifyDto())
        } catch (e: EzbException) {
            val api = e as? EzbException.Api
            // Nulla da aggiornare: il server ha già questa versione. Già cancellata: la cancellazione è fatta.
            val done = api != null && (if (deleting) api.isNotFound else api.isNothingWillBeUpdated)
            if (!done) return outcome(sent, label, e, round)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = e is IOException)
        }
        try {
            if (deleting) removeDeleted(sent, tx) else confirmModify(sent, tx)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = true)
        }
        return Step.Next
    }

    /** Vero se l'esito è sconosciuto da più di [AMBIGUITY_WINDOW] secondi. */
    private fun pastWindow(row: OutboxEntity): Boolean =
        row.ambiguousSince?.let { clock() - it > AMBIGUITY_WINDOW } == true

    /**
     * Spese del server, vicine per orario, che potrebbero essere questa già arrivata.
     * Una spesa il cui remoteId è già in una riga locale appartiene a un'altra spesa, anche se identica
     * e creata dopo l'esito sconosciuto: il pull collega da sé le copie delle spese con esito sconosciuto
     * (TransactionDao.unsentWithoutRemote), quindi una copia di questa non resta mai come riga a parte.
     */
    private suspend fun candidates(tx: TransactionEntity): List<TransactionDto> =
        read.transactionsBetween(tx.time - SEARCH_MARGIN, tx.time + SEARCH_MARGIN).filter { dto ->
            tx.matches(dto) && db.transactionDao().byRemoteId(dto.id) == null
        }

    /**
     * Segna la riga `processing` (e la spesa, se è una create_transaction) prima della chiamata.
     * Null se nel frattempo la riga è sparita o non è più da inviare.
     */
    private suspend fun markProcessing(row: OutboxEntity): OutboxEntity? = db.withTransaction {
        // Per id: una persona ha due righe quando aspetta la sua icona
        val current = db.outboxDao().byId(row.id)
        if (current == null || current.status !in ACTIVE) return@withTransaction null
        val updated = current.copy(status = OutboxStatus.PROCESSING, attempts = current.attempts + 1, updatedAt = clock())
        save(updated)
        updated
    }

    /**
     * La persona ha un conto sul server: il suo id sostituisce quello locale ovunque e la riga di coda si toglie.
     * Se durante l'invio il telefono l'ha cambiata ([account] è la versione inviata), i valori nuovi restano e partono
     * come modifica.
     */
    private suspend fun linkAccount(row: OutboxEntity, account: AccountEntity, remote: AccountDto) = db.withTransaction {
        val current = db.accountDao().byId(account.id)
        val linked = db.accountDao().byId(remote.id) ?: remote.flatten().first().also { db.accountDao().insertLocal(it) }
        if (current != null && !current.sameLook(account)) {
            db.accountDao().update(linked.copy(name = current.name, icon = current.icon, iconType = current.iconType, color = current.color))
            val now = clock()
            db.outboxDao().insert(
                OutboxEntity(op = OutboxOp.UPDATE_ACCOUNT, entityId = remote.id, status = OutboxStatus.PENDING, createdAt = now, updatedAt = now),
            )
        }
        // Un'icona scelta mentre la creazione viaggiava segue la persona sul suo id del server
        for (icon in db.outboxDao().active().filter { it.op == OutboxOp.UPLOAD_ICON && it.entityId == account.id }) {
            db.outboxDao().update(icon.copy(entityId = remote.id))
        }
        db.accountDao().delete(account.id)
        // Chi ha ancora in mano l'id locale (la pagina della persona aperta) trova quello nuovo
        db.metadataDao().put(MetaKeys.accountLink(account.id), remote.id)
        for (tx in db.transactionDao().withAccount(account.id)) {
            db.transactionDao().save(
                tx.copy(
                    sourceAccountId = if (tx.sourceAccountId == account.id) remote.id else tx.sourceAccountId,
                    destinationAccountId = if (tx.destinationAccountId == account.id) remote.id else tx.destinationAccountId,
                ),
            )
        }
        db.outboxDao().delete(row.id)
    }

    /**
     * La modifica della persona è sul server: la riga di coda si toglie, oppure torna `pending` se nel frattempo il
     * telefono ha cambiato di nuovo la persona ([sent] è la versione inviata).
     */
    private suspend fun confirmAccountUpdate(row: OutboxEntity, sent: AccountEntity) = db.withTransaction {
        val current = db.accountDao().byId(sent.id)
        if (current != null && !current.sameLook(sent)) {
            db.outboxDao().update(row.copy(status = OutboxStatus.PENDING, transientFailures = 0, updatedAt = clock()))
        } else {
            db.outboxDao().delete(row.id)
        }
    }

    /** Stessi nome, icona e colore: quello che il telefono cambia di una persona. */
    private fun AccountEntity.sameLook(other: AccountEntity) =
        name == other.name && icon == other.icon && iconType == other.iconType && color == other.color

    /** Il negozio ha un id sul server: lo sostituisce a quello locale ovunque e toglie la riga di coda. */
    private suspend fun linkTag(row: OutboxEntity, tag: TagEntity, remote: TagDto) = db.withTransaction {
        if (db.tagDao().byId(remote.id) == null) db.tagDao().insertLocal(remote.toEntity())
        db.tagDao().delete(tag.id)
        for (tx in db.transactionDao().withTag(tag.id)) {
            val ids = tx.tagIds.split(",").map { if (it == tag.id) remote.id else it }.distinct().sorted()
            db.transactionDao().save(tx.copy(tagIds = ids.joinToString(",")))
        }
        db.outboxDao().delete(row.id)
    }

    /**
     * La spesa è sul server: scrive remoteId, `synced` e l'impronta, e toglie la riga di coda.
     * Una copia `synced` con lo stesso remoteId viene tolta. Solo difensivo: dopo una ricerca non succede
     * (le candidate non hanno righe locali), e il pull, sempre sotto lo stesso Mutex dell'invio, collega
     * da sé le spese già partite o con esito sconosciuto invece di scaricarne una copia.
     */
    private suspend fun link(row: OutboxEntity, tx: TransactionEntity, dto: TransactionDto) = db.withTransaction {
        settle(tx)
        db.transactionDao().deleteSyncedByRemoteIds(listOf(dto.id))
        db.transactionDao().save(tx.copy(remoteId = dto.id, syncStatus = SyncStatus.SYNCED, baseHash = dto.baseHash()))
        db.outboxDao().delete(row.id)
    }

    /**
     * La modifica è sul server: la riga diventa `synced` e la riga di coda si toglie.
     * L'impronta è quella della riga inviata: il server salva esattamente quello che riceve (foto, posizione
     * e tag compresi), mentre la risposta di modify.json potrebbe non avere le foto.
     */
    private suspend fun confirmModify(row: OutboxEntity, tx: TransactionEntity) = db.withTransaction {
        settle(tx)
        db.transactionDao().save(
            tx.copy(
                syncStatus = SyncStatus.SYNCED, baseHash = tx.contentHash(), localChange = null,
                serverSnapshot = null, serverDeleted = false,
            ),
        )
        db.outboxDao().delete(row.id)
    }

    /** La transazione non è più sul server: si toglie dal telefono con la sua riga di coda. */
    private suspend fun removeDeleted(row: OutboxEntity, tx: TransactionEntity) = db.withTransaction {
        settle(tx)
        db.transactionDao().deleteByLocalId(tx.localId)
        db.outboxDao().delete(row.id)
    }

    /**
     * Il server ha confermato [tx] (creazione, modifica o eliminazione): il suo effetto passa dal calcolo del saldo
     * mostrato ([pendingDeltas]) al saldo salvato del conto, nella stessa transazione del database che toglie la riga
     * dalla coda. Così il saldo mostrato non cambia e il pull successivo, che riscrive i saldi del server, non conta
     * il movimento due volte (spec 3b.2 §6.1). Va chiamata con la riga com'era in coda, prima di cambiarla.
     */
    private suspend fun settle(tx: TransactionEntity) {
        for ((accountId, delta) in pendingDeltas(listOf(tx))) db.accountDao().addToBalance(accountId, delta)
    }

    /**
     * Conflitto con il server: la riga di coda resta ferma (`conflict`) e la transazione tiene la versione
     * del server vista ora ([server]; null se il server l'ha cancellata). Non è un errore dell'invio.
     */
    private suspend fun conflict(row: OutboxEntity, tx: TransactionEntity, server: TransactionDto?) = db.withTransaction {
        db.outboxDao().update(row.copy(status = OutboxStatus.CONFLICT, updatedAt = clock()))
        db.transactionDao().save(
            tx.copy(
                syncStatus = SyncStatus.CONFLICT,
                serverSnapshot = server?.toSnapshot(),
                serverDeleted = server == null,
            ),
        )
    }

    /**
     * Applica l'esito di una chiamata fallita (tabella degli esiti in §6.3).
     * Con [searching] è fallita la ricerca di una spesa con esito sconosciuto: un rifiuto non dice
     * nulla sull'invio di prima, quindi conta come un errore temporaneo e mai come `failed`.
     */
    private suspend fun outcome(
        row: OutboxEntity,
        label: String,
        e: EzbException,
        round: Round,
        searching: Boolean = false,
    ): Step = when {
        e is EzbException.Network -> {
            save(ambiguous(row).copy(status = OutboxStatus.PENDING))
            Step.Stop(SyncState.Offline)
        }
        e is EzbException.Unauthorized -> {
            save(row.copy(status = OutboxStatus.PENDING))
            Step.Stop(SyncState.TokenInvalid(e.errorCode?.let { "codice $it: ${e.errorMessage.orEmpty()}" } ?: ""))
        }
        e is EzbException.Api && e.httpStatus == 429 -> {
            // Il server non l'ha elaborata: nessuna ambiguità
            save(row.copy(status = OutboxStatus.PENDING))
            Step.Stop(SyncState.Error(e.message.orEmpty()))
        }
        e is EzbException.UnexpectedResponse || (e is EzbException.Api && (e.httpStatus >= 500 || searching)) -> {
            val failures = row.transientFailures + 1
            val message = e.message.orEmpty()
            val counted = ambiguous(row).copy(transientFailures = failures)
            when {
                failures < MAX_TRANSIENT -> {
                    save(counted.copy(status = OutboxStatus.PENDING, lastError = message))
                    recordError(label, message, round)
                }
                // Un negozio, una modifica o una cancellazione non vanno mai "da controllare": diventano un errore,
                // con Riprova (e Annulla per le modifiche); la rilettura prima dell'invio le rende ripetibili
                row.op != OutboxOp.CREATE_TRANSACTION -> fail(counted, label, message, round)
                else -> {
                    save(counted.copy(status = OutboxStatus.NEEDS_REVIEW, lastError = message))
                    recordError(label, message, round)
                }
            }
            Step.Stop(SyncState.Error(message))
        }
        e is EzbException.Api -> {
            fail(row, label, reasonOf(e), round)
            Step.Next
        }
        else -> interrupted(row, e, mayHaveArrived = true)
    }

    /**
     * Errore fuori dalla tabella degli esiti: la riga torna `pending`, così si può ancora eliminare.
     * Con [mayHaveArrived] la richiesta potrebbe essere arrivata al server, e l'esito diventa sconosciuto.
     */
    private suspend fun interrupted(row: OutboxEntity, e: Exception, mayHaveArrived: Boolean): Step {
        save((if (mayHaveArrived) ambiguous(row) else row).copy(status = OutboxStatus.PENDING))
        return Step.Stop(SyncState.Error("Invio interrotto (${e.javaClass.simpleName})"))
    }

    /**
     * Esito sconosciuto: da quando la riga è partita (`processing`), se non lo era già. Solo per le creazioni:
     * modifiche e cancellazioni rileggono il server prima di ogni invio, e la modifica di una persona si può ripetere,
     * quindi non restano mai in dubbio.
     */
    private fun ambiguous(row: OutboxEntity) =
        if (row.op in CHANGE_OPS) row else row.copy(ambiguousSince = row.ambiguousSince ?: row.updatedAt)

    /**
     * Rifiuto: riga (e spesa) `failed` con il motivo, che diventa anche l'ultimo errore dell'invio.
     * Per un negozio o una persona falliscono subito anche le transazioni in coda che li usano.
     */
    private suspend fun fail(row: OutboxEntity, label: String, reason: String, round: Round) {
        save(row.copy(status = OutboxStatus.FAILED, lastError = reason))
        recordError(label, reason, round)
        val (users, why) = when (row.op) {
            OutboxOp.CREATE_TAG ->
                db.transactionDao().withTag(row.entityId) to placeRejected(db.tagDao().byId(row.entityId)?.name.orEmpty(), reason)
            OutboxOp.CREATE_ACCOUNT ->
                db.transactionDao().withAccount(row.entityId) to personRejected(db.accountDao().byId(row.entityId)?.name.orEmpty(), reason)
            else -> return
        }
        for (tx in users) {
            val out = db.outboxDao().byEntity(tx.localId) ?: continue
            if (out.status in ACTIVE) fail(out, "Spesa", why, round)
        }
    }

    /** Il motivo di un rifiuto del server, per chi usa l'app: in italiano quando lo si conosce, con il codice. */
    private fun reasonOf(e: EzbException.Api): String {
        val message = if (e.isBeforeBalanceModification) BEFORE_INITIAL_BALANCE else e.errorMessage
        return "$message (codice ${e.errorCode})"
    }

    private fun placeRejected(name: String, reason: String) = "Negozio «$name» non accettato: $reason"

    private fun personRejected(name: String, reason: String) = "Persona «$name» non accettata: $reason"

    private suspend fun recordError(label: String, message: String, round: Round) {
        round.errors = true
        db.metadataDao().put(MetaKeys.LAST_PUSH_ERROR, "$label: $message")
    }

    /**
     * Scrive la riga di coda e allinea lo stato della spesa, in una transazione.
     * Gli stati della coda e quelli della spesa usano gli stessi nomi.
     */
    private suspend fun save(row: OutboxEntity) = db.withTransaction {
        db.outboxDao().update(row.copy(updatedAt = clock()))
        if (row.op in TRANSACTION_OPS) {
            val tx = db.transactionDao().byLocalId(row.entityId)
            if (tx != null) db.transactionDao().save(tx.copy(syncStatus = row.status))
        }
    }

    companion object {
        const val AMBIGUITY_WINDOW = 240L
        const val SEARCH_MARGIN = 60L
        const val MAX_TRANSIENT = 3
        private const val MAYBE_SENT = "Potrebbe essere già sul server"
        private const val PERSON_MISSING = "La persona del movimento non c'è più: modificalo e scegline un'altra"
        private const val BEFORE_INITIAL_BALANCE = "Il movimento è prima del saldo iniziale della persona"

        /** `ErrAccountNotFound` (204001, v2.2.0): il conto è già eliminato. */
        private const val ACCOUNT_NOT_FOUND = 204001

        /** `ErrAccountInUseCannotBeDeleted` (204013, v2.2.0): il conto ha ancora transazioni (o un template). */
        private const val ACCOUNT_IN_USE = 204013

        /** `scheduledStatus` di una ricorrenza che non blocca l'eliminazione di un conto: 2 disattivata, 3 scaduta. */
        private val INACTIVE_SCHEDULES = setOf(2, 3)

        /**
         * Data del saldo iniziale di una persona nuova: 2000-01-01 00:00 UTC. Il server (v2.2.0) rifiuta ogni movimento
         * di quel conto con una data uguale o precedente al saldo iniziale (`ErrCannotAddTransactionBeforeBalanceModificationTransaction`):
         * con l'ora dell'invio, un movimento con una data passata non partirebbe mai.
         */
        const val INITIAL_BALANCE_TIME = 946_684_800L

        /**
         * Conto di tipo Credito: una persona (spec 3b.1 §5.4), con icona (`900`, `user-friends`) e colore (bianco)
         * predefiniti, usati quando il conto sul telefono non li ha.
         */
        private const val PERSON_CATEGORY = 6
        private const val PERSON_ICON = "900"
        private const val PERSON_COLOR = "FFFFFF"

        /** Tentativi di caricamento e collegamento di una foto prima di lasciarla solo sul telefono. */
        const val MAX_PICTURE_ATTEMPTS = 5

        /** Errori (non di rete né di sessione) nel caricamento di un'icona prima di rinunciarvi. */
        const val MAX_ICON_ATTEMPTS = 5

        /** Formati accettati dal server per le foto (`imageFileExtensionContentTypeMap`, v2.2.0). */
        private val PICTURE_TYPES = mapOf(
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp",
        )
        private val ACTIVE = listOf(OutboxStatus.PENDING, OutboxStatus.PROCESSING)
        private val CHANGE_OPS =
            listOf(OutboxOp.MODIFY_TRANSACTION, OutboxOp.DELETE_TRANSACTION, OutboxOp.UPDATE_ACCOUNT, OutboxOp.DELETE_ACCOUNT)
        private val TRANSACTION_OPS =
            listOf(OutboxOp.CREATE_TRANSACTION, OutboxOp.MODIFY_TRANSACTION, OutboxOp.DELETE_TRANSACTION)
    }
}

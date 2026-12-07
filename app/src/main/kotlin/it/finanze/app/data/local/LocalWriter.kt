package it.finanze.app.data.local

import it.finanze.ezb.dto.TxType
import androidx.room.withTransaction
import it.finanze.app.data.remote.applyServer
import it.finanze.app.data.remote.baseHash
import it.finanze.app.data.remote.toServerDto
import it.finanze.app.data.remote.toSnapshot
import it.finanze.app.domain.Places
import it.finanze.app.domain.categoryTypeFor
import it.finanze.app.draft.Draft
import it.finanze.app.draft.Kind
import it.finanze.app.draft.PersonOrAccount
import it.finanze.app.draft.ReceiptPlan
import it.finanze.app.draft.engine.foldText
import it.finanze.app.images.PENDING_ICON_PREFIX
import it.finanze.app.images.pendingIcon
import it.finanze.app.images.pendingIconPathOf
import it.finanze.app.sync.isPersonInUse
import it.finanze.app.sync.sameTagName
import it.finanze.ezb.dto.TransactionDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.util.UUID

/** Negozio (tag) creato sul telefono: nome e gruppo in cui metterlo. */
data class NewPlace(val name: String, val groupId: String)

/** Dati di una nuova transazione inserita sul telefono. L'importo è in centesimi, sempre positivo. */
data class NewTransaction(
    val type: Int,
    val categoryId: String,
    val sourceAccountId: String,
    val destinationAccountId: String?,
    val amountCents: Long,
    val tagIds: List<String>,
    val comment: String = "",
    val time: Long,
    val utcOffsetMinutes: Int,
    /** Negozio nuovo da creare sul server insieme alla spesa. */
    val newPlace: NewPlace? = null,
    val hideAmount: Boolean = false,
    /** Importo di arrivo di un trasferimento tra valute diverse; null = uguale a [amountCents]. */
    val destinationAmountCents: Long? = null,
    /**
     * Spesa pagata da una persona (conto Credito, anche con l'id locale): il suo conto diventa l'origine e la spesa
     * prende il tag della persona nel gruppo "Con chi", se esiste.
     */
    val personId: String? = null,
)

/**
 * Nuovi valori di una transazione dal modulo di modifica. Gli importi sono in centesimi, sempre positivi.
 * Foto, posizione ed `editable` non ci sono: restano quelli della riga.
 */
data class TransactionEdit(
    val type: Int,
    val categoryId: String,
    val sourceAccountId: String,
    val destinationAccountId: String?,
    val sourceAmount: Long,
    val destinationAmount: Long?,
    val time: Long,
    val utcOffset: Int,
    val tagIds: List<String>,
    val comment: String,
    val hideAmount: Boolean,
    /** Negozio nuovo da creare sul server prima della transazione. */
    val newPlace: NewPlace? = null,
)

/**
 * Dati di una persona (conto Credito) scelti nell'app. Predefiniti: icona "persona" di ezBookkeeping (`900`,
 * `user-friends`) e colore bianco.
 */
data class PersonData(val name: String, val icon: String = "900", val iconType: Int = 0, val color: String = "FFFFFF")

/** Esito di [LocalWriter.createPerson] e [LocalWriter.updatePerson]. */
sealed interface PersonResult {
    data class Saved(val id: String) : PersonResult

    /** Un'altra persona ha già questo nome (senza maiuscole né accenti, anche se nascosta o in coda). */
    data object NameTaken : PersonResult

    /** Database chiuso, nome vuoto o persona inesistente. */
    data object Failed : PersonResult
}

/** Esito di [LocalWriter.deletePerson]. */
sealed interface PersonDeleteResult {
    /** Tolta dal telefono; se era già sul server, la sua eliminazione è in coda (`delete_account`). */
    data object Deleted : PersonDeleteResult

    /**
     * Senza "Elimina storico" non si può: ha [count] movimenti sul telefono, oppure il server ha già rifiutato
     * l'eliminazione per movimenti che il telefono non ha (allora [count] può essere 0). Nulla è cambiato.
     */
    data class HasMovements(val count: Int) : PersonDeleteResult

    /** Un suo movimento (o la persona stessa) è in invio: si riprova tra poco. Nulla è cambiato. */
    data object Busy : PersonDeleteResult

    /** La persona non c'è, o il conto non è una persona. */
    data object NotFound : PersonDeleteResult

    /** Database chiuso. */
    data object Failed : PersonDeleteResult
}

/**
 * I movimenti di una persona, per chiedere conferma prima di eliminarla ([LocalWriter.personMovements]): [count] come
 * in [LocalWriter.deletePerson]; [olderOnServer] se il server ha già rifiutato l'eliminazione semplice perché la
 * persona ha movimenti che il telefono non ha.
 */
data class PersonMovements(val count: Int, val olderOnServer: Boolean)

/** I soldi dati alla persona (Debito: il saldo mostrato scende) o ricevuti da lei (Credito: sale). Spec 3b.2 §5.3. */
enum class PersonMove { DEBITO, CREDITO }

/** La versione del server letta da `serverSnapshot`; null se il server ha cancellato la transazione. */
fun TransactionEntity.serverVersion(): TransactionDto? =
    if (serverDeleted) null else serverSnapshot?.let { Json.decodeFromString(TransactionDto.serializer(), it) }

/** Esito di [LocalWriter.modify] e [LocalWriter.delete]. */
enum class EditResult {
    OK,
    NOT_FOUND,
    /** Database chiuso (app bloccata). */
    CLOSED,
    /** La riga di coda è in invio: si riprova quando finisce. */
    SENDING,
    /** Una creazione con esito sconosciuto: si modifica solo dopo il controllo sul server. */
    OUTCOME_UNKNOWN,
    /** In conflitto con il server: prima va risolto. */
    IN_CONFLICT,
    /** Il server non la lascia modificare, o è una correzione di saldo (tipo 1). */
    NOT_EDITABLE,
}

/**
 * L'id attuale del conto [id]: per una persona creata sul telefono (`local-acc:`) che l'invio ha già portato sul server,
 * quello del server ([MetaKeys.accountLink]); altrimenti [id].
 */
suspend fun currentAccountId(db: FinanzeDatabase, id: String): String {
    if (!id.startsWith(LOCAL_ACCOUNT_PREFIX) || db.accountDao().byId(id) != null) return id
    return db.metadataDao().get(MetaKeys.accountLink(id)) ?: id
}

/** Come [currentAccountId], seguendo i cambiamenti: l'id del server compare appena l'invio crea la persona. */
fun observeAccountId(db: FinanzeDatabase, id: String): Flow<String> =
    if (!id.startsWith(LOCAL_ACCOUNT_PREFIX)) flowOf(id)
    else db.metadataDao().observe(MetaKeys.accountLink(id)).map { it ?: id }.distinctUntilChanged()

/**
 * Scrive nel database locale le transazioni create sul telefono (stato `pending`, nessuna rete) e
 * la relativa coda di invio. Tutto avviene in una transazione del database.
 * Con il database chiuso (app bloccata) non fa nulla e non lancia eccezioni.
 */
class LocalWriter(
    private val db: () -> FinanzeDatabase?,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long,
    /** Cancella un file dall'archivio delle immagini (la foto di uno scontrino annullato, un'icona in attesa scartata). */
    private val deletePhoto: (String) -> Unit = {},
    /** Scrive un file nell'archivio delle immagini, cifrato (l'icona personalizzata di una persona). */
    private val saveImage: (String, ByteArray) -> Unit = { _, _ -> error("Archivio delle immagini non disponibile") },
) {

    /**
     * Salva la transazione e la mette in coda; restituisce il suo localId, null se il database è chiuso.
     * Con [NewTransaction.newPlace] crea prima il tag `local:<id>` e la sua riga `create_tag`.
     */
    suspend fun save(tx: NewTransaction): String? {
        val db = db() ?: return null
        return db.withTransaction {
            val now = clock()
            val person = tx.personId?.let { id ->
                db.accountDao().byId(currentAccountId(db, id))?.takeIf { it.category == PERSON_CATEGORY }
                    ?: return@withTransaction null
            }
            val full = if (person == null) {
                tx
            } else {
                tx.copy(
                    sourceAccountId = person.id,
                    tagIds = (tx.tagIds + listOfNotNull(PersonTags(db, now).tagOf(person.name))).distinct(),
                )
            }
            insertTransaction(db, full, now)
        }
    }

    /** Scrive la transazione nuova [tx] e la sua riga `create_transaction`; restituisce il localId. */
    private suspend fun insertTransaction(db: FinanzeDatabase, tx: NewTransaction, now: Long): String {
        val tagIds = tx.tagIds + listOfNotNull(tx.newPlace?.let { createPlace(db, it, now) })
        val localId = newId()
        // Come una uscita scaricata dal server: nessun conto di destinazione né importo di arrivo
        val hasDestination = tx.type != TxType.EXPENSE.code && tx.destinationAccountId != null
        db.transactionDao().insertLocal(
            TransactionEntity(
                localId = localId,
                remoteId = null,
                type = tx.type,
                categoryId = tx.categoryId,
                time = tx.time,
                utcOffset = tx.utcOffsetMinutes,
                sourceAccountId = tx.sourceAccountId,
                destinationAccountId = if (hasDestination) tx.destinationAccountId else null,
                sourceAmount = tx.amountCents,
                destinationAmount = if (hasDestination) tx.destinationAmountCents ?: tx.amountCents else null,
                hideAmount = tx.hideAmount,
                tagIds = tagIds.sorted().joinToString(","),
                comment = tx.comment,
                syncStatus = SyncStatus.PENDING,
                baseHash = null,
                localUpdatedAt = now,
            ),
        )
        enqueue(db, OutboxOp.CREATE_TRANSACTION, localId, now)
        return localId
    }

    /** Vero se una persona diversa da [exceptId] ha già il nome [name], senza maiuscole né accenti, nascosta o in coda. */
    suspend fun isNameTaken(name: String, exceptId: String? = null): Boolean {
        val db = db() ?: return false
        return nameTaken(db, name, exceptId?.let { currentAccountId(db, it) })
    }

    private suspend fun nameTaken(db: FinanzeDatabase, name: String, exceptId: String?): Boolean {
        val folded = foldText(cleanName(name))
        return db.accountDao().inCategory(PERSON_CATEGORY).any { it.id != exceptId && foldText(it.name) == folded }
    }

    /**
     * Salva nell'archivio delle immagini, cifrata come le foto, l'icona personalizzata [png] scelta per una persona
     * (già pronta con `iconPng`) e restituisce il suo percorso (`icons/pending-<uuid>.png`), da passare come
     * `pendingIconPath` a [createPerson] o [updatePerson]. Lancia IllegalStateException se l'archivio è chiuso.
     */
    suspend fun stagePendingIcon(png: ByteArray): String {
        val path = PENDING_ICON_PREFIX + newId() + ".png"
        withContext(Dispatchers.IO) { saveImage(path, png) }
        return path
    }

    /**
     * Cancella un'icona salvata con [stagePendingIcon] e poi non usata (il modulo chiuso senza salvare, un'altra immagine
     * scelta al suo posto). Solo le icone in attesa: ogni altro percorso si ignora.
     */
    fun discardPendingIcon(path: String) {
        if (path.startsWith(PENDING_ICON_PREFIX)) deletePhoto(path)
    }

    /**
     * Crea una persona sul telefono (spec 3b.2 §5.4): conto Credito `pending` con la sua riga `create_account`.
     * [initialShownCents] è il saldo iniziale come lo vede l'utente (negativo = ti deve): il conto parte con il segno
     * del server, cioè l'opposto (§3).
     * [pendingIconPath]: l'icona personalizzata salvata con [stagePendingIcon]. Entra in coda (`upload_icon`, con il
     * percorso nel `clientSessionId`) e la persona la indica con [pendingIcon] finché non è caricata; la creazione
     * aspetta l'icona.
     */
    suspend fun createPerson(data: PersonData, initialShownCents: Long = 0, pendingIconPath: String? = null): PersonResult {
        val db = db() ?: return PersonResult.Failed
        if (cleanName(data.name).isEmpty()) return PersonResult.Failed
        val look = when {
            pendingIconPath != null -> data.copy(icon = pendingIcon(pendingIconPath), iconType = 1)
            // Un'icona in attesa senza immagine da caricare: quella predefinita
            pendingIconPathOf(data.icon) != null -> PersonData(data.name, color = data.color)
            else -> data
        }
        return db.withTransaction {
            if (nameTaken(db, data.name, exceptId = null)) return@withTransaction PersonResult.NameTaken
            val now = clock()
            val id = insertPerson(db, look, DEFAULT_CURRENCY, -initialShownCents, now)
            if (pendingIconPath != null) enqueueIcon(db, id, pendingIconPath, now)
            PersonResult.Saved(id)
        }
    }

    /** La riga `upload_icon` dell'immagine [path] per la persona [accountId]: il percorso va nel `clientSessionId`. */
    private suspend fun enqueueIcon(db: FinanzeDatabase, accountId: String, path: String, now: Long) {
        db.outboxDao().insert(
            OutboxEntity(
                op = OutboxOp.UPLOAD_ICON, entityId = accountId, status = OutboxStatus.PENDING, clientSessionId = path,
                createdAt = now, updatedAt = now,
            ),
        )
    }

    /**
     * Cambia nome, icona e colore di una persona (spec 3b.2 §5.5); il saldo no. Una persona ancora in coda non prende
     * righe nuove: la sua creazione partirà con i valori nuovi (e, se era in errore, riparte). Una persona già sul
     * server ha una sola riga `update_account` attiva, creata o riusata; se è in invio resta com'è e l'invio, alla
     * fine, vede i valori cambiati e la rimette in coda.
     * [pendingIconPath]: come in [createPerson]; la creazione o la modifica in coda aspetta l'icona. Un'icona in
     * attesa non più scelta (un'altra immagine o un'icona normale) esce dalla coda e la sua immagine si cancella, se
     * non è già in invio. [data] con un'icona in attesa che non è più quella della persona (modulo aperto prima del
     * caricamento) lascia l'icona che c'è.
     */
    suspend fun updatePerson(id: String, data: PersonData, pendingIconPath: String? = null): PersonResult {
        val db = db() ?: return PersonResult.Failed
        val name = cleanName(data.name)
        if (name.isEmpty()) return PersonResult.Failed
        val discarded = mutableListOf<String>()
        val result = db.withTransaction {
            val account = db.accountDao().byId(currentAccountId(db, id))?.takeIf { it.category == PERSON_CATEGORY }
                ?: return@withTransaction PersonResult.Failed
            if (nameTaken(db, name, exceptId = account.id)) return@withTransaction PersonResult.NameTaken
            val now = clock()
            val look = when {
                pendingIconPath != null -> data.copy(icon = pendingIcon(pendingIconPath), iconType = 1)
                pendingIconPathOf(data.icon) != null && data.icon != account.icon ->
                    data.copy(icon = account.icon, iconType = account.iconType)
                else -> data
            }
            db.accountDao().update(account.copy(name = name, icon = look.icon, iconType = look.iconType, color = look.color))
            replaceIcon(db, account.id, pendingIconPathOf(look.icon).takeIf { look.iconType == 1 }, now, discarded)
            val op = if (account.pending) OutboxOp.CREATE_ACCOUNT else OutboxOp.UPDATE_ACCOUNT
            val out = db.outboxDao().byEntityOp(account.id, op)
            when {
                out == null && !account.pending -> enqueue(db, OutboxOp.UPDATE_ACCOUNT, account.id, now)
                out?.status == OutboxStatus.FAILED -> db.outboxDao().update(requeued(out, now))
                out != null && out.status == OutboxStatus.PENDING -> db.outboxDao().update(out.copy(updatedAt = now))
            }
            PersonResult.Saved(account.id)
        }
        // Le immagini in attesa non più scelte non servono a nessuno
        discarded.forEach(deletePhoto)
        return result
    }

    /**
     * Allinea le righe `upload_icon` della persona [accountId] all'immagine in attesa [wanted] (null = nessuna). Una
     * riga `pending` di un'altra immagine si toglie e la sua immagine va in [discarded]; una già in invio finisce da
     * sola, e l'invio non la mette sulla persona perché la persona indica un'altra icona. Se [wanted] non è in coda,
     * entra.
     */
    private suspend fun replaceIcon(
        db: FinanzeDatabase,
        accountId: String,
        wanted: String?,
        now: Long,
        discarded: MutableList<String>,
    ) {
        val rows = db.outboxDao().active().filter { it.op == OutboxOp.UPLOAD_ICON && it.entityId == accountId }
        for (row in rows) {
            if (row.clientSessionId == wanted || row.status != OutboxStatus.PENDING) continue
            db.outboxDao().delete(row.id)
            row.clientSessionId?.let(discarded::add)
        }
        if (wanted != null && rows.none { it.clientSessionId == wanted }) enqueueIcon(db, accountId, wanted, now)
    }

    /**
     * Registra un Debito o un Credito con la persona [personId] (spec 3b.2 §5.3): un trasferimento con la prima
     * sottocategoria di trasferimento visibile, dal conto [accountId] alla persona (Debito) o dalla persona al conto
     * (Credito), con la nota e il tag della persona nel gruppo "Con chi" se il gruppo esiste. Entra in coda come
     * [save] e si annulla con [undo]. Restituisce il localId; null se il database è chiuso, la persona non c'è o
     * manca una categoria di trasferimento.
     */
    suspend fun savePersonMove(
        personId: String,
        move: PersonMove,
        accountId: String,
        cents: Long,
        time: Long,
        utcOffsetMinutes: Int,
        note: String,
    ): String? {
        val db = db() ?: return null
        return db.withTransaction {
            // Una pagina aperta prima che l'invio creasse la persona ha ancora l'id locale
            val person = db.accountDao().byId(currentAccountId(db, personId))?.takeIf { it.category == PERSON_CATEGORY }
                ?: return@withTransaction null
            val category = db.categoryDao().firstSubcategory(categoryTypeFor(TxType.TRANSFER.code)) ?: return@withTransaction null
            val now = clock()
            val tag = PersonTags(db, now).tagOf(person.name)
            val debito = move == PersonMove.DEBITO
            insertTransaction(
                db,
                NewTransaction(
                    type = TxType.TRANSFER.code,
                    categoryId = category.id,
                    sourceAccountId = if (debito) accountId else person.id,
                    destinationAccountId = if (debito) person.id else accountId,
                    amountCents = cents,
                    tagIds = listOfNotNull(tag),
                    comment = note.trim(),
                    time = time,
                    utcOffsetMinutes = utcOffsetMinutes,
                ),
                now,
            )
        }
    }

    /**
     * Registra uno scontrino confermato (spec 3b.1 §7) e restituisce il suo groupId; null se il database è chiuso.
     * Tutto in una transazione del database:
     * - ogni persona nuova di [plan] che non c'è già fra i conti Credito (stesso nome, senza maiuscole né accenti)
     *   diventa un conto Credito locale (`local-acc:`, saldo 0, `pending`) con la sua
     *   riga `create_account`, che parte prima delle transazioni che lo usano;
     * - ogni transazione di [plan] entra in coda con il groupId e i tag della bozza (il negozio solo sulle spese;
     *   un negozio nuovo, con nome e senza tag, diventa un tag locale del gruppo Luogo con la sua `create_tag`);
     *   una transazione con una persona prende anche il tag della persona nel gruppo "Con chi", creato se manca,
     *   se il gruppo esiste;
     * - le righe della bozza restano in `receipt_lines`; la foto, se c'è, aspetta in coda per la prima transazione;
     * - la bozza si cancella.
     *
     * I trasferimenti usano la prima sottocategoria di trasferimento visibile. Lancia IllegalStateException, senza
     * scrivere nulla, se una spesa non ha categoria o se non c'è una categoria di trasferimento.
     */
    suspend fun saveReceipt(plan: ReceiptPlan, draft: Draft, time: Long, utcOffsetMinutes: Int): String? {
        val db = db() ?: return null
        return db.withTransaction {
            val now = clock()
            val groupId = newId()
            val currency = draft.accountId?.let { db.accountDao().byId(it) }?.currency ?: DEFAULT_CURRENCY
            // Una persona nuova che c'è già (creata da uno scontrino precedente o arrivata dal server) si riusa
            val known = db.accountDao().inCategory(PERSON_CATEGORY).associate { foldText(it.name) to it.id }.toMutableMap()
            val newPeople = plan.newPeople.associateWith { name ->
                known.getOrPut(foldText(name)) { insertPerson(db, PersonData(name), currency, 0, now, fromReceipt = true) }
            }
            val people = PersonTags(db, now)
            // Negozio nuovo: tag locale nel gruppo Luogo con la sua create_tag, come nel modulo; solo se una spesa lo usa
            var placeTagId = draft.placeTagId
            suspend fun place(): String? {
                if (placeTagId == null) {
                    val name = draft.place?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                    val group = Places.groupId(db.tagDao().groups()) ?: return null
                    placeTagId = createPlace(db, NewPlace(name, group), now)
                }
                return placeTagId
            }
            val localIds = plan.txs.map { p ->
                val transfer = p.kind == Kind.TRANSFER
                val categoryId = if (transfer) {
                    checkNotNull(db.categoryDao().firstSubcategory(categoryTypeFor(TxType.TRANSFER.code))) {
                        "Nessuna categoria di trasferimento"
                    }.id
                } else {
                    checkNotNull(p.categoryId) { "Spesa senza categoria" }
                }
                val parties = listOfNotNull(p.fromAccount, p.toAccount)
                val tagIds = draft.tagIds + listOfNotNull(if (transfer) null else place()) +
                    parties.mapNotNull { personName(db, it) }.mapNotNull { people.tagOf(it) }
                val localId = newId()
                db.transactionDao().insertLocal(
                    TransactionEntity(
                        localId = localId,
                        remoteId = null,
                        type = if (transfer) TxType.TRANSFER.code else TxType.EXPENSE.code,
                        categoryId = categoryId,
                        time = time,
                        utcOffset = utcOffsetMinutes,
                        sourceAccountId = accountId(db, p.fromAccount, newPeople),
                        destinationAccountId = p.toAccount?.takeIf { transfer }?.let { accountId(db, it, newPeople) },
                        sourceAmount = p.amountCents,
                        destinationAmount = p.amountCents.takeIf { transfer },
                        hideAmount = false,
                        tagIds = tagIds.distinct().sorted().joinToString(","),
                        comment = p.comment,
                        syncStatus = SyncStatus.PENDING,
                        baseHash = null,
                        localUpdatedAt = now,
                        groupId = groupId,
                    ),
                )
                enqueue(db, OutboxOp.CREATE_TRANSACTION, localId, now)
                localId
            }
            db.receiptDao().insertLines(
                draft.lines.mapIndexed { i, l ->
                    ReceiptLineEntity(
                        groupId = groupId, idx = i, text = l.text, amountCents = l.amountCents, role = l.role.name,
                        people = Json.encodeToString(ListSerializer(String.serializer()), l.people.map { it.name }),
                    )
                },
            )
            val photo = draft.photoPath
            val target = localIds.firstOrNull()
            if (photo != null && target != null) {
                db.receiptDao().insertPicture(PendingPictureEntity(groupId, photo, target, pictureId = null, status = PictureStatus.PENDING))
                enqueue(db, OutboxOp.UPLOAD_PICTURE, groupId, now)
            }
            db.draftDao().delete(draft.id)
            groupId
        }
    }

    /** I tag delle persone nel gruppo "Con chi", trovati o creati una volta per scontrino; nessuno se il gruppo manca. */
    private inner class PersonTags(private val db: FinanzeDatabase, private val now: Long) {
        private var group: TagGroupEntity? = null
        private var groupLoaded = false
        private val byName = mutableMapOf<String, String>()

        suspend fun tagOf(name: String): String? {
            if (!groupLoaded) {
                group = db.tagDao().groups().firstOrNull { sameTagName(it.name, WITH_WHOM_GROUP) }
                groupLoaded = true
            }
            val g = group ?: return null
            val key = name.trim().lowercase()
            byName[key]?.let { return it }
            val id = db.tagDao().inGroup(g.id).firstOrNull { sameTagName(it.name, name) }?.id
                ?: createPlace(db, NewPlace(name, g.id), now)
            byName[key] = id
            return id
        }
    }

    /** Il nome della persona: una persona nuova, o un conto Credito; null per gli altri conti. */
    private suspend fun personName(db: FinanzeDatabase, p: PersonOrAccount): String? = when (p) {
        is PersonOrAccount.NewPerson -> p.name
        is PersonOrAccount.Account -> db.accountDao().byId(currentAccountId(db, p.id))?.takeIf { it.category == PERSON_CATEGORY }?.name
    }

    /** L'id da scrivere: una persona già portata sul server dall'invio prende il suo id del server ([currentAccountId]). */
    private suspend fun accountId(db: FinanzeDatabase, p: PersonOrAccount, newPeople: Map<String, String>): String = when (p) {
        is PersonOrAccount.Account -> currentAccountId(db, p.id)
        is PersonOrAccount.NewPerson -> newPeople.getValue(p.name)
    }

    /**
     * Crea il conto Credito locale di una persona nuova con la sua riga `create_account`; restituisce l'id.
     * [balanceCents] è il saldo iniziale con il segno del server. Con [fromReceipt] la crea uno scontrino: l'id ha il
     * prefisso [RECEIPT_PERSON_PREFIX], e annullare lo scontrino la toglie se nessun'altra transazione la usa.
     */
    private suspend fun insertPerson(
        db: FinanzeDatabase,
        data: PersonData,
        currency: String,
        balanceCents: Long,
        now: Long,
        fromReceipt: Boolean = false,
    ): String {
        val id = (if (fromReceipt) RECEIPT_PERSON_PREFIX else LOCAL_ACCOUNT_PREFIX) + newId()
        db.accountDao().insertLocal(
            AccountEntity(
                id = id, parentId = "0", name = cleanName(data.name), category = PERSON_CATEGORY,
                currency = currency, balanceCents = balanceCents, isAsset = false, isLiability = false, hidden = false,
                displayOrder = 0, pending = true, icon = data.icon, iconType = data.iconType, color = data.color,
            ),
        )
        enqueue(db, OutboxOp.CREATE_ACCOUNT, id, now)
        return id
    }

    /** Il nome di una persona come si salva: senza spazi ai lati, al massimo [MAX_ACCOUNT_NAME] caratteri. */
    private fun cleanName(name: String) = name.trim().take(MAX_ACCOUNT_NAME)

    private suspend fun enqueue(db: FinanzeDatabase, op: String, entityId: String, now: Long) {
        db.outboxDao().insert(OutboxEntity(op = op, entityId = entityId, status = OutboxStatus.PENDING, createdAt = now, updatedAt = now))
    }

    /**
     * Annulla uno scontrino appena confermato: le sue transazioni (come [undo]), le righe, la foto in coda e le
     * persone e i tag locali rimasti senza uso, in un'unica transazione. Tutto o niente: false se il database è chiuso,
     * il gruppo non c'è o una sua parte è già partita.
     */
    suspend fun undoReceipt(groupId: String): Boolean {
        val db = db() ?: return false
        var photo: String? = null
        val undone = db.withTransaction {
            val txs = db.transactionDao().inGroup(groupId)
            if (txs.isEmpty()) return@withTransaction false
            val sent = txs.any { tx ->
                tx.syncStatus != SyncStatus.PENDING || tx.remoteId != null ||
                    db.outboxDao().byEntity(tx.localId)?.status == OutboxStatus.PROCESSING
            }
            val pictureOut = db.outboxDao().byEntity(groupId)
            if (sent || pictureOut?.status == OutboxStatus.PROCESSING) return@withTransaction false
            if (pictureOut != null) db.outboxDao().delete(pictureOut.id)
            photo = db.receiptDao().picture(groupId)?.path
            db.receiptDao().deletePicture(groupId)
            db.receiptDao().deleteLines(groupId)
            for (tx in txs) removeLocal(db, tx)
            true
        }
        // La foto della bozza non serve più a nessuno
        if (undone) photo?.let(deletePhoto)
        return undone
    }

    /** Annulla una transazione appena salvata; false se il database è chiuso o non è più `pending`. */
    suspend fun undo(localId: String): Boolean {
        val db = db() ?: return false
        return db.withTransaction {
            val row = db.transactionDao().byLocalId(localId)
            if (row?.syncStatus != SyncStatus.PENDING) false else removeLocal(db, row)
        }
    }

    /**
     * Toglie dal telefono una spesa mai arrivata sul server, con la sua riga di coda e i negozi
     * locali che nessun'altra spesa usa. False se ha un remoteId o è in invio.
     */
    suspend fun discard(localId: String): Boolean {
        val db = db() ?: return false
        return db.withTransaction {
            val row = db.transactionDao().byLocalId(localId)
            if (row == null) false else removeLocal(db, row)
        }
    }

    /**
     * Rimette in coda una transazione `failed` (creazione, modifica o cancellazione) insieme ai negozi
     * locali che non sono riusciti a partire. L'esito sconosciuto resta: se un invio precedente
     * potrebbe essere arrivato, prima si cerca sul server.
     */
    suspend fun retry(localId: String): Boolean {
        val db = db() ?: return false
        return db.withTransaction {
            val txRow = db.transactionDao().byLocalId(localId) ?: return@withTransaction false
            val out = db.outboxDao().byEntity(localId)
            if (out == null || out.status != OutboxStatus.FAILED) return@withTransaction false
            val now = clock()
            requeueFailed(db, txRow, out, now)
            db.transactionDao().save(txRow.copy(syncStatus = SyncStatus.PENDING, localUpdatedAt = now))
            true
        }
    }

    /**
     * Modifica una transazione e la mette in coda (spec §6.1–§6.2). Senza remoteId la riga
     * `create_transaction` resta e invierà la versione nuova; con un remoteId la transazione ha una sola
     * riga `modify_transaction`, creata o rimessa `pending`. Foto, posizione ed `editable` restano.
     */
    suspend fun modify(localId: String, edit: TransactionEdit): EditResult {
        val db = db() ?: return EditResult.CLOSED
        return db.withTransaction {
            val row = db.transactionDao().byLocalId(localId) ?: return@withTransaction EditResult.NOT_FOUND
            if (!row.editable || row.type == TxType.MODIFY_BALANCE.code) return@withTransaction EditResult.NOT_EDITABLE
            val out = db.outboxDao().byEntity(localId)
            blocked(row, out, forModify = true)?.let { return@withTransaction it }
            val now = clock()
            val tagIds = edit.tagIds + listOfNotNull(edit.newPlace?.let { createPlace(db, it, now) })
            val updated = row.copy(
                type = edit.type,
                categoryId = edit.categoryId,
                // Un id locale rimasto in mano alla schermata, se l'invio ha già creato la persona, diventa quello del server
                sourceAccountId = currentAccountId(db, edit.sourceAccountId),
                destinationAccountId = edit.destinationAccountId?.let { currentAccountId(db, it) },
                sourceAmount = edit.sourceAmount,
                destinationAmount = edit.destinationAmount,
                time = edit.time,
                utcOffset = edit.utcOffset,
                tagIds = tagIds.sorted().joinToString(","),
                comment = edit.comment,
                hideAmount = edit.hideAmount,
                localUpdatedAt = now,
            )
            if (row.remoteId == null) {
                // Spesa mai arrivata sul server: resta la sua create; se era ferma, riparte come con Riprova
                val failed = out?.status == OutboxStatus.FAILED
                if (out != null && failed) requeueFailed(db, row, out, now)
                db.transactionDao().save(if (failed) updated.copy(syncStatus = SyncStatus.PENDING) else updated)
            } else {
                db.transactionDao().save(
                    updated.copy(localChange = LocalChange.MODIFY, syncStatus = SyncStatus.PENDING, serverSnapshot = serverCopy(row)),
                )
                enqueueChange(db, localId, out, OutboxOp.MODIFY_TRANSACTION, now)
            }
            EditResult.OK
        }
    }

    /**
     * Elimina una transazione. Senza remoteId è come [discard]; con un remoteId la riga resta, nascosta
     * da Movimenti e dai totali, finché il server non conferma: la sua riga di coda diventa
     * `delete_transaction`. Le correzioni di saldo si possono eliminare.
     */
    suspend fun delete(localId: String): EditResult {
        val db = db() ?: return EditResult.CLOSED
        return db.withTransaction {
            val row = db.transactionDao().byLocalId(localId) ?: return@withTransaction EditResult.NOT_FOUND
            if (!row.editable) return@withTransaction EditResult.NOT_EDITABLE
            val out = db.outboxDao().byEntity(localId)
            blocked(row, out, forModify = false)?.let { return@withTransaction it }
            if (row.remoteId == null) removeLocal(db, row) else markDeleted(db, row, out, clock())
            EditResult.OK
        }
    }

    /**
     * La transazione [row], già sul server, resta nascosta finché il server non conferma l'eliminazione: la sua riga di
     * coda [out] diventa `delete_transaction`. La copia del server resta, per il saldo mostrato.
     */
    private suspend fun markDeleted(db: FinanzeDatabase, row: TransactionEntity, out: OutboxEntity?, now: Long) {
        db.transactionDao().save(
            row.copy(
                localChange = LocalChange.DELETE, syncStatus = SyncStatus.PENDING, localUpdatedAt = now,
                serverSnapshot = serverCopy(row),
            ),
        )
        enqueueChange(db, row.localId, out, OutboxOp.DELETE_TRANSACTION, now)
    }

    /**
     * I movimenti della persona [id] e se il server ha già rifiutato la sua eliminazione semplice; null se il database è
     * chiuso o la persona non c'è. Sola lettura.
     */
    suspend fun personMovements(id: String): PersonMovements? {
        val db = db() ?: return null
        return db.withTransaction {
            val person = personById(db, id) ?: return@withTransaction null
            PersonMovements(movementsOf(db, person.id).size, olderOnServer(db, person.id))
        }
    }

    /**
     * Elimina la persona [id] (ritocchi dei Debiti), tutto in una transazione del database.
     * - Senza [withHistory] non cambia nulla se ha movimenti ([movementsOf]) o se il server ha già rifiutato
     *   l'eliminazione semplice ([PersonMovements.olderOnServer]): il risultato è [PersonDeleteResult.HasMovements].
     * - Con un movimento (o la persona stessa) in invio non cambia nulla: [PersonDeleteResult.Busy]. Lo stesso per una
     *   persona mai arrivata sul server la cui creazione ha avuto esito sconosciuto: potrebbe esserci già.
     * - Una persona mai arrivata sul server sparisce dal telefono con i suoi movimenti, le sue righe di coda e
     *   l'immagine dell'icona in attesa.
     * - Una persona sul server: i movimenti mai inviati spariscono, gli altri entrano in coda per l'eliminazione come
     *   con [delete] (il saldo mostrato dei conti usati cambia subito); le sue modifiche e icone in coda si tolgono; la
     *   persona si nasconde e la sua `delete_account` entra in coda, con [PURGE_HISTORY] se [withHistory].
     */
    suspend fun deletePerson(id: String, withHistory: Boolean): PersonDeleteResult {
        val db = db() ?: return PersonDeleteResult.Failed
        val discarded = mutableListOf<String>()
        val result = db.withTransaction {
            val person = personById(db, id) ?: return@withTransaction PersonDeleteResult.NotFound
            val movements = movementsOf(db, person.id)
            if (!withHistory && (movements.isNotEmpty() || olderOnServer(db, person.id))) {
                return@withTransaction PersonDeleteResult.HasMovements(movements.size)
            }
            val own = if (person.pending) OutboxOp.CREATE_ACCOUNT else OutboxOp.DELETE_ACCOUNT
            val ownRow = db.outboxDao().byEntityOp(person.id, own)
            // Una creazione con esito sconosciuto potrebbe essere già sul server: toglierla dal telefono la perderebbe
            val sending = movements.any { db.outboxDao().byEntity(it.localId)?.status == OutboxStatus.PROCESSING } ||
                ownRow?.status == OutboxStatus.PROCESSING || (person.pending && ownRow?.ambiguousSince != null)
            if (sending) return@withTransaction PersonDeleteResult.Busy
            if (person.pending) removeLocalPerson(db, person, discarded) else queuePersonDelete(db, person, withHistory, discarded)
            PersonDeleteResult.Deleted
        }
        // Le icone in attesa della persona non servono a nessuno
        discarded.distinct().forEach(::discardPendingIcon)
        return result
    }

    private suspend fun personById(db: FinanzeDatabase, id: String): AccountEntity? =
        db.accountDao().byId(currentAccountId(db, id))?.takeIf { it.category == PERSON_CATEGORY }

    /**
     * I movimenti della persona [accountId]: le transazioni dello storico della persona
     * (TransactionDao.observeVisibleWithAccount) senza la correzione di saldo e senza quelle già in coda per
     * l'eliminazione.
     */
    private suspend fun movementsOf(db: FinanzeDatabase, accountId: String): List<TransactionEntity> =
        db.transactionDao().withAccount(accountId).filter {
            it.type != TxType.MODIFY_BALANCE.code && it.localChange != LocalChange.DELETE
        }

    /** Vero se la `delete_account` della persona [accountId] è stata rifiutata per movimenti che il telefono non ha. */
    private suspend fun olderOnServer(db: FinanzeDatabase, accountId: String): Boolean =
        db.outboxDao().byEntityOp(accountId, OutboxOp.DELETE_ACCOUNT)?.let(::isPersonInUse) == true

    /**
     * Toglie dal telefono una persona mai arrivata sul server: i suoi movimenti (come [discard]), tutte le sue righe di
     * coda e il conto. Le immagini delle sue icone in attesa vanno in [discarded].
     */
    private suspend fun removeLocalPerson(db: FinanzeDatabase, person: AccountEntity, discarded: MutableList<String>) {
        for (tx in db.transactionDao().withAccount(person.id)) removeLocal(db, tx)
        for (row in db.outboxDao().active().filter { it.entityId == person.id && it.op == OutboxOp.UPLOAD_ICON }) {
            row.clientSessionId?.let(discarded::add)
        }
        pendingIconPathOf(person.icon)?.let(discarded::add)
        db.transactionDao().deleteOutboxOf(person.id)
        db.accountDao().delete(person.id)
    }

    /**
     * Mette in coda l'eliminazione di una persona già sul server. I movimenti in conflitto o che il server non lascia
     * modificare restano: con [withHistory] li elimina la pulizia sul server, e il telefono li toglie quando la
     * persona non c'è più.
     */
    private suspend fun queuePersonDelete(
        db: FinanzeDatabase,
        person: AccountEntity,
        withHistory: Boolean,
        discarded: MutableList<String>,
    ) {
        val now = clock()
        for (tx in db.transactionDao().withAccount(person.id)) {
            if (tx.type == TxType.MODIFY_BALANCE.code) continue
            val out = db.outboxDao().byEntity(tx.localId)
            when {
                tx.remoteId == null -> removeLocal(db, tx)
                tx.localChange == LocalChange.DELETE && out?.status in ACTIVE -> Unit
                !tx.editable || blocked(tx, out, forModify = false) != null -> Unit
                else -> markDeleted(db, tx, out, now)
            }
        }
        val edits = db.outboxDao().active().filter {
            it.entityId == person.id && it.status == OutboxStatus.PENDING &&
                (it.op == OutboxOp.UPDATE_ACCOUNT || it.op == OutboxOp.UPLOAD_ICON)
        }
        for (row in edits) {
            if (row.op == OutboxOp.UPLOAD_ICON) row.clientSessionId?.let(discarded::add)
            db.outboxDao().delete(row.id)
        }
        db.accountDao().update(person.copy(hidden = true))
        val existing = db.outboxDao().byEntityOp(person.id, OutboxOp.DELETE_ACCOUNT)
        // Una pulizia già chiesta resta
        val purge = PURGE_HISTORY.takeIf { withHistory || existing?.clientSessionId == PURGE_HISTORY }
        if (existing == null) {
            db.outboxDao().insert(
                OutboxEntity(
                    op = OutboxOp.DELETE_ACCOUNT, entityId = person.id, status = OutboxStatus.PENDING,
                    clientSessionId = purge, createdAt = now, updatedAt = now,
                ),
            )
        } else {
            db.outboxDao().update(requeued(existing, now).copy(clientSessionId = purge, lastError = null))
        }
    }

    /**
     * "Annulla la modifica" / "Annulla l'eliminazione": toglie la riga di coda e la modifica locale.
     * La riga resta `synced` con `baseHash = null`: il download successivo la riporta alla versione
     * del server. Fino ad allora la copia del server resta: una nuova modifica parte da lì.
     * False se non c'è una modifica locale o se è in invio.
     */
    suspend fun revertChange(localId: String): Boolean {
        val db = db() ?: return false
        return db.withTransaction {
            val row = db.transactionDao().byLocalId(localId) ?: return@withTransaction false
            if (row.localChange == null) return@withTransaction false
            val out = db.outboxDao().byEntity(localId)
            if (out?.status == OutboxStatus.PROCESSING) return@withTransaction false
            if (out != null) db.outboxDao().delete(out.id)
            db.transactionDao().save(
                row.copy(
                    localChange = null, baseHash = null, syncStatus = SyncStatus.SYNCED,
                    serverDeleted = false, localUpdatedAt = clock(),
                ),
            )
            true
        }
    }

    /**
     * Conflitto, "Tieni la mia": la versione del telefono vince. Col server che ha ancora la transazione
     * l'impronta di base diventa la sua e la modifica (o cancellazione) riparte, con foto, posizione ed
     * `editable` presi dal server (il telefono non li cambia: rimandare i suoi staccherebbe le foto o
     * azzererebbe la posizione aggiunte nella web UI); se il server l'ha
     * cancellata ("Ripristina dal telefono") la riga si ricrea con una nuova create, oppure, se la
     * modifica locale era una cancellazione, sparisce. False se non è in conflitto o è in invio.
     */
    suspend fun keepLocal(localId: String): Boolean {
        val db = db() ?: return false
        return db.withTransaction {
            val (row, out) = conflictOf(db, localId) ?: return@withTransaction false
            val server = row.serverVersion()
            val now = clock()
            when {
                server != null -> {
                    db.outboxDao().update(requeued(out, now).copy(ambiguousSince = null))
                    val dalServer = row.applyServer(server)
                    // La copia del server resta: è la versione che il saldo del server conta
                    db.transactionDao().save(
                        row.copy(
                            baseHash = server.baseHash(), syncStatus = SyncStatus.PENDING, localUpdatedAt = now,
                            pictures = dalServer.pictures, geoLatitude = dalServer.geoLatitude,
                            geoLongitude = dalServer.geoLongitude, editable = dalServer.editable,
                        ),
                    )
                }
                row.localChange == LocalChange.DELETE -> dropConflict(db, row, out)
                else -> {
                    db.outboxDao().update(
                        requeued(out, now).copy(
                            op = OutboxOp.CREATE_TRANSACTION, clientSessionId = newId(),
                            ambiguousSince = null, attempts = 0,
                        ),
                    )
                    db.transactionDao().save(
                        row.copy(
                            remoteId = null, localChange = null, baseHash = null, syncStatus = SyncStatus.PENDING,
                            serverSnapshot = null, serverDeleted = false, localUpdatedAt = now,
                        ),
                    )
                }
            }
            true
        }
    }

    /**
     * Conflitto, "Tieni quella del server": la riga prende la versione del server e la coda si toglie.
     * Se il server l'ha cancellata ("Cancella anche qui") spariscono riga e coda.
     */
    suspend fun keepServer(localId: String): Boolean {
        val db = db() ?: return false
        return db.withTransaction {
            val (row, out) = conflictOf(db, localId) ?: return@withTransaction false
            val server = row.serverVersion()
            if (server == null) {
                dropConflict(db, row, out)
            } else {
                db.outboxDao().delete(out.id)
                db.transactionDao().save(
                    row.applyServer(server).copy(
                        syncStatus = SyncStatus.SYNCED, localChange = null, serverSnapshot = null,
                        serverDeleted = false, localUpdatedAt = clock(),
                    ),
                )
            }
            true
        }
    }

    /** La riga in conflitto con la sua coda; null se non è un conflitto da risolvere (o manca la versione del server). */
    private suspend fun conflictOf(db: FinanzeDatabase, localId: String): Pair<TransactionEntity, OutboxEntity>? {
        val row = db.transactionDao().byLocalId(localId) ?: return null
        val out = db.outboxDao().byEntity(localId) ?: return null
        if (row.syncStatus != SyncStatus.CONFLICT || out.status != OutboxStatus.CONFLICT) return null
        if (row.remoteId == null || (!row.serverDeleted && row.serverSnapshot == null)) return null
        return row to out
    }

    /** Toglie dal telefono la riga in conflitto e la sua coda (il server non ce l'ha più). */
    private suspend fun dropConflict(db: FinanzeDatabase, row: TransactionEntity, out: OutboxEntity) {
        db.transactionDao().deleteByLocalId(row.localId)
        db.outboxDao().delete(out.id)
    }

    /** "Invia comunque": da `needs_review` a `pending` con un nuovo clientSessionId, senza ambiguità. */
    suspend fun sendAnyway(localId: String): Boolean {
        val db = db() ?: return false
        return db.withTransaction {
            val txRow = db.transactionDao().byLocalId(localId) ?: return@withTransaction false
            val out = db.outboxDao().byEntity(localId)
            if (out == null || out.status != OutboxStatus.NEEDS_REVIEW) return@withTransaction false
            val now = clock()
            db.outboxDao().update(requeued(out, now).copy(clientSessionId = newId(), ambiguousSince = null))
            db.transactionDao().save(txRow.copy(syncStatus = SyncStatus.PENDING, localUpdatedAt = now))
            true
        }
    }

    /**
     * La versione del server da cui parte una modifica o un'eliminazione (per il saldo mostrato): quella già
     * conservata o, se la riga non ha modifiche locali, la riga stessa.
     */
    private fun serverCopy(row: TransactionEntity): String? =
        row.serverSnapshot ?: if (row.localChange == null && !row.serverDeleted) row.toServerDto().toSnapshot() else null

    /** Perché la transazione non si può toccare ora; null se si può. */
    private fun blocked(row: TransactionEntity, out: OutboxEntity?, forModify: Boolean): EditResult? = when {
        out?.status == OutboxStatus.PROCESSING -> EditResult.SENDING
        // Eliminare una creazione dall'esito sconosciuto si può: lo gestisce discard
        forModify && out?.op == OutboxOp.CREATE_TRANSACTION &&
            (out.ambiguousSince != null || out.status == OutboxStatus.NEEDS_REVIEW) -> EditResult.OUTCOME_UNKNOWN
        row.syncStatus == SyncStatus.CONFLICT -> EditResult.IN_CONFLICT
        else -> null
    }

    /** Una sola riga di coda per transazione: quella che c'è prende [op] e torna `pending`, altrimenti se ne crea una. */
    private suspend fun enqueueChange(db: FinanzeDatabase, localId: String, out: OutboxEntity?, op: String, now: Long) {
        if (out == null) {
            db.outboxDao().insert(
                OutboxEntity(op = op, entityId = localId, status = OutboxStatus.PENDING, createdAt = now, updatedAt = now),
            )
        } else {
            val base = if (out.status == OutboxStatus.FAILED) requeued(out, now) else out.copy(updatedAt = now)
            db.outboxDao().update(base.copy(op = op, status = OutboxStatus.PENDING))
        }
    }

    /** Rimette `pending` la riga [out] e le righe ferme dei negozi e delle persone locali di [tx]. */
    private suspend fun requeueFailed(db: FinanzeDatabase, tx: TransactionEntity, out: OutboxEntity, now: Long) {
        for (localId in localTagIds(tx) + localAccountIds(tx)) {
            val dep = db.outboxDao().byEntity(localId)
            if (dep != null && dep.status == OutboxStatus.FAILED) {
                db.outboxDao().update(requeued(dep, now))
            }
        }
        db.outboxDao().update(requeued(out, now))
    }

    /** Crea il tag `local:<id>` del negozio nuovo con la sua riga `create_tag`; restituisce l'id. */
    private suspend fun createPlace(db: FinanzeDatabase, place: NewPlace, now: Long): String {
        val tagId = LOCAL_TAG_PREFIX + newId()
        db.tagDao().insertLocal(
            TagEntity(
                id = tagId, name = place.name.trim().take(32), groupId = place.groupId,
                hidden = false, displayOrder = 0, pending = true,
            ),
        )
        db.outboxDao().insert(
            OutboxEntity(
                op = OutboxOp.CREATE_TAG, entityId = tagId, status = OutboxStatus.PENDING,
                createdAt = now, updatedAt = now,
            ),
        )
        return tagId
    }

    /** Di nuovo `pending`, con i contatori azzerati; l'ambiguità la decide chi chiama. */
    private fun requeued(row: OutboxEntity, now: Long) = row.copy(
        status = OutboxStatus.PENDING, transientFailures = 0, updatedAt = now,
    )

    private fun localTagIds(tx: TransactionEntity): List<String> =
        tx.tagIds.split(",").filter { it.startsWith(LOCAL_TAG_PREFIX) }

    private fun localAccountIds(tx: TransactionEntity): List<String> =
        listOfNotNull(tx.sourceAccountId, tx.destinationAccountId).filter { it.startsWith(LOCAL_ACCOUNT_PREFIX) }.distinct()

    /**
     * Cancella la spesa, la sua riga di coda e i tag locali rimasti senza uso; false se non si può. Delle persone
     * locali rimaste senza uso si tolgono solo quelle create da uno scontrino ([RECEIPT_PERSON_PREFIX]): una persona
     * creata dall'utente resta, anche se uno scontrino l'ha riusata.
     */
    private suspend fun removeLocal(db: FinanzeDatabase, tx: TransactionEntity): Boolean {
        val out = db.outboxDao().byEntity(tx.localId)
        if (tx.remoteId != null || out?.status == OutboxStatus.PROCESSING) return false
        db.transactionDao().deleteByLocalId(tx.localId)
        if (out != null) db.outboxDao().delete(out.id)
        for (tagId in localTagIds(tx)) {
            if (db.transactionDao().withTag(tagId).isNotEmpty()) continue
            val tagOut = db.outboxDao().byEntity(tagId)
            if (tagOut?.status == OutboxStatus.PROCESSING) continue
            if (tagOut != null) db.outboxDao().delete(tagOut.id)
            db.tagDao().delete(tagId)
        }
        for (accountId in localAccountIds(tx).filter { it.startsWith(RECEIPT_PERSON_PREFIX) }) {
            if (db.transactionDao().withAccount(accountId).isNotEmpty()) continue
            val accountOut = db.outboxDao().byEntity(accountId)
            if (accountOut?.status == OutboxStatus.PROCESSING) continue
            if (accountOut != null) db.outboxDao().delete(accountOut.id)
            db.accountDao().delete(accountId)
        }
        return true
    }

    private companion object {
        /** Conto di tipo Credito: una persona (spec 3b.1 §5.4). */
        const val PERSON_CATEGORY = 6

        /** Prefisso dell'id locale di una persona creata da uno scontrino (resta un [LOCAL_ACCOUNT_PREFIX]). */
        const val RECEIPT_PERSON_PREFIX = LOCAL_ACCOUNT_PREFIX + "r-"

        /** Gruppo di tag delle persone con cui si era. */
        const val WITH_WHOM_GROUP = "Con chi"
        const val DEFAULT_CURRENCY = "EUR"

        /** Lunghezza massima del nome di un conto sul server (`AccountCreateRequest`, v2.2.0). */
        const val MAX_ACCOUNT_NAME = 64

        /** Righe di coda ancora da inviare o in invio. */
        val ACTIVE = listOf(OutboxStatus.PENDING, OutboxStatus.PROCESSING)
    }
}

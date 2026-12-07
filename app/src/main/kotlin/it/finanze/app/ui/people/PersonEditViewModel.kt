package it.finanze.app.ui.people

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.ImageKind
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.PersonData
import it.finanze.app.data.local.PersonDeleteResult
import it.finanze.app.data.local.PersonResult
import it.finanze.app.data.local.currentAccountId
import it.finanze.app.domain.AmountInput
import it.finanze.app.domain.EzbIcons
import it.finanze.app.domain.balanceWords
import it.finanze.app.images.PENDING_ICON_PREFIX
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Il nome è già di un'altra persona (spec 3b.2 §5.4). */
const val NAME_TAKEN = "Esiste già una persona con questo nome"

/** Lunghezza massima del nome di un conto sul server. */
private const val MAX_NOME = 64

private const val ELIMINA_FALLITA = "Non è stato possibile eliminare la persona"

private val ESADECIMALE = Regex("[0-9A-F]{6}")

/** Icona e colore di una persona nuova: quelli di [PersonData]. */
private val PREDEFINITA = PersonData("")

/** Il passo della finestra di conferma per eliminare la persona. */
sealed interface DeleteStep {
    /** Senza movimenti: basta una conferma. */
    data object Simple : DeleteStep

    /** Ha movimenti ([count] sul telefono): si propone di eliminare lo storico. */
    data class HasMovements(val count: Int) : DeleteStep

    /** Seconda conferma, per eliminare lo storico e poi la persona. */
    data class History(val count: Int) : DeleteStep
}

/**
 * Il modulo Nuova persona o Modifica. [icon] e [iconType] sono l'icona scelta fra quelle di ezBookkeeping (0) o
 * fra le personalizzate del server (1); [stagedIcon], se c'è, è un'immagine caricata dal telefono e vince su di loro.
 * [balance] e [negative] sono il saldo iniziale (solo nella creazione), negativo = ti deve. [checkingName] vale mentre
 * si controlla se il nome è già usato.
 */
data class PersonEditUi(
    val isNew: Boolean,
    val loaded: Boolean = isNew,
    val name: String = "",
    val nameTaken: Boolean = false,
    val checkingName: Boolean = false,
    val color: String = PREDEFINITA.color,
    val icon: String = PREDEFINITA.icon,
    val iconType: Int = PREDEFINITA.iconType,
    val stagedIcon: String? = null,
    val customIcons: List<String> = emptyList(),
    val balance: AmountInput = AmountInput(),
    val negative: Boolean = false,
    val saving: Boolean = false,
    val savedId: String? = null,
    val error: String? = null,
    val notFound: Boolean = false,
    val deleteStep: DeleteStep? = null,
    val deleted: Boolean = false,
) {
    /** Sei cifre esadecimali, come vuole il server. */
    val colorValid: Boolean get() = color.matches(ESADECIMALE)
    val nameError: String? get() = if (nameTaken) NAME_TAKEN else null

    /** Saldo iniziale come lo vede l'utente: negativo = ti deve. */
    val shownBalance: Long get() = if (negative) -balance.cents else balance.cents
    val balanceWords: String get() = balanceWords(shownBalance)
    val canSave: Boolean get() = loaded && name.isNotBlank() && !nameTaken && colorValid && !saving && savedId == null
}

/**
 * Nuova persona ([personId] null) o modifica di [personId] (spec 3b.2 §5.4, §5.5): nome unico, colore, icona e, solo
 * nella creazione, saldo iniziale. Un'immagine caricata e poi non usata (un'altra al suo posto, un'icona normale, il
 * modulo chiuso senza salvare) si cancella: il giro delle immagini non la toglierebbe.
 */
class PersonEditViewModel(
    private val db: FinanzeDatabase,
    private val writer: LocalWriter,
    private val personId: String?,
) : ViewModel() {

    private val stato = MutableStateFlow(PersonEditUi(isNew = personId == null))
    val ui: StateFlow<PersonEditUi> = stato.asStateFlow()

    private var controlloNome: Job? = null

    /** Il ViewModel è stato chiuso: un'immagine che finisce di salvarsi adesso non serve più. */
    private var chiuso = false

    init {
        viewModelScope.launch {
            try {
                val icone = customIconIds(db)
                // Con l'id locale di una persona che l'invio ha già creato: quello del server
                val persona = personId?.let { db.accountDao().byId(currentAccountId(db, it)) }
                stato.update { u ->
                    when {
                        personId == null -> u.copy(customIcons = icone)
                        persona == null -> u.copy(customIcons = icone, notFound = true)
                        else -> u.copy(
                            loaded = true,
                            name = persona.name,
                            // Nero o non valido si mostra bianco: si parte da quello
                            color = persona.color.uppercase().takeIf { EzbIcons.color(it) != null } ?: PREDEFINITA.color,
                            icon = persona.icon.ifEmpty { PREDEFINITA.icon },
                            iconType = persona.iconType,
                            customIcons = icone,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalStateException) {
                // Database chiuso dal blocco
            }
        }
    }

    /** Il nome (al massimo 64 caratteri); se è già di un'altra persona lo dice [PersonEditUi.nameTaken]. */
    fun setName(name: String) {
        val nome = name.take(MAX_NOME)
        stato.update { it.copy(name = nome, checkingName = true, error = null) }
        controlloNome?.cancel()
        controlloNome = viewModelScope.launch {
            val preso = try {
                nome.isNotBlank() && writer.isNameTaken(nome, exceptId = personId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalStateException) {
                // Database chiuso dal blocco: il salvataggio ricontrolla il nome
                false
            }
            stato.update { if (it.name == nome) it.copy(nameTaken = preso, checkingName = false) else it }
        }
    }

    /** Il colore in esadecimale, senza #: si tengono solo le cifre esadecimali, al massimo 6, in maiuscolo. */
    fun setColor(hex: String) {
        val pulito = hex.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }.take(6)
        stato.update { it.copy(color = pulito) }
    }

    /** Un'icona di ezBookkeeping. */
    fun setIcon(id: String) = choose(id, iconType = 0)

    /** Un'icona personalizzata già sul server. */
    fun setCustomIcon(id: String) = choose(id, iconType = 1)

    private fun choose(id: String, iconType: Int) {
        val scartata = stato.value.stagedIcon
        stato.update { it.copy(icon = id, iconType = iconType, stagedIcon = null) }
        scartata?.let(writer::discardPendingIcon)
    }

    /** Un'immagine scelta sul telefono, già pronta con `iconPng`: si salva in attesa e sostituisce la precedente. */
    fun useImage(png: ByteArray) {
        viewModelScope.launch {
            // Fino in fondo anche se il modulo si chiude a metà: un file salvato non resta senza nessuno che lo cancelli
            withContext(NonCancellable) {
                val percorso = try {
                    writer.stagePendingIcon(png)
                } catch (_: Exception) {
                    // Archivio chiuso o disco pieno
                    stato.update { it.copy(error = "Immagine non salvata: riprova") }
                    return@withContext
                }
                if (chiuso) {
                    writer.discardPendingIcon(percorso)
                    return@withContext
                }
                val prima = stato.value.stagedIcon
                stato.update { it.copy(stagedIcon = percorso, error = null) }
                prima?.let(writer::discardPendingIcon)
            }
        }
    }

    fun balanceKey(c: Char) = stato.update { it.copy(balance = it.balance.press(c)) }
    fun balanceBackspace() = stato.update { it.copy(balance = it.balance.backspace()) }

    /** Il tasto "−": negativo = ti deve, positivo = gli devi. */
    fun toggleSign() = stato.update { it.copy(negative = !it.negative) }

    /** Salva; riuscito, [PersonEditUi.savedId] porta l'id della persona. */
    fun save() {
        val u = stato.value
        if (!u.canSave) return
        stato.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            val dati = PersonData(u.name, u.icon, u.iconType, u.color)
            val esito = try {
                if (personId == null) {
                    writer.createPerson(dati, initialShownCents = u.shownBalance, pendingIconPath = u.stagedIcon)
                } else {
                    writer.updatePerson(personId, dati, pendingIconPath = u.stagedIcon)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalStateException) {
                // Database chiuso dal blocco
                PersonResult.Failed
            }
            stato.update {
                when (esito) {
                    is PersonResult.Saved -> it.copy(saving = false, savedId = esito.id)
                    PersonResult.NameTaken -> it.copy(saving = false, nameTaken = true)
                    PersonResult.Failed -> it.copy(saving = false, error = "Non si è potuto salvare: riprova")
                }
            }
        }
    }

    /** Il cestino: legge i movimenti (non scrive nulla) e apre la finestra giusta. */
    fun askDelete() {
        val id = personId ?: return
        if (stato.value.deleteStep != null || stato.value.deleted) return
        viewModelScope.launch {
            val movimenti = try {
                writer.personMovements(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalStateException) {
                null
            }
            stato.update {
                when {
                    movimenti == null -> it.copy(error = ELIMINA_FALLITA)
                    movimenti.count == 0 && !movimenti.olderOnServer -> it.copy(deleteStep = DeleteStep.Simple, error = null)
                    else -> it.copy(deleteStep = DeleteStep.HasMovements(movimenti.count), error = null)
                }
            }
        }
    }

    /** "Elimina storico" nella finestra dei movimenti: apre la seconda conferma. */
    fun confirmHistory() = stato.update {
        val passo = it.deleteStep
        if (passo is DeleteStep.HasMovements) it.copy(deleteStep = DeleteStep.History(passo.count)) else it
    }

    /** "Elimina": senza movimenti elimina la persona, dopo la seconda conferma anche lo storico. */
    fun confirmDelete() {
        val id = personId ?: return
        val con = when (stato.value.deleteStep) {
            DeleteStep.Simple -> false
            is DeleteStep.History -> true
            else -> return
        }
        stato.update { it.copy(deleteStep = null) }
        viewModelScope.launch {
            val esito = try {
                writer.deletePerson(id, withHistory = con)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalStateException) {
                // Database chiuso dal blocco
                PersonDeleteResult.Failed
            }
            stato.update {
                when (esito) {
                    PersonDeleteResult.Deleted -> it.copy(deleted = true, error = null)
                    PersonDeleteResult.Busy -> it.copy(error = "Invio in corso: riprova tra poco")
                    // HasMovements: i movimenti sono comparsi dopo la lettura; si riparte dal cestino
                    else -> it.copy(error = ELIMINA_FALLITA)
                }
            }
        }
    }

    fun dismissDelete() = stato.update { it.copy(deleteStep = null) }

    /** Il modulo si chiude: un'immagine caricata e non salvata si cancella. */
    fun discardUnsaved() {
        chiuso = true
        val u = stato.value
        if (u.savedId == null) u.stagedIcon?.let(writer::discardPendingIcon)
        stato.update { it.copy(stagedIcon = null) }
    }

    override fun onCleared() = discardUnsaved()

    companion object {
        /** Fabbrica per la shell, da passare a viewModel(factory = ...). */
        fun factory(db: FinanzeDatabase, writer: LocalWriter, personId: String?): ViewModelProvider.Factory =
            viewModelFactory { initializer { PersonEditViewModel(db, writer, personId) } }
    }
}

private val ICONA_SCARICATA = Regex("icons/(.+)\\.png")

/** Gli id delle icone personalizzate del server già sul telefono (le scarica il giro delle immagini, con la sessione). */
private suspend fun customIconIds(db: FinanzeDatabase): List<String> =
    db.cachedImageDao().all(ImageKind.ICON)
        .map { it.path }
        .filterNot { it.startsWith(PENDING_ICON_PREFIX) }
        .mapNotNull { ICONA_SCARICATA.matchEntire(it)?.groupValues?.get(1) }
        .sorted()

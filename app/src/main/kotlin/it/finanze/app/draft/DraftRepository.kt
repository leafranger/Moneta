package it.finanze.app.draft

import it.finanze.app.data.local.DraftEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.images.ImageStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Una bozza in sospeso con quanto serve a riprenderla: la frase dell'utente e se l'analisi era finita.
 * Una bozza a metà si riprende rifacendo l'analisi dall'inizio. [waiting]: aspetta il PC di casa (spec §8.5);
 * [startedAt] è quando è stata iniziata, in millisecondi, e fa da "adesso" per ogni nuova analisi.
 */
@Serializable
data class PendingDraft(
    val draft: Draft,
    val phrase: String = "",
    val complete: Boolean = true,
    val waiting: Boolean = false,
    val startedAt: Long? = null,
)

/**
 * Bozze in sospeso nel database cifrato, in JSON, e la loro foto nell'archivio delle immagini (`drafts/<id>.jpg`).
 * Con il database chiuso (app bloccata) non si salva e non si legge nulla.
 */
class DraftRepository(
    private val db: () -> FinanzeDatabase?,
    private val images: ImageStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun save(draft: Draft, phrase: String = "", complete: Boolean = true, waiting: Boolean = false, startedAt: Long? = null) {
        val d = db() ?: return
        val json = JSON.encodeToString(PendingDraft.serializer(), PendingDraft(draft, phrase, complete, waiting, startedAt))
        d.draftDao().upsert(DraftEntity(draft.id, json, clock()))
    }

    /** La bozza in sospeso più recente fra quelle che non aspettano il PC; null se non ce n'è o l'app è bloccata. */
    fun pending(): Flow<Draft?> = pendingDrafts().map { it.firstOrNull() }

    /** Tutte le bozze in sospeso che non aspettano il PC, dalla più recente; vuoto ad app bloccata. */
    fun pendingDrafts(): Flow<List<Draft>> = all().map { list -> list.filterNot { it.waiting }.map { it.draft }.asReversed() }

    /** Le bozze in attesa del PC, la più vecchia per prima; vuoto ad app bloccata. */
    fun waitingDrafts(): Flow<List<PendingDraft>> = all().map(::oldestWaitingFirst)

    /** Come [waitingDrafts], letto una volta. */
    suspend fun waitingNow(): List<PendingDraft> =
        oldestWaitingFirst(db()?.draftDao()?.all().orEmpty().mapNotNull(::decode))

    suspend fun load(id: String): PendingDraft? = db()?.draftDao()?.byId(id)?.let(::decode)

    /** Cancella la bozza e la sua foto. */
    suspend fun discard(id: String) {
        db()?.draftDao()?.delete(id)
        images.delete(photoPath(id))
    }

    /** Salva la foto della bozza [id] e ne restituisce il percorso. Lancia IllegalStateException se l'archivio è chiuso. */
    fun savePhoto(id: String, bytes: ByteArray): String = photoPath(id).also { images.write(it, bytes) }

    fun photo(path: String): ByteArray? = images.read(path)

    private fun all(): Flow<List<PendingDraft>> = flow {
        val d = db()
        if (d == null) emit(emptyList()) else emitAll(d.draftDao().observeAll().map { list -> list.mapNotNull(::decode) })
    }

    private fun oldestWaitingFirst(drafts: List<PendingDraft>) =
        drafts.filter { it.waiting }.sortedBy { it.startedAt ?: Long.MAX_VALUE }

    private fun decode(e: DraftEntity): PendingDraft? = try {
        JSON.decodeFromString(PendingDraft.serializer(), e.json)
    } catch (_: IllegalArgumentException) {
        // anche SerializationException: una bozza illeggibile si tratta come assente
        null
    }

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }

        fun photoPath(id: String) = "drafts/$id.jpg"
    }
}

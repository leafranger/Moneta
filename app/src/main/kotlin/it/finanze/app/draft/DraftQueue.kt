package it.finanze.app.draft

import android.util.Log
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.DraftEngine
import it.finanze.app.draft.engine.EngineEvent
import it.finanze.app.draft.engine.EngineOutput
import it.finanze.app.draft.engine.PcUnreachable
import it.finanze.app.draft.engine.toDraft
import it.finanze.app.images.ImageStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Le bozze aperte in una pagina della bozza: la coda non le tocca. */
class OpenDrafts {
    private val ids = mutableSetOf<String>()

    @Synchronized fun add(id: String) {
        ids += id
    }

    @Synchronized fun remove(id: String) {
        ids -= id
    }

    @Synchronized operator fun contains(id: String) = id in ids
}

/**
 * Nuovi tentativi delle bozze in attesa del PC di casa (spec §8.5), senza pagina: la più vecchia per prima, una alla
 * volta, saltando quelle aperte in [open]. Riuscita → la bozza diventa completa; PC ancora giù → resta in attesa;
 * errore vero → resta in sospeso non completa, e riprenderla passa al telefono. Con l'app bloccata ([db] null) o
 * con un motore diverso dal PC ([engine] null) non fa nulla. [clock] in millisecondi.
 */
class DraftQueue(
    private val db: () -> FinanzeDatabase?,
    private val images: ImageStore,
    private val engine: () -> DraftEngine?,
    private val catalog: suspend (FinanzeDatabase) -> Catalog,
    private val open: OpenDrafts,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class Outcome { NONE, DONE, WAITING, FAILED }

    private val turn = Mutex()

    /** Riprova le bozze in attesa finché ce ne sono o il PC resta giù. Se un giro è già in corso, non fa nulla. */
    suspend fun retryAll() {
        if (!turn.tryLock()) return
        try {
            while (true) {
                when (safeRetry()) {
                    Outcome.DONE, Outcome.FAILED -> continue
                    Outcome.NONE, Outcome.WAITING -> return
                }
            }
        } finally {
            turn.unlock()
        }
    }

    /** Riprova la bozza in attesa più vecchia. */
    suspend fun retryNext(): Outcome = turn.withLock { safeRetry() }

    /** [retry] con gli errori del database (app bloccata a metà, bozza illeggibile) registrati: il giro finisce qui. */
    private suspend fun safeRetry(): Outcome = try {
        retry()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Giro delle bozze in attesa interrotto", e)
        Outcome.NONE
    }

    private suspend fun retry(): Outcome {
        val database = db() ?: return Outcome.NONE
        val pc = engine() ?: return Outcome.NONE
        val repo = DraftRepository(db = { database }, images = images, clock = clock)
        val next = repo.waitingNow().firstOrNull { it.draft.id !in open } ?: return Outcome.NONE
        val id = next.draft.id
        val now = next.startedAt ?: clock()
        val output = try {
            val cat = catalog(database)
            val photo = next.draft.photoPath?.let(repo::photo)
            var done: EngineOutput? = null
            pc.run(photo, next.phrase, now, cat).collect { if (it is EngineEvent.Done) done = it.output }
            done?.let { it to cat }
        } catch (e: CancellationException) {
            throw e
        } catch (_: PcUnreachable) {
            return Outcome.WAITING
        } catch (e: Exception) {
            Log.w(TAG, "Bozza in attesa non analizzata", e)
            null
        }
        // Aperta nel frattempo, scartata o ripresa da una pagina: il risultato non serve più
        if (id in open || repo.load(id)?.waiting != true) return Outcome.DONE
        if (output == null) {
            repo.save(next.draft, next.phrase, complete = false, waiting = false, startedAt = next.startedAt)
            return Outcome.FAILED
        }
        val (result, cat) = output
        repo.save(result.toDraft(cat, id, next.draft.photoPath, now), next.phrase, complete = true, startedAt = next.startedAt)
        return Outcome.DONE
    }

    private companion object {
        const val TAG = "Bozza"
    }
}

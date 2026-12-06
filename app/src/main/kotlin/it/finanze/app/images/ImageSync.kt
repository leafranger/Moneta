package it.finanze.app.images

import it.finanze.app.data.local.CachedImageDao
import it.finanze.app.data.local.CachedImageEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.ImageKind
import it.finanze.app.data.local.PictureRef
import it.finanze.app.session.SessionManager
import it.finanze.ezb.EzbConfigs
import it.finanze.ezb.EzbException
import it.finanze.ezb.EzbSessionClient
import it.finanze.ezb.SignedUrls
import it.finanze.ezb.dto.CustomIconListDto
import it.finanze.ezb.dto.TransactionDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** Chiamate al server per le immagini; nei test è finta. Gli errori sono EzbException. */
interface ImageRemote {
    suspend fun customIcons(token: String): CustomIconListDto
    suspend fun transaction(token: String, remoteId: String): TransactionDto

    /** [signedToken] è il token derivato (`.p` o `.i`) letto da un URL firmato, non quello di sessione. */
    suspend fun download(path: String, signedToken: String): ByteArray
}

/** [ImageRemote] vera, sul server di casa. Non tiene token: ogni chiamata di sessione crea il suo client. */
class EzbImageRemote : ImageRemote {
    // download() usa solo il token derivato nella query: quello della configurazione non parte mai
    private val downloader by lazy { EzbSessionClient(EzbConfigs.lan("download")) }

    override suspend fun customIcons(token: String) = EzbSessionClient(EzbConfigs.lan(token)).customIcons()
    override suspend fun transaction(token: String, remoteId: String) = EzbSessionClient(EzbConfigs.lan(token)).transaction(remoteId)
    override suspend fun download(path: String, signedToken: String) = downloader.download(path, signedToken)
}

/** Esito di un giro di immagini. Non tocca mai lo stato della sincronizzazione. */
sealed interface ImageRound {
    data class Done(val downloaded: Int, val removed: Int) : ImageRound
    data object NoSession : ImageRound
    data object Offline : ImageRound
    data object SessionExpired : ImageRound

    /** Errore sul telefono (disco, archivio chiuso): non dipende dalla rete né dalla sessione. */
    data object LocalError : ImageRound
}

/**
 * Giro delle immagini (design §6.3): icone personalizzate, foto delle transazioni dentro il limite
 * di [retentionDays], poi pulizia. Le immagini si scaricano una alla volta; i token derivati vivono
 * solo dentro il giro. Ogni file si scrive prima della sua riga nell'indice, e le due cose insieme
 * anche se il giro viene annullato (blocco dell'app).
 */
class ImageSync(
    private val db: () -> FinanzeDatabase?,
    private val store: ImageStore,
    private val remote: ImageRemote,
    private val sessions: SessionManager,
    private val clock: () -> Long,
    private val retentionDays: () -> Int,
) {
    /** Un giro alla volta: uno chiesto mentre un altro è in corso aspetta e trova quasi tutto già fatto. */
    private val mutex = Mutex()

    suspend fun run(): ImageRound = mutex.withLock {
        val token = sessions.token() ?: return@withLock ImageRound.NoSession
        val database = db() ?: return@withLock ImageRound.NoSession
        withContext(Dispatchers.IO) {
            val round = Round(database.cachedImageDao(), token)
            try {
                round.icons()
                round.pictures(database)
                round.cleanup()
                ImageRound.Done(round.downloaded, round.removed)
            } catch (e: SessionRejected) {
                // Solo se il token rifiutato è ancora quello in uso: un rinnovo concorrente lo può aver già sostituito
                sessions.markExpired(token)
                ImageRound.SessionExpired
            } catch (_: EzbException.Network) {
                ImageRound.Offline
            } catch (e: CancellationException) {
                // Prima di IllegalStateException: l'annullamento ne è una sottoclasse e deve risalire
                throw e
            } catch (_: IOException) {
                ImageRound.LocalError
            } catch (_: IllegalArgumentException) {
                ImageRound.LocalError
            } catch (_: IllegalStateException) {
                ImageRound.LocalError
            }
        }
    }

    /**
     * Scarica una sola foto, anche fuori dal limite (aperta a mano). Il giro successivo la cancella se è
     * fuori. false se non si è potuta scaricare (senza sessione, offline, rifiutata).
     */
    suspend fun fetchOne(ref: PictureRef): Boolean {
        val token = sessions.token() ?: return false
        val database = db() ?: return false
        return withContext(Dispatchers.IO) {
            try {
                val signed = pictureToken(token, ref) ?: return@withContext false
                val bytes = orNull { remote.download(ref.path, signed) } ?: return@withContext false
                save(database.cachedImageDao(), ref.path, ImageKind.PICTURE, ref, bytes)
                true
            } catch (_: SessionRejected) {
                sessions.markExpired(token)
                false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }

    /** Stato di un solo giro: token `.p` e conteggi. */
    private inner class Round(private val dao: CachedImageDao, private val token: String) {
        var downloaded = 0
        var removed = 0
        private var picturesToken: String? = null
        private var wantedPictures = emptySet<String>()

        /** Icone della lista; null se la lista non si è potuta leggere (niente pulizia delle icone). */
        private var wantedIcons: Set<String>? = null

        suspend fun icons() {
            val list = orNull { session { remote.customIcons(token) } } ?: return
            val urls = list.items.mapNotNull { icon -> SignedUrls.path(icon.originalUrl)?.let { it to icon.originalUrl } }.toMap()
            wantedIcons = urls.keys
            val present = present(ImageKind.ICON)
            for ((path, url) in urls) {
                if (path in present) continue
                val signed = SignedUrls.token(url) ?: continue
                val bytes = orNull { remote.download(path, signed) } ?: continue
                save(dao, path, ImageKind.ICON, null, bytes)
                downloaded++
            }
        }

        suspend fun pictures(database: FinanzeDatabase) {
            val refs = database.transactionDao().picturesInWindow(ImagePolicy.windowStart(clock(), retentionDays()))
            wantedPictures = refs.map { it.path }.toSet()
            val present = present(ImageKind.PICTURE)
            for (ref in refs.distinctBy { it.path }) {
                if (ref.path in present) continue
                val bytes = downloadPicture(ref) ?: continue
                save(dao, ref.path, ImageKind.PICTURE, ref, bytes)
                downloaded++
            }
        }

        /** Con il token `.p` del giro; se il server lo rifiuta (scaduto, 202003) se ne prende uno nuovo, una volta. */
        private suspend fun downloadPicture(ref: PictureRef): ByteArray? {
            val signed = picturesToken ?: newToken(ref) ?: return null
            return try {
                remote.download(ref.path, signed)
            } catch (_: EzbException.Unauthorized) {
                val fresh = newToken(ref) ?: return null
                orNull { remote.download(ref.path, fresh) }
            } catch (_: EzbException.Api) {
                null
            } catch (_: EzbException.UnexpectedResponse) {
                null
            }
        }

        private suspend fun newToken(ref: PictureRef): String? {
            // Se la richiesta fallisce il token buono già in mano non si butta
            val fresh = pictureToken(token, ref)
            if (fresh != null) picturesToken = fresh
            return fresh
        }

        /** Cancella le immagini non più cercate, i file senza riga (anche `.tmp`) e le righe senza file. */
        suspend fun cleanup() {
            removed += clean(ImageKind.PICTURE, wantedPictures)
            wantedIcons?.let { removed += clean(ImageKind.ICON, it) }
        }

        private suspend fun clean(kind: String, wanted: Set<String>): Int {
            val rows = dao.all(kind)
            val gone = ImagePolicy.toDelete(rows, wanted)
            for (path in gone) {
                store.delete(path)
                dao.delete(path)
            }
            val kept = rows.map { it.path }.toSet() - gone.toSet()
            // Le icone in attesa di caricamento (PushSync) non hanno riga e restano
            val files = store.paths(kind).filterNot { it.startsWith(PENDING_ICON_PREFIX) && it.endsWith(".png") }.toSet()
            (files - kept).forEach(store::delete)
            (kept - files).forEach { dao.delete(it) }
            return gone.size
        }

        /** Immagini già salvate: riga nell'indice e file presente. */
        private suspend fun present(kind: String): Set<String> = dao.all(kind).map { it.path }.toSet() intersect store.paths(kind)
    }

    /** Un token `.p` dalla transazione di [ref] (vale per tutte le foto dell'utente); null se la transazione non lo dà. */
    private suspend fun pictureToken(token: String, ref: PictureRef): String? =
        orNull { session { remote.transaction(token, ref.transactionRemoteId) } }
            ?.pictures?.firstNotNullOfOrNull { SignedUrls.token(it.originalUrl) }

    /** File e riga insieme, anche se il giro viene annullato a metà. */
    private suspend fun save(dao: CachedImageDao, path: String, kind: String, ref: PictureRef?, bytes: ByteArray) =
        withContext(NonCancellable) {
            store.write(path, bytes)
            dao.upsert(CachedImageEntity(path, kind, ref?.transactionRemoteId, ref?.transactionTime, bytes.size.toLong(), clock()))
        }

    /** Il server ha rifiutato il token di sessione (non quello di un'immagine). */
    private class SessionRejected : Exception()

    private suspend fun <T> session(block: suspend () -> T): T = try {
        block()
    } catch (_: EzbException.Unauthorized) {
        throw SessionRejected()
    }

    /** null se il server rifiuta questa sola richiesta; rete assente e sessione rifiutata risalgono. */
    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (_: EzbException.Unauthorized) {
        null
    } catch (_: EzbException.Api) {
        null
    } catch (_: EzbException.UnexpectedResponse) {
        null
    }
}

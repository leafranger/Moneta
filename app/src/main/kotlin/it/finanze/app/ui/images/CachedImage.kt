package it.finanze.app.ui.images

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import it.finanze.app.data.local.ImageKind
import it.finanze.app.images.ImageStore
import it.finanze.app.session.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** L'archivio delle immagini, fornito dalla shell; null fuori dalla shell (anteprime, test). */
val LocalImageStore = staticCompositionLocalOf<ImageStore?> { null }

/** Stato della sessione e giorni di conservazione delle foto, forniti dalla shell, per spiegare le foto mancanti nel modulo. */
val LocalSessionStatus = staticCompositionLocalOf<SessionStatus> { SessionStatus.None }
val LocalPhotoRetentionDays = staticCompositionLocalOf { 60 }

/** Percorsi delle foto presenti nell'archivio, riletti a ogni cambio di [ImageStore.version]; vuoto fuori dalla shell. */
@Composable
fun rememberSavedPicturePaths(): Set<String> {
    val store = LocalImageStore.current ?: return emptySet()
    val version by store.version.collectAsState()
    val paths by produceState(emptySet<String>(), store, version) {
        value = withContext(Dispatchers.IO) { store.paths(ImageKind.PICTURE) }
    }
    return paths
}

/** Lato del sottocampionamento: la potenza di 2 più grande che lascia il lato lungo almeno [maxPx]. */
internal fun sampleSizeFor(width: Int, height: Int, maxPx: Int): Int {
    var sample = 1
    val lato = maxOf(width, height)
    while (maxPx > 0 && lato / (sample * 2) >= maxPx) sample *= 2
    return sample
}

/**
 * Se una decodifica iniziata alla versione [avvio] dell'archivio può entrare nella memoria: solo se l'archivio
 * non è cambiato nel frattempo (una chiusura, cioè un blocco, fa crescere la versione).
 */
internal fun puoEntrareInMemoria(avvio: Int, adesso: Int): Boolean = avvio == adesso

/** Immagini già decodificate, per percorso e dimensione; si svuota al blocco (vedi [clear]). */
object ImageMemory {
    private const val BYTES = 24 * 1024 * 1024
    private val cache = object : LruCache<String, ImageBitmap>(BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, bitmap: ImageBitmap) {
        cache.put(key, bitmap)
    }
    fun clear() = cache.evictAll()
}

/**
 * L'immagine salvata in [path], decifrata e decodificata fuori dal thread principale con lato lungo
 * al più circa [maxPx]. null finché non c'è, se manca o se l'archivio è chiuso. Si rilegge a ogni
 * cambio di [ImageStore.version]. La memoria delle immagini si svuota solo al blocco ([ImageMemory.clear]).
 */
@Composable
fun rememberCachedImage(path: String, maxPx: Int): ImageBitmap? {
    val store = LocalImageStore.current ?: return null
    val version by store.version.collectAsState()
    val key = "$path@$maxPx"
    val state: State<ImageBitmap?> = produceState(ImageMemory.get(key), key, version, store) {
        val avvio = store.version.value
        val bitmap = withContext(Dispatchers.IO) {
            val bytes = store.read(path) ?: return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxPx) }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
        }
        // Archivio chiuso o cambiato mentre si decodificava: niente in memoria e niente da mostrare
        val valida = bitmap != null && puoEntrareInMemoria(avvio, store.version.value)
        if (valida) ImageMemory.put(key, bitmap!!)
        value = bitmap.takeIf { valida }
    }
    return state.value
}

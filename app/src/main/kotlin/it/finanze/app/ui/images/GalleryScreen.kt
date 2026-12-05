package it.finanze.app.ui.images

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.theme.LocalReducedMotion
import kotlin.math.abs
import kotlin.math.roundToInt

private const val ZOOM_MAX = 5f
private const val ZOOM_DOPPIO_TOCCO = 2.5f
private val SOGLIA_CHIUSURA = 120.dp

/**
 * Le foto di una transazione a schermo intero: si sfogliano di lato, si ingrandiscono da 1× a 5× (pizzico;
 * doppio tocco 1× ↔ 2,5×) e si chiudono con "Chiudi", con Back (a cura di chi la mostra) o trascinando
 * verso il basso a 1×. Con "Animazioni ridotte" il trascinamento non muove l'immagine.
 */
@Composable
fun GalleryScreen(paths: List<String>, start: Int, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val pager = rememberPagerState(initialPage = start.coerceIn(0, (paths.size - 1).coerceAtLeast(0))) { paths.size }
    val ridotte = LocalReducedMotion.current
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val lato = with(density) { maxOf(config.screenWidthDp, config.screenHeightDp).dp.toPx() }.roundToInt()
    val soglia = with(density) { SOGLIA_CHIUSURA.toPx() }
    var ingrandita by remember { mutableStateOf(false) }
    var trascinamento by remember { mutableFloatStateOf(0f) }
    val sfondo = 1f - (abs(trascinamento) / (soglia * 3)).coerceIn(0f, 0.6f)

    Box(modifier.fillMaxSize().background(Color.Black.copy(alpha = sfondo))) {
        HorizontalPager(
            pager,
            Modifier.fillMaxSize().pointerInput(ingrandita) {
                if (ingrandita) return@pointerInput
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (trascinamento > soglia) onClose()
                        trascinamento = 0f
                    },
                    onDragCancel = { trascinamento = 0f },
                ) { _, dy -> trascinamento = (trascinamento + dy).coerceAtLeast(0f) }
            },
            userScrollEnabled = !ingrandita,
            key = { paths[it] + it },
        ) { i ->
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = if (ridotte) 0f else trascinamento }) {
                FotoZoom(paths[i], i, paths.size, lato, isCurrent = pager.currentPage == i, onZoomed = { ingrandita = it })
            }
        }
        Row(
            Modifier.safeDrawingPadding().fillMaxWidth().align(Alignment.TopCenter).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${pager.currentPage + 1} / ${paths.size}", color = Color.White, modifier = Modifier.weight(1f).padding(start = 16.dp))
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Chiudi", tint = Color.White) }
        }
    }
}

/** Una pagina: l'immagine con zoom e spostamento; senza immagine un segnaposto. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FotoZoom(path: String, indice: Int, totale: Int, maxPx: Int, isCurrent: Boolean, onZoomed: (Boolean) -> Unit) {
    val immagine = rememberCachedImage(path, maxPx)
    var scala by remember { mutableFloatStateOf(1f) }
    var spostamento by remember { mutableStateOf(Offset.Zero) }
    var misura by remember { mutableStateOf(IntSize.Zero) }

    fun contenuto(o: Offset, s: Float): Offset {
        val mx = misura.width * (s - 1f) / 2f
        val my = misura.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }
    // Il gesto del doppio tocco vive in pointerInput(Unit): deve leggere i valori correnti, non quelli della prima composizione
    val corrente by rememberUpdatedState(isCurrent)
    val segnalaZoom by rememberUpdatedState(onZoomed)

    fun imposta(s: Float, o: Offset) {
        scala = s.coerceIn(1f, ZOOM_MAX)
        spostamento = if (scala <= 1f) Offset.Zero else contenuto(o, scala)
        if (corrente) segnalaZoom(scala > 1f)
    }

    val stato = rememberTransformableState { zoom, pan, _ -> imposta(scala * zoom, spostamento + pan * scala) }
    Box(
        Modifier.fillMaxSize().onSizeChanged { misura = it }
            .transformable(stato, canPan = { scala > 1f })
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { imposta(if (scala > 1f) 1f else ZOOM_DOPPIO_TOCCO, Offset.Zero) })
            }
            .semantics { contentDescription = "Foto ${indice + 1} di $totale" },
        contentAlignment = Alignment.Center,
    ) {
        if (immagine != null) {
            Image(
                immagine, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scala
                    scaleY = scala
                    translationX = spostamento.x
                    translationY = spostamento.y
                },
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Image, contentDescription = null, tint = Color.White.copy(alpha = 0.6f))
                Text("Foto non disponibile sul telefono", color = Color.White.copy(alpha = 0.6f))
            }
        }
    }
}

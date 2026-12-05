package it.finanze.app.ui.draft

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import it.finanze.app.draft.engine.OcrLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaMotion

private const val SCAN_MS = 2200

/** Lato lungo massimo della foto mostrata: basta per lo schermo e non pesa in memoria. */
private const val DISPLAY_PX = 1600

/** La foto ridotta a una potenza di 2 vicina a [DISPLAY_PX], con la larghezza dell'originale; null se illeggibile. */
private fun decodeForDisplay(photo: ByteArray): Pair<Bitmap, Int>? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(photo, 0, photo.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= DISPLAY_PX) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(photo, 0, photo.size, BitmapFactory.Options().apply { inSampleSize = sample })
    return bitmap?.let { it to bounds.outWidth }
}

/**
 * La foto dello scontrino: durante la lettura una linea lime la scorre e le righe capite si accendono di viola, sui
 * riquadri dell'OCR scalati alla foto. Quando arrivano le righe della bozza ([compact]) la foto sale e sfuma; con le
 * animazioni ridotte resta solo la dissolvenza.
 */
@Composable
fun ReceiptScan(photo: ByteArray, ocrLines: List<OcrLine>, lit: Set<Int>, scanning: Boolean, compact: Boolean, modifier: Modifier = Modifier) {
    val decoded by produceState<Pair<Bitmap, Int>?>(null, photo) { value = withContext(Dispatchers.Default) { decodeForDisplay(photo) } }
    val (bitmap, sourceWidth) = decoded ?: return
    val reduced = LocalReducedMotion.current
    val purple = MaterialTheme.colorScheme.primary
    val lime = MaterialTheme.colorScheme.secondary
    val height by animateDpAsState(
        if (compact) 110.dp else 300.dp,
        if (reduced) snap() else tween(MonetaMotion.Standard * 2),
        label = "altezza foto",
    )
    val alpha by animateFloatAsState(if (compact) 0.3f else 1f, tween(MonetaMotion.Standard), label = "foto")
    val scan = if (scanning && !reduced) {
        rememberInfiniteTransition(label = "scansione").animateFloat(
            0f, 1f, infiniteRepeatable(tween(SCAN_MS, easing = LinearEasing), RepeatMode.Restart), label = "linea",
        ).value
    } else {
        null
    }
    Box(modifier.fillMaxWidth().height(height).graphicsLayer { this.alpha = alpha }, contentAlignment = Alignment.TopCenter) {
        Image(
            bitmap.asImageBitmap(),
            contentDescription = "Foto dello scontrino",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .aspectRatio(bitmap.width.toFloat() / bitmap.height)
                .graphicsLayer { if (!compact && !reduced) rotationZ = -1.2f }
                .clip(RoundedCornerShape(6.dp))
                .drawWithContent {
                    drawContent()
                    // i riquadri dell'OCR sono in pixel della foto intera, non di quella ridotta
                    val k = size.width / sourceWidth
                    for (i in lit) {
                        val box = ocrLines.getOrNull(i)?.box ?: continue
                        val topLeft = Offset(box.left * k, box.top * k)
                        val boxSize = Size(box.width() * k, box.height() * k)
                        val r = CornerRadius(3.dp.toPx())
                        drawRoundRect(purple.copy(alpha = 0.2f), topLeft, boxSize, r)
                        drawRoundRect(purple, topLeft, boxSize, r, style = Stroke(1.5.dp.toPx()))
                    }
                    if (scan != null) {
                        val y = scan * size.height
                        drawRect(lime.copy(alpha = 0.35f), Offset(0f, y - 6.dp.toPx()), Size(size.width, 12.dp.toPx()))
                        drawRect(lime, Offset(0f, y - 1.5.dp.toPx()), Size(size.width, 3.dp.toPx()))
                    }
                },
        )
    }
}

package it.finanze.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaMotion
import it.finanze.app.ui.theme.MonetaTheme
import kotlinx.coroutines.delay

/**
 * Stato della conferma di salvataggio con "Annulla". [undoSeconds] arriva da `UserPrefs.undoSeconds`.
 * Un nuovo [show] sostituisce la conferma precedente e fa ripartire il tempo.
 *
 * Ogni conferma ha una scadenza assoluta su [clock] (millisecondi, monotono): se la conferma torna
 * a vedersi dopo un cambio di scheda o una rotazione, resta solo il tempo rimasto, non uno nuovo.
 */
@Stable
class SaveSnackbarState(
    val undoSeconds: Int = 5,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {

    /** Conferma mostrata; [id] distingue due conferme con lo stesso testo; [deadline] è la scadenza su clock. */
    class Item internal constructor(
        val id: Long,
        val message: String,
        internal val deadline: Long,
        internal val onUndo: () -> Unit,
    )

    private var prossimoId = 0L

    var current: Item? by mutableStateOf(null)
        private set

    fun show(message: String, onUndo: () -> Unit) {
        current = Item(++prossimoId, message, clock() + undoSeconds * 1000L, onUndo)
    }

    /** Millisecondi che restano per annullare [item]; 0 se è scaduta. */
    fun remainingMs(item: Item): Long = (item.deadline - clock()).coerceAtLeast(0)

    /** Annulla il salvataggio mostrato (una volta sola, e solo entro la scadenza) e chiude la conferma. */
    fun undo() {
        val item = current ?: return
        current = null
        if (remainingMs(item) > 0) item.onUndo()
    }

    fun dismiss() {
        current = null
    }

    /** Chiude [item] se è ancora quello mostrato (scadenza del tempo per annullare). */
    internal fun expire(item: Item) {
        if (current?.id == item.id) current = null
    }
}

/** Annuncio per TalkBack di un salvataggio: il testo della conferma seguito da "salvato". */
fun savedAnnouncement(message: String): String = "$message salvato"

private val UscitaMorbida = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private const val INGRESSO_MS = 450

/** Conferma di salvataggio: sale dal basso, la spunta lime scatta con una rotazione, "Annulla" a destra. */
@Composable
fun SaveSnackbar(state: SaveSnackbarState, modifier: Modifier = Modifier) {
    val ridotte = LocalReducedMotion.current
    val item = state.current
    // L'ultima conferma resta visibile durante l'uscita.
    val ultima = remember { arrayOfNulls<SaveSnackbarState.Item>(1) }
    if (item != null) ultima[0] = item

    if (item != null) {
        // Solo il tempo rimasto: tornando sulla scheda una conferma vecchia non riparte da capo
        LaunchedEffect(item.id) {
            val resto = state.remainingMs(item)
            if (resto > 0) delay(resto)
            state.expire(item)
        }
    }

    AnimatedVisibility(
        // Già scaduta (es. dopo una rotazione): non si rimostra nemmeno per un attimo
        visible = item != null && state.remainingMs(item) > 0,
        modifier = modifier,
        enter = if (ridotte) {
            fadeIn(tween(MonetaMotion.Fast))
        } else {
            fadeIn(tween(INGRESSO_MS, easing = UscitaMorbida)) +
                slideInVertically(tween(INGRESSO_MS, easing = UscitaMorbida)) { it / 3 } +
                scaleIn(tween(INGRESSO_MS, easing = UscitaMorbida), initialScale = 0.96f)
        },
        exit = if (ridotte) {
            fadeOut(tween(MonetaMotion.Fast))
        } else {
            fadeOut(tween(250)) + slideOutVertically(tween(250)) { it / 6 }
        },
    ) {
        val voce = ultima[0] ?: return@AnimatedVisibility
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Row(
                Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Spunta(voce.id, ridotte)
                Text(
                    voce.message,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    // TalkBack annuncia "Caffè · 1,20 € salvato"; a vista resta il testo breve
                    modifier = Modifier
                        .weight(1f)
                        .semantics { contentDescription = savedAnnouncement(voce.message) },
                )
                TextButton(
                    onClick = state::undo,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inversePrimary),
                ) {
                    Text("Annulla", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Spunta lime che "scatta": da scala 0 e −30° a riposo, con una molla smorzata ~0,5. */
@Composable
private fun Spunta(id: Long, ridotte: Boolean) {
    val p = remember(id) { Animatable(if (ridotte) 1f else 0f) }
    LaunchedEffect(id) {
        if (ridotte) return@LaunchedEffect
        delay(120)
        p.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f))
    }
    Box(
        Modifier
            .size(24.dp)
            .graphicsLayer {
                scaleX = p.value
                scaleY = p.value
                rotationZ = -30f * (1f - p.value)
            }
            .background(MaterialTheme.colorScheme.secondary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondary, modifier = Modifier.size(16.dp))
    }
}

@Preview
@Composable
private fun SaveSnackbarPreview() {
    val stato = remember { SaveSnackbarState().apply { show("Caffè · −1,20 €") {} } }
    MonetaTheme {
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            SaveSnackbar(stato)
        }
    }
}

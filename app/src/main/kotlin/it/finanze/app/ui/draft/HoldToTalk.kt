package it.finanze.app.ui.draft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private val LOCK_DISTANCE = 80.dp
private val CANCEL_DISTANCE = 100.dp

/**
 * Riga del microfono sotto il campo della frase: "Tieni premuto per parlare" a riposo; durante l'ascolto
 * il punto rosso con il tempo e "‹ Scorri per annullare". Il microfono (56 dp, a destra) si tiene premuto:
 * scorrendo in su verso il lucchetto si blocca e diventa "Stop", scorrendo a sinistra si annulla.
 * Con [reducedMotion] lucchetto e microfono usano solo dissolvenze. [highlight] mette il microfono in evidenza.
 */
@Composable
fun HoldToTalk(
    ui: DictationUi,
    reducedMotion: Boolean,
    onPress: () -> Unit,
    onLock: () -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
) {
    val haptic = LocalHapticFeedback.current
    val lockPx = with(LocalDensity.current) { LOCK_DISTANCE.toPx() }
    var holding by remember { mutableStateOf(false) }
    var dragUp by remember { mutableFloatStateOf(0f) }
    val locked by rememberUpdatedState(ui.locked)
    val press by rememberUpdatedState(onPress)
    val lock by rememberUpdatedState(onLock)
    val release by rememberUpdatedState(onRelease)
    val cancel by rememberUpdatedState(onCancel)
    val stop by rememberUpdatedState(onStop)

    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(ui.listening) {
        seconds = 0
        while (ui.listening) {
            delay(1_000)
            seconds++
        }
    }

    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.weight(1f).height(56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.listening) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                Text("%d:%02d".format(seconds / 60, seconds % 60), style = MaterialTheme.typography.bodyMedium)
                if (!ui.locked) {
                    Spacer(Modifier.weight(1f))
                    Text("‹ Scorri per annullare", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Text(
                    "Tieni premuto per parlare",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Il lucchetto sale verso il dito mentre trascina; con le animazioni ridotte si accende soltanto
            val progress = (dragUp / lockPx).coerceIn(0f, 1f)
            AnimatedVisibility(
                visible = holding && !ui.locked,
                enter = if (reducedMotion) fadeIn() else fadeIn() + slideInVertically { it / 2 },
                exit = if (reducedMotion) fadeOut() else fadeOut() + slideOutVertically { it / 2 },
            ) {
                Icon(
                    Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(24.dp)
                        .offset { IntOffset(0, if (reducedMotion) 0 else (-progress * 16.dp.toPx()).toInt()) }
                        .alpha(0.5f + progress / 2),
                )
            }
            Spacer(Modifier.height(8.dp))
            val grow by animateFloatAsState(if (holding && !reducedMotion) 1.15f else 1f, label = "microfono")
            val active = ui.listening || holding || highlight
            Surface(
                shape = CircleShape,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .size(56.dp)
                    .scale(grow)
                    .semantics {
                        contentDescription = if (ui.locked) "Stop" else "Tieni premuto per parlare"
                        // Con TalkBack non si tiene premuto: un tocco ascolta bloccato, il successivo ferma
                        onClick(label = if (ui.locked) "Stop" else "Parla") {
                            if (locked) {
                                stop()
                            } else {
                                press()
                                lock()
                                release()
                            }
                            true
                        }
                    }
                    .pointerInput(Unit) {
                        val cancelPx = CANCEL_DISTANCE.toPx()
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            if (locked) {
                                // Bloccato: un tocco ferma
                                do {
                                    val event = awaitPointerEvent()
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                                stop()
                                return@awaitEachGesture
                            }
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            press()
                            holding = true
                            dragUp = 0f
                            var phase = HoldPhase.HOLDING
                            try {
                                while (phase == HoldPhase.HOLDING) {
                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                    change.consume()
                                    if (!change.pressed) break
                                    val up = down.position.y - change.position.y
                                    dragUp = up.coerceAtLeast(0f)
                                    phase = nextHoldPhase(phase, up, down.position.x - change.position.x, lockPx, cancelPx)
                                    when (phase) {
                                        HoldPhase.LOCKED -> lock()
                                        HoldPhase.CANCELLED -> cancel()
                                        else -> Unit
                                    }
                                }
                            } finally {
                                // Bloccato, il rilascio non ferma: Dictation lo sa
                                if (phase != HoldPhase.CANCELLED) release()
                                holding = false
                                dragUp = 0f
                            }
                        }
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(if (ui.locked) Icons.Rounded.Stop else Icons.Rounded.Mic, contentDescription = null)
                }
            }
            if (ui.locked) Text("Stop", style = MaterialTheme.typography.labelSmall)
        }
    }
}

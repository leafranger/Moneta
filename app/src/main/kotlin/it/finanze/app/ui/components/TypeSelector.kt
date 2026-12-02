package it.finanze.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaMotion
import it.finanze.app.ui.theme.MonetaTheme
import it.finanze.app.ui.theme.colors
import kotlin.math.abs

/** Tipo di transazione nel selettore; [code] è il tipo di ezBookkeeping. */
enum class TxKind(val code: Int, val label: String) {
    EXPENSE(3, "Uscita"),
    INCOME(2, "Entrata"),
    TRANSFER(4, "Trasferim."),
}

/**
 * Tipo che segue un trascinamento orizzontale di [deltaX] pixel: verso sinistra il successivo,
 * verso destra il precedente; sotto [threshold] o oltre gli estremi resta [current].
 */
fun nextKind(current: TxKind, deltaX: Float, threshold: Float): TxKind {
    if (abs(deltaX) < threshold) return current
    val passo = if (deltaX < 0) 1 else -1
    return TxKind.entries.getOrNull(current.ordinal + passo) ?: current
}

/** Trascinando in orizzontale oltre 72 dp si passa al tipo adiacente. */
fun Modifier.swipeToChangeKind(current: TxKind, onSelect: (TxKind) -> Unit): Modifier =
    pointerInput(current, onSelect) {
        val soglia = 72.dp.toPx()
        var totale = 0f
        detectHorizontalDragGestures(
            onDragStart = { totale = 0f },
            onDragEnd = {
                val nuovo = nextKind(current, totale, soglia)
                if (nuovo != current) onSelect(nuovo)
            },
            onHorizontalDrag = { change, dx ->
                change.consume()
                totale += dx
            },
        )
    }

/** Selettore a pillola Uscita / Entrata / Trasferimento; l'indicatore scivola con una molla. */
@Composable
fun TypeSelector(selected: TxKind, onSelect: (TxKind) -> Unit, modifier: Modifier = Modifier) {
    val ridotte = LocalReducedMotion.current
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(4.dp),
    ) {
        val larghezza = maxWidth / TxKind.entries.size
        val x by animateDpAsState(
            targetValue = larghezza * selected.ordinal,
            animationSpec = if (ridotte) snap() else MonetaMotion.spring(),
            label = "indicatore tipo",
        )
        val riempimento by animateColorAsState(
            targetValue = selected.colors().fill,
            animationSpec = if (ridotte) snap() else tween(400),
            label = "colore indicatore",
        )
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier
                    .offset { IntOffset(x.roundToPx(), 0) }
                    .width(larghezza)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(riempimento),
            )
        }
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            TxKind.entries.forEach { tipo ->
                val scelto = tipo == selected
                val colore by animateColorAsState(
                    targetValue = if (scelto) tipo.colors().onFill else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = tween(MonetaMotion.Fast),
                    label = "testo tipo",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .selectable(selected = scelto, role = Role.Tab, onClick = { onSelect(tipo) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        tipo.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (scelto) FontWeight.SemiBold else FontWeight.Normal,
                        color = colore,
                    )
                }
            }
        }
    }
}

@Preview
@Composable
private fun TypeSelectorPreview() {
    MonetaTheme {
        var tipo by remember { mutableStateOf(TxKind.EXPENSE) }
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            TypeSelector(tipo, { tipo = it }, Modifier.swipeToChangeKind(tipo) { tipo = it })
        }
    }
}

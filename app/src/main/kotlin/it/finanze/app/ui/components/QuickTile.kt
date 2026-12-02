package it.finanze.app.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.domain.IconKey
import it.finanze.app.domain.QuickEntry
import it.finanze.app.ui.formatCents
import it.finanze.app.ui.theme.AmountStyle
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.theme.MonetaMotion
import it.finanze.app.ui.theme.MonetaTheme
import it.finanze.app.ui.theme.colors

/**
 * Importo della tessera: uscite con il meno tipografico, entrate con "+", trasferimenti senza segno;
 * importo variabile con "~" e il valore tipico, oppure "importo…" se non c'è.
 */
fun tileAmountText(entry: QuickEntry): String {
    val fisso = entry.amountCents
    return when {
        fisso != null -> when (entry.type) {
            TxKind.EXPENSE.code -> formatCents(-fisso, signed = true)
            TxKind.INCOME.code -> formatCents(fisso, signed = true)
            else -> formatCents(fisso)
        }
        entry.typicalCents != null -> "~" + formatCents(entry.typicalCents)
        else -> "importo…"
    }
}

/**
 * Tessera "abituale". Alla pressione si comprime (scala 0,95); quando [flash] cambia (salvataggio
 * avvenuto) il bordo pulsa in lime per 600 ms con una vibrazione di conferma.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QuickTile(
    entry: QuickEntry,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    flash: Int = 0,
) {
    val ridotte = LocalReducedMotion.current
    val view = LocalView.current
    val sorgente = remember { MutableInteractionSource() }
    val premuta by sorgente.collectIsPressedAsState()
    val scala by animateFloatAsState(
        targetValue = if (premuta && !ridotte) 0.95f else 1f,
        animationSpec = MonetaMotion.spring(),
        label = "scala tessera",
    )
    val sfondo by animateColorAsState(
        targetValue = if (premuta) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(MonetaMotion.Fast),
        label = "sfondo tessera",
    )
    val impulso = remember { Animatable(0f) }
    LaunchedEffect(flash) {
        if (flash == 0) return@LaunchedEffect
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        if (ridotte) {
            impulso.snapTo(1f)
            impulso.animateTo(0f, tween(MonetaMotion.Fast))
        } else {
            impulso.snapTo(0f)
            impulso.animateTo(0f, keyframes {
                durationMillis = MonetaMotion.Chart
                1f at 180
            })
        }
    }
    val forma = MaterialTheme.shapes.medium
    Column(
        modifier
            .graphicsLayer { scaleX = scala; scaleY = scala }
            .then(
                if (impulso.value > 0f) {
                    Modifier.border((3 * impulso.value).dp, MaterialTheme.colorScheme.secondary.copy(alpha = impulso.value), forma)
                } else {
                    Modifier
                },
            )
            .clip(forma)
            .background(sfondo)
            .combinedClickable(
                interactionSource = sorgente,
                indication = ripple(),
                onLongClickLabel = "Altre azioni",
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(entry.icon.vector(), contentDescription = null, tint = MonetaColors.Accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(6.dp))
        Text(
            entry.label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            entry.place.orEmpty(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        val variabile = entry.amountCents == null && entry.typicalCents == null
        Text(
            tileAmountText(entry),
            style = if (variabile) MaterialTheme.typography.bodyMedium else AmountStyle.copy(fontSize = 19.sp),
            color = when {
                variabile -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> TxKind.entries.firstOrNull { it.code == entry.type }?.colors()?.text ?: MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
        )
    }
}

@Preview
@Composable
private fun QuickTilePreview() {
    fun voce(label: String, place: String, icon: IconKey, type: Int, amount: Long?, typical: Long?) = QuickEntry(
        key = label, label = label, place = place, icon = icon, type = type, categoryId = "c",
        sourceAccountId = "a", destinationAccountId = null, tagIds = emptyList(),
        amountCents = amount, typicalCents = typical, directSave = amount != null, pinned = false,
    )
    MonetaTheme {
        Row(
            Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QuickTile(voce("Caffè", "Bar Centrale", IconKey.CAFE, 3, 120, null), {}, {}, Modifier.width(140.dp))
            QuickTile(voce("Spesa", "Conad", IconKey.GROCERY, 3, null, 2500), {}, {}, Modifier.width(140.dp))
            QuickTile(voce("Stipendio", "PostePay", IconKey.SALARY, 2, 135000, null), {}, {}, Modifier.width(140.dp))
        }
    }
}

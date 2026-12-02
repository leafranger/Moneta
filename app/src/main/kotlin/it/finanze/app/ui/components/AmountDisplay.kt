package it.finanze.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.ui.formatCents
import it.finanze.app.ui.theme.AmountStyle
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaMotion
import it.finanze.app.ui.theme.MonetaTheme
import kotlin.math.roundToLong

private const val SALTO_MS = 220
private val UscitaDecisa = CubicBezierEasing(0.3f, 1.5f, 0.5f, 1f)

/** Oltre questa lunghezza l'importo passa a displaySmall per restare su una riga. */
private const val LUNGHEZZA_MAX_GRANDE = 8

/**
 * Importo digitato al tastierino, in grande; a ogni cambio il numero entra con un piccolo salto.
 * [sign] (− + ⇄) va davanti, nel colore [signColor] del tipo di movimento.
 */
@Composable
fun AmountDisplay(
    text: String,
    isZero: Boolean,
    modifier: Modifier = Modifier,
    sign: String? = null,
    signColor: Color = Color.Unspecified,
) {
    val ridotte = LocalReducedMotion.current
    val salto = remember { Animatable(1f) }
    var ultimo by remember { mutableStateOf(text) }
    LaunchedEffect(text) {
        if (text == ultimo) return@LaunchedEffect
        ultimo = text
        salto.snapTo(0f)
        salto.animateTo(1f, if (ridotte) tween(MonetaMotion.Fast) else tween(SALTO_MS, easing = UscitaDecisa))
    }
    val stile = if (text.length > LUNGHEZZA_MAX_GRANDE) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayLarge
    Row(
        modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = "$text euro" },
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (sign != null) {
            Text(
                sign,
                style = stile.copy(fontSize = if (sign == "⇄") 30.sp else 40.sp, lineHeight = 44.sp),
                fontWeight = FontWeight.Bold,
                color = signColor,
                maxLines = 1,
                modifier = Modifier.alignByBaseline(),
            )
        }
        Text(
            text,
            style = stile,
            color = if (isZero) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .alignByBaseline()
                .graphicsLayer {
                    val p = salto.value
                    alpha = 0.6f + 0.4f * p.coerceIn(0f, 1f)
                    if (!ridotte) {
                        translationY = (1f - p) * 4.dp.toPx()
                        val s = 0.97f + 0.03f * p
                        scaleX = s
                        scaleY = s
                    }
                },
        )
        Text(
            "€",
            style = stile.copy(fontSize = 26.sp, lineHeight = 30.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.alignByBaseline(),
        )
    }
}

/**
 * Importo che scorre fino al nuovo valore quando [cents] cambia (es. il totale "Oggi" dopo un salvataggio).
 * Con [signNegative] un valore sotto zero mostra il meno (es. un patrimonio negativo).
 */
@Composable
fun AnimatedAmount(cents: Long, style: TextStyle, modifier: Modifier = Modifier, signNegative: Boolean = false) {
    val ridotte = LocalReducedMotion.current
    var da by remember { mutableLongStateOf(cents) }
    var a by remember { mutableLongStateOf(cents) }
    val avanzamento = remember { Animatable(1f) }
    val mostrato = da + ((a - da) * avanzamento.value.toDouble()).roundToLong()
    LaunchedEffect(cents) {
        if (cents == a) return@LaunchedEffect
        da = mostrato
        a = cents
        if (ridotte) {
            avanzamento.snapTo(1f)
        } else {
            avanzamento.snapTo(0f)
            avanzamento.animateTo(1f, tween(MonetaMotion.Standard))
        }
    }
    Text(
        formatCents(mostrato, signed = signNegative && mostrato < 0),
        style = style,
        maxLines = 1,
        modifier = modifier.clearAndSetSemantics { contentDescription = formatCents(cents, signed = signNegative && cents < 0) },
    )
}

@Preview
@Composable
private fun AmountDisplayPreview() {
    MonetaTheme {
        Column(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            AmountDisplay("0", isZero = true)
            AmountDisplay("12,5", isZero = false)
            AnimatedAmount(1234_56, AmountStyle)
        }
    }
}

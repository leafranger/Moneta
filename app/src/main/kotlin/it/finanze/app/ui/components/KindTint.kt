package it.finanze.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.theme.KindColors
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaMotion
import it.finanze.app.ui.theme.colors

/** Durata del passaggio di colore fra i tipi (spec §14.2). */
private const val CAMBIO_TIPO_MS = 400

/** I colori del [kind], animati nel passaggio da un tipo all'altro (breve con le animazioni ridotte). */
@Composable
fun animatedKindColors(kind: TxKind): KindColors {
    val passaggio = tween<Color>(if (LocalReducedMotion.current) MonetaMotion.Fast else CAMBIO_TIPO_MS)
    val colori = kind.colors()
    val fill by animateColorAsState(colori.fill, passaggio, label = "colore tipo")
    val onFill by animateColorAsState(colori.onFill, passaggio, label = "testo su colore tipo")
    val text by animateColorAsState(colori.text, passaggio, label = "testo del tipo")
    val glow by animateColorAsState(colori.glow, passaggio, label = "alone tipo")
    return KindColors(fill, onFill, text, glow)
}

/** Alone radiale del colore del tipo, in alto: da mettere dietro al contenuto. */
@Composable
fun TypeGlow(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(320.dp)
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(color, Color.Transparent),
                        center = Offset(size.width / 2, 0f),
                        radius = size.width * 0.85f,
                    ),
                )
            },
    )
}

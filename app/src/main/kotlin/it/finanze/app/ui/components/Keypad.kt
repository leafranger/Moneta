package it.finanze.app.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaMotion
import it.finanze.app.ui.theme.MonetaTheme

private val righe = listOf("123", "456", "789", ",0")

/** Tastierino importi 3×4: cifre, virgola e cancella. Tasti alti 52 dp, vibrazione da tastiera. */
@Composable
fun Keypad(onKey: (Char) -> Unit, onBackspace: () -> Unit, modifier: Modifier = Modifier) {
    val view = LocalView.current
    fun tocco(azione: () -> Unit) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        azione()
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        righe.forEach { riga ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                riga.forEach { c ->
                    Tasto(Modifier.weight(1f), descrizione = if (c == ',') "virgola" else null, onClick = { tocco { onKey(c) } }) {
                        Text(c.toString(), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, fontWeight = FontWeight.Medium))
                    }
                }
                if (riga.length == 2) {
                    Tasto(Modifier.weight(1f), descrizione = "Cancella", onClick = { tocco(onBackspace) }) {
                        Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = null)
                    }
                }
            }
        }
    }
}

@Composable
private fun Tasto(
    modifier: Modifier,
    descrizione: String?,
    onClick: () -> Unit,
    contenuto: @Composable () -> Unit,
) {
    val ridotte = LocalReducedMotion.current
    val sorgente = remember { MutableInteractionSource() }
    val premuto by sorgente.collectIsPressedAsState()
    val scala by animateFloatAsState(
        targetValue = if (premuto && !ridotte) 0.94f else 1f,
        animationSpec = tween(120),
        label = "scala tasto",
    )
    val sfondo by animateColorAsState(
        targetValue = if (premuto) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
        animationSpec = tween(MonetaMotion.Fast),
        label = "sfondo tasto",
    )
    val forma = RoundedCornerShape(14.dp)
    Box(
        modifier
            .height(52.dp)
            .graphicsLayer { scaleX = scala; scaleY = scala }
            .clip(forma)
            .background(sfondo)
            .clickable(interactionSource = sorgente, indication = null, onClick = onClick)
            .then(if (descrizione != null) Modifier.semantics { contentDescription = descrizione } else Modifier),
        contentAlignment = Alignment.Center,
    ) { contenuto() }
}

@Preview
@Composable
private fun KeypadPreview() {
    MonetaTheme {
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            Keypad(onKey = {}, onBackspace = {})
        }
    }
}

package it.finanze.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import it.finanze.app.domain.EzbIcons

/** I colori pronti per una persona, leggibili sul fondo scuro; il primo (bianco) è il predefinito. */
val PERSON_COLORS = listOf("FFFFFF", "A98BFF", "C6F432", "F0905E", "00A888", "338CED", "E24D8B", "D28E05", "9887EF", "FF7A7A")

/** Saturazione e luminosità dei colori scelti con la tinta: vivi ma leggibili sul fondo scuro. */
private const val SATURAZIONE = 0.6f
private const val LUMINOSITA = 1f

/** Colore Compose di un esadecimale valido; null se non lo è. */
private fun coloreDi(hex: String): Color? = EzbIcons.color(hex)?.let { Color(it) } ?: Color.Black.takeIf { hex == "000000" }

/** Tinta (0–360) di un esadecimale; 0 se non è valido. */
private fun tintaDi(hex: String): Float {
    val c = coloreDi(hex) ?: return 0f
    val hsv = FloatArray(3)
    android.graphics.Color.RGBToHSV((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt(), hsv)
    return hsv[0]
}

/** Esadecimale (6 cifre, maiuscolo) della tinta [tinta]. */
private fun esadecimaleDi(tinta: Float): String =
    "%06X".format(android.graphics.Color.HSVToColor(floatArrayOf(tinta, SATURAZIONE, LUMINOSITA)) and 0xFFFFFF)

private val Arcobaleno = Brush.sweepGradient(
    listOf(Color(0xFFFF7A7A), Color(0xFFD28E05), Color(0xFFC6F432), Color(0xFF00A888), Color(0xFF338CED), Color(0xFFA98BFF), Color(0xFFFF7A7A)),
)

/**
 * Colore della persona (spec 3b.2 §5.4): [PERSON_COLORS] più "Personalizzato", con il cursore della tinta, l'anteprima e
 * il codice esadecimale a 6 cifre. [onColor] riceve l'esadecimale senza #, anche a metà mentre lo si scrive.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPicker(color: String, onColor: (String) -> Unit, modifier: Modifier = Modifier) {
    var personalizzato by rememberSaveable { mutableStateOf(color !in PERSON_COLORS) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PERSON_COLORS.forEach { hex ->
                Campione(
                    Modifier.background(coloreDi(hex) ?: Color.White, CircleShape),
                    selected = !personalizzato && color == hex,
                    descrizione = "Colore $hex",
                    onClick = {
                        personalizzato = false
                        onColor(hex)
                    },
                )
            }
            Campione(Modifier.background(Arcobaleno, CircleShape), selected = personalizzato, descrizione = "Personalizzato", onClick = { personalizzato = true }) {
                if (!personalizzato) Icon(Icons.Rounded.Palette, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
            }
        }
        if (personalizzato) {
            val valido = color.length == 6 && coloreDi(color) != null
            val tinta = remember(color) { tintaDi(color) }
            Text("Tinta", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(value = tinta, onValueChange = { onColor(esadecimaleDi(it)) }, valueRange = 0f..360f)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (valido) coloreDi(color) ?: Color.White else MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                )
                OutlinedTextField(
                    value = color,
                    onValueChange = onColor,
                    prefix = { Text("#") },
                    singleLine = true,
                    isError = !valido,
                    supportingText = { Text(if (valido) "Codice esadecimale" else "Servono 6 cifre esadecimali, es. A98BFF") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun Campione(
    sfondo: Modifier,
    selected: Boolean,
    descrizione: String,
    onClick: () -> Unit,
    contenuto: @Composable () -> Unit = {},
) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            // Il campione scelto ha un anello: il cerchio colorato rientra dentro il bordo
            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = descrizione }
            .padding(5.dp)
            .then(sfondo)
            .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(22.dp))
        contenuto()
    }
}

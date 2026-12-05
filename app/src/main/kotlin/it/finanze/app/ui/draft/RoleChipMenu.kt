package it.finanze.app.ui.draft

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.theme.MonetaMotion

/** Testo del chip di una riga: le persone con il loro nome, senza "di". */
fun roleChipText(line: DraftLine): String {
    val names = line.people.joinToString(", ") { it.name }
    return when (line.role) {
        LineRole.MINE -> "Mia"
        LineRole.OF_PERSON -> names.ifEmpty { "Mia" }
        LineRole.PAID_BY_PERSON -> "Pagata da ${line.paidBy?.name ?: names}"
        LineRole.OFFERED_BY -> "Offerta da $names"
        LineRole.IGNORED -> names.ifEmpty { "Ignorata" }
        LineRole.SPLIT -> "Divisa · $names"
    }
}

/** Un ruolo scelto dal menu, con i valori da passare a [DraftViewModel.setRole]. */
class RoleChoice(val role: LineRole, val people: List<PersonRef>, val shares: List<Int> = emptyList())

/**
 * Il chip del ruolo di una riga: compare con un piccolo salto (con le animazioni ridotte, solo una dissolvenza) e al
 * tocco apre il menu dei ruoli con le persone in [people].
 */
@Composable
fun RoleChipMenu(line: DraftLine, people: List<PersonRef>, enabled: Boolean, onPick: (RoleChoice) -> Unit) {
    val reduced = LocalReducedMotion.current
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        shown.animateTo(1f, if (reduced) tween(MonetaMotion.Fast) else MonetaMotion.spring())
    }
    var open by remember { mutableStateOf(false) }
    val (bg, fg) = chipColors(line.role)
    Box {
        Text(
            roleChipText(line),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            modifier = Modifier
                .graphicsLayer {
                    if (reduced) {
                        alpha = shown.value.coerceIn(0f, 1f)
                    } else {
                        scaleX = shown.value
                        scaleY = shown.value
                    }
                }
                .background(bg, RoundedCornerShape(20.dp))
                .clickable(enabled = enabled) { open = true }
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            fun pick(choice: RoleChoice) {
                open = false
                onPick(choice)
            }
            DropdownMenuItem(text = { Text("Mia") }, onClick = { pick(RoleChoice(LineRole.MINE, emptyList())) })
            DropdownMenuItem(text = { Text("Ignorata") }, onClick = { pick(RoleChoice(LineRole.IGNORED, emptyList())) })
            for (p in people) {
                HorizontalDivider()
                DropdownMenuItem(text = { Text(p.name) }, onClick = { pick(RoleChoice(LineRole.OF_PERSON, listOf(p))) })
                DropdownMenuItem(text = { Text("Pagata da ${p.name}") }, onClick = { pick(RoleChoice(LineRole.PAID_BY_PERSON, listOf(p))) })
                DropdownMenuItem(text = { Text("Offerta da ${p.name}") }, onClick = { pick(RoleChoice(LineRole.OFFERED_BY, listOf(p))) })
                DropdownMenuItem(
                    text = { Text("Divisa con ${p.name}") },
                    onClick = { pick(RoleChoice(LineRole.SPLIT, listOf(p), shares = listOf(1, 1))) },
                )
            }
        }
    }
}

@Composable
private fun chipColors(role: LineRole): Pair<Color, Color> = when (role) {
    LineRole.MINE -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.13f) to MaterialTheme.colorScheme.secondary
    LineRole.IGNORED, LineRole.OFFERED_BY ->
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f) to MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) to MonetaColors.Accent
}

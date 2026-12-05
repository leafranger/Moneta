package it.finanze.app.ui.draft

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef
import it.finanze.app.draft.engine.foldText
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.theme.MonetaMotion

/** Testo del chip di una riga: le persone con il loro nome, senza "di". */
fun roleChipText(line: DraftLine): String {
    val names = line.people.joinToString(", ", transform = ::personLabel)
    return when (line.role) {
        LineRole.MINE -> "Mia"
        LineRole.OF_PERSON -> names.ifEmpty { "Mia" }
        LineRole.PAID_BY_PERSON -> "Pagata da ${line.paidBy?.let(::personLabel) ?: names}"
        LineRole.OFFERED_BY -> "Offerta da $names"
        LineRole.IGNORED -> names.ifEmpty { "Ignorata" }
        LineRole.SPLIT -> "Divisa · $names"
    }
}

/** Il nome di una persona; quella nuova, che si crea alla conferma, è segnata "(nuovo)" (spec 3b.1 §5.4). */
fun personLabel(p: PersonRef): String = if (p.accountId == null) "${p.name} (nuovo)" else p.name

/**
 * La persona scritta a mano: quella di [people] con lo stesso nome (senza maiuscole né accenti), altrimenti una persona
 * nuova; null se il nome è vuoto.
 */
fun newPersonRef(name: String, people: List<PersonRef>): PersonRef? {
    val n = name.trim().takeIf { it.isNotEmpty() } ?: return null
    return people.firstOrNull { foldText(it.name) == foldText(n) } ?: PersonRef(null, n)
}

/** Chiede il nome di una persona e la passa a [onDone]: una già nota se il nome corrisponde, altrimenti nuova. */
@Composable
fun NewPersonDialog(people: List<PersonRef>, onDone: (PersonRef) -> Unit, onDismiss: () -> Unit) {
    var nome by remember { mutableStateOf("") }
    val persona = newPersonRef(nome, people)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuova persona") },
        text = {
            OutlinedTextField(
                value = nome,
                onValueChange = { nome = it },
                label = { Text("Nome") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )
        },
        confirmButton = { TextButton(onClick = { persona?.let(onDone) }, enabled = persona != null) { Text("Fatto") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

/** Un ruolo scelto dal menu, con i valori da passare a [DraftViewModel.setRole]. */
class RoleChoice(val role: LineRole, val people: List<PersonRef>, val shares: List<Int> = emptyList())

/**
 * Il chip del ruolo di una riga: compare con un piccolo salto (con le animazioni ridotte, solo una dissolvenza) e al
 * tocco apre il menu dei ruoli con le persone in [people]. "Nuova persona" chiede un nome e la aggiunge al menu.
 */
@Composable
fun RoleChipMenu(line: DraftLine, people: List<PersonRef>, enabled: Boolean, onPick: (RoleChoice) -> Unit) {
    val reduced = LocalReducedMotion.current
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        shown.animateTo(1f, if (reduced) tween(MonetaMotion.Fast) else MonetaMotion.spring())
    }
    var open by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    // Le persone scritte a mano restano nel menu finché la riga non ne sceglie una
    var added by remember { mutableStateOf(emptyList<PersonRef>()) }
    val all = (people + added).distinctBy { it.accountId ?: "nuova:" + foldText(it.name) }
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
            for (p in all) {
                val nome = personLabel(p)
                HorizontalDivider()
                DropdownMenuItem(text = { Text(nome) }, onClick = { pick(RoleChoice(LineRole.OF_PERSON, listOf(p))) })
                DropdownMenuItem(text = { Text("Pagata da $nome") }, onClick = { pick(RoleChoice(LineRole.PAID_BY_PERSON, listOf(p))) })
                DropdownMenuItem(text = { Text("Offerta da $nome") }, onClick = { pick(RoleChoice(LineRole.OFFERED_BY, listOf(p))) })
                DropdownMenuItem(
                    text = { Text("Divisa con $nome") },
                    onClick = { pick(RoleChoice(LineRole.SPLIT, listOf(p), shares = listOf(1, 1))) },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Nuova persona") }, onClick = { open = false; naming = true })
        }
    }
    if (naming) {
        NewPersonDialog(
            people = all,
            onDone = { p ->
                naming = false
                added = added + p
                // Il menu si riapre con la persona, per sceglierne il ruolo
                open = true
            },
            onDismiss = { naming = false },
        )
    }
}

@Composable
private fun chipColors(role: LineRole): Pair<Color, Color> = when (role) {
    LineRole.MINE -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.13f) to MaterialTheme.colorScheme.secondary
    LineRole.IGNORED, LineRole.OFFERED_BY ->
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f) to MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) to MonetaColors.Accent
}

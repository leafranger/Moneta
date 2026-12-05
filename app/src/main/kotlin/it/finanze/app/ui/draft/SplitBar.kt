package it.finanze.app.ui.draft

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import it.finanze.app.draft.BarSegment
import it.finanze.app.draft.label
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.theme.MonetaMotion

private const val MIN_WEIGHT = 0.06f
private const val DIMMED = 0.35f

/**
 * Larghezze delle parti della barra, in frazioni che sommano a 1: proporzionali agli importi, ma una parte visibile
 * non scende sotto il 6%. Una parte senza importo vale 0 e non si vede.
 */
fun segmentWeights(cents: List<Long>): List<Float> {
    val visible = cents.indices.filter { cents[it] > 0 }
    if (visible.isEmpty()) return cents.map { 0f }
    if (visible.size * MIN_WEIGHT >= 1f) return cents.map { if (it > 0) 1f / visible.size else 0f }
    val small = mutableSetOf<Int>()
    while (true) {
        val free = visible.filter { it !in small }
        val freeTotal = free.sumOf { cents[it] }.toFloat()
        val room = 1f - small.size * MIN_WEIGHT
        val under = free.filter { cents[it] / freeTotal * room < MIN_WEIGHT }
        if (under.isEmpty()) {
            return cents.indices.map { i ->
                when {
                    cents[i] <= 0 -> 0f
                    i in small -> MIN_WEIGHT
                    else -> cents[i] / freeTotal * room
                }
            }
        }
        small += under
    }
}

/** La riga sotto la barra: l'etichetta della parte toccata, o l'invito a toccare. */
fun barTip(segments: List<BarSegment>, selected: Int?): String =
    selected?.let { segments.getOrNull(it) }?.label() ?: "Tocca la barra per vedere di chi è ogni parte"

/** Colore di una parte: lime per l'utente, viola per le persone, grigio per la parte ignorata. */
@Composable
private fun segmentColor(segment: BarSegment, personIndex: Int): Color = when {
    segment.ignored -> MaterialTheme.colorScheme.outline
    segment.who == "Tu" -> MaterialTheme.colorScheme.secondary
    personIndex == 0 -> MonetaColors.Accent
    else -> MonetaColors.Series[personIndex % MonetaColors.Series.size]
}

/** Barra divisa fra Tu, le persone e la parte ignorata: al tocco di una parte, sotto compare di chi è. */
@Composable
fun SplitBar(segments: List<BarSegment>, modifier: Modifier = Modifier) {
    var selected by remember(segments) { mutableStateOf<Int?>(null) }
    val weights = segmentWeights(segments.map { it.cents })
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp).height(14.dp).clip(RoundedCornerShape(7.dp)),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            var person = 0
            segments.forEachIndexed { i, s ->
                if (weights[i] <= 0f) return@forEachIndexed
                val color = segmentColor(s, person)
                if (!s.ignored && s.who != "Tu") person++
                key(i) {
                val alpha by animateFloatAsState(
                    targetValue = if (selected == null || selected == i) 1f else DIMMED,
                    animationSpec = tween(MonetaMotion.Fast),
                    label = "parte",
                )
                Box(
                    Modifier.weight(weights[i]).fillMaxHeight().alpha(alpha).background(color)
                        .semantics { contentDescription = s.label() }
                        .clickable { selected = if (selected == i) null else i },
                )
                }
            }
        }
        Text(
            barTip(segments, selected),
            style = MaterialTheme.typography.bodySmall,
            color = if (selected == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}

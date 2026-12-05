package it.finanze.app.ui.draft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.theme.MonetaMotion

private const val VISIBLE_DIARY = 3

/** Le righe del diario che si vedono: le ultime 3. */
fun diaryVisible(diary: List<DiaryLine>): List<DiaryLine> = diary.takeLast(VISIBLE_DIARY)

/** Anello con la percentuale e, accanto, le ultime frasi del diario: un punto che gira mentre è in corso, ✓ a fine. */
@Composable
fun ProgressDiary(percent: Int, diary: List<DiaryLine>, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        ProgressRing(percent)
        Column(Modifier.weight(1f)) {
            for (line in diaryVisible(diary)) key(line.text) { DiaryRow(line) }
        }
    }
}

@Composable
private fun ProgressRing(percent: Int) {
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val lime = MaterialTheme.colorScheme.secondary
    val reduced = LocalReducedMotion.current
    val sweep by animateFloatAsState(
        percent.coerceIn(0, 100) * 3.6f,
        if (reduced) snap() else tween(MonetaMotion.Standard),
        label = "anello",
    )
    Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(52.dp).padding(3.dp)) {
            val stroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
            drawArc(track, 0f, 360f, useCenter = false, style = stroke)
            if (sweep > 0f) drawArc(lime, -90f, sweep, useCenter = false, style = stroke)
        }
        Text("${percent.coerceIn(0, 100)}%", fontWeight = FontWeight.Bold, fontSize = 12.sp)
    }
}

@Composable
private fun DiaryRow(line: DiaryLine) {
    val reduced = LocalReducedMotion.current
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = visible,
        enter = if (reduced) fadeIn(tween(MonetaMotion.Fast)) else fadeIn() + slideInHorizontally { -it / 20 },
    ) {
        Row(Modifier.padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.padding(top = 1.dp).size(16.dp), contentAlignment = Alignment.Center) {
                if (line.running && reduced) {
                    // Senza animazioni: un punto fermo al posto di quello che gira
                    Box(Modifier.size(14.dp).border(2.dp, MonetaColors.Accent, CircleShape))
                } else if (line.running) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = MonetaColors.Accent, strokeWidth = 2.dp)
                } else {
                    Box(
                        Modifier.size(16.dp).background(MaterialTheme.colorScheme.secondary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Check, null, Modifier.size(11.dp), tint = MaterialTheme.colorScheme.onSecondary)
                    }
                }
            }
            Text(line.text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

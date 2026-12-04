package it.finanze.app.ui.updates

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import it.finanze.app.update.AppRelease
import it.finanze.app.update.NoteBlock
import it.finanze.app.update.SemVer
import it.finanze.app.update.Span
import it.finanze.app.update.parseNotes
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DATA = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ITALY)

/** "0.3.1 · 10 dic 2026", o solo la versione se manca la data. */
fun releaseTitle(release: AppRelease, zone: ZoneId = ZoneId.systemDefault()): String =
    release.publishedAt?.let { "${release.version} · ${DATA.format(it.atZone(zone))}" } ?: release.version.toString()

/**
 * Le novità di ogni versione, dalla più nuova: versione, data, etichetta (NUOVA o INSTALLATA) e note.
 * Non scorre da sola: va dentro la colonna di chi la usa.
 */
@Composable
fun ChangelogView(releases: List<AppRelease>, installed: SemVer, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        releases.forEachIndexed { i, release ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(releaseTitle(release), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    when {
                        release.version > installed -> Etichetta("NUOVA", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                        release.version == installed -> Etichetta("INSTALLATA", MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val blocchi = parseNotes(release.notes)
                if (blocchi.isEmpty()) {
                    Text("Nessuna nota", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                blocchi.forEach { Blocco(it) }
            }
        }
    }
}

@Composable
private fun Blocco(blocco: NoteBlock) {
    when (blocco) {
        is NoteBlock.Heading -> Text(
            testo(blocco.spans),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 4.dp),
        )
        is NoteBlock.Bullet -> Row {
            Text("•", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Text(testo(blocco.spans), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth())
        }
        is NoteBlock.Paragraph -> Text(testo(blocco.spans), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Etichetta(testo: String, sfondo: Color, colore: Color) {
    Text(
        testo,
        style = MaterialTheme.typography.labelSmall,
        color = colore,
        modifier = Modifier.background(sfondo, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

private fun testo(spans: List<Span>): AnnotatedString = buildAnnotatedString {
    spans.forEach { s -> if (s.bold) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(s.text) } else append(s.text) }
}

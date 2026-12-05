package it.finanze.app.ui.updates

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaMotion
import it.finanze.app.update.AppRelease
import it.finanze.app.update.NoteBlock
import it.finanze.app.update.SemVer
import it.finanze.app.update.Span
import it.finanze.app.update.parseNotes
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DATA = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ITALY)

/** Versioni mostrate nel changelog: la più recente più dieci vecchie. */
const val CHANGELOG_LIMIT = 11

/** Le release da mostrare, dalla più nuova, al massimo [CHANGELOG_LIMIT]. */
fun visibleReleases(releases: List<AppRelease>): List<AppRelease> =
    releases.sortedByDescending { it.version }.take(CHANGELOG_LIMIT)

/** "0.3.1 · 10 dic 2026", o solo la versione se manca la data. */
fun releaseTitle(release: AppRelease, zone: ZoneId = ZoneId.systemDefault()): String =
    release.publishedAt?.let { "${release.version} · ${DATA.format(it.atZone(zone))}" } ?: release.version.toString()

/**
 * Le versioni, dalla più nuova, ognuna in un riquadro che si apre con un tocco; la più nuova parte aperta.
 * Non scorre da sola: va dentro la colonna di chi la usa.
 */
@Composable
fun ChangelogView(releases: List<AppRelease>, installed: SemVer, modifier: Modifier = Modifier) {
    val elenco = visibleReleases(releases)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        elenco.forEachIndexed { i, release -> Versione(release, installed, apertaAllInizio = i == 0) }
    }
}

@Composable
private fun Versione(release: AppRelease, installed: SemVer, apertaAllInizio: Boolean) {
    var aperta by rememberSaveable(release.version.toString()) { mutableStateOf(apertaAllInizio) }
    val ridotte = LocalReducedMotion.current
    val giro by animateFloatAsState(if (aperta) 180f else 0f, tween(if (ridotte) 0 else MonetaMotion.Fast), label = "freccia")
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button) { aperta = !aperta }
                .semantics { stateDescription = if (aperta) "aperta" else "chiusa" }
                .padding(start = 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                Text("v${release.version}", style = MaterialTheme.typography.titleMedium)
                release.publishedAt?.let {
                    Text(
                        DATA.format(it.atZone(ZoneId.systemDefault())),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when {
                release.version > installed -> Etichetta("NUOVA", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                release.version == installed -> Etichetta("INSTALLATA", MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.rotate(giro),
            )
        }
        AnimatedVisibility(
            visible = aperta,
            enter = if (ridotte) fadeIn(tween(MonetaMotion.Fast)) else expandVertically(tween(250)) + fadeIn(tween(250)),
            exit = if (ridotte) fadeOut(tween(MonetaMotion.Fast)) else shrinkVertically(tween(200)) + fadeOut(tween(150)),
        ) {
            Column(
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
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
            modifier = Modifier.padding(top = 6.dp),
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

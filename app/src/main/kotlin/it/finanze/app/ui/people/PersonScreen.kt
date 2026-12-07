package it.finanze.app.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.People
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.data.local.PersonMove
import it.finanze.app.domain.RowStatus
import it.finanze.app.domain.balanceLabel
import it.finanze.app.domain.personColor
import it.finanze.app.domain.personGlyph
import it.finanze.app.domain.rowStatusOf
import it.finanze.app.ui.accounts.balanceColor
import it.finanze.app.ui.components.EmptyState
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.PersonIcon
import it.finanze.app.ui.components.SaveSnackbar
import it.finanze.app.ui.components.SaveSnackbarState
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.formatCents
import it.finanze.app.ui.theme.AmountStyle
import it.finanze.app.ui.transactions.DeleteDialog
import it.finanze.app.ui.transactions.DetailSheet
import it.finanze.app.ui.transactions.StatusLabel
import it.finanze.app.ui.transactions.TxDetail
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val GIORNO_MESE = DateTimeFormatter.ofPattern("dd/MM")
private val GIORNO_MESE_ANNO = DateTimeFormatter.ofPattern("dd/MM/yy")

/**
 * Pagina della persona (spec 3b.2 §5.2): icona, la parola e il saldo, i pulsanti Debito, Credito e Segna debito, poi lo
 * storico. La matita ([onEditPerson]) apre la modifica; un movimento dello storico apre il dettaglio di Movimenti.
 * [onEditPerson] e [onMarkDebt] ricevono l'id attuale della persona: quello del server, se l'invio l'ha creata mentre
 * la pagina era aperta.
 * [onSaved] riceve un Debito o un Credito appena salvato, per la conferma con "Annulla" ([snackbar]).
 */
@Composable
fun PersonScreen(
    vm: PersonViewModel,
    snackbar: SaveSnackbarState,
    onBack: () -> Unit,
    onEditPerson: (personId: String) -> Unit,
    onMarkDebt: (personId: String) -> Unit,
    onSaved: (localId: String, message: String) -> Unit,
    onEdit: (localId: String) -> Unit,
    onResolve: (localId: String) -> Unit,
    onOpenGallery: (paths: List<String>, start: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by vm.ui.collectAsState()
    val mossa by vm.move.collectAsState()
    val salvata by vm.saved.collectAsState()
    val messaggio by vm.message.collectAsState()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var daEliminare by remember { mutableStateOf<TxDetail?>(null) }
    val messaggi = remember { SnackbarHostState() }
    val persona = ui.person

    LaunchedEffect(salvata) {
        salvata?.let {
            onSaved(it.localId, it.message)
            vm.savedShown()
        }
    }
    LaunchedEffect(messaggio) {
        messaggio?.let {
            vm.messageShown()
            messaggi.showSnackbar(it)
        }
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            MonetaTopBar(persona?.name.orEmpty(), TopBarNav.BACK, onBack) {
                if (persona != null) {
                    IconButton(onClick = { onEditPerson(persona.id) }) { Icon(Icons.Rounded.Edit, contentDescription = "Modifica la persona") }
                }
            }
            when {
                !ui.loaded -> Unit
                persona == null -> Box(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    EmptyState(Icons.Rounded.People, "Persona non trovata", "Torna all'elenco dei debiti e riaprila.")
                }
                else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    item(key = "intestazione") { Intestazione(ui) }
                    item(key = "azioni") {
                        val cs = MaterialTheme.colorScheme
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Azione("Debito", Modifier.weight(1f), ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = cs.onError)) {
                                    vm.openMove(PersonMove.DEBITO)
                                }
                                Azione("Credito", Modifier.weight(1f), ButtonDefaults.buttonColors(containerColor = cs.secondary, contentColor = cs.onSecondary)) {
                                    vm.openMove(PersonMove.CREDITO)
                                }
                            }
                            Azione("Segna debito", Modifier.fillMaxWidth(), ButtonDefaults.buttonColors()) { onMarkDebt(persona.id) }
                        }
                    }
                    item(key = "titolo") {
                        Text(
                            "Storico",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                        )
                    }
                    if (ui.history.isEmpty()) {
                        item(key = "vuoto") {
                            Text(
                                "Nessun movimento con questa persona.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    val adesso = System.currentTimeMillis() / 1000
                    items(ui.history, key = { it.localId }) { riga ->
                        RigaStorico(riga, adesso, vm.zone) { selectedId = riga.localId }
                    }
                    // Spazio perché la conferma non copra l'ultima riga
                    item(key = "fondo") { Spacer(Modifier.height(96.dp)) }
                }
            }
        }
        SaveSnackbar(
            snackbar,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        )
        SnackbarHost(messaggi, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }

    mossa?.let { m ->
        PersonMoveSheet(
            personName = persona?.name.orEmpty(),
            ui = m,
            zone = vm.zone,
            onKey = vm::moveKey,
            onBackspace = vm::moveBackspace,
            onAccount = vm::setMoveAccount,
            onTime = vm::setMoveTime,
            onNote = vm::setMoveNote,
            onSave = vm::saveMove,
            onDismiss = vm::closeMove,
        )
    }

    selectedId?.let { id ->
        val detail by remember(id) { vm.detail(id) }.collectAsState()
        // Se il movimento sparisce (eliminato, annullato) il foglio si chiude da solo
        detail?.let { d ->
            DetailSheet(
                d,
                onDismiss = { selectedId = null },
                onEdit = { onEdit(id); selectedId = null },
                onDelete = { daEliminare = d },
                onRetry = { vm.retry(id); selectedId = null },
                onRevert = { vm.revert(id); selectedId = null },
                onSendAnyway = { vm.sendAnyway(id); selectedId = null },
                onResolve = { onResolve(id); selectedId = null },
                onOpenGallery = onOpenGallery,
            )
        }
    }

    daEliminare?.let { d ->
        DeleteDialog(
            d,
            onConfirm = {
                vm.delete(d.row.tx.localId)
                daEliminare = null
                selectedId = null
            },
            onDismiss = { daEliminare = null },
        )
    }
}

/** Icona grande, la parola ("Ti deve", "Gli devi") sopra il saldo con segno e colore; e perché l'icona scelta non è ancora sul server. */
@Composable
private fun Intestazione(ui: PersonUi) {
    val persona = ui.person ?: return
    val colore = balanceColor(ui.shownCents)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        PersonIcon(personGlyph(persona.icon, persona.iconType), personColor(persona.color), size = 64.dp)
        Text(
            balanceLabel(ui.shownCents),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp),
        )
        Text(formatCents(ui.shownCents, signed = true), style = AmountStyle.copy(fontSize = 34.sp), color = colore)
        if (ui.iconWaitsForSession) {
            Text(
                "L'icona aspetta l'accesso con la sessione",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun Azione(testo: String, modifier: Modifier, colori: ButtonColors, onClick: () -> Unit) {
    Button(onClick = onClick, colors = colori, modifier = modifier.heightIn(min = 48.dp)) {
        Text(testo, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Data breve della riga: "oggi", "ieri", "12/11" (con l'anno se non è quest'anno), nel fuso del movimento. */
private fun dataBreve(time: Long, utcOffset: Int, now: Long, zone: ZoneId): String {
    val giorno = Instant.ofEpochSecond(time).atOffset(ZoneOffset.ofTotalSeconds(utcOffset * 60)).toLocalDate()
    val oggi = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
    return when {
        giorno == oggi -> "oggi"
        giorno == oggi.minusDays(1) -> "ieri"
        giorno.year == oggi.year -> GIORNO_MESE.format(giorno)
        else -> GIORNO_MESE_ANNO.format(giorno)
    }
}

@Composable
private fun RigaStorico(riga: HistoryRow, now: Long, zone: ZoneId, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (riga.showsDate) dataBreve(riga.time, riga.utcOffset, now, zone) else "",
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.width(64.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(riga.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            riga.accountName?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 10.dp)) {
            // Senza colore: il colore va solo con le parole, e l'effetto di una riga non ne ha
            Text(formatCents(riga.shownEffect, signed = true), style = AmountStyle.copy(fontSize = 16.sp))
            val stato = rowStatusOf(riga.syncStatus)
            if (stato != RowStatus.OK) StatusLabel(stato)
        }
    }
}

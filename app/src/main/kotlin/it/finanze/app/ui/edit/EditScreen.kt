package it.finanze.app.ui.edit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.finanze.app.data.local.EditResult
import it.finanze.app.ui.amount.AmountViewModel
import it.finanze.app.ui.amount.PersonSearch
import it.finanze.app.ui.amount.RicercaNegozi
import it.finanze.app.ui.category.CategoryPickerSheet
import it.finanze.app.ui.components.AmountDisplay
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.components.TypeSelector
import it.finanze.app.ui.components.animatedKindColors
import it.finanze.app.ui.form.EDIT_ROWS
import it.finanze.app.ui.form.KeypadSheet
import it.finanze.app.ui.form.TransactionForm
import it.finanze.app.ui.form.formActions
import it.finanze.app.ui.form.withTimeZone
import kotlinx.coroutines.launch

/** Segno davanti all'importo, come in "+ Importo". */
private fun segno(kind: TxKind): String = when (kind) {
    TxKind.EXPENSE -> "−"
    TxKind.INCOME -> "+"
    TxKind.TRANSFER -> "⇄"
}

/** Messaggio breve per un salvataggio non riuscito; null se è riuscito. */
fun editResultMessage(r: EditResult): String? = when (r) {
    EditResult.OK -> null
    EditResult.NOT_FOUND -> "Il movimento non c'è più"
    EditResult.CLOSED -> "App bloccata: sblocca e riprova"
    EditResult.SENDING -> "Invio in corso: riprova tra poco"
    EditResult.OUTCOME_UNKNOWN -> "Invio da verificare sul server: riprova più tardi"
    EditResult.IN_CONFLICT -> "In conflitto con il server: prima va risolto"
    EditResult.NOT_EDITABLE -> "Il server non permette di modificarlo"
}

/**
 * Pagina Modifica (spec §6.5, bozza 4): chiudi, "Modifica" e "Salva"; sotto il tipo e l'importo
 * grande (toccandolo si apre il tastierino), poi il modulo unico con tutte le righe ([showTimeZone]:
 * anche il fuso). Categoria e negozio aprono gli stessi selettori di "+ Importo".
 * Chiudere (anche con Indietro) con modifiche non salvate chiede conferma. Un salvataggio non
 * riuscito mostra un messaggio e lascia la pagina aperta; se la transazione non c'è, si chiude.
 */
@Composable
fun EditScreen(
    vm: AmountViewModel,
    onClose: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
    showTimeZone: Boolean = false,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val choices by vm.choices.collectAsStateWithLifecycle()
    var tastierino by rememberSaveable { mutableStateOf(false) }
    var selettore by rememberSaveable { mutableStateOf(false) }
    var ricerca by rememberSaveable { mutableStateOf(false) }
    var persone by rememberSaveable { mutableStateOf(false) }
    var annullare by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val messaggi = remember { SnackbarHostState() }
    val colori = animatedKindColors(ui.kind)
    val azioni = remember(vm) { vm.formActions(onOpenCategory = { selettore = true }, onOpenPlace = { ricerca = true }, onOpenDebt = { persone = true }) }

    LaunchedEffect(ui.notFound) { if (ui.notFound) onClose() }

    fun chiudi() {
        if (ui.dirty) annullare = true else onClose()
    }
    BackHandler(onBack = ::chiudi)

    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                MonetaTopBar("Modifica", TopBarNav.CLOSE, ::chiudi) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                val esito = vm.saveEdit() ?: return@launch
                                val testo = editResultMessage(esito)
                                if (testo == null) onSaved() else messaggi.showSnackbar(testo)
                            }
                        },
                        enabled = ui.canSave,
                    ) { Text("Salva", fontWeight = FontWeight.SemiBold) }
                }
                Column(
                    Modifier.weight(1f).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TypeSelector(ui.kind, vm::selectKind, Modifier.align(Alignment.CenterHorizontally), compact = true)
                    Surface(
                        onClick = { tastierino = true },
                        color = MaterialTheme.colorScheme.background,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        AmountDisplay(
                            ui.input.display,
                            ui.input.isZero,
                            Modifier.padding(vertical = 4.dp),
                            sign = segno(ui.kind),
                            signColor = colori.fill,
                        )
                    }
                    TransactionForm(
                        ui = ui,
                        choices = choices,
                        rows = EDIT_ROWS.withTimeZone(showTimeZone),
                        zone = vm.zone,
                        now = vm::now,
                        actions = azioni,
                        modifier = Modifier.weight(1f).imePadding(),
                    )
                }
            }
            SnackbarHost(messaggi, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }

    if (tastierino) {
        KeypadSheet(
            titolo = "Importo",
            input = ui.input,
            onKey = vm::key,
            onBackspace = vm::backspace,
            onDismiss = { tastierino = false },
            sign = segno(ui.kind),
            signColor = colori.fill,
        )
    }

    if (selettore) {
        CategoryPickerSheet(
            tree = choices.tree,
            recent = choices.recent,
            selectedId = ui.categoryId,
            onPick = {
                vm.setCategory(it)
                selettore = false
            },
            onDismiss = { selettore = false },
        )
    }

    if (persone) {
        PersonSearch(
            recenti = ui.debtRecent,
            persone = ui.debtPeople,
            scelta = ui.debtPersonId,
            onAdd = {
                persone = false
                vm.addDebtPerson(it)
            },
            onSelect = {
                persone = false
                vm.selectDebtPerson(it)
            },
            onDismiss = { persone = false },
        )
    }

    if (ricerca) {
        RicercaNegozi(
            suggeriti = ui.places.takeIf { ui.kind == TxKind.EXPENSE }.orEmpty(),
            negozi = choices.places,
            scelto = if (ui.kind == TxKind.EXPENSE) ui.selectedPlaceId else ui.shopId,
            ora = vm.suggestedAt,
            puoAggiungere = choices.placeGroupId != null && ui.kind == TxKind.EXPENSE,
            onAdd = {
                ricerca = false
                vm.addPlace(it)
            },
            onSelect = {
                ricerca = false
                vm.selectShop(it)
            },
            onDismiss = { ricerca = false },
        )
    }

    if (annullare) {
        AlertDialog(
            onDismissRequest = { annullare = false },
            title = { Text("Annullare le modifiche?") },
            confirmButton = {
                TextButton(onClick = {
                    annullare = false
                    onClose()
                }) { Text("Annulla le modifiche") }
            },
            dismissButton = { TextButton(onClick = { annullare = false }) { Text("Continua a modificare") } },
        )
    }
}

package it.finanze.app.ui.amount

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.finanze.app.domain.Items
import it.finanze.app.ui.category.CategoryPickerSheet
import it.finanze.app.ui.components.AmountDisplay
import it.finanze.app.ui.components.CategoryIcon
import it.finanze.app.ui.components.Keypad
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.components.TypeGlow
import it.finanze.app.ui.components.TypeSelector
import it.finanze.app.ui.components.animatedKindColors
import it.finanze.app.ui.components.badge
import it.finanze.app.ui.components.noKindSwipe
import it.finanze.app.ui.components.swipeToChangeKind
import it.finanze.app.ui.components.vector
import it.finanze.app.ui.form.formActions
import it.finanze.app.ui.theme.MonetaColors
import java.text.Normalizer
import kotlinx.coroutines.launch

/** Segno davanti all'importo: − uscita, + entrata, ⇄ trasferimento. */
private fun segno(kind: TxKind): String = when (kind) {
    TxKind.EXPENSE -> "−"
    TxKind.INCOME -> "+"
    TxKind.TRANSFER -> "⇄"
}

/**
 * Movimento nuovo (spec §8.2, §14.2–14.3, §15): tipo a colori, importo dal tastierino, "Cosa" con i
 * suggerimenti del negozio, una riga con Categoria, Luogo e la matita dei Dettagli, Salva. Il
 * cassetto delle categorie si apre dalla riga Categoria o da Salva se manca la categoria. I Dettagli
 * sono il modulo unico senza le righe già qui ([showTimeZone]: con la riga del fuso). Dopo il
 * salvataggio chiama [onSaved] con il localId e il testo della conferma: la shell torna a Inserisci
 * e mostra lì la conferma con "Annulla".
 */
@Composable
fun AmountScreen(
    vm: AmountViewModel,
    onClose: () -> Unit,
    onSaved: (localId: String, message: String) -> Unit,
    modifier: Modifier = Modifier,
    showTimeZone: Boolean = false,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val choices by vm.choices.collectAsStateWithLifecycle()
    var dettagli by rememberSaveable { mutableStateOf(false) }
    var ricerca by rememberSaveable { mutableStateOf(false) }
    var selettore by rememberSaveable { mutableStateOf(false) }
    var persone by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val colori = animatedKindColors(ui.kind)
    val pieno = colori.fill
    val suPieno = colori.onFill

    // Categoria e negozio stanno sulla schermata: i Dettagli non li aprono
    val azioni = remember(vm) { vm.formActions(onOpenCategory = { selettore = true }, onOpenPlace = { ricerca = true }) }

    Box(modifier.fillMaxSize()) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            TypeGlow(colori.glow)
            Column(Modifier.fillMaxSize().swipeToChangeKind(ui.kind, vm::selectKind).navigationBarsPadding()) {
                MonetaTopBar("Nuovo movimento", TopBarNav.CLOSE, onClose)
                Column(
                    Modifier.weight(1f).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TypeSelector(ui.kind, vm::selectKind, Modifier.align(Alignment.CenterHorizontally), compact = true)
                    AmountDisplay(
                        ui.input.display,
                        ui.input.isZero,
                        Modifier.padding(top = 10.dp, bottom = 2.dp),
                        sign = segno(ui.kind),
                        signColor = pieno,
                    )

                    if (ui.missingData) {
                        DatiMancanti()
                    } else {
                        CampoCosa(ui.item, vm::setItem)
                        if (ui.itemSuggestions.isNotEmpty()) {
                            SuggerimentiCosa(ui.itemSuggestions, ui.item, vm::setItem)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CellaCategoria(ui, onClick = { selettore = true })
                            when (ui.kind) {
                                TxKind.EXPENSE -> CellaLuogo(Icons.Rounded.Storefront, ui.placeName ?: "Dove?", onClick = { ricerca = true })
                                TxKind.TRANSFER -> CellaLuogo(
                                    Icons.AutoMirrored.Rounded.ArrowForward,
                                    ui.placeName ?: "Da → A",
                                    onClick = { dettagli = true },
                                )
                                TxKind.INCOME -> Unit
                            }
                            PulsanteDettagli(onClick = { dettagli = true })
                        }
                        // Chip Debito: la spesa è pagata da una persona (solo uscite)
                        if (ui.kind == TxKind.EXPENSE) {
                            Row {
                                CellaLuogo(
                                    Icons.Rounded.Person,
                                    ui.debtPersonName?.let { "Debito · $it" } ?: "Debito",
                                    onClick = { persone = true },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.weight(1f))
                    Keypad(onKey = vm::key, onBackspace = vm::backspace)
                    // Senza categoria Salva apre il selettore invece di restare spento
                    val manca = !ui.missingData && ui.categoryId == null && choices.tree.isNotEmpty()
                    Button(
                        onClick = {
                            if (ui.categoryId == null) {
                                selettore = true
                            } else {
                                val messaggio = saveMessage(ui)
                                scope.launch { vm.save()?.let { onSaved(it, messaggio) } }
                            }
                        },
                        enabled = ui.canSave || manca,
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = pieno,
                            contentColor = suPieno,
                            disabledContainerColor = pieno.copy(alpha = 0.32f),
                            disabledContentColor = suPieno.copy(alpha = 0.6f),
                        ),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).height(56.dp),
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Salva", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                }
            }
        }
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

    if (dettagli) {
        DetailsSheet(
            ui = ui,
            choices = choices,
            zone = vm.zone,
            now = vm::now,
            showTimeZone = showTimeZone,
            actions = azioni,
            onDismiss = { dettagli = false },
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
            scelto = ui.selectedPlaceId,
            ora = vm.suggestedAt,
            puoAggiungere = choices.placeGroupId != null && ui.kind == TxKind.EXPENSE,
            onAdd = {
                ricerca = false
                vm.addPlace(it)
            },
            onSelect = {
                ricerca = false
                vm.selectPlace(it)
            },
            onDismiss = { ricerca = false },
        )
    }
}

@Composable
private fun DatiMancanti() {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "Scarica i dati da casa per iniziare",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Campo "Cosa" (facoltativo): il nome dell'articolo, va nella descrizione. */
@Composable
internal fun CampoCosa(testo: String, onChange: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val stile = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    BasicTextField(
        value = testo,
        onValueChange = onChange,
        singleLine = true,
        textStyle = stile,
        cursorBrush = SolidColor(cs.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        // Le trascinate orizzontali sul campo spostano il cursore, non cambiano tipo
        modifier = Modifier.fillMaxWidth().noKindSwipe(),
        decorationBox = { campo ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .background(cs.surfaceContainer, RoundedCornerShape(14.dp))
                    .border(1.dp, cs.surfaceContainerHigh, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Edit, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f)) {
                    if (testo.isEmpty()) Text("Cosa? (facoltativo)", style = stile.copy(color = cs.onSurfaceVariant, fontWeight = FontWeight.Normal))
                    campo()
                }
            }
        },
    )
}

/** Articoli più comprati nel negozio: un tocco li scrive nel "Cosa". */
@Composable
internal fun SuggerimentiCosa(suggeriti: List<String>, attuale: String, onSelect: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val chiave = Items.norm(attuale)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(end = 8.dp)) {
        items(suggeriti, key = { it }) { s ->
            val scelto = Items.norm(s) == chiave
            Surface(
                onClick = { onSelect(s) },
                shape = RoundedCornerShape(8.dp),
                color = if (scelto) cs.primaryContainer else cs.surfaceContainer,
                contentColor = if (scelto) cs.onPrimaryContainer else cs.onSurfaceVariant,
            ) {
                Text(s, style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }
    }
}

/** Categoria scelta: icona e colore, nome della sottocategoria e, sotto, la principale. */
@Composable
private fun RowScope.CellaCategoria(ui: AmountUi, onClick: () -> Unit) {
    val (icona, colore) = ui.category.badge()
    Cella(onClick) {
        CategoryIcon(icona, colore)
        Column(Modifier.weight(1f)) {
            Text(
                ui.categoryName ?: "Categoria",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (ui.categoryName == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ui.categoryParentName?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Negozio (uscite) o coppia di conti (trasferimenti). */
@Composable
private fun RowScope.CellaLuogo(icona: ImageVector, testo: String, onClick: () -> Unit) {
    Cella(onClick) {
        Icon(icona, contentDescription = null, tint = MonetaColors.Accent, modifier = Modifier.size(18.dp))
        Text(
            testo,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun RowScope.Cella(onClick: () -> Unit, contenuto: @Composable RowScope.() -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.weight(1f),
    ) {
        Row(
            Modifier.heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = contenuto,
        )
    }
}

/** Matita: apre il foglio dei Dettagli con tutto il modulo (quando, conto, note…). */
@Composable
private fun PulsanteDettagli(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(52.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Edit, contentDescription = "Modifica dettagli", modifier = Modifier.size(20.dp))
        }
    }
}

internal fun normalizza(s: String): String =
    Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

/**
 * Scelta del negozio fra quelli esistenti (tag Luogo): prima i suggeriti per l'ora, poi tutti; con
 * la ricerca, fra tutti. Toccare quello scelto lo toglie. Con [puoAggiungere], un testo
 * che non corrisponde a nessun negozio offre "+ Aggiungi" per crearne uno nuovo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RicercaNegozi(
    suggeriti: List<PlaceChip>,
    negozi: List<PlaceChip>,
    scelto: String?,
    ora: String,
    puoAggiungere: Boolean,
    onAdd: (String) -> Unit,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var testo by rememberSaveable { mutableStateOf("") }
    val chiave = normalizza(testo.trim())
    val idSuggeriti = suggeriti.map { it.id }.toSet()
    val trovati = negozi.filter { chiave.isEmpty() || chiave in normalizza(it.name) }
    val nuovo = testo.trim()
    val aggiungi = puoAggiungere && nuovo.isNotEmpty() && negozi.none { normalizza(it.name.trim()) == chiave }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()) {
            OutlinedTextField(
                value = testo,
                onValueChange = { testo = it },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                placeholder = { Text("Cerca un negozio") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (trovati.isEmpty() && !aggiungi) {
                Text(
                    "Nessun negozio trovato",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    if (aggiungi) item(key = "aggiungi") { RigaAggiungi(nuovo) { onAdd(nuovo) } }
                    if (chiave.isEmpty() && suggeriti.isNotEmpty()) {
                        item(key = "t-suggeriti") { TitoloElenco("Suggeriti per le $ora") }
                        items(suggeriti, key = { "s-" + it.id }) { n -> RigaNegozio(n, n.id == scelto, onSelect) }
                        item(key = "t-tutti") { TitoloElenco("Tutti") }
                    }
                    val resto = if (chiave.isEmpty()) trovati.filter { it.id !in idSuggeriti } else trovati
                    items(resto, key = { it.id }) { n -> RigaNegozio(n, n.id == scelto, onSelect) }
                }
            }
            Box(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun RigaAggiungi(nome: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text("+ Aggiungi «$nome»", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun TitoloElenco(testo: String) {
    Text(
        testo,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp, start = 4.dp),
    )
}

@Composable
private fun RigaNegozio(n: PlaceChip, scelto: Boolean, onSelect: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = if (scelto) "Togli il negozio" else null) { onSelect(n.id) }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(n.icon.vector(), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(n.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (scelto) Icon(Icons.Rounded.Check, contentDescription = "Scelto", tint = MaterialTheme.colorScheme.primary)
    }
}

package it.finanze.app.ui.amount

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import it.finanze.app.ui.category.CategoryPicker
import it.finanze.app.ui.components.AmountDisplay
import it.finanze.app.ui.components.CategoryBadge
import it.finanze.app.ui.components.Keypad
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.components.TypeSelector
import it.finanze.app.ui.components.badge
import it.finanze.app.ui.components.noKindSwipe
import it.finanze.app.ui.components.swipeToChangeKind
import it.finanze.app.ui.components.vector
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.theme.MonetaMotion
import it.finanze.app.ui.theme.colors
import java.text.Normalizer
import kotlinx.coroutines.launch

/** Durata del passaggio di colore fra i tipi (spec §14.2). */
private const val CAMBIO_TIPO_MS = 400

/** Segno davanti all'importo: − uscita, + entrata, ⇄ trasferimento. */
private fun segno(kind: TxKind): String = when (kind) {
    TxKind.EXPENSE -> "−"
    TxKind.INCOME -> "+"
    TxKind.TRANSFER -> "⇄"
}

/**
 * Movimento nuovo (spec §8.2, §14.2–14.3): tipo a colori, importo dal tastierino, "Cosa" con i
 * suggerimenti del negozio, Categoria e Luogo, Adesso · conto · Dettagli, Salva. Il selettore di
 * categoria si apre sopra la pagina (dalla riga Categoria, dai Dettagli o da Salva se manca la
 * categoria). Dopo il salvataggio chiama [onSaved] con il localId e il testo della conferma: la
 * shell torna a Inserisci e mostra lì la conferma con "Annulla".
 */
@Composable
fun AmountScreen(
    vm: AmountViewModel,
    onClose: () -> Unit,
    onSaved: (localId: String, message: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val choices by vm.choices.collectAsStateWithLifecycle()
    var dettagli by rememberSaveable { mutableStateOf(false) }
    var ricerca by rememberSaveable { mutableStateOf(false) }
    var selettore by rememberSaveable { mutableStateOf(false) }
    // Il selettore aperto dai Dettagli, chiudendosi, li riapre
    var riapriDettagli by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ridotte = LocalReducedMotion.current
    val passaggio = tween<Color>(if (ridotte) MonetaMotion.Fast else CAMBIO_TIPO_MS)
    val colori = ui.kind.colors()
    val alone by animateColorAsState(colori.glow, passaggio, label = "alone tipo")
    val pieno by animateColorAsState(colori.fill, passaggio, label = "colore tipo")
    val suPieno by animateColorAsState(colori.onFill, passaggio, label = "testo su colore tipo")

    fun apriSelettore(daiDettagli: Boolean) {
        riapriDettagli = daiDettagli
        dettagli = false
        selettore = true
    }
    fun chiudiSelettore() {
        selettore = false
        if (riapriDettagli) dettagli = true
        riapriDettagli = false
    }

    Box(modifier.fillMaxSize()) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // Alone radiale del colore del tipo, in alto
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .drawBehind {
                        drawRect(
                            Brush.radialGradient(
                                listOf(alone, Color.Transparent),
                                center = Offset(size.width / 2, 0f),
                                radius = size.width * 0.85f,
                            ),
                        )
                    },
            )
            Column(
                Modifier
                    .fillMaxSize()
                    .swipeToChangeKind(ui.kind, vm::selectKind)
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.Close, contentDescription = "Chiudi", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TypeSelector(ui.kind, vm::selectKind, Modifier.weight(1f))
                }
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
                        CellaCategoria(ui, onClick = { apriSelettore(daiDettagli = false) })
                        when (ui.kind) {
                            TxKind.EXPENSE -> CellaLuogo(Icons.Rounded.Storefront, ui.placeName ?: "Dove?", onClick = { ricerca = true })
                            TxKind.TRANSFER -> CellaLuogo(
                                Icons.AutoMirrored.Rounded.ArrowForward,
                                ui.placeName ?: "Da → A",
                                onClick = { dettagli = true },
                            )
                            TxKind.INCOME -> Unit
                        }
                    }
                    RigaContesto(
                        quando = if (ui.yesterday) "Ieri" else whenText(ui.time, vm.now(), vm.zone),
                        conto = ui.accountName ?: "Conto",
                        onClick = { dettagli = true },
                    )
                }

                Spacer(Modifier.weight(1f))
                Keypad(onKey = vm::key, onBackspace = vm::backspace)
                // Senza categoria Salva apre il selettore invece di restare spento
                val manca = !ui.missingData && ui.categoryId == null && choices.tree.isNotEmpty()
                Button(
                    onClick = {
                        if (ui.categoryId == null) {
                            apriSelettore(daiDettagli = false)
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

        // Selettore di categoria a tutto schermo, sopra la pagina
        AnimatedVisibility(
            visible = selettore,
            enter = fadeIn(tween(MonetaMotion.Fast)),
            exit = fadeOut(tween(MonetaMotion.Fast)),
        ) {
            BackHandler { chiudiSelettore() }
            // La Surface ferma i tocchi: non arrivano al tastierino sotto
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                CategoryPicker(
                    tree = choices.tree,
                    recent = choices.recent,
                    selectedId = ui.categoryId,
                    onPick = {
                        vm.setCategory(it)
                        chiudiSelettore()
                    },
                    onClose = ::chiudiSelettore,
                )
            }
        }
    }

    if (dettagli) {
        DetailsSheet(
            ui = ui,
            choices = choices,
            zone = vm.zone,
            now = vm::now,
            onTime = vm::setTime,
            onYesterday = vm::setYesterday,
            onAccount = vm::setAccount,
            onDestination = vm::setDestination,
            onOpenCategory = { apriSelettore(daiDettagli = true) },
            onOpenPlace = { ricerca = true },
            onNote = vm::setNote,
            onDismiss = { dettagli = false },
        )
    }
    if (ricerca) {
        RicercaNegozi(
            suggeriti = ui.places.takeIf { ui.kind == TxKind.EXPENSE }.orEmpty(),
            negozi = choices.places,
            scelto = ui.selectedPlaceId,
            ora = vm.suggestedAt,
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
private fun CampoCosa(testo: String, onChange: (String) -> Unit) {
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
private fun SuggerimentiCosa(suggeriti: List<String>, attuale: String, onSelect: (String) -> Unit) {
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
        CategoryBadge(icona, colore)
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

/** "Adesso · conto · Dettagli": ognuno apre il foglio dei Dettagli. */
@Composable
private fun RigaContesto(quando: String, conto: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        Contesto(Icons.Rounded.Schedule, quando, onClick)
        Contesto(Icons.Rounded.AccountBalanceWallet, conto, onClick)
        Contesto(Icons.Rounded.Tune, "Dettagli", onClick)
    }
}

@Composable
private fun Contesto(icon: ImageVector, testo: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(testo, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

private fun normalizza(s: String): String =
    Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

/**
 * Scelta del negozio fra quelli esistenti (tag Luogo): prima i suggeriti per l'ora, poi tutti; con
 * la ricerca, fra tutti. Toccare quello scelto lo toglie. Crearne di nuovi arriverà con la fase 2b.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RicercaNegozi(
    suggeriti: List<PlaceChip>,
    negozi: List<PlaceChip>,
    scelto: String?,
    ora: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var testo by rememberSaveable { mutableStateOf("") }
    val chiave = normalizza(testo.trim())
    val idSuggeriti = suggeriti.map { it.id }.toSet()
    val trovati = negozi.filter { chiave.isEmpty() || chiave in normalizza(it.name) }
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
            if (trovati.isEmpty()) {
                Text(
                    "Negozi nuovi in arrivo: per ora scegli o lascia vuoto",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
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

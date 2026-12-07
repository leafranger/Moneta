package it.finanze.app.ui.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.observeAccountsWithPending
import it.finanze.app.domain.AccountShare
import it.finanze.app.domain.AccountsSummary
import it.finanze.app.domain.summarize
import it.finanze.app.ui.components.AnimatedAmount
import it.finanze.app.ui.components.EmptyState
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.components.PillTab
import it.finanze.app.ui.components.PillTabs
import it.finanze.app.ui.formatCents
import it.finanze.app.prefs.UserPrefs
import it.finanze.app.ui.theme.AmountStyle
import it.finanze.app.ui.theme.MonetaColors
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

// Ricorrenze arriva in una fase successiva
private val SCHEDE = listOf(PillTab("Conti"), PillTab("Debiti"), PillTab("Ricorrenze", enabled = false))

/** Colore della serie per la posizione [index]; oltre il quinto conto il grigio "Altro". */
private fun seriesColor(index: Int): Color = MonetaColors.Series.getOrElse(index) { MonetaColors.Other }

/**
 * Conti: pillole Conti | Debiti. Conti mostra patrimonio (debiti esclusi), barra di composizione ed elenco dei conti
 * con quota e saldo (l'andamento a 6 mesi arriva in fase 4); Debiti l'elenco delle persone.
 */
@Composable
fun AccountsScreen(
    db: FinanzeDatabase,
    prefs: UserPrefs,
    onOpenMenu: () -> Unit,
    onOpenPerson: (String) -> Unit,
    onNewPerson: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val conti by remember(db) {
        observeAccountsWithPending(db).catch { emit(emptyList()) }
    }.collectAsState(initial = emptyList())
    val riepilogo = remember(conti) { summarize(conti) }
    var scheda by rememberSaveable { mutableIntStateOf(0) }
    var ordine by remember { mutableStateOf(prefs.peopleOrder) }
    var inPari by remember { mutableStateOf(prefs.hideSettledPeople) }
    val pager = rememberPagerState(initialPage = scheda) { 2 }
    val scope = rememberCoroutineScope()
    // La pillola segue lo swipe; il salvataggio tiene la pagina dopo una rotazione
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { scheda = it } }

    Column(modifier.fillMaxSize()) {
        MonetaTopBar("Conti", TopBarNav.MENU, onOpenMenu)
        PillTabs(SCHEDE, selected = scheda, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), onSelect = { if (it < 2) { scheda = it; scope.launch { pager.animateScrollToPage(it) } } })
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { pagina ->
            if (pagina == 1) {
                DebtsTab(
                    conti, ordine,
                    onOrder = { ordine = it; prefs.peopleOrder = it },
                    hideSettled = inPari,
                    onHideSettled = { inPari = it; prefs.hideSettledPeople = it },
                    onOpenPerson = onOpenPerson, onNewPerson = onNewPerson,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (riepilogo.accounts.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    EmptyState(
                        Icons.Rounded.AccountBalance,
                        "Nessun conto",
                        "I conti di ezBookkeeping compaiono qui dopo la prima sincronizzazione.",
                    )
                }
            } else {
                Conti(riepilogo, Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

@Composable
private fun Conti(riepilogo: AccountsSummary, modifier: Modifier = Modifier) {
    LazyColumn(
        modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "patrimonio") {
            Column(Modifier.padding(top = 16.dp, bottom = 8.dp)) {
                Text("Patrimonio", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AnimatedAmount(riepilogo.netWorthCents, MaterialTheme.typography.displaySmall, signNegative = true)
                Text("debiti esclusi", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Composizione(riepilogo.accounts, Modifier.padding(top = 16.dp))
            }
        }
        items(riepilogo.accounts, key = { it.id }) { RigaConto(it) }
        item(key = "fondo") { Spacer(Modifier.height(16.dp)) }
    }
}

/** Barra di composizione: un segmento per ogni conto con saldo positivo, largo quanto il saldo. */
@Composable
private fun Composizione(conti: List<AccountShare>, modifier: Modifier = Modifier) {
    val positivi = conti.filter { it.balanceCents > 0 }
    if (positivi.isEmpty()) return
    Row(modifier.fillMaxWidth().height(14.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        positivi.forEach { c ->
            Box(
                Modifier
                    .weight(c.balanceCents.toFloat())
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(seriesColor(c.colorIndex)),
            )
        }
    }
}

@Composable
private fun RigaConto(conto: AccountShare) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(seriesColor(conto.colorIndex)))
        Spacer(Modifier.width(10.dp))
        Text(
            conto.name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        // La quota ha senso solo per i saldi positivi
        if (conto.balanceCents > 0) {
            Text(
                "${conto.percent}%",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
        Text(
            formatCents(conto.balanceCents, signed = conto.balanceCents < 0),
            style = AmountStyle.copy(fontSize = MaterialTheme.typography.bodyLarge.fontSize),
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

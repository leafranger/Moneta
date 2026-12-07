package it.finanze.app.ui.shell

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import it.finanze.app.AppContainer
import it.finanze.app.BuildConfig
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.domain.QuickEntry
import it.finanze.app.sync.SyncState
import it.finanze.app.ui.accounts.AccountsScreen
import it.finanze.app.ui.analysis.AnalysisPlaceholder
import it.finanze.app.ui.amount.AmountScreen
import it.finanze.app.ui.amount.AmountViewModel
import it.finanze.app.ui.components.EmptyState
import it.finanze.app.ui.conflict.ConflictScreen
import it.finanze.app.ui.conflict.ConflictViewModel
import it.finanze.app.ui.components.SaveSnackbarState
import it.finanze.app.ui.components.EDGE_ZONE
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.components.inEdgeZone
import it.finanze.app.ui.draft.DraftModifyScreen
import it.finanze.app.ui.draft.DraftScreen
import it.finanze.app.ui.amount.AmountChoices
import it.finanze.app.ui.amount.amountChoicesFlow
import java.time.ZoneId
import it.finanze.app.ui.settings.ModelSettings
import it.finanze.app.ui.settings.ModelViewModel
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import it.finanze.app.ui.draft.DraftStart
import it.finanze.app.ui.draft.DraftViewModel
import it.finanze.app.ui.draft.draftSaveMessage
import it.finanze.app.ui.edit.EditScreen
import it.finanze.app.ui.images.GalleryScreen
import it.finanze.app.ui.images.LocalImageStore
import it.finanze.app.ui.images.LocalPhotoRetentionDays
import it.finanze.app.ui.images.LocalSessionStatus
import it.finanze.app.ui.insert.InsertScreen
import it.finanze.app.ui.people.PersonEditScreen
import it.finanze.app.ui.people.PersonEditViewModel
import it.finanze.app.ui.people.PersonScreen
import it.finanze.app.ui.people.PersonViewModel
import it.finanze.app.ui.insert.InsertViewModel
import it.finanze.app.ui.insert.statusText
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.session.SessionStatus
import it.finanze.app.ui.settings.SettingsScreen
import it.finanze.app.ui.settings.SettingsViewModel
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaMotion
import it.finanze.app.ui.transactions.TransactionsScreen
import it.finanze.app.ui.transactions.TransactionsViewModel
import it.finanze.app.ui.updates.UpdatesScreen
import it.finanze.app.update.PackageApkInstaller
import it.finanze.app.update.UpdateViewModel
import it.finanze.app.update.hasInstallableUpdate
import it.finanze.app.update.cachedUpdate
import it.finanze.app.update.shouldAutoCheck
import it.finanze.app.update.toastFor
import it.finanze.app.update.UpdateChecker
import it.finanze.app.ui.updates.UpdateToast
import androidx.compose.foundation.layout.navigationBarsPadding
import it.finanze.app.update.installedVersion
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/** Le quattro schede della barra in basso (spec §7). */
enum class Tab(val label: String, val icon: ImageVector) {
    INSERT("Inserisci", Icons.Rounded.AddCircle),
    TRANSACTIONS("Movimenti", Icons.AutoMirrored.Rounded.ReceiptLong),
    ANALYSIS("Analisi", Icons.Rounded.Insights),
    ACCOUNTS("Conti", Icons.Rounded.AccountBalance),
}

/** Pagine aperte sopra le schede. Chiudendo una pagina si torna a [back] (null = le schede). */
sealed interface Overlay {
    val back: Overlay? get() = null

    /** "+ Importo"; con [personId] ("Segna debito") la spesa è pagata dalla persona. */
    data class Amount(
        val prefill: QuickEntry?,
        val kind: TxKind,
        val personId: String? = null,
        override val back: Overlay? = null,
    ) : Overlay
    /** Classe e non object: ogni apertura è un'istanza nuova, quindi un ViewModel nuovo. */
    class Settings(val scrollToSync: Boolean = false) : Overlay
    /** Modifica della transazione [localId]: classe, come Settings, per un ViewModel nuovo a ogni apertura. */
    class Edit(val localId: String, override val back: Overlay? = null) : Overlay
    /** Risoluzione del conflitto della transazione [localId]: classe, come Edit, per un ViewModel nuovo a ogni apertura. */
    class Conflict(val localId: String, override val back: Overlay? = null) : Overlay
    /** Foto a schermo intero, dalla [start]-esima di [paths]; classe, come Edit, per uno stato di zoom nuovo a ogni apertura. */
    class Gallery(val paths: List<String>, val start: Int, override val back: Overlay? = null) : Overlay
    /** Pagina della persona [id]: classe, come Edit, per un ViewModel nuovo a ogni apertura. */
    class Person(val id: String) : Overlay
    /** Nuova persona ([id] null) o modifica della persona [id]: classe, come Edit, per un ViewModel nuovo a ogni apertura. */
    class PersonEdit(val id: String?, override val back: Overlay? = null) : Overlay
    /** Pagina Aggiornamenti: classe, come Settings, per un controllo nuovo a ogni apertura. */
    class Updates : Overlay
    /** Bozza AI da [start]: classe, come Edit, per un ViewModel nuovo a ogni apertura. */
    class Draft(val start: DraftStart) : Overlay
    /** Impostazioni del modello AI: classe, come Settings, per ViewModel nuovi a ogni apertura. */
    class Model : Overlay
    data object ComingSoon : Overlay
}

/**
 * Guscio dell'app sbloccata: avviso globale, schede, barra di navigazione e pagine sopra le schede.
 * Si apre sempre su Inserisci. Back chiude la pagina aperta, poi torna a Inserisci, poi esce.
 */
@Composable
fun AppShell(
    container: AppContainer,
    db: FinanzeDatabase,
    onReplaceToken: () -> Unit,
    onWipe: () -> Unit,
    onLogin: () -> Unit,
    onLoggedOut: () -> Unit,
) {
    // Nell'archivio dell'activity: sopravvive ai cambi di configurazione
    val stato: ShellState = viewModel { ShellState(container.session) }
    // I ViewModel tengono il database, che cambia a ogni sblocco: un archivio per sessione
    val sessione by container.sessions.status.collectAsState()
    val versionePrefs by container.prefs.changes.collectAsState()
    val giorniFoto = remember(versionePrefs) { container.prefs.photoRetentionDays }
    CompositionLocalProvider(
        LocalImageStore provides container.images,
        LocalSessionStatus provides sessione,
        LocalPhotoRetentionDays provides giorniFoto,
    ) {
        ViewModelScope(stato, ShellState.SESSIONE, db) { Shell(container, db, stato, onReplaceToken, onWipe, onLogin, onLoggedOut) }
    }
}

/**
 * Fornisce ai figli l'archivio di ViewModel di [posto] per [key]. Resta valido durante una rotazione;
 * si svuota quando il contenuto esce davvero dalla composizione (blocco, chiusura della pagina).
 */
@Composable
private fun ViewModelScope(stato: ShellState, posto: String, key: Any, content: @Composable () -> Unit) {
    val activity = LocalContext.current.findActivity()
    val owner = remember(key) {
        val store = stato.storeFor(posto, key)
        object : ViewModelStoreOwner {
            override val viewModelStore = store
        }
    }
    DisposableEffect(owner) {
        onDispose { if (activity?.isChangingConfigurations != true) stato.release(posto, key, owner.viewModelStore) }
    }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun Shell(
    container: AppContainer,
    db: FinanzeDatabase,
    stato: ShellState,
    onReplaceToken: () -> Unit,
    onWipe: () -> Unit,
    onLogin: () -> Unit,
    onLoggedOut: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.INSERT) }
    var overlay by stato::overlay
    // Transazione di cui Movimenti apre il dettaglio appena compare (da un errore in Impostazioni)
    var apriDettaglio by rememberSaveable { mutableStateOf<String?>(null) }
    // Bozza in sospeso per la scheda Inserisci: Riprendi o Scarta
    val bozze = remember(db) { container.draftRepository(db) }
    val bozzeSospese by remember(bozze) { bozze.pendingDrafts().catch { emit(emptyList()) } }.collectAsState(initial = emptyList())
    // Bozze in attesa del PC di casa: Riprova ora o Analizza sul telefono (la più vecchia)
    val bozzeInAttesa by remember(bozze) { bozze.waitingDrafts().catch { emit(emptyList()) } }.collectAsState(initial = emptyList())
    val ridotte = LocalReducedMotion.current

    val syncState by container.syncState.collectAsState()
    val sessione by container.sessions.status.collectAsState()
    val nicknameProfilo by remember(db) { db.metadataDao().observe(MetaKeys.PROFILE_NICKNAME) }.collectAsState(initial = null)
    val errori by remember(db) {
        db.transactionDao().observeCountIn(ERROR_STATUSES).catch { emit(0) }
    }.collectAsState(initial = 0)
    val conflitti by remember(db) {
        db.transactionDao().observeCountIn(listOf(SyncStatus.CONFLICT)).catch { emit(0) }
    }.collectAsState(initial = 0)
    val avviso = alertFor(syncState, errori, conflitti)
    val inCoda by remember(db) {
        db.transactionDao().observePendingCount().catch { emit(0) }
    }.collectAsState(initial = 0)

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val apriMenu: () -> Unit = { scope.launch { drawerState.open() } }

    // Un'unica conferma con "Annulla" per i salvataggi da Inserisci e da "+ Importo"
    val versionePrefs by container.prefs.changes.collectAsState()
    val secondiAnnulla = remember(versionePrefs) { container.prefs.undoSeconds }
    val mostraFuso = remember(versionePrefs) { container.prefs.showTimeZone }
    val conferma = remember(secondiAnnulla) { stato.snackbar(secondiAnnulla) }
    // Pallino "nuova" nel menu: dall'ultima risposta di GitHub salvata, senza rete
    val aggiornamento = remember(versionePrefs) { hasInstallableUpdate(container.prefs, installedVersion(), BuildConfig.UPDATES_INSTALLABLE) }
    // All'apertura: controllo in background (al massimo ogni ora), poi l'avviso una volta per versione
    LaunchedEffect(Unit) {
        val adesso = System.currentTimeMillis() / 1000
        if (BuildConfig.UPDATES_INSTALLABLE && shouldAutoCheck(adesso, container.prefs.lastUpdateCheck)) {
            UpdateChecker.buildSource()?.let { UpdateChecker(it, container.prefs) { System.currentTimeMillis() / 1000 }.refresh() }
        }
    }
    val disponibile = remember(versionePrefs) {
        if (BuildConfig.UPDATES_INSTALLABLE) cachedUpdate(container.prefs, installedVersion())?.version else null
    }
    val paginaAggiornamenti = overlay is Overlay.Updates
    LaunchedEffect(disponibile, paginaAggiornamenti) {
        if (paginaAggiornamenti) stato.updateToast = null
        val v = toastFor(disponibile, stato.updateToastShown, paginaAggiornamenti) ?: return@LaunchedEffect
        stato.updateToastShown = v
        stato.updateToast = v
        delay(8_000)
        stato.updateToast = null
    }

    // Finita la finestra di "Annulla" senza annullare, la spesa può partire: la push tiene ferme le righe più giovani.
    // Se si annulla (o arriva un'altra conferma) l'effetto riparte con un'altra chiave e questo invio non c'è.
    val inAttesa = conferma.current
    LaunchedEffect(inAttesa?.id) {
        if (inAttesa == null) return@LaunchedEffect
        delay(conferma.remainingMs(inAttesa))
        container.requestSync()
    }

    BackHandler(enabled = overlay != null || tab != Tab.INSERT) {
        if (overlay != null) overlay = overlay?.back else tab = Tab.INSERT
    }

    // Dichiarato dopo l'altro: ha la precedenza e chiude prima il menu
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }

    Box(Modifier.fillMaxSize()) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            // Il trascinamento di Material apre il menu da tutta la larghezza e ruberebbe i gesti
            // delle schede (cambio tipo in Inserisci): si apre solo dal bordo sinistro (apriDalBordo),
            // mentre per chiuderlo vale tutto lo schermo
            gesturesEnabled = drawerState.isOpen,
            drawerContent = {
                DrawerMenu(
                    nome = profileName(nicknameProfilo?.takeIf { it.isNotBlank() } ?: (sessione as? SessionStatus.Valid)?.nickname),
                    statoConnessione = statusText(syncState == SyncState.Offline, inCoda) ?: "online",
                    pending = inCoda,
                    onItem = { voce ->
                        scope.launch { drawerState.close() }
                        when (voce) {
                            MenuItem.SETTINGS -> overlay = Overlay.Settings()
                            MenuItem.SYNC -> overlay = Overlay.Settings(scrollToSync = true)
                            MenuItem.UPDATES -> overlay = Overlay.Updates()
                            MenuItem.AI -> overlay = Overlay.Model()
                            else -> Unit
                        }
                    },
                    onLock = {
                        scope.launch { drawerState.close() }
                        container.lock.lock()
                    },
                    updateAvailable = aggiornamento,
                )
            },
        ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = { Icon(t.icon, contentDescription = null) },
                            label = { Text(t.label) },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                        )
                    }
                }
            },
            modifier = Modifier.apriDalBordo(attivo = overlay == null, onOpen = apriMenu),
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding(),
            ) {
                avviso?.let {
                    AlertBanner(
                        it,
                        onReplaceToken = onReplaceToken,
                        onShowSync = { overlay = Overlay.Settings(scrollToSync = true) },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = { fadeThrough(ridotte) },
                    label = "schede",
                    modifier = Modifier.weight(1f),
                ) { t ->
                    when (t) {
                        Tab.INSERT -> InsertScreen(
                            vm = viewModel(factory = InsertViewModel.factory(db, container.writer, container.prefs)),
                            onOpenAmount = { prefill, kind -> overlay = Overlay.Amount(prefill, kind) },
                            onOpenDraft = { overlay = Overlay.Draft(it) },
                            pendingDrafts = bozzeSospese,
                            onResumeDraft = { overlay = Overlay.Draft(DraftStart(null, "", resumeId = it)) },
                            onDiscardDraft = { id -> stato.viewModelScope.launch { bozze.discard(id) } },
                            waitingDrafts = bozzeInAttesa.size,
                            onRetryWaiting = container::retryWaitingDrafts,
                            onWaitingOnPhone = {
                                bozzeInAttesa.firstOrNull()?.let {
                                    overlay = Overlay.Draft(DraftStart(null, "", resumeId = it.draft.id, onPhone = true))
                                }
                            },
                            onOpenMenu = apriMenu,
                            offline = syncState == SyncState.Offline,
                            snackbar = conferma,
                        )
                        Tab.TRANSACTIONS -> TransactionsScreen(
                            viewModel(
                                factory = TransactionsViewModel.factory(
                                    db, container.writer, onQueued = container::requestSync,
                                    onReverted = { container.requestSync(force = true) },
                                    session = container.sessions.status,
                                    retentionDays = { container.prefs.photoRetentionDays },
                                    fetchPicture = container.imageSync::fetchOne,
                                ),
                            ),
                            onOpenMenu = apriMenu,
                            onEdit = { overlay = Overlay.Edit(it) },
                            onResolve = { overlay = Overlay.Conflict(it) },
                            onOpenGallery = { paths, start -> overlay = Overlay.Gallery(paths, start) },
                            galleryOpen = overlay is Overlay.Gallery,
                            openLocalId = apriDettaglio,
                            onOpened = { apriDettaglio = null },
                        )
                        Tab.ANALYSIS -> AnalysisPlaceholder(onOpenMenu = apriMenu)
                        Tab.ACCOUNTS -> AccountsScreen(
                            db, container.prefs, onOpenMenu = apriMenu,
                            onOpenPerson = { overlay = Overlay.Person(it) },
                            onNewPerson = { overlay = Overlay.PersonEdit(null) },
                        )
                    }
                }
            }
        }
        }

        // Pagine sopra le schede (e sopra la barra), con il loro spazio per le barre di sistema
        AnimatedContent(
            targetState = overlay.takeIf { it != Overlay.ComingSoon },
            transitionSpec = { sharedAxisX(forward = targetState != null, ridotte = ridotte) },
            label = "pagine",
            modifier = Modifier.fillMaxSize(),
        ) { pagina ->
            when (pagina) {
                is Overlay.Amount -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    // Ogni apertura di "+ Importo" parte da un ViewModel nuovo con il suo precompilato
                    ViewModelScope(stato, ShellState.PAGINA, pagina) {
                        AmountScreen(
                            vm = viewModel(factory = AmountViewModel.factory(db, container.writer, pagina.prefill, pagina.kind, personId = pagina.personId)),
                            onClose = { overlay = pagina.back },
                            onSaved = { localId, messaggio ->
                                // Da "Segna debito" si torna alla pagina della persona, con la conferma lì
                                overlay = pagina.back
                                if (pagina.back == null) tab = Tab.INSERT
                                // Nello scope della shell: l'annullamento non si perde con una rotazione
                                conferma.show(messaggio) { stato.viewModelScope.launch { container.writer.undo(localId) } }
                            },
                            modifier = Modifier.safeDrawingPadding(),
                            showTimeZone = mostraFuso,
                        )
                    }
                }
                is Overlay.Edit -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ViewModelScope(stato, ShellState.PAGINA, pagina) {
                        EditScreen(
                            vm = viewModel(
                                factory = AmountViewModel.factory(db, container.writer, null, TxKind.EXPENSE, editLocalId = pagina.localId),
                            ),
                            onClose = { overlay = pagina.back },
                            onSaved = {
                                overlay = pagina.back
                                container.requestSync()
                            },
                            modifier = Modifier.safeDrawingPadding(),
                            showTimeZone = mostraFuso,
                        )
                    }
                }
                is Overlay.Conflict -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ViewModelScope(stato, ShellState.PAGINA, pagina) {
                        ConflictScreen(
                            vm = viewModel(
                                factory = ConflictViewModel.factory(db, container.writer, pagina.localId, onQueued = container::requestSync),
                            ),
                            onBack = { overlay = pagina.back },
                            modifier = Modifier.safeDrawingPadding(),
                        )
                    }
                }
                is Overlay.Draft -> ViewModelScope(stato, ShellState.PAGINA, pagina) {
                    val bozza: DraftViewModel = viewModel(factory = container.draftFactory(db))
                    LaunchedEffect(bozza) {
                        val ripresa = pagina.start.resumeId
                        if (ripresa != null) bozza.resumeOnce(ripresa, pagina.start.onPhone) else bozza.startOnce(pagina.start.photo, pagina.start.phrase)
                    }
                    val statoBozza by bozza.ui.collectAsState()
                    var modifica by rememberSaveable { mutableStateOf(false) }
                    val sceltePerModifica by remember(db) {
                        amountChoicesFlow(db, TxKind.EXPENSE).catch { emit(AmountChoices()) }
                    }.collectAsState(initial = AmountChoices())
                    val bozzaPronta = statoBozza.draft
                    // Una bozza ripresa non ha la foto nell'avvio: si legge dall'archivio
                    val percorsoFoto = bozzaPronta?.photoPath.takeIf { pagina.start.photo == null }
                    val fotoRipresa by produceState<ByteArray?>(null, percorsoFoto) {
                        value = percorsoFoto?.let { p -> withContext(Dispatchers.IO) { runCatching { bozze.photo(p) }.getOrNull() } }
                    }
                    BackHandler(enabled = modifica) { modifica = false }
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        if (modifica && bozzaPronta != null) {
                            DraftModifyScreen(
                                ui = statoBozza,
                                choices = sceltePerModifica,
                                zone = ZoneId.systemDefault(),
                                onEdit = bozza::edit,
                                onDone = { modifica = false },
                                modifier = Modifier.safeDrawingPadding(),
                            )
                        } else DraftScreen(
                            ui = statoBozza,
                            photo = pagina.start.photo ?: fotoRipresa,
                            onCancel = { bozza.cancel(); overlay = null },
                            // Modifica apre la bozza completa con il passo successivo
                            onEdit = { modifica = true },
                            onConfirm = {
                                val d = statoBozza.draft
                                val piano = statoBozza.plan
                                if (d != null && piano != null) {
                                    val messaggio = draftSaveMessage(d, piano)
                                    // Nello scope della shell: la conferma non si perde con una rotazione
                                    stato.viewModelScope.launch {
                                        val gruppo = bozza.confirm() ?: run {
                                            // Manca la categoria: si sceglie in Modifica
                                            if (bozza.ui.value.askCategory) modifica = true
                                            return@launch
                                        }
                                        overlay = null
                                        tab = Tab.INSERT
                                        conferma.show(messaggio) {
                                            stato.viewModelScope.launch {
                                                container.writer.undoReceipt(gruppo)
                                            }
                                        }
                                    }
                                }
                            },
                            onRole = { riga, scelta -> bozza.setRole(riga, scelta.role, scelta.people, scelta.shares, null) },
                            modifier = Modifier.safeDrawingPadding(),
                            onRetry = bozza::retry,
                            onPhone = bozza::analyzeOnPhone,
                            onClose = { bozza.leave(); overlay = null },
                        )
                    }
                }
                is Overlay.Model -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ViewModelScope(stato, ShellState.PAGINA, pagina) {
                        val context = LocalContext.current.applicationContext
                        ModelSettings(
                            settings = viewModel(factory = SettingsViewModel.factory(db, container)),
                            model = viewModel(factory = ModelViewModel.factory(container, context)),
                            onBack = { overlay = null },
                            modifier = Modifier.safeDrawingPadding(),
                        )
                    }
                }
                is Overlay.Gallery -> GalleryScreen(pagina.paths, pagina.start, onClose = { overlay = pagina.back })
                is Overlay.Person -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ViewModelScope(stato, ShellState.PAGINA, pagina) {
                        PersonScreen(
                            vm = viewModel(
                                factory = PersonViewModel.factory(
                                    db, container.writer, pagina.id, container.sessions.status,
                                    onQueued = container::requestSync,
                                    onReverted = { container.requestSync(force = true) },
                                    retentionDays = { container.prefs.photoRetentionDays },
                                ),
                            ),
                            snackbar = conferma,
                            onBack = { overlay = null },
                            onEditPerson = { overlay = Overlay.PersonEdit(it, back = pagina) },
                            onMarkDebt = { overlay = Overlay.Amount(null, TxKind.EXPENSE, personId = it, back = pagina) },
                            onSaved = { localId, messaggio ->
                                // Nello scope della shell: l'annullamento non si perde con una rotazione
                                conferma.show(messaggio) { stato.viewModelScope.launch { container.writer.undo(localId) } }
                            },
                            onEdit = { overlay = Overlay.Edit(it, back = pagina) },
                            onResolve = { overlay = Overlay.Conflict(it, back = pagina) },
                            onOpenGallery = { paths, start -> overlay = Overlay.Gallery(paths, start, back = pagina) },
                            modifier = Modifier.safeDrawingPadding(),
                        )
                    }
                }
                is Overlay.PersonEdit -> ViewModelScope(stato, ShellState.PAGINA, pagina) {
                    PersonEditScreen(
                        vm = viewModel(factory = PersonEditViewModel.factory(db, container.writer, pagina.id)),
                        onClose = { overlay = pagina.back },
                        onSaved = {
                            overlay = pagina.back
                            container.requestSync()
                        },
                        // Persona eliminata: si chiudono anche la sua pagina e si torna a Conti (la scheda Debiti resta)
                        onDeleted = {
                            overlay = null
                            container.requestSync()
                        },
                        modifier = Modifier.safeDrawingPadding(),
                    )
                }
                is Overlay.Updates -> ViewModelScope(stato, ShellState.PAGINA, pagina) {
                    val context = LocalContext.current.applicationContext
                    UpdatesScreen(
                        vm = viewModel(factory = UpdateViewModel.factory(container, context.cacheDir, PackageApkInstaller(context))),
                        onBack = { overlay = null },
                        modifier = Modifier.safeDrawingPadding(),
                    )
                }
                is Overlay.Settings -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    // Ogni apertura ricalcola la finestra delle abituali e l'ora dei suggerimenti
                    ViewModelScope(stato, ShellState.PAGINA, pagina) {
                        SettingsScreen(
                            vm = viewModel(factory = SettingsViewModel.factory(db, container)),
                            syncState = syncState,
                            tokenFingerprint = container.tokenFingerprint(),
                            onBack = { overlay = null },
                            onSyncNow = { container.requestSync(force = true) },
                            onReplaceToken = { overlay = null; onReplaceToken() },
                            onWipe = onWipe,
                            onLogin = onLogin,
                            onLoggedOut = onLoggedOut,
                            modifier = Modifier.safeDrawingPadding(),
                            scrollToSync = pagina.scrollToSync,
                            onOpenProblem = { problema ->
                                if (problema.conflict) {
                                    overlay = Overlay.Conflict(problema.localId)
                                } else {
                                    apriDettaglio = problema.localId
                                    overlay = null
                                    tab = Tab.TRANSACTIONS
                                }
                            },
                        )
                    }
                }
                else -> Unit
            }
        }

        if (overlay == null) {
            UpdateToast(
                version = stato.updateToast,
                onUpdate = {
                    stato.updateToast = null
                    overlay = Overlay.Updates()
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 92.dp),
            )
        }

        if (overlay == Overlay.ComingSoon) InArrivo(onDismiss = { overlay = null })
    }
}

/**
 * Apre il menu laterale con un trascinamento verso destra iniziato nella fascia del bordo sinistro
 * ([EDGE_ZONE]). Guarda gli eventi prima dei figli (passaggio Initial) ma li consuma solo quando il
 * trascinamento supera la soglia: i tocchi nella fascia (es. ☰) arrivano ai pulsanti come sempre.
 */
private fun Modifier.apriDalBordo(attivo: Boolean, onOpen: () -> Unit): Modifier = pointerInput(attivo, onOpen) {
    if (!attivo) return@pointerInput
    val bordo = EDGE_ZONE.toPx()
    val soglia = viewConfiguration.touchSlop
    awaitEachGesture {
        val giu = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!inEdgeZone(giu.position.x, bordo)) return@awaitEachGesture
        var aperto = false
        while (true) {
            val evento = awaitPointerEvent(PointerEventPass.Initial)
            val dito = evento.changes.firstOrNull { it.id == giu.id } ?: break
            if (!dito.pressed) break
            if (aperto) {
                // Il resto del gesto è del menu: i figli non lo vedono
                dito.consume()
                continue
            }
            val dx = dito.position.x - giu.position.x
            val dy = dito.position.y - giu.position.y
            when {
                dx > soglia && dx > abs(dy) -> {
                    dito.consume()
                    aperto = true
                    onOpen()
                }
                // Verso sinistra o in verticale: non è il menu, il gesto resta ai figli
                dx < -soglia || abs(dy) > soglia -> break
            }
        }
    }
}

/** Foglio per Scrivi, Foto e Voce, non ancora disponibili in questa fase. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InArrivo(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            EmptyState(
                Icons.Rounded.AutoAwesome,
                "In arrivo",
                "Scrivere, fotografare uno scontrino o dettare una spesa arriverà con un prossimo aggiornamento",
            )
            Button(onClick = onDismiss) { Text("Ho capito") }
        }
    }
}

/** Cambio scheda: dissolvenza incrociata (fade-through); con animazioni ridotte una dissolvenza breve. */
private fun fadeThrough(ridotte: Boolean): ContentTransform =
    if (ridotte) {
        fadeIn(tween(MonetaMotion.Fast)) togetherWith fadeOut(tween(MonetaMotion.Fast))
    } else {
        fadeIn(tween(210, delayMillis = 90)) togetherWith fadeOut(tween(90))
    }

/** Ingresso nelle pagine: asse condiviso orizzontale; con animazioni ridotte una dissolvenza breve. */
private fun sharedAxisX(forward: Boolean, ridotte: Boolean): ContentTransform {
    if (ridotte) return fadeIn(tween(MonetaMotion.Fast)) togetherWith fadeOut(tween(MonetaMotion.Fast))
    val verso = if (forward) 1 else -1
    val durata = 300
    return (slideInHorizontally(tween(durata)) { verso * it / 10 } + fadeIn(tween(durata / 2, delayMillis = durata / 4))) togetherWith
        (slideOutHorizontally(tween(durata)) { -verso * it / 10 } + fadeOut(tween(durata / 4)))
}

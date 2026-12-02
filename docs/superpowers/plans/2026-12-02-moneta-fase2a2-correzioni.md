# Moneta fase 2a.2 — seconda revisione Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Applicare la seconda revisione dell'utente (spec §15): tipo a colori in Inserisci, barra in alto unica su ogni pagina, selettore del tipo centrato in "+ Importo", icone di categoria senza riquadro, selettore di categoria a cassetto in due livelli.

**Architecture:** App Android Compose esistente (modulo `app`, package `it.finanze.app`, sorgenti in `app/src/main/kotlin/it/finanze/app`). Nuovi componenti condivisi in `ui/components`; la logica non visiva (tinta dell'icona, navigazione e ricerca del selettore) è in funzioni pure testate con JUnit sulla JVM. Niente test di UI Compose (il progetto non ha le dipendenze ui-test): le parti visive si verificano con `assembleDebug` e sul telefono.

**Tech Stack:** Kotlin 2.1.0, Jetpack Compose (BOM 2024.12.01, Material 3 1.3.1), JUnit4 + Robolectric 4.14.1.

**Spec:** `docs/superpowers/specs/2026-12-01-moneta-ui-design.md` §15 (prevale su §14 e precedenti).

## Global Constraints

- Lingua: testi dell'interfaccia, commenti KDoc e messaggi di commit in italiano (stile dei file esistenti; nomi locali in italiano come nel codice attuale).
- Colori per tipo solo da `TxKind.colors()` (`ui/theme/Color.kt`): uscita fill #D93A3F, entrata #C6F432, trasferimento #7C4DFF; alone `glow`.
- Passaggio di colore fra tipi: 400 ms; con `LocalReducedMotion.current` vero si usa `MonetaMotion.Fast`.
- Sfondo app `#0F0D14` (`MaterialTheme.colorScheme.background`); `onSurfaceVariant` `#9C96AB`.
- Tocchi: bersagli di almeno 48 dp.
- Niente nuove dipendenze Gradle.
- Ogni task: `./gradlew :app:testDebugUnitTest` e `./gradlew :app:assembleDebug` verdi prima del commit (da Git Bash nella radice del repo; JDK 17).
- Commit con messaggio Conventional Commits in italiano, chiuso da `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Branch `design/ui-moneta`; niente merge né push.

## Review Focus

- Colore di categoria molto scuro (es. #000080, #1C1925) sul fondo notte: l'icona deve restare leggibile (≥ 3:1) — coperto dai test di `categoryTint` (Task 1).
- Categoria con colore "000000" o senza colore: icona grigia del tema, mai nera — test in Task 1.
- Tasto Indietro di Android con il cassetto categoria al livello 2: torna al livello 1, non chiude né esce da "+ Importo" — `pickerBack` in Task 4 più `BackHandler` nel cassetto.
- Ricerca che trova la principale per nome: devono comparire tutte le sue sottocategorie — test di `searchCategories` in Task 4.
- Selettore categoria aperto dai Dettagli: alla chiusura i Dettagli si riaprono (comportamento attuale di `riapriDettagli`, da conservare) — Task 4.

---

### Task 1: Icone di categoria senza riquadro

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/ui/components/CategoryIcon.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/amount/AmountScreen.kt`, `app/src/main/kotlin/it/finanze/app/ui/amount/DetailsSheet.kt`, `app/src/main/kotlin/it/finanze/app/ui/category/CategoryPicker.kt` (solo le chiamate)
- Test: `app/src/test/kotlin/it/finanze/app/CategoryIconsTest.kt`

**Interfaces:**
- Produces: `fun categoryTint(color: Color?, background: Color = Color(0xFF0F0D14), neutral: Color = Color(0xFF9C96AB)): Color` (pura) e `@Composable fun CategoryIcon(icon: ImageVector, color: Color?, size: Dp = 24.dp, modifier: Modifier = Modifier)` — icona sola, fondo trasparente, `tint = categoryTint(color)`. `CategoryEntity.badge()` e `CategoryNode?.badge()` restituiscono `Pair<ImageVector, Color?>` (null = nessun colore; sparisce `ColoreNeutro`). Si rimuovono `CategoryBadge` e `badgeIconColor`.

- [ ] **Step 1: Test che falliscono** in `CategoryIconsTest` (sostituiscono `iconaLeggibileSuOgniColore`):
  - `categoryTint(null)` == `Color(0xFF9C96AB)`
  - `categoryTint(Color(0xFFD93A3F))` == `Color(0xFFD93A3F)` (già ≥ 3:1: invariato)
  - per ciascuno di `0xFF000080, 0xFF1C1925, 0xFF000001, 0xFF3A2780, 0xFF7C4DFF, 0xFFC6F432`: `contrastRatio(categoryTint(Color(it)), Color(0xFF0F0D14)) >= 3.0`
  - `categoryTint(Color(0xFF000080))` non è bianco puro (si schiarisce quanto basta, non oltre): `contrastRatio(..., bg) < 4.5`
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "it.finanze.app.CategoryIconsTest"` → FAIL (simboli mancanti).
- [ ] **Step 3: Implementare** `categoryTint`: se `color` è null → `neutral`; altrimenti `lerp(color, Color.White, t)` col più piccolo `t` in passi di 0,05 da 0 a 1 tale che il contrasto su `background` sia ≥ 3.0. Poi `CategoryIcon` e il cambio di tipo di `badge()`. EzbIcons.color già restituisce null per "000000".
- [ ] **Step 4:** sostituire ogni `CategoryBadge(...)` con `CategoryIcon(...)` alle stesse dimensioni di ingombro (la cella resta allineata: usare `Modifier.size(<vecchia size>)` con l'icona al 75% centrata, oppure `size` = vecchia size × 0,75 — scegliere e mantenere l'allineamento del testo). L'icona del negozio in `DetailsSheet` diventa `CategoryIcon(Icons.Rounded.Storefront, null)`. In `CategoryPicker` togliere `ColoreNeutro` locale e passare `n.color?.let { Color(it) }`.
- [ ] **Step 5:** test completi + `assembleDebug` verdi.
- [ ] **Step 6: Commit** `fix(app): icone di categoria senza riquadro, colorate sull'icona`

### Task 2: Barra in alto unica e selettore del tipo centrato

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/components/MonetaTopBar.kt`
- Modify: `ui/components/TypeSelector.kt`, `ui/insert/InsertScreen.kt`, `ui/transactions/TransactionsScreen.kt`, `ui/analysis/AnalysisPlaceholder.kt`, `ui/accounts/AccountsScreen.kt`, `ui/settings/SettingsScreen.kt`, `ui/amount/AmountScreen.kt`
- Test: `app/src/test/kotlin/it/finanze/app/ComponentsTest.kt`

**Interfaces:**
- Produces: `enum class TopBarNav(val description: String) { MENU("Menu"), BACK("Indietro"), CLOSE("Chiudi") }` con `TopBarNav.icon(): ImageVector` (Menu, AutoMirrored ArrowBack, Close — Icons.Rounded); `@Composable fun MonetaTopBar(title: String, nav: TopBarNav, onNav: () -> Unit, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {})` — `Row` alta 64 dp, padding orizzontale 4 dp, `IconButton` con `contentDescription = nav.description` e tinta `onSurfaceVariant`, 4 dp, titolo `titleLarge` con `Modifier.weight(1f)` e `maxLines = 1`, poi le azioni. Il titolo ha `semantics { heading() }`.
- Produces: `TypeSelector(selected, onSelect, modifier, compact: Boolean = false)` — con `compact = true` il selettore non riempie la larghezza: segmenti di larghezza uguale, ciascuno `widthIn(min = 96.dp)` e largo quanto il più largo dei testi (+ 16 dp per lato); indicatore e molla invariati.

- [ ] **Step 1: Test che falliscono** in `ComponentsTest`: `TopBarNav.MENU.description == "Menu"`, `BACK == "Indietro"`, `CLOSE == "Chiudi"`.
- [ ] **Step 2:** eseguire → FAIL.
- [ ] **Step 3:** creare `MonetaTopBar` e `TopBarNav`.
- [ ] **Step 4: Applicare** (spec §15.2–15.3):
  - Inserisci: `RigaStato` sostituita da `MonetaTopBar("Inserisci", MENU, onOpenMenu)` con, in `actions`, l'icona nuvola 14 dp + testo `statusText(...)` (`labelSmall`, `onSurfaceVariant`) e 12 dp di margine a destra, solo se `statusText` non è null. La Column ha già `padding(horizontal = 16.dp)`: la barra va fuori da quel padding (o compensa) così l'icona ☰ resta a 4 dp dal bordo come nelle altre pagine.
  - Movimenti: `MonetaTopBar("Movimenti", MENU, ...)` con l'azione ricerca esistente.
  - Analisi e Conti: `MonetaTopBar("Analisi"/"Conti", MENU, ...)`; le `PillTabs` vanno su una riga sotto, a tutta larghezza col padding orizzontale di 16 dp.
  - Impostazioni: `MonetaTopBar("Impostazioni", BACK, onBack)`.
  - Nuovo movimento: `MonetaTopBar("Nuovo movimento", CLOSE, onClose)`; sotto, `TypeSelector(ui.kind, vm::selectKind, Modifier.align(CenterHorizontally), compact = true)`. Mantenere la Column con `swipeToChangeKind`.
- [ ] **Step 5:** test + `assembleDebug` verdi.
- [ ] **Step 6: Commit** `feat(app): barra in alto unica su ogni pagina e selettore del tipo centrato`

### Task 3: Inserisci con il tipo a colori

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/components/KindTint.kt`
- Modify: `ui/amount/AmountScreen.kt`, `ui/insert/InsertScreen.kt`

**Interfaces:**
- Produces: `@Composable fun animatedKindColors(kind: TxKind): KindColors` — i quattro colori di `kind.colors()` animati con `animateColorAsState` (tween 400 ms, `MonetaMotion.Fast` con animazioni ridotte; etichette distinte); `@Composable fun TypeGlow(color: Color, modifier: Modifier = Modifier)` — il `Box` alto 320 dp con il gradiente radiale oggi inline in `AmountScreen` (centro in alto al centro, raggio `size.width * 0.85f`, da `color` a trasparente).
- Consumes: `KindColors`, `TxKind.colors()` da `ui/theme/Color.kt`.

- [ ] **Step 1:** estrarre `animatedKindColors` e `TypeGlow` da `AmountScreen` (comportamento identico: AmountScreen li usa al posto del codice inline, `CAMBIO_TIPO_MS` si sposta in `KindTint.kt`).
- [ ] **Step 2:** in `InsertScreen`: `TypeGlow` dietro al contenuto (primo figlio del `Box` dentro la `Surface`), e il pulsante "Importo" di `BarraInBasso` con `ButtonDefaults.buttonColors(containerColor = fill, contentColor = onFill)` presi da `animatedKindColors(ui.kind)`.
- [ ] **Step 3:** test completi + `assembleDebug` verdi.
- [ ] **Step 4: Commit** `feat(app): Inserisci con alone e pulsante nel colore del tipo`

### Task 4: Selettore di categoria a cassetto in due livelli

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/category/CategoryPickerNav.kt`
- Modify (riscrittura): `app/src/main/kotlin/it/finanze/app/ui/category/CategoryPicker.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/amount/AmountScreen.kt`
- Test: `app/src/test/kotlin/it/finanze/app/CategoryPickerNavTest.kt`

**Interfaces:**
- Produces (in `CategoryPickerNav.kt`, puri):
  - `sealed interface PickerPage { data object Root : PickerPage; data class Children(val parentId: String) : PickerPage }`
  - `fun pickerBack(page: PickerPage): PickerPage?` — `Children` → `Root`; `Root` → `null` (= chiudere).
  - `data class SearchHit(val parent: CategoryNode, val child: CategoryNode)`
  - `fun searchCategories(tree: List<CategoryNode>, query: String): List<SearchHit>` — chiave `query.trim().lowercase(Locale.ITALIAN)`; vuota → lista vuota; se il nome della principale contiene la chiave, tutte le sue figlie; altrimenti le figlie il cui nome la contiene; ordine dell'albero, senza doppioni.
  - `fun parentOf(tree: List<CategoryNode>, childId: String?): CategoryNode?`
- Produces: `@Composable fun CategoryPickerSheet(tree: List<CategoryNode>, recent: List<CategoryNode>, selectedId: String?, onPick: (String) -> Unit, onDismiss: () -> Unit)` — sostituisce `CategoryPicker`.
- Consumes: `CategoryIcon`, `categoryTint` (Task 1); `CategoryNode` (`domain/CategoryTree.kt`).

- [ ] **Step 1: Test che falliscono** in `CategoryPickerNavTest` con un albero di prova (Cibo e Bevande: Bar, Drinks, Ristorante; Trasporti: Treno, Carburante):
  - `pickerBack(PickerPage.Children("cibo")) == PickerPage.Root`; `pickerBack(PickerPage.Root) == null`
  - `searchCategories(tree, "  ")` vuota
  - `searchCategories(tree, "BAR").map { it.child.name } == listOf("Bar")`
  - `searchCategories(tree, "cibo").map { it.child.name } == listOf("Bar", "Drinks", "Ristorante")`
  - `searchCategories(tree, "r")` contiene ogni figlia una sola volta (niente doppioni quando principale e figlia combaciano)
  - `parentOf(tree, "treno")?.name == "Trasporti"`; `parentOf(tree, null) == null`
- [ ] **Step 2:** eseguire → FAIL.
- [ ] **Step 3:** implementare le funzioni pure.
- [ ] **Step 4: `CategoryPickerSheet`** (spec §15.5): `ModalBottomSheet(skipPartiallyExpanded = true)`; stato `var pagina by rememberSaveable` (salvare come `String?` del parentId: null = Root) e `query` (rememberSaveable); `BackHandler(enabled = pagina è Children) { pagina = Root }`; `AnimatedContent` sulla pagina con `slideInHorizontally { it } + fadeIn` / `slideOutHorizontally { -it } + fadeOut` andando avanti e l'inverso tornando indietro, 250 ms; con animazioni ridotte solo dissolvenza `MonetaMotion.Fast`.
  - Root: riga intestazione (titolo "Categorie" `titleLarge`, ✕ "Chiudi" → `onDismiss`); `OutlinedTextField` "Cerca categoria"; senza ricerca: "Recenti" (chip come oggi, scelta diretta) e righe delle principali alte almeno 56 dp: `CategoryIcon` 24 dp, nome `titleMedium`, "N sottocategorie" `labelSmall`, freccia `ChevronRight`; sfondo `primaryContainer` sulla principale di `parentOf(tree, selectedId)`. Con ricerca: righe dei `SearchHit` (icona, nome figlia, principale sotto), o `EmptyState(SearchOff, "Nessuna categoria", "Prova con un altro nome.")`.
  - Children: intestazione con `IconButton` ← "Indietro" e nome della principale; righe delle figlie alte almeno 56 dp con icona, nome, `Check` in `primary` sulla selezionata.
  - Scelta (figlia, hit o recente): `onPick(id)`. Elenchi in `LazyColumn` con `heightIn(max = …)` o `fillMaxHeight(0.85f)` per non superare lo schermo; `navigationBarsPadding()`.
- [ ] **Step 5:** in `AmountScreen` togliere l'overlay `AnimatedVisibility` a tutto schermo e mostrare `if (selettore) CategoryPickerSheet(..., onPick = { vm.setCategory(it); chiudiSelettore() }, onDismiss = ::chiudiSelettore)`; la logica `riapriDettagli` resta. Eliminare il vecchio `CategoryPicker` e gli import inutili.
- [ ] **Step 6:** test completi + `assembleDebug` verdi.
- [ ] **Step 7: Commit** `feat(app): selettore di categoria a cassetto in due livelli`

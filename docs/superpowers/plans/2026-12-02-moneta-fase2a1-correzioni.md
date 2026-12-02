# Moneta — Fase 2a.1: correzioni dopo la prima prova · Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Applicare il riscontro dell'utente sulla fase 2a: categorie corrette, colori per tipo (uscita rossa, entrata lime, trasferimento viola), campo "Cosa" usato anche per riconoscere le abituali, categorie con icona e colore del server e selettore con sottocategorie, Dettagli ridisegnati, menu laterale, sblocco automatico.

**Architecture:** Stesse regole della fase 2a (UI sottile, logica pura in `domain`, ViewModel testati con DB in memoria). Unica modifica allo schema: `categories` guadagna `icon` e `color` (migrazione Room 1 → 2). La descrizione (`comment`) porta l'articolo.

**Tech Stack:** come fase 2a.

**Spec:** `docs/superpowers/specs/2026-12-01-moneta-ui-design.md` **§14** (vale su tutto il resto), bozze `docs/superpowers/specs/2026-12-02-moneta-correzioni-bozze.html` (aspetto; i colori per tipo sono quelli di §14.1, non quelli della bozza), elenco icone `docs/superpowers/specs/ezb-category-icons.md`.

## Global Constraints

- Vincoli della fase 2a (`docs/superpowers/plans/2026-12-01-moneta-fase2a-interfaccia.md`, Global Constraints) restano validi, **tranne** "Le uscite non sono mai rosse": ora uscita = rosso `#D93A3F` (testo su pieno `#FFFFFF`; importi `#FF7A7A`), entrata = lime `#C6F432` (testo su pieno `#0E0F0C`), trasferimento = viola `#7C4DFF` (testo su pieno `#FFFFFF`; importi `#A98BFF`). Gli errori restano `error #F2B8B5` con icona e testo.
- Tipo categoria sul server: 1 entrata, 2 uscita, 3 trasferimento; tipo movimento: 2, 3, 4. Mai confrontarli direttamente.
- Articolo = testo della descrizione prima di `" — "`; confronto senza maiuscole/minuscole e senza spazi ai bordi (`trim().lowercase(Locale.ITALIAN)`).
- La migrazione del database non perde dati (le transazioni `pending` devono sopravvivere).

## Review Focus

1. **Aggiornamento dell'app con spese in coda:** migrazione 1 → 2 con righe `pending` presenti → righe intatte, nuove colonne con default → test in Task 3.
2. **Articolo scritto in modi diversi** ("Tè al limone", "tè al limone ", "TÈ AL LIMONE") → una sola abituale, etichetta come l'ultima volta → test in Task 6.
3. **Categoria con id icona sconosciuto o colore non valido** ("", "zzz", "0") → icona dedotta dal nome e colore `#6B6680`, nessun crash → test in Task 3.
4. **Annullamento della richiesta impronta** → nessuna nuova richiesta automatica finché non si ri-blocca; il pulsante funziona → test in Task 1.
5. **Nota con il separatore** ("Monster — per Nicola") → articolo "Monster" per le frequenze, descrizione intera sul server, mai oltre 255 caratteri → test in Task 5.

---

### Task 1: Correzioni rapide (categorie per tipo, scritta, sblocco automatico)

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/domain/CategoryTypes.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/amount/AmountViewModel.kt`, `AmountScreen.kt`, `app/src/main/kotlin/it/finanze/app/MainActivity.kt`, `app/src/main/kotlin/it/finanze/app/ui/lock/LockScreen.kt`, ogni altro punto che confronta `CategoryEntity.type` con un tipo di movimento (cercare `.type ==` sulle categorie)
- Test: `app/src/test/kotlin/it/finanze/app/CategoryTypesTest.kt`, `AmountViewModelTest.kt`, `app/src/test/kotlin/it/finanze/app/AutoUnlockTest.kt`

**Interfaces:**
- Produces: `fun categoryTypeFor(txType: Int): Int` (2→1, 3→2, 4→3; altro → `IllegalArgumentException`); `class AutoUnlock { fun shouldPrompt(lockEpoch: Int): Boolean; fun onPrompted(lockEpoch: Int) }` — chiede una sola volta per ogni blocco (`lockEpoch` cresce a ogni blocco).
- `AppLock` espone `val lockEpoch: StateFlow<Int>` (incrementato a ogni passaggio sbloccato → bloccato e all'avvio).

- [ ] **Step 1: Test che falliscono.** `CategoryTypesTest`: mappa 2→1, 3→2, 4→3; 1 lancia. `AmountViewModelTest.categorieDelTipoGiusto()`: con categorie uscita (tipo 2) "Supermercato", entrata (tipo 1) "Stipendio", trasferimento (tipo 3) "Prelievo" → in Uscita si possono scegliere solo le uscite, in Entrata solo le entrate, in Trasferimento solo i trasferimenti. `AutoUnlockTest`: primo `shouldPrompt(1)` vero, dopo `onPrompted(1)` falso, `shouldPrompt(2)` vero.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*CategoryTypesTest*" --tests "*AmountViewModelTest*" --tests "*AutoUnlockTest*"` → FAIL.
- [ ] **Step 3:** Implementare; rimuovere la scritta `missingHint` da `AmountScreen` (Salva resta disabilitato finché manca la categoria; dal Task 5 aprirà il selettore); in `MainActivity` un `LaunchedEffect(lockEpoch)` sulla schermata di blocco chiama `authenticate()` se `AutoUnlock.shouldPrompt` (lo stato `AutoUnlock` vive nell'Activity, non nella composizione).
- [ ] **Step 4:** test → PASS; `./gradlew :app:testDebugUnitTest :app:assembleDebug` verde.
- [ ] **Step 5: Commit** `fix(app): categorie del tipo giusto, niente scritta sopra il tastierino, impronta automatica`.

### Task 2: Colori per tipo

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/ui/theme/Color.kt` (nuovi token), `app/src/main/kotlin/it/finanze/app/ui/components/TypeSelector.kt`, `app/src/main/kotlin/it/finanze/app/ui/transactions/TransactionsScreen.kt`, `app/src/main/kotlin/it/finanze/app/ui/insert/InsertScreen.kt` (importi delle tessere), `app/src/test/kotlin/it/finanze/app/ThemeTest.kt`

**Interfaces:**
- Produces: `data class KindColors(val fill: Color, val onFill: Color, val text: Color, val glow: Color)`; `fun TxKind.colors(): KindColors` con i valori di Global Constraints (glow: uscita `Color(0x47D93A3F)`, entrata `Color(0x33C6F432)`, trasferimento `Color(0x4D7C4DFF)`).
- `TypeSelector`: l'indicatore prende `selected.colors().fill` con `animateColorAsState` 400 ms (snap con animazioni ridotte); il testo selezionato `onFill`.
- Movimenti e tessere: importi con segno nel colore `text` del tipo.

- [ ] **Step 1: Test che falliscono** (`ThemeTest`): `contrastRatio(onFill, fill) >= 4.5` per i tre tipi; `contrastRatio(text, background) >= 4.5` per i tre tipi; valori esatti dei `fill`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*ThemeTest*"` → FAIL.
- [ ] **Step 3:** Implementare e applicare.
- [ ] **Step 4:** test → PASS; build verde.
- [ ] **Step 5: Commit** `feat(app): colore per tipo di movimento (uscita rossa, entrata lime, trasferimento viola)`.

### Task 3: Icone e colori delle categorie

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/data/local/Entities.kt` (`CategoryEntity` + `icon: String`, `color: String`), `FinanzeDatabase.kt` (versione 2 + `MIGRATION_1_2`), `app/src/main/kotlin/it/finanze/app/data/remote/Mappers.kt`, `app/build.gradle.kts` (schemi Room come asset dei test)
- Create: `app/src/main/kotlin/it/finanze/app/ui/components/CategoryIcon.kt`, `app/src/main/kotlin/it/finanze/app/domain/EzbIcons.kt`
- Test: `app/src/test/kotlin/it/finanze/app/MigrationTest.kt`, `app/src/test/kotlin/it/finanze/app/EzbIconsTest.kt`, `MappersTest.kt`

**Interfaces:**
- `CategoryEntity(..., icon: String = "", color: String = "")`; migrazione: `ALTER TABLE categories ADD COLUMN icon TEXT NOT NULL DEFAULT ''` e lo stesso per `color`; schema esportato `2.json`.
- `object EzbIcons { fun key(iconId: String, categoryName: String): IconKey2; fun color(hex: String): Long? }` — `IconKey2` è un enum di icone Material Rounded che copre i gruppi di `ezb-category-icons.md` (almeno: cibo, caffè, bar/cocktail, birra/vino, pizza/hamburger, gelato/dolci, frutta, abbigliamento, gioielli, casa, negozio, mobili, bollette/luce, attrezzi, pulizie, acqua, fuoco, fattura, autobus/tram, taxi/auto, benzina, ricarica, bici/moto, treno, nave, aereo, telefono, computer, wifi, tv, posta, spedizione, cuore, palestra/sport, calcio, musica, film, gioco, dadi/carte, animali, spiaggia, viaggio/hotel, libro, istruzione, regalo, torta, salute/ospedale, farmaci, occhiali, banca, monete, ricevuta, carta di credito, salvadanaio, lavoro/valigetta, portafoglio, trofeo, grafico, scambio/trasferimento, stella, borsa/cesto/carrello della spesa, contanti, marchi → negozio online/app/gioco/servizi, altro). Mappare **ogni** id dell'elenco a una voce; id sconosciuto o `"0"`/"" → `iconFor(categoryName)` convertito; `color("FF6B00") == 0xFFFF6B00`, `color("")`/`"zzz"` → null (UI: `#6B6680`).
- `@Composable fun CategoryBadge(icon: ImageVector, color: Color, size: Dp = 28.dp)` (quadrato arrotondato 9 dp, icona bianca 60%); `fun CategoryEntity.badge(): Pair<ImageVector, Color>` (le sottocategorie senza icona prendono quella del genitore — risolto dal chiamante passando il genitore).

- [ ] **Step 1: Test che falliscono.** `MigrationTest` (Robolectric + `MigrationTestHelper`, schemi da `app/schemas` come asset dei test): DB v1 con una categoria e una transazione `pending` → migrazione → categoria con `icon == ""`, `color == ""`, transazione intatta. `EzbIconsTest`: `key("31","x") == COFFEE`; `key("341","x") == FUEL`; `key("5102","x") == SHOPPING_CART`; `key("999999","Caffè") == COFFEE` (ripiego sul nome); ogni id dell'elenco `ezb-category-icons.md` ha una voce (test che legge l'elenco copiato in una costante di test); `color` come sopra. `MappersTest`: icona e colore copiati dal DTO.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*MigrationTest*" --tests "*EzbIconsTest*" --tests "*MappersTest*"` → FAIL.
- [ ] **Step 3:** Implementare (le icone Material: `Icons.Rounded.*`).
- [ ] **Step 4:** test → PASS; build verde.
- [ ] **Step 5: Commit** `feat(app): icone e colori delle categorie da ezBookkeeping`.

### Task 4: Selettore categoria

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/category/CategoryPicker.kt`, `app/src/main/kotlin/it/finanze/app/domain/CategoryTree.kt`
- Test: `app/src/test/kotlin/it/finanze/app/CategoryTreeTest.kt`

**Interfaces:**
- `data class CategoryNode(val id: String, val name: String, val icon: ImageVector?, val color: Long?, val children: List<CategoryNode>)` (in `domain` usare `IconKey2` invece di `ImageVector`); `fun buildTree(categories: List<CategoryEntity>, categoryType: Int): List<CategoryNode>` — solo non nascoste, del tipo categoria dato, ordinate per `displayOrder`; principali senza figli visibili escluse; `fun recentCategories(history: List<TransactionEntity>, categories: List<CategoryEntity>, txType: Int, limit: Int = 3): List<CategoryEntity>`.
- `@Composable fun CategoryPicker(tree: List<CategoryNode>, recent: List<CategoryNode>, selectedId: String?, onPick: (String) -> Unit, onClose: () -> Unit)` — schermo intero sopra la pagina (`Overlay` della shell o `Dialog` a tutto schermo): ricerca, recenti, elenco principali espandibili (una aperta alla volta, si apre quella della selezione corrente), griglia 3 colonne di sottocategorie; aspetto come bozza (terzo telefono).

- [ ] **Step 1: Test che falliscono** (`CategoryTreeTest`): albero per tipo 2 con 2 principali e 3 figlie, una nascosta → nascosta esclusa; principale senza figli visibili esclusa; ordine per `displayOrder`; recenti = ultime 3 distinte del tipo movimento.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*CategoryTreeTest*"` → FAIL.
- [ ] **Step 3:** Implementare.
- [ ] **Step 4:** test → PASS; build verde.
- [ ] **Step 5: Commit** `feat(app): selettore categoria con sottocategorie, icone e colori`.

### Task 5: "+ Importo" e Dettagli rinnovati

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/ui/amount/AmountViewModel.kt`, `AmountScreen.kt`, `DetailsSheet.kt`
- Create: `app/src/main/kotlin/it/finanze/app/domain/Items.kt`
- Test: `app/src/test/kotlin/it/finanze/app/ItemsTest.kt`, `AmountViewModelTest.kt`

**Interfaces:**
- `object Items { fun itemOf(comment: String): String? /* testo prima di " — ", trim, null se vuoto */; fun norm(item: String): String /* trim + lowercase(Locale.ITALIAN) */; fun compose(item: String?, note: String?): String /* "item — note" | item | note | ""; troncata a 255 */; fun suggest(history: List<TransactionEntity>, placeId: String?, placeIds: Set<String>, now: Long, limit: Int = 4): List<String> /* articoli più frequenti in quel negozio negli ultimi 90 giorni, raggruppati per norm, mostrati come l'ultima scrittura */; fun categoryFor(history: List<TransactionEntity>, item: String?, placeId: String?, placeIds: Set<String>): String? /* ultima categoria per (norm(item), luogo), poi per articolo, poi null */ }`.
- `AmountUi` + `item: String`, `itemSuggestions: List<String>`, `note: String`; `AmountViewModel.setItem(s: String)`, `setNote(s: String)`; la categoria si aggiorna da articolo + negozio (spec §14.3) salvo scelta esplicita dell'utente; `save` scrive `comment = Items.compose(item, note)`.
- Schermata (bozza, primo telefono, colori §14.1): alone radiale del tipo (`glow`) animato 400 ms, segno davanti all'importo, campo "Cosa" con suggerimenti, riga Categoria (`CategoryBadge`, nome sottocategoria, principale sotto) + Luogo, riga Adesso/Conto/Dettagli, tastierino, Salva nel colore del tipo. Tocco su Salva senza categoria → apre `CategoryPicker`.
- Dettagli: `ModalBottomSheet` che parte al 33% dell'altezza (`sheetState` espanso con altezza 67% dello schermo), scrim, ombra superiore; ordine e gruppi della spec §14.5; Quando = chip Adesso / Ieri (stessa ora) / Scegli… (Date+TimePicker esistenti).

- [ ] **Step 1: Test che falliscono.** `ItemsTest`: `itemOf("Monster — per Nicola") == "Monster"`; `itemOf("") == null`; `norm(" Tè al Limone ") == "tè al limone"`; `compose("Monster","per Nicola") == "Monster — per Nicola"`; `compose` di 300 caratteri → lunghezza 255; `suggest` con "Tè al limone"×3 (scritture diverse) e "Caffè"×2 al Bar Centrale e "Monster"×4 alla H24 → per Bar Centrale `["tè al limone" scritto come l'ultima volta, "Caffè"]`; `categoryFor`: "Tè al limone" al bar → Bar, alla H24 → Drinks. `AmountViewModelTest`: `salvaConArticoloENota()` (comment "Tè al limone — senza zucchero"); `articoloSceglieCategoria()`; `categoriaEsplicitaNonSovrascritta()`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*ItemsTest*" --tests "*AmountViewModelTest*"` → FAIL.
- [ ] **Step 3:** Implementare.
- [ ] **Step 4:** test → PASS; build verde.
- [ ] **Step 5: Commit** `feat(app): "Cosa" con suggerimenti, tipo a colori e Dettagli ridisegnati`.

### Task 6: Abituali e Movimenti per articolo

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/domain/QuickEntries.kt`, `app/src/main/kotlin/it/finanze/app/ui/components/QuickTile.kt`, `app/src/main/kotlin/it/finanze/app/ui/insert/InsertViewModel.kt`, `app/src/main/kotlin/it/finanze/app/ui/transactions/TransactionsViewModel.kt`, `app/src/main/kotlin/it/finanze/app/ui/settings/SettingsViewModel.kt` (se usa `QuickEntries.build`)
- Test: `app/src/test/kotlin/it/finanze/app/QuickEntriesTest.kt`, `InsertViewModelTest.kt`, `DayGroupsTest.kt` o nuovo test della costruzione riga

**Interfaces:**
- `QuickEntry` + `item: String?`; gruppo dei suggerimenti = (categoria, luogo, conto origine, conto destinazione, `Items.norm(itemOf(comment))`); chiave `s:<cat>|<place>|<src>|<dst>|<norm item>` (risolve anche la collisione dei trasferimenti segnalata in 2a); etichetta = articolo come l'ultima volta, altrimenti nome categoria; `place` sotto.
- Tocco su un'abituale con articolo → salvataggio con `comment = item`.
- Movimenti: titolo = articolo se c'è, altrimenti categoria; sottotitolo = categoria · negozio (trasferimenti: "A → B").
- Le preferenze esistenti `pref_pinned_quick`/`pref_no_direct_save` con chiavi `s:` del vecchio formato semplicemente non corrispondono più (accettato: si rifissano).

- [ ] **Step 1: Test che falliscono** (`QuickEntriesTest`): "Tè al limone" ×3 al Bar Centrale + "tè al limone " ×1 → una voce con etichetta come l'ultima scrittura; "Monster" ×3 alla H24 e "Caffè" ×3 al Bar Centrale → due voci distinte anche con stessa categoria; stessa categoria e luogo ma articoli diversi (2+2) → nessuna voce; due trasferimenti con destinazioni diverse → chiavi diverse. `InsertViewModelTest.tapSalvaArticolo()` → `comment == "Tè al limone"`. Test riga Movimenti: titolo articolo.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*QuickEntriesTest*" --tests "*InsertViewModelTest*"` → FAIL.
- [ ] **Step 3:** Implementare.
- [ ] **Step 4:** test → PASS; build verde.
- [ ] **Step 5: Commit** `feat(app): abituali e movimenti riconoscono l'articolo`.

### Task 7: Menu laterale

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/shell/DrawerMenu.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/shell/AppShell.kt`, `app/src/main/kotlin/it/finanze/app/ui/insert/InsertScreen.kt`, `app/src/main/kotlin/it/finanze/app/ui/accounts/AccountsScreen.kt`, `app/src/main/kotlin/it/finanze/app/ui/transactions/TransactionsScreen.kt`, `app/src/main/kotlin/it/finanze/app/ui/analysis/AnalysisPlaceholder.kt`, `app/src/main/kotlin/it/finanze/app/ui/settings/SettingsScreen.kt` (scorrimento alla sezione)
- Test: `app/src/test/kotlin/it/finanze/app/DrawerMenuTest.kt`

**Interfaces:**
- `enum class MenuItem(val label: String, val enabled: Boolean) { SETTINGS("Impostazioni", true), SYNC("Sincronizzazione", true), CATEGORIES("Categorie", false), PLACES("Negozi", false), PEOPLE("Persone", false), AI("Modello AI", false) }`; `fun menuBadge(item: MenuItem, pending: Int): String?` ("N in coda" per SYNC se `pending > 0`, "presto" per i disattivati).
- `ModalNavigationDrawer` nella shell, aperto dall'icona `Menu` in alto a sinistra in ogni scheda (sostituisce le icone Impostazioni) e dallo scorrimento dal bordo; Back chiude prima il menu. SETTINGS → `Overlay.Settings`; SYNC → Impostazioni scorrendo alla sezione Sincronizzazione; "Blocca ora" → `container.lock.lock()`. Intestazione con icona dell'app e stato connessione (stesso testo della riga di stato di Inserisci).

- [ ] **Step 1: Test che falliscono** (`DrawerMenuTest`): badge di SYNC con 0/1/3 in coda; disattivati → "presto"; SETTINGS e SYNC abilitati.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*DrawerMenuTest*"` → FAIL.
- [ ] **Step 3:** Implementare.
- [ ] **Step 4:** test → PASS; `./gradlew :app:testDebugUnitTest :app:assembleDebug` verde.
- [ ] **Step 5: Commit** `feat(app): menu laterale al posto dell'icona Impostazioni`.

### Task 8: Installazione sul telefono

- [ ] **Step 1:** `./gradlew :ezb-api:test :app:testDebugUnitTest :app:assembleDebug` verde.
- [ ] **Step 2:** `adb -s <GT 2> install -r app/build/outputs/apk/debug/app-debug.apk` → `Success` (la migrazione 1 → 2 avviene al primo sblocco: le spese in coda devono restare).
- [ ] **Step 3:** Consegna all'utente l'elenco delle cose da provare (una per ogni task).

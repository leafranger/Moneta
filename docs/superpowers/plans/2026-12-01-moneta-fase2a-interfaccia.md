# Moneta — Fase 2a: interfaccia e inserimento locale · Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** L'app diventa "Moneta": nuovo design system, navigazione a 4 schede, Inserisci con abituali a un tocco e "+ Importo" che **salvano in locale** (stato `pending`), Movimenti, Conti, Impostazioni con blocco configurabile, blocco e setup restilizzati, icona; installabile sul Realme GT 2 per il feedback dell'utente.

**Architecture:** Si resta sull'architettura della fase 1 (`AppContainer` a mano, Room + SQLCipher, UI che legge solo Flow locali). Nuovo pacchetto `ui/theme` per `MonetaTheme` e i token; nuovo pacchetto `domain` per logica pura e testabile (importo digitato, abituali, raggruppamenti); un `LocalWriter` scrive le nuove transazioni come `pending` senza toccare il server. Ogni schermata ha un ViewModel con stato immutabile testato con unit test; i composable sono sottili.

**Tech Stack:** come fase 1 (Kotlin 2.1.0, Compose BOM 2024.12.01, Room 2.6.1, Robolectric 4.14.1, JUnit 4) + `androidx.compose.material:material-icons-extended` (dal BOM) + font Sora variabile (OFL) in `res/font`.

**Spec:** `docs/superpowers/specs/2026-12-01-moneta-ui-design.md` (design UI, fa fede per il comportamento) con le bozze `docs/superpowers/specs/2026-12-01-moneta-ui-bozze.html` (aspetto e gerarchia); `docs/superpowers/specs/2026-12-01-finanze-android-design.md` §7, §9 per i dati.

**Fuori da questo piano (fase 2b, piano separato):** outbox e invio al server, creazione di negozi nuovi (tag Luogo), modifica di transazioni già sincronizzate, risoluzione conflitti. Analisi resta in fase 4 (qui: stato vuoto curato). Testo/voce/foto e scontrino diviso in fase 3 (qui: pulsanti visibili che aprono un foglio "In arrivo").

## Global Constraints

- Pacchetto e `applicationId` restano `it.finanze.app`; nome visibile **"Moneta"** (`android:label`, testi, prompt biometrico "Sblocca Moneta").
- Solo tema scuro; nessun colore dinamico. Valori esatti dalla spec §6.1 (es. `primary #7C4DFF`, `secondary #C6F432`, `background #0F0D14`, `surfaceContainer #1C1925`, `onSurfaceVariant #9C96AB`, `tertiary #F0905E`).
- Carattere Sora per tutta la scala tipografica; cifre tabellari (`fontFeatureSettings = "tnum"`) su ogni importo; misure in `sp`.
- Icone solo `Icons.Rounded.*` (material-icons-extended); niente emoji.
- Importi in formato italiano con simbolo dopo: `1.350,00 €`, `−1,20 €` (segno meno tipografico U+2212 nelle righe); totali di uscita senza segno.
- Le uscite non sono mai rosse; lime solo per conferme, entrate, crediti, variazioni favorevoli.
- Bersagli di tocco ≥ 48 dp; nessuna animazione blocca l'input; con "Rimuovi animazioni" di Android (`Settings.Global.ANIMATOR_DURATION_SCALE == 0`) o con l'opzione Moneta "Animazioni ridotte" si usano dissolvenze ≤ 150 ms.
- Nessuna chiamata di rete nuova. Le transazioni create sul telefono: `remoteId = null`, `syncStatus = "pending"`, `localId` UUID.
- Resta `FLAG_SECURE`; nessun importo visibile prima dello sblocco.
- Commenti e testi in italiano; nessuna nuova dipendenza oltre a quelle elencate.

## Review Focus

1. **Doppio tocco involontario su un'abituale** → una sola transazione: tocchi sulla stessa tessera entro 800 ms dal salvataggio precedente sono ignorati → test in Task 8.
2. **L'app si blocca mentre lo snackbar "Annulla" è visibile** (database chiuso) → nessun crash; la spesa resta `pending`; `undo` restituisce `false` → test in Task 5.
3. **Importo digitato strano** (solo virgola, "0", più di 2 decimali, cifre oltre 9.999.999,99) → Salva disabilitato con 0, input ignorato oltre i limiti → test in Task 3.
4. **Nessun dato scaricato** (prima sync non ancora fatta, nessun conto/categoria) → Inserisci mostra l'invito a scaricare i dati da casa, + Importo non permette di salvare → test in Task 9.
5. **Mezzanotte e fuso**: "Oggi" conta le uscite del giorno locale di `Europe/Rome`; una spesa delle 23:59 non finisce nel giorno dopo → test in Task 8.

---

## File Structure

```
app/
├── build.gradle.kts                         # + material-icons-extended
├── src/main/
│   ├── AndroidManifest.xml                  # label Moneta, icona, tema scuro senza flash bianco
│   ├── res/font/sora.ttf                    # Sora variabile (OFL)
│   ├── res/values/themes.xml                # Theme.Moneta (windowBackground #0F0D14)
│   ├── res/drawable/ic_launcher_foreground.xml, ic_launcher_monochrome.xml
│   ├── res/mipmap-anydpi-v26/ic_launcher.xml
│   └── kotlin/it/finanze/app/
│       ├── MainActivity.kt                  # tema, shell, onUserInteraction
│       ├── AppContainer.kt                  # + prefs, writer
│       ├── security/AppLock.kt              # timeout configurabile + inattività in primo piano
│       ├── prefs/UserPrefs.kt               # preferenze non sensibili (SharedPreferences)
│       ├── data/local/Daos.kt               # + query per Oggi, mese, pending, luoghi
│       ├── data/local/LocalWriter.kt        # salva/annulla transazioni pending
│       ├── domain/AmountInput.kt            # logica del tastierino
│       ├── domain/QuickEntries.kt           # abituali: costruzione e ordine
│       ├── domain/Places.kt                 # negozi = tag del gruppo "Luogo"; suggerimenti per ora
│       ├── domain/CategoryIcons.kt          # nome categoria → icona
│       ├── domain/DayGroups.kt              # raggruppamento movimenti per giorno, totali periodo
│       └── ui/
│           ├── Format.kt                    # nuovo formato importi
│           ├── theme/{Color,Type,Shape,Tokens,Theme}.kt
│           ├── components/                  # TypeSelector, QuickTile, Keypad, AmountDisplay,
│           │                                # SaveSnackbar, WarningBanner, MonetaChip, EmptyState
│           ├── shell/AppShell.kt            # NavigationBar 4 schede, banner, overlay, Back
│           ├── insert/{InsertScreen,InsertViewModel}.kt
│           ├── amount/{AmountScreen,AmountViewModel,DetailsSheet}.kt
│           ├── transactions/{TransactionsScreen,TransactionsViewModel}.kt
│           ├── accounts/AccountsScreen.kt   # restyle
│           ├── analysis/AnalysisPlaceholder.kt
│           ├── settings/{SettingsScreen,SettingsViewModel}.kt  # assorbe ui/status
│           ├── lock/LockScreen.kt           # restyle
│           └── setup/SetupScreen.kt         # restyle
└── src/test/kotlin/it/finanze/app/          # test JVM/Robolectric (uno per task, nomi sotto)
docs/licenses/Sora-OFL.txt
```

---

### Task 1: Nome, icona, font e dipendenze

**Files:**
- Modify: `gradle/libs.versions.toml`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/res/font/sora.ttf`, `docs/licenses/Sora-OFL.txt`, `app/src/main/res/values/themes.xml`, `app/src/main/res/drawable/ic_launcher_foreground.xml`, `app/src/main/res/drawable/ic_launcher_monochrome.xml`, `app/src/main/res/values/ic_launcher_background.xml`, `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`
- Test: `app/src/test/kotlin/it/finanze/app/ManifestTest.kt`

**Interfaces:**
- Produces: `R.font.sora`, `@mipmap/ic_launcher`, `@style/Theme.Moneta`; libreria `libs.compose.material.icons.extended`.

- [ ] **Step 1: Test che falliscono** in `ManifestTest`: `nomeMoneta()` → `assertEquals("Moneta", app.applicationInfo.loadLabel(app.packageManager).toString())`; `iconaPresente()` → `assertTrue(app.applicationInfo.icon != 0)`. `pacchettoGiusto` resta `it.finanze.app`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*ManifestTest*"` → FAIL (label "Finanze", icona 0).
- [ ] **Step 3: Font e licenza.** Scaricare `https://github.com/google/fonts/raw/main/ofl/sora/Sora%5Bwght%5D.ttf` in `res/font/sora.ttf` e `https://github.com/google/fonts/raw/main/ofl/sora/OFL.txt` in `docs/licenses/Sora-OFL.txt`.
- [ ] **Step 4: Dipendenza icone.** In `libs.versions.toml`: `compose-material-icons-extended = { module = "androidx.compose.material:material-icons-extended" }`; in `app/build.gradle.kts`: `implementation(libs.compose.material.icons.extended)`.
- [ ] **Step 5: Icona adattiva.** Sfondo colore `#0F0D14`. Primo piano: vettore 108×108 dp tradotto dall'SVG "icona" nelle bozze (§7, viewBox 100: arco `M 72.6 22.6 A 34 34 0 1 0 50 84` viola `#7C4DFF` tratto 6; M bianca con `translate(3 0)` tratto 8,5; 4 monete lime `#C6F432`/`#7FA11A` centrate a x=73, y=83−9·i, rx 17 ry 6), scalato di 0,66 e spostato di 21 dp perché stia nell'area sicura di 66 dp. Monocromatico: stessi tracciati in un solo colore. `ic_launcher.xml` con `<background>`, `<foreground>`, `<monochrome>`.
- [ ] **Step 6: Manifest e tema.** `android:label="Moneta"`, `android:icon="@mipmap/ic_launcher"`, `android:theme="@style/Theme.Moneta"` con `Theme.Moneta` parent `android:Theme.Material.NoActionBar`, `android:windowBackground` `#0F0D14`, barre di sistema trasparenti.
- [ ] **Step 7:** `./gradlew :app:testDebugUnitTest` → PASS (tutti).
- [ ] **Step 8: Commit** `feat(app): nome Moneta, icona adattiva, font Sora e icone Material`.

### Task 2: MonetaTheme e token

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/theme/Color.kt`, `Type.kt`, `Shape.kt`, `Tokens.kt`, `Theme.kt`
- Test: `app/src/test/kotlin/it/finanze/app/ThemeTest.kt`

**Interfaces:**
- Produces: `@Composable fun MonetaTheme(reducedMotion: Boolean = false, content: @Composable () -> Unit)`; `val MonetaColorScheme: ColorScheme`; `object MonetaColors { Accent=#A98BFF, Waiting=#F5B83D, DebtFill=#E76624, DebtText=#F0905E, AlertBg=#3A1F12, AlertText=#FFD9C7, Previous=#6B6680, Series=listOf(#9887EF,#00A888,#338CED,#D28E05,#E24D8B), Other=#6B6680 }`; `object MonetaMotion { fun <T> spring(): SpringSpec<T>; val Fast=150; val Standard=380; val Chart=600 }` e `val LocalReducedMotion = staticCompositionLocalOf { false }`; `MonetaTypography` (scala spec §6.2; `displayLarge` 64 sp/700/−0,04 em, `displaySmall` 42 sp/700/−0,03 em, `headlineSmall` 24/700, `titleMedium` 16/700, `bodyLarge` 14, `bodyMedium` 13, `labelMedium` 12/600, `labelSmall` 11/500) e `val AmountStyle: TextStyle` (Sora 700, `tnum`); `MonetaShapes` (small 10 dp, medium 16 dp, large 18 dp); `fun contrastRatio(fg: Color, bg: Color): Double` (formula WCAG).
- Sora variabile: `Font(R.font.sora, weight = FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))` per 400/500/600/700.

- [ ] **Step 1: Test che falliscono** (`ThemeTest`, JVM puro): `contrastiTesto()` → `contrastRatio` ≥ 4.5 per (onPrimary, primary), (onSurface, background), (onSurfaceVariant, background), (onSurfaceVariant, surfaceContainer), (onPrimaryContainer, primaryContainer), (DebtText, background), (Waiting, background); `contrastiGrafici()` → ogni colore di `Series` ≥ 3.0 su `background`; `valoriSpec()` → `MonetaColorScheme.primary == Color(0xFF7C4DFF)`, `secondary == Color(0xFFC6F432)`, `background == Color(0xFF0F0D14)`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*ThemeTest*"` → FAIL (simboli mancanti).
- [ ] **Step 3:** Implementare i file con i valori di spec §6.1–6.3 (tabella completa dei ruoli, inclusi `surfaceContainerLow #16131D`, `surfaceContainerHigh #262131`, `outline #4A4458`, `inverseSurface #F3F1F8`, `inverseOnSurface #15121C`, `inversePrimary #5B2FE0`, `error #F2B8B5`, `onError #601410`). `MonetaTheme` = `MaterialTheme(MonetaColorScheme, MonetaShapes, MonetaTypography)` + `CompositionLocalProvider(LocalReducedMotion provides (reducedMotion || scala animazioni di sistema == 0))`.
- [ ] **Step 4:** test → PASS.
- [ ] **Step 5: Commit** `feat(app): MonetaTheme con colori, tipografia, forme e movimento`.

### Task 3: Formato importi e tastierino

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/ui/Format.kt` (e i chiamanti: `AccountsScreen`, `TransactionsScreen`)
- Create: `app/src/main/kotlin/it/finanze/app/domain/AmountInput.kt`
- Test: `app/src/test/kotlin/it/finanze/app/FormatTest.kt`, `app/src/test/kotlin/it/finanze/app/AmountInputTest.kt`

**Interfaces:**
- Produces: `fun formatCents(cents: Long, currency: String = "EUR", signed: Boolean = false): String`; `data class AmountInput(val text: String = "") { fun press(key: Char): AmountInput; fun backspace(): AmountInput; val cents: Long; val display: String; val isZero: Boolean }` (tasti `'0'..'9'` e `','`).

- [ ] **Step 1: Test che falliscono.** `FormatTest.importi` diventa: `"12,34 €" == formatCents(1234)`, `"0,05 €" == formatCents(-5)` (valore assoluto senza segno), `"−0,05 €" == formatCents(-5, signed = true)`, `"+12,34 €" == formatCents(1234, signed = true)`, `"1.234.567,89 €" == formatCents(123456789)`, `"1,00 USD" == formatCents(100, "USD")`. `AmountInputTest`: "1","2",",","5" → `cents == 1250`, `display == "12,5"`; "," iniziale → `display == "0,"`, `cents == 0`, `isZero`; seconda virgola ignorata; terzo decimale ignorato ("1,234" → "1,23"); zeri iniziali compressi ("0","0","7" → "7"); oltre 7 cifre intere ignorato ("12345678" → "1234567"); backspace su "" resta ""; `display` con separatore migliaia ("12345" → "12.345").
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*FormatTest*" --tests "*AmountInputTest*"` → FAIL.
- [ ] **Step 3:** Implementare; aggiornare `AccountsScreen`/`TransactionsScreen` al nuovo formato (saranno restilizzati nei Task 10–11).
- [ ] **Step 4:** test → PASS.
- [ ] **Step 5: Commit** `feat(app): importi in formato italiano e logica del tastierino`.

### Task 4: Preferenze e blocco configurabile

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/prefs/UserPrefs.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/security/AppLock.kt`, `app/src/main/kotlin/it/finanze/app/AppContainer.kt`
- Test: `app/src/test/kotlin/it/finanze/app/AppLockTest.kt`, `app/src/test/kotlin/it/finanze/app/UserPrefsTest.kt`

**Interfaces:**
- Produces: `class UserPrefs(prefs: SharedPreferences) { var lockTimeoutSeconds: Int /* tra LOCK_OPTIONS, default 300 */; var undoSeconds: Int /* default 5 */; var reducedMotion: Boolean; val changes: StateFlow<Unit>; companion object { val LOCK_OPTIONS = listOf(30, 60, 120, 300) } }` (file `moneta_prefs`, solo dati non sensibili). Chiavi in `metadata` (cifrate): `MetaKeys.DEFAULT_ACCOUNT = "pref_default_account"`, `MetaKeys.PINNED_QUICK = "pref_pinned_quick"` (CSV di id), `MetaKeys.NO_DIRECT_SAVE = "pref_no_direct_save"` (CSV di id).
- `AppLock(clock, timeoutMs: () -> Long = { 300_000 }, scope)` + `fun onUserActivity()`: con app sbloccata e in primo piano, un timer di `timeoutMs()` riparte a ogni attività e allo scadere chiama `lock()`; `onBackground()` ferma il timer di inattività e avvia quello di background (come oggi); `unlocked()` avvia il timer di inattività.
- `AppContainer.prefs: UserPrefs`; `AppLock` costruito con `timeoutMs = { prefs.lockTimeoutSeconds * 1000L }`.

- [ ] **Step 1: Test che falliscono.** `AppLockTest`: `inattivitaInPrimoPianoBlocca()` (sbloccato, nessuna attività per `timeoutMs` + 1 s → bloccato); `attivitaRimandaIlBlocco()` (`onUserActivity()` a 50 s con timeout 60 s → a 100 s ancora sbloccato, a 111 s bloccato); `timeoutLettoOgniVolta()` (provider cambia da 300 s a 30 s → il background di 31 s blocca); i test esistenti restano verdi con il default. `UserPrefsTest` (Robolectric): default 300/5/false; `lockTimeoutSeconds = 600` → `IllegalArgumentException`; valori persistono in una nuova istanza.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*AppLockTest*" --tests "*UserPrefsTest*"` → FAIL.
- [ ] **Step 3:** Implementare; massimo 300 s per il vincolo della chiave Keystore (`AUTH_VALIDITY_SECONDS = 300`, spec §8.9): commentarlo nel codice.
- [ ] **Step 4:** test → PASS.
- [ ] **Step 5: Commit** `feat(app): blocco per inattività con tempo configurabile`.

### Task 5: Scrittura locale e query per le schermate

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/data/local/Daos.kt`
- Create: `app/src/main/kotlin/it/finanze/app/data/local/LocalWriter.kt`, `app/src/main/kotlin/it/finanze/app/data/local/MetaKeys.kt`
- Test: `app/src/test/kotlin/it/finanze/app/LocalWriterTest.kt`, `app/src/test/kotlin/it/finanze/app/DaosTest.kt`

**Interfaces:**
- Produces (TransactionDao): `fun observeBetween(from: Long, to: Long): Flow<List<TransactionEntity>>` (ordine `time DESC`); `fun observeExpenseSum(from: Long, to: Long): Flow<Long>` (somma `sourceAmount` con `type = 3`); `fun observePendingCount(): Flow<Int>`; `suspend fun deletePending(localId: String): Int` (solo `syncStatus = 'pending' AND remoteId IS NULL`); `suspend fun since(from: Long): List<TransactionEntity>`.
- Produces: `data class NewTransaction(val type: Int, val categoryId: String, val sourceAccountId: String, val destinationAccountId: String?, val amountCents: Long, val tagIds: List<String>, val comment: String = "", val time: Long, val utcOffsetMinutes: Int)`; `class LocalWriter(private val db: () -> FinanzeDatabase?, private val newId: () -> String = { UUID.randomUUID().toString() }, private val clock: () -> Long) { suspend fun save(tx: NewTransaction): String?; suspend fun undo(localId: String): Boolean }` — `save` restituisce il `localId` o `null` se il database è chiuso; `undo` `false` se chiuso o se la riga non è più `pending`. Entità: `remoteId = null`, `syncStatus = SyncStatus.PENDING`, `baseHash = null`, `hideAmount = false`, `tagIds` CSV ordinato, `localUpdatedAt = clock()`; per le uscite `destinationAccountId` e `destinationAmount` come fa `toEntity` in `Mappers.kt` per una uscita del server (stessa convenzione, verificarla lì).
- `AppContainer.writer: LocalWriter` (usa `::database`).

- [ ] **Step 1: Test che falliscono.** `LocalWriterTest` (Robolectric, DB in memoria): `salvaComePending()`; `annullaCancella()`; `annullaNonToccaSynced()` (riga synced con stesso localId → `false`, riga resta); `databaseChiuso()` (`db = { null }` → `save == null`, `undo == false`, nessuna eccezione); `pullNonCancellaPending()` (dopo `save`, `syncedRemoteIdsBetween` + `deleteSyncedByRemoteIds` con lista vuota del server → la riga pending c'è ancora). `DaosTest`: `sommaUsciteTraDate()` (uscita 120 + entrata 1000 + uscita fuori intervallo → 120), `contaPending()`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*LocalWriterTest*" --tests "*DaosTest*"` → FAIL.
- [ ] **Step 3:** Implementare. Nessuna modifica allo schema (solo query): la versione del database resta 1.
- [ ] **Step 4:** test → PASS.
- [ ] **Step 5: Commit** `feat(app): salvataggio locale delle nuove transazioni con annulla`.

### Task 6: Abituali, negozi e icone di categoria

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/domain/QuickEntries.kt`, `Places.kt`, `CategoryIcons.kt`
- Test: `app/src/test/kotlin/it/finanze/app/QuickEntriesTest.kt`, `PlacesTest.kt`, `CategoryIconsTest.kt`

**Interfaces:**
- Produces: `enum class IconKey { CAFE, BAR, RESTAURANT, GROCERY, FUEL, GAME, TRANSPORT, SUBSCRIPTION, SALARY, REFUND, GIFT, TRANSFER, CASH, OTHER }`; `fun iconFor(categoryName: String): IconKey` (parole, minuscole senza accenti: caff→CAFE, bar/aperit→BAR, ristor/pizz/pranzo/cena→RESTAURANT, spesa/supermerc/aliment→GROCERY, benzin/carbur→FUEL, gioc/scommess/lotter→GAME, treno/bus/autobus/trasport/parchegg→TRANSPORT, abbonam→SUBSCRIPTION, stipend→SALARY, rimbors→REFUND, regal→GIFT; altrimenti OTHER); in UI una mappa `IconKey → ImageVector` (`Icons.Rounded.LocalCafe`, …).
- `object Places { fun groupId(groups: List<TagGroupEntity>): String?  /* gruppo con nome "luogo", ignorando maiuscole */; fun placeOf(tx: TransactionEntity, placeIds: Set<String>): String?; fun suggest(history: List<TransactionEntity>, placeIds: Set<String>, hour: Int, zone: ZoneId, limit: Int = 4): List<String> }` — `suggest`: punteggio = 3 × usi con ora entro ±2 h da `hour` + 1 × usi totali negli ultimi 90 giorni; parità → uso più recente.
- `data class QuickEntry(val key: String, val label: String, val place: String?, val icon: IconKey, val type: Int, val categoryId: String, val sourceAccountId: String, val destinationAccountId: String?, val tagIds: List<String>, val amountCents: Long?, val typicalCents: Long?, val directSave: Boolean, val pinned: Boolean)` — `amountCents == null` = importo variabile (tessera "~"). `key` = `"t:<templateId>"` o `"s:<categoryId>|<placeId>|<accountId>"`.
- `object QuickEntries { fun build(templates: List<TemplateEntity>, history: List<TransactionEntity>, categories: List<CategoryEntity>, tags: List<TagEntity>, placeIds: Set<String>, type: Int, hour: Int, zone: ZoneId, pinned: List<String>, noDirectSave: Set<String>, max: Int = 8): List<QuickEntry> }`.
- Regole di `build` (spec §8.1): template con `templateType == 1`, non nascosti, del tipo richiesto → voci (importo fisso se `amountCents > 0`); suggerimenti dallo storico degli ultimi 90 giorni del tipo richiesto, raggruppati per (categoria, luogo, conto di origine, conto di destinazione) con almeno 3 occorrenze; importo fisso se ≥ 70% delle occorrenze ha lo stesso importo, altrimenti `amountCents = null` e `typicalCents` = mediana; un suggerimento uguale a un template (stessa categoria, conto e importo) non si duplica; ordine: fissate (nell'ordine di `pinned`), poi per punteggio orario come `Places.suggest`; etichetta = nome categoria, `place` = nome tag luogo; `directSave = amountCents != null && key !in noDirectSave`.

- [ ] **Step 1: Test che falliscono.** `CategoryIconsTest`: "Caffè"→CAFE, "Bar e aperitivi"→BAR, "Supermercato"→GROCERY, "Varie"→OTHER. `PlacesTest`: gruppo "Luogo"/"luogo" trovato; con caffè al Bar Centrale alle 9 (5 volte) e Conad alle 18 (6 volte), `suggest(hour = 9)` mette Bar Centrale primo e `suggest(hour = 18)` Conad primo. `QuickEntriesTest`: 4 caffè a 1,20 € allo stesso bar → voce con `amountCents == 120`, `directSave`; spese Conad 23,10/27,40/25,00 → `amountCents == null`, `typicalCents == 2500`; 2 sole occorrenze → nessuna voce; template uguale al suggerimento → una voce sola, chiave `t:`; voce fissata compare per prima anche se meno probabile; `noDirectSave` contiene la chiave → `directSave == false`; filtro per tipo (entrate non tra le uscite); al massimo `max` voci.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*QuickEntriesTest*" --tests "*PlacesTest*" --tests "*CategoryIconsTest*"` → FAIL.
- [ ] **Step 3:** Implementare come funzioni pure (nessun accesso a database o Android).
- [ ] **Step 4:** test → PASS.
- [ ] **Step 5: Commit** `feat(app): abituali e negozi suggeriti dallo storico`.

### Task 7: Componenti Moneta

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/components/TypeSelector.kt`, `QuickTile.kt`, `Keypad.kt`, `AmountDisplay.kt`, `SaveSnackbar.kt`, `WarningBanner.kt`, `MonetaChip.kt`, `EmptyState.kt`, `Icons.kt`
- Test: `app/src/test/kotlin/it/finanze/app/ComponentsTest.kt` (solo la logica estratta)

**Interfaces:**
- Produces: `enum class TxKind(val code: Int, val label: String) { EXPENSE(3,"Uscita"), INCOME(2,"Entrata"), TRANSFER(4,"Trasferim.") }`; `@Composable fun TypeSelector(selected: TxKind, onSelect: (TxKind) -> Unit, modifier: Modifier = Modifier)` (pillola su `surfaceContainer`, indicatore `primary` che scivola con `MonetaMotion.spring`, 380 ms); `fun Modifier.swipeToChangeKind(current: TxKind, onSelect: (TxKind) -> Unit): Modifier` (trascinamento orizzontale oltre 72 dp → tipo adiacente, `fun nextKind(current: TxKind, deltaX: Float, threshold: Float): TxKind` testabile); `@Composable fun QuickTile(entry: QuickEntry, onClick: () -> Unit, onLongClick: () -> Unit)` (scala 0,95 alla pressione, impulso bordo lime 600 ms dopo un salvataggio tramite parametro `flash: Int`); `@Composable fun Keypad(onKey: (Char) -> Unit, onBackspace: () -> Unit)` (tasti ≥ 52 dp, haptic `KEYBOARD_TAP`); `@Composable fun AmountDisplay(text: String, isZero: Boolean)` (`displayLarge`, cifra nuova con salto 220 ms); `@Composable fun AnimatedAmount(cents: Long, style: TextStyle)` (contatore che scorre al nuovo valore); `@Composable fun SaveSnackbar(state: SaveSnackbarState)` con `class SaveSnackbarState { fun show(message: String, onUndo: () -> Unit) }` (sfondo `inverseSurface`, spunta lime con rotazione e molla, "Annulla" `inversePrimary`, durata `UserPrefs.undoSeconds`); `@Composable fun WarningBanner(text: String, action: String, onAction: () -> Unit)` (colori `AlertBg`/`AlertText`); `@Composable fun MonetaChip(label: String, icon: ImageVector?, selected: Boolean, onClick: () -> Unit)`; `@Composable fun EmptyState(icon: ImageVector, title: String, body: String)`; `fun IconKey.vector(): ImageVector`.
- Con `LocalReducedMotion.current` vero: niente molle, scale o salti; solo dissolvenze ≤ 150 ms.

- [ ] **Step 1: Test che falliscono** (`ComponentsTest`): `nextKind(EXPENSE, -100f, 72f) == INCOME`, `nextKind(INCOME, +100f, 72f) == EXPENSE`, `nextKind(TRANSFER, -100f, 72f) == TRANSFER`, `nextKind(EXPENSE, -40f, 72f) == EXPENSE`; ogni `IconKey` ha un vettore (`IconKey.entries.forEach { it.vector() }` senza eccezioni).
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*ComponentsTest*"` → FAIL.
- [ ] **Step 3:** Implementare i componenti con i valori di spec §6.3–6.4 e una `@Preview` ciascuno su sfondo `MonetaTheme`.
- [ ] **Step 4:** test → PASS; `./gradlew :app:assembleDebug` → BUILD SUCCESSFUL.
- [ ] **Step 5: Commit** `feat(app): componenti Moneta (tipo, tessere, tastierino, conferma, avvisi)`.

### Task 8: Schermata Inserisci

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/insert/InsertViewModel.kt`, `InsertScreen.kt`
- Test: `app/src/test/kotlin/it/finanze/app/InsertViewModelTest.kt`

**Interfaces:**
- Consumes: `QuickEntries.build`, `Places`, `LocalWriter`, `TransactionDao.observeExpenseSum`, `observePendingCount`, `MetaKeys`, `UserPrefs`.
- Produces: `data class InsertUi(val kind: TxKind, val entries: List<QuickEntry>, val todayCents: Long, val monthCents: Long, val prevMonthSameSpanCents: Long, val pending: Int, val hasData: Boolean)`; `class InsertViewModel(db: FinanzeDatabase, writer: LocalWriter, prefs: UserPrefs, clock: () -> Long, zone: ZoneId = ZoneId.of("Europe/Rome")) : ViewModel { val ui: StateFlow<InsertUi>; val events: Flow<InsertEvent>; fun selectKind(k: TxKind); fun tap(entry: QuickEntry); fun undo(localId: String) }`; `sealed interface InsertEvent { data class Saved(val localId: String, val message: String) : InsertEvent; data class OpenAmount(val prefill: QuickEntry?) : InsertEvent }`.
- `tap`: `directSave` → `writer.save` con ora corrente e `Saved("Caffè · 1,20 €")`; altrimenti `OpenAmount(entry)`. Pressione lunga → `OpenAmount(entry)` dalla UI. Tocchi sulla stessa `key` entro 800 ms da un salvataggio ignorati.
- `hasData` = almeno un conto e una categoria nel database.
- Layout (spec §8.1, bozze §1): riga stato (offline/in coda solo se `pending > 0` o offline), "Oggi" con `AnimatedAmount`, riga mese con variazione (lime se in calo), `TypeSelector` + swipe su tutta l'area, griglia 2 colonne di `QuickTile` (4 visibili, scorrimento fino a 8), barra in basso: "+ Importo" (`primary`, 56 dp) e tre pulsanti 48 dp Scrivi/Foto/Voce che aprono un foglio "In arrivo" (fase 3). Nessuna abituale → `EmptyState` "Le spese che ripeti appariranno qui". `!hasData` → `EmptyState` "Scarica i dati da casa per iniziare".
- Haptic `CONFIRM` al salvataggio; `SaveSnackbar` con Annulla → `undo`.

- [ ] **Step 1: Test che falliscono** (`InsertViewModelTest`, Robolectric + DB in memoria + `runTest`): `tapSalvaDiretto()` (1 pending, evento `Saved` con messaggio "Caffè · 1,20 €"); `tapVariabileApreImporto()`; `doppioTapUnSoloSalvataggio()` (due `tap` a 300 ms → 1 riga; a 900 ms → 2 righe); `annulla()`; `oggiAMezzanotte()` (clock = 23:59:30 ora di Roma con spesa alle 23:59 e una alle 00:01 del giorno dopo → `todayCents` conta solo la prima; poi clock = 00:02 → solo la seconda); `confrontoMese()` (21 novembre: `monthCents` = 1–21 nov, `prevMonthSameSpanCents` = 1–21 ott); `senzaDati()` → `hasData == false`; `cambioTipo()` → `entries` del tipo scelto.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*InsertViewModelTest*"` → FAIL.
- [ ] **Step 3:** Implementare ViewModel e schermata.
- [ ] **Step 4:** test → PASS; `assembleDebug` OK.
- [ ] **Step 5: Commit** `feat(app): schermata Inserisci con abituali a un tocco`.

### Task 9: "+ Importo" e Dettagli

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/amount/AmountViewModel.kt`, `AmountScreen.kt`, `DetailsSheet.kt`
- Test: `app/src/test/kotlin/it/finanze/app/AmountViewModelTest.kt`

**Interfaces:**
- Consumes: `AmountInput`, `Places.suggest`, `LocalWriter`, `MetaKeys.DEFAULT_ACCOUNT`, `QuickEntry` (precompilazione).
- Produces: `data class AmountUi(val kind: TxKind, val input: AmountInput, val places: List<PlaceChip>, val selectedPlaceId: String?, val categoryId: String?, val categoryName: String?, val accountId: String?, val accountName: String?, val destinationAccountId: String?, val time: Long?, /* null = adesso */ val comment: String, val canSave: Boolean, val missingData: Boolean)`; `data class PlaceChip(val id: String, val name: String, val icon: IconKey)`; `class AmountViewModel(db, writer, clock, zone, prefill: QuickEntry?, initialKind: TxKind) : ViewModel { fun key(c: Char); fun backspace(); fun selectKind(k: TxKind); fun selectPlace(id: String); fun setCategory(id: String); fun setAccount(id: String); fun setDestination(id: String); fun setTime(epochSeconds: Long?); fun setComment(s: String); suspend fun save(): String? }`.
- Regole: primo negozio suggerito già selezionato; categoria = l'ultima usata in quel negozio (altrimenti nessuna, `canSave` falso finché non la si sceglie nei Dettagli); conto = `DEFAULT_ACCOUNT` o, se assente, il conto più usato negli ultimi 90 giorni; solo categorie figlie (`parentId != "0"`) del tipo giusto; Entrata: chip = categorie di entrata più usate (niente negozi); Trasferimento: chip = coppie (origine→destinazione) più usate, categoria quella dell'ultima coppia uguale; `canSave` = `!input.isZero && categoryId != null && accountId != null` (e destinazione per i trasferimenti); `missingData` = nessun conto o nessuna categoria nel database.
- "Altro…" apre la ricerca tra i tag Luogo esistenti (creare negozi nuovi = fase 2b: la ricerca senza risultati mostra "Negozi nuovi in arrivo: per ora scegli o lascia vuoto").
- Dettagli (`ModalBottomSheet`): data e ora (`DatePicker` + `TimePicker` Material 3; il chip mostra "Adesso" o la data), conto, categoria/sottocategoria, descrizione (max 255 caratteri).
- Dopo `save`: torna a Inserisci e mostra lo stesso `SaveSnackbar` con Annulla.

- [ ] **Step 1: Test che falliscono** (`AmountViewModelTest`): `primoNegozioPreselezionato()`; `categoriaDalNegozio()`; `salvaUscita()` (riga pending con importo, categoria, conto, tag luogo, ora = clock); `zeroNonSalva()`; `senzaCategoriaNonSalva()`; `dataPassata()` (`setTime` → `time` salvato quello scelto, `utcOffset` del fuso di quella data); `prefillDaAbituale()` (QuickEntry variabile → negozio e categoria precompilati, importo vuoto); `entrataSenzaNegozi()`; `trasferimentoRichiedeDestinazione()`; `databaseVuoto()` → `missingData == true`, `canSave == false`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*AmountViewModelTest*"` → FAIL.
- [ ] **Step 3:** Implementare (layout spec §8.2, bozze §2).
- [ ] **Step 4:** test → PASS; `assembleDebug` OK.
- [ ] **Step 5: Commit** `feat(app): inserimento importo con negozi suggeriti e dettagli`.

### Task 10: Movimenti

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/domain/DayGroups.kt`, `app/src/main/kotlin/it/finanze/app/ui/transactions/TransactionsViewModel.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/transactions/TransactionsScreen.kt`
- Test: `app/src/test/kotlin/it/finanze/app/DayGroupsTest.kt`

**Interfaces:**
- Produces: `data class TxRow(val tx: TransactionEntity, val title: String, val subtitle: String, val icon: IconKey, val amountText: String, val positive: Boolean, val status: RowStatus)`; `enum class RowStatus { OK, PENDING, ERROR, CONFLICT }` (da `syncStatus`: synced→OK, pending/processing→PENDING, failed/needs_review→ERROR, conflict→CONFLICT); `data class DayGroup(val label: String, val rows: List<TxRow>)`; `fun groupByDay(rows: List<TxRow>, now: Long, zone: ZoneId): List<DayGroup>` (etichette "Oggi", "Ieri", poi "lun 18" nella settimana, poi "18 nov", con l'anno se diverso); `enum class TxFilter { ALL, EXPENSE, INCOME, TRANSFER }`.
- Riga: titolo = categoria, sottotitolo = negozio (· conto per i trasferimenti "PostePay → Cash"), importo con segno (entrate lime con "+"), badge "in coda" (`Waiting`) solo se `PENDING`; "errore"/"conflitto" con colore `error`. Ricerca su categoria, negozio, descrizione. Tocco → foglio di dettaglio in sola lettura; se `PENDING` anche "Elimina" (`LocalWriter.undo`). Modifica = fase 2b.

- [ ] **Step 1: Test che falliscono** (`DayGroupsTest`): oggi/ieri/settimana/mese/altro anno con `now` fisso e `Europe/Rome`; ordine dei gruppi e delle righe decrescente; spesa alle 00:30 ora di Roma (23:30 UTC del giorno prima) finisce in "Oggi".
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*DayGroupsTest*"` → FAIL.
- [ ] **Step 3:** Implementare ViewModel (combina transazioni recenti 500, categorie, conti, tag) e schermata (spec §8.5, bozze §4).
- [ ] **Step 4:** test → PASS; `assembleDebug` OK.
- [ ] **Step 5: Commit** `feat(app): Movimenti raggruppati per giorno con filtri e stato`.

### Task 11: Shell, avvisi e Impostazioni

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/shell/AppShell.kt`, `app/src/main/kotlin/it/finanze/app/ui/shell/Alerts.kt`, `app/src/main/kotlin/it/finanze/app/ui/settings/SettingsScreen.kt`, `SettingsViewModel.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/MainActivity.kt`; remove `app/src/main/kotlin/it/finanze/app/ui/status/StatusScreen.kt` (la logica `statusUi` resta in `StatusUi.kt` e viene usata da Impostazioni)
- Test: `app/src/test/kotlin/it/finanze/app/AlertsTest.kt`, `app/src/test/kotlin/it/finanze/app/StatusViewModelTest.kt` (adattato)

**Interfaces:**
- Produces: `enum class Tab { INSERT, TRANSACTIONS, ANALYSIS, ACCOUNTS }`; `sealed interface Overlay { data class Amount(val prefill: QuickEntry?, val kind: TxKind) : Overlay; data object Settings : Overlay; data object ComingSoon : Overlay }`; `@Composable fun AppShell(container: AppContainer, db: FinanzeDatabase, onReplaceToken: () -> Unit, onWipe: () -> Unit)` — `NavigationBar` 4 voci (Inserisci `AddCircle`, Movimenti `ReceiptLong`, Analisi `Insights`, Conti `AccountBalance`), tab iniziale sempre INSERT (`rememberSaveable`), overlay sopra le schede con transizione shared-axis, `BackHandler`: chiude l'overlay, poi da una scheda diversa da Inserisci torna a Inserisci, poi lascia uscire.
- `sealed interface Alert { data class TokenRejected(val detail: String) : Alert; data class SyncProblems(val count: Int) : Alert }`; `fun alertFor(state: SyncState, errorCount: Int, conflictCount: Int): Alert?` (`TokenInvalid` → `TokenRejected`; altrimenti errori+conflitti > 0 → `SyncProblems`; altrimenti null). Banner `WarningBanner` sopra il contenuto in tutte le schede: "Il server ha rifiutato il token. Le spese restano qui." azione "Rinnova" (→ `onReplaceToken`); "N movimenti da controllare" azione "Vedi" (→ Movimenti).
- Impostazioni (spec §8.8): Sicurezza (Blocca dopo: 30 s / 1 / 2 / 5 min, scrive `UserPrefs.lockTimeoutSeconds`), Inserimento (abituali: elenco con fissa/sblocca e "salva con un tocco" per ciascuna → `MetaKeys.PINNED_QUICK`/`NO_DIRECT_SAVE`; conto predefinito; durata Annulla 3/5/8 s), Sincronizzazione (testo di `statusUi`, ultimo aggiornamento, in coda, "Sincronizza ora", impronta del token, "Sostituisci token"), Intelligenza (riga disattivata "In arrivo"), Aspetto (Animazioni ridotte), "Cancella tutti i dati dal telefono" con `AlertDialog` (testo attuale). Si apre dall'icona `Settings` in alto a destra in Conti e in Inserisci (riga di stato).
- `MainActivity`: `MonetaTheme(reducedMotion = prefs.reducedMotion)` sostituisce `MaterialTheme`; `override fun onUserInteraction() { container.lock.onUserActivity() }`; titolo del prompt "Sblocca Moneta".

- [ ] **Step 1: Test che falliscono** (`AlertsTest`): `TokenInvalid("x")` → `TokenRejected`; `Done` con 2 errori → `SyncProblems(2)`; `Offline` senza errori → null. `StatusViewModelTest` adattato a `SettingsViewModel` se lo usa.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*AlertsTest*"` → FAIL.
- [ ] **Step 3:** Implementare shell, banner, impostazioni, cablaggio in `MainActivity`.
- [ ] **Step 4:** `./gradlew :app:testDebugUnitTest` → PASS (tutti); `assembleDebug` OK.
- [ ] **Step 5: Commit** `feat(app): navigazione a 4 schede, avvisi globali e Impostazioni`.

### Task 12: Conti, Analisi (vuota), Blocco e Setup nello stile Moneta

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/ui/accounts/AccountsScreen.kt`, `app/src/main/kotlin/it/finanze/app/ui/lock/LockScreen.kt`, `app/src/main/kotlin/it/finanze/app/ui/setup/SetupScreen.kt`
- Create: `app/src/main/kotlin/it/finanze/app/ui/analysis/AnalysisPlaceholder.kt`
- Test: `app/src/test/kotlin/it/finanze/app/AccountsSummaryTest.kt`

**Interfaces:**
- Produces: `data class AccountsSummary(val netWorthCents: Long, val accounts: List<AccountShare>)`; `data class AccountShare(val id: String, val name: String, val balanceCents: Long, val percent: Int, val colorIndex: Int)`; `fun summarize(accounts: List<AccountEntity>): AccountsSummary` — conti non nascosti con `isAsset`; patrimonio = somma dei saldi; percentuali sulla somma dei saldi positivi, metodo del resto maggiore (somma esatta 100); `colorIndex` = posizione nell'ordine di visualizzazione (colori `MonetaColors.Series`, oltre il 5° `Other`).
- Conti (fase 2): `TypeSelector`-like a pillola con "Conti" attivo e "Debiti"/"Ricorrenze" disattivati con etichetta "presto"; patrimonio `displaySmall` con `AnimatedAmount`; barra di composizione (segmenti separati da 2 dp, angoli 4 dp); elenco con pallino colore, nome, %, saldo; icona Impostazioni in alto a destra. Andamento a 6 mesi = fase 4.
- Analisi: `EmptyState` con icona `Insights`, "Analisi in arrivo", testo "Grafici di uscite, entrate, persone e abitudini, con confronto col periodo precedente." e le 4 schede mostrate disattivate.
- Blocco (bozze §6): icona dell'app 84 dp, "Moneta è bloccata", motivo ("Bloccata dopo N minuti senza uso" se il blocco viene dall'inattività, altrimenti "Tocca per sbloccare"), pulsante tondo 72 dp `Fingerprint` su `primaryContainer`; sfondo `background`. Stessi colori per `NoSecureLockScreen` e `KeyInvalidatedScreen` (testi attuali con "Moneta" al posto di "Finanze").
- Setup: stessi testi, titolo "Collega Moneta a ezBookkeeping", pulsante `primary`, campo `OutlinedTextField` del tema.

- [ ] **Step 1: Test che falliscono** (`AccountsSummaryTest`): Cash 86,20 / PostePay 1.512,30 / PayPal 275,00 → patrimonio 187.350 centesimi, percentuali col metodo del resto maggiore → `[4, 81, 15]` (somma 100); conto nascosto escluso; conto di passività escluso.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*AccountsSummaryTest*"` → FAIL.
- [ ] **Step 3:** Implementare.
- [ ] **Step 4:** `./gradlew :app:testDebugUnitTest` → PASS; `assembleDebug` OK.
- [ ] **Step 5: Commit** `feat(app): Conti, blocco e setup nello stile Moneta; Analisi in arrivo`.

### Task 13: Prova sul telefono

**Files:**
- Modify: `README.md` (titolo "Moneta", tabella "Prova su dispositivo")

- [ ] **Step 1:** `./gradlew :ezb-api:test :app:testDebugUnitTest :app:assembleDebug` → tutto verde.
- [ ] **Step 2:** Telefono collegato in debug wireless (README): `adb devices` mostra il GT 2; `adb -s <nome> install -r app/build/outputs/apk/debug/app-debug.apk` → `Success`. L'aggiornamento non deve chiedere un nuovo token (stesso `applicationId`, stessa chiave).
- [ ] **Step 3:** Le schermate non si possono catturare (`FLAG_SECURE`): la verifica visiva la fa l'utente sul telefono. Elenco da controllare insieme: icona nel launcher; sblocco; Inserisci con le abituali; un tocco su un'abituale → conferma con spunta e Annulla; "+ Importo" → salva; la spesa compare in Movimenti con "in coda"; Impostazioni → Blocca dopo 30 s → dopo 30 s di inattività l'app si blocca; Conti; Back di sistema.
- [ ] **Step 4:** Aggiornare il README con la riga di prova (data, dispositivo, esito) e il titolo "Moneta".
- [ ] **Step 5: Commit** `docs: prova della fase 2a sul Realme GT 2`.

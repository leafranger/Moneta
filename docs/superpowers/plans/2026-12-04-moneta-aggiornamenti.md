# Moneta — aggiornamenti da GitHub · Piano di implementazione

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** L'app si aggiorna da sola dalle GitHub Release della repo privata `leafranger/Moneta`, con versione e changelog; le release si pubblicano con uno script dal PC.

**Architecture:** Un modulo `update` nell'app (modello delle release, client GitHub su OkHttp, parser delle note, ViewModel, installatore con `PackageInstaller`) e una pagina "Aggiornamenti" aperta dal menu laterale. Gradle legge token e chiave di firma da variabili d'ambiente. `scripts/rilascia.ps1` compila, crea il tag e pubblica la release con le note di `CHANGELOG.md`.

**Tech Stack:** Kotlin 2.1, Compose Material 3, OkHttp 4.12 (arriva da `:ezb-api` come `api`), kotlinx.serialization 1.7, JUnit4 + Robolectric + MockWebServer, PowerShell 5+.

**Spec:** `docs/superpowers/specs/2026-12-04-moneta-aggiornamenti-design.md`

## Global Constraints

- Ramo: `feat/aggiornamenti` (da `feat/moneta-fase3a`); alla fine si unisce con un merge in `feat/moneta-fase3a`. Mai rebase o squash.
- Commit convenzionali, descrizione in italiano: `<tipo>[(ambito)]: <descrizione>`, con il trailer `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Segreti mai nella repo, nei log o negli URL: `MONETA_GITHUB_TOKEN`, `MONETA_KEYSTORE_PATH` (predefinito `%USERPROFILE%\.moneta\moneta-release.jks`), `MONETA_KEYSTORE_PASSWORD`, `MONETA_KEY_PASSWORD`, alias `moneta`, `MONETA_GITHUB_PUBLISH_TOKEN` (facoltativo).
- Primo rilascio `0.3.0` con versionCode `2`. Sotto la 1.0: PATCH durante una fase, MINOR a fine fase (0.4.0 = fine fase 3).
- Repo `leafranger/Moneta`; API `https://api.github.com`, header `Authorization: Bearer <token>`, `Accept: application/vnd.github+json`, `X-GitHub-Api-Version: 2022-11-28`.
- Testi dell'interfaccia in italiano. La pagina segue lo stile di Impostazioni (`MonetaTopBar` con `TopBarNav.BACK`).
- Release: `isMinifyEnabled = false`. Debug: `applicationIdSuffix = ".debug"`, etichetta "Moneta Debug", senza "Scarica e installa".
- Comando di verifica di riferimento: `./gradlew :ezb-api:test :app:testDebugUnitTest`.

## Review Focus

- **Release senza APK o con tag non semver** (es. `v0.3`, `prova`): va ignorata o mostrata senza tasto, mai un crash. → test in Task 3.
- **Token scaduto o revocato (401) e repo non trovata (404, token senza permessi):** messaggio chiaro, e il changelog salvato resta visibile. → test in Task 4 e Task 6.
- **Download interrotto o più corto del dichiarato:** file cancellato, stato di errore, nessuna installazione. → test in Task 4 e Task 6.
- **Offline all'apertura della pagina:** si vede il changelog dell'ultima volta e l'errore "Sei offline". → test in Task 6.
- **Header di scadenza assente** (token classico o senza scadenza): niente avviso e niente data. → test in Task 4.

---

### Task 1: Codice su GitHub

**Files:** nessuno.

- [ ] **Step 1:** Ricontrolla la storia: `git log --all --name-only --pretty=format: | sort -u | grep -iE "(^|/)\.env|local\.properties|\.token$|\.jks$|\.keystore$|secrets/"`. Atteso: nessuna riga. Se ce n'è anche una, fermati e avvisa l'utente.
- [ ] **Step 2:** `git remote add origin https://github.com/leafranger/Moneta.git`.
- [ ] **Step 3:** `git push -u origin --all`. Atteso: tutti i rami (`main`, `design/ui-moneta`, `feat/moneta-fase2b`, `feat/moneta-fase3a`, `feat/aggiornamenti`) su GitHub. `git ls-remote origin` li elenca.

### Task 2: Versione, firma, varianti, token in BuildConfig e permesso di installare

**Files:**
- Modify: `app/build.gradle.kts`
- Modify: `app/src/main/AndroidManifest.xml`
- Modify: `app/src/test/kotlin/it/finanze/app/ManifestTest.kt`

**Interfaces — Produces:** `BuildConfig.GITHUB_TOKEN: String` (vuota se la variabile manca), `BuildConfig.GITHUB_OWNER = "leafranger"`, `BuildConfig.GITHUB_REPO = "Moneta"`, `BuildConfig.UPDATES_INSTALLABLE: Boolean` (true in release, false in debug), `BuildConfig.VERSION_NAME`.

- [ ] **Step 1: Test che falliscono** in `ManifestTest` (i test girano sulla variante debug):
```kotlin
@Test fun nomeMoneta() = assertEquals("Moneta Debug", app.applicationInfo.loadLabel(app.packageManager).toString())
@Test fun pacchettoGiusto() = assertEquals("it.finanze.app.debug", app.packageName)
@Test fun puoChiedereDiInstallare() {
    val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
    assertTrue("android.permission.REQUEST_INSTALL_PACKAGES" in info.requestedPermissions!!)
}
@Test fun versione() { assertEquals("0.3.0", BuildConfig.VERSION_NAME); assertEquals(2, BuildConfig.VERSION_CODE) }
@Test fun ilDebugNonInstalla() = assertFalse(BuildConfig.UPDATES_INSTALLABLE)
```
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests it.finanze.app.ManifestTest`. Atteso: FAIL (compilazione o asserzioni).
- [ ] **Step 3: Implementa** in `app/build.gradle.kts`:
  - `versionCode = 2`, `versionName = "0.3.0"`, `buildFeatures { compose = true; buildConfig = true }`.
  - In `defaultConfig`: `buildConfigField("String", "GITHUB_TOKEN", "\"${System.getenv("MONETA_GITHUB_TOKEN") ?: ""}\"")`, più `GITHUB_OWNER` e `GITHUB_REPO`, e `manifestPlaceholders["appLabel"] = "Moneta"`.
  - `signingConfigs { create("release") { … } }` dalle variabili d'ambiente, creato solo se `MONETA_KEYSTORE_PASSWORD` c'è e il file esiste. Altrimenti `release` resta non firmata: lo script si rifiuta di pubblicarla.
  - `buildTypes`: `release` con `isMinifyEnabled = false`, `signingConfig` e `UPDATES_INSTALLABLE = true`; `debug` con `applicationIdSuffix = ".debug"`, `manifestPlaceholders["appLabel"] = "Moneta Debug"` e `UPDATES_INSTALLABLE = false`.
  - Nel manifest: `android:label="${appLabel}"` e `<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />`.
- [ ] **Step 4:** Lo stesso comando dello Step 2, poi `./gradlew :app:assembleRelease` senza variabili. Atteso: PASS, e la build release riesce (non firmata).
- [ ] **Step 5: Commit** `build(app): versione 0.3.0, firma di release da variabili d'ambiente e app di debug separata`.

### Task 3: Modello delle release e versioni

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/update/Releases.kt`
- Test: `app/src/test/kotlin/it/finanze/app/ReleasesTest.kt`

**Interfaces — Produces:**
```kotlin
data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    companion object { fun parse(text: String): SemVer? } // accetta "0.3.0" e "v0.3.0", altrimenti null
    override fun toString(): String // "0.3.0"
}
data class ApkAsset(val id: Long, val name: String, val size: Long)
data class AppRelease(val version: SemVer, val publishedAt: Instant?, val notes: String, val apk: ApkAsset?)
fun parseReleases(json: String): List<AppRelease> // senza bozze, pre-release e tag non semver; dalla più nuova
fun newerThan(installed: SemVer, releases: List<AppRelease>): AppRelease? // la più nuova > installed con apk != null
```
DTO privati `@Serializable` con `Json { ignoreUnknownKeys = true }`: `tag_name`, `draft`, `prerelease`, `published_at`, `body` (nullable), `assets[]{id,name,size}`. L'APK è il primo asset il cui nome finisce con `.apk`.

- [ ] **Step 1: Test** `ReleasesTest`:
  - `SemVer.parse("v0.3.0") == SemVer(0,3,0)`, `parse("0.10.2") > parse("0.9.9")`, `parse("v0.3")`, `parse("prova")` e `parse("v1.2.3-beta")` → `null`.
  - `parseReleases` su un JSON con 4 release (`v0.3.1` con apk, `v0.3.0` con apk, una `draft: true`, una con tag `prova`) → versioni `[0.3.1, 0.3.0]` in quest'ordine; `apk.size` e `apk.id` letti; `body: null` → `notes == ""`.
  - Una release senza asset `.apk` → `apk == null`, ma è nella lista.
  - `newerThan(SemVer(0,3,0), …)` → 0.3.1; `newerThan(SemVer(0,3,1), …)` → null; una release più nuova senza apk viene saltata.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests it.finanze.app.ReleasesTest`. Atteso: FAIL.
- [ ] **Step 3:** Implementa `Releases.kt`.
- [ ] **Step 4:** Lo stesso comando. Atteso: PASS.
- [ ] **Step 5: Commit** `feat(aggiornamenti): elenco delle release e confronto delle versioni`.

### Task 4: Client GitHub (elenco e download)

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/update/GitHubReleases.kt`
- Test: `app/src/test/kotlin/it/finanze/app/GitHubReleasesTest.kt`

**Interfaces — Consumes:** Task 3. **Produces:**
```kotlin
sealed interface FetchResult {
    data class Ok(val releases: List<AppRelease>, val rawJson: String, val tokenExpiry: LocalDate?) : FetchResult
    data object Unauthorized : FetchResult   // 401
    data object NotFound : FetchResult       // 403 o 404: token senza permessi o repo sbagliata
    data object Offline : FetchResult        // IOException
    data class Failed(val code: Int) : FetchResult
}
sealed interface DownloadResult { data class Ok(val file: File) : DownloadResult; data class Failed(val reason: String) : DownloadResult }
interface ReleaseSource {
    suspend fun fetch(): FetchResult
    suspend fun download(asset: ApkAsset, dest: File, onProgress: (Float) -> Unit): DownloadResult
}
class GitHubReleases(client: OkHttpClient, apiBase: HttpUrl, owner: String, repo: String, token: String,
                     io: CoroutineDispatcher = Dispatchers.IO) : ReleaseSource
```
- `fetch`: `GET {apiBase}/repos/{owner}/{repo}/releases?per_page=30`. Scadenza: header `github-authentication-token-expiration` (es. `2027-12-04 10:00:00 UTC`) → `LocalDate.parse(it.take(10))`, `null` se manca o non si legge.
- `download`: `GET {apiBase}/repos/{owner}/{repo}/releases/assets/{id}` con `Accept: application/octet-stream`; scrive in `dest` a blocchi da 64 KiB e chiama `onProgress(letti / asset.size)`. Se i byte letti sono diversi da `asset.size`, o c'è un errore HTTP o I/O, cancella `dest` e restituisce `Failed`. Il redirect lo segue OkHttp, che toglie `Authorization` quando cambia host/porta.

- [ ] **Step 1: Test** con due `MockWebServer` (`api` e `cdn`):
  - `elencoConScadenza`: 200 con il JSON di Task 3 e l'header di scadenza → `Ok`, 2 release, `tokenExpiry == LocalDate.of(2027,12,4)`; la richiesta registrata ha path `/repos/leafranger/Moneta/releases?per_page=30` e `Authorization: Bearer tkn`.
  - `senzaHeaderNienteScadenza` → `tokenExpiry == null`.
  - `401` → `Unauthorized`; `404` → `NotFound`; `server.shutdown()` prima della chiamata → `Offline`; `500` → `Failed(500)`.
  - `downloadSegueIlRedirectSenzaToken`: `api` risponde 302 `Location: cdn.url("/file.apk")`, `cdn` 200 con 10 byte e `asset.size = 10` → `Ok`, file di 10 byte; sulla richiesta a `cdn` l'header `Authorization` è `null`; sulla richiesta ad `api` `Accept` vale `application/octet-stream`.
  - `downloadCortoVieneScartato`: 8 byte con `size = 10` → `Failed`, `dest` non esiste.
  - Avanzamento: l'ultimo valore passato a `onProgress` è `1f`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests it.finanze.app.GitHubReleasesTest`. Atteso: FAIL.
- [ ] **Step 3:** Implementa.
- [ ] **Step 4:** Lo stesso comando. Atteso: PASS.
- [ ] **Step 5: Commit** `feat(aggiornamenti): client delle release GitHub con download dell'APK`.

### Task 5: Note del changelog (parser e componente)

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/update/ReleaseNotes.kt`
- Create: `app/src/main/kotlin/it/finanze/app/ui/updates/ChangelogView.kt`
- Test: `app/src/test/kotlin/it/finanze/app/ReleaseNotesTest.kt`

**Interfaces — Produces:**
```kotlin
sealed interface NoteBlock {
    data class Heading(val spans: List<Span>) : NoteBlock    // righe che iniziano con #, ##, ###
    data class Bullet(val spans: List<Span>) : NoteBlock     // "- " o "* "
    data class Paragraph(val spans: List<Span>) : NoteBlock  // altre righe non vuote
}
data class Span(val text: String, val bold: Boolean)
fun parseNotes(markdown: String): List<NoteBlock>
@Composable fun ChangelogView(releases: List<AppRelease>, installed: SemVer, modifier: Modifier = Modifier)
```
`ChangelogView`: per ogni release un'intestazione "0.3.1 · 10 dic 2026" (data in `Locale.ITALY`, fuso del telefono), un'etichetta "NUOVA" se > `installed` o "INSTALLATA" se == `installed`, poi i blocchi; i grassetti con `AnnotatedString`. Le righe vuote si saltano, `\r\n` vale come `\n`. Il componente non scorre da solo: lo mette nella sua colonna chi lo usa.

- [ ] **Step 1: Test** `parseNotes("### Novità\r\n- Foto **offline**\n\n* Icone\ntesto")` → `[Heading([Span("Novità",false)]), Bullet([Span("Foto ",false), Span("offline",true)]), Bullet([Span("Icone",false)]), Paragraph([Span("testo",false)])]`; `parseNotes("")` → vuota; un `**` non chiuso resta testo normale (`"a **b"` → `[Span("a **b", false)]`).
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests it.finanze.app.ReleaseNotesTest`. Atteso: FAIL.
- [ ] **Step 3:** Implementa il parser e `ChangelogView`.
- [ ] **Step 4:** Lo stesso comando. Atteso: PASS.
- [ ] **Step 5: Commit** `feat(aggiornamenti): note delle versioni e visualizzatore del changelog`.

### Task 6: Stato degli aggiornamenti (ViewModel e cache)

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/prefs/UserPrefs.kt`
- Create: `app/src/main/kotlin/it/finanze/app/update/UpdateViewModel.kt`
- Test: `app/src/test/kotlin/it/finanze/app/UpdateViewModelTest.kt`

**Interfaces — Consumes:** Task 3, 4, 5. **Produces:**
```kotlin
// UserPrefs: ciascuno incrementa changes come le altre preferenze
var releasesCache: String?          // chiave "update_releases_json"
var lastUpdateCheck: Long           // epoch secondi, 0 = mai; chiave "update_last_check"
var githubTokenExpiry: String?      // ISO yyyy-MM-dd; chiave "update_token_expiry"
fun cachedUpdate(prefs: UserPrefs, installed: SemVer): AppRelease? // newerThan sulla cache, null se manca o illeggibile

sealed interface UpdateStatus {
    data object NotConfigured : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(val release: AppRelease) : UpdateStatus
    data class Downloading(val release: AppRelease, val progress: Float) : UpdateStatus
    data class Ready(val release: AppRelease, val apk: File) : UpdateStatus
    data class Error(val message: String) : UpdateStatus
}
data class UpdateUi(val installed: SemVer, val releases: List<AppRelease>, val status: UpdateStatus,
                    val lastCheck: Long?, val tokenExpiry: LocalDate?, val expiryWarning: Boolean, val canInstall: Boolean)
fun interface ApkInstall { fun install(apk: File) }
class UpdateViewModel(source: ReleaseSource?, prefs: UserPrefs, installed: SemVer, cacheDir: File,
                      installable: Boolean, installer: ApkInstall, clock: () -> Long, today: () -> LocalDate) : ViewModel {
    val ui: StateFlow<UpdateUi>
    fun check(); fun download(); fun install()
    companion object { fun factory(container: AppContainer, cacheDir: File, installer: ApkInstall): ViewModelProvider.Factory }
}
```
Regole:
- Alla creazione: `releases` dalla cache, poi `check()`. Se `source == null` (token vuoto) → `NotConfigured`, senza rete.
- `check`: `Ok` → salva `rawJson`, `lastCheck = clock()` e scadenza (se non null), poi `Available(newerThan…)` o `UpToDate`. Gli errori lasciano la lista della cache: `Offline` → "Sei offline: riprova quando sei connesso"; `Unauthorized` → "Il token di GitHub è scaduto o revocato: serve una versione nuova con un token valido"; `NotFound` → "Il token non può leggere la repo Moneta"; `Failed(c)` → "GitHub non risponde (errore c)".
- `expiryWarning`: `tokenExpiry != null && today() >= tokenExpiry.minusDays(30)`.
- `download` (solo da `Available`): cancella i vecchi `moneta-*.apk` in `cacheDir/updates`, poi scarica `moneta-<versione>.apk` → `Downloading(progress)` → `Ready` o `Error("Download interrotto: riprova")`.
- `install` (solo da `Ready` e se `canInstall`): `installer.install(apk)`.
- `canInstall = installable` (da `BuildConfig.UPDATES_INSTALLABLE`).
- `factory` costruisce `GitHubReleases(OkHttpClient(), "https://api.github.com/".toHttpUrl(), BuildConfig.GITHUB_OWNER, BuildConfig.GITHUB_REPO, BuildConfig.GITHUB_TOKEN)` solo se il token non è vuoto; `installed = SemVer.parse(BuildConfig.VERSION_NAME)!!`, `installable = BuildConfig.UPDATES_INSTALLABLE`. L'installatore vero (`PackageApkInstaller`) lo passa `AppShell` nel Task 7.

- [ ] **Step 1: Test** (Robolectric per `UserPrefs`, `UnconfinedTestDispatcher` su Main, `FakeSource` con risposte programmabili):
  - `senzaTokenNonConfigurato`: `source = null` → `NotConfigured`, `releases` dalla cache.
  - `trovaLaVersioneNuova`: installata 0.3.0, fetch con 0.3.1 → `Available(0.3.1)`; `prefs.releasesCache` uguale a `rawJson`; `lastCheck == clock()`.
  - `aggiornata`: installata 0.3.1 → `UpToDate`.
  - `offlineTieneIlChangelog`: cache con 2 release, fetch `Offline` → `Error("Sei offline: riprova quando sei connesso")`, `releases.size == 2`.
  - `tokenScaduto`: `Unauthorized` → il messaggio sopra; `NotFound` → il suo.
  - `avvisoScadenza`: scadenza 2027-01-01 con oggi 2026-12-02 → `expiryWarning`; oggi 2026-12-01 → no; scadenza `null` → no e `tokenExpiry == null`.
  - `downloadPoiInstalla`: `download()` → `Ready` con file `moneta-0.3.1.apk`; `install()` chiama l'installer con quel file.
  - `downloadFallito` → `Error("Download interrotto: riprova")`.
  - `debugNonInstalla`: `installable = false` → `canInstall == false` e `install()` non chiama l'installer.
  - `cachedUpdate`: cache con 0.3.1 e installata 0.3.0 → 0.3.1; cache illeggibile → null.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests it.finanze.app.UpdateViewModelTest`. Atteso: FAIL.
- [ ] **Step 3:** Implementa `UserPrefs`, `cachedUpdate` e `UpdateViewModel`.
- [ ] **Step 4:** Lo stesso comando. Atteso: PASS.
- [ ] **Step 5: Commit** `feat(aggiornamenti): controllo, download e stato degli aggiornamenti`.

### Task 7: Pagina Aggiornamenti, voce del menu e installazione

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/update/PackageApkInstaller.kt` (con `InstallResultReceiver`)
- Create: `app/src/main/kotlin/it/finanze/app/ui/updates/UpdatesScreen.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/shell/DrawerMenu.kt`, `AppShell.kt`, `AndroidManifest.xml`
- Test: `app/src/test/kotlin/it/finanze/app/DrawerMenuTest.kt`

**Interfaces — Consumes:** Task 5, 6. **Produces:** `MenuItem.UPDATES("Aggiornamenti", true, Icons.Rounded.SystemUpdate)`, subito dopo `SYNC`; `menuBadge(item: MenuItem, pending: Int, updateAvailable: Boolean = false): String?` → `"nuova"` per `UPDATES` quando `updateAvailable`; `Overlay.Updates` (classe, come `Settings`).

- `PackageApkInstaller(context) : ApkInstall`: se `!packageManager.canRequestPackageInstalls()`, apre `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` con `package:<packageName>` e si ferma. Altrimenti apre una sessione `PackageInstaller` (`MODE_FULL_INSTALL`), copia l'APK e fa `commit` con un `PendingIntent` (`FLAG_MUTABLE`) verso `InstallResultReceiver` (non esportato, dichiarato nel manifest). Il receiver, con `STATUS_PENDING_USER_ACTION`, avvia `EXTRA_INTENT` con `FLAG_ACTIVITY_NEW_TASK`; con un errore mostra un `Toast` "Installazione non riuscita".
- `UpdatesScreen(vm, onBack, modifier)`: lo schizzo del design §4.5. Scheda in alto con "Moneta X.Y.Z (installata)", lo stato e il tasto principale: "Scarica e installa · N MB" (`formatBytes` di Impostazioni) → barra di avanzamento → "Installa". Sopra "Installa" la nota "Moneta si chiuderà: riaprila dopo l'installazione". Poi "Ultimo controllo: …", la riga "Accesso a GitHub valido fino al …" (in rosso se `expiryWarning`, con "rilascia una versione con un token nuovo prima di questa data"), `ChangelogView`, e un'azione "Controlla" nella barra in alto. Con `canInstall == false` niente tasto e la nota "Build di sviluppo: gli aggiornamenti si installano sull'app Moneta". Con `NotConfigured` il testo "Aggiornamenti non configurati in questa build".
- In `AppShell`: `MenuItem.UPDATES -> overlay = Overlay.Updates()`; `updateAvailable = remember(versionePrefs) { cachedUpdate(container.prefs, SemVer.parse(BuildConfig.VERSION_NAME)!!) != null }`, passato a `DrawerMenu`.

- [ ] **Step 1: Test** in `DrawerMenuTest`: `assertNull(menuBadge(MenuItem.UPDATES, 3))`, `assertEquals("nuova", menuBadge(MenuItem.UPDATES, 0, updateAvailable = true))`, `assertTrue(MenuItem.UPDATES.enabled)`, `MenuItem.entries.indexOf(MenuItem.UPDATES) == MenuItem.entries.indexOf(MenuItem.SYNC) + 1`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests it.finanze.app.DrawerMenuTest`. Atteso: FAIL.
- [ ] **Step 3:** Implementa installatore, receiver, pagina e collegamenti.
- [ ] **Step 4:** `./gradlew :ezb-api:test :app:testDebugUnitTest :app:assembleDebug`. Atteso: PASS. Su emulatore o telefono (via adb, "Moneta Debug"): la voce c'è, la pagina mostra il changelog o "non configurati", e manca il tasto per installare.
- [ ] **Step 5: Commit** `feat(aggiornamenti): pagina Aggiornamenti nel menu e installazione dell'APK`.

### Task 8: Changelog, regole di progetto e script di rilascio

**Files:**
- Create: `CHANGELOG.md`, `CLAUDE.md`, `scripts/rilascia.ps1`
- Modify: `README.md` (sezioni "Rilasciare" e "Passaggio alla chiave di release"; `UpdateAppWirelessDebug.ps1` resta fuori dalla repo)

- `CHANGELOG.md`: intestazione Keep a Changelog in italiano, `## [Non rilasciato]` vuota e `## [0.3.0] - <data del rilascio>`, con le novità di fasi 1–3a già fatte (dal README e dalla storia: inserimento rapido, sincronizzazione con modifiche e conflitti, login con 2FA, foto e icone personalizzate, aggiornamenti dall'app), scritte per chi usa l'app.
- `CLAUDE.md`: le quattro regole del design §4.2 (versione + changelog a ogni aggiornamento rilasciabile, schema di versione sotto la 1.0; commit convenzionali in italiano con il formato `<tipo>[ambito facoltativo]: <descrizione>`, `[corpo facoltativo]`, `[piè di pagina facoltativi]`; come si rilascia; segreti mai nella repo). Più: merge dei rami di fase senza rebase né squash, e copia di sicurezza della chiave `moneta-release.jks`.
- `scripts/rilascia.ps1 [-Prova]`: legge `versionName` e `versionCode` da `app/build.gradle.kts` con una regex. Fallisce con un messaggio se: l'albero non è pulito, manca `MONETA_GITHUB_TOKEN` o `MONETA_KEYSTORE_PASSWORD`, il keystore non c'è, il tag `v<versione>` esiste già (locale o `git ls-remote --tags origin`), `CHANGELOG.md` non ha `## [<versione>]`. Se il ramo non è `main` chiede "Pubblicare dal ramo X? (s/N)". Poi lancia `./gradlew :ezb-api:test :app:testDebugUnitTest :app:assembleRelease` e verifica la firma con `apksigner verify` (da `sdk.dir` in `local.properties`, l'ultima versione di build-tools). Con `-Prova` si ferma qui e stampa le note estratte. Altrimenti: tag annotato, `git push origin <ramo> v<versione>`, token di scrittura da `MONETA_GITHUB_PUBLISH_TOKEN` o da `"protocol=https\nhost=github.com\n\n" | git credential fill` (riga `password=`), mai stampato. `POST /repos/leafranger/Moneta/releases` con `tag_name`, `name = "Moneta <versione>"` e `body` = la sezione del changelog. Upload su `https://uploads.github.com/repos/leafranger/Moneta/releases/<id>/assets?name=moneta-<versione>.apk` con `Content-Type: application/vnd.android.package-archive`. Alla fine stampa l'URL della release.

- [ ] **Step 1:** Scrivi `CHANGELOG.md` e `CLAUDE.md`, aggiorna il README.
- [ ] **Step 2:** Scrivi `scripts/rilascia.ps1`.
- [ ] **Step 3:** Senza variabili: `powershell -File scripts/rilascia.ps1 -Prova`. Atteso: si ferma con "Manca MONETA_GITHUB_TOKEN" (o la prima variabile mancante), con codice di uscita diverso da 0.
- [ ] **Step 4: Commit** `docs: changelog, regole di versione e script di rilascio`.

### Task 9: Prima release 0.3.0 (con l'utente)

Richiede azioni dell'utente: chi esegue si ferma e chiede.

- [ ] **Step 1 (utente):** crea il token fine-grained (solo repo `leafranger/Moneta`, *Contents: Read-only*, scadenza più lunga possibile) e lo mette in `MONETA_GITHUB_TOKEN` (variabile d'ambiente utente di Windows).
- [ ] **Step 2 (utente):** crea la chiave: `keytool -genkeypair -v -keystore $env:USERPROFILE\.moneta\moneta-release.jks -alias moneta -keyalg RSA -keysize 4096 -validity 36500`, imposta `MONETA_KEYSTORE_PASSWORD` e `MONETA_KEY_PASSWORD` e fa una copia di sicurezza del `.jks`.
- [ ] **Step 3:** `scripts/rilascia.ps1 -Prova`. Atteso: test verdi, APK firmato e verificato, note di 0.3.0 stampate.
- [ ] **Step 4:** `scripts/rilascia.ps1` (confermando il ramo `feat/aggiornamenti`). Atteso: la release `v0.3.0` su GitHub con `moneta-0.3.0.apk`.
- [ ] **Step 5 (utente):** procedura del README: coda vuota → disinstalla → installa `moneta-0.3.0.apk` → login, PIN e impronta. Apre Aggiornamenti e vede "Moneta 0.3.0 (installata)", il changelog e la data di scadenza del token.
- [ ] **Step 6:** Prova dell'aggiornamento vero: `fix` banale o solo voce di changelog, versione 0.3.1 / versionCode 3, rilascio. Dal telefono: pallino "nuova" nel menu → Scarica e installa → riapri → 0.3.1 installata, dati ancora presenti.
- [ ] **Step 7:** `git switch feat/moneta-fase3a && git merge --no-ff feat/aggiornamenti && git push`.

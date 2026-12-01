# Finanze — Fase 1: scheletro app, dati cifrati, pull e consultazione offline · Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Un'app Android installabile sul Realme GT 2 che, a casa, scarica da ezBookkeeping conti, categorie, tag, template e transazioni in un database locale cifrato, e li mostra anche offline dietro sblocco con impronta o PIN.

**Architecture:** Nuovo modulo `:app` (Kotlin, Jetpack Compose) che dipende da `:ezb-api`. Strati: `security` (Keystore, segreti cifrati, blocco), `data/local` (Room + SQLCipher), `data/remote` (adattatore su `EzbClient` dietro l'interfaccia `RemoteSource`), `sync` (solo pull in questa fase), `ui` (schermate essenziali). La UI legge solo dal database locale, mai dalla rete. Niente scritture verso il server in fase 1.

**Tech Stack:** AGP 8.11.1 (già in cache), Gradle 8.14, Kotlin 2.1.0 + plugin Compose 2.1.0, KSP 2.1.0-1.0.29, compileSdk 36, minSdk 31, targetSdk 36, Compose BOM 2024.12.01, activity-compose 1.9.3, lifecycle 2.8.7, navigation-compose 2.8.5, Room 2.6.1, SQLCipher `net.zetetic:sqlcipher-android` 4.6.1 + `androidx.sqlite:sqlite-ktx` 2.4.0, biometric 1.1.0, WorkManager 2.10.0, Robolectric 4.14.1, JUnit 4 per i test Android.

**Spec:** `docs/superpowers/specs/2026-12-01-finanze-android-design.md` (§5, §6 Fase 1 e Autenticazione, §7, §8 regole 3 e 6, §9 Impostazioni, §12 fase 1, §13).

## Global Constraints

- Pacchetto `it.finanze.app`; nome visibile "Finanze"; commenti e testi in italiano.
- `minSdk 31` (il GT 2 ha Android 12 o superiore); JDK 17 (`jvmToolchain(17)`).
- `android:allowBackup="false"` e `android:dataExtractionRules` che escludono tutto: database, segreti e preferenze non finiscono nel backup Android.
- Il token e la passphrase del database esistono in chiaro solo in memoria. Su disco solo cifrati con una chiave del Keystore Android (AES-256-GCM, non esportabile).
- La chiave Keystore richiede autenticazione utente (`BIOMETRIC_STRONG or DEVICE_CREDENTIAL`) con validità 300 s; l'app si blocca dopo 5 minuti in background.
- La UI legge solo dal database locale (Flow di Room); nessuna chiamata di rete dal thread principale o dai composable.
- In fase 1 l'app parla solo con l'accesso LAN (`EzbConfigs.lan`); nessuna scrittura verso il server.
- Il token non compare in log, eccezioni, schermate di errore, `toString()`.
- Gli importi restano `Long` in centesimi fino alla formattazione in UI (`€ 12,34`, locale `it-IT`).
- Ogni operazione di pull che modifica il database avviene in una singola transazione Room: o tutto o niente.

## Review Focus

1. **Chiave Keystore invalidata** (l'utente cambia impronte o blocco schermo → `KeyPermanentlyInvalidatedException`): l'app non va in crash, spiega cosa è successo e offre "Reimposta" (cancella dati locali, chiede di nuovo il token, riscarica) → test in Task 4.
2. **Avvio fuori casa**: server non raggiungibile → l'app si apre subito sui dati locali, lo stato dice "Offline" entro il timeout di connessione (5 s), nessuna schermata bloccata in attesa → test in Task 6.
3. **Pull interrotto a metà** (rete che cade tra conti e transazioni): il database resta quello dell'ultimo pull completo, niente tabelle mezze svuotate → test in Task 6.
4. **Token revocato** (`EzbException.Unauthorized`): sync ferma, dati locali intatti, schermata Stato chiede un nuovo token → test in Task 6 e Task 8.
5. **Ritorno dopo più di 5 minuti in background**: serve di nuovo lo sblocco prima di mostrare dati → test in Task 7.

---

## File Structure

```
Moneta/
├── settings.gradle.kts                  # + include(":app"), repository google()
├── build.gradle.kts                     # + plugin android, compose, ksp (apply false)
├── gradle/libs.versions.toml            # + versioni del Tech Stack
└── app/
    ├── build.gradle.kts
    ├── schemas/                         # schema Room esportato (versionato)
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── res/xml/data_extraction_rules.xml
        │   └── kotlin/it/finanze/app/
        │       ├── FinanzeApp.kt                    # Application: costruisce il grafo (AppContainer)
        │       ├── AppContainer.kt                  # dipendenze a mano, niente DI framework
        │       ├── MainActivity.kt
        │       ├── security/
        │       │   ├── KeystoreCipher.kt            # chiave AES-GCM nel Keystore
        │       │   ├── SecretStore.kt               # token e passphrase cifrati su file
        │       │   └── AppLock.kt                   # stato bloccato/sbloccato, timeout background
        │       ├── data/local/
        │       │   ├── Entities.kt
        │       │   ├── Daos.kt
        │       │   └── FinanzeDatabase.kt           # Room + SQLCipher
        │       ├── data/remote/
        │       │   ├── RemoteSource.kt              # interfaccia + implementazione su EzbClient
        │       │   └── Mappers.kt                   # DTO → entità
        │       ├── sync/
        │       │   ├── SyncState.kt
        │       │   ├── PullSync.kt
        │       │   └── PullWorker.kt                # WorkManager, opportunistico
        │       └── ui/
        │           ├── Format.kt                    # importi e date in italiano
        │           ├── setup/SetupScreen.kt + SetupViewModel.kt
        │           ├── lock/LockScreen.kt
        │           ├── transactions/TransactionsScreen.kt + ViewModel
        │           ├── accounts/AccountsScreen.kt + ViewModel
        │           └── status/StatusScreen.kt + ViewModel
        ├── test/kotlin/it/finanze/app/              # JVM + Robolectric
        └── androidTest/kotlin/it/finanze/app/       # su emulatore: Keystore e SQLCipher veri
```

---

### Task 1: Modulo `:app` installabile

**Files:**
- Modify: `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, `README.md`
- Create: `app/build.gradle.kts`, `AndroidManifest.xml`, `res/xml/data_extraction_rules.xml`, `MainActivity.kt`, `FinanzeApp.kt`, icona di default di Android Studio (adaptive icon semplice)
- Test: `app/src/test/kotlin/it/finanze/app/ManifestTest.kt`

**Interfaces:**
- Produces: `./gradlew :app:assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`; `./gradlew :app:testDebugUnitTest`.

- [ ] **Step 1:** In `settings.gradle.kts` aggiungere `google()` a entrambi i blocchi di repository e `include(":app")`. Creare `local.properties` (già ignorato) con `sdk.dir=C\:\\Users\\mirko\\AppData\\Local\\Android\\Sdk`.
- [ ] **Step 2: Test che fallisce** `ManifestTest` (Robolectric, `@Config(sdk = [34])`): legge il manifest unito tramite `ApplicationProvider.getApplicationContext<Application>().applicationInfo` e verifica `flags and FLAG_ALLOW_BACKUP == 0`; `packageName == "it.finanze.app"`.
- [ ] **Step 3:** Run `./gradlew :app:testDebugUnitTest` → FAIL (modulo assente o test rosso).
- [ ] **Step 4:** Implementare modulo, manifest (`allowBackup=false`, `dataExtractionRules` con `<cloud-backup><exclude domain="root"/>…` per tutti i domini, `fullBackupContent=false`), `MainActivity` con un `Text("Finanze")`. `ezb-api` come `implementation(project(":ezb-api"))`. Permesso `INTERNET`.
- [ ] **Step 5:** Run `./gradlew :app:testDebugUnitTest :app:assembleDebug` → PASS, APK presente.
- [ ] **Step 6:** Avviare l'emulatore `Medium_Phone` (`emulator -avd Medium_Phone -no-snapshot-save` in background), `adb install -r app/build/outputs/apk/debug/app-debug.apk`, `adb shell am start -n it.finanze.app/.MainActivity`, screenshot con `adb exec-out screencap -p` → si vede "Finanze".
- [ ] **Step 7:** Commit `feat(app): modulo Android installabile`.

### Task 2: Mappatura DTO → entità

**Files:**
- Create: `data/local/Entities.kt` (solo le data class, annotazioni Room incluse), `data/remote/Mappers.kt`
- Test: `app/src/test/kotlin/it/finanze/app/MappersTest.kt` (JVM puro)

**Interfaces:**
- Produces (entità Room, tutte con ID stringa come chiave primaria):
  - `AccountEntity(id: String, parentId: String, name: String, category: Int, currency: String, balanceCents: Long, isAsset: Boolean, isLiability: Boolean, hidden: Boolean, displayOrder: Int)`
  - `CategoryEntity(id, parentId, name, type: Int, hidden, displayOrder)`
  - `TagEntity(id, name, groupId, hidden, displayOrder)`; `TagGroupEntity(id, name, displayOrder)`
  - `TemplateEntity(id, templateType: Int, name, type: Int, categoryId, sourceAccountId, destinationAccountId: String?, amountCents: Long, tagIds: String /* csv */, comment, frequencyType: Int?, frequency: String?, nextScheduledTime: Long?, hidden, displayOrder)`
  - `TransactionEntity(localId: String /* UUID */, remoteId: String?, type: Int, categoryId, time: Long, utcOffset: Int, sourceAccountId, destinationAccountId: String?, sourceAmount: Long, destinationAmount: Long?, hideAmount: Boolean, tagIds: String /* csv ordinato */, comment: String, syncStatus: String, baseHash: String?, localUpdatedAt: Long)` con indice unico su `remoteId`.
  - `MetadataEntity(key: String, value: String)`
  - `object SyncStatus { const val SYNCED = "synced"; const val PENDING = "pending"; const val PROCESSING = "processing"; const val FAILED = "failed"; const val NEEDS_REVIEW = "needs_review"; const val CONFLICT = "conflict" }`
  - In `Mappers.kt`: `fun AccountDto.flatten(): List<AccountEntity>` (padre + `subAccounts`), `fun CategoryDto.toEntity()`, `fun TagDto.toEntity()`, `fun TagGroupDto.toEntity()`, `fun TemplateDto.toEntity()`, `fun TransactionDto.toEntity(localId: String, now: Long): TransactionEntity` (`syncStatus = SYNCED`, `baseHash = baseHash()`), `fun TransactionDto.baseHash(): String`.
- `baseHash`: SHA-256 esadecimale di una stringa canonica con i campi `type|categoryId|time|utcOffset|sourceAccountId|destinationAccountId ?: "0"|sourceAmount|destinationAmount ?: 0|hideAmount|tagIds ordinati separati da virgola|comment`.

- [ ] **Step 1: Test che falliscono** in `MappersTest`:
  - `saldoStringaInCentesimi`: `balance = "-1550"` → `balanceCents == -1550L`; `balance = "abc"` → `IllegalArgumentException` con messaggio che contiene l'id del conto.
  - `contiFigliAppiattiti`: conto con 2 `subAccounts` → 3 entità, figli con `parentId` del padre.
  - `hashIgnoraOrdineTag`: stesso DTO con `tagIds = ["2","1"]` e `["1","2"]` → stesso `baseHash`.
  - `hashCambiaConCommento`: commento diverso → hash diverso.
  - `transazioneSincronizzata`: `toEntity("L1", 99)` → `remoteId == dto.id`, `syncStatus == "synced"`, `localUpdatedAt == 99`, `tagIds == "1,2"`.
  - `templateCsvTag`: `tagIds = ["5","3"]` → `"3,5"`.
- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest --tests '*MappersTest*'` → FAIL.
- [ ] **Step 3:** Implementare.
- [ ] **Step 4:** Run → PASS.
- [ ] **Step 5:** Commit `feat(app): entità locali e mappatura dal server`.

### Task 3: Database Room

**Files:**
- Create: `data/local/Daos.kt`, `data/local/FinanzeDatabase.kt`
- Test: `app/src/test/kotlin/it/finanze/app/DaosTest.kt` (Robolectric, database in memoria senza cifratura)

**Interfaces:**
- Consumes: entità del Task 2.
- Produces:
  - `@Database(version = 1, exportSchema = true)` `abstract class FinanzeDatabase : RoomDatabase` con `accountDao()`, `categoryDao()`, `tagDao()`, `templateDao()`, `transactionDao()`, `metadataDao()`; `schemaDirectory` = `app/schemas`.
  - DAO di riferimento (account, category, tag+group, template): `suspend fun replaceAll(items: List<X>)` (`@Transaction`: delete all + insert) e `fun observeAll(): Flow<List<X>>`.
  - `TransactionDao`: `fun observeRecent(limit: Int): Flow<List<TransactionEntity>>` (ordinate per `time` desc); `suspend fun syncedRemoteIdsBetween(from: Long, to: Long): List<String>`; `suspend fun upsertFromServer(items: List<TransactionEntity>)` (per `remoteId`: aggiorna se `syncStatus == synced`, inserisce se assente, **non tocca** righe con stato diverso da `synced`); `suspend fun deleteSyncedByRemoteIds(ids: List<String>)`; `suspend fun count(): Int`.
  - `MetadataDao`: `suspend fun get(key: String): String?`, `suspend fun put(key: String, value: String)`, `fun observe(key: String): Flow<String?>`.
  - `companion object { fun create(context: Context, passphrase: ByteArray?): FinanzeDatabase }`: con `passphrase` non null usa `SupportOpenHelperFactory(passphrase)` di SQLCipher su file `finanze.db`; con null crea un database in memoria (solo test).
- [ ] **Step 1: Test che falliscono** in `DaosTest`:
  - `replaceAllSostituisce`: inserisci 3 conti, `replaceAll` con 2 → `observeAll().first().size == 2`.
  - `upsertNonToccaPending`: riga con `remoteId="9"`, `syncStatus="pending"`, comment "locale"; `upsertFromServer` con `remoteId="9"`, comment "server" → resta "locale".
  - `upsertAggiornaSynced`: stessa cosa con `synced` → diventa "server".
  - `deleteSoloSynced`: `deleteSyncedByRemoteIds(["9","10"])` con "9" synced e "10" pending → resta solo "10".
  - `recentiInOrdine`: 3 transazioni con `time` 1,3,2 → ordine 3,2,1.
- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest --tests '*DaosTest*'` → FAIL.
- [ ] **Step 3:** Implementare; `room.schemaLocation` via `ksp { arg("room.schemaLocation", "$projectDir/schemas") }`.
- [ ] **Step 4:** Run → PASS; `app/schemas/.../1.json` generato.
- [ ] **Step 5:** Commit `feat(app): database Room e DAO`.

### Task 4: Keystore e segreti cifrati

**Files:**
- Create: `security/KeystoreCipher.kt`, `security/SecretStore.kt`
- Test: `app/src/test/kotlin/it/finanze/app/SecretStoreTest.kt` (Robolectric, perché le eccezioni di `android.security.keystore` non esistono nella JVM pura; cifrario finto), `app/src/androidTest/kotlin/it/finanze/app/KeystoreCipherTest.kt` (emulatore)

**Interfaces:**
- Produces:
  - `interface SecretCipher { fun encrypt(plain: ByteArray): ByteArray; fun decrypt(blob: ByteArray): ByteArray }` — il blob contiene IV (12 byte) + ciphertext GCM.
  - `class KeystoreCipher(alias: String = "finanze_master", requireAuth: Boolean = true) : SecretCipher` — chiave AES-256 `KeyGenParameterSpec` con `setUserAuthenticationRequired(requireAuth)`, `setUserAuthenticationParameters(300, AUTH_BIOMETRIC_STRONG or AUTH_DEVICE_CREDENTIAL)`, `setInvalidatedByBiometricEnrollment(true)`; crea la chiave se manca. `fun deleteKey()`.
  - `sealed class SecretError : Exception` con `NeedsUnlock` (da `UserNotAuthenticatedException`) e `KeyInvalidated` (da `KeyPermanentlyInvalidatedException`).
  - `class SecretStore(dir: File, cipher: SecretCipher)`: `fun saveToken(token: String)`, `fun loadToken(): String?`, `fun dbPassphrase(): ByteArray` (genera 32 byte con `SecureRandom` al primo uso e li salva cifrati), `fun hasToken(): Boolean`, `fun wipe()` (cancella i file). File in `context.noBackupFilesDir`: `token.bin`, `dbkey.bin`. Le eccezioni del Keystore vengono tradotte in `SecretError`.
- [ ] **Step 1: Test che falliscono** (`SecretStoreTest`, con `SecretCipher` finto che fa XOR e un `TemporaryFolder`):
  - `tokenAndataERitorno`: `saveToken("ebk-x")` → `loadToken() == "ebk-x"`; il file `token.bin` non contiene i byte di `"ebk-x"`.
  - `passphraseStabile`: due chiamate a `dbPassphrase()` → stesso valore, lunghezza 32.
  - `wipeCancellaTutto`: dopo `wipe()` → `hasToken() == false`, `dbPassphrase()` genera un valore nuovo.
  - `chiaveInvalidataTradotta`: cifrario finto che lancia `KeyPermanentlyInvalidatedException("x")` → `SecretError.KeyInvalidated`.
  - `serveSbloccoTradotto`: cifrario finto che lancia `UserNotAuthenticatedException()` → `SecretError.NeedsUnlock`.
- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest --tests '*SecretStoreTest*'` → FAIL.
- [ ] **Step 3:** Implementare.
- [ ] **Step 4:** Run → PASS.
- [ ] **Step 5:** `KeystoreCipherTest` (androidTest, `requireAuth = false` perché l'emulatore non ha impronta): `encrypt` poi `decrypt` restituisce l'originale; due `encrypt` dello stesso testo danno blob diversi (IV casuale). Run `./gradlew :app:connectedDebugAndroidTest --tests '*KeystoreCipherTest*'` con l'emulatore acceso → PASS.
- [ ] **Step 6:** Commit `feat(app): segreti cifrati con chiave del Keystore`.

### Task 5: Database cifrato su disco

**Files:**
- Modify: `FinanzeDatabase.kt` (solo se il test lo richiede)
- Test: `app/src/androidTest/kotlin/it/finanze/app/EncryptedDatabaseTest.kt`

**Interfaces:**
- Consumes: `FinanzeDatabase.create(context, passphrase)`, `SecretStore.dbPassphrase()`.
- [ ] **Step 1: Test** su emulatore:
  - `fileNonLeggibileInChiaro`: crea il db con passphrase casuale, inserisce un conto "Cash", chiude; i primi 16 byte di `finanze.db` **non** sono `"SQLite format 3\u0000"`; il file non contiene la stringa `"Cash"`.
  - `passphraseSbagliataFallisce`: riaprire con un'altra passphrase e leggere → eccezione.
  - `riaperturaConStessaPassphrase`: dati presenti.
- [ ] **Step 2:** Run `./gradlew :app:connectedDebugAndroidTest --tests '*EncryptedDatabaseTest*'` → PASS. Se `fileNonLeggibileInChiaro` passa al primo colpo, verificarlo con un mutante (creare il db con `passphrase = null` su file) che deve farlo fallire, poi ripristinare.
- [ ] **Step 3:** Commit `test(app): database SQLCipher cifrato su disco`.

### Task 6: Pull dal server

**Files:**
- Create: `data/remote/RemoteSource.kt`, `sync/SyncState.kt`, `sync/PullSync.kt`
- Test: `app/src/test/kotlin/it/finanze/app/PullSyncTest.kt` (Robolectric + database in memoria + `RemoteSource` finto)

**Interfaces:**
- Consumes: DAO (Task 3), mapper (Task 2), `EzbClient`, `EzbException`.
- Produces:
  - `interface RemoteSource { suspend fun version(): String; suspend fun accounts(): List<AccountDto>; suspend fun categories(): List<CategoryDto>; suspend fun tags(): List<TagDto>; suspend fun tagGroups(): List<TagGroupDto>; suspend fun templates(type: TemplateType): List<TemplateDto>; suspend fun transactionsBetween(start: Long, end: Long): List<TransactionDto> }` e `class EzbRemoteSource(client: EzbClient) : RemoteSource`.
  - `sealed interface SyncState { data object Idle; data object Running; data class Done(val at: Long); data object Offline; data object TokenInvalid; data class Error(val message: String) }`.
  - `class PullSync(db: FinanzeDatabase, remote: RemoteSource, clock: () -> Long, newId: () -> String)` con `val state: StateFlow<SyncState>` e `suspend fun pull(): SyncState`.
- Algoritmo di `pull()` (design §8 regola 3):
  1. `remote.version()` deve iniziare con `2.2.` altrimenti `Error("Versione server non supportata: …")`.
  2. Scaricare **tutto in memoria prima**: conti, categorie, tag, gruppi, template NORMAL e SCHEDULE, transazioni. Finestra transazioni: se la metadata `last_full_pull` manca o è più vecchia di 24 h → `start = 0` (tutto lo storico), altrimenti `start = now - 60 giorni`; `end = now + 1 giorno`.
  3. Poi una sola `db.withTransaction { … }`: `replaceAll` per i dati di riferimento; `upsertFromServer` per le transazioni (riusa il `localId` esistente se `remoteId` già presente); `deleteSyncedByRemoteIds(syncedRemoteIdsBetween(start, end) - remoteIdsScaricati)`; metadata `last_pull = now` e, se finestra completa, `last_full_pull = now`.
  4. Mapping errori: `EzbException.Network` → `Offline`; `Unauthorized` → `TokenInvalid`; `Api`/`UnexpectedResponse` → `Error(messaggio senza token)`; nessun altro tipo intercettato.
- [ ] **Step 1: Test che falliscono** in `PullSyncTest`:
  - `primoPullScaricaTutto`: remoto con 2 conti, 3 transazioni → db con 2 conti e 3 transazioni, `last_full_pull` impostato, prima chiamata a `transactionsBetween` con `start == 0`.
  - `pullSuccessivoUsaFinestra`: `last_full_pull = now - 1h` → `start == now - 60*86400`.
  - `cancellataSulServerSparisce`: secondo pull senza la transazione "9" (nella finestra) → riga rimossa; una transazione `pending` locale nella finestra resta.
  - `interruzioneNonLasciaMezzi`: remoto che lancia `Network` su `transactionsBetween` dopo aver restituito i conti → stato `Offline`, conti e transazioni **uguali a prima** (anche i conti, non sostituiti).
  - `tokenRevocato`: remoto che lancia `Unauthorized` → `TokenInvalid`, db invariato.
  - `versioneNonSupportata`: `version() == "2.3.0"` → `Error`, db invariato.
  - `offlineRapido`: `RemoteSource` reale (`EzbRemoteSource` su `EzbClient` con `EzbConfig` verso `http://10.255.255.1/`, IP non instradabile) → `Offline` in meno di 7 s.
- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest --tests '*PullSyncTest*'` → FAIL.
- [ ] **Step 3:** Implementare.
- [ ] **Step 4:** Run → PASS.
- [ ] **Step 5:** Commit `feat(app): pull atomico dal server`.

### Task 7: Blocco app e grafo delle dipendenze

**Files:**
- Create: `security/AppLock.kt`, `AppContainer.kt`; Modify: `FinanzeApp.kt`, `MainActivity.kt`
- Test: `app/src/test/kotlin/it/finanze/app/AppLockTest.kt` (JVM)

**Interfaces:**
- Produces:
  - `class AppLock(clock: () -> Long, timeoutMs: Long = 300_000)`: `val locked: StateFlow<Boolean>` (parte `true`), `fun unlocked()`, `fun onBackground()`, `fun onForeground()` (se in background da più di `timeoutMs` → `locked = true`), `fun lock()`.
  - `class AppContainer(context: Context)`: `val secrets: SecretStore`, `val lock: AppLock`, `fun openDatabase(): FinanzeDatabase` (dopo lo sblocco; usa `secrets.dbPassphrase()`), `fun client(): EzbClient?` (null se manca il token), `fun pullSync(): PullSync`, `fun resetAll()` (chiude il db, cancella `finanze.db`, `secrets.wipe()`, `KeystoreCipher.deleteKey()`, cancella il lavoro WorkManager).
  - `MainActivity` estende `FragmentActivity` (richiesto da `BiometricPrompt`) e usa `BiometricPrompt` con `BIOMETRIC_STRONG or DEVICE_CREDENTIAL`; al successo `lock.unlocked()` e apre il database. `ProcessLifecycleOwner` chiama `onBackground`/`onForeground`. Quando `locked` torna `true` il database viene chiuso.
- [ ] **Step 1: Test che falliscono** in `AppLockTest`: `parteBloccato`; `sbloccoPoiBackgroundBreveResta` (4 min) → sbloccato; `backgroundLungoBlocca` (6 min) → bloccato; `lockManuale`.
- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest --tests '*AppLockTest*'` → FAIL.
- [ ] **Step 3:** Implementare `AppLock`, `AppContainer`, collegamento in `MainActivity`. `SecretError.KeyInvalidated` durante l'apertura → schermata "Le impronte o il blocco schermo sono cambiati: per sicurezza i dati locali vanno riscaricati" con pulsante "Reimposta" → `resetAll()` e ritorno al setup.
- [ ] **Step 4:** Run → PASS.
- [ ] **Step 5:** Commit `feat(app): blocco con impronta o PIN e timeout in background`.

### Task 8: Schermate essenziali e sync opportunistica

**Files:**
- Create: `ui/Format.kt`, `ui/setup/*`, `ui/lock/LockScreen.kt`, `ui/transactions/*`, `ui/accounts/*`, `ui/status/*`, `sync/PullWorker.kt`
- Test: `app/src/test/kotlin/it/finanze/app/FormatTest.kt`, `SetupViewModelTest.kt`, `StatusViewModelTest.kt`

**Interfaces:**
- Consumes: `AppContainer`, DAO Flow, `PullSync.state`.
- Produces:
  - `fun formatCents(cents: Long, currency: String = "EUR"): String` → `"€ 12,34"`, `"-€ 0,05"` (locale `it-IT`); `fun formatTime(unix: Long, utcOffsetMin: Int): String` → `"30 nov 2026, 14:05"`.
  - `SetupViewModel.submit(token: String)`: valida con `EzbConfig` (errore "Token non valido" senza mostrarlo), salva con `SecretStore.saveToken`, esegue un primo `pull()`; stato `Saving / Done / Invalid / Failed(SyncState)`.
  - Navigazione: `Setup` (se manca il token) → `Lock` (se bloccato) → `Home` con barra in basso a 3 voci: **Movimenti** (ultime 200 transazioni: data, categoria, conto, importo con segno e colore), **Conti** (saldi per conto, totale patrimonio = somma attivi − passivi), **Stato** (ultimo pull, `SyncState` in italiano, pulsante "Sincronizza ora", "Sostituisci token", "Esci e cancella dati locali" con conferma).
  - Pull automatico all'avvio dopo lo sblocco e al ritorno in primo piano (se l'ultimo ha più di 5 minuti); `PullWorker` periodico ogni 6 ore con vincolo `NetworkType.UNMETERED`, che gira solo se il database è già aperto (app sbloccata). Altrimenti termina con successo senza fare nulla: la chiave richiede autenticazione.
- [ ] **Step 1: Test che falliscono**:
  - `FormatTest`: `formatCents(1234) == "€ 12,34"`, `formatCents(-5) == "-€ 0,05"`, `formatCents(123456789) == "€ 1.234.567,89"`; `formatTime(1796047500, 60) == "30 nov 2026, 15:05"` (14:05 UTC; formato `d MMM yyyy, HH:mm`, locale `it`).
  - `SetupViewModelTest`: token `"a b"` → `Invalid`, `SecretStore` non chiamato; token valido + pull finto `Done` → `Done`, `loadToken()` restituisce il token ripulito.
  - `StatusViewModelTest`: `SyncState.TokenInvalid` → testo "Token non più valido: inseriscine uno nuovo" e azione "Sostituisci token" visibile; `Offline` → "Fuori casa o server spento: dati locali del <data ultimo pull>".
- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest --tests '*FormatTest*' --tests '*SetupViewModelTest*' --tests '*StatusViewModelTest*'` → FAIL.
- [ ] **Step 3:** Implementare schermate (Material 3 di base, nessuno stile curato: la UI vera arriva dalla sessione dedicata) e `PullWorker`.
- [ ] **Step 4:** Run `./gradlew :app:testDebugUnitTest` → PASS (tutta la suite).
- [ ] **Step 5:** Commit `feat(app): schermate essenziali, setup token e sync all'avvio`.

### Task 9: Prova su emulatore e su GT 2

Nessun codice nuovo salvo correzioni (ognuna con il suo test). Verifica dei criteri di fine fase.

- [ ] **Step 1:** Emulatore: impostare un PIN di blocco schermo (`adb shell locksettings set-pin 1234`), installare l'APK, aprire. **L'utente** inserisce un token generato per l'app (non quello di prova già esposto) nella schermata di setup. Atteso: dopo lo sblocco compaiono i conti reali (Mirko's Cash, Mirko's PostePay, PayPal) e le transazioni.
- [ ] **Step 2:** Modalità aereo sull'emulatore (`adb shell cmd connectivity airplane-mode enable`), chiudere e riaprire l'app → dati visibili, stato "Offline" entro pochi secondi. Riattivare la rete.
- [ ] **Step 3:** `adb shell run-as it.finanze.app ls files no_backup databases` → nessun file in chiaro con il token; `adb backup` non applicabile (`allowBackup=false`): verificare con `adb shell dumpsys package it.finanze.app | grep -i ALLOW_BACKUP` → assente.
- [ ] **Step 4:** **L'utente** attiva Opzioni sviluppatore e Debug wireless sul GT 2 e comunica IP:porta di abbinamento; `adb pair` / `adb connect`; installare l'APK; ripetere Step 1–2 sul telefono vero, a casa.
- [ ] **Step 5:** Annotare l'esito in `README.md` (sezione "Prova su dispositivo": data, cosa è stato verificato) e commit `docs: esito prova fase 1 su emulatore e GT 2`.

---

## Fine della fase 1

Fatto quando: `./gradlew :app:testDebugUnitTest :ezb-api:test` verde; `connectedDebugAndroidTest` verde sull'emulatore; sul GT 2 i dati reali sono visibili dopo lo sblocco, anche in modalità aereo e dopo riavvio dell'app; il token non è leggibile da file né incluso nei backup. Poi: sessione UI/UX dedicata, poi piano della fase 2 (inserimento e sync in scrittura).

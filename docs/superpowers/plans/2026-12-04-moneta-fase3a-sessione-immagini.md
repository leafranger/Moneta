# Moneta fase 3a — sessione, foto e icone personalizzate · Piano di implementazione

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** login di sessione (con 2FA) accanto al token API, per vedere offline le foto delle transazioni e le icone personalizzate. In più l'intestazione del menu con il nome del profilo e il drago.

**Architettura:** `ezb-api` ottiene un client di login (`EzbAuth`, senza token) e uno di sessione (`EzbSessionClient`, con il token `ebk-tk-…`). Nell'app, `SessionManager` tiene lo stato della sessione e lo salva in `SecretStore`, poi la rinnova e la revoca. `ImageSync` scarica e pulisce le immagini in un `ImageStore` cifrato, indicizzato nella tabella `cached_images` (database versione 5). La UI legge le immagini solo da `ImageStore`. La sincronizzazione con il token API non cambia.

**Tech Stack:** Kotlin, Jetpack Compose (Material 3, `HorizontalPager`, `transformable`), Room + SQLCipher, OkHttp 4.12, kotlinx-serialization, javax.crypto (AES-GCM, HMAC-SHA256). Nessuna dipendenza nuova.

**Spec:** `docs/superpowers/specs/2026-12-04-moneta-fase3a-sessione-immagini-design.md`

## Global Constraints

- Italiano nel codice (nomi locali e KDoc come il resto del progetto) e nei testi. Conventional Commits con `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Verifiche: `./gradlew :ezb-api:test :app:testDebugUnitTest` e `./gradlew :app:assembleDebug` (JDK 17). Usare `grep`, non `rg`. Test dei ViewModel con `ViewModelTestSupport.kt`. I test instabili noti (`AmountViewModelTest.figliaDiPrincipaleNascostaNonSiSceglie`, `categorieDelTipoGiusto`, `TransactionsViewModelTest.erroreHaIlMotivo`) si rilanciano da soli.
- **Mai** password, token di sessione, token derivati o URL con `?token=` in log, database, `toString`, `rememberSaveable` o file non cifrati. La password vive solo nella richiesta di login.
- La sincronizzazione con il token API (`SyncRunner`, `PushSync`, `PullSync`, `SyncState`, la striscia "Rinnova") **non dipende** dalla sessione: nessun errore di sessione o di immagini cambia `syncState`.
- Non toccare `UpdateAppWirelessDebug.ps1`. Niente merge né push.
- Codici d'errore ezBookkeeping 2.2.0 (codice = 200000 + sottocategoria·1000 + indice; risposte 401 → `EzbException.Unauthorized(errorCode)`, le altre → `EzbException.Api`):
  - credenziali: `201000` nome non valido, `201001` nome o password non validi, `201002` nome o password sbagliati (tutti 401);
  - token: `202001` accesso non autorizzato, `202002` token non valido, `202003` token scaduto, `202004` tipo di token non valido, `202005` serve la 2FA (tutti 401);
  - 2FA: `203000` codice sbagliato, `203001` e `203002` codice di recupero non valido (401);
  - `200018` troppi tentativi falliti (400).
- Endpoint (v2.2.0, `cmd/webserver.go`):
  - `POST api/authorize.json` `{loginName, password}` → `AuthResponse {token, need2FA, user?}`;
  - `POST api/2fa/authorize.json` `{passcode}` (6 cifre) e `POST api/2fa/recovery.json` `{recoveryCode}` (11 caratteri), entrambi con `Bearer <token 2FA>` → `AuthResponse`;
  - `GET api/logout.json`;
  - `POST api/v1/tokens/refresh.json` → `{newToken?, oldTokenId?, user}`;
  - `POST api/v1/tokens/revoke.json` `{tokenId}`;
  - `GET api/v1/users/profile/get.json` (accetta anche il token API) → `{username, nickname, …}`;
  - `GET api/v1/custom_icons/list.json` → `{items:[{id, displayOrder, originalUrl}], expiresAt}`;
  - immagini: `GET pictures/<id>.<ext>?token=<.p>` e `GET icons/<id>.png?token=<.i>`.
- Durata della sessione: 30 giorni dall'emissione del token (`SESSION_DAYS = 30`). Il rinnovo crea un token nuovo solo se quello attuale ha più di 1 giorno.
- Conservazione delle foto: scelte `30, 60, 90, 180` giorni più "sempre" (`0`). Predefinito `60`.

## Review Focus

1. **Rinnovo riuscito sul server ma token nuovo non salvabile** (Keystore scaduto dopo 5 minuti dallo sblocco, `SecretError.NeedsUnlock`): si usa il nuovo in memoria, **non** si revoca il vecchio (su disco resta il vecchio, ancora valido) e si salva il nuovo al prossimo sblocco. Test in Task 2.
2. **Token foto `.p` scaduto a metà giro** (`Unauthorized(202003)` su `pictures/…`): si chiede un token nuovo una volta e si riprova. Non va scambiato per una sessione scaduta. Test in Task 4.
3. **Blocco dell'app durante un giro di immagini:** il giro si ferma, non restano file a metà (scrittura su `.tmp` e poi rename) e dopo il blocco nessuna immagine si decifra. Test in Task 4.
4. **Foto tolta dal server o transazione eliminata:** al giro dopo spariscono il file e la riga dell'indice. Test in Task 4.
5. **`originalUrl` con host diverso dal `baseUrl`** (il `RootUrl` del server): si usano solo percorso e `token`, ricostruiti sul `baseUrl` LAN. Test in Task 1.

---

### Task 1: client di login e di sessione in `ezb-api`

**Files:**
- Create: `ezb-api/src/main/kotlin/it/finanze/ezb/EzbAuth.kt`, `ezb-api/src/main/kotlin/it/finanze/ezb/EzbSessionClient.kt`, `ezb-api/src/main/kotlin/it/finanze/ezb/SignedUrls.kt`, `ezb-api/src/main/kotlin/it/finanze/ezb/dto/SessionDtos.kt`
- Modify: `ezb-api/src/main/kotlin/it/finanze/ezb/HttpCore.kt` (client di base e `decode` riusabili, percorsi fuori da `api/v1`), `EzbClient.kt` (`profile()`), `EzbConfig.kt` (`EzbConfigs.lanBase()`)
- Test: `ezb-api/src/test/kotlin/it/finanze/ezb/EzbAuthTest.kt`, `EzbSessionClientTest.kt`, `SignedUrlsTest.kt`, `ContractTest.kt` (test di contratto del profilo)

**Interfaces:**
- Produces:
  - `data class UserInfoDto(val username: String, val nickname: String = "")` (`@Serializable`, campi sconosciuti ignorati); `toString()` senza email.
  - `data class AuthResponseDto(val token: String, val need2FA: Boolean = false, val user: UserInfoDto? = null)`, con `toString()` che oscura `token`.
  - `data class TokenRefreshDto(val newToken: String? = null, val oldTokenId: String? = null, val user: UserInfoDto? = null)`, con `toString()` che oscura `newToken`.
  - `data class CustomIconDto(val id: String, val displayOrder: Int = 0, val originalUrl: String)`, `data class CustomIconListDto(val items: List<CustomIconDto>, val expiresAt: Long)`. `toString()` senza URL.
  - `class EzbAuth(base: EzbBase)` con `suspend fun login(loginName: String, password: String): AuthResponseDto`, `suspend fun twoFactor(tempToken: String, passcode: String): AuthResponseDto`, `suspend fun recovery(tempToken: String, recoveryCode: String): AuthResponseDto`.
  - `data class EzbBase(val baseUrl: HttpUrl, val timezone: String = "Europe/Rome", val lanOverride: Pair<String, InetAddress>? = null)` e `EzbConfigs.lanBase(): EzbBase`.
  - `class EzbSessionClient(config: EzbConfig)` (`config.token` = token di sessione) con `suspend fun refresh(): TokenRefreshDto`, `suspend fun revoke(tokenId: String)`, `suspend fun logout()`, `suspend fun customIcons(): CustomIconListDto`, `suspend fun transaction(id: String): TransactionDto` (con `with_pictures=true`), `suspend fun download(path: String, token: String): ByteArray`.
  - `EzbClient.profile(): UserInfoDto` (token API).
  - `object SignedUrls { fun path(originalUrl: String): String?; fun token(originalUrl: String): String? }`: `path` restituisce il percorso relativo senza query e senza slash iniziale (`"pictures/123.jpg"`, `"icons/9.png"`), dall'ultimo segmento `pictures` o `icons`; null se non c'è. `token` restituisce il valore decodificato del parametro `token`, oppure null.

- [ ] **Step 1: scrivere i test che falliscono (MockWebServer, come `EzbClientReadTest`)**
  - `EzbAuthTest.loginMandaNomeEPassword`: `POST /api/authorize.json` con corpo `{"loginName":"mirko","password":"segreta1"}`, **nessun** header `Authorization`, `X-Timezone-Name` presente. Restituisce `token` e `need2FA`.
  - `EzbAuthTest.passwordSbagliata`: 401 `{"success":false,"errorCode":201002,…}` → `EzbException.Unauthorized` con `errorCode == 201002`.
  - `EzbAuthTest.dueFattoriUsaIlTokenTemporaneo`: `POST /api/2fa/authorize.json` con `Authorization: Bearer ebk-2fa-x` e corpo `{"passcode":"123456"}`. `recovery` va su `/api/2fa/recovery.json` con `{"recoveryCode":"abcde-fghij"}`.
  - `EzbAuthTest.troppiTentativi`: 400 con `200018` → `EzbException.Api` con `errorCode == 200018`.
  - `EzbSessionClientTest.rinnovoERevoca`: `POST /api/v1/tokens/refresh.json` con `Bearer ebk-tk-s`. La risposta senza `newToken` dà `newToken == null`. `revoke("77")` manda `{"tokenId":"77"}`. `logout()` fa `GET /api/logout.json`.
  - `EzbSessionClientTest.downloadConTokenInQuery`: `download("pictures/5.jpg", "ebk-tk.p-abc")` fa `GET /pictures/5.jpg?token=ebk-tk.p-abc` e restituisce i byte (risposta 200 `image/jpeg`, non passa dal decoder JSON). Un 401 JSON `202003` dà `Unauthorized(202003)`.
  - `EzbSessionClientTest.iconePersonalizzate`: decodifica `{"items":[{"id":"9","displayOrder":1,"originalUrl":"https://x/icons/9.png?token=t"}],"expiresAt":1700000000}`.
  - `SignedUrlsTest`: `path("https://finanze.leafhomelab.duckdns.org/pictures/5.jpg?token=a%2Bb") == "pictures/5.jpg"`, `token(...) == "a+b"`. Con un host diverso il percorso è lo stesso. `path("https://h/sub/pictures/5.jpg") == "pictures/5.jpg"`, `path("https://h/avatar/1.png") == null`, `token("https://h/pictures/5.jpg") == null`.
  - `EzbClientReadTest.profilo`: `GET /api/v1/users/profile/get.json` → `UserInfoDto("mirko","Mirko")`.
  - `toString` dei DTO con token non contiene il token (`assertFalse(dto.toString().contains("ebk-"))`).

- [ ] **Step 2: eseguirli e vederli fallire.** Comando: `./gradlew :ezb-api:test --tests "it.finanze.ezb.EzbAuthTest" --tests "it.finanze.ezb.EzbSessionClientTest" --tests "it.finanze.ezb.SignedUrlsTest"`. Atteso: errori di compilazione o FAIL.

- [ ] **Step 3: implementare.**
  - In `HttpCore` estrarre `internal fun baseClient(lanOverride, logger): OkHttpClient` (timeout, `LanDns`, logging con `redactHeader("Authorization")`) e `internal fun <T> decodeEnvelope(response, ser): T` (l'attuale `decode`).
  - Aggiungere a `get` e `postJson` un parametro `root: Boolean = false` per i percorsi `api/<path>` invece di `api/v1/<path>`.
  - `EzbAuth` usa `baseClient` **senza** l'interceptor del token e aggiunge `Authorization` solo per il token 2FA. Login e 2FA vanno senza retry e senza redirect, come le scritture.
  - `download` mette il token come parametro di query e controlla lo stato: 401 passa da `decodeEnvelope` per l'`Unauthorized`, ogni altro stato non 2xx dà `UnexpectedResponse`. Poi legge i byte. `EzbSessionClient` non ha logger, così nessun URL con query finisce in un log.

- [ ] **Step 4: test di contratto del profilo.** Aggiungere a `ContractTest` (tag `contract`, saltato senza `EBK_TEST_TOKEN`) `profiloConTokenApi`: `profile().username` non è vuoto. Lanciarlo con `./gradlew :ezb-api:contractTest` se la variabile c'è, altrimenti scriverlo nel rapporto.

- [ ] **Step 5: eseguire tutta la suite.** Comando: `./gradlew :ezb-api:test`. Atteso: BUILD SUCCESSFUL.

- [ ] **Step 6: commit** `feat(ezb-api): login con 2FA, sessione, icone personalizzate e download delle immagini`

---

### Task 2: `SessionManager` e archiviazione della sessione

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/session/SessionManager.kt`, `app/src/main/kotlin/it/finanze/app/session/SessionApi.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/security/SecretStore.kt`, `AppContainer.kt`
- Test: `app/src/test/kotlin/it/finanze/app/SessionManagerTest.kt`, `SecretStoreTest.kt`

**Interfaces:**
- Consumes: Task 1 (`EzbAuth`, `EzbSessionClient`, DTO).
- Produces:
  - `SecretStore`: `fun saveSession(json: String)`, `fun loadSession(): String?`, `fun clearSession()` sul file `session.bin`. `clearSession` non usa il Keystore. `wipe()` cancella anche `session.bin`.
  - `@Serializable data class SessionData(val token: String, val issuedAt: Long, val username: String, val nickname: String)` con `toString()` senza token; `val expiresAt get() = issuedAt + SESSION_DAYS * 86_400`.
  - `sealed interface SessionStatus { data object None; data class Valid(val username: String, val nickname: String, val expiresAt: Long); data object Expired }`
  - `interface SessionApi` (finta nei test): `login`, `twoFactor`, `recovery` (come `EzbAuth`), `refresh(token)`, `revoke(token, tokenId)`, `logout(token)`. Implementazione `EzbSessionApi` su `EzbConfigs.lanBase()` e `EzbConfigs.lan(token)`.
  - `sealed interface LoginStep { data class NeedsCode(val tempToken: String); data object Done; data class Failed(val reason: LoginFailure) }` e `enum class LoginFailure { WRONG_CREDENTIALS, WRONG_CODE, CODE_EXPIRED, TOO_MANY_ATTEMPTS, OFFLINE, OTHER_ACCOUNT, NEEDS_UNLOCK, UNKNOWN }`. `NeedsCode.toString()` oscura il token.
  - `class SessionManager(store: SecretStore, api: SessionApi, clock: () -> Long, expectedUsername: suspend () -> String?)` con:
    - `val status: StateFlow<SessionStatus>`
    - `fun onUnlocked()`: legge `session.bin`, oppure salva il token in sospeso (vedi rinnovo). Lo stato diventa `Valid`, `Expired` se `expiresAt <= clock()`, oppure `None`.
    - `fun onLocked()`: toglie il token dalla memoria. Lo stato resta.
    - `fun token(): String?`: solo se lo stato è `Valid`.
    - `suspend fun login(name: String, password: CharArray): LoginStep`, `suspend fun submitCode(tempToken: String, code: String, recovery: Boolean): LoginStep`
    - `suspend fun refresh()`, `suspend fun logout()`, `fun markExpired()`

- [ ] **Step 1: test che falliscono** (`SessionManagerTest`, server finto e `SecretStore` con il cipher finto di `SecretStoreTest`):
  - `loginSenzaDueFattori`: `login` → `Done`. Lo stato è `Valid(expiresAt = ora + 30 g)` e `loadSession()` contiene il token.
  - `loginConDueFattori`: `need2FA` → `NeedsCode(tempToken)`, e niente viene salvato. Poi `submitCode` → `Done`.
  - `codiciErrore`:
    - `Unauthorized(201002)` → `WRONG_CREDENTIALS`
    - `203000` → `WRONG_CODE`
    - `202003` su `submitCode` → `CODE_EXPIRED`
    - `Api(200018)` → `TOO_MANY_ATTEMPTS`
    - `Network` → `OFFLINE`
    - `SecretError.NeedsUnlock` al salvataggio → `NEEDS_UNLOCK`, con la sessione appena creata revocata.
  - `altroAccountRifiutato`: `expectedUsername() == "mirko"` e `user.username == "altro"` → `OTHER_ACCOUNT`, con la sessione appena creata revocata (`logout(token)`) e niente salvato. Se `expectedUsername()` è null, si accetta.
  - `passwordAzzerata`: dopo `login`, `password.all { it == 0.toChar() }`.
  - `scadenzaLocale`: `issuedAt` 31 giorni fa → dopo `onUnlocked()` lo stato è `Expired` e `token() == null`.
  - `rinnovoConTokenNuovo`: `refresh` dà `newToken` + `oldTokenId` → si salva il nuovo (con `issuedAt` = ora), **poi** `revoke(nuovo, oldTokenId)`. Un errore della revoca viene ignorato.
  - `rinnovoNonSalvabile` (Review Focus 1): il cipher lancia `NeedsUnlock` sul salvataggio → nessuna revoca, `token()` dà il nuovo e `loadSession()` resta il vecchio. Al successivo `onUnlocked()` il nuovo si salva e la revoca parte.
  - `rinnovoRifiutato`: `Unauthorized(202002)` → `Expired`, `session.bin` cancellato. `Network` → nessun cambiamento.
  - `logout`: chiama `logout(token)` (errori ignorati), cancella il file, stato `None`.

- [ ] **Step 2: eseguirli e vederli fallire.** Comando: `./gradlew :app:testDebugUnitTest --tests "it.finanze.app.SessionManagerTest"`.

- [ ] **Step 3: implementare.** `refresh` usa un `Mutex` proprio, non il lucchetto della sincronizzazione. Il token in sospeso e l'`oldTokenId` restano solo in memoria. Il nickname arriva da `AuthResponseDto.user` e `TokenRefreshDto.user`.

- [ ] **Step 4: collegare in `AppContainer`.**
  - `val sessions = SessionManager(secrets, EzbSessionApi(), clock) { null }` (il Task 3 collega `expectedUsername`).
  - `onUnlocked()` chiama `sessions.onUnlocked()`, `lockAndClose` chiama `sessions.onLocked()`.
  - Dopo `onUnlocked`, e alla fine di ogni `requestSync` con esito `Done`, lanciare `sessions.refresh()` in `syncJobs`, fuori dal `syncGate`.
  - `resetAll` cancella anche la sessione.

- [ ] **Step 5:** `./gradlew :app:testDebugUnitTest`. Atteso: verde.

- [ ] **Step 6: commit** `feat(sessione): login con 2FA, rinnovo, revoca e uscita`

---

### Task 3: database v5, profilo e preferenza delle foto

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/data/local/Entities.kt`, `Daos.kt`, `FinanzeDatabase.kt`, `MetaKeys.kt`, `data/remote/Mappers.kt`, `data/remote/RemoteSource.kt`, `sync/PullSync.kt`, `prefs/UserPrefs.kt`, `AppContainer.kt`
- Create: `app/schemas/it.finanze.app.data.local.FinanzeDatabase/5.json` (generato da Room)
- Test: `MigrationTest.kt`, `PullSyncTest.kt`, `MappersTest.kt`, `UserPrefsTest.kt`, `DaosTest.kt`

**Interfaces:**
- Consumes: Task 1 (`UserInfoDto`, `SignedUrls.path`), Task 2 (`SessionManager`).
- Produces:
  - `CategoryEntity.iconType: Int = 0`, mappato da `CategoryDto.iconType`.
  - `@Entity("cached_images") data class CachedImageEntity(@PrimaryKey val path: String, val kind: String, val transactionRemoteId: String?, val transactionTime: Long?, val bytes: Long, val downloadedAt: Long)`, con `kind` uguale a `ImageKind.PICTURE = "picture"` o `ImageKind.ICON = "icon"`.
  - `CachedImageDao`: `upsert(e)`, `delete(path)`, `all(kind): List<CachedImageEntity>`, `observePaths(): Flow<List<String>>`, `totalBytes(kind): Long`, `deleteKind(kind)`.
  - `TransactionDao.picturesInWindow(fromTime: Long?): List<PictureRef>` con `data class PictureRef(val path: String, val transactionRemoteId: String, val transactionTime: Long)`. Si ricava dalle righe con `remoteId` e `pictures != '[]'`, decodificando il JSON e applicando `SignedUrls.path`. `fromTime == null` vuol dire "sempre". Può essere una funzione di repository sopra una query sulle righe.
  - `MetaKeys.PROFILE_USERNAME`, `MetaKeys.PROFILE_NICKNAME`.
  - `RemoteSource.profile(): UserInfoDto?` con implementazione predefinita `= null`, così i server finti esistenti non cambiano. `EzbRemoteSource` la implementa con `client.profile()`.
  - `UserPrefs.photoRetentionDays: Int` (in `PHOTO_DAYS_OPTIONS = listOf(30, 60, 90, 180, 0)`, predefinito 60, `0` = sempre).

- [ ] **Step 1: test che falliscono**
  - `MigrationTest.da4a5`: dopo la migrazione esistono la tabella `cached_images` e `categories.iconType` (0 sulle righe esistenti), e le righe di `transactions` sono intatte.
  - `MappersTest.iconType`: `CategoryDto(iconType = 1, icon = "123456789012", …).toEntity().iconType == 1`.
  - `PullSyncTest.profiloSalvato`: con `profile()` che dà `UserInfoDto("mirko","Mirko")` i metadati contengono username e nickname. Se `profile()` lancia `EzbException.Api`, il pull resta `Done` e i metadati non cambiano.
  - `DaosTest.fotoNellaFinestra`: tre transazioni sincronizzate (una con 2 foto a 10 giorni, una con 1 foto a 100 giorni, una senza) → `picturesInWindow(ora − 60 g)` dà 2 `PictureRef` con percorsi `pictures/…`. Con `null` ne dà 3.
  - `UserPrefsTest.giorniFoto`: predefinito 60. Un valore salvato fuori dalle opzioni torna 60, e impostarlo lancia `IllegalArgumentException`.

- [ ] **Step 2: eseguirli e vederli fallire.**

- [ ] **Step 3: implementare.**
  - `MIGRATION_4_5` crea `cached_images` e aggiunge `iconType INTEGER NOT NULL DEFAULT 0`. Verificare in `PullSync` se le categorie si riscaricano a ogni pull. Se non succede, cancellare `KEY_LAST_FULL` come in `MIGRATION_3_4`. Registrare la migrazione in entrambi i builder di `create` e portare `version` a 5.
  - Il profilo si legge una volta per pull, e i suoi errori non cambiano l'esito.
  - Collegare `expectedUsername` del Task 2: metadato `PROFILE_USERNAME`, oppure lo username della sessione salvata, oppure null.

- [ ] **Step 4:** `./gradlew :app:testDebugUnitTest`. Atteso: verde.

- [ ] **Step 5: commit** `feat(dati): database 5 con indice delle immagini, tipo di icona e profilo`

---

### Task 4: `ImageStore` cifrato e `ImageSync`

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/images/ImageCrypto.kt`, `ImageStore.kt`, `ImageSync.kt`, `ImagePolicy.kt`
- Modify: `AppContainer.kt`
- Test: `ImageCryptoTest.kt`, `ImageStoreTest.kt`, `ImageSyncTest.kt`, `ImagePolicyTest.kt`

**Interfaces:**
- Consumes: Task 1 (`EzbSessionClient`, `SignedUrls`), Task 2 (`SessionManager.token()`, `markExpired()`), Task 3 (DAO, `PictureRef`, `photoRetentionDays`).
- Produces:
  - `class ImageCrypto(key: ByteArray)`: `encrypt(plain): ByteArray` (IV di 12 byte casuali seguito dal testo cifrato AES/GCM/NoPadding con tag di 128 bit) e `decrypt(blob): ByteArray`. `companion fun keyFrom(dbPassphrase: ByteArray): ByteArray` = HMAC-SHA256 con chiave `dbPassphrase` del testo `"moneta-immagini-v1"`.
  - `class ImageStore(dir: File)`, con `dir` = `noBackupFilesDir/immagini`:
    - `fun open(crypto: ImageCrypto)`
    - `fun close()`: dimentica la chiave
    - `fun read(path): ByteArray?`: null se chiuso o assente
    - `fun write(path, bytes)`: `.tmp` poi rename
    - `fun delete(path)`, `fun deleteAll(kind)`
    - `val version: StateFlow<Int>`: cresce a ogni scrittura, cancellazione o chiusura
  - `object ImagePolicy { fun windowStart(nowSec: Long, days: Int): Long?; fun toDelete(cached: List<CachedImageEntity>, wanted: Set<String>): List<String> }` (`days == 0` → null).
  - `interface ImageRemote { suspend fun customIcons(token: String): CustomIconListDto; suspend fun transaction(token: String, remoteId: String): TransactionDto; suspend fun download(path: String, signedToken: String): ByteArray }`. In produzione si appoggia su `EzbSessionClient`.
  - `class ImageSync(db, store, remote, sessions, clock, retentionDays: () -> Int)` con `suspend fun run(): ImageRound` e `suspend fun fetchOne(ref: PictureRef): Boolean`. `sealed interface ImageRound { data class Done(val downloaded: Int, val removed: Int); data object NoSession; data object Offline; data object SessionExpired }`.

- [ ] **Step 1: test che falliscono**
  - `ImageCryptoTest`:
    - andata e ritorno;
    - due cifrature dello stesso testo danno risultati diversi;
    - il blob non inizia con `FF D8` (JPEG) né con `89 50 4E 47` (PNG);
    - un blob alterato lancia `AEADBadTagException`.
  - `ImageStoreTest`:
    - `write` e `read` funzionano, e dopo `close()` `read` dà null;
    - dopo una scrittura non restano file `.tmp`;
    - un'eccezione prima del rename non lascia il file finale;
    - `deleteAll("picture")` non tocca le icone.
  - `ImagePolicyTest`: `windowStart(ora, 60) == ora − 60·86400`, `windowStart(ora, 0) == null`. `toDelete` restituisce solo le immagini salvate che non sono più cercate.
  - `ImageSyncTest` (remote finto, database in memoria, store su cartella temporanea):
    - `senzaSessione`: `token() == null` → `NoSession`, nessuna chiamata.
    - `scaricaIconeEFotoNellaFinestra`: 2 icone nella lista e 3 `PictureRef` nella finestra → 5 file e 5 righe `cached_images`. `transaction()` viene chiamata **una sola volta**, perché il token `.p` si riusa.
    - `tokenFotoScaduto` (Review Focus 2): il primo `download` dà `Unauthorized(202003)` → `transaction()` viene chiamata di nuovo una volta e la foto si scarica. `markExpired` non viene chiamato.
    - `sessioneRifiutata`: `customIcons` dà `Unauthorized(202002)` → `SessionExpired` e `markExpired()` chiamato.
    - `pulizia` (Review Focus 4): una foto salvata che non è più in nessuna transazione, e un'icona sparita dalla lista, vengono cancellate (file e riga).
    - `interruzione` (Review Focus 3): annullando la coroutine dopo il primo download non restano `.tmp`, e le righe dell'indice corrispondono ai file presenti.
    - `fetchOne` di una foto fuori dalla finestra la scarica. Il `run()` successivo la cancella.

- [ ] **Step 2: eseguirli e vederli fallire.**

- [ ] **Step 3: implementare.** Ordine di `run()`:
  1. Icone: lista, scarico di quelle mancanti, cancellazione di quelle sparite.
  2. Foto: `picturesInWindow(windowStart)`. Per le mancanti si prende un token `.p` da `SignedUrls.token` della prima foto di `transaction(token, ref.transactionRemoteId)`, lo si riusa e lo si riprende una volta su `202003`. Poi `write` + `upsert`.
  3. Pulizia.

  Le immagini si scaricano una alla volta. I token derivati esistono solo in memoria durante il giro. Un `EzbException.Network` dà `Offline`, e quello già scaricato resta. Il file si scrive prima della riga dell'indice. La pulizia cancella anche i file senza riga.

- [ ] **Step 4: collegare in `AppContainer`.**
  - `val images = ImageStore(File(context.noBackupFilesDir, "immagini"))`.
  - In `onUnlocked`: `images.open(ImageCrypto(ImageCrypto.keyFrom(secrets.dbPassphrase())))`. In `lockAndClose`: `images.close()` dopo `syncJobs.stopAndJoin()`.
  - `fun requestImages()` lancia `ImageSync.run()` in `syncJobs` (fermato dal blocco), fuori dal `syncGate`, dopo ogni giro di sync `Done` e dopo un login riuscito.
  - `resetAll` cancella la cartella `immagini`.

- [ ] **Step 5:** `./gradlew :app:testDebugUnitTest`. Atteso: verde.

- [ ] **Step 6: commit** `feat(immagini): archivio cifrato e scaricamento di foto e icone personalizzate`

---

### Task 5: schermata di login e ordine all'avvio

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/login/LoginScreen.kt`, `ui/login/LoginViewModel.kt`, `app/src/main/kotlin/it/finanze/app/session/LoginGate.kt`, `app/src/main/res/drawable-nodpi/profilo_drago.jpg`
- Modify: `MainActivity.kt`, `ui/shell/ShellState.kt`, `ui/shell/AppShell.kt`
- Test: `LoginViewModelTest.kt`, `LoginGateTest.kt`, `ShellStateTest.kt`

**Interfaces:**
- Consumes: Task 2 (`SessionManager`, `LoginStep`, `LoginFailure`, `SessionStatus`), Task 4 (`requestImages()`).
- Produces:
  - `profilo_drago.jpg`: copia di `C:\Users\mirko\Pictures\leafranger-dragon.jpg`, ridotta a 256 px di lato se si può (per esempio `magick` o PowerShell `System.Drawing`). Altrimenti va copiata così com'è e lo si scrive nel rapporto. Il Task 8 la usa.
  - `object LoginGate { fun mustShow(status: SessionStatus, skippedEpoch: Int?, lockEpoch: Int, atSafePoint: Boolean): Boolean }`: vero se lo stato è `None` o `Expired`, `skippedEpoch != lockEpoch` e `atSafePoint`.
  - `ShellState.atSafePoint: Boolean`: vero se l'overlay è null, `Settings`, `ComingSoon` o `Gallery` (Task 6). Falso con `Amount`, `Edit` e `Conflict`. Fuori dalla shell (prima di `Home`) vale vero.
  - `LoginViewModel(sessions: SessionManager, onLoggedIn: () -> Unit)`: stato `LoginUi(step: LoginUiStep /* CREDENTIALS, CODE */, busy: Boolean, error: String?, recovery: Boolean)`, con `fun submitCredentials(name: String, password: CharArray)`, `fun submitCode(code: String)`, `fun toggleRecovery()`, `fun backToCredentials()`. Il token temporaneo resta privato nel ViewModel.
  - `MainActivity.skippedLoginEpoch: MutableState<Int?>`. "Accedi senza login" e "Esci" (Task 8) lo impostano a `container.lock.lockEpoch.value`.

- [ ] **Step 1: test che falliscono**
  - `LoginGateTest`:
    - `Valid` → falso;
    - `None` con `skippedEpoch == lockEpoch` → falso;
    - `Expired` con un'epoca diversa: falso se `atSafePoint = false`, vero se `true`.
  - `LoginViewModelTest`: ogni errore produce il testo esatto:
    - `WRONG_CREDENTIALS` → "Nome utente o password sbagliati"
    - `WRONG_CODE` → "Codice sbagliato"
    - `CODE_EXPIRED` → "Il codice è scaduto, accedi di nuovo" (e torna a `CREDENTIALS`)
    - `TOO_MANY_ATTEMPTS` → "Troppi tentativi, riprova tra un minuto"
    - `OFFLINE` → "Il login funziona solo da casa"
    - `OTHER_ACCOUNT` → "Questo non è l'account del token API"
    - `NEEDS_UNLOCK` → "Sblocca di nuovo l'app e riprova"
    - `UNKNOWN` → "Login non riuscito"

    Inoltre `NeedsCode` porta al passo `CODE`, `Done` chiama `onLoggedIn` una volta, e `LoginUi.toString()` non contiene mai la password.
  - `ShellStateTest.puntoSicuro`: overlay `Amount` → `atSafePoint == false`, null → `true`.

- [ ] **Step 2: eseguirli e vederli fallire.**

- [ ] **Step 3: implementare la schermata** (spec §5.2):
  - In alto il drago, "Moneta" e "Accedi per vedere foto e icone".
  - Campo nome utente.
  - Campo password con mostra/nascondi: `remember`, **non** `rememberSaveable`, svuotato dopo l'invio.
  - "Accedi" come pulsante primario e "Accedi senza login" come `TextButton`.
  - Passo del codice: 6 cifre con `KeyboardType.NumberPassword`, "Usa un codice di recupero" (11 caratteri) e "Indietro".
  - Stesso tema e stessi componenti di `SetupScreen`, dentro `Safe { }`.

- [ ] **Step 4: collegare `MainActivity.Root()`.**
  - Dopo il ramo di `Setup`: se `LoginGate.mustShow(...)`, mostrare `Safe { Login() }`, altrimenti `Home`.
  - Leggere `container.sessions.status` con `collectAsState`, così il login compare anche con l'app aperta quando lo stato diventa `Expired` e si arriva a un punto sicuro.
  - `atSafePoint` arriva dal `ShellState` dell'activity.
  - Dopo un login riuscito: `container.requestImages()` e ricomposizione.

- [ ] **Step 5:** `./gradlew :app:testDebugUnitTest` e `./gradlew :app:assembleDebug`. Atteso: verde.

- [ ] **Step 6: commit** `feat(login): schermata di accesso con 2FA e accesso senza login`

---

### Task 6: foto nel dettaglio e a schermo intero

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/images/CachedImage.kt`, `ui/images/GalleryScreen.kt`, `ui/images/PictureMissing.kt`
- Modify: `ui/components/PictureThumbs.kt`, `ui/transactions/TransactionsScreen.kt` (dettaglio, "Foto"), `ui/transactions/TransactionsViewModel.kt`, `ui/form/TransactionForm.kt` (gruppo "Foto"), `ui/amount/AmountViewModel.kt` (percorsi delle foto in modifica), `ui/shell/AppShell.kt` (`Overlay.Gallery`, `LocalImageStore`)
- Test: `PictureThumbsTest.kt`, `TransactionsViewModelTest.kt`

**Interfaces:**
- Consumes: Task 3 (`PictureRef`, `CachedImageDao.observePaths`, `photoRetentionDays`), Task 4 (`ImageStore`, `ImageSync.fetchOne`, `ImagePolicy.windowStart`), Task 2 (`SessionStatus`).
- Produces:
  - `val LocalImageStore = staticCompositionLocalOf<ImageStore?> { null }`, fornito da `AppShell`.
  - `@Composable fun rememberCachedImage(path: String, maxPx: Int): ImageBitmap?`:
    - legge e decifra su `Dispatchers.IO`;
    - decodifica con `inSampleSize` fino a `maxPx`;
    - tiene una `LruCache` in memoria per `path+maxPx`, svuotata quando `store.version` cambia per una chiusura;
    - ricarica quando cambia `store.version`.
  - `enum class PictureMissing { NO_SESSION, OFFLINE, OUT_OF_WINDOW }` con i testi `"Accedi per vederla"`, `"Si scarica a casa"` e `"Oltre i N giorni"` (`fun text(days: Int)`). `fun pictureMissing(saved: Boolean, session: SessionStatus, inWindow: Boolean): PictureMissing?`. Precedenza:
    1. salvata → null;
    2. lo stato non è `Valid` → `NO_SESSION`;
    3. fuori dalla finestra → `OUT_OF_WINDOW`;
    4. altrimenti → `OFFLINE`.
  - `data class PictureThumb(val path: String, val missing: PictureMissing?)` e `PictureThumbs(pictures: List<PictureThumb>, retentionDays: Int, onOpen: (Int) -> Unit)`:
    - fino a 4 miniature e poi "+N" (`fotoVisibili` resta);
    - una miniatura salvata mostra l'immagine (54 dp, angoli 12 dp, `ContentScale.Crop`), una mancante il segnaposto di oggi;
    - sotto, il testo della prima `missing`, oppure niente se sono tutte salvate.
  - `Overlay.Gallery(val paths: List<String>, val start: Int)` (classe, come `Edit`).

- [ ] **Step 1: test che falliscono**
  - `PictureThumbsTest.motivoMancante`: le quattro combinazioni della precedenza.
  - `PictureThumbsTest.fotoVisibili`: invariato.
  - `TransactionsViewModelTest.dettaglioConPercorsi`: il dettaglio di una transazione con 2 foto espone 2 `PictureThumb` con i percorsi `pictures/<id>.<ext>`. Con la riga in `cached_images` `missing == null`, senza riga e senza sessione `missing == NO_SESSION`.

- [ ] **Step 2: eseguirli e vederli fallire.**

- [ ] **Step 3: implementare.**
  - Quando si apre un dettaglio con foto mancanti fuori dalla finestra e la sessione è `Valid`, il ViewModel chiama `fetchOne` una volta per foto.
  - Galleria: `HorizontalPager` sulle foto della transazione. Su ogni pagina:
    - `transformable` con zoom da 1× a 5×;
    - doppio tocco che alterna 1× e 2,5×.
  - Chiusura:
    - Back o "Chiudi";
    - con zoom a 1×, trascinando verso il basso oltre 120 dp;
    - con "Animazioni ridotte", dissolvenza senza movimento.
  - Decodifica a schermo intero con `maxPx` = lato lungo dello schermo.
  - Descrizione accessibile: "Foto N di M".

- [ ] **Step 4:** `./gradlew :app:testDebugUnitTest` e `:app:assembleDebug`. Atteso: verde.

- [ ] **Step 5: commit** `feat(foto): miniature vere e galleria con zoom, anche offline`

---

### Task 7: icone personalizzate delle categorie

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/domain/EzbIcons.kt`, `domain/CategoryTree.kt`, `ui/components/CategoryIcon.kt`, e ogni punto che costruisce un `EzbGlyph` da una `CategoryEntity` (`grep -rn "EzbIcons.category" app/src/main/kotlin`, compresa la costruzione di `TxRow`)
- Test: `EzbIconsTest.kt`, `CategoryTreeTest.kt`

**Interfaces:**
- Consumes: Task 3 (`CategoryEntity.iconType`), Task 6 (`rememberCachedImage`, `LocalImageStore`).
- Produces:
  - `EzbGlyph` con un campo nuovo `val customIconId: String? = null`.
  - `EzbIcons.category(iconId: String, iconType: Int = 0): EzbGlyph`: con `iconType == 1` e un id non vuoto restituisce `FALLBACK.copy(customIconId = iconId.trim())`, altrimenti si comporta come oggi.
  - `fun customIconPath(id: String) = "icons/$id.png"` (in `EzbIcons`).
  - `CategoryIcon(glyph, …)`: se `customIconId` c'è e l'immagine è salvata, disegna `Image` alla stessa `size` (`ContentScale.Fit`, senza tinta); altrimenti il glifo di sempre.

- [ ] **Step 1: test che falliscono**
  - `EzbIconsTest.personalizzata`: `category("123456789012", 1).customIconId == "123456789012"` con il codepoint di `FALLBACK`. `category("561", 0).customIconId == null`.
  - `CategoryTreeTest.iconaPersonalizzataEreditata`: una sottocategoria senza icona, sotto un genitore con `iconType = 1`, eredita `customIconId`.

- [ ] **Step 2: eseguirli e vederli fallire.**

- [ ] **Step 3: implementare.** Passare `iconType` in tutti i chiamanti di `EzbIcons.category` e aggiornare il KDoc di `FALLBACK`: le immagini delle icone personalizzate arrivano con la sessione.

- [ ] **Step 4:** `./gradlew :app:testDebugUnitTest` e `:app:assembleDebug`. Atteso: verde.

- [ ] **Step 5: commit** `feat(icone): icone personalizzate delle categorie`

---

### Task 8: Impostazioni "Account web" e intestazione del menu

**Files:**
- Modify: `ui/settings/SettingsScreen.kt`, `ui/settings/SettingsViewModel.kt`, `ui/shell/DrawerMenu.kt`, `ui/shell/AppShell.kt`, `MainActivity.kt` (azioni "Accedi" ed "Esci")
- Test: `SettingsViewModelTest.kt`, `DrawerMenuTest.kt`

**Interfaces:**
- Consumes: Task 2 (`status`, `logout()`), Task 3 (`photoRetentionDays`, `totalBytes`, `deleteKind`, `PROFILE_NICKNAME`), Task 4 (`ImageStore.deleteAll`, `requestImages`), Task 5 (`profilo_drago.jpg`, `skippedLoginEpoch`).
- Produces:
  - `fun accountLine(status: SessionStatus, zone: ZoneId): String`, con tre testi: "Accesso come Mirko · scade il 3 gen" (data `d MMM` in italiano, senza punto), "Non hai fatto l'accesso" oppure "Accesso scaduto".
  - `fun formatBytes(bytes: Long): String`, con `1 MB = 1_048_576` byte: "0 MB" per lo zero, una cifra decimale sotto i 10 MB ("4,2 MB"), interi sopra ("84 MB").
  - `fun profileName(nickname: String?): String`: il nickname, oppure "Moneta" se è vuoto o null.
  - `DrawerMenu(nome: String, statoConnessione: String, …)`.

- [ ] **Step 1: test che falliscono**
  - `SettingsViewModelTest.rigaAccount`: i tre testi esatti. Con `expiresAt` = 3 gennaio 2027 il testo dice "scade il 3 gen".
  - `SettingsViewModelTest.liberaSpazio`: `clearPictures()` chiama `deleteAll("picture")` e cancella le righe `picture` dell'indice, lasciando le icone. Lo spazio torna "0 MB".
  - `SettingsViewModelTest.giorniFoto`: `setRetention(30)` salva la preferenza e lancia `requestImages()`.
  - `SettingsViewModelTest.esci`: `logout()` chiamato e callback `onLoggedOut` chiamato (è quello che imposta `skippedLoginEpoch`).
  - `DrawerMenuTest.nomeProfilo`: `profileName(null) == "Moneta"`, `profileName("") == "Moneta"`, `profileName("Mirko") == "Mirko"`.
  - `DrawerMenuTest.formatBytes`: 0 → "0 MB", 4_404_019 → "4,2 MB", 88_080_384 → "84 MB".

- [ ] **Step 2: eseguirli e vederli fallire.**

- [ ] **Step 3: implementare.**
  - Sezione "Account web", sopra "Sincronizzazione":
    - la riga di stato;
    - "Accedi" oppure "Esci". "Accedi" imposta `skippedLoginEpoch = null`, così compare il login. "Esci" chiede conferma: titolo "Uscire dall'account web?", testo "Le foto già salvate restano.", pulsanti "Esci" e "Annulla";
    - "Tieni le foto per", con le scelte "30 giorni", "60 giorni", "90 giorni", "180 giorni" e "Sempre";
    - "Spazio delle foto: N" con "Libera spazio". La conferma ha titolo "Cancellare le foto salvate?", testo "Si riscaricano alla prossima sincronizzazione da casa." e pulsanti "Cancella" e "Annulla".
  - Intestazione del menu: `profilo_drago.jpg` di 48 dp in un cerchio, poi il nome con `titleMedium` e sotto lo stato di connessione di oggi. Il nome arriva dal metadato `PROFILE_NICKNAME`, poi dal nickname della sessione, altrimenti "Moneta".

- [ ] **Step 4:** `./gradlew :app:testDebugUnitTest` e `:app:assembleDebug`. Atteso: verde.

- [ ] **Step 5: commit** `feat(impostazioni): account web, conservazione delle foto e intestazione con il profilo`

---

### Task 9: documentazione e prova sul telefono

**Files:**
- Modify: `README.md` (tabella delle prove della 3a), `docs/homelab-prerequisiti.md` §3, `ezb-api/src/main/kotlin/it/finanze/ezb/dto/TransactionDto.kt` (KDoc delle foto), `ui/components/PictureThumbs.kt` (KDoc), la spec (§3 con i fatti confermati durante i task)
- Create: `docs/superpowers/handoff/<data>-moneta-dopo-fase3a.md`

- [ ] **Step 1: aggiornare i testi.** Togliere "con un token API le foto non si scaricano" e le note "Visibili nella web UI". Descrivere la sessione accanto al token API.
- [ ] **Step 2: suite completa.** Comandi: `./gradlew :ezb-api:test :app:testDebugUnitTest` e `./gradlew :app:assembleDebug`. Atteso: verde. Lanciare `./gradlew :ezb-api:contractTest` se `EBK_TEST_TOKEN` è presente.
- [ ] **Step 3: lista di prova sul Realme GT 2**, cioè i criteri §9 della spec, da far eseguire all'utente con il debug wireless del README:
  - prima installazione con 2FA;
  - riapertura senza login;
  - "Accedi senza login" e poi blocco;
  - sessione revocata dalla web UI durante una spesa;
  - foto in modalità aereo;
  - limite a 30 giorni;
  - "Libera spazio";
  - un solo token nella pagina Sessioni dopo il rinnovo;
  - nome e drago nel menu.
- [ ] **Step 4: documento di passaggio** con la struttura di `2026-12-03-moneta-dopo-fase2b2.md`: stato, cosa fa la 3a, limiti, minori rinviati, idee future (3b AI, aggiunta delle foto).
- [ ] **Step 5: commit** `docs: chiusura della fase 3a`

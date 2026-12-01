# Finanze — Fase 0: repository, client API e prerequisiti homelab · Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Creare il repository `finanze-android` con un modulo Kotlin puro che parla con ezBookkeeping 2.2.0 (adapter API), coperto da test con server finto e da un test di contratto opzionale contro il server vero, più la checklist di verifica del homelab.

**Architecture:** Progetto Gradle multi-modulo. In fase 0 esiste solo `:ezb-api`, libreria Kotlin/JVM senza dipendenze Android, così i test girano sul laptop. L'app Android (`:app`) arriverà in fase 1 e userà questo modulo. Tutto ciò che conosce JSON, percorsi e quirk di ezBookkeeping vive qui e solo qui.

**Tech Stack:** Kotlin 2.1, JDK 21, Gradle 8 (wrapper), OkHttp 4.12.0, kotlinx.serialization 1.7.3, kotlinx.coroutines 1.9.0, JUnit 5, OkHttp MockWebServer 4.12.0.

**Spec:** `docs/superpowers/specs/2026-12-01-finanze-android-design.md` (§3, §6 Autenticazione, §8, §10, §11, §12 fase 0).

## Global Constraints

- Server di riferimento: ezBookkeeping **2.2.0**; base `/api/v1/`; risposte `{"success":true,"result":...}` o `{"success":false,"errorCode":...,"errorMessage":"..."}`.
- Header su ogni richiesta: `Authorization: Bearer <token>` e `X-Timezone-Name: Europe/Rome`.
- ID a 64 bit **sempre stringhe** nel modello Kotlin; importi `Long` in centesimi (`1234` = 12,34 EUR).
- Host LAN: `finanze.leafhomelab.duckdns.org` risolto sempre a `192.168.1.59` (porta 443). Host tailnet: `finanze.taile13f20.ts.net`.
- Il token non compare mai in log, eccezioni, `toString()`, URL o file versionati.
- Nessun segreto nel repo: `.gitignore` esclude `local.properties`, `*.env`, `.env*`, `secrets/`, `*.token`.
- Commenti, README e documenti in italiano.
- Nessuna modifica a ezBookkeeping, Docker, Traefik o Tailscale in questa fase: le verifiche sul homelab sono di sola lettura.
- Non usare `transactions/add_batch.json` (niente `clientSessionId`, max 10, solo entrate/uscite).

## Review Focus

1. **ID oltre 2^53** (es. `"3827462938471625412"`): devono restare identici dopo parse e serializzazione, mai passare da `Double`/`Long` JSON numerico → test in Task 2.
2. **Risposta HTML invece di JSON** (Traefik 404 quando `Host` è sbagliato, pagina di errore proxy): errore chiaro `EzbException.UnexpectedResponse` con codice HTTP, non crash di parsing → test in Task 3.
3. **`success:false` con HTTP 200 o 4xx**: diventa `EzbException.Api(errorCode, errorMessage)`; HTTP 401 diventa `EzbException.Unauthorized` (base per "token revocato") → test in Task 3.
4. **Token nei log**: l'eventuale logging HTTP oscura `Authorization`; `EzbConfig.toString()` non contiene il token → test in Task 3.
5. **Timeout dopo `add`**: l'adapter non ritenta da solo le scritture (il retry è compito del Sync Engine con lo stesso `clientSessionId`) → test in Task 5.

---

## File Structure

```
finanze-android/
├── .gitignore
├── README.md                              # cos'è, come si builda, regole sui segreti
├── settings.gradle.kts                    # include(":ezb-api")
├── build.gradle.kts
├── gradle/libs.versions.toml              # versioni del Tech Stack
├── docs/
│   ├── superpowers/specs/2026-12-01-finanze-android-design.md
│   ├── superpowers/plans/2026-12-01-finanze-fase0.md
│   └── homelab-prerequisiti.md            # checklist per la sessione homelab (Task 7)
└── ezb-api/
    ├── build.gradle.kts
    └── src/
        ├── main/kotlin/it/finanze/ezb/
        │   ├── EzbConfig.kt               # baseUrl, token, timezone, lanOverride
        │   ├── EzbException.kt            # gerarchia errori
        │   ├── LanDns.kt                  # Dns OkHttp: host LAN → 192.168.1.59
        │   ├── HttpCore.kt                # OkHttp, header, envelope, mapping errori
        │   ├── EzbClient.kt               # metodi pubblici read/write
        │   └── dto/                       # Dto*.kt, uno per entità
        └── test/kotlin/it/finanze/ezb/
            ├── DtoParsingTest.kt
            ├── HttpCoreTest.kt
            ├── LanDnsTest.kt
            ├── EzbClientReadTest.kt
            ├── EzbClientWriteTest.kt
            └── ContractTest.kt            # opzionale, server vero
```

---

### Task 1: Repository e scheletro Gradle

**Files:**
- Create: `.gitignore`, `README.md`, `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, `ezb-api/build.gradle.kts`, `ezb-api/src/test/kotlin/it/finanze/ezb/SmokeTest.kt`
- Copy: design e questo piano in `docs/superpowers/`

**Interfaces:**
- Produces: modulo `:ezb-api` compilabile; comando di test `./gradlew :ezb-api:test`.

- [ ] **Step 1:** Verificare il toolchain. Run: `java -version` → atteso JDK 21. Se manca, fermarsi e chiedere all'utente di installarlo.
- [ ] **Step 2:** `git init`, creare i file sopra. Wrapper Gradle 8.x (`gradle wrapper --gradle-version 8.10.2`, oppure copiarlo da un progetto Android Studio). `.gitignore` con le voci dei Global Constraints più `build/`, `.gradle/`, `.idea/`.
- [ ] **Step 3:** `SmokeTest.kt` con `@Test fun gradleFunziona() { assertEquals(2, 1 + 1) }`.
- [ ] **Step 4:** Run: `./gradlew :ezb-api:test` → atteso `BUILD SUCCESSFUL`.
- [ ] **Step 5:** Commit `chore: scheletro repository e modulo ezb-api`.
- [ ] **Step 6:** **Chiedere conferma all'utente** prima di creare il repo remoto. Solo dopo il sì: `gh repo create finanze-android --private --source . --push`. Verificare con `gh repo view finanze-android --json visibility` → `"PRIVATE"`.

### Task 2: DTO e parsing JSON

**Files:**
- Create: `ezb-api/src/main/kotlin/it/finanze/ezb/dto/{Envelope,TransactionDto,AccountDto,CategoryDto,TagDto,TagGroupDto,TemplateDto,PictureDto}.kt`
- Test: `ezb-api/src/test/kotlin/it/finanze/ezb/DtoParsingTest.kt`

**Interfaces:**
- Produces:
  - `@Serializable data class Envelope<T>(val success: Boolean, val result: T? = null, val errorCode: Int? = null, val errorMessage: String? = null)`
  - `enum class TxType(val code: Int) { MODIFY_BALANCE(1), INCOME(2), EXPENSE(3), TRANSFER(4) }` con serializer numerico.
  - `TransactionDto(id: String, timeSequenceId: String, type: TxType, categoryId: String, time: Long, utcOffset: Int, sourceAccountId: String, destinationAccountId: String?, sourceAmount: Long, destinationAmount: Long?, hideAmount: Boolean, tagIds: List<String>, comment: String, editable: Boolean)` — campi di `TransactionInfoResponse` 2.2.0; oggetti annidati (`category`, `tags`, `pictures`…) ignorati.
  - `TransactionCreateDto(type, categoryId, time, utcOffset, sourceAccountId, destinationAccountId = "0", sourceAmount, destinationAmount, hideAmount = false, tagIds, pictureIds, comment, clientSessionId: String)`; `TransactionModifyDto` = stessi campi senza `clientSessionId` più `id`.
  - `enum class TemplateType(val code: Int) { NORMAL(1), SCHEDULE(2) }`.
  - `AccountCreateDto`: campi di `AccountCreateRequest` v2.2.0, con `balance: String`.
  - `AccountDto`, `CategoryDto`, `TagDto`, `TagGroupDto`, `TemplateDto`, `PictureDto`: campi da `pkg/models/*.go` alla tag v2.2.0 (leggere i file su GitHub; non inventare campi). Per la forma della risposta di `transaction/categories/list.json` leggere `pkg/api/transaction_categories.go` v2.2.0.
  - `val EzbJson: Json` con `ignoreUnknownKeys = true`, `explicitNulls = false`.

- [ ] **Step 1: Test che falliscono** in `DtoParsingTest`:
  - `idEnormeRestaStringa`: parse di una transazione con `"id":"3827462938471625412"` → `dto.id == "3827462938471625412"`; serializzazione di un `TransactionCreateDto` con `sourceAccountId = "3827462938471625412"` contiene `"sourceAccountId":"3827462938471625412"` (con virgolette).
  - `importoInCentesimi`: `"sourceAmount":1234` → `1234L`.
  - `tipoNumerico`: `"type":3` → `TxType.EXPENSE`; serializzazione di `TxType.TRANSFER` → `4`.
  - `envelopeErrore`: `{"success":false,"errorCode":100001,"errorMessage":"x"}` → `success == false`, `errorCode == 100001`.
  - `campiSconosciutiIgnorati`: JSON con `"category":{...},"pictures":[...]` extra → parse senza eccezioni.
  - `createContieneClientSessionId`: serializzazione include `"clientSessionId":"<uuid>"` e `comment` invariato.
- [ ] **Step 2:** Run `./gradlew :ezb-api:test --tests '*DtoParsingTest*'` → FAIL (classi assenti).
- [ ] **Step 3:** Implementare i DTO. Gli ID nel JSON 2.2.0 sono già stringhe (`json:"id,string"`): tipizzarli `String`, mai `Long`.
- [ ] **Step 4:** Run lo stesso comando → PASS.
- [ ] **Step 5:** Commit `feat(ezb-api): DTO e parsing JSON per ezBookkeeping 2.2.0`.

### Task 3: Nucleo HTTP, errori, DNS LAN

**Files:**
- Create: `EzbConfig.kt`, `EzbException.kt`, `LanDns.kt`, `HttpCore.kt`
- Test: `HttpCoreTest.kt`, `LanDnsTest.kt`

**Interfaces:**
- Consumes: `Envelope`, `EzbJson` (Task 2).
- Produces:
  - `class EzbConfig(val baseUrl: HttpUrl, val token: String, val timezone: String = "Europe/Rome", val lanOverride: Pair<String, InetAddress>? = null)`; `toString()` senza token.
  - `object EzbConfigs { fun lan(token: String): EzbConfig; fun tailnet(token: String): EzbConfig }` con gli host dei Global Constraints; `lan` imposta `lanOverride = "finanze.leafhomelab.duckdns.org" to 192.168.1.59`.
  - `sealed class EzbException : Exception` con `Unauthorized`, `Api(errorCode: Int, errorMessage: String, httpStatus: Int)`, `UnexpectedResponse(httpStatus: Int, contentType: String?)`, `Network(cause: IOException)`.
  - `class LanDns(private val host: String, private val address: InetAddress) : Dns` — per `host` restituisce solo `address`, per altri host delega a `Dns.SYSTEM`.
  - `internal class HttpCore(config: EzbConfig, client: OkHttpClient = default)` con `suspend fun <T> get(path: String, query: Map<String,String>, resultSer: KSerializer<T>): T` e `suspend fun <T> postJson(path: String, body: JsonElement, resultSer: KSerializer<T>, retryOnConnectionFailure: Boolean): T` e `suspend fun <T> postMultipart(path: String, field: String, file: ByteArray, fileName: String, mime: String, resultSer: KSerializer<T>): T`.

- [ ] **Step 1: Test che falliscono** con MockWebServer:
  - `aggiungeHeader`: la richiesta registrata ha `Authorization: Bearer tok` e `X-Timezone-Name: Europe/Rome`, path `/api/v1/systems/version.json`.
  - `successFalseDiventaApi`: HTTP 200 + `{"success":false,"errorCode":200004,"errorMessage":"m"}` → `EzbException.Api(200004,"m",200)`.
  - `http401DiventaUnauthorized`: HTTP 401 con qualsiasi corpo → `EzbException.Unauthorized`.
  - `htmlDiventaUnexpected`: HTTP 404, `Content-Type: text/html`, corpo `404 page not found` → `EzbException.UnexpectedResponse(404, "text/html…")`.
  - `ioDiventaNetwork`: `SocketPolicy.DISCONNECT_AT_START` → `EzbException.Network`.
  - `tokenNonNeiLog`: con un logger HTTP catturato in una lista, nessuna riga contiene `tok`; `EzbConfig(...,"tok").toString()` non contiene `tok`.
  - `LanDnsTest.risolveSoloHostLan`: `lookup("finanze.leafhomelab.duckdns.org") == listOf(192.168.1.59)`; `lookup("localhost")` non è `192.168.1.59`.
- [ ] **Step 2:** Run `./gradlew :ezb-api:test --tests '*HttpCoreTest*' --tests '*LanDnsTest*'` → FAIL.
- [ ] **Step 3:** Implementare. Timeout: connect 5 s, read 20 s (OCR/upload foto può richiedere di più: `postMultipart` read 60 s). Logging solo con `HttpLoggingInterceptor.redactHeader("Authorization")` a livello `BASIC`. Le POST di scrittura usano un client con `retryOnConnectionFailure(false)`.
- [ ] **Step 4:** Run → PASS.
- [ ] **Step 5:** Commit `feat(ezb-api): nucleo HTTP, errori tipizzati e DNS LAN`.

### Task 4: Metodi di lettura

**Files:**
- Create: `EzbClient.kt` (parte lettura)
- Test: `EzbClientReadTest.kt`

**Interfaces:**
- Consumes: `HttpCore`, DTO.
- Produces in `class EzbClient(config: EzbConfig)`:
  - `suspend fun serverVersion(): String` — `GET systems/version.json`
  - `suspend fun accounts(): List<AccountDto>` — `GET accounts/list.json`
  - `suspend fun categories(): List<CategoryDto>` — `GET transaction/categories/list.json` (appiattita indipendentemente dalla forma della risposta)
  - `suspend fun tags(): List<TagDto>` — `GET transaction/tags/list.json`
  - `suspend fun tagGroups(): List<TagGroupDto>` — `GET transaction/tags/groups/list.json`
  - `suspend fun templates(type: TemplateType): List<TemplateDto>` — `GET transaction/templates/list.json?template_type=1|2`
  - `suspend fun transactionsBetween(startUnix: Long, endUnix: Long): List<TransactionDto>` — `GET transactions/list/all.json?start_time=…&end_time=…`
  - `suspend fun transaction(id: String): TransactionDto` — `GET transactions/get.json?id=…`

- [ ] **Step 1: Test che falliscono**: per ogni metodo, MockWebServer risponde con una fixture minima e il test verifica path, parametri (`start_time`/`end_time` snake_case, `template_type=2` per `TemplateType.SCHEDULE`) e il risultato parsato. In più `categorieAppiattite`: fixture con sottocategorie → lista contiene sia genitori sia figli.
- [ ] **Step 2:** Run `./gradlew :ezb-api:test --tests '*EzbClientReadTest*'` → FAIL.
- [ ] **Step 3:** Implementare. Verificare nel sorgente v2.2.0 (`pkg/api/*.go`) l'unità di `start_time`/`end_time` (secondi Unix attesi) e annotarla nel KDoc.
- [ ] **Step 4:** Run → PASS.
- [ ] **Step 5:** Commit `feat(ezb-api): metodi di lettura`.

### Task 5: Metodi di scrittura

**Files:**
- Modify: `EzbClient.kt` (parte scrittura)
- Test: `EzbClientWriteTest.kt`

**Interfaces:**
- Produces:
  - `suspend fun addTransaction(req: TransactionCreateDto): TransactionDto` — `POST transactions/add.json`
  - `suspend fun modifyTransaction(req: TransactionModifyDto): TransactionDto` — `POST transactions/modify.json`
  - `suspend fun deleteTransaction(id: String)` — `POST transactions/delete.json` body `{"id":"…"}`
  - `suspend fun addTag(name: String, groupId: String): TagDto` — `POST transaction/tags/add.json` (campi da `TransactionTagCreateRequest` v2.2.0)
  - `suspend fun addAccount(req: AccountCreateDto): AccountDto` — `POST accounts/add.json` (`balance` stringa, come da documento di setup)
  - `suspend fun uploadPicture(bytes: ByteArray, fileName: String, mime: String): PictureDto` — `POST transaction/pictures/upload.json`, multipart campo `picture` (**non documentato**: verificare in `pkg/api/transaction_pictures.go` v2.2.0 nome campo e risposta)

- [ ] **Step 1: Test che falliscono**:
  - `addInviaClientSessionId`: corpo JSON registrato contiene `"clientSessionId":"<uuid del test>"`, ID come stringhe, `sourceAmount` numerico.
  - `addNonRitentaDaSolo`: MockWebServer con `SocketPolicy.NO_RESPONSE` sulla prima risposta → `EzbException.Network` e `server.requestCount == 1`.
  - `deleteInviaIdStringa`: corpo `{"id":"3827462938471625412"}`.
  - `uploadMultipart`: richiesta `multipart/form-data` con parte `name="picture"` e `filename`.
  - `addTagNelGruppo`, `addAccountBalanceStringa`: corpo con i campi attesi.
- [ ] **Step 2:** Run `./gradlew :ezb-api:test --tests '*EzbClientWriteTest*'` → FAIL.
- [ ] **Step 3:** Implementare con `postJson(..., retryOnConnectionFailure = false)`.
- [ ] **Step 4:** Run → PASS.
- [ ] **Step 5:** Commit `feat(ezb-api): metodi di scrittura con clientSessionId`.

### Task 6: Test di contratto contro il server vero

**Files:**
- Create: `ezb-api/src/test/kotlin/it/finanze/ezb/ContractTest.kt`; in `ezb-api/build.gradle.kts` task `contractTest` che include solo il tag `contract`, escluso da `test`.

**Interfaces:**
- Consumes: `EzbClient`, `EzbConfigs`.
- Configurazione solo da variabili d'ambiente, mai da file versionati: `EBK_TEST_TARGET` (`lan` | `tailnet`), `EBK_TEST_TOKEN`, `EBK_TEST_ALLOW_WRITE` (`1` per abilitare il test di scrittura).

- [ ] **Step 1:** Test con `@Tag("contract")`, saltati (`assumeTrue`) se `EBK_TEST_TOKEN` manca:
  - `versione220`: `serverVersion()` inizia con `2.2.0`.
  - `letturaCompleta`: `accounts()` contiene nomi `Cash`, `PostePay`, `PayPal`; `tagGroups()` contiene `Luogo`; `templates(SCHEDULE)` ha almeno 2 elementi; `transactionsBetween(ultimi 60 giorni)` non lancia.
  - `duplicatoStessoClientSessionId` (solo se `EBK_TEST_ALLOW_WRITE=1`): due `addTransaction` con lo stesso `clientSessionId` (uscita 0,01 EUR da Cash, commento `TEST-FINANZE-<uuid>`) → stesso `id`; poi `deleteTransaction(id)` in `finally`. Il risultato (stesso id o due id) va riportato all'utente: dice se `EnableDuplicateSubmissionsCheck` è attivo.
- [ ] **Step 2:** Run senza variabili: `./gradlew :ezb-api:contractTest` → tutti SKIPPED.
- [ ] **Step 3:** **Chiedere all'utente** di eseguire, dal laptop a casa, con un token dedicato ai test generato da lui:

```powershell
$env:EBK_TEST_TARGET='lan'; $env:EBK_TEST_TOKEN='<token>'; ./gradlew :ezb-api:contractTest
```

  Atteso: `versione220` e `letturaCompleta` PASS. Il test di scrittura si esegue solo dopo il Task 7, passo backup verificato, e solo con l'ok esplicito dell'utente.
- [ ] **Step 4:** Commit `test(ezb-api): test di contratto opzionali contro ezBookkeeping 2.2.0`.

### Task 7: Checklist prerequisiti homelab

**Files:**
- Create: `docs/homelab-prerequisiti.md`

Documento per la sessione Claude sul homelab: ogni voce con comando di **sola lettura**, output atteso e dove annotare l'esito. Nessun comando che modifica qualcosa senza la riga "richiede approvazione dell'utente".

- [ ] **Step 1:** Scrivere le voci:
  1. **Backup e ripristino**: copia coerente di `/opt/homelab/appdata/ezbookkeeping/data/ezbookkeeping.db` (`sqlite3 … ".backup '<dest>'"`) in `/opt/homelab/backups/`; ripristino di prova in un container ezBookkeeping 2.2.0 temporaneo, senza reti `proxy`/`finance_tailnet`, su porta locale; verifica con `curl` che `systems/version.json` risponda e che il numero di transazioni coincida. (Crea file e un container temporaneo: richiede approvazione.)
  2. **Controllo duplicati**: chiave di config corrispondente a `EnableDuplicateSubmissionsCheck` e durata della memoria, da `pkg/settings/setting.go` e `pkg/duplicatechecker/` v2.2.0; valore attuale in `compose.yaml` (`grep -i duplicate`); se assente, valore di default.
  3. **Foto**: chiave per `EnableTransactionPictures` e valore attuale.
  4. **Limite IP token**: nome esatto della chiave per `APITokenAllowedRemoteIPs` in `pkg/settings`; IP con cui il sidecar arriva a ezBookkeeping (`docker logs ezbookkeeping` dopo una richiesta dal tailnet). Solo annotare, non applicare.
  5. **Attività aperte** del documento di setup: stato di `.env.save`, `~/.ebk-token`, transazioni di test, saldi iniziali (solo verifica).
- [ ] **Step 2:** Rileggere: nessun valore segreto nel documento, nessun comando distruttivo senza approvazione.
- [ ] **Step 3:** Commit `docs: checklist prerequisiti homelab per la fase 0`; push dopo il Task 1 step 6.

---

## Fine della fase 0

Fatto quando: `./gradlew :ezb-api:test` verde; `contractTest` lettura verde contro il server vero; backup ripristinato con successo; esiti di duplicati, foto e limite IP annotati in `docs/homelab-prerequisiti.md`. Poi: sessione UI/UX dedicata, e piano della fase 1.

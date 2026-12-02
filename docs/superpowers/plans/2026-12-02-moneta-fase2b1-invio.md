# Moneta fase 2b.1 — coda e invio al server · Piano di implementazione

> **Per chi esegue:** SKILL RICHIESTA: superpowers:subagent-driven-development (consigliata) oppure superpowers:executing-plans, un task alla volta. I passi usano le caselle (`- [ ]`).

**Obiettivo:** le spese e i negozi nuovi creati sul telefono arrivano su ezBookkeeping una sola volta, anche dopo timeout, chiusure o blocchi a metà invio.

**Architettura:** una tabella `outbox` (migrazione Room 2→3) riempita da `LocalWriter` nella stessa transazione della spesa. `PushSync` la svuota in ordine (negozi, poi spese). Un `SyncRunner` esegue invio e poi download dentro `SyncJobs`, così il blocco ferma tutto come oggi. Gli esiti ambigui si risolvono con il `clientSessionId` entro 4 minuti, poi con una ricerca sul server. Il pull collega le copie scaricate delle spese ancora in coda.

**Tecnologie:** Kotlin, Room + SQLCipher, coroutine, WorkManager, Jetpack Compose (Material 3), Robolectric + JUnit4.

**Spec:** `docs/superpowers/specs/2026-12-02-moneta-fase2b1-invio-design.md` (vale sopra questo piano). Contesto: `docs/superpowers/specs/2026-12-01-finanze-android-design.md` §7, §8, §13.

## Vincoli globali

- Lingua: testi UI, commenti, KDoc e commit in **italiano**. Commit Conventional Commits chiusi da `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Solo sul branch `feat/moneta-fase2b`: niente merge, niente push.
- Build e test da Git Bash: `./gradlew :ezb-api:test :app:testDebugUnitTest` e `./gradlew :app:assembleDebug` (JDK 17, timeout di 5 minuti per test).
- Test dei ViewModel: `ViewModelTestSupport.kt` (cancelAndJoin → close del DB → resetMain).
- Test con database: `FinanzeDatabase.create(ApplicationProvider.getApplicationContext(), passphrase = null)` con `@RunWith(AndroidJUnit4::class)`, come `PullSyncTest`.
- `rg` non è installato: usare `grep`.
- Mai il token in log, errori o testi.
- Valori fissati dalla spec:
  - ritentativo con lo stesso `clientSessionId` entro **240 s**;
  - ricerca sul server **±60 s**;
  - **3** esiti sconosciuti consecutivi non di rete prima di `needs_review`;
  - nome del negozio nuovo: spazi ai bordi tolti, al massimo **32** caratteri;
  - commento confrontato dopo `trim()` e taglio a **255**.
- **Scelta presa in questo piano** (aggiunta alla spec §6.4 nel Task 10): una spesa appena salvata non parte finché il suo "Annulla" è aperto (`UserPrefs.undoSeconds`). Altrimenti "Annulla" la toglierebbe dal telefono ma non dal server.
  - `PushSync` salta le righe `create_transaction` più giovani di quella durata.
  - La shell chiede un invio quando la conferma si chiude senza "Annulla".

## Attenzione in revisione

Casi implicati dalla spec che nessun criterio di accettazione nomina. Ognuno ha il suo test nel task indicato.

1. "Annulla" toccato mentre l'invio partirebbe: la spesa non deve arrivare sul server. Test `rigaGiovaneNonParte`, Task 4.
2. Negozio scritto con maiuscole o spazi diversi da uno già sul server (" coop" / "Coop"): va collegato, non duplicato. Test `tagCollegatoSenzaMaiuscole`, Task 4.
3. Giroconto confrontato con il server (destinazione null in locale, "0" sul server) e commento lungo o con spazi. Test in `MatchingTest`, Task 3.
4. App bloccata mentre una riga è `processing`: al giro dopo nessun doppione. Test `processingRipresoComeAmbiguo`, Task 5.
5. Apertura e "Sincronizza ora" insieme: i giri non si sovrappongono. Test `dueRichiesteNonSiSovrappongono`, Task 7.

---

### Task 1: Database versione 3 (coda e negozi locali)

**File:**
- Modifica: `app/src/main/kotlin/it/finanze/app/data/local/Entities.kt`, `Daos.kt`, `FinanzeDatabase.kt`
- Crea: `app/schemas/it.finanze.app.data.local.FinanzeDatabase/3.json` (generato da KSP)
- Test: `app/src/test/kotlin/it/finanze/app/MigrationTest.kt`, `DaosTest.kt`

**Interfacce prodotte:**
```kotlin
@Entity(tableName = "outbox", indices = [Index("entityId")])
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val op: String,                      // OutboxOp
    val entityId: String,                // localId della transazione o id "local:<uuid>" del tag
    val status: String,                  // OutboxStatus
    val attempts: Int = 0,
    val ambiguousSince: Long? = null,
    val transientFailures: Int = 0,
    val clientSessionId: String? = null, // solo create_transaction; null = usa entityId
    val lastError: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)
object OutboxOp { const val CREATE_TAG = "create_tag"; const val CREATE_TRANSACTION = "create_transaction" }
object OutboxStatus { const val PENDING = "pending"; const val PROCESSING = "processing"; const val FAILED = "failed"; const val NEEDS_REVIEW = "needs_review" }
const val LOCAL_TAG_PREFIX = "local:"
// TagEntity: nuovo ultimo campo "val pending: Boolean = false"
```

`OutboxDao` (`FinanzeDatabase.outboxDao()`):
- `insert(e): Long`
- `update(e)`
- `delete(id: Long)`
- `byEntity(entityId: String): OutboxEntity?`
- `active(): List<OutboxEntity>`: righe `pending` o `processing`, ordinate per `id`
- `countActive(): Int`
- `observeActiveCount(op: String): Flow<Int>`
- `observeProblems(): Flow<List<OutboxEntity>>`: righe `failed` o `needs_review`

`TagDao`:
- `insertLocal(t: TagEntity)`
- `byId(id): TagEntity?`
- `delete(id)`
- `replaceAll` ora cancella solo le righe con `pending = 0`

`TransactionDao`:
- `byLocalId(localId): TransactionEntity?`
- `save(item)`: `@Update` pubblico
- `deleteByLocalId(localId)`
- `withTag(tagId): List<TransactionEntity>`: voce intera della lista CSV, cioè uguale all'intero campo, all'inizio, in mezzo o in fondo
- `unsentWithoutRemote(): List<TransactionEntity>`: `remoteId IS NULL AND syncStatus = 'pending'`
- `observePendingCount()`: conta `pending` e `processing`

`FinanzeDatabase.MIGRATION_2_3`: versione 3, registrata in tutti e due i rami di `create`.

- [ ] **Passo 1: test che falliscono.**
  - `MigrationTest.da2a3MetteInCodaLePending`. Il DB alla versione 2 contiene la transazione `pending` 'L1' (`localUpdatedAt` 99), la `synced` 'L2' (`remoteId` '77') e il tag '31'. Dopo `runMigrationsAndValidate(DB, 3, true, MIGRATION_1_2, MIGRATION_2_3)`:
    - `SELECT op, entityId, status, createdAt FROM outbox` restituisce solo la riga `('create_transaction','L1','pending',99)`;
    - `SELECT pending FROM tags WHERE id='31'` restituisce 0.
  - `DaosTest.replaceAllTieneITagLocali`: `TagEntity("local:a","Bar Nuovo","5",false,0,pending = true)`, poi `replaceAll(listOf(tag 31), gruppi)`. Restano '31' e 'local:a'.
  - `DaosTest.withTagTrovaSoloLaVoceIntera`: con `tagIds` "1,local:a", "local:ab" e "local:a", `withTag("local:a")` restituisce la prima e la terza.
- [ ] **Passo 2:** `./gradlew :app:testDebugUnitTest --tests "it.finanze.app.MigrationTest" --tests "it.finanze.app.DaosTest"`. Atteso: compilazione fallita o FAIL.
- [ ] **Passo 3: implementazione.**
  - Entità e DAO come sopra.
  - `MIGRATION_2_3`:
    - `ALTER TABLE tags ADD COLUMN pending INTEGER NOT NULL DEFAULT 0`;
    - `CREATE TABLE outbox …` e l'indice, copiati dallo schema 3.json generato;
    - `INSERT INTO outbox (op, entityId, status, attempts, transientFailures, createdAt, updatedAt) SELECT 'create_transaction', localId, 'pending', 0, 0, localUpdatedAt, localUpdatedAt FROM transactions WHERE syncStatus = 'pending' AND remoteId IS NULL`.
- [ ] **Passo 4:** `./gradlew :app:assembleDebug` (genera 3.json), poi il comando del passo 2. Atteso: PASS.
- [ ] **Passo 5:** commit `feat(app): database versione 3 con la coda di invio` (insieme a 3.json).

### Task 2: LocalWriter accoda, scarta e rimette in coda

**File:**
- Modifica: `app/src/main/kotlin/it/finanze/app/data/local/LocalWriter.kt`
- Test: `LocalWriterTest.kt`

**Interfacce:**
- Usa: Task 1.
- Produce:
```kotlin
data class NewPlace(val name: String, val groupId: String)
// NewTransaction: nuovo ultimo campo "val newPlace: NewPlace? = null"
suspend fun save(tx: NewTransaction): String?   // + riga outbox; con newPlace prima il tag local:<id> e la sua riga create_tag
suspend fun undo(localId: String): Boolean      // discard, solo se syncStatus pending
suspend fun discard(localId: String): Boolean   // remoteId null e riga outbox non processing; toglie anche i tag locali rimasti senza uso
suspend fun retry(localId: String): Boolean     // failed -> pending (spesa, sua riga e create_tag failed dei suoi tag locali); azzera ambiguousSince e transientFailures
suspend fun sendAnyway(localId: String): Boolean // needs_review -> pending, clientSessionId = newId(), azzera ambiguità e contatori
```
- Tutto avviene in `db.withTransaction`. Con il database chiuso il risultato è null o false, senza eccezioni.
- Nome del negozio: `name.trim().take(32)`. Id del tag: `LOCAL_TAG_PREFIX + newId()`.

- [ ] **Passo 1: test che falliscono.**
  - `salvaAccoda`: c'è la riga outbox `create_transaction` / 'L1' / `pending`, con `createdAt` 777.
  - `salvaConNegozioNuovo`:
    - `newId` dà in sequenza "T1" e "L1";
    - il tag `local:T1` ha nome "Bar Nuovo" (dall'input "  Bar Nuovo "), gruppo "5" e `pending`;
    - `create_tag` ha un `id` minore di `create_transaction`;
    - i `tagIds` della spesa contengono `local:T1`.
  - `annullaTogliePureNegozioECoda`: dopo `undo` la tabella outbox e i tag locali sono vuoti.
  - `scartaNonTogliNegozioUsatoAncora`: due spese con lo stesso tag locale; dopo `discard` della prima restano il tag e la sua `create_tag`.
  - `nonScartaInInvio`: con la riga `processing`, `discard` restituisce false.
  - `riprovaRimetteInCodaAncheIlNegozio`: spesa e `create_tag` `failed`. Dopo `retry` tutto torna `pending`, e anche il `syncStatus` della spesa.
  - `inviaComunqueCambiaId`: riga `needs_review` con `ambiguousSince` 5. Dopo: `pending`, `clientSessionId` nuovo, `ambiguousSince` null.
  - Da tenere verdi: `annullaNonToccaSynced` e `databaseChiuso`, che ora verifica anche `discard`, `retry` e `sendAnyway` → false.
- [ ] **Passo 2:** `--tests "it.finanze.app.LocalWriterTest"`. Atteso: FAIL.
- [ ] **Passo 3:** implementazione.
- [ ] **Passo 4:** PASS.
- [ ] **Passo 5:** commit `feat(app): le spese salvate entrano nella coda di invio`.

### Task 3: Scrittura sul server, richiesta e confronto

**File:**
- Modifica: `app/src/main/kotlin/it/finanze/app/data/remote/RemoteSource.kt`, `Mappers.kt`
- Crea: `app/src/main/kotlin/it/finanze/app/sync/Matching.kt`
- Test: `MappersTest.kt` e il nuovo `MatchingTest.kt` (JUnit semplice)

**Interfacce prodotte:**
```kotlin
interface RemoteWriter {
    suspend fun addTransaction(req: TransactionCreateDto): TransactionDto
    suspend fun addTag(name: String, groupId: String): TagDto
}
// EzbRemoteSource implementa anche RemoteWriter (delega a EzbClient)
fun TransactionEntity.toCreateDto(clientSessionId: String): TransactionCreateDto
fun TransactionEntity.matches(dto: TransactionDto): Boolean
fun sameTagName(a: String, b: String): Boolean
```
- `toCreateDto`:
  - `destinationAccountId ?: "0"` e `destinationAmount ?: 0`;
  - `tagIds` dal CSV, senza voci vuote;
  - lancia `IllegalStateException` se un tag inizia con `local:`.
- `matches`, vero quando coincidono tutti questi:
  - tipo, `sourceAmount`, `sourceAccountId` e `categoryId`;
  - destinazione, con null uguale a "0";
  - `|time − dto.time| <= 60`;
  - commento, dopo `trim().take(255)` da tutte e due le parti.

  I tag non contano.
- `sameTagName` confronta dopo `trim().lowercase()`.

- [ ] **Passo 1: test che falliscono.**
  - `MappersTest`:
    - `creazioneDaRigaLocale`: `tagIds` "31,5" → `["31","5"]`, destinazione "0" e 0, `clientSessionId` "L1";
    - `creazioneConTagLocaleFallisce`.
  - `MatchingTest`:
    - `stessaSpesaA59Secondi`;
    - `diversaA61Secondi`;
    - `girocontoNullUgualeZero`;
    - `commentoConSpaziUguale`;
    - `commentoLungoTagliatoA255`;
    - `importoDiverso`;
    - `nomiNegozioSenzaMaiuscoleESpazi` (`sameTagName(" coop", "Coop ")`).
- [ ] **Passo 2:** `--tests "it.finanze.app.MappersTest" --tests "it.finanze.app.MatchingTest"`. Atteso: FAIL.
- [ ] **Passo 3:** implementazione.
- [ ] **Passo 4:** PASS.
- [ ] **Passo 5:** commit `feat(app): richiesta di creazione e confronto con il server`.

### Task 4: PushSync, invio, negozi ed esiti

**File:**
- Crea: `app/src/main/kotlin/it/finanze/app/sync/PushSync.kt`
- Crea: `app/src/test/kotlin/it/finanze/app/FakeServer.kt`
- Test: il nuovo `PushSyncTest.kt`
- Modifica: `data/local/MetaKeys.kt`, con `LAST_PUSH_ERROR = "last_push_error"`

**Interfacce:**
- Usa: Task 1–3.
- Produce:
```kotlin
class PushSync(
    db: FinanzeDatabase,
    read: RemoteSource,
    write: RemoteWriter,
    clock: () -> Long,        // secondi Unix
    holdSeconds: () -> Long,  // durata di "Annulla"
) {
    /** Svuota la coda. Done(clock()) anche con righe failed; Offline / TokenInvalid fermano il giro. */
    suspend fun push(): SyncState
    companion object { const val AMBIGUITY_WINDOW = 240L; const val SEARCH_MARGIN = 60L; const val MAX_TRANSIENT = 3 }
}
```
`FakeServer` (solo test) implementa `RemoteSource` e `RemoteWriter`:
- transazioni e tag in memoria, con id progressivi;
- anti-duplicato: `clientSessionId` → transazione, con scadenza a 300 s secondo un `now` modificabile; `restart()` svuota la memoria;
- `var onAdd: (TransactionCreateDto) -> Behaviour` e `var onAddTag`, con `Behaviour` = `Ok`, `SaveThenTimeout`, `Timeout` (non salva) o `Throw(e)`;
- contatori delle chiamate (`addCalls`, `tagCalls`, `listCalls`) e un contatore delle chiamate attive, con il massimo raggiunto.

Comportamento (spec §6.3; l'ambiguità è nel Task 5):
- Una riga passa a `processing` con una scrittura propria, prima della chiamata.
- `create_transaction` più giovane di `holdSeconds()` (`clock() − createdAt < holdSeconds()`): saltata.
- `create_transaction` con un tag `local:` ancora in coda: saltata. Se quel tag è `failed`, la spesa diventa `failed` con `Negozio «<nome>» non accettato: <motivo>`.
- `create_tag`:
  - cerca il nome fra i tag del server (`read.tags()`, nascosti compresi) con `sameTagName`;
  - se lo trova nello stesso gruppo, lo collega;
  - se lo trova in un altro gruppo, la riga diventa `failed` con `Esiste già un'etichetta «<nome>» in un altro gruppo`;
  - se non lo trova, chiama `addTag`;
  - poi, in una sola transazione: inserisce il tag remoto (`pending` falso), toglie quello locale, sostituisce l'id nei `tagIds` di `withTag(localId)` (CSV riordinato) e toglie la riga di coda.
- Successo di `create_transaction`, in una sola transazione:
  - toglie l'eventuale riga `synced` con lo stesso `remoteId`;
  - sulla spesa scrive `remoteId`, `synced` e `baseHash = dto.baseHash()`;
  - toglie la riga di coda.
- Esiti:

| Esito | Effetto |
|---|---|
| `Network` | ambiguo (Task 5); risultato `Offline` |
| `Unauthorized` | riga di nuovo `pending`; risultato `TokenInvalid` |
| `Api` 429 | `pending` senza ambiguità; fine del giro |
| `Api` 5xx o `UnexpectedResponse` | ambiguo, `transientFailures + 1`, scrive `LAST_PUSH_ERROR`; a 3 la riga e la spesa diventano `needs_review`; fine del giro |
| altri `Api` 4xx | riga e spesa `failed`, `lastError = "<errorMessage> (codice <errorCode>)"`, scrive `LAST_PUSH_ERROR`; si passa alla riga dopo |

- `LAST_PUSH_ERROR` si cancella quando un giro finisce senza righe attive e senza errori.

- [ ] **Passo 1: test che falliscono.**
  - `speseOfflineArrivanoUnaVolta`:
    - si salvano due spese con `LocalWriter` su un DB su file temporaneo (`Room.databaseBuilder`, senza cifratura);
    - si chiude e si riapre il DB;
    - `push()` due volte;
    - il server ha 2 transazioni, e quelle locali sono `synced` con `remoteId` e `baseHash`.
  - `negozioPrimaDellaSpesa`: `addTag` arriva prima di `addTransaction`, e la spesa inviata porta l'id remoto.
  - `tagCollegatoSenzaMaiuscole`: il server ha già "Coop" nel gruppo 5 e si salva il negozio nuovo " coop". `tagCalls == 0`, la spesa usa l'id esistente e la riga `local:` è sparita.
  - `tagInAltroGruppo`: tag e spesa `failed`; il `lastError` della spesa inizia con `Negozio «`.
  - `rifiuto4xxPassaAllaRigaDopo`: la prima spesa riceve `Api(…, 400)` e diventa `failed`; la seconda arriva sul server; `LAST_PUSH_ERROR` non è null.
  - `tokenRevocatoFermaTutto`: risultato `TokenInvalid`; righe e spese restano `pending`.
  - `troppiErroriServerDiventanoDaControllare`: tre `push()` con `Api(…, 502)` portano a `needs_review`.
  - `richiesteTroppeNonAmbiguo`: con 429 `ambiguousSince` resta null.
  - `rigaGiovaneNonParte`: con `holdSeconds = 5`, una spesa creata a `now − 2` non parte; con `now + 4` parte.
  - `erroreSiCancellaConCodaPulita`.
- [ ] **Passo 2:** `--tests "it.finanze.app.PushSyncTest"`. Atteso: FAIL.
- [ ] **Passo 3:** implementazione.
- [ ] **Passo 4:** PASS.
- [ ] **Passo 5:** commit `feat(app): invio della coda al server`.

### Task 5: PushSync, esiti sconosciuti

**File:**
- Modifica: `PushSync.kt`
- Test: `PushSyncTest.kt`

**Regole** (spec §6.3, nessuna interfaccia nuova):
- All'inizio di `push()`, ogni riga rimasta `processing` torna `pending` come ambigua: `ambiguousSince = updatedAt` se era vuoto.
- Il primo esito ambiguo imposta `ambiguousSince = clock()`.
- Riga ambigua con `clock() − ambiguousSince <= 240`: si reinvia con `clientSessionId ?: entityId`.
- Oltre i 240 s si cerca su `read.transactionsBetween(time − 60, time + 60)`. Le candidate:
  - devono avere `matches` vero;
  - non devono avere il `remoteId` di una riga locale `synced` con `localUpdatedAt < ambiguousSince`, cioè una riga collegata prima dell'ambiguità. Le copie scaricate dopo restano candidate.
  - **1 candidata:** si collega, nella stessa transazione del successo, che toglie anche la copia scaricata.
  - **0 candidate:** si reinvia con lo stesso id.
  - **Più di una:** riga e spesa `needs_review`, con `lastError` "Potrebbe essere già sul server".

- [ ] **Passo 1: test che falliscono.**
  - `timeoutDopoSalvataggioEntro4Minuti`: `SaveThenTimeout`, poi `now += 100` e `push()`. Il server ha 1 spesa, quella locale è `synced`.
  - `timeoutERiavvioDelServerOltre4Minuti`: `SaveThenTimeout`, `restart()`, `now += 600`, `push()`. Il server ha 1 spesa, collegata.
  - `timeoutSenzaSalvataggioOltre4Minuti`: `Timeout`, `now += 600`, `push()`. Il server ha 1 spesa.
  - `dueCandidateDaControllare`: il server ha due spese uguali e la riga è ambigua da 600 s. Risultato: `needs_review`.
  - `copiaScaricataContaComeCandidata`:
    - `SaveThenTimeout`;
    - si inserisce a mano una riga `synced` con il `remoteId` della spesa salvata e `localUpdatedAt` dopo `ambiguousSince`, come la lascerebbe un pull;
    - `restart()`, `now += 600`, `push()`;
    - risultato: una sola riga locale, con il `localId` originale, e 1 spesa sul server.
  - `processingRipresoComeAmbiguo`: il server salva e il test mette a mano la riga `processing`, come un blocco a metà invio. Poi `restart()`, `now += 600`, `push()`. Il server ha 1 spesa.
  - `inviaComunqueUsaIlNuovoIdNeiRitentativi`: `sendAnyway`, `SaveThenTimeout`, `now += 60`, `push()`. Il server riceve due volte il nuovo id e ha una sola spesa in più.
- [ ] **Passo 2:** FAIL.
- [ ] **Passo 3:** implementazione.
- [ ] **Passo 4:** tutto `PushSyncTest` passa.
- [ ] **Passo 5:** commit `feat(app): nessun doppione dopo un invio senza risposta`.

### Task 6: Il pull collega le spese ancora in coda

**File:**
- Modifica: `app/src/main/kotlin/it/finanze/app/sync/PullSync.kt`, `Daos.kt`
- Test: `PullSyncTest.kt`

**Interfacce:**
- `TransactionDao.upsertFromServer(items, unsent: List<TransactionEntity>)`, chiamato dentro la `withTransaction` del pull con `unsentWithoutRemote()`.
- Per ogni elemento con un `remoteId` sconosciuto, se una riga di `unsent` ha `matches` vero:
  - quella riga si aggiorna con i campi del server, lo stesso `localId`, `synced` e `baseHash`;
  - la sua riga di coda viene tolta.
- Le coppie si fanno in ordine di `time` e poi di `localUpdatedAt`. Ogni riga locale si usa una volta sola.

- [ ] **Passo 1: test che falliscono.**
  - `collegaLaSpesaInCoda`: `LocalWriter.save`, poi il server restituisce la stessa spesa con id "900". Dopo il pull c'è una sola riga, con lo stesso `localId`, `synced` e `remoteId` "900", e la coda è vuota.
  - `dueCaffeUguali`: due spese locali e due sul server, tutte uguali. Si formano due coppie, nessuna riga in più.
  - `nonCollegaSeDiversa`: importo diverso, quindi due righe.
- [ ] **Passo 2:** FAIL.
- [ ] **Passo 3:** implementazione.
- [ ] **Passo 4:** tutto `PullSyncTest` passa.
- [ ] **Passo 5:** commit `feat(app): il download riconosce le spese ancora in coda`.

### Task 7: SyncRunner, avvii e lavoro periodico

**File:**
- Crea: `app/src/main/kotlin/it/finanze/app/sync/SyncRunner.kt`
- Rinomina: `PullWorker.kt` → `SyncWorker.kt`
- Modifica: `AppContainer.kt`, `MainActivity.kt`, `ui/shell/AppShell.kt`
- Test: il nuovo `SyncRunnerTest.kt`

**Interfacce prodotte:**
```kotlin
class SyncRunner(push: PushSync, pull: PullSync, db: FinanzeDatabase, clock: () -> Long) {
    val state: StateFlow<SyncState>
    /** Un giro alla volta (Mutex). Push se ci sono righe attive; poi pull se force o last_pull più vecchio di 300 s. */
    suspend fun run(force: Boolean): SyncState
}
// AppContainer
fun syncRunner(): SyncRunner?            // per l'app; pullSync() resta per tryToken
fun requestSync(force: Boolean = false)  // sostituisce requestPull
```
- `run`:
  - push `TokenInvalid` o `Offline`: si ferma con quello stato;
  - altrimenti segue la regola del pull, e lo stato finale è quello del pull, o `Done` se il pull non era dovuto.
- `SyncWorker` (`NAME = "finanze_sync"`, ogni 6 ore, solo Wi-Fi):
  - chiama `syncRunner()?.run(false)`;
  - `schedule` cancella prima `"finanze_pull"`;
  - `resetAll` cancella `"finanze_sync"`.
- Collegamenti:
  - `AppShell` legge `container.syncRunner()?.state`;
  - "Sincronizza ora" chiama `requestSync(true)`;
  - `holdSeconds = { prefs.undoSeconds.toLong() }`;
  - `lockAndClose` azzera il runner.

- [ ] **Passo 1: test che falliscono** (con `FakeServer`).
  - `primaInvioPoiDownload`: dopo `run(true)` il server ha la spesa e in locale c'è una sola riga `synced`.
  - `tokenRevocatoNienteDownload`: `listCalls == 0`.
  - `soloInvioSeDatiFreschi`: con `last_pull = now − 10` e una spesa in coda, `run(false)` invia senza scaricare.
  - `dueRichiesteNonSiSovrappongono`: due `run` partono insieme e `onAdd` sospende su un `CompletableDeferred`. Il massimo delle chiamate attive in `FakeServer` resta 1.
- [ ] **Passo 2:** FAIL.
- [ ] **Passo 3:** implementazione e collegamenti. `grep -rn "requestPull\|PullWorker" app/src` non deve dare risultati.
- [ ] **Passo 4:** `./gradlew :app:testDebugUnitTest` tutto verde e `./gradlew :app:assembleDebug`.
- [ ] **Passo 5:** commit `feat(app): invio e download nello stesso giro di sincronizzazione`.

### Task 8: Negozio nuovo dal selettore, invio dopo "Annulla"

**File:**
- Modifica: `ui/amount/AmountViewModel.kt`, `ui/amount/AmountScreen.kt` (`RicercaNegozi`), `ui/shell/AppShell.kt` (chiusura della conferma di salvataggio)
- Test: `AmountViewModelTest.kt`

**Interfacce:**
- Usa: `NewPlace` (Task 2) e `requestSync` (Task 7).
- Produce:
  - `fun addPlace(name: String)`;
  - `AmountChoices.placeGroupId: String?` (null se il gruppo Luogo manca);
  - `const val NEW_PLACE_ID = "nuovo"`.
- Comportamento:
  - `addPlace` sceglie il negozio nuovo: `selectedPlaceId = NEW_PLACE_ID` e `placeName` = il nome ripulito, mostrato anche come chip.
  - `selectPlace` su un altro id lo toglie, e così il cambio di tipo.
  - `save()` passa `newPlace = NewPlace(nome, placeGroupId)` e non mette `NEW_PLACE_ID` nei `tagIds`.
  - Nessuna categoria si deduce dal negozio nuovo.
- `RicercaNegozi`:
  - se `testo.trim()` non è vuoto, `placeGroupId != null` e nessun negozio ha `normalizza(nome) == chiave`, la prima riga è **"+ Aggiungi «<testo ripulito>»"** (`Icons.Rounded.Add`); il tocco chiama `addPlace` e chiude il foglio;
  - "Negozi nuovi in arrivo…" e il KDoc "arriverà con la fase 2b" spariscono;
  - senza risultati e senza la riga Aggiungi: "Nessun negozio trovato".
- Shell: quando la conferma di salvataggio si chiude senza "Annulla", chiama `container.requestSync()`.

- [ ] **Passo 1: test che falliscono.**
  - `negozioNuovoSalvatoConLaSpesa`: `addPlace("  Bar Nuovo ")` e `save()`. C'è un tag `local:…` di nome "Bar Nuovo" e la spesa lo usa.
  - `negozioNuovoTagliatoA32`.
  - `altroNegozioTogliIlNuovo`.
  - `senzaGruppoLuogoNienteAggiungi`: `choices.placeGroupId` è null.
- [ ] **Passo 2:** FAIL.
- [ ] **Passo 3:** implementazione.
- [ ] **Passo 4:** tutto `AmountViewModelTest` passa.
- [ ] **Passo 5:** commit `feat(app): negozio nuovo dal selettore dei negozi`.

### Task 9: Errori visibili in Movimenti e Impostazioni

**File:**
- Modifica: `ui/transactions/TransactionsViewModel.kt`, `TransactionsScreen.kt`, `ui/settings/SettingsViewModel.kt`, `SettingsScreen.kt`
- Test: `TxRowTest.kt`, `SettingsViewModelTest.kt`, il nuovo `TransactionsViewModelTest.kt`

**Interfacce:**
- `RowStatus` con `PENDING`, `ERROR`, `REVIEW` e `CONFLICT`; `processing` diventa `PENDING`.
- `TxRow.error: String?`, preso dal `lastError` della riga outbox (`observeProblems`).
- `TransactionsViewModel`:
  - `retry(localId)` e `sendAnyway(localId)`, che poi chiamano `onQueued()`;
  - `delete(localId)`, che ora usa `discard`;
  - `onQueued: () -> Unit` arriva dalla factory: la shell passa `container::requestSync`.
- `SettingsUi`: `pendingPlaces: Int` (`observeActiveCount(CREATE_TAG)`) e `lastPushError: String?` (`MetadataDao.observe(LAST_PUSH_ERROR)`).
- Testi:
  - etichetta sulla riga: "in coda", "errore" o "da controllare";
  - dettaglio `failed`: il motivo, poi **Riprova** ed **Elimina**;
  - dettaglio `needs_review`: "Potrebbe essere già sul server: controlla in Movimenti dopo la prossima sincronizzazione.", poi **Invia comunque** ed **Elimina**;
  - Elimina chiede conferma come oggi ("Eliminare questa spesa?"). Per `needs_review` si aggiunge "Se è già sul server, tornerà con la prossima sincronizzazione.";
  - Impostazioni: "Negozi in coda" solo se più di 0, e "Ultimo errore" solo se c'è.

- [ ] **Passo 1: test che falliscono.**
  - `TxRowTest`: `needs_review` diventa `REVIEW` e `processing` diventa `PENDING`.
  - `TransactionsViewModelTest`:
    - `erroreHaIlMotivo`;
    - `riprovaRimetteInCodaEChiedeInvio`, dove la callback viene chiamata una volta.
  - `SettingsViewModelTest.ultimoErroreENegoziInCoda`.
- [ ] **Passo 2:** FAIL.
- [ ] **Passo 3:** implementazione.
- [ ] **Passo 4:** `./gradlew :ezb-api:test :app:testDebugUnitTest` tutto verde e `./gradlew :app:assembleDebug`.
- [ ] **Passo 5:** commit `feat(app): spese in errore o da controllare con Riprova, Invia comunque ed Elimina`.

### Task 10: Documenti e prova sul telefono

**File:**
- Modifica: `README.md` (la sync ora invia), `docs/superpowers/specs/2026-12-02-moneta-fase2b1-invio-design.md` (§6.4: niente invio finché "Annulla" è aperto)
- Crea: `docs/superpowers/handoff/<data>-moneta-fase2b2-avvio.md`

- [ ] **Passo 1:** aggiornare i documenti.
- [ ] **Passo 2:** `./gradlew :ezb-api:test :app:testDebugUnitTest` e `./gradlew :app:assembleDebug`. Atteso: BUILD SUCCESSFUL.
- [ ] **Passo 3:** chiedere all'utente l'esito del controllo di `duplicate_submissions_interval` sul homelab (`docs/homelab-prerequisiti.md` §2). Se vale 0, portare `AMBIGUITY_WINDOW` a 0 prima di installare.
- [ ] **Passo 4:** installare sul Realme GT 2 (README) e provare con l'utente:
  - spesa offline, poi riapertura a casa: arriva una sola volta;
  - negozio nuovo;
  - "Annulla" subito dopo il salvataggio: niente sul server;
  - categoria cancellata nella web UI: la spesa va in errore, con Riprova ed Elimina;
  - token revocato: compare la striscia "Rinnova" e la coda resta intatta.
- [ ] **Passo 5:** commit `docs: fase 2b.1 conclusa e passaggio per la 2b.2`.

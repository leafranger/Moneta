# Moneta fase 2b.2 — modifiche, cancellazioni e conflitti · Piano di implementazione

> **Per chi esegue:** SKILL RICHIESTA: superpowers:subagent-driven-development (consigliata) oppure superpowers:executing-plans, un task alla volta. I passi usano le caselle (`- [ ]`).

**Obiettivo:** dal telefono si modifica e si cancella qualunque transazione, come nella web UI, senza mai sovrascrivere in silenzio una modifica fatta altrove; i conflitti si vedono e si risolvono con "Tieni questa".

**Architettura:** il database passa alla versione 4: foto, posizione, `editable`, modifica locale in sospeso e copia del server in conflitto. `LocalWriter` applica subito modifiche e cancellazioni alla riga locale e tiene **una sola riga di coda per transazione**. Prima di `modify` o `delete`, `PushSync` rilegge la transazione dal server e confronta l'impronta con `baseHash`. `upsertFromServer` applica la tabella dei conflitti. L'interfaccia usa un **modulo unico** (`TransactionForm`) in tre posti: la pagina Modifica, la correzione di una spesa rifiutata e i Dettagli di "+ Importo". Lo stato del modulo lo tiene `AmountViewModel`, con una modalità modifica.

**Tecnologie:** Kotlin, Room + SQLCipher, kotlinx.serialization, coroutine, Jetpack Compose (Material 3), Robolectric + JUnit4.

**Spec:** `docs/superpowers/specs/2026-12-03-moneta-fase2b2-modifiche-design.md` (vale sopra questo piano). Bozze: `docs/superpowers/specs/2026-12-03-moneta-fase2b2-bozze.html`. Contesto: `2026-12-01-finanze-android-design.md` §8 e §13; `2026-12-02-moneta-fase2b1-invio-design.md`.

## Vincoli globali

- Testi dell'interfaccia, commenti, KDoc e commit in **italiano**. Commit Conventional Commits chiusi da `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Si lavora solo sul branch `feat/moneta-fase2b2`: niente merge, niente push.
- Build e test da Git Bash: `./gradlew :ezb-api:test :app:testDebugUnitTest` e `./gradlew :app:assembleDebug` (JDK 17). Un solo file di test: `./gradlew :app:testDebugUnitTest --tests it.finanze.app.PushSyncTest`.
- I test dei ViewModel usano `ViewModelTestSupport.kt`. I test con il database usano `FinanzeDatabase.create(ApplicationProvider.getApplicationContext(), passphrase = null)` con `@RunWith(AndroidJUnit4::class)`.
- `rg` non è installato: usare `grep`.
- Il token non compare mai in log, errori o testi.
- Test instabili già noti, da non inseguire: `AmountViewModelTest.figliaDiPrincipaleNascostaNonSiSceglie` e `categorieDelTipoGiusto`.
- **Valori fissati dalla spec e dalla 2b.1:**
  - al massimo **10 tag** per transazione;
  - descrizione `Cosa — nota` (`Items.SEPARATORE`), al massimo **255** caratteri;
  - nome di un negozio nuovo al massimo **32** caratteri;
  - fuso predefinito **Europe/Rome**;
  - finestra dell'esito sconosciuto **240 s**, ricerca **±60 s**, **3** esiti sconosciuti consecutivi prima di `needs_review`.
- **Scelta presa in questo piano** (va aggiunta alla spec §3 nel Task 12): le correzioni di saldo (tipo 1, `MODIFY_BALANCE`) in questa fase **non si modificano** dal telefono: Modifica non compare, Elimina sì. Non hanno `TxKind`, e il modulo dovrebbe bloccare tipo, ora e categoria solo per loro. Sono rare (saldi iniziali). Si modificano dalla web UI.

## Attenzione in revisione

Casi che la spec implica e che nessun criterio di accettazione nomina. Ciascuno ha il suo test nel task indicato.

1. **Ritentativo dopo un timeout di `modify` già arrivato al server.** Non deve diventare un conflitto né un errore "nulla da aggiornare". Test `modifyArrivatoSenzaRispostaNonEConflitto`, Task 4.
2. **Transazione della web UI con 2 foto, posizione, due tag Luogo e un tag nascosto, modificata dal telefono.** La richiesta deve contenere tutte le foto, la posizione e i tre tag. Test `modifyRimandaFotoPosizioneETagNonMostrati` (Task 4) e `modificaConservaTagNonMostrati` (Task 8).
3. **Modifica e poi cancellazione offline, prima dell'invio.** Al server arriva solo `delete`. Test `modificaPoiEliminaFaUnaRigaDelete` (Task 3) e `deleteDopoModificaUnaSolaChiamata` (Task 4).
4. **Download mentre una modifica è in coda e il server è invariato.** La modifica locale non viene sovrascritta. Test `modificaInCodaNonSovrascrittaDalPull`, Task 5.
5. **Da uscita a trasferimento nel modulo.** La categoria si svuota se non è del tipo nuovo, e "Salva" resta spento finché manca il conto di arrivo. Test `cambioTipoInModificaChiedeArrivo`, Task 8.

---

### Task 1: ezb-api — foto, posizione, errori "non trovata" e "nulla da aggiornare"

> **Nota (2026-12-04):** `pictureBytes` (e `getBytes` in `HttpCore`) introdotti qui sono stati rimossi: il server non accetta token API su `/pictures`. Vedi Task 11.

**File:**
- Modifica: `ezb-api/src/main/kotlin/it/finanze/ezb/dto/TransactionDto.kt`, `ezb-api/src/main/kotlin/it/finanze/ezb/EzbClient.kt`, `ezb-api/src/main/kotlin/it/finanze/ezb/EzbException.kt`
- Test: `ezb-api/src/test/kotlin/it/finanze/ezb/DtoParsingTest.kt`, `EzbClientReadTest.kt`, `EzbClientWriteTest.kt`

**Interfacce prodotte:**
```kotlin
@Serializable data class GeoLocationDto(val latitude: Double, val longitude: Double)
@Serializable data class PictureInfoDto(val pictureId: String, val originalUrl: String = "")   // nomi da confermare (passo 1)
// TransactionDto: nuovi campi in fondo
val pictures: List<PictureInfoDto> = emptyList(), val geoLocation: GeoLocationDto? = null
// TransactionModifyDto: nuovo campo in fondo
val geoLocation: GeoLocationDto? = null
// EzbException.Api
val isNotFound: Boolean          // transazione inesistente
val isNothingWillBeUpdated: Boolean
// EzbClient
suspend fun transaction(id: String): TransactionDto            // ora con with_pictures=true
suspend fun transactionsBetween(startUnix: Long, endUnix: Long) // con with_pictures=true se il server lo accetta (passo 1)
suspend fun pictureBytes(url: String): ByteArray               // stessa autenticazione delle altre chiamate
```

- [ ] **Passo 1: confermare sul sorgente v2.2.0** (`https://raw.githubusercontent.com/mayswind/ezbookkeeping/v2.2.0/...`; leggere i file a pezzi: la lettura del brainstorming si è fermata a metà dei file grandi). Scrivere i risultati in un commento KDoc sopra `PictureInfoDto` e in `docs/homelab-prerequisiti.md` §2, e usarli nei passi successivi:
  - `pkg/models/transaction_picture_info.go`: i campi di `TransactionPictureInfoBasicResponse`.
  - `pkg/errs/`: i codici numerici di `ErrTransactionNotFound` e `ErrNothingWillBeUpdated`.
  - `pkg/api/transactions.go`: se `TransactionListAllHandler` accetta `with_pictures`. **Se non lo accetta, le foto escono dall'impronta** (Task 2: `canonicalHash` senza foto), altrimenti un download senza foto darebbe falsi conflitti. Si conservano comunque.
  - `pkg/services/transactions.go`, `ModifyTransaction`: cosa succede alla posizione omessa.
  - `pkg/api/transaction_pictures.go` e `cmd/webserver.go`: la rotta che restituisce i byte di una foto, e se vuole il token nell'intestazione come le API.
- [ ] **Passo 2: test che falliscono.**
  - `DtoParsingTest.transazioneConFotoEPosizione`: un JSON con `pictures` (2 voci) e `geoLocation` produce `pictures.size == 2` e `geoLocation == GeoLocationDto(45.46, 9.19)`. Un JSON senza i due campi produce `emptyList()` e `null`.
  - `EzbClientReadTest.getChiedeLeFoto`: la richiesta di `transaction("7")` ha il parametro `with_pictures=true`.
  - `EzbClientWriteTest.modifyMandaLaPosizione`: il corpo di `modifyTransaction` con `geoLocation` contiene `"geoLocation":{"latitude":45.46,"longitude":9.19}`. Con `null` il campo manca.
  - `EzbClientWriteTest.erroriRiconosciuti`: una risposta d'errore con il codice di "non trovata" dà `isNotFound`; quella di "nulla da aggiornare" dà `isNothingWillBeUpdated`.
- [ ] **Passo 3: eseguire** `./gradlew :ezb-api:test`. Atteso: falliscono i 4 test nuovi.
- [ ] **Passo 4: implementare** le interfacce sopra. `pictureBytes` passa dal client HTTP già autenticato e accetta solo URL dello stesso host.
- [ ] **Passo 5: eseguire** `./gradlew :ezb-api:test`. Atteso: PASS.
- [ ] **Passo 6: commit** `feat(ezb-api): foto, posizione ed errori di modifica`.

### Task 2: database versione 4 e impronta

**File:**
- Modifica: `app/src/main/kotlin/it/finanze/app/data/local/Entities.kt`, `FinanzeDatabase.kt`, `app/src/main/kotlin/it/finanze/app/data/remote/Mappers.kt`
- Crea: `app/schemas/it.finanze.app.data.local.FinanzeDatabase/4.json` (generato da KSP)
- Test: `MigrationTest.kt`, `MappersTest.kt`

**Interfacce prodotte:**
```kotlin
// TransactionEntity: nuovi campi in fondo, tutti con valore predefinito
val pictures: String = "[]",          // JSON di List<PictureInfoDto>, dal server, mai cambiato dal telefono
val geoLatitude: Double? = null, val geoLongitude: Double? = null,
val editable: Boolean = true,         // dal server
val localChange: String? = null,      // LocalChange.MODIFY / DELETE: modifica del telefono non ancora confermata
val serverSnapshot: String? = null,   // JSON di TransactionDto visto al conflitto
val serverDeleted: Boolean = false,   // conflitto: il server l'ha cancellata
object LocalChange { const val MODIFY = "modify"; const val DELETE = "delete" }
// OutboxOp: + MODIFY_TRANSACTION = "modify_transaction", DELETE_TRANSACTION = "delete_transaction"
// OutboxStatus: + CONFLICT = "conflict"
// Mappers.kt
fun TransactionDto.toEntity(localId: String, now: Long): TransactionEntity   // + foto, posizione, editable
fun TransactionDto.baseHash(): String                  // = canonicalHash dei campi del DTO
fun TransactionEntity.contentHash(): String            // = canonicalHash degli stessi campi della riga
fun TransactionEntity.toModifyDto(): TransactionModifyDto   // tag, foto (pictureId) e posizione conservati
fun TransactionEntity.picturesList(): List<PictureInfoDto>
fun TransactionEntity.applyServer(dto: TransactionDto): TransactionEntity   // dati del server, localId e localUpdatedAt invariati
```
`FinanzeDatabase.MIGRATION_3_4` aggiunge le 7 colonne con gli stessi valori predefiniti. È registrata in tutti e due i rami di `create`; `version = 4`.

L'impronta copre: tipo, categoria, ora, fuso, conti, importi (destinazione nulla = "0" e 0), nascondi importo, tag ordinati, descrizione, id delle foto ordinati (salvo il passo 1 del Task 1) e posizione. Cambiando la formula, le impronte salvate prima non coincidono più. Va bene così: una riga senza modifiche locali accetta il server (Task 5).

- [ ] **Passo 1: test che falliscono.**
  - `MigrationTest.da3a4ConservaLeTransazioni`: una riga della versione 3 resta uguale, e dopo la migrazione ha `pictures == "[]"`, `editable == true`, `localChange == null`.
  - `MappersTest.stessaImprontaPerDtoERiga`: per un DTO con 2 foto, posizione e tag `["9","3"]`, `dto.toEntity("l", 0).contentHash() == dto.baseHash()`.
  - `MappersTest.improntaCambiaConFotoEPosizione`: togliere una foto o spostare la posizione cambia `baseHash()`. Cambiare l'ordine dei tag non la cambia.
  - `MappersTest.modifyDtoConservaTutto`: `toModifyDto()` di quella riga ha `id == remoteId`, gli stessi `tagIds`, `pictureIds` con i 2 id, `geoLocation` non nulla, `destinationAccountId == "0"` per un'uscita.
- [ ] **Passo 2: eseguire** `./gradlew :app:testDebugUnitTest --tests it.finanze.app.MigrationTest --tests it.finanze.app.MappersTest`. Atteso: FAIL.
- [ ] **Passo 3: implementare** le interfacce sopra. `canonicalHash` è privata, usata da `baseHash` e `contentHash`.
- [ ] **Passo 4: eseguire** di nuovo. Atteso: PASS. Poi tutta la suite: PASS.
- [ ] **Passo 5: commit** `feat(data): database 4 con foto, posizione e modifiche locali`.

### Task 3: `LocalWriter` — modificare, cancellare, tornare indietro

**File:**
- Modifica: `app/src/main/kotlin/it/finanze/app/data/local/LocalWriter.kt`, `Daos.kt`
- Test: `LocalWriterTest.kt`

**Interfacce:**
- Consuma: Task 2.
- Produce:
```kotlin
data class TransactionEdit(
    val type: Int, val categoryId: String, val sourceAccountId: String, val destinationAccountId: String?,
    val sourceAmount: Long, val destinationAmount: Long?, val time: Long, val utcOffset: Int,
    val tagIds: List<String>, val comment: String, val hideAmount: Boolean, val newPlace: NewPlace? = null,
)
enum class EditResult { OK, NOT_FOUND, CLOSED, SENDING, OUTCOME_UNKNOWN, IN_CONFLICT, NOT_EDITABLE }
suspend fun LocalWriter.modify(localId: String, edit: TransactionEdit): EditResult
suspend fun LocalWriter.delete(localId: String): EditResult
suspend fun LocalWriter.revertChange(localId: String): Boolean     // "Annulla la modifica" / "Annulla l'eliminazione"
suspend fun LocalWriter.retry(localId: String): Boolean            // ora vale per ogni riga di coda failed
// TransactionDao
@Query observeVisible(limit): Flow<List<TransactionEntity>>   // esclude localChange = 'delete' salvo le righe con coda failed
// observeExpenseSum e le altre somme escludono localChange = 'delete'
```

Regole (spec §6.1–§6.2), in una transazione del database:
- `modify`:
  - `CLOSED` se il database è chiuso; `NOT_FOUND` se la riga non c'è.
  - `NOT_EDITABLE` se `editable` è falso o il tipo è 1.
  - `SENDING` se la riga di coda è `processing`.
  - `OUTCOME_UNKNOWN` se è una `create_transaction` con `ambiguousSince` impostato o in `needs_review`.
  - `IN_CONFLICT` se `syncStatus` è `conflict`.
  - Altrimenti scrive i campi; tiene foto, posizione e `editable`; `localUpdatedAt = clock()`.
  - Senza `remoteId`: la riga `create` resta. Se era `failed`, si rimette in coda come `retry`.
  - Con `remoteId`: `localChange = MODIFY`, `syncStatus = pending`. Una riga `modify` esistente torna `pending` (con i contatori azzerati se era `failed`); se non c'è, si crea.
  - Un `newPlace` crea il tag `local:` e la sua `create_tag` come in `save`.
- `delete`:
  - Stesse prime quattro uscite.
  - Senza `remoteId`: come `discard`.
  - Con `remoteId`: `localChange = DELETE`, `syncStatus = pending`. La riga `modify` esistente diventa `delete_transaction`, altrimenti se ne crea una.
  - Su una riga in `conflict` dà `IN_CONFLICT`.
- `revertChange`: solo righe con `localChange` e coda non `processing`. Toglie la riga di coda, `localChange = null`, `baseHash = null`, `syncStatus = synced`. Il download successivo prende la versione del server (Task 5).

- [ ] **Passo 1: test che falliscono** (`LocalWriterTest`):
  - `modificaSyncedCreaUnaRigaModify`
  - `dueModificheUnaSolaRiga`: due `modify` danno una sola riga `modify_transaction` `pending`, con la riga locale alla seconda versione.
  - `modificaPoiEliminaFaUnaRigaDelete`: una sola riga, con `op == delete_transaction`; `localChange == DELETE`.
  - `modificaDiUnaCreateInCodaNonAggiungeRighe`
  - `modificaDiUnaFailedLaRimetteInCoda`
  - `modificaBloccataConEsitoSconosciuto`: `OUTCOME_UNKNOWN`, nessun cambiamento.
  - `modificaBloccataInInvio`: `SENDING`.
  - `correzioneDiSaldoNonModificabile`: tipo 1 dà `NOT_EDITABLE`.
  - `eliminaSenzaRemoteIdComeDiscard`
  - `annullaLaModificaTornaAlServer`: dopo `revertChange`, nessuna riga di coda, `baseHash == null`, `localChange == null`.
  - `eliminataNascostaDaMovimentiEDaiTotali`: con `observeVisible` e `observeExpenseSum`; con la coda `failed` torna visibile.
- [ ] **Passo 2: eseguire** `--tests it.finanze.app.LocalWriterTest`. Atteso: FAIL.
- [ ] **Passo 3: implementare.** `TransactionsViewModel` passa da `observeRecent` a `observeVisible`.
- [ ] **Passo 4: eseguire** `LocalWriterTest` e poi tutta la suite. Atteso: PASS.
- [ ] **Passo 5: commit** `feat(data): modifiche e cancellazioni locali con una riga di coda per transazione`.

### Task 4: `PushSync` — `modify` e `delete` con il controllo prima dell'invio

**File:**
- Modifica: `app/src/main/kotlin/it/finanze/app/data/remote/RemoteSource.kt`, `app/src/main/kotlin/it/finanze/app/sync/PushSync.kt`
- Test: `app/src/test/kotlin/it/finanze/app/FakeServer.kt`, `PushSyncTest.kt`

**Interfacce:**
- Consuma: Task 1–3.
- Produce:
```kotlin
// RemoteSource
suspend fun transaction(id: String): TransactionDto?   // null se il server risponde isNotFound
// RemoteWriter
suspend fun modifyTransaction(req: TransactionModifyDto): TransactionDto
suspend fun deleteTransaction(id: String)
// FakeServer (test)
var onModify / onDelete / onGet: suspend (...) -> Behaviour; modifyCalls, deleteCalls, getCalls
fun editOnServer(id: String, change: (TransactionDto) -> TransactionDto)   // come la web UI
fun deleteOnServer(id: String)
// modify senza cambiamenti lancia EzbException.Api con il codice "nulla da aggiornare"
```

Algoritmo (spec §6.3) per le righe `modify_transaction` e `delete_transaction`, dopo `markProcessing`:
1. `server = read.transaction(remoteId)`.
2. **Server senza la transazione:**
   - `delete` → riga locale tolta, coda tolta.
   - `modify` → conflitto con `serverDeleted = true`.
3. **`server.baseHash() == tx.contentHash()`** (la modifica è già arrivata, oppure un `delete` ripreso):
   - `modify` → `baseHash` dal server, `synced`, `localChange = null`, coda tolta.
   - `delete` → si chiama comunque `deleteTransaction`.
4. **`baseHash != null` e `server.baseHash() != baseHash`** → conflitto: riga di coda `conflict`, `syncStatus = conflict`, `serverSnapshot` = JSON del server. Non conta come errore della striscia "ultimo errore".
5. **Altrimenti** `modifyTransaction(tx.toModifyDto())` o `deleteTransaction(remoteId)`:
   - `isNothingWillBeUpdated` = successo, come al punto 3.
   - Il resto della tabella degli esiti (`outcome`) vale com'è. Rete o 5xx → `pending`, si ritenta al giro dopo (`ambiguousSince` non serve: il punto 3 riconosce l'arrivo).

Altre regole:
- `drain` ordina le righe: `create_tag`, poi `create_transaction`, poi le altre, e dentro ciascun gruppo per `id`.
- `save()` allinea lo stato della spesa anche per le due operazioni nuove.

- [ ] **Passo 1: test che falliscono** (`PushSyncTest`):
  - `modifyInviaLaVersioneLocale`: il server ha i nuovi valori, la riga è `synced` con `baseHash == server.baseHash()` e senza coda.
  - `modificaNellaWebUiDiventaConflitto`: dopo `editOnServer`, `modifyCalls == 0`, `syncStatus == conflict` e `serverSnapshot` con l'importo del server.
  - `modifyDiUnaCancellataSulServerEConflitto`: `serverDeleted == true`.
  - `deleteToglieDalServerEDalTelefono`
  - `deleteDiUnaGiaCancellataESuccesso`
  - `deleteDopoModificaUnaSolaChiamata`: `deleteCalls == 1`, `modifyCalls == 0`.
  - `modifyArrivatoSenzaRispostaNonEConflitto`: `onModify = SaveThenTimeout`, poi un secondo giro: `synced`, nessun conflitto, `modifyCalls == 1`.
  - `nullaDaAggiornareESuccesso`
  - `modifyRimandaFotoPosizioneETagNonMostrati`: la richiesta ricevuta dal server finto ha 2 `pictureIds`, la posizione e i tag `["31","32","40"]` (due Luogo e uno nascosto).
  - `modifyRifiutatoEFailed`: `Api` 400 → `failed` con il messaggio.
  - `createPrimaDelleModify`: una `modify` inserita prima di una `create` parte dopo.
- [ ] **Passo 2: eseguire** `--tests it.finanze.app.PushSyncTest`. Atteso: FAIL sui test nuovi.
- [ ] **Passo 3: implementare** `FakeServer`, `RemoteSource`/`RemoteWriter` (anche `EzbRemoteSource`) e `PushSync`.
- [ ] **Passo 4: eseguire** `PushSyncTest` e poi tutta la suite. Atteso: PASS, compresi i test della 2b.1.
- [ ] **Passo 5: commit** `feat(sync): invio di modifiche e cancellazioni con controllo dei conflitti`.

### Task 5: download con i conflitti

**File:**
- Modifica: `app/src/main/kotlin/it/finanze/app/data/local/Daos.kt` (`upsertFromServer`, query delle sparite), `app/src/main/kotlin/it/finanze/app/sync/PullSync.kt`
- Test: `PullSyncTest.kt`, `DaosTest.kt`

**Interfacce:**
- Consuma: Task 2–3.
- Produce: `TransactionDao.upsertFromServer(items, unsent)`, stessa firma, nuove regole:

| Riga locale | Server rispetto a `baseHash` | Esito |
| --- | --- | --- |
| `synced`, `baseHash` nullo o diverso | — | `applyServer` |
| `synced`, uguale | — | niente |
| `localChange` presente, coda non `failed` | uguale | niente |
| `localChange` presente | diverso | `conflict`, `serverSnapshot`; la coda va in `conflict` |
| `conflict` | — | si aggiorna solo `serverSnapshot` (e `serverDeleted = false`) |
| copia di una spesa ancora da inviare (`unsent`) | — | come oggi, e in più `baseHash = server.baseHash()` |

Sparite dal server nella finestra letta (in `PullSync.doPull`):
- `synced` → tolte (come oggi);
- `localChange = DELETE` → tolte, con la loro coda;
- `localChange = MODIFY` o `conflict` → conflitto con `serverDeleted = true`.

- [ ] **Passo 1: test che falliscono.**
  - `DaosTest.modificaInCodaNonSovrascrittaDalPull`
  - `DaosTest.modificataQuiELaEConflitto`
  - `DaosTest.baseHashNulloPrendeIlServer`: vale dopo `revertChange`.
  - `DaosTest.collegaLaSpesaInCodaImpostaBaseHash`
  - `PullSyncTest.cancellataSulServerEModificataQuiEConflitto`
  - `PullSyncTest.cancellataQuiESulServerSparisce`
  - `PullSyncTest.conflittoAggiornaSoloLaCopiaDelServer`
- [ ] **Passo 2: eseguire** `--tests it.finanze.app.DaosTest --tests it.finanze.app.PullSyncTest`. Atteso: FAIL.
- [ ] **Passo 3: implementare.**
- [ ] **Passo 4: eseguire** di nuovo e poi tutta la suite. Atteso: PASS.
- [ ] **Passo 5: commit** `feat(sync): il download riconosce i conflitti`.

### Task 6: risolvere un conflitto

**File:**
- Modifica: `LocalWriter.kt`
- Test: `LocalWriterTest.kt`, più un test di giro completo in `PushSyncTest.kt`

**Interfacce:**
- Consuma: Task 2–5.
- Produce:
```kotlin
suspend fun LocalWriter.keepLocal(localId: String): Boolean
suspend fun LocalWriter.keepServer(localId: String): Boolean
fun TransactionEntity.serverVersion(): TransactionDto?   // serverSnapshot letto; null se serverDeleted
```
- `keepLocal`:
  - Server con la transazione: `baseHash = serverVersion().baseHash()`, coda `pending` con la sua operazione, `syncStatus = pending`, `serverSnapshot = null`.
  - `serverDeleted` ("Ripristina dal telefono"): `remoteId = null`, `localChange = null`; la coda diventa `create_transaction` `pending` con un nuovo `clientSessionId`, `ambiguousSince = null` e `attempts = 0`. Se la modifica locale era una cancellazione, la riga si toglie e basta.
- `keepServer`:
  - Server con la transazione: `applyServer(serverVersion())`, `synced`, coda tolta, `localChange = null`.
  - `serverDeleted` ("Cancella anche qui"): riga e coda tolte.

- [ ] **Passo 1: test che falliscono.**
  - `LocalWriterTest`: `tieniIlTelefonoRimetteInCoda`, `tieniIlServerPrendeLaSuaVersione`, `ripristinaDalTelefonoRicrea`, `cancellaAncheQui`.
  - `PushSyncTest.conflittoRisoltoTenendoIlTelefonoArrivaSulServer`: dopo `keepLocal`, `push()` porta i valori del telefono sul server finto.
- [ ] **Passo 2: eseguire** i due file. Atteso: FAIL.
- [ ] **Passo 3: implementare.**
- [ ] **Passo 4: eseguire** di nuovo e poi tutta la suite. Atteso: PASS.
- [ ] **Passo 5: commit** `feat(data): scelta della versione in un conflitto`.

### Task 7: Movimenti — elenco e dettaglio (bozze 1–3)

**File:**
- Modifica: `app/src/main/kotlin/it/finanze/app/domain/DayGroups.kt`, `app/src/main/kotlin/it/finanze/app/ui/transactions/TransactionsViewModel.kt`, `TransactionsScreen.kt`
- Test: `TxRowTest.kt`, `DayGroupsTest.kt`, `TransactionsViewModelTest.kt`

**Interfacce:**
- Consuma: Task 3 (`observeVisible`, `delete`, `revertChange`, `retry`) e Task 6.
- Produce:
```kotlin
// TxRow: icon: IconKey sostituita da
val categoryIcon: IconKey2?, val categoryColor: Long?,   // dal CategoryNode della categoria (figlie ereditano); trasferimento: icona EXCHANGE, colore del tipo
val timeText: String,                                    // "20:14"
val canEdit: Boolean, val canDelete: Boolean, val pendingChange: String?   // LocalChange della riga
// DayGroup: + val totalText: String   // entrate − uscite del giorno, trasferimenti esclusi, con segno ("−31,30 €", "+1.850,00 €")
data class TxDetail(
    val row: TxRow, val categoryPath: String?, val place: String?, val account: String, val destination: String?,
    val destinationAmountText: String?, val whenText: String, val tags: List<String>, val note: String?,
    val pictures: List<PictureInfoDto>,
)
fun TransactionsViewModel.detail(localId: String): StateFlow<TxDetail?>
internal fun buildTxDetail(t: TransactionEntity, refs: DetailRefs): TxDetail   // usata anche dal Task 10
data class DetailRefs(val categories: List<CategoryEntity>, val accounts: List<AccountEntity>, val tags: List<TagEntity>, val groups: List<TagGroupEntity>)
fun TransactionsViewModel.delete(localId: String)          // ora LocalWriter.delete, poi onQueued()
fun TransactionsViewModel.revert(localId: String)          // revertChange, poi onQueued()
```
- Riga dell'elenco:
  - titolo: "Cosa" o la categoria;
  - sottotitolo: `negozio · conto`, oppure solo il conto; trasferimenti `Da → A`;
  - icona `CategoryIcon` senza cerchio, 24 dp, come in `CategoryPicker`;
  - a destra l'importo nel colore del tipo e, sotto, l'ora o lo stato ("in coda", "errore", "da controllare", "conflitto").
- `canEdit`: `editable`, tipo diverso da 1, nessun invio in corso, esito noto, nessun conflitto. `canDelete`: `editable` e nessun invio in corso.
- Dettaglio (`DetailSheet`):
  - in testa icona, titolo, tipo e importo;
  - una riga `icona + etichetta + valore` per ogni dato presente: Categoria (`Principale › Figlia`), Negozio, Conto o `Da → A` con l'importo di arrivo se diverso, Quando, Tag (chip, senza il negozio), Nota (`Items`: il testo dopo il separatore), Foto (riga lasciata al Task 11);
  - in fondo **Elimina** (`containerColor` = rosso dell'uscita `TxKind.EXPENSE.colors().fill`) e **Modifica** (primario), ciascuno solo se consentito;
  - per gli stati: errore di una `create` → "Riprova" (come oggi); errore di una `modify` → "Riprova" e "Annulla la modifica"; errore di una `delete` → "Riprova" e "Annulla l'eliminazione"; da controllare → "Invia comunque" e la spiegazione "Non sappiamo ancora se è arrivata: si potrà modificare dopo il controllo."; conflitto → "Risolvi" (`onResolve`, Task 10).
- Conferma: titolo `Eliminare «<titolo>»?`; testo `<importo> · <quando>.`, più ` Verrà cancellata anche dal server.` se c'è `remoteId`; pulsanti "Annulla" ed "Elimina" (rosso).
- `TransactionsScreen` riceve `onEdit: (localId) -> Unit` e `onResolve: (localId) -> Unit` (li collega il Task 9).

- [ ] **Passo 1: test che falliscono.**
  - `TxRowTest.iconaEColoreDellaCategoria`: una figlia senza icona eredita icona e colore della principale.
  - `TxRowTest.sottotitoloNegozioEConto`
  - `TxRowTest.permessi`: `canEdit` falso per tipo 1, `editable = false`, `needs_review` e `conflict`.
  - `DayGroupsTest.totaleDelGiorno`: uscita 9,50, uscita 21,80 e trasferimento 50 danno `"−31,30 €"`.
  - `TransactionsViewModelTest.dettaglioCompleto`: `TxDetail` con `categoryPath == "Ristorante › Pizzeria"`, i tag senza il negozio e la nota.
  - `TransactionsViewModelTest.eliminaSincronizzataMetteInCoda`
- [ ] **Passo 2: eseguire** i tre file. Atteso: FAIL.
- [ ] **Passo 3: implementare** il modello e la UI (bozze 1–3 in `2026-12-03-moneta-fase2b2-bozze.html`).
- [ ] **Passo 4: eseguire** i test, poi tutta la suite e `./gradlew :app:assembleDebug`. Atteso: PASS e build riuscita.
- [ ] **Passo 5: commit** `feat(movimenti): icone delle categorie, righe e dettaglio rivisti, eliminazione con conferma`.

### Task 8: modello del modulo — `AmountViewModel` in modalità modifica

**File:**
- Modifica: `app/src/main/kotlin/it/finanze/app/ui/amount/AmountViewModel.kt`, `app/src/main/kotlin/it/finanze/app/domain/Items.kt`, `app/src/main/kotlin/it/finanze/app/prefs/UserPrefs.kt`
- Test: `AmountViewModelTest.kt`, `ItemsTest.kt`, `UserPrefsTest.kt`

**Interfacce:**
- Consuma: Task 3 (`TransactionEdit`, `modify`, `EditResult`).
- Produce:
```kotlin
fun Items.noteOf(comment: String): String     // testo dopo " — ", "" se manca
var UserPrefs.showTimeZone: Boolean          // predefinito false, chiave "show_time_zone"
data class TagSection(val groupId: String, val name: String, val tags: List<Option>)   // "Altri tag" per i tag senza gruppo
// AmountChoices: + val tagSections: List<TagSection>, + val destinationCurrencyDiffers: Boolean
// AmountUi: + val editing: Boolean, val selectedTags: Set<String>, val hideAmount: Boolean,
//            val destinationInput: AmountInput?, val utcOffset: Int?, val dirty: Boolean, val tagLimitReached: Boolean
// AmountViewModel: nuovo parametro editLocalId: String? = null (factory: stesso nome)
fun AmountViewModel.toggleTag(id: String)
fun AmountViewModel.setHideAmount(v: Boolean)
fun AmountViewModel.destinationKey(c: Char); fun AmountViewModel.destinationBackspace()
fun AmountViewModel.setUtcOffset(minutes: Int)
suspend fun AmountViewModel.saveEdit(): EditResult?   // null se canSave è falso o il salvataggio è già partito
```

Regole:
- **Caricamento in modifica:**
  - `kind` dal tipo; importo da `sourceAmount`;
  - `luogo` = il primo tag Luogo; `altriTag` = tutti gli altri tag, compresi i Luogo dopo il primo, i nascosti e quelli di gruppi sconosciuti;
  - `item` e `note` da `Items.itemOf` e `Items.noteOf`;
  - categoria con `categoriaScelta = true`; conti, ora, `hideAmount`, `utcOffset` e importo di arrivo dalla riga.
  - Nessuna deduzione dallo storico finché l'utente non cambia negozio o articolo.
- `tagSections`: un gruppo per volta, escluso "Luogo", nell'ordine del server; solo i tag non nascosti; gruppi senza tag visibili esclusi.
- `toggleTag` non supera **10** tag in totale (negozio compreso): oltre, `tagLimitReached = true` e nessun cambiamento.
- `selectKind` in modifica: conti e importo restano. La categoria si svuota se non è del tipo nuovo. Per un trasferimento serve il conto di arrivo (`canSave` falso finché manca).
- **Fuso:** se l'ora non cambia, `utcOffset` resta quello della riga. Se l'ora cambia e il fuso della riga era quello di Europe/Rome in quel momento, si ricalcola per la nuova ora; altrimenti resta. `setUtcOffset` lo imposta a mano.
- **Importo di arrivo:** solo per i trasferimenti tra conti di valuta diversa (`destinationCurrencyDiffers`); altrimenti è uguale all'importo.
- `dirty`: vero se lo stato differisce da quello caricato.
- `saveEdit` costruisce `TransactionEdit` con i tag `altriTag + luogo + selectedTags` (senza doppioni) e `Items.compose(item, note)`, poi chiama `writer.modify`.

- [ ] **Passo 1: test che falliscono.**
  - `ItemsTest.notaDopoIlSeparatore`
  - `UserPrefsTest.fusoNascostoDiSerie`
  - `AmountViewModelTest.modificaCaricaLaTransazione`: importo, Cosa, nota, negozio, categoria, conto e ora come nella riga.
  - `AmountViewModelTest.modificaConservaTagNonMostrati`: due tag Luogo e un tag nascosto finiscono tutti in `TransactionEdit.tagIds`.
  - `AmountViewModelTest.cambioTipoInModificaChiedeArrivo`
  - `AmountViewModelTest.limiteDieciTag`
  - `AmountViewModelTest.fusoConservatoSeLOraNonCambia`: `utcOffset = 330` resta 330.
  - `AmountViewModelTest.saveEditChiamaModify`: dopo il salvataggio la riga ha `localChange == MODIFY`.
  - `AmountViewModelTest.sezioniDeiTagPerGruppo`: i gruppi "Tipo" e "Occasione" come due sezioni, "Luogo" escluso, i tag senza gruppo in "Altri tag".
- [ ] **Passo 2: eseguire** i tre file. Atteso: FAIL.
- [ ] **Passo 3: implementare.**
- [ ] **Passo 4: eseguire** di nuovo e poi tutta la suite. Atteso: PASS.
- [ ] **Passo 5: commit** `feat(modulo): modalità modifica, tag per gruppo, fuso e importo di arrivo`.

### Task 9: il modulo unico nell'interfaccia (pagina Modifica e Dettagli di "+ Importo")

**File:**
- Crea: `app/src/main/kotlin/it/finanze/app/ui/form/TransactionForm.kt`, `app/src/main/kotlin/it/finanze/app/ui/edit/EditScreen.kt`
- Modifica: `app/src/main/kotlin/it/finanze/app/ui/amount/DetailsSheet.kt` (il corpo diventa `TransactionForm`), `AmountScreen.kt`, `app/src/main/kotlin/it/finanze/app/ui/shell/AppShell.kt`, `app/src/main/kotlin/it/finanze/app/ui/settings/SettingsScreen.kt`, `SettingsViewModel.kt`
- Test: `SettingsViewModelTest.kt`, `ShellStateTest.kt`

**Interfacce:**
- Consuma: Task 7 (`onEdit`) e Task 8.
- Produce:
```kotlin
enum class FormRow { ITEM, CATEGORY, PLACE, ACCOUNT, WHEN, TIME_ZONE, TAGS, NOTE, HIDE_AMOUNT, PICTURES }
@Composable fun TransactionForm(ui: AmountUi, choices: AmountChoices, rows: Set<FormRow>, zone: ZoneId, now: () -> Long,
    actions: FormActions, modifier: Modifier = Modifier)
data class FormActions(/* una lambda per ogni setter di AmountViewModel usato dalle righe */)
val EDIT_ROWS: Set<FormRow>      // tutte; TIME_ZONE solo se prefs.showTimeZone
val DETAILS_ROWS: Set<FormRow>   // WHEN, ACCOUNT, TAGS, NOTE, HIDE_AMOUNT (+ TIME_ZONE); quelle sulla schermata "+ Importo" no
@Composable fun EditScreen(vm: AmountViewModel, onClose: () -> Unit, onSaved: () -> Unit)
// Overlay: + data class Edit(val localId: String) : Overlay
// SettingsUi: + val showTimeZone: Boolean; SettingsViewModel.setShowTimeZone(v: Boolean)
```
- `EditScreen` (bozza 4 e spec §6.5):
  - in alto chiudi, "Modifica" e "Salva" (spento se `!canSave`);
  - sotto, il selettore del tipo (`TypeSelector`) e l'importo grande; toccandolo si apre un `ModalBottomSheet` con `Keypad`. Nei trasferimenti tra valute c'è anche l'importo di arrivo;
  - poi `TransactionForm(EDIT_ROWS)` che scorre;
  - categoria e negozio aprono gli stessi selettori di "+ Importo";
  - chiudere con `dirty` chiede "Annullare le modifiche?" ("Continua a modificare" / "Annulla le modifiche"); vale anche il Back di sistema;
  - un `EditResult` diverso da `OK` mostra un messaggio breve e lascia la pagina aperta.
- `DetailsSheet` mantiene intestazione e "Fatto"; il corpo è `TransactionForm(DETAILS_ROWS)`.
- Riga Tag: una sezione per `TagSection` con il titolo del gruppo e chip selezionabili; con `tagLimitReached`, il testo "Al massimo 10 tag".
- Riga Fuso: `UTC+01:00`; toccandola si sceglie da un elenco di offset da −12:00 a +14:00, a passi di 15 minuti.
- Impostazioni › Inserimento: interruttore "Mostra il fuso orario nei moduli", spento di serie.
- `AppShell`: `TransactionsScreen(onEdit = { overlay = Overlay.Edit(it) })`; `Overlay.Edit` apre `EditScreen` con `AmountViewModel.factory(..., editLocalId = it)`; dopo il salvataggio `container.requestSync()`.

- [ ] **Passo 1: test che falliscono.**
  - `SettingsViewModelTest.interruttoreFuso`
  - `ShellStateTest.overlayEditNuovoViewModelAOgniApertura`: due `Overlay.Edit("a")` sono istanze diverse, come `Settings`. Per questo `Edit` è una `class`, non una `data class`: aggiornare l'interfaccia sopra.
- [ ] **Passo 2: eseguire** i due file. Atteso: FAIL.
- [ ] **Passo 3: implementare** le composable e il collegamento nella shell.
- [ ] **Passo 4: eseguire** tutta la suite e `./gradlew :app:assembleDebug`. Atteso: PASS e build riuscita.
- [ ] **Passo 5: commit** `feat(modulo): pagina Modifica e Dettagli con lo stesso modulo`.

### Task 10: conflitto (layout B), avvisi e Impostazioni › Sincronizzazione

**File:**
- Crea: `app/src/main/kotlin/it/finanze/app/ui/conflict/ConflictScreen.kt`, `ConflictViewModel.kt`
- Modifica: `AppShell.kt`, `Alerts.kt`, `SettingsScreen.kt`, `SettingsViewModel.kt`
- Test: `ConflictViewModelTest.kt` (nuovo), `AlertsTest.kt`, `SettingsViewModelTest.kt`

**Interfacce:**
- Consuma: Task 6 (`keepLocal`, `keepServer`, `serverVersion`) e Task 7 (`TxDetail`, `buildTxDetail`, `DetailRefs`). La versione del server si trasforma in riga con `serverVersion()!!.toEntity(localId, 0)` prima di `buildTxDetail`.
- Produce:
```kotlin
data class ConflictUi(val local: TxDetail, val server: TxDetail?, val differing: Set<String>, val serverDeleted: Boolean)
// differing: nomi dei campi diversi fra "amount", "category", "place", "account", "when", "tags", "note", "type"
class ConflictViewModel(db, writer, localId, onQueued) { val ui: StateFlow<ConflictUi?>; fun keepLocal(); fun keepServer() }
// Overlay: + class Conflict(val localId: String) : Overlay
data class SyncProblem(val localId: String, val title: String, val reason: String, val conflict: Boolean)
// SettingsUi: + val problemList: List<SyncProblem>
```
- **`ConflictScreen`:**
  - striscia "Cambiata sia qui sia sul server", oppure "Cancellata nella web UI";
  - due schede, "SUL TELEFONO" e "SUL SERVER", ciascuna con importo, Cosa, categoria e `conto · quando · tag`; i campi in `differing` sono in `MonetaColors.Waiting`; sotto ogni scheda "Tieni questa";
  - con `serverDeleted`, la scheda del server dice "Cancellata nella web UI" e i pulsanti diventano "Ripristina dal telefono" e "Cancella anche qui";
  - dopo la scelta: `onQueued()` e la pagina si chiude.
- **Avviso:** "Vedi" apre `Overlay.Settings(scrollToSync = true)`, non più Movimenti. L'avviso conta i conflitti anche quando non ci sono errori: è già vero, aggiungere un test che lo fissi.
- **Impostazioni › Sincronizzazione:** al posto della sola riga "Da controllare", l'elenco `problemList` (titolo, motivo o "Conflitto"). Toccando una voce si apre `Overlay.Conflict` per i conflitti, e Movimenti con il dettaglio aperto per gli errori: `TransactionsScreen` riceve `openLocalId: String?`.
- Il "Risolvi" del dettaglio (Task 7) apre `Overlay.Conflict`.

- [ ] **Passo 1: test che falliscono.**
  - `ConflictViewModelTest.campiDiversi`: telefono 9,50 Pizzeria, server 12,00 Ristorante → `differing == setOf("amount","category")`.
  - `ConflictViewModelTest.tieniIlServer`
  - `ConflictViewModelTest.cancellataSulServer`: `server == null`, `serverDeleted`.
  - `AlertsTest.soloConflittiAvvisano`
  - `SettingsViewModelTest.elencoProblemi`: una `failed` e un `conflict`, in ordine di coda.
- [ ] **Passo 2: eseguire** i tre file. Atteso: FAIL.
- [ ] **Passo 3: implementare.**
- [ ] **Passo 4: eseguire** tutta la suite e `./gradlew :app:assembleDebug`. Atteso: PASS e build riuscita.
- [ ] **Passo 5: commit** `feat(conflitti): confronto delle due versioni, avvisi ed elenco in Impostazioni`.

### Task 11: foto in sola lettura

> **Nota (2026-12-04):** realizzato solo con i segnaposto (numero di foto, niente miniature); `pictureBytes`/`getBytes` e la classe `Pictures` con la sua cache sono stati rimossi perché inutilizzati. Il testo sotto descrive il piano originale.

**File:**
- Crea: `app/src/main/kotlin/it/finanze/app/ui/components/PictureThumbs.kt`, `app/src/main/kotlin/it/finanze/app/data/remote/Pictures.kt`
- Modifica: `RemoteSource.kt` (`EzbRemoteSource`), `TransactionsScreen.kt` (riga Foto del dettaglio), `TransactionForm.kt` (riga `PICTURES`), `AppContainer.kt`
- Test: `PicturesTest.kt` (nuovo)

**Interfacce:**
- Consuma: Task 1 (`pictureBytes`), Task 2 (`picturesList`).
- Produce:
```kotlin
class Pictures(private val fetch: suspend (url: String) -> ByteArray, maxEntries: Int = 30) {
    suspend fun thumbnail(p: PictureInfoDto): ImageBitmap?   // null offline o con errore: nessuna eccezione
}
@Composable fun PictureThumbs(pictures: List<PictureInfoDto>, loader: Pictures, size: Dp = 54.dp)
```
- Solo una cache in memoria (LRU, `maxEntries`), niente su disco: le foto sono dati personali e il database è cifrato. Al blocco la cache si svuota (`AppContainer` la ricrea come fa con gli altri oggetti di sessione).
- Senza rete: un riquadro grigio con l'icona `image`. Toccando una miniatura la foto si apre a schermo intero; si chiude con Back.

- [ ] **Passo 1: test che falliscono.**
  - `PicturesTest.cacheNonRiscarica`: due `thumbnail` della stessa foto chiamano `fetch` una volta.
  - `PicturesTest.erroreDaNull`: `fetch` che lancia `EzbException.Network` dà `null`.
- [ ] **Passo 2: eseguire.** Atteso: FAIL.
- [ ] **Passo 3: implementare.** Il decoding usa `BitmapFactory` con `inSampleSize` per le miniature.
- [ ] **Passo 4: eseguire** tutta la suite e `./gradlew :app:assembleDebug`. Atteso: PASS e build riuscita.
- [ ] **Passo 5: commit** `feat(movimenti): foto delle transazioni in sola lettura`.

### Task 12: verifica finale, prova sul telefono e documenti

**File:**
- Modifica: `docs/superpowers/specs/2026-12-03-moneta-fase2b2-modifiche-design.md` (§3: la scelta sulle correzioni di saldo e i fatti confermati al Task 1), `README.md` se cambia qualcosa per l'installazione
- Crea: `docs/superpowers/handoff/2026-12-03-moneta-dopo-fase2b2.md` (stessa struttura degli altri passaggi: cosa è stato consegnato, minori rinviati, prossima fase consigliata, CRUD dei conti)

- [ ] **Passo 1:** `./gradlew :ezb-api:test :app:testDebugUnitTest` e `./gradlew :app:assembleDebug`. Atteso: tutto PASS, a parte i due test instabili già noti (se falliscono, rilanciarli da soli).
- [ ] **Passo 2: prova sul Realme GT 2** contro il homelab (installazione via debug wireless, README), con l'utente:
  1. modificare dal telefono una spesa con il negozio: la web UI mostra i valori nuovi e le foto restano;
  2. modificare la stessa spesa nella web UI e poi sul telefono: compare il conflitto, e "Tieni il telefono" porta i valori del telefono sul server;
  3. cancellarla nella web UI mentre il telefono ha una modifica in coda: conflitto "Cancellata nella web UI";
  4. eliminarla dal telefono: sparisce anche dalla web UI;
  5. cambiare un'uscita in trasferimento;
  6. aprire Movimenti: icone e colori uguali a quelli del selettore di categorie.
- [ ] **Passo 3:** scrivere nella spec e nel passaggio i risultati e le eventuali correzioni.
- [ ] **Passo 4: commit** `docs: esito della fase 2b.2 e passaggio alla fase successiva`.

## Appendice: Task 13 aggiunto dopo la prova

La prova 6 sul Realme GT 2 (2026-12-04) ha mostrato icone diverse dalla web UI (Sushi: pesce vs zampa). Aggiunto nello stesso branch il **Task 13**: font Line Awesome 1.3.0 (`la_solid_900.ttf`, `la_brands_400.ttf`) e tabella delle icone generata da `icon.ts` v2.2.0 con `scripts/genera-icone-ezb.sh` (287 voci verificate). Le icone personalizzate e gli id sconosciuti usano il glifo "shapes" (il server serve `/icons` solo con token non API). Commit 11feca6. Non mostrate: icone dei conti (servirebbe una migrazione); le tile rapide usano ancora il nome.

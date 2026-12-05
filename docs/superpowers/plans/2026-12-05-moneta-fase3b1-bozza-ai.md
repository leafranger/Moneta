# Moneta fase 3b.1 — bozza AI da foto, testo e voce · Piano di implementazione

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Da una foto di uno scontrino, una frase scritta o dettata, Moneta produce una bozza con le righe e i ruoli, mostra il lavoro mentre lo fa e, alla conferma, registra spesa, crediti e debiti verso le persone e la foto sul server.

**Architecture:**
- Dominio puro (bozza, ruoli, calcoli) separato dai motori. I motori sono il telefono (ML Kit + LiteRT-LM), Gemini e il parser a regole, con una sola interfaccia che emette eventi di avanzamento.
- Uno stato della bozza persistente e cifrato nel database.
- Alla conferma, un "piano di registrazione" calcolato dal codice viene scritto in coda con `LocalWriter`.
- `PushSync` impara a creare i conti delle persone e a caricare le foto.

**Tech Stack:** Kotlin, Compose/Material 3, Room + SQLCipher (database 6), ML Kit Text Recognition (latino, incluso nell'app), LiteRT-LM (`com.google.ai.edge.litertlm:litertlm-android`, versione stabile fissata nel Task 3), CameraX, `SpeechRecognizer`, OkHttp (Gemini), JUnit 5 (ezb-api), JUnit 4 + Robolectric (app).

**Spec:** `docs/superpowers/specs/2026-12-05-moneta-fase3b1-bozza-ai-design.md` (bozze approvate: `…-bozze-attesa.html`, `…-bozze-riepilogo.html`).

## Global Constraints

- Nessuna transazione salvata senza "Conferma" esplicita. La bozza non entra mai nella coda.
- Con Gemini spento non esce nessuna richiesta verso Google. Chiave Gemini solo in `SecretStore`, mai in log o `toString`.
- Importi `Long` in centesimi. Somme e quote le calcola il codice, mai il modello. Il centesimo che avanza va all'utente.
- Il motore sceglie categorie, conti, persone, tag e negozi **solo da id dell'elenco** che riceve. Una persona fuori elenco diventa "persona nuova"; ogni altro valore fuori elenco si scarta e il campo diventa incerto.
- Persona = conto di tipo Credito (`category == 6`). Si crea solo alla conferma, con saldo iniziale 0. Fino alla 3b.2 non conta nel patrimonio e non viene proposta in "+ Importo".
- Descrizione della transazione: al massimo 255 caratteri. Se non ci sta, si tronca con "…" più "+N righe".
- Foto: caricata con la sessione della 3a. Non blocca mai le transazioni.
- Testi in italiano, asciutti, senza parentesi esplicative. Nella barra: "Tu · Panino, Acqua · 5,50 €", "Nicola · Spritz · 5,00 €". Righe persona: "Nicola → Credito 5,00 €" (lime) e "Nicola → Debito 1,20 €" (arancio).
- Soglie del modello sul GT 2: una frase in **15 s o meno**, uno scontrino di 10 righe in **90 s o meno**, **almeno 8 casi su 10** con ruoli e importi giusti.
- Commit convenzionali in italiano con `Co-Authored-By`. Voce nel CHANGELOG sotto "Non rilasciato" per ogni cambiamento visibile all'utente.
- Verifica: `./gradlew :ezb-api:test :app:testDebugUnitTest :app:assembleDebug` (JDK 17). Usare `grep`, non `rg`.

## Review Focus

1. **Bozza interrotta dal blocco a metà analisi.** Allo sblocco deve ricomparire ("Bozza in sospeso"), senza duplicati e senza transazioni. Test: Task 7, `bozzaSopravviveAlBlocco`.
2. **Somme che non tornano.** Righe lette diverse dal totale, quote 1/3 su 10,00 €, righe con importo mancante. La bozza resta confermabile con l'avviso e i centesimi tornano esatti. Test: Task 1, `terziArrotondatiAllUtente` e `rigaSenzaImportoIncerta`.
3. **Risposta del modello malformata o con id inventati.** Si tiene ciò che è valido e il resto diventa incerto, senza crash. Test: Task 2, `idInventatoScartato` e `jsonTroncato`.
4. **Conferma offline, poi sincronizzazione.** Le persone nuove vanno create prima delle transazioni che le usano, senza doppioni anche ritentando. Test: Task 5, `personaPrimaDelleTransazioni` e `personaNonDuplicataAlRitento`.
5. **Foto che non si carica** (senza sessione, rifiutata, troppo grande). Le transazioni partono lo stesso e la foto riprova o resta locale. Test: Task 5, `fotoNonBloccaLeTransazioni`.

---

### Task 1: dominio della bozza e calcolo della registrazione

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/draft/Draft.kt`, `draft/ReceiptPlan.kt`
- Test: `app/src/test/kotlin/it/finanze/app/ReceiptPlanTest.kt`

**Interfaces — Produces:**
- `enum class LineRole { MINE, OF_PERSON, PAID_BY_PERSON, OFFERED_BY, IGNORED, SPLIT }`
- `data class PersonRef(val accountId: String?, val name: String)`, dove `accountId` è null per una persona nuova.
- `data class DraftLine(val text: String, val amountCents: Long?, val role: LineRole, val people: List<PersonRef> = emptyList(), val shares: List<Int> = emptyList(), val paidBy: PersonRef? = null, val uncertain: Boolean = false)`. Le `shares` sono pesi interi (1,1 vuol dire metà a testa); `paidBy` vale null quando paga l'utente.
- `data class Draft(val id: String, val place: String?, val placeTagId: String?, val time: Long?, val receiptTotalCents: Long?, val lines: List<DraftLine>, val categoryId: String?, val accountId: String?, val tagIds: List<String>, val uncertain: Set<DraftField>, val photoPath: String?)` e `enum class DraftField { PLACE, TIME, CATEGORY, ACCOUNT, TOTAL }`
- `data class PlannedTx(val kind: Kind, val categoryId: String?, val fromAccount: PersonOrAccount, val toAccount: PersonOrAccount?, val amountCents: Long, val comment: String, val lines: List<Int>)`. `Kind` è `EXPENSE` o `TRANSFER`; `PersonOrAccount` è un id di conto oppure una persona nuova per nome.
- `fun planReceipt(d: Draft, userAccountId: String): ReceiptPlan`, con `ReceiptPlan(val txs: List<PlannedTx>, val newPeople: List<String>, val myTotalCents: Long, val outOfPocketCents: Long, val segments: List<BarSegment>, val people: List<PersonBalance>, val mismatchCents: Long?)`
- `data class BarSegment(val who: String /* "Tu" o il nome */, val items: List<String>, val cents: Long, val ignored: Boolean)`, `data class PersonBalance(val name: String, val cents: Long /* >0 credito, <0 debito */)`
- `fun BarSegment.label(): String` restituisce "Tu · Panino, Acqua · 5,50 €"; `fun PersonBalance.label(): String` restituisce "Nicola → Credito 5,00 €" oppure "Nicola → Debito 1,20 €".
- `fun receiptComment(lines: List<DraftLine>, offered: List<DraftLine>): String`, entro 255 caratteri.

- [ ] **Step 1: test che falliscono** in `ReceiptPlanTest`, con lo scontrino della spec (caffè 1,20 di Luca ignorato, spritz 5,00 di Nicola pagato dall'utente, panino 4,50 e acqua 1,00 miei):
  - `esempioDellaSpec`: `outOfPocketCents == 1050`. Ci sono 2 transazioni: una spesa da 550 dal conto dell'utente e un trasferimento verso Nicola da 500. `people == [PersonBalance("Nicola", 500)]`. Le etichette dei segmenti sono "Tu · Panino crudo, Acqua naturale · 5,50 €", "Nicola · Spritz · 5,00 €" e "Luca · Caffè · 1,20 €".
  - `pagatoDaNicola`: il caffè è mio ma `paidBy` è Nicola. Risultato: una spesa da 120 con origine il conto di Nicola, e `PersonBalance("Nicola", -120)` con etichetta "Nicola → Debito 1,20 €".
  - `mettaATesta`: una riga SPLIT da 3000 con Nicola e quote (1,1), pagata dall'utente. Risultato: una spesa da 1500 e un trasferimento verso Nicola da 1500.
  - `terziArrotondatiAllUtente`: una riga SPLIT da 1000 su tre persone (io, A, B). A e B pagano 333 ciascuno, la mia parte è 334.
  - `offertaInNota`: OFFERED_BY Nicola produce nessuna transazione e "offerto da Nicola: Acqua" nel commento.
  - `descrizioneTroncata`: con 40 righe il commento è lungo 255 caratteri o meno e finisce con "+N righe".
  - `rigaSenzaImportoIncerta`: una riga con `amountCents == null` resta fuori dalle somme e il piano la segnala.
  - `differenzaColTotale`: con righe da 1170 e totale 1200, `mismatchCents == 30`.
  - `personaNuova`: con `PersonRef(null, "Marco")` si ottiene `newPeople == ["Marco"]`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*ReceiptPlanTest"` → FAIL (nessuna classe).
- [ ] **Step 3: implementare** `Draft.kt` e `ReceiptPlan.kt`. Le spese mie pagate dall'utente diventano **una** spesa; quelle pagate da una persona diventano **una spesa per persona**, con origine il conto di quella persona; le righe di una persona pagate dall'utente diventano **un trasferimento per persona**. Le quote si dividono con il resto all'utente (`MINE` o la parte "io").
- [ ] **Step 4:** stesso comando → PASS.
- [ ] **Step 5:** commit `feat(bozza): dominio dello scontrino diviso e calcolo delle transazioni`

### Task 2: contratto dei motori, validazione e parser a regole

**Files:**
- Create: `draft/engine/Engine.kt`, `draft/engine/EngineOutput.kt` (schema `@Serializable`), `draft/engine/Validate.kt`, `draft/engine/RuleParser.kt`, `draft/engine/Prompt.kt`
- Test: `EngineValidateTest.kt`, `RuleParserTest.kt`

**Interfaces — Consumes:** Task 1. **Produces:**
- `data class Catalog(val categories: List<Named>, val accounts: List<Named>, val people: List<Named>, val places: List<Named>, val tags: List<Named>, val defaultAccountId: String)`, con `Named(id, name)`
- `data class OcrLine(val text: String, val box: android.graphics.Rect?)`
- `sealed interface EngineEvent`: `LineRead(index: Int, line: OcrLine)`, `Diary(text: String)`, `Progress(percent: Int)`, `LineParsed(line: DraftLine)`, `Done(output: EngineOutput)`
- `interface DraftEngine { val name: String; fun run(photo: ByteArray?, phrase: String, now: Long, catalog: Catalog): Flow<EngineEvent> }`
- `fun EngineOutput.toDraft(catalog: Catalog, id: String, photoPath: String?): Draft` (validazione: gli id fuori elenco vengono scartati e il campo diventa incerto; i nomi di persona confrontati senza maiuscole né accenti; nome ambiguo vuol dire incerto)
- `fun lenientDecode(json: String): EngineOutput?` (tollera testo prima e dopo il JSON e campi mancanti)
- `class RuleParser : DraftEngine` (importi, "ieri" e "oggi", "contanti", nomi di persone già esistenti, "metà")
- `fun buildPrompt(ocr: List<OcrLine>, phrase: String, now: Long, catalog: Catalog): String` (esempi few-shot con i sei ruoli della spec §5.1, uscita JSON)

- [ ] **Step 1: test che falliscono:**
  - `idInventatoScartato`: `categoryId = "999"` fuori elenco → `categoryId == null` e `DraftField.CATEGORY in uncertain`.
  - `personaNuova`: "Marco" non nel catalogo → `PersonRef(null, "Marco")`.
  - `nomeAmbiguo`: con "Luca Rossi" e "Luca Bianchi" nel catalogo, "luca" → riga incerta.
  - `accentiEMaiuscole`: "nicolò" corrisponde a "Nicolo".
  - `jsonTroncato`: `lenientDecode` di un JSON tagliato → null senza eccezioni; con testo prima e dopo → oggetto valido.
  - Parser a regole: `"pizza con Nicola 30 €, ho pagato io, metà a testa"` → una riga SPLIT da 3000 con Nicola, quote (1,1); `"ieri caffè 1,20 contanti"` → ora di ieri, conto Contanti, riga da 120.
- [ ] **Step 2:** `--tests "*EngineValidateTest" --tests "*RuleParserTest"` → FAIL.
- [ ] **Step 3: implementare** come da Interfaces. Nessuna dipendenza Android eccetto `Rect`.
- [ ] **Step 4:** PASS. **Step 5:** commit `feat(bozza): contratto dei motori, validazione e parser a regole`

### Task 3: motore sul telefono (ML Kit + LiteRT-LM) e banco di prova

**Files:**
- Modify: `gradle/libs.versions.toml`, `app/build.gradle.kts` (ML Kit `text-recognition`, `litertlm-android` alla versione stabile corrente, fissata nel catalogo e non `latest.release`), `AndroidManifest.xml` (le `uses-native-library` facoltative di OpenCL per la GPU)
- Create: `draft/engine/OnDeviceEngine.kt`, `draft/engine/Ocr.kt`, `draft/engine/ModelStore.kt`, `draft/bench/BenchCases.kt`, `app/src/androidTest/kotlin/it/finanze/app/ModelBenchTest.kt`
- Test: `ModelStoreTest.kt`, `OnDeviceEngineTest.kt` (con un runtime finto)

**Interfaces — Produces:**
- `class ModelStore(dir: File)` con:
  - `fun installed(): ModelInfo?`
  - `suspend fun import(uri: InputStream, expectedSha256: String): Result<ModelInfo>`
  - `suspend fun download(url: String, sha256: String, onProgress: (Long, Long) -> Unit): Result<ModelInfo>` (riprende con `Range`)
  - `fun delete()`
  - La cartella è `noBackupFilesDir/modello`.
- `interface LlmRuntime { suspend fun generate(prompt: String): Flow<String> }` (pezzi di testo), con `LiteRtRuntime(modelPath)` reale.
- `class OnDeviceEngine(ocr: suspend (ByteArray) -> List<OcrLine>, runtime: () -> LlmRuntime?, rules: RuleParser) : DraftEngine`. Emette `LineRead` per ogni riga di OCR, poi `Diary` e `LineParsed` man mano che il JSON in streaming chiude un oggetto riga, e `Progress` sui passi reali. Senza runtime, o oltre il tempo limite di 120 s, ripiega su `RuleParser` con il diario "Modello non disponibile: bozza semplice".

- [ ] **Step 1: test che falliscono:**
  - `ModelStoreTest.hashSbagliatoRifiutato`, `importPoiDelete`, `downloadRipreso` (MockWebServer con `Range`);
  - `OnDeviceEngineTest.eventiInOrdine`: un runtime finto che emette un JSON a pezzi produce LineRead×N, poi LineParsed×righe, poi Done, con Progress crescente fino a 100;
  - `OnDeviceEngineTest.senzaModelloParser`: un runtime null dà il diario "Modello non disponibile: bozza semplice" e il Done del parser.
- [ ] **Step 2:** FAIL. **Step 3:** implementare.
- [ ] **Step 4:** PASS e `assembleDebug` verde.
- [ ] **Step 5: banco di prova.** `ModelBenchTest` (strumentato, si lancia a mano sul GT 2) legge i casi da `/sdcard/Android/data/it.finanze.app.debug/files/bench/` (foto, frase e JSON atteso) e il modello installato. Stampa su logcat, per ogni caso, il tempo della frase, il tempo dello scontrino, i token al secondo e se è corretto (ruoli e importi uguali all'atteso). `BenchCases.kt` contiene il formato del JSON atteso e il confronto.
- [ ] **Step 6:** commit `feat(bozza): motore sul telefono con lettura dello scontrino e modello locale`

### Task 4: CHECKPOINT dell'utente — scelta del modello

Non si scrive codice. Il controller ferma l'esecuzione e chiede all'utente:
1. 3–4 foto di scontrini veri con la frase che direbbe. Claude aggiunge 6 frasi senza foto e scrive i JSON attesi con l'utente, per un totale di almeno 10 casi.
2. L'account Hugging Face e il download dei candidati sul PC: un Gemma per LiteRT-LM (famiglia 3n E2B o successiva) e un modello alternativo di 1–2 miliardi di parametri in formato `.litertlm`.
3. Il lancio del banco di prova sul GT 2, guidato da Claude con adb. Si confrontano i risultati con le soglie dei Global Constraints.

Esito annotato nel ledger come `Ruling:` con modello, hash, tempi e punteggio. Se nessun modello passa la prova si segue la spec §8.2: si va avanti, il predefinito resta il parser con il modello migliore, e l'avviso di lentezza diventa attivo.

### Task 5: database 6, persone, foto e coda

**Files:**
- Modify: `data/local/Entities.kt`, `FinanzeDatabase.kt` (versione 6, `MIGRATION_5_6`, schema `6.json`), `Daos.kt`, `LocalWriter.kt`, `sync/PushSync.kt`, `sync/PullSync.kt` (mantenere i conti `pending`), `data/remote/RemoteSource.kt`, `AppContainer.kt`
- Test: `MigrationTest.da5a6`, `LocalWriterTest`, `PushSyncTest`, `DaosTest`

**Interfaces — Produces:**
- `AccountEntity.pending: Boolean = false`; gli id locali hanno il prefisso `LOCAL_ACCOUNT_PREFIX = "local-acc:"`.
- `TransactionEntity.groupId: String? = null`
- Nuove tabelle:
  - `drafts(id PK, json, updatedAt)`;
  - `receipt_lines(groupId, idx, text, amountCents, role, people, PK(groupId, idx))`;
  - `pending_pictures(groupId PK, path, targetLocalId, pictureId?, status, attempts)`.
- `OutboxOp.CREATE_ACCOUNT` e `OutboxOp.UPLOAD_PICTURE`. L'ordine in `opOrder` è: tag, conti, transazioni, foto, modifiche.
- `suspend fun LocalWriter.saveReceipt(plan: ReceiptPlan, draft: Draft, time: Long, utcOffsetMinutes: Int): String?` (restituisce il groupId). In una sola transazione: conti persona nuovi (`local-acc:`, `category 6`, `pending`, con la riga `create_account`), transazioni con `groupId` e i tag della persona nel gruppo "Con chi" se esiste, righe, foto in attesa, e cancellazione della bozza.
- `PushSync`:
  - `create_account` usa `addAccount(AccountCreateDto(name, category = 6, …, clientSessionId = entityId))` e sostituisce l'id locale in conti e transazioni;
  - le transazioni con conti `local-acc:` aspettano, come oggi `waitsForPlaces`;
  - `upload_picture` si esegue dopo l'invio della transazione di destinazione, carica con la sessione e poi `modifyTransaction` con `pictureIds`.
- `RemoteSource.uploadPicture(bytes, name, mime, sessionToken): PictureDto`. Il client di sessione aggiunge `EzbSessionClient.uploadPicture`, che è un multipart come in `EzbClient`.

- [ ] **Step 1: verificare l'upload** contro il sorgente di ezBookkeeping 2.2.0 (`api/transaction_pictures.go`): campo multipart, token accettati, dimensione massima e formati. Annotare i risultati nel KDoc di `uploadPicture` e nella spec §3. Se servono la sessione e un tipo di token particolare, seguirli. Se l'upload non è possibile neanche con la sessione, `UPLOAD_PICTURE` lascia la foto locale con lo stato `unsupported` e si annota un `Ruling`.
- [ ] **Step 2: test che falliscono:**
  - `MigrationTest.da5a6`;
  - `LocalWriterTest.saveReceiptAtomico` (conti, transazioni, righe e foto insieme; bozza cancellata);
  - `PushSyncTest.personaPrimaDelleTransazioni`;
  - `personaNonDuplicataAlRitento` (stesso `clientSessionId` dopo un esito sconosciuto);
  - `fotoNonBloccaLeTransazioni` (upload 401 o senza sessione → transazioni `synced`, foto ancora `pending`);
  - `fotoCollegataDopo` (upload ok → `modify` con `pictureIds`);
  - `EzbSessionClientTest.uploadPicture`.
- [ ] **Step 3:** FAIL. **Step 4:** implementare. **Step 5:** PASS sulla suite completa.
- [ ] **Step 6:** commit `feat(bozza): conti delle persone, gruppi di scontrino e caricamento delle foto`

### Task 6: Gemini (opzione di prova)

**Files:**
- Create: `draft/engine/GeminiEngine.kt`
- Modify: `security/SecretStore.kt` (`saveGeminiKey`, `loadGeminiKey`, `clearGeminiKey`, file `gemini.bin`), `prefs/UserPrefs.kt` (`engine: "phone" | "gemini"`, `geminiWarningAccepted`)
- Test: `GeminiEngineTest.kt` (MockWebServer), `SecretStoreTest`

**Interfaces — Produces:** `class GeminiEngine(baseUrl: HttpUrl, key: () -> String?, model: String) : DraftEngine`. Fa una POST `generateContent` con `responseMimeType = application/json` e `responseSchema` pari allo schema `EngineOutput`, con la foto inline e il prompt di `buildPrompt` (senza OCR). Emette il diario "Analisi con Gemini" e poi `LineParsed` per ogni riga ricevuta. Senza rete → eccezione `EngineOffline`, che il chiamante (Task 7) usa per passare al motore del telefono.

- [ ] **Step 1: test che falliscono:**
  - `chiaveNellHeaderNonNellUrl` (header `x-goog-api-key`, l'URL non contiene la chiave);
  - `rispostaInSchema`;
  - `offlineLanciaEngineOffline`;
  - `toStringSenzaChiave`;
  - `SecretStoreTest.chiaveGeminiCifrata`.
- [ ] **Step 2:** FAIL. **Step 3:** implementare. Il modello è configurabile, con predefinito l'ultimo Gemini Flash disponibile con structured output.
- [ ] **Step 4:** PASS. **Step 5:** commit `feat(bozza): Gemini come motore di prova`

### Task 7: sessione della bozza (ViewModel)

**Files:**
- Create: `ui/draft/DraftViewModel.kt`, `draft/DraftRepository.kt`
- Test: `DraftViewModelTest.kt`

**Interfaces — Produces:**
- `DraftRepository(db)`: `save(draft)`, `pending(): Flow<Draft?>`, `discard(id)`. La foto sta nell'`ImageStore` della 3a con il percorso `drafts/<id>.jpg`.
- `DraftViewModel(engineFor: () -> DraftEngine, fallback: DraftEngine, catalog: suspend () -> Catalog, repo, writer, clock)`:
  - `fun start(photo: ByteArray?, phrase: String)`, `fun cancel()`, `fun resume(id)`, `fun setRole(lineIdx, role, people, shares, paidBy)`, `fun edit(transform: (Draft) -> Draft)`, `suspend fun confirm(): String?`;
  - `val ui: StateFlow<DraftUi>`, con `DraftUi(phase: Reading|Thinking|Ready, percent, diary: List<DiaryLine> (ultime 3, ciascuna running o done), ocrLines, lit: Set<Int>, lines: List<DraftLine>, plan: ReceiptPlan?, draft: Draft?, notice: String?)`.
- Comportamento:
  - la bozza si salva a ogni `LineParsed` e a ogni modifica;
  - `cancel` la scarta;
  - al blocco l'analisi si interrompe e allo sblocco `resume` riparte dall'ultimo passo, o dall'inizio;
  - `EngineOffline` con Gemini fa passare al motore del telefono con il diario "Senza rete: analisi sul telefono";
  - `confirm` chiama `writer.saveReceipt` con `planReceipt`.

- [ ] **Step 1: test che falliscono:**
  - `eventiDiventanoStato`: il diario tiene al massimo 3 righe e la percentuale cresce;
  - `bozzaSopravviveAlBlocco`: interruzione a metà, nuovo ViewModel, `pending()` restituisce la bozza e `resume` la completa;
  - `cambioRuoloRicalcola`: spritz da OF_PERSON a MINE → `outOfPocketCents` invariato e `people` vuoto;
  - `confermaScriveEPulisce`;
  - `geminiOfflineUsaIlTelefono`;
  - `annullaScarta`.
- [ ] **Step 2:** FAIL. **Step 3:** implementare. **Step 4:** PASS. **Step 5:** commit `feat(bozza): stato della bozza, ripresa dopo il blocco e conferma`

### Task 8: ingressi — fotocamera, frase e dettatura

**Files:**
- Modify: `ui/insert/InsertScreen.kt` (Foto, Scrivi e Voce non aprono più "In arrivo"), `ui/shell/ShellState.kt` (`Overlay.Draft(start: DraftStart)`, che non è un punto sicuro), `ui/shell/AppShell.kt`, `AndroidManifest.xml` (`CAMERA`, `RECORD_AUDIO`)
- Create: `ui/draft/CaptureScreen.kt` (CameraX a tutto schermo, guida per inquadrare, scatto compresso a lato lungo 2048 px in JPEG 85), `ui/draft/PhraseField.kt` (campo e microfono con `SpeechRecognizer`, `EXTRA_PREFER_OFFLINE`; se offline non è disponibile, un avviso prima di usare la dettatura online)
- Test: `ShellStateTest.draftNonEPuntoSicuro`, `InsertViewModelTest` per i tre ingressi, `PhotoCompressTest` (lato lungo 2048 o meno)

- [ ] **Step 1:** test che falliscono, come elencati sopra.
- [ ] **Step 2:** FAIL. **Step 3:** implementare. I testi sono "Chi ha preso cosa? Facoltativo" e "Analizza". Senza permesso della fotocamera si mostra un messaggio con il pulsante per le impostazioni.
- [ ] **Step 4:** PASS e `assembleDebug`. **Step 5:** commit `feat(bozza): foto dello scontrino, frase e dettatura da Inserisci`

### Task 9: attesa e riepilogo

**Files:**
- Create: `ui/draft/DraftScreen.kt` (attesa e riepilogo), `ui/draft/ReceiptScan.kt` (foto con la linea lime e le righe accese, usando i `box` di OCR scalati), `ui/draft/ProgressDiary.kt` (anello e ultime 3 frasi), `ui/draft/SplitBar.kt`, `ui/draft/RoleChipMenu.kt`
- Test: `DraftPresentationTest.kt` (funzioni pure: `segmentWeights`, `diaryVisible`, testi)

Riferimento visivo vincolante: le due bozze HTML della spec.
- **Attesa:** scan (passo 1), anello e diario, poi la foto sale e sfuma, le righe entrano una alla volta e i chip compaiono con un salto.
- **Riepilogo:**
  - "LA TUA SPESA" con l'importo, "da <conto>";
  - la barra (al tocco, una riga asciutta sotto; gli altri segmenti scendono al 35% di opacità);
  - le righe persona;
  - la riga con icona, luogo, categoria e ora;
  - i tag;
  - i pulsanti Modifica (contorno) e Conferma (pieno).
- Campi incerti con "?" in arancio. Avviso arancio con la differenza dal totale. "Animazioni ridotte" lascia solo le dissolvenze. "Annulla" è sempre visibile durante l'attesa.

- [ ] **Step 1: test che falliscono:**
  - `segmentWeights` proporzionali, con minimo 6% per un segmento visibile;
  - `diaryVisible` mostra le ultime 3 righe;
  - le etichette del Task 1 usate tali e quali;
  - `confermaSempreAttiva` anche con campi incerti.
- [ ] **Step 2:** FAIL. **Step 3:** implementare. **Step 4:** PASS e `assembleDebug`. **Step 5:** commit `feat(bozza): attesa con scansione e diario, riepilogo con barra divisa`

### Task 10: Modifica, bozza in sospeso, persone in Conti, gruppo in Movimenti e Impostazioni del modello

**Files:**
- Create: `ui/draft/DraftEditScreen.kt` (righe: testo, importo, aggiunta ed eliminazione; ruolo, persone e quote; chi ha pagato; conto, categoria, negozio, tag, data e ora; riusa i selettori di `ui/form` e `ui/category`), `ui/settings/ModelSettings.kt`
- Modify:
  - `ui/insert/InsertScreen.kt`: scheda "Bozza in sospeso · <luogo>" con Riprendi e Scarta; avviare una bozza nuova chiede di scartare la vecchia;
  - `domain/AccountsSummary.kt`: escludere `category == 6`;
  - `ui/accounts/AccountsScreen.kt`: sezione "Persone" in fondo, con il saldo;
  - `ui/amount/AmountViewModel.kt`: non proporre `category == 6` come conto;
  - `ui/transactions/*`: il dettaglio mostra il gruppo dello scontrino e lo stato di ogni transazione;
  - `ui/shell/DrawerMenu.kt`: "Modello AI" attiva e apre `ModelSettings`.
- `ModelSettings`:
  - motore Telefono oppure Gemini;
  - modello installato con la dimensione;
  - Scarica (solo su Wi-Fi), Importa da file, Elimina;
  - "Prova la velocità", con una frase di esempio che mostra tempo e token al secondo;
  - chiave Gemini e avviso: "Foto, frase e i nomi di categorie, conti, persone e negozi vanno a Google. Con il piano gratuito possono essere usati per migliorare i modelli." Conferma obbligatoria la prima volta.
- Test:
  - `AccountsSummaryTest.personeEscluse`;
  - `AmountViewModelTest.personeNonProposte`;
  - `DrawerMenuTest` (Modello AI attiva);
  - `DraftEditTest` (modifica di riga e quota → ricalcolo);
  - `TransactionsViewModelTest.gruppoDelloScontrino`;
  - `SettingsViewModelTest.avvisoGeminiPrimaVolta`.

- [ ] **Step 1:** test che falliscono, come elencati sopra. **Step 2:** FAIL. **Step 3:** implementare.
- [ ] **Step 4:** PASS e `assembleDebug`. **Step 5:** commit `feat(bozza): modifica della bozza, persone in Conti e impostazioni del modello`

### Task 12: PC di casa (Ollama) e coda delle bozze

Spec §8.5. Va eseguito **prima** del Task 11. Esito del Task 4: motore principale = PC di casa; gemma3-1b GPU resta come
motore del telefono; gemma-3n E2B scartato.

**Files:**
- Create: `draft/engine/OllamaEngine.kt`, `draft/DraftQueue.kt` (nuovi tentativi delle bozze in attesa)
- Modify: `security/SecretStore.kt` (`saveOllamaHeader`, `loadOllamaHeader`, `clearOllamaHeader`, file `ollama.bin`),
  `prefs/UserPrefs.kt` (`ENGINE_OLLAMA = "ollama"`, `ollamaUrl`, `ollamaModel`, `ollamaHeaderName`, `ollamaVision`),
  `draft/DraftRepository.kt` (`PendingDraft.waiting`, elenco delle bozze in attesa), `ui/draft/DraftViewModel.kt`,
  `AppContainer.kt`, `ui/settings/ModelSettings.kt` (+ ViewModel delle impostazioni), `ui/shell/AppShell.kt` (banner),
  `CHANGELOG.md` (Novità: analisi sul PC di casa con Ollama)
- Test: `OllamaEngineTest.kt` (MockWebServer), `DraftQueueTest.kt`, `DraftViewModelTest`, `SecretStoreTest`, `UserPrefsTest`

**Interfaces — Produces:**
- `class OllamaEngine(baseUrl: HttpUrl, model: String, header: () -> Pair<String, String>?, vision: Boolean, ocr: suspend (ByteArray) -> List<OcrLine>, client: OkHttpClient) : DraftEngine`, `name = "PC di casa"`.
- `class PcUnreachable(cause: Throwable?) : IOException` — rete, timeout, 502/503/504: il chiamante mette in coda.
- `class OllamaException(message: String)` — ogni altro errore; il messaggio non contiene mai il valore dell'header.
- `suspend fun OllamaEngine.probe(): ProbeResult` (o funzione equivalente) da `/api/show`: modello presente, `vision`.
- `DraftViewModel`: con `PcUnreachable` salva la bozza `complete = false, waiting = true` e mostra lo stato di attesa
  (non passa al fallback); con `OllamaException` passa al fallback con il diario della spec.
- `DraftQueue`: `retryNext()` analizza la bozza in attesa più vecchia senza UI (stesso `toDraft` del ViewModel) e la
  salva completa; avviata da `AppContainer` solo ad app sbloccata (sblocco, rete tornata, ogni 2 minuti); si ferma al blocco.

- [ ] **Step 1: test che falliscono:**
  - `OllamaEngineTest`: `richiestaChatConSchema` (percorso `api/chat` sotto un indirizzo con percorso, `format`, `stream:false`, temperatura 0);
    `fotoSoloConVision` (`images` presente solo con vision; senza, righe OCR nel prompt ed eventi `LineRead`);
    `headerDiAccesso` (header inviato, assente da URL e `toString`);
    `irraggiungibileLanciaPcUnreachable` (socket chiuso, 502, 503, 504, timeout);
    `erroreVeroLanciaOllamaException` (401, 404, risposta illeggibile);
    `probeLeggeCapabilities`.
  - `DraftViewModelTest`: `pcIrraggiungibileBozzaInAttesa` (nessun fallback, bozza salvata waiting);
    `erroreOllamaPassaAlTelefono`; `nuovaBozzaNonCancellaQuelleInAttesa`; `analizzaSulTelefonoDaInAttesa`.
  - `DraftQueueTest`: `riprovaLaPiuVecchia`, `riuscitaDiventaCompleta`, `ancoraIrraggiungibileRestaInAttesa`,
    `bloccataNonFaNulla`.
  - `SecretStoreTest.headerOllamaCifrato`, `UserPrefsTest` per le nuove chiavi e il motore `ollama`.
- [ ] **Step 2:** FAIL. **Step 3:** implementare, poi le Impostazioni (campi, "Prova collegamento", controllo
  `https`/rete locale) e il banner ("N bozze in attesa del PC", "Riprova ora", "Analizza sul telefono").
- [ ] **Step 4:** PASS con il comando di verifica completo. **Step 5:** commit `feat(bozza): analisi sul PC di casa con Ollama e coda delle bozze`

### Task 11: documentazione, changelog e prova sul telefono

- Modify: `README.md` (Modello AI: PC di casa con Ollama dietro il reverse proxy e header di accesso; modello sul telefono; Gemini facoltativo; la prova del modello), `CHANGELOG.md` sotto "Non rilasciato" (Novità: bozza AI da foto, frase e voce; scontrini divisi con crediti e debiti; foto dello scontrino sul server; Modello AI in Impostazioni), `docs/superpowers/handoff/<data>-moneta-dopo-fase3b1.md` (stessa struttura del passaggio della 3a; il prossimo passo è la 3b.2 Debiti).
- [ ] Suite completa verde.
- [ ] Lista di prova per l'utente, presa dai criteri §10 della spec: scontrino reale diviso, "il mio caffè l'ha pagato Nicola", "pizza… metà a testa", vino diviso, attesa (scan, anello, diario), barra e chip, Modifica, conferma in modalità aereo poi sincronizzazione, blocco durante l'attesa, PC di casa raggiungibile, spento (coda) e riacceso, Gemini spento e acceso, patrimonio invariato con le persone.
- [ ] Commit `docs: chiusura della fase 3b.1`

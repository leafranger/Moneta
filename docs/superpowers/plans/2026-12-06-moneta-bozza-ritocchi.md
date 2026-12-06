# Ritocchi della bozza — modifica, voce, galleria · Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rendere la bozza AI comoda sul telefono: modifica con il modulo dell'app, dettatura tieni-premuto come WhatsApp, foto dalla galleria, pulsante "Modifica" su una riga.

**Architecture:** Solo interfaccia e logica di presentazione in `ui/draft` (più un'estrazione in `ui/amount`). La logica nuova sta in classi pure testate con JUnit/Robolectric (`Dictation`, `HoldGesture`, adattatore `DraftForm`); i composable la collegano. Motori, prompt, coda e database non cambiano.

**Tech Stack:** Kotlin, Jetpack Compose (Material 3), `android.speech.SpeechRecognizer`, `ActivityResultContracts.PickVisualMedia`, JUnit4 + Robolectric.

**Spec:** `docs/superpowers/specs/2026-12-06-moneta-bozza-ritocchi-design.md`

**Ramo:** `feat/moneta-bozza-ritocchi` (da `main`, dopo la 0.3.4). Esce come PATCH 0.3.5 (rilascio fuori da questo piano).

## Global Constraints

- Testi in italiano, asciutti, senza parentesi esplicative. Etichette esatte: "Galleria", "Tieni premuto per parlare", "Modifica bozza", "Fatto", "Righe", "Aggiungi riga", "Stop".
- Nessun permesso nuovo nel manifest; nessuna dipendenza nuova oltre AndroidX già presenti.
- Un solo modulo: la pagina di modifica della bozza usa `TransactionForm` (`ui/form/TransactionForm.kt`) senza cambiarne l'aspetto per le transazioni.
- Righe del modulo nella bozza: `CATEGORY`, `PLACE`, `ACCOUNT`, `WHEN`, `TAGS`. Niente `ITEM`, `NOTE`, `HIDE_AMOUNT`, `PICTURES`, `TIME_ZONE`.
- `Draft.time` è in **millisecondi**, `AmountUi.time` in **secondi** epoch: l'adattatore converte.
- Le persone (conti `category == 6`) non compaiono fra i conti del modulo.
- "Animazioni ridotte" (`UserPrefs.reducedMotion`) rispettata da microfono e lucchetto.
- Voce nel CHANGELOG sotto `## [Non rilasciato]` per ogni cambiamento visibile, scritta per chi usa l'app.
- Commit convenzionali in italiano con `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Verifica: `./gradlew :ezb-api:test :app:testDebugUnitTest :app:assembleDebug` (JDK 17). `grep`, non `rg`. Test instabile noto: `TransactionsViewModelTest.erroreHaIlMotivo`.

## Review Focus

1. **Android chiude l'ascolto a metà frase mentre il dito è giù** (pausa per pensare): il testo già detto resta e l'ascolto riparte. Test: Task 2, `fineFraseConDitoGiuRiapreEAccoda`.
2. **Riconoscimento sul telefono senza italiano** (il guasto del Realme): si passa al servizio di serie dopo il consenso, senza rifare il gesto. Test: Task 2, `linguaNonDisponibilePassaAlServizioDiSerie`.
3. **Dito sollevato prima che l'ascolto parta** (tocco brevissimo): nessun ascolto appeso, nessun errore mostrato. Test: Task 2, `rilascioPrimaDellAvvioNonLasciaAscoltoAperto`.
4. **Foto dalla galleria grande, ruotata o in formato non leggibile** (HEIC, PNG enorme): arriva dritta e ridotta, oppure un messaggio breve senza crash. Test: Task 1, `fotoRuotataArrivaDritta`, `fileIlleggibileDaNull`.
5. **Ora della bozza modificata dal modulo**: millisecondi/secondi non confusi, "Ieri" e "adesso" corretti. Test: Task 3, `oraConvertitaInSecondiEIndietro`.

---

### Task 1: "Modifica" su una riga e foto dalla galleria

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/ui/draft/DraftScreen.kt:176-182` (riga dei pulsanti)
- Modify: `app/src/main/kotlin/it/finanze/app/ui/draft/CaptureScreen.kt` (pulsante "Galleria")
- Create: `app/src/main/kotlin/it/finanze/app/ui/draft/PickedImage.kt`
- Test: `app/src/test/kotlin/it/finanze/app/PickedImageTest.kt` (Robolectric)
- Modify: `CHANGELOG.md`

**Interfaces:**
- Produces: `suspend fun loadPickedImage(resolver: ContentResolver, uri: Uri): ByteArray?` — legge l'immagine, applica la rotazione EXIF (`android.media.ExifInterface`, come `Ocr.kt`) e la passa a `compressForDraft(bitmap, rotationDegrees)` su `Dispatchers.Default`; null se non si decodifica.

- [ ] **Step 1: test che falliscono** in `PickedImageTest`:
  - `fotoRuotataArrivaDritta`: JPEG 400×200 con EXIF `ORIENTATION_ROTATE_90` scritto via content URI di prova → il JPEG restituito decodifica a 200×400.
  - `fotoGrandeRidotta`: 4000×3000 → lato lungo 2048 (`DRAFT_PHOTO_MAX_SIDE`).
  - `fileIlleggibileDaNull`: byte casuali → `null`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "it.finanze.app.PickedImageTest"` → FAIL (funzione assente).
- [ ] **Step 3:** implementare `loadPickedImage` (decodifica con `BitmapFactory` + `inSampleSize` così una foto enorme non esaurisce la memoria, poi `compressForDraft`).
- [ ] **Step 4:** in `CaptureScreen` un `TextButton`/`IconButton` "Galleria" (icona `Icons.Rounded.PhotoLibrary`) a sinistra dello scatto, anche quando manca il permesso della fotocamera; `rememberLauncherForActivityResult(PickVisualMedia())` con `PickVisualMediaRequest(ImageOnly)`; risultato → `loadPickedImage` → `onPhoto(bytes)`; null → testo "Non riesco a leggere questa foto." sotto i pulsanti.
- [ ] **Step 5:** in `DraftScreen` i pulsanti "Modifica" e "Conferma" con lo stesso `weight(1f)`, e il testo "Modifica" con `maxLines = 1, softWrap = false`.
- [ ] **Step 6:** CHANGELOG, Novità: "**Foto dalla galleria**: in Foto, "Galleria" ti fa scegliere uno scontrino già fotografato." Correzioni: ""Modifica" nella bozza non va più a capo."
- [ ] **Step 7:** test del passo 1 → PASS; verifica completa → BUILD SUCCESSFUL.
- [ ] **Step 8:** commit `feat(bozza): foto dalla galleria e Modifica su una riga`

### Task 2: Dettatura tieni-premuto con blocco e ripiego

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/draft/Dictation.kt` (logica pura)
- Create: `app/src/main/kotlin/it/finanze/app/ui/draft/HoldToTalk.kt` (gesto e microfono, composable)
- Modify: `app/src/main/kotlin/it/finanze/app/ui/draft/PhraseField.kt` (`PhraseSheet` usa `Dictation` e `HoldToTalk`; via il pulsante a scatto e l'avvio automatico)
- Modify: `app/src/main/kotlin/it/finanze/app/ui/insert/InsertScreen.kt:174` (`startVoice` → foglio con microfono in evidenza)
- Test: `app/src/test/kotlin/it/finanze/app/DictationTest.kt`, `app/src/test/kotlin/it/finanze/app/HoldGestureTest.kt`
- Modify: `CHANGELOG.md`

**Interfaces — Produces:**
- `sealed interface SpeechEvent { data object Ready; data class Partial(val text: String); data class Final(val text: String); data class Error(val code: Int) }`
- `interface SpeechEngine { fun start(onEvent: (SpeechEvent) -> Unit); fun stop(); fun cancel(); fun destroy() }` — l'implementazione reale avvolge `SpeechRecognizer` (italiano, `EXTRA_PARTIAL_RESULTS`, `EXTRA_PREFER_OFFLINE` solo per quello sul telefono); `Final` arriva da `onResults`, `Error` da `onError`.
- `data class DictationUi(val text: String, val partial: String, val listening: Boolean, val locked: Boolean, val askOnline: Boolean, val message: String?)`
- `class Dictation(onDevice: (() -> SpeechEngine)?, standard: (() -> SpeechEngine)?, onlineAccepted: Boolean = false)` con `val ui: StateFlow<DictationUi>` e i comandi `press()`, `lock()`, `release()`, `cancel()`, `stop()`, `answerOnline(accepted: Boolean)`, `setText(text: String)`, `close()`.
  - Sceglie `onDevice` se c'è, altrimenti `standard` (che chiede il consenso: `askOnline = true` finché non c'è `answerOnline(true)`).
  - Dito giù (o bloccato) e `Final`/`Error(ERROR_NO_MATCH | ERROR_SPEECH_TIMEOUT)` → accoda il testo e riavvia l'engine.
  - `Error(ERROR_LANGUAGE_NOT_SUPPORTED=12 | ERROR_LANGUAGE_UNAVAILABLE=13 | ERROR_CLIENT=5)` dall'engine sul telefono → passa a `standard` per il resto della vita dell'oggetto (consenso se serve) e riprende se il dito è ancora giù.
  - `release()` non bloccato → `stop()` sull'engine; il `Final` che arriva dopo si accoda; `listening = false`.
  - `cancel()` → `cancel()` sull'engine e scarta il testo di questa pressione (ripristina `text` com'era a `press()`).
  - Messaggi solo a dito alzato: `ERROR_NO_MATCH`/`ERROR_SPEECH_TIMEOUT` senza testo → "Non ho sentito nulla. Riprova."; rete → "Senza rete la dettatura non funziona."; permesso → "Serve il permesso del microfono."; altro dopo il ripiego → "La dettatura non è riuscita."
- `enum class HoldPhase { IDLE, HOLDING, LOCKED, CANCELLED }` e `fun nextHoldPhase(phase: HoldPhase, dragUpPx: Float, dragLeftPx: Float, lockPx: Float, cancelPx: Float): HoldPhase` (da `HOLDING`: `dragUpPx >= lockPx` → `LOCKED`, `dragLeftPx >= cancelPx` → `CANCELLED`, altrimenti resta). Soglie nel composable: 80 dp e 100 dp convertiti con la densità.

- [ ] **Step 1: test che falliscono** (`DictationTest`, con un `FakeSpeechEngine` che registra le chiamate e lascia emettere eventi):
  - `rilascioFermaEAccodaIlTesto`: press, Partial "due euro", release → engine.stop chiamato; Final "due euro per una monster" → `text == "due euro per una monster"`, `listening == false`.
  - `fineFraseConDitoGiuRiapreEAccoda`: press, Final "spritz", (dito ancora giù) → secondo `start`; Final "con Nicola", release, Final "" → `text == "spritz con Nicola"`.
  - `bloccatoRestaAttivoDopoIlRilascio`: press, lock, release → nessuno stop; `locked == true`; stop() → engine.stop.
  - `annullaScartaSoloQuestaDettatura`: setText("caffè"), press, Partial "e brioche", cancel → `text == "caffè"`, engine.cancel chiamato.
  - `linguaNonDisponibilePassaAlServizioDiSerie`: onDevice emette Error(13) subito dopo press → `askOnline == true`; answerOnline(true) → `start` sull'engine standard con dito ancora giù.
  - `nessunaParolaConDitoGiuNonEErrore`: press, Error(7) → nuovo start, `message == null`.
  - `nessunaParolaDopoRilascioDiceNonHoSentito`: press, release, Error(7) → `message == "Non ho sentito nulla. Riprova."`.
  - `rilascioPrimaDellAvvioNonLasciaAscoltoAperto`: press, release prima di Ready → engine.stop o cancel chiamato, `listening == false`, nessun messaggio.
  - `HoldGestureTest`: `bloccaOltreLaSoglia`, `annullaVersoSinistra`, `sottoLeSoglieResta`, `bloccatoNonTornaIndietro`.
- [ ] **Step 2:** i due test → FAIL (classi assenti).
- [ ] **Step 3:** implementare `Dictation`, `SpeechEvent`/`SpeechEngine`, `nextHoldPhase`, e l'engine reale `AndroidSpeechEngine(context, onDevice: Boolean)` in `Dictation.kt`.
- [ ] **Step 4:** test → PASS.
- [ ] **Step 5:** `HoldToTalk(ui: DictationUi, reducedMotion: Boolean, onPress, onLock, onRelease, onCancel, onStop)`: microfono rotondo 56 dp in basso a destra nel foglio; `pointerInput` con `awaitEachGesture` (giù → press + vibrazione breve `HapticFeedbackType.LongPress`; trascinamento → `nextHoldPhase`; su → release o nulla se bloccato); durante l'ascolto: punto rosso con il tempo trascorso "0:07", lucchetto sopra il microfono che si avvicina trascinando, "‹ Scorri per annullare" a sinistra; bloccato: il microfono diventa "Stop". Animazioni solo dissolvenze se `reducedMotion`.
- [ ] **Step 6:** `PhraseSheet`: il campo mostra `text` + `partial` in lettura durante l'ascolto; sotto, "Tieni premuto per parlare" quando non ascolta; il dialogo "Dettatura online" esistente si apre su `askOnline` e risponde con `answerOnline`; permesso chiesto al primo `press` senza permesso (poi serve una nuova pressione); `Dictation.close()` in `DisposableEffect`. Via `startVoice`/avvio automatico: da Inserisci "Voce" apre il foglio con il microfono in evidenza (parametro `highlightVoice: Boolean`).
- [ ] **Step 7:** CHANGELOG, Novità: "**Dettatura come nei messaggi**: tieni premuto il microfono per parlare e lascia per fermare; scorri in su per bloccarlo e tocca Stop quando hai finito, scorri a sinistra per annullare." Correzioni: "La dettatura non si ferma più subito con "La dettatura non è riuscita" sui telefoni senza l'italiano offline."
- [ ] **Step 8:** verifica completa → BUILD SUCCESSFUL. Commit `feat(bozza): dettatura tieni premuto con blocco e ripiego sul servizio di serie`

### Task 3: Modifica della bozza con il modulo dell'app

**Files:**
- Create: `app/src/main/kotlin/it/finanze/app/ui/amount/AmountChoicesLoader.kt` (estratto da `AmountViewModel`)
- Modify: `app/src/main/kotlin/it/finanze/app/ui/amount/AmountViewModel.kt:~440-468` (usa il loader; comportamento invariato)
- Create: `app/src/main/kotlin/it/finanze/app/ui/draft/DraftForm.kt` (adattatore puro)
- Create: `app/src/main/kotlin/it/finanze/app/ui/draft/DraftModifyScreen.kt`
- Create: `app/src/main/kotlin/it/finanze/app/ui/draft/DraftEdits.kt` (le funzioni pure spostate da `DraftEditScreen.kt`: `withLine`, `withShares`, `withPaidBy`, `withRole`, `addLine`, `removeLine`, `euroInput`, `parseEuroCents`, stessi nomi e firme)
- Delete: `app/src/main/kotlin/it/finanze/app/ui/draft/DraftEditScreen.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/shell/AppShell.kt:~485` (apre `DraftModifyScreen`)
- Test: `app/src/test/kotlin/it/finanze/app/DraftFormTest.kt`; `DraftEditTest.kt` resta verde senza modifiche alle asserzioni
- Modify: `CHANGELOG.md`

**Interfaces:**
- Consumes: `TransactionForm(ui: AmountUi, choices: AmountChoices, rows: Set<FormRow>, zone: ZoneId, now: () -> Long, actions: FormActions)`, `CategoryPickerSheet`, `RicercaNegozi`, `KeypadSheet` (come in `ui/edit/EditScreen.kt:147-190`), `RoleChipMenu`, `DraftViewModel.edit(transform: (Draft) -> Draft)`.
- Produces:
  - `fun amountChoicesFlow(db: FinanzeDatabase, kind: TxKind): Flow<AmountChoices>` — stesso calcolo di oggi in `AmountViewModel.choices` (conti usabili senza persone, albero e recenti del tipo, luoghi, gruppo luogo, sezioni tag).
  - `val DRAFT_ROWS: Set<FormRow> = setOf(FormRow.CATEGORY, FormRow.PLACE, FormRow.ACCOUNT, FormRow.WHEN, FormRow.TAGS)`
  - `fun draftFormUi(draft: Draft, choices: AmountChoices): AmountUi` — `kind = EXPENSE`; `categoryId/categoryName/category/categoryParentName` cercati in `choices.tree`; `selectedPlaceId = draft.placeTagId`, `placeName = draft.place`; `accountId`/`accountName` da `choices.accounts`; `time = draft.time?.div(1000)`; `selectedTags = draft.tagIds.toSet()`; `tagLimitReached` con il limite 10; campi non usati ai valori neutri (`item = ""`, `note = ""`, `canSave = true`, `editing = true`, `dirty = false`).
  - `fun draftFormActions(edit: ((Draft) -> Draft) -> Unit, onOpenCategory: () -> Unit, onOpenPlace: () -> Unit): FormActions` — `onAccount` → `accountId`; `onTime(s)` → `time = s?.times(1000)`; `onYesterday` → stessa ora di ieri nel fuso del telefono; `onToggleTag` aggiunge/toglie fino a 10; le altre azioni non fanno nulla. Categoria scelta → `categoryId`; negozio scelto → `placeTagId` + `place`; negozio nuovo → `place = nome`, `placeTagId = null`. Ogni modifica toglie il campo corrispondente da `Draft.uncertain`.
  - `@Composable fun DraftModifyScreen(ui: DraftUi, choices: AmountChoices, zone: ZoneId, onEdit: ((Draft) -> Draft) -> Unit, onDone: () -> Unit)`

- [ ] **Step 1: test che falliscono** in `DraftFormTest`:
  - `oraConvertitaInSecondiEIndietro`: `draft.time = 1_733_400_000_000` → `draftFormUi(...).time == 1_733_400_000`; `onTime(1_733_486_400)` → `draft.time == 1_733_486_400_000`; `onTime(null)` → `draft.time == null`.
  - `categoriaDellElencoConNome`: `categoryId` presente in `choices.tree` → `categoryName` e `categoryParentName` valorizzati; id assente → nome null.
  - `negozioNuovoSenzaTag`: scelta di un negozio nuovo "Bar Centrale" → `place == "Bar Centrale"`, `placeTagId == null`.
  - `tagFinoADieci`: con 10 tag, `onToggleTag(nuovo)` non aggiunge e `tagLimitReached == true`; `onToggleTag(esistente)` lo toglie.
  - `modificaTogliePersoIlSegnoDiIncerto`: `uncertain = {CATEGORY, ACCOUNT}`, `onAccount("a1")` → `uncertain == {CATEGORY}`.
  - `personeNonFraIConti`: `amountChoicesFlow` su un DB con un conto `category == 6` → assente da `accounts` (Robolectric con Room in memoria, come gli altri test del DB).
- [ ] **Step 2:** `--tests "it.finanze.app.DraftFormTest"` → FAIL.
- [ ] **Step 3:** estrarre `amountChoicesFlow` e farlo usare da `AmountViewModel`; `AmountViewModelTest` invariato e verde.
- [ ] **Step 4:** spostare le funzioni pure in `DraftEdits.kt`; implementare `DraftForm.kt`. Test del passo 1 e `DraftEditTest` → PASS.
- [ ] **Step 5:** `DraftModifyScreen`: barra "Modifica bozza" con "Fatto" (`onDone`); `LazyColumn` con il gruppo "Righe" nello stile dei gruppi di `TransactionForm` (righe: testo modificabile, importo che apre `KeypadSheet`, chip `RoleChipMenu` con quote/"Pagato da"/"Nuova persona" come oggi, elimina; in fondo "Aggiungi riga"), poi `TransactionForm(draftFormUi(...), choices, DRAFT_ROWS, zone, now, draftFormActions(...))`; i selettori come in `EditScreen`. Se `TransactionForm` scorre da sé e non si può annidare, rendere il gruppo "Righe" un primo elemento passato al modulo tramite un parametro `header: @Composable () -> Unit = {}` aggiunto a `TransactionForm` (predefinito vuoto: le transazioni non cambiano).
- [ ] **Step 6:** `AppShell` apre `DraftModifyScreen` dove oggi apre `DraftEditScreen` (anche dal "Scegli la categoria" della conferma), con `amountChoicesFlow(db, TxKind.EXPENSE)` raccolto lì; eliminare `DraftEditScreen.kt`.
- [ ] **Step 7:** CHANGELOG, Novità: "**Modifica della bozza rifatta**: ha lo stesso aspetto dell'inserimento dettagliato, con le righe in cima e sotto categoria, negozio, conto, data e tag."
- [ ] **Step 8:** verifica completa → BUILD SUCCESSFUL. Commit `feat(bozza): modifica della bozza con il modulo dell'app`

---

## Prova sul telefono (dopo il rilascio 0.3.5)

1. Foto → Galleria → uno scontrino già fotografato, anche ruotato: arriva dritto, poi il foglio della frase.
2. "Modifica" e "Conferma" in fondo alla bozza: nessuno va a capo.
3. Voce: tieni premuto, parla con una pausa a metà, lascia: tutto il testo c'è. Tieni premuto, scorri in su, alza il dito, parla, Stop. Scorri a sinistra: il testo di quella dettatura sparisce. Prima volta senza italiano offline: chiede "Dettatura online" e poi funziona.
4. Modifica della bozza: aspetto come "+ Importo → Dettagli"; cambia categoria, negozio nuovo, conto, data "Ieri", tag; il riepilogo si aggiorna; "Conferma" senza categoria apre Modifica.

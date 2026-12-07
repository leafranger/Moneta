# Ritocchi dei Debiti (0.4.1) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ritocchi della scheda Debiti e della pagina della persona, scelta "Debito" nella riga Conto del modulo, ed eliminazione di una persona (con o senza storico), anche offline.

**Architecture:** Le parti di sola UI (Task 1–3) cambiano composable, `People.kt`, `UserPrefs` e `AmountViewModel`. L'eliminazione (Task 4) segue lo schema locale + coda già usato per le persone: una nuova operazione `delete_account` in coda, la persona nascosta in locale finché l'operazione è attiva, la pulizia sul server fatta da `PushSync`. Task 5 collega le finestre di conferma.

**Tech Stack:** Kotlin, Jetpack Compose Material 3, Room, OkHttp + kotlinx.serialization (`ezb-api`), JUnit + Robolectric + `FakeServer`, JDK 17.

**Spec:** `docs/superpowers/specs/2026-12-07-moneta-debiti-ritocchi-design.md` (parte da `docs/superpowers/specs/2026-12-06-moneta-fase3b2-debiti-design.md`).

## Global Constraints

- Segno: saldo mostrato = − saldo del server; negativo = "ti deve", positivo = "gli devi" (`shownBalance` in `domain/People.kt`). Non cambia.
- Testi dell'app in italiano, esattamente come scritti in questo piano.
- Ogni task aggiunge le sue voci in `CHANGELOG.md` sotto `## [Non rilasciato]` (`### Novità` / `### Correzioni`), scritte per chi usa l'app.
- Commit convenzionali in italiano, con `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` in fondo.
- Verifica: `./gradlew :ezb-api:test :app:testDebugUnitTest` e `./gradlew :app:assembleDebug` (JDK 17).
- Non toccare `scripts/UpdateAppWirelessDebug.ps1` (non tracciato). Nessun segreto, dominio o token nel codice, nei test o nei messaggi.
- Server: ezBookkeeping v2.2.0. Sorgente di riferimento: `C:/Users/mirko/AppData/Local/Temp/claude/e381caccc15bbedd/bb811acf-9f77-4ef7-81c7-2daabc6891e7/scratchpad/ezb220/ezbookkeeping-2.2.0`. Codici di errore: `Categoria*100000 + Sottocategoria*1000 + Indice`. "account is in use and cannot be deleted" = **204013**, "account not found" = **204001**.

## Review Focus

1. Persona con movimenti solo più vecchi della finestra del telefono (60 giorni): l'eliminazione semplice viene rifiutata dal server (204013). Ci si aspetta un messaggio chiaro, e alla volta dopo il cestino deve proporre "Elimina storico", senza ripetere l'errore. Test in Task 4.
2. Eliminazione offline e poi un download prima dell'invio: la persona non deve ricomparire finché `delete_account` è in coda. Test in Task 4.
3. Un movimento della persona in invio (`processing`) al momento dell'eliminazione: niente cambia e l'utente legge "Invio in corso: riprova tra poco". Test in Task 4.
4. Persona mai arrivata sul server, con movimenti e icona in coda: tutto sparisce dal telefono, nessuna chiamata al server, l'immagine in attesa viene cancellata. Test in Task 4.
5. Trasferimenti nella pulizia sul server: le due gambe possono comparire tutte e due nell'elenco. Una seconda eliminazione che risponde "non trovata" vale come già fatta, non come errore. Test in Task 4.

---

### Task 1: Scheda Debiti — card senza parole, occhio per i saldi a 0, ordine più piccolo, swipe

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/domain/People.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/prefs/UserPrefs.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/accounts/DebtsTab.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/accounts/AccountsScreen.kt`
- Test: `app/src/test/kotlin/it/finanze/app/PeopleTest.kt`, `app/src/test/kotlin/it/finanze/app/UserPrefsTest.kt`

**Interfaces:**
- Produces: `fun people(accounts: List<AccountEntity>, order: PeopleOrder, hideSettled: Boolean = false): List<PersonRow>`; `UserPrefs.hideSettledPeople: Boolean` (chiave `"hide_settled_people"`, predefinito `true`).

- [ ] **Step 1: Test che falliscono**
  - `PeopleTest.nascondeIPari`: con persone a −5 €, 0 € e +3 €, `people(…, BALANCE, hideSettled = true)` dà solo −5 e +3, nell'ordine. Con `hideSettled = false` ci sono tutte e tre.
  - `UserPrefsTest.nascondePariDiSerie`: `hideSettledPeople` è `true` su prefs vuote. Dopo `= false` vale `false`, anche in una nuova istanza.
- [ ] **Step 2:** Esegui `./gradlew :app:testDebugUnitTest --tests "*PeopleTest*" --tests "*UserPrefsTest*"`: FAIL (parametro o proprietà mancante).
- [ ] **Step 3: Implementa**
  - `people(…, hideSettled)`: il filtro su `shownCents != 0L` viene applicato prima dell'ordinamento.
  - `hideSettledPeople`: stesso schema di `peopleOrder`, compreso `_changes.value++`.
  - `DebtsTab`:
    - la card mostra icona, nome e saldo con segno, **senza** `balanceWords` né altre parole;
    - in alto, sulla stessa riga del selettore d'ordine, a destra, c'è un `IconButton` a occhio. Con `hideSettled = true` mostra `Icons.Rounded.VisibilityOff` con contentDescription `"Mostra le persone in pari"`; con `false` mostra `Icons.Rounded.Visibility` con `"Nascondi le persone in pari"`;
    - il selettore Saldo / A–Z è più compatto: altezza minima 32 dp invece di 48 dp e testo `labelMedium`. Se oggi usa `PillTabs`, aggiungi a `PillTabs` un parametro `compact: Boolean = false` invece di copiarlo;
    - se tutte le persone sono nascoste perché in pari, al posto dell'elenco compare `EmptyState` con titolo `"Tutti in pari"` e testo `"Le persone a 0 € sono nascoste: tocca l'occhio per vederle."`;
    - la scelta passa da `AccountsScreen`, come `ordine`/`onOrder`, e si salva in `prefs.hideSettledPeople`.
  - `AccountsScreen`:
    - le pagine Conti e Debiti stanno in un `HorizontalPager` con 2 pagine. Lo stato del pager e la pillola selezionata restano allineati in tutte e due le direzioni: toccare la pillola fa `animateScrollToPage`, lo swipe cambia la pillola;
    - "Ricorrenze" resta una pillola spenta e non è una pagina;
    - la pagina iniziale si ricorda con `rememberSaveable` come oggi.
- [ ] **Step 4:** Esegui di nuovo gli stessi test: PASS. Poi `./gradlew :app:assembleDebug`: BUILD SUCCESSFUL.
- [ ] **Step 5:** In CHANGELOG, `### Novità`: "Debiti: le persone a 0 € si nascondono con l'occhio (di serie nascoste), e da Conti si passa a Debiti con uno swipe." In `### Correzioni`: "Debiti: le card mostrano solo il nome e il saldo, e il selettore Saldo / A–Z è più piccolo."
- [ ] **Step 6:** Commit `feat(debiti): occhio per i saldi a 0, card più pulite e swipe tra Conti e Debiti`.

### Task 2: Pagina della persona — parole sopra il numero, colori dei pulsanti, Segna debito su una riga sua

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/domain/People.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/people/PersonScreen.kt`
- Test: `app/src/test/kotlin/it/finanze/app/PeopleTest.kt`

**Interfaces:**
- Produces: `fun balanceLabel(shown: Long): String`, che dà `"Ti deve"` (shown < 0), `"Gli devi"` (shown > 0) e `"In pari"` (0).

- [ ] **Step 1: Test** `PeopleTest.etichettaDelSaldo`: `balanceLabel(-500) == "Ti deve"`, `balanceLabel(350) == "Gli devi"`, `balanceLabel(0) == "In pari"`.
- [ ] **Step 2:** Esegui `./gradlew :app:testDebugUnitTest --tests "*PeopleTest*"`: FAIL.
- [ ] **Step 3: Implementa** `balanceLabel`. In `PersonScreen`:
  - **Etichetta:** sopra il saldo c'è `balanceLabel(shown)` in piccolo (`labelMedium`, `onSurfaceVariant`).
  - **Saldo:** il numero ha il segno e compare una volta sola. Sotto non resta nessuna frase con l'importo.
  - **Pulsanti:**
    - "Debito" ha lo sfondo rosso `MaterialTheme.colorScheme.error` e il testo `onError`;
    - "Credito" ha lo sfondo lime `MaterialTheme.colorScheme.secondary` e il testo `onSecondary`;
    - i due stanno affiancati su una riga;
    - "Segna debito" sta sulla riga sotto, a tutta larghezza, come `Button` con i colori predefiniti, cioè il viola primario.
  - **`balanceWords`:** se dopo i Task 1 e 2 non lo usa più nessuno, rimuovilo insieme ai suoi test.
- [ ] **Step 4:** Test di nuovo: PASS. `./gradlew :app:assembleDebug`: BUILD SUCCESSFUL.
- [ ] **Step 5:** In CHANGELOG, `### Correzioni`: "Pagina della persona: "Ti deve" / "Gli devi" sopra il saldo, senza ripetere il numero. Debito è rosso, Credito lime, e Segna debito ha una riga sua."
- [ ] **Step 6:** Commit `feat(debiti): pagina della persona più chiara`.

### Task 3: "Debito" nella riga Conto del modulo, via la riga che copriva la conferma

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/ui/form/TransactionForm.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/amount/AmountScreen.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/amount/AmountViewModel.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/edit/EditScreen.kt`
- Test: `app/src/test/kotlin/it/finanze/app/AmountViewModelTest.kt`, `app/src/test/kotlin/it/finanze/app/TransactionFormTest.kt` (se ha test di composizione del modulo)

**Interfaces:**
- Consumes: `PersonSearch` (`ui/amount/PersonSearch.kt`), `AmountViewModel.selectDebtPerson`/`addDebtPerson`, `AmountUi.debtPersonName/debtPersonId/debtPeople/debtRecent`.
- Produces: `FormActions.onOpenDebt: () -> Unit`; `AmountViewModel.formActions(onOpenCategory, onOpenPlace, onOpenDebt)`.

- [ ] **Step 1: Test** `AmountViewModelTest.contoTogliePersona`: in un'uscita, dopo `selectDebtPerson(alberto)`, `setAccount(cash)` porta `ui.debtPersonId` e `ui.debtPersonName` a `null` e `ui.accountId == cash`.
- [ ] **Step 2:** Esegui `./gradlew :app:testDebugUnitTest --tests "*AmountViewModelTest*"`: FAIL, perché oggi `setAccount` lascia la persona.
- [ ] **Step 3: Implementa**
  - **`setAccount`:** toglie anche `debtPersonId`.
  - **`AmountScreen`:** via il blocco "Chip Debito" con `CellaLuogo` sotto `PulsanteDettagli`. Il foglio `PersonSearch` resta, aperto da `onOpenDebt`.
  - **`TransactionForm`, gruppo "Conto"** (solo se il tipo non è trasferimento):
    - sostituisce il ramo `ui.debtPersonName != null` con la riga di scelte di sempre (`Scelte(choices.accounts, …)`), senza nessun conto selezionato quando c'è una persona;
    - **solo per le uscite**, aggiunge in coda un `MonetaChip` con icona `Icons.Rounded.Person`, testo `"Debito"` oppure `"Debito · <nome>"` e `selected = ui.debtPersonName != null`, che chiama `actions.onOpenDebt`;
    - estendi `Scelte` con uno slot finale invece di duplicarlo.
  - **`EditScreen`:** ospita `PersonSearch` come `AmountScreen`, con gli stessi `vm.selectDebtPerson`/`vm.addDebtPerson`, e passa `onOpenDebt`.
- [ ] **Step 4:** Test di nuovo, poi tutta la suite `./gradlew :app:testDebugUnitTest` e `./gradlew :app:assembleDebug`: PASS / BUILD SUCCESSFUL.
- [ ] **Step 5:** In CHANGELOG, `### Correzioni`: "\"+ Importo\": il pulsante di conferma si vede di nuovo. \"Debito\" ora è una scelta nella riga Conto dei Dettagli e della pagina Modifica, solo per le uscite, e apre l'elenco delle persone."
- [ ] **Step 6:** Commit `fix(importo): Debito nella riga Conto e conferma di nuovo visibile`.

### Task 4: Eliminare una persona — dati locali, coda e server

**Files:**
- Modify: `ezb-api/src/main/kotlin/it/finanze/ezb/EzbClient.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/data/remote/RemoteSource.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/data/local/Entities.kt` (solo `OutboxOp`)
- Modify: `app/src/main/kotlin/it/finanze/app/data/local/LocalWriter.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/sync/PushSync.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/sync/PullSync.kt`
- Test: `ezb-api/src/test/kotlin/it/finanze/ezb/EzbClientWriteTest.kt`, `EzbClientReadTest.kt`, `app/src/test/kotlin/it/finanze/app/LocalWriterTest.kt`, `PushSyncTest.kt`, `PullSyncTest.kt`, `FakeServer.kt`

**Interfaces:**
- Produces:
  - `EzbClient.deleteAccount(id: String)`, che fa `POST accounts/delete.json` con corpo `{"id": "<id>"}` (come `idBody`) e risposta `Boolean`;
  - `EzbClient.transactionsOfAccount(id: String): List<TransactionDto>`, che fa `GET transactions/list/all.json` con `account_ids=<id>`. Verifica nel sorgente v2.2.0 (`TransactionListAllHandler`) quali tempi servono per avere tutto lo storico, e scrivilo nel KDoc;
  - le stesse due funzioni in `RemoteSource` / `RemoteWriter`;
  - `OutboxOp.DELETE_ACCOUNT = "delete_account"`, con `opOrder` 7, dopo tutto il resto;
  - `sealed interface PersonDeleteResult { Deleted; data class HasMovements(val count: Int); Busy; NotFound; Failed }`;
  - `suspend fun LocalWriter.deletePerson(id: String, withHistory: Boolean): PersonDeleteResult`;
  - `data class PersonMovements(val count: Int, val olderOnServer: Boolean)` e `suspend fun LocalWriter.personMovements(id: String): PersonMovements?`. Sola lettura, null se la persona non c'è. `count` conta i movimenti come al punto 2; `olderOnServer` è la condizione "riga failed per in uso" del punto 3. `deletePerson` usa la stessa logica.

**Comportamento di `deletePerson`** (tutto in una transazione Room, con `currentAccountId` sull'id):
1. Se la persona non c'è, o non è di categoria persona, il risultato è `NotFound`.
2. I movimenti sono le transazioni locali visibili con la persona come conto di origine o di arrivo, escluse quelle di tipo `MODIFY_BALANCE` e quelle già in coda per l'eliminazione.
3. Il risultato è `HasMovements(count)` senza cambiare nulla se `!withHistory` e:
   - ci sono movimenti, **oppure**
   - c'è una riga `delete_account` `failed` per quella persona, con l'errore "in uso" (Review Focus 1). In quel caso `count` sono i movimenti locali, anche 0.
4. Se un movimento ha la riga di coda `processing`, il risultato è `Busy` senza cambiare nulla.
5. **Persona mai arrivata sul server** (`account.pending`):
   - toglie in locale i suoi movimenti con `removeLocal`;
   - toglie le righe di coda `create_account`, `update_account` e `upload_icon`, e cancella l'immagine in attesa come fa `discardPendingIcon`;
   - toglie il conto;
   - il risultato è `Deleted`.
6. **Persona sul server:**
   - per ogni movimento, quelli mai inviati si tolgono con `removeLocal`, gli altri vanno in coda con lo stesso percorso di `delete(localId)`. Così i saldi dei conti usati si aggiornano subito tramite `pendingDeltas`;
   - toglie le righe `update_account` e `upload_icon` ancora attive;
   - marca la persona `hidden = true` in locale, così sparisce da Debiti e da "+ Importo";
   - accoda `delete_account` con `entityId` = id della persona e `clientSessionId = "purge"` se `withHistory`, altrimenti `null`. Documenta questo uso nel KDoc di `OutboxEntity.clientSessionId`;
   - il risultato è `Deleted`.

**`PushSync.pushAccountDelete`:**
- **Ordine:** aspetta che non ci siano più righe `delete_transaction` attive sui movimenti della persona. Così l'ordine è garantito anche se `opOrder` non bastasse.
- **Pulizia, solo con `"purge"`:** chiede `transactionsOfAccount(id)` ed elimina con `deleteTransaction` ogni transazione che non sia `MODIFY_BALANCE`. Un 204001 o un "transaction not found" su una gamba già eliminata vale come fatto (Review Focus 5). Verifica nel sorgente il codice di "transaction not found".
- **Eliminazione:** poi chiama `deleteAccount(id)`. "account not found" (204001) vale come fatto.
- **Se riesce:** toglie il conto dal database locale, insieme alle transazioni locali che lo usano ancora, e chiude la riga.
- **204013 senza `purge`:** la riga diventa `failed` con il messaggio `"«<nome>» ha movimenti sul server più vecchi di quelli sul telefono: eliminala di nuovo e scegli Elimina storico."`.
- **Altri errori:** seguono gli esiti già in uso (`outcome`, `interrupted`). L'etichetta è `"Persona «<nome>»"`.

**`PullSync.keepLocalEdits`:** una persona con `delete_account` `pending` o `processing` resta `hidden = true`. Con la riga `failed` torna come la vuole il server.

- [ ] **Step 1: Test che falliscono**
  - **`EzbClientWriteTest.deleteAccount`:** il corpo inviato è `{"id":"42"}` su `accounts/delete.json`.
  - **`EzbClientReadTest.transactionsOfAccount`:** la query contiene `account_ids=42`.
  - **`LocalWriterTest`:**
    - `eliminaPersonaSenzaMovimenti`: il risultato è `Deleted`, c'è una riga `delete_account` e la persona è `hidden`;
    - `personaConMovimentiChiedeStorico`: il risultato è `HasMovements(2)` e il database resta com'era;
    - `eliminaConStorico`: un movimento inviato finisce in coda come `delete_transaction`, uno mai inviato sparisce, e il saldo mostrato di Cash cambia subito;
    - `eliminaPersonaLocale`: persona `local-acc:` con movimento e icona in coda; non resta nulla e l'immagine `pending-` è cancellata;
    - `movimentoInInvioDaBusy`: il risultato è `Busy`;
    - `rifiutoInUsoChiedeStorico`: con una riga `delete_account` `failed` per "in uso", `deletePerson(id, false)` dà `HasMovements(0)` e `personMovements(id)` dà `PersonMovements(0, olderOnServer = true)`.
  - **`PushSyncTest`** (con `FakeServer` esteso per `accounts/delete.json` e `account_ids`):
    - `eliminaPersonaSulServer`: il conto sparisce dal server e dal database locale;
    - `purgeEliminaStoricoVecchio`: una transazione sul server che il telefono non ha viene eliminata, poi il conto;
    - `gambaGiaEliminataNonEErrore`;
    - `inUsoSenzaPurgeFallisceConMessaggio`: la riga è `failed` e `lastError` contiene "Elimina storico";
    - `eliminazioneAspettaIMovimenti`.
  - **`PullSyncTest.personaInEliminazioneResta`:** con `delete_account` `pending`, dopo il download la persona è ancora `hidden`; con la riga `failed` torna visibile.
- [ ] **Step 2:** Esegui `./gradlew :ezb-api:test :app:testDebugUnitTest --tests "*LocalWriterTest*" --tests "*PushSyncTest*" --tests "*PullSyncTest*"`: FAIL.
- [ ] **Step 3:** Implementa come descritto sopra.
- [ ] **Step 4:** Tutta la suite `./gradlew :ezb-api:test :app:testDebugUnitTest`: PASS.
- [ ] **Step 5:** Nessuna voce di changelog qui: la scrive Task 5.
- [ ] **Step 6:** Commit `feat(debiti): eliminazione delle persone, con o senza storico, anche offline`.

### Task 5: Cestino e finestre di conferma

**Files:**
- Modify: `app/src/main/kotlin/it/finanze/app/ui/people/PersonEditScreen.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/people/PersonEditViewModel.kt`
- Modify: `app/src/main/kotlin/it/finanze/app/ui/shell/AppShell.kt`
- Test: `app/src/test/kotlin/it/finanze/app/PersonEditViewModelTest.kt`

**Interfaces:**
- Consumes: `LocalWriter.deletePerson`, `PersonDeleteResult` (Task 4).
- Produces:
  - `PersonEditViewModel.askDelete()`, `confirmDelete()`, `confirmHistory()`, `dismissDelete()`;
  - `PersonEditUi.deleteStep: DeleteStep?`, con `sealed interface DeleteStep { Simple; HasMovements(count: Int); History(count: Int) }`;
  - `PersonEditUi.deleted: Boolean`.

**Flusso:**
- **Cestino:** il cestino (`Icons.Rounded.Delete`, contentDescription `"Elimina persona"`) sta nella barra in alto della pagina di modifica della persona, che si apre con la matita. Solo per una persona esistente, non per "Nuova persona".
- **Cosa fa il tocco:** `askDelete()` legge `writer.personMovements(id)` e non scrive nulla. Il risultato è `Simple` se `count == 0 && !olderOnServer`, altrimenti `HasMovements(count)`.
- **Finestre:** sono `AlertDialog` con questi testi esatti:
  1. **Senza movimenti:**
     - titolo `"Eliminare <nome>?"`;
     - testo `"La persona sparisce da Moneta e da ezBookkeeping."`;
     - pulsanti `"Annulla"` e `"Elimina"` (rosso, `colorScheme.error`), che chiama `deletePerson(id, false)`.
  2. **Con movimenti:**
     - titolo `"<nome> ha dei movimenti"`;
     - testo `"Eliminali prima dallo storico."`;
     - pulsanti `"Annulla"` ed `"Elimina storico"`, che apre la finestra 3.
  3. **Storico:**
     - titolo `"Eliminare lo storico di <nome>?"`;
     - testo `"Spariscono tutti i movimenti di <nome>, anche quelli che il telefono non mostra, e poi la persona. I saldi dei conti usati (per esempio Cash) cambiano e le spese \"Segna debito\" escono dalle uscite. Non si può annullare."`. Se il numero di movimenti sul telefono è maggiore di 0, la prima frase diventa `"Spariscono tutti i movimenti di <nome> (<n> sul telefono, più quelli che il telefono non mostra) e poi la persona."`;
     - pulsanti `"Annulla"` ed `"Elimina"` (rosso), che chiama `deletePerson(id, true)`.
- **Esiti:**
  - con `Deleted`, `deleted = true`: AppShell chiude la pagina di modifica e la pagina della persona e torna su Conti → Debiti;
  - con `Busy`, il messaggio è `"Invio in corso: riprova tra poco"`;
  - con `Failed` o `NotFound`, il messaggio è `"Non è stato possibile eliminare la persona"`.

- [ ] **Step 1: Test** `PersonEditViewModelTest`:
  - `cestinoSenzaMovimentiChiedeConferma`: `deleteStep == Simple` e la persona c'è ancora;
  - `confermaElimina`: `deleted == true` e c'è la riga `delete_account`;
  - `conMovimentiDueConferme`: dopo `askDelete()` lo stato è `HasMovements(2)`, dopo `confirmHistory()` è `History(2)`, e solo dopo `confirmDelete()` la persona è eliminata con `purge`;
  - `annullaNonCambiaNulla`.
- [ ] **Step 2:** Esegui `./gradlew :app:testDebugUnitTest --tests "*PersonEditViewModelTest*"`: FAIL.
- [ ] **Step 3:** Implementa.
- [ ] **Step 4:** Tutta la suite e `./gradlew :app:assembleDebug`: PASS / BUILD SUCCESSFUL.
- [ ] **Step 5:** In CHANGELOG, `### Novità`: "Eliminare una persona: nella sua pagina di modifica c'è il cestino. Se ha dei movimenti, Moneta lo dice e con \"Elimina storico\" li elimina insieme alla persona, dopo una seconda conferma. Funziona anche senza rete." In `### Da sapere`: "Eliminare lo storico di una persona cambia i saldi dei conti usati e toglie le sue spese \"Segna debito\" dalle uscite. Non si può annullare."
- [ ] **Step 6:** Commit `feat(debiti): cestino e conferme per eliminare una persona`.

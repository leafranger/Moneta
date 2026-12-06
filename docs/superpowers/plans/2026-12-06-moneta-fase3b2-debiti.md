# Moneta fase 3b.2 — Debiti: piano di implementazione

> **Per chi esegue:** SOTTO-SKILL OBBLIGATORIA: superpowers:subagent-driven-development (consigliata) o superpowers:executing-plans, un task alla volta. I passi usano le caselle (`- [ ]`).

**Obiettivo:** la scheda Debiti in Conti. Contiene l'elenco delle persone con il saldo e la pagina di ogni persona, con storico, Debito, Credito, Segna debito e modifica. Le persone si creano dall'app con colore e icona, anche personalizzati. Il chip "Debito" sta in "+ Importo". Ogni saldo comprende i movimenti ancora in coda. La bozza usa la stessa convenzione del segno.

**Architettura:** una persona resta un conto ezBookkeeping di categoria 6 (Credito). Tutto passa dal `LocalWriter` e dalla coda (`outbox`), che riceve due operazioni nuove: `update_account` e `upload_icon`. Il saldo mostrato si calcola così: saldo del server + effetto delle transazioni non confermate. Quando `PushSync` conferma una transazione, ne scrive l'effetto nel saldo locale, finché il pull successivo non lo sovrascrive. La convenzione del segno (saldo mostrato = − saldo del server) vive in un solo file di dominio.

**Tecnologie:** Kotlin, Jetpack Compose (Material 3), Room (database 6 → 7), OkHttp, kotlinx.serialization, JUnit + Robolectric (i test esistenti), il `FakeServer` dei test.

**Spec:** `docs/superpowers/specs/2026-12-06-moneta-fase3b2-debiti-design.md`. Leggila prima di ogni task: questo piano la presuppone.

## Vincoli globali

- Convenzione del segno (spec §3): **saldo mostrato = − saldo del server**; negativo = "ti deve", positivo = "gli devi", 0 = "in pari". Colori: ti deve → `MaterialTheme.colorScheme.secondary` (lime); gli devi → `MonetaColors.DebtText` (arancio); in pari → `onSurfaceVariant`. Mai il colore senza le parole.
- Importi: `formatCents(cents, signed = true)` (meno tipografico U+2212, "+" per i positivi, nessun segno per 0).
- Testi in italiano, brevi, seconda persona, come nella spec. Nessun segreto, token o URL firmato nei log.
- Server: ezBookkeeping **v2.2.0**. Valori verificati sul sorgente del tag:
  - `POST accounts/modify.json` (`AccountModifyRequest`): obbligatori `id`, `name` (max 64), `category`, `icon` (≥1, stringa), `iconType` (0–1), `color` (6 cifre esadecimali), `comment` (max 255), `hidden` (bool, non puntatore: va rimandato com'è). `balance`/`balanceTime` **vietati** (`ErrNotSupportedChangeBalance`); `currency` si omette.
  - `GET accounts/get.json?id=`.
  - `POST custom_icons/upload.json`, multipart, campo `icon`, solo **PNG**, al massimo **256×256 px**, con la sessione. La risposta ha la forma di `CustomIconDto`.
- Sempre offline: ogni scrittura va prima nel database locale e nella coda.
- Persona nuova: icona predefinita **`"900"`** (`user-friends`, l'unica icona "persona" in `ALL_ACCOUNT_ICONS`), colore predefinito **`FFFFFF`**. Valgono anche per le persone create dalla bozza: sostituiscono `PERSON_ICON = "1"` e `PERSON_COLOR = "000000"` in `PushSync`.
- Colore `000000` o non valido: si mostra bianco.
- Test: `./gradlew :ezb-api:test :app:testDebugUnitTest` e `./gradlew :app:assembleDebug` (JDK 17). Test instabili noti, da non scambiare per regressioni: `TransactionsViewModelTest.erroreHaIlMotivo`, `AmountViewModelTest.figliaDiPrincipaleNascostaNonSiSceglie`, `AmountViewModelTest.categorieDelTipoGiusto`.
- Commit: Conventional Commits in italiano con il piè `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Non toccare `scripts/UpdateAppWirelessDebug.ps1` (non tracciato). Niente push né merge.

## Attenzione per la revisione

1. **Doppio conteggio alla conferma:** tra l'invio e il pull successivo, il saldo non deve contare due volte lo stesso movimento, né perderlo (Task 2).
2. **Modifica in coda di una transazione già sul server:** l'effetto è nuovo − vecchio. Se il conto cambia (Cash → PostePay), il vecchio torna su Cash e il nuovo va su PostePay (Task 2).
3. **Nome doppio:** "alberto", " Alberto " e "Albertò" collidono con "Alberto", anche se è nascosto sul server o ancora in coda (Task 4).
4. **Persona in coda modificata prima dell'invio:** nessuna `update_account` per un conto `pending`. La creazione porta i valori nuovi (Task 4).
5. **Icona personalizzata senza sessione o senza rete:** l'immagine resta in coda. Creazione e modifica aspettano l'icona e poi partono, senza perdere né la persona né l'immagine (Task 5).

---

### Task 1: Database 7, icone e colori dei conti, nuove chiamate al server

**File:**
- Modifica: `app/src/main/kotlin/it/finanze/app/data/local/Entities.kt` (`AccountEntity`, `OutboxOp`)
- Modifica: `app/src/main/kotlin/it/finanze/app/data/local/FinanzeDatabase.kt` (versione 7, `MIGRATION_6_7`)
- Modifica: `app/src/main/kotlin/it/finanze/app/data/remote/Mappers.kt` (`AccountDto.toEntity`)
- Modifica: `ezb-api/src/main/kotlin/it/finanze/ezb/dto/AccountDto.kt`, `ezb-api/src/main/kotlin/it/finanze/ezb/EzbClient.kt`, `ezb-api/src/main/kotlin/it/finanze/ezb/EzbSessionClient.kt`
- Test: `app/src/test/kotlin/it/finanze/app/MigrationTest.kt`, `MappersTest.kt`, i test di `ezb-api` sul client (stesso stile di quelli che esistono)

**Interfacce:**
- Produce:
  - `AccountEntity` con `icon: String = ""`, `iconType: Int = 0` e `color: String = ""`, in coda ai campi attuali.
  - `OutboxOp.UPDATE_ACCOUNT = "update_account"` e `OutboxOp.UPLOAD_ICON = "upload_icon"`.
  - `AccountModifyDto(id: String, name: String, category: Int, icon: String, iconType: Int, color: String, comment: String, hidden: Boolean, clientSessionId: String = "")`.
  - `EzbClient.account(id: String): AccountDto` (`accounts/get.json`) e `EzbClient.modifyAccount(req: AccountModifyDto): AccountDto`.
  - `EzbSessionClient.uploadCustomIcon(png: ByteArray, clientSessionId: String? = null): CustomIconDto`: multipart, campo `icon`, nome file `icon.png`, mime `image/png`.
  - `AccountCreateDto` invariato (ha già `balance`, `balanceTime`, `icon`, `iconType`, `color`).

- [ ] **Passo 1: test che falliscono.** Ce ne sono quattro:
  - `MigrationTest.da6a7AggiungeIconaEColoreDeiConti`: un conto inserito in v6 dopo la migrazione ha `icon == ""`, `iconType == 0` e `color == ""`.
  - `MappersTest.contoPortaIconaEColore`: `AccountDto(icon = "900", iconType = 0, color = "FFFFFF", …).flatten()[0]` ha gli stessi tre valori.
  - Sul client: `modifyAccount` invia un JSON senza le chiavi `balance`, `balanceTime` e `currency`, con `hidden` presente e `"id"` come stringa.
  - `uploadCustomIcon` invia un multipart con la parte `icon` e `filename="icon.png"`.
- [ ] **Passo 2:** `./gradlew :ezb-api:test :app:testDebugUnitTest --tests "*MigrationTest*" --tests "*MappersTest*"` → FALLISCE.
- [ ] **Passo 3: implementazione.**
  - `MIGRATION_6_7`: tre `ALTER TABLE accounts ADD COLUMN …` con i default `''`, `0` e `''` NOT NULL. Va aggiunta in coda a `MIGRATIONS`.
  - Il commento della v6 in `FinanzeDatabase` si estende alla v7 (fase 3b.2).
  - `uploadCustomIcon` usa `http.postMultipart` come `uploadPicture`. Prima di scriverlo, leggi `pkg/api/user_custom_icons.go` del tag v2.2.0 per sapere se accetta `clientSessionId` come campo del form, e annota l'esito in KDoc come per `uploadPicture`.
  - Leggi anche `AccountCreateHandler` in `pkg/api/accounts.go`: se con `balance` diverso da 0 `balanceTime` è obbligatorio, e se `iconType = 1` è accettato. Annota l'esito in KDoc su `AccountCreateDto`.
- [ ] **Passo 4:** stesso comando → PASSA, poi la suite intera.
- [ ] **Passo 5: commit** `feat(debiti): icona e colore dei conti, modifica conto e caricamento icone sul server`.

### Task 2: Saldo con i movimenti in coda

**File:**
- Crea: `app/src/main/kotlin/it/finanze/app/domain/PendingBalances.kt`
- Crea: `app/src/main/kotlin/it/finanze/app/data/local/Balances.kt`
- Modifica: `Daos.kt` (`TransactionDao.observeUnconfirmed`, `AccountDao.addToBalance`), `sync/PushSync.kt` (conferme), `ui/accounts/AccountsScreen.kt` (usa i saldi calcolati)
- Test: crea `PendingBalancesTest.kt`; estendi `PushSyncTest.kt` e `DaosTest.kt`

**Interfacce:**
- Consuma: `TransactionEntity`, `TransactionEntity.serverVersion()` (in `LocalWriter.kt`), `TxType`.
- Produce:
  - `fun txEffect(type: Int, source: String, destination: String?, sourceAmount: Long, destinationAmount: Long?): Map<String, Long>`:
    - `MODIFY_BALANCE` e `INCOME`: `+sourceAmount` sull'origine;
    - `EXPENSE`: `−sourceAmount` sull'origine;
    - `TRANSFER`: `−sourceAmount` sull'origine, `+(destinationAmount ?: sourceAmount)` sulla destinazione.
  - `fun pendingDeltas(unconfirmed: List<TransactionEntity>): Map<String, Long>`.
  - `fun observeAccountsWithPending(db: FinanzeDatabase): Flow<List<AccountEntity>>`: i conti con `balanceCents` già corretto.
  - `AccountDao.addToBalance(id: String, delta: Long)`: `UPDATE accounts SET balanceCents = balanceCents + :delta WHERE id = :id`.
  - `TransactionDao.observeUnconfirmed(): Flow<List<TransactionEntity>>`: righe con `syncStatus IN ('pending','processing')`.

Regole di `pendingDeltas`, per ogni riga:
- `remoteId == null`: `+effetto(riga)`.
- `localChange == MODIFY`: `effetto(riga) − effetto(serverVersion())`.
- `localChange == DELETE`: `−effetto(serverVersion())`.
- Se `serverVersion()` è null, il vecchio effetto vale 0.

Le righe `failed`, `needs_review` e `conflict` non entrano: la query le esclude (spec §6.1).

- [ ] **Passo 1: test che falliscono** in `PendingBalancesTest`:
  - `spesaNuovaTogliedallOrigine`: spesa nuova da 350 su `"cash"` → `{"cash": -350}`.
  - `trasferimentoVersoPersona`: 500 da `"cash"` a `"p1"` → `{"cash": -500, "p1": 500}`.
  - `modificaCambiaConto`: sul server 1000 da `"cash"`, in locale 1200 da `"poste"` → `{"cash": 1000, "poste": -1200}`.
  - `eliminazioneRestituisce`: spesa 800 su `"cash"` con `localChange = DELETE` → `{"cash": 800}`.
  - `modificaSaldoAggiunge`: `MODIFY_BALANCE` 2000 su `"p1"` nuova → `{"p1": 2000}`.
- [ ] **Passo 2: test che falliscono** in `PushSyncTest`:
  - `confermaSpostaLEffettoNelSaldo`: Cash a 10000 sul telefono, spesa nuova da 350 in coda. Prima dell'invio `observeAccountsWithPending` dà Cash 9650. Dopo `push()` riuscito (senza pull) dà ancora 9650 e `AccountEntity.balanceCents` vale 9650.
  - `modificaConfermataNonContaDueVolte`: stessa verifica per una modifica.
  - `eliminazioneConfermataNonContaDueVolte`: stessa verifica per un'eliminazione.
- [ ] **Passo 3:** `./gradlew :app:testDebugUnitTest --tests "*PendingBalancesTest*" --tests "*PushSyncTest*"` → FALLISCE.
- [ ] **Passo 4: implementazione.**
  - Funzioni pure in `PendingBalances.kt`.
  - `observeAccountsWithPending` combina `accountDao().observeAll()` e `observeUnconfirmed()`.
  - In `PushSync`, nei tre punti in cui una transazione diventa `SYNCED` (o viene tolta dopo un'eliminazione confermata), calcola lo stesso delta che `pendingDeltas` dava per quella riga. Applicalo con `addToBalance` **nella stessa transazione del database** che cambia la riga: così il saldo mostrato non salta.
  - `AccountsScreen` e `summarize` leggono i conti da `observeAccountsWithPending`.
- [ ] **Passo 5:** stesso comando → PASSA, poi la suite intera.
- [ ] **Passo 6: commit** `feat(conti): saldi aggiornati subito con i movimenti in coda`.

### Task 3: Scheda Debiti (elenco e ordine)

**File:**
- Crea: `app/src/main/kotlin/it/finanze/app/domain/People.kt`
- Crea: `app/src/main/kotlin/it/finanze/app/ui/accounts/DebtsTab.kt`
- Crea: `app/src/main/kotlin/it/finanze/app/ui/components/PersonIcon.kt`
- Modifica: `ui/accounts/AccountsScreen.kt` (pillola "Debiti" attiva, scheda Conti senza il gruppo "Persone"), `domain/AccountsSummary.kt` (togli `people`), `prefs/UserPrefs.kt` (`peopleOrder`), `ui/shell/AppShell.kt` (callback verso la pagina della persona e la nuova persona)
- Test: crea `PeopleTest.kt`; estendi `UserPrefsTest.kt` e `AccountsSummaryTest.kt`

**Interfacce:**
- Consuma: `observeAccountsWithPending` (Task 2), `AccountEntity.icon/iconType/color` (Task 1), `EzbIcons`, `foldText` (`draft/engine/Validate.kt`, da spostare in `domain` se serve a più pacchetti).
- Produce:
  - `fun shownBalance(serverCents: Long): Long = -serverCents`, l'unico punto della conversione.
  - `fun balanceWords(shown: Long): String`: `"ti deve 10,00 €"`, `"gli devi 6,50 €"`, `"in pari"`.
  - `enum class PeopleOrder { ALPHA, BALANCE }`.
  - `data class PersonRow(val id: String, val name: String, val shownCents: Long, val glyph: EzbGlyph, val colorHex: String, val pending: Boolean)`.
  - `fun people(accounts: List<AccountEntity>, order: PeopleOrder): List<PersonRow>`: categoria 6, non nascoste.
  - `fun personGlyph(icon: String, iconType: Int): EzbGlyph`: tabella dei conti, con `customIconId` se `iconType == 1`.
  - `fun personColor(hex: String): Long`: `EzbIcons.color(hex) ?: 0xFFFFFFFF`.
  - `UserPrefs.peopleOrder: PeopleOrder`: chiave `"people_order"`, predefinito `BALANCE`.
  - `@Composable fun PersonIcon(glyph: EzbGlyph, colorArgb: Long, size: Dp = 36.dp)`: disegna l'immagine personalizzata come `CategoryIcon` quando c'è `customIconId`.

- [ ] **Passo 1: test che falliscono** in `PeopleTest`:
  - `segnoVistoDallaPersona`: `shownBalance(1000) == -1000`.
  - `parole`: `balanceWords(-1000) == "ti deve 10,00 €"`, `balanceWords(650) == "gli devi 6,50 €"`, `balanceWords(0) == "in pari"`.
  - `ordineSaldo`: saldi del server `{Bea: -500, Ada: 0, Ugo: 2000, Zoe: 2000}` → nomi `[Ugo, Zoe, Ada, Bea]` (mostrati −20, −20, 0, +5; a parità, per nome).
  - `ordineAlfabetico`: `["zoe", "Àda", "bea"]` → `["Àda", "bea", "zoe"]`.
  - `nascosteENonPersoneEscluse`.
  - `neroDiventaBianco`: `personColor("000000") == 0xFFFFFFFF`.
- [ ] **Passo 2:** `./gradlew :app:testDebugUnitTest --tests "*PeopleTest*" --tests "*UserPrefsTest*" --tests "*AccountsSummaryTest*"` → FALLISCE.
- [ ] **Passo 3: implementazione.**
  - Pillole `Conti | Debiti | Ricorrenze(presto)`; la scelta si tiene con `rememberSaveable`.
  - Debiti mostra:
    - la pillola d'ordine "A–Z | Saldo";
    - una riga per persona: icona, nome, saldo con segno, parole; le persone in pari con `alpha 0.55f`;
    - un `FloatingActionButton` "+" in basso a destra;
    - lo stato vuoto `EmptyState(Icons.Rounded.People, "Nessuna persona", "Tocca + per aggiungerne una.")`.
  - Niente totali in alto (spec §5.1).
  - `AccountsScreen(db, prefs, onOpenMenu, onOpenPerson: (String) -> Unit, onNewPerson: () -> Unit)`.
- [ ] **Passo 4:** stesso comando → PASSA; `:app:assembleDebug` compila.
- [ ] **Passo 5: commit** `feat(debiti): scheda Debiti con l'elenco delle persone`.

### Task 4: Scritture delle persone (creazione, modifica, Debito e Credito) e invio

**File:**
- Modifica: `data/local/LocalWriter.kt`, `sync/PushSync.kt`
- Test: `LocalWriterTest.kt`, `PushSyncTest.kt`

**Interfacce:**
- Consuma: `OutboxOp.UPDATE_ACCOUNT`, `AccountModifyDto`, `EzbClient.account/modifyAccount` (Task 1).
- Produce:
  - `data class PersonData(val name: String, val icon: String = "900", val iconType: Int = 0, val color: String = "FFFFFF")`.
  - `sealed interface PersonResult { data class Saved(val id: String) : PersonResult; data object NameTaken : PersonResult; data object Failed : PersonResult }`.
  - `suspend fun LocalWriter.createPerson(data: PersonData, initialShownCents: Long = 0, pendingIconPath: String? = null): PersonResult`.
  - `suspend fun LocalWriter.updatePerson(id: String, data: PersonData, pendingIconPath: String? = null): PersonResult`.
  - `enum class PersonMove { DEBITO, CREDITO }`.
  - `suspend fun LocalWriter.savePersonMove(personId: String, move: PersonMove, accountId: String, cents: Long, time: Long, utcOffsetMinutes: Int, note: String): String?`: restituisce il `localId`, null se fallisce.
  - `suspend fun LocalWriter.isNameTaken(name: String, exceptId: String? = null): Boolean`.

Regole:
- **Nome:** `trim()`, poi `take(64)`. È "già usato" se `foldText` coincide con quello di un conto di categoria 6, **nascosto o no, in coda o no**, escluso `exceptId`.
- **`createPerson`:**
  - `AccountEntity` `pending` con `balanceCents = -initialShownCents` (segno del server) più icona e colore;
  - una riga `create_account`.
  - Il `createPerson` privato usato da `saveReceipt` diventa questo, con i valori predefiniti; il riuso per nome della bozza non cambia.
- **`updatePerson`:**
  - aggiorna la riga locale;
  - se il conto è `pending`, nessuna riga nuova: la creazione in coda porta i valori nuovi;
  - altrimenti una sola riga `update_account` attiva per conto: se ce n'è già una `pending`, si riusa.
- **`savePersonMove`:**
  - un trasferimento con la prima sottocategoria di tipo trasferimento (come fa `saveReceipt`);
  - DEBITO: origine `accountId`, destinazione la persona; CREDITO: il contrario;
  - `comment = note.trim()`;
  - il tag della persona nel gruppo "Con chi" (`PersonTags`);
  - stessa riga `create_transaction` e stesso "Annulla" di `save`.

PushSync:
- `pushAccount` manda `icon`, `iconType`, `color`, `balance = balanceCents.toString()` e `balanceTime` = ora della riga di coda quando il saldo non è 0.
- Nuovo `pushAccountUpdate`: legge con `account(id)`, poi invia `modifyAccount` con i valori locali, `category = 6` e `comment`/`hidden` letti dal server.
- In `opOrder`: `UPLOAD_ICON` 0, `CREATE_TAG` 1, `CREATE_ACCOUNT` 2, `UPDATE_ACCOUNT` 3, `CREATE_TRANSACTION` 4, `UPLOAD_PICTURE` 5, il resto 6.
- Le etichette d'errore seguono `"Persona «nome»"`.

- [ ] **Passo 1: test che falliscono** in `LocalWriterTest`:
  - `nomeGiaUsatoIgnoraMaiuscoleEAccenti`: con "Alberto" (anche nascosto) `createPerson(PersonData(" albertò "))` dà `NameTaken`; "Alberto B." dà `Saved`.
  - `saldoInizialeConSegnoDelServer`: `createPerson(PersonData("Ugo"), initialShownCents = -2000)` → `balanceCents == 2000`.
  - `debitoEUnTrasferimentoVersoLaPersona`, `creditoDallaPersona`: tipo, origine, destinazione, importo, `comment == "gelato"`, tag "Con chi".
  - `modificaDiPersonaInCodaNonAccoda`: nessuna riga `update_account`.
- [ ] **Passo 2: test che falliscono** in `PushSyncTest`, con `FakeServer`:
  - `creaPersonaConColoreIconaESaldo`: il corpo di `accounts/add.json` ha `"color":"3366FF"`, `"icon":"900"` e `"balance":"2000"`.
  - `modificaPersonaRimandaCommentoENascosto`.
  - `personaDellaBozzaHaIDefaultNuovi`: icona `"900"`, colore `"FFFFFF"`.
- [ ] **Passo 3:** `./gradlew :app:testDebugUnitTest --tests "*LocalWriterTest*" --tests "*PushSyncTest*"` → FALLISCE.
- [ ] **Passo 4:** implementa secondo le regole qui sopra.
- [ ] **Passo 5:** stesso comando → PASSA, poi la suite intera.
- [ ] **Passo 6: commit** `feat(debiti): creare e modificare le persone, Debito e Credito`.

### Task 5: Icona personalizzata in coda

**File:**
- Crea: `app/src/main/kotlin/it/finanze/app/images/IconPrep.kt`
- Modifica: `sync/PushSync.kt` (`pushIcon`), `data/local/LocalWriter.kt` (`pendingIconPath`)
- Test: crea `IconPrepTest.kt`; estendi `PushSyncTest.kt`

**Interfacce:**
- Consuma: `EzbSessionClient.uploadCustomIcon` (Task 1), `ImageStore` (salva cifrato come le foto), `createPerson/updatePerson(…, pendingIconPath)` (Task 4), il modo in cui `pushPicture` ottiene la sessione e aspetta quando manca.
- Produce:
  - `fun iconPng(source: Bitmap): ByteArray`: ritaglio quadrato centrato, lato `min(256, lato corto)`, PNG.
  - `suspend fun LocalWriter.stagePendingIcon(png: ByteArray): String`: salva in `ImageStore` al percorso `icons/pending-<uuid>.png` e restituisce il percorso.

Regole:
- Con `pendingIconPath`, il writer accoda `upload_icon` con `entityId = id del conto` e salva il percorso. Una nuova colonna non serve: si usa `clientSessionId` della riga di coda come percorso dell'immagine.
- Finché quella riga è attiva, `create_account` e `update_account` del conto aspettano: come `waitsForPeople`, ma per le icone.
- `pushIcon`:
  - senza sessione resta in attesa senza errore, come `UPLOAD_PICTURE`;
  - quando riesce, imposta sul conto locale `icon = dto.id` e `iconType = 1`, copia l'immagine in `EzbIcons.customIconPath(dto.id)` e cancella il file `pending`.
- In UI, finché l'icona è in attesa, `PersonIcon` mostra l'immagine `pending`: la riga del conto la indica con `iconType = 1` e `icon = "pending:<percorso>"`, un valore che non arriva mai al server.

- [ ] **Passo 1: test che falliscono:**
  - `IconPrepTest.quadratoMassimo256`: da 800×400 si ottiene 256×256, e la decodifica PNG riesce.
  - `PushSyncTest.iconaPrimaDellaPersona`: `custom_icons/upload.json` arriva prima di `accounts/add.json`, e quest'ultimo ha `"iconType":1` con l'id restituito.
  - `PushSyncTest.iconaSenzaSessioneAspetta`: nessun errore, persona e icona restano in coda.
- [ ] **Passo 2:** `./gradlew :app:testDebugUnitTest --tests "*IconPrepTest*" --tests "*PushSyncTest*"` → FALLISCE.
- [ ] **Passo 3:** implementa.
- [ ] **Passo 4:** stesso comando → PASSA, poi la suite intera.
- [ ] **Passo 5: commit** `feat(debiti): icona personalizzata delle persone, anche senza rete`.

### Task 6: Pagina della persona, foglio Debito/Credito, nuova persona e modifica

**File:**
- Crea: `app/src/main/kotlin/it/finanze/app/ui/people/PersonScreen.kt`, `PersonViewModel.kt`, `PersonMoveSheet.kt`, `PersonEditScreen.kt`, `PersonEditViewModel.kt`, `ColorPicker.kt`, `PersonIconPicker.kt`
- Modifica: `ui/shell/AppShell.kt` (`Overlay.Person(id)`, `Overlay.PersonEdit(id: String?)`, dove null = nuova), `ui/transactions/TransactionsScreen.kt` (`DetailSheet` diventa `internal` per riusarla)
- Test: crea `PersonViewModelTest.kt` e `PersonEditViewModelTest.kt`

**Interfacce:**
- Consuma: `People.kt` (Task 3), le funzioni del `LocalWriter` (Task 4), `stagePendingIcon` e `iconPng` (Task 5), `buildTxDetail` e `DetailSheet` di Movimenti, `observeAccountsWithPending` (Task 2), `ImageSync`/`EzbSessionClient.customIcons` per le icone personalizzate già sul server.
- Produce:
  - `data class HistoryRow(val localId: String, val time: Long, val utcOffset: Int, val title: String, val accountName: String?, val shownEffect: Long, val syncStatus: String)`.
  - `fun personHistory(personId: String, txs: List<TransactionEntity>, names: Map<String, String>, categories: Map<String, CategoryEntity>): List<HistoryRow>`: dal più recente.
  - `Overlay.Amount` acquista `personId: String? = null`, usato da "Segna debito" (Task 7).

Regole:
- **Titolo della riga di storico:** l'articolo (il testo prima di `" — "` nel `comment`) se c'è, altrimenti:
  - per un trasferimento, "Debito" se la persona è la destinazione e "Credito" se è l'origine;
  - `MODIFY_BALANCE` → "Saldo iniziale";
  - per il resto, il nome della categoria.
- **`shownEffect`** = `−txEffect(...)[personId]`.
- **Foglio Debito/Credito:**
  - titolo "Debito con Alberto" o "Credito da Alberto";
  - campo importo con `Keypad`/`KeypadSheet`;
  - conto: solo i conti non persona, non nascosti, senza sotto-conti; predefinito `contoPredefinito`;
  - quando: predefinito adesso, con il selettore data e ora di `TransactionForm`;
  - nota facoltativa;
  - Salva disattivato con importo 0;
  - dopo il salvataggio, la stessa `SaveSnackbar` con "Annulla" (`LocalWriter.undo`).
- **Pagina persona:**
  - intestazione con `PersonIcon` grande, saldo con segno e colore, `balanceWords`;
  - la matita apre `Overlay.PersonEdit(id)`;
  - tre pulsanti "Debito", "Credito", "Segna debito";
  - storico in `LazyColumn`;
  - un tocco apre `DetailSheet` con modifica (`Overlay.Edit`), eliminazione e stato come in Movimenti.
- **PersonEdit** (nuova o modifica):
  - **Nome**, con l'errore "Esiste già una persona con questo nome" e Salva disattivato;
  - **Colore**: 10 colori pronti (`FFFFFF`, `A98BFF`, `C6F432`, `F0905E`, `00A888`, `338CED`, `E24D8B`, `D28E05`, `9887EF`, `FF7A7A`) più "Personalizzato": cursore della tinta, anteprima e campo esadecimale a 6 cifre;
  - **Icona**: griglia delle 51 `EzbIconTable.conti`, più le icone personalizzate già sul server (se c'è la sessione), più "Carica immagine" (selettore di foto di sistema, poi `iconPng` e `stagePendingIcon`). Senza sessione, "Carica immagine" è disattivato con il testo "Serve l'accesso con la sessione (Impostazioni)";
  - **Saldo iniziale**, solo nella creazione: importo con segno (tasto "−" sul tastierino) e, sotto, `balanceWords` del valore.

- [ ] **Passo 1: test che falliscono:**
  - `PersonViewModelTest.storicoConEffettoMostrato`: Debito di 350 → riga "Debito" con `shownEffect == -350`; spesa da 800 col conto della persona → titolo della categoria, `shownEffect == 800`; `MODIFY_BALANCE` di 2000 → "Saldo iniziale", `-2000`.
  - `PersonEditViewModelTest.nomeDoppioBloccaSalva`.
  - `PersonEditViewModelTest.saldoInizialeNegativoDiceTiDeve`.
  - `PersonEditViewModelTest.esadecimaleNonValidoNonSiSalva`.
- [ ] **Passo 2:** `./gradlew :app:testDebugUnitTest --tests "*PersonViewModelTest*" --tests "*PersonEditViewModelTest*"` → FALLISCE.
- [ ] **Passo 3:** implementa e collega in `AppShell` (callback del Task 3).
- [ ] **Passo 4:** stesso comando → PASSA; suite intera; `:app:assembleDebug`.
- [ ] **Passo 5: commit** `feat(debiti): pagina della persona, Debito e Credito, nuova persona e modifica`.

### Task 7: Chip "Debito" in "+ Importo"

**File:**
- Modifica: `ui/amount/AmountViewModel.kt`, `ui/amount/AmountScreen.kt`, `ui/form/TransactionForm.kt`, `ui/shell/AppShell.kt`
- Crea: `app/src/main/kotlin/it/finanze/app/ui/amount/PersonSearch.kt`
- Test: `AmountViewModelTest.kt`

**Interfacce:**
- Consuma: `Overlay.Amount.personId` (Task 6), `LocalWriter.createPerson` (Task 4), `people(...)` (Task 3).
- Produce:
  - `Scelte.debtPersonId: String?`;
  - `AmountViewModel.selectDebtPerson(id: String?)`;
  - `AmountViewModel.addDebtPerson(name: String)`: crea la persona con i valori predefiniti e la sceglie;
  - `AmountUi.debtPersonName: String?`;
  - `AmountUi.debtPeople: List<PersonRow>`.

Regole:
- Le persone restano fuori da `contiUsabili` (spec §5.6). Il commento "fino alla 3b.2" si aggiorna.
- Il chip si vede solo con `TxKind.EXPENSE`. Se si cambia tipo, `debtPersonId` torna null.
- Con `debtPersonId`:
  - al salvataggio `sourceAccountId = debtPersonId` e si aggiunge il tag della persona nel gruppo "Con chi";
  - la riga Conto mostra il nome della persona e non si apre (si cambia dal chip).
- `PersonSearch` ha lo stile di `RicercaNegozi`: ricerca, le più usate come conto di spesa negli ultimi 90 giorni in cima, poi tutte A–Z, "+ Aggiungi «nome»" se il nome non c'è, e "Nessuna" per togliere la persona.
- `daRiga` (modifica): una spesa con origine una persona imposta `debtPersonId`.
- `Overlay.Amount(personId = id)` apre come uscita con il chip impostato.
- Il chip mostra "Debito" quando è vuoto e "Debito · Alberto" quando è scelto.

- [ ] **Passo 1: test che falliscono** in `AmountViewModelTest`:
  - `personeNonSonoConti`: le persone non sono in `choices(EXPENSE).accounts`.
  - `debitoUsaIlContoDellaPersona`: `selectDebtPerson("p1")` e salvataggio → `sourceAccountId == "p1"`, tag "Con chi".
  - `cambioTipoTogliePersona`.
  - `modificaSpesaDellaPersonaImpostaIlChip`.
- [ ] **Passo 2:** `./gradlew :app:testDebugUnitTest --tests "*AmountViewModelTest*"` → FALLISCE (a parte gli instabili noti).
- [ ] **Passo 3:** implementa.
- [ ] **Passo 4:** stesso comando → PASSA; suite intera.
- [ ] **Passo 5: commit** `feat(importo): chip Debito per le spese pagate da una persona`.

### Task 8: Bozza con la stessa convenzione

**File:**
- Modifica: `draft/ReceiptPlan.kt` (`PersonBalance.label()`), `ui/draft/DraftScreen.kt` (`personParts`, `PersonRow`)
- Test: `ReceiptPlanTest.kt`, `DraftPresentationTest.kt`

**Interfacce:**
- Consuma: `shownBalance` e `balanceWords` (Task 3).
- Produce: `PersonBalance.label()` = `"<nome> · <formatCents(shownBalance(cents), signed = true)> · <balanceWords(shownBalance(cents))>"`. `personParts` divide al primo `" · "` (nome | resto).

- [ ] **Passo 1: test aggiornati che falliscono:**
  - `ReceiptPlanTest`: `"Nicola · −5,00 € · ti deve 5,00 €"` (da `PersonBalance("Nicola", 500)`) e `"Nicola · +1,20 € · gli devi 1,20 €"` (da `-120`).
  - `DraftPresentationTest`: `personParts` restituisce `"Nicola"` e `"−5,00 € · ti deve 5,00 €"`.
- [ ] **Passo 2:** `./gradlew :app:testDebugUnitTest --tests "*ReceiptPlanTest*" --tests "*DraftPresentationTest*"` → FALLISCE.
- [ ] **Passo 3:** implementa. I colori di `PersonRow` restano: `cents > 0` (ti deve) lime, `< 0` arancio. `planReceipt` non cambia.
- [ ] **Passo 4:** stesso comando → PASSA; suite intera.
- [ ] **Passo 5: commit** `fix(bozza): saldi delle persone con la convenzione della scheda Debiti`.

### Task 9: Documenti

**File:**
- Modifica: `CHANGELOG.md` (sotto `## [Non rilasciato]`), `README.md` (sezione Conti/Debiti e la riga di prova sul telefono)
- Crea: `docs/superpowers/handoff/2026-12-06-moneta-dopo-fase3b2.md`

- [ ] **Passo 1:** voci del changelog, scritte per chi usa l'app:
  - **Novità:** scheda Debiti; pagina della persona con Debito, Credito e Segna debito; nuove persone con colore, icona e saldo iniziale; chip Debito in "+ Importo"; saldi aggiornati subito anche senza rete.
  - **Da sapere:** il segno del saldo (negativo = ti deve); le persone non si nascondono; i nomi sono unici.
- [ ] **Passo 2:** handoff con la stessa struttura di `2026-12-05-moneta-dopo-fase3b1.md`:
  - stato;
  - la prova sul telefono (i 14 punti di spec §9);
  - limiti noti;
  - il prossimo passo: revisione finale, merge in `main` con `--no-ff`, **0.4.0** con conferma dell'utente prima della pubblicazione.
- [ ] **Passo 3:** `./gradlew :ezb-api:test :app:testDebugUnitTest :app:assembleDebug` → BUILD SUCCESSFUL.
- [ ] **Passo 4: commit** `docs: changelog e passaggio della fase 3b.2`.

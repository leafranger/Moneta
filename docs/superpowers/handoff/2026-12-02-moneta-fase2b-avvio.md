# Moneta — avvio della fase 2b (invio al server)

Documento di passaggio per la prossima sessione. Scritto il 2026-12-02, alla fine della fase 2a (interfaccia) e delle sue due revisioni dopo la prova sul telefono.

## 1. Cosa fare nella prossima sessione

**Fase 2b: le spese salvate sul telefono arrivano su ezBookkeeping.** Oggi `LocalWriter` salva le nuove transazioni in locale come `pending` e **nulla viene inviato**. La fase 2b chiude la fase 2 del design generale ("Inserimento manuale, spese rapide, negozio, outbox, sync sicura, conflitti").

Ambito (da `docs/superpowers/plans/2026-12-01-moneta-fase2a-interfaccia.md`, riga "Fuori da questo piano"):

1. **Outbox e invio**: tabella `outbox` (design generale §7, schema indicativo), invio delle creazioni con `clientSessionId = localId`, ritentativi, stati `processing / failed / needs_review`.
2. **Negozi nuovi**: creazione di tag Luogo dal selettore negozi (oggi mostra "Negozi nuovi in arrivo: per ora scegli o lascia vuoto"); ordine outbox: tag prima delle transazioni che lo usano, con sostituzione degli ID remoti (design generale §8 regola 7).
3. **Modifica di transazioni già sincronizzate** dal dettaglio in Movimenti (oggi sola lettura; "Elimina" solo per le `pending`).
4. **Conflitti** con `baseHash` (design generale §8 regola 4) e la loro interfaccia: confronto affiancato con "tieni questa" (spec UI §8, riga 227), striscia di avviso "Vedi" (spec UI §7), sezione Sincronizzazione in Impostazioni con errori e conflitti.
5. **Cancellazioni fatte altrove** (pull: `synced` assenti sul server nella finestra → rimosse, §8 regola 3) — verificare se `PullSync` lo fa già.

Fatto quando: superati i criteri di accettazione della sync (design generale §13), in particolare:
- una spesa creata offline sopravvive a chiusura e riavvio ed è sincronizzata **una sola volta**;
- un timeout dopo `add` non crea duplicati (test con server che salva e poi non risponde);
- una transazione modificata sia sul telefono sia nella web UI produce un conflitto visibile;
- una transazione cancellata nella web UI sparisce dal telefono;
- token revocato: sync bloccata, dati e coda intatti, richiesta di nuovo token;
- aggiornamento dell'app non perde database né coda.

### Da decidere con l'utente all'inizio

- **Branch:** `design/ui-moneta` (44 commit davanti a `main`) **non è unito**. Chiedere se unirlo in `main` prima di aprire il branch della 2b, o partire dalla 2b su un nuovo branch da `design/ui-moneta`. Non fare merge senza richiesta esplicita.
- **Anti-duplicato del server** (design generale §8 regola 1): prima del primo invio verificare che `EnableDuplicateSubmissionsCheck` sia attivo su ezBookkeeping e quanto dura la memoria (`pkg/duplicatechecker`). Se è spento, attivarlo è una modifica di configurazione del homelab: decide l'utente.
- **Conti persona (debiti/crediti)**: convenzione ancora aperta (spec UI §12) — serve solo se la 2b tocca i trasferimenti verso persone.

## 2. Documenti da leggere, in ordine

1. `PRODUCT.md` — contesto e principi.
2. `docs/superpowers/specs/2026-12-01-finanze-android-design.md` — design generale: §5 architettura, §7 dati locali, **§8 sincronizzazione (regole)**, §13 criteri di accettazione.
3. `docs/superpowers/specs/2026-12-01-moneta-ui-design.md` — design dell'interfaccia. **§14 e §15 prevalgono sulle sezioni precedenti.** Per la 2b contano §7 (striscia avvisi), §8 Movimenti (dettaglio, modifica, conflitti), Impostazioni > Sincronizzazione.
4. `docs/homelab-prerequisiti.md` — server, rete, token.
5. `README.md` — build, test, installazione sul telefono.

Piani già eseguiti (per lo stile e le decisioni prese): `docs/superpowers/plans/2026-12-01-finanze-fase0.md`, `…fase1.md`, `2026-12-01-moneta-fase2a-interfaccia.md`, `2026-12-02-moneta-fase2a1-correzioni.md`, `2026-12-02-moneta-fase2a2-correzioni.md`.

## 3. Dove mettere le mani (stato del codice)

- **`ezb-api`** (Kotlin puro): `EzbClient` ha già `addTransaction`, `modifyTransaction`, `deleteTransaction`, `transaction(id)`, `addTag`, `addAccount`, `uploadPicture`, oltre alle letture. Test di contratto facoltativi contro il server vero (token solo da variabile d'ambiente, vedi README).
- **Database** `app/.../data/local`: `FinanzeDatabase` versione **2** (migrazione 1→2 aggiunge icona e colore alle categorie; schemi esportati e copiati negli asset di debug per `MigrationTestHelper`). La 2b richiede la **migrazione 2→3** (tabella outbox ed eventuali campi), con test di migrazione.
- `TransactionEntity`: `localId`, `remoteId` (unico, null finché non inviata), `syncStatus` (`SyncStatus`: `synced`, `pending`, `processing`, `failed`, `needs_review`, `conflict` — già definiti), `baseHash`, `localUpdatedAt`. Nessuna tabella outbox esiste ancora.
- `LocalWriter`: `save(NewTransaction)` e `undo(localId)`; è il punto in cui accodare l'operazione outbox.
- `sync/`: `PullSync`, `PullWorker`, `SyncJobs`, `SyncState` — oggi solo download. L'invio va affiancato qui (ordine: push della coda, poi pull).
- `data/remote/`: `RemoteSource`, `Mappers` (DTO ↔ entità; l'articolo "Cosa" va nella `comment`, formato `<Cosa> — <nota>`, max 255).
- UI già pronte da collegare: `ui/shell/Alerts.kt` (striscia avvisi), `ui/transactions` (dettaglio, badge "in coda"), `ui/settings` (sezione Sincronizzazione con "Sincronizza ora"), selettore negozi in `ui/amount/AmountScreen.kt` (`RicercaNegozi`).
- Sessione e blocco: gli store dei ViewModel vivono in `ShellState`; `SessionHooks` li svuota prima di `db.close()` al blocco. Un invio in corso deve sopravvivere o fermarsi pulito quando il database si chiude per blocco.

## 4. Vincoli e abitudini del progetto

- Lingua: documenti, testi UI, commenti e commit in **italiano**. Commit Conventional Commits chiusi da `Co-Authored-By`.
- Commit solo sul branch di lavoro; mai merge né push senza richiesta. Mai committare token, `.env`, `local.properties`.
- Processo usato finora: superpowers `brainstorming` → spec nel documento di design → `writing-plans` → esecuzione "passo per passo" (`subagent-driven-development`), revisione per task e revisione finale. L'utente prova sul telefono e dà riscontro.
- Build e test da Git Bash: `./gradlew :ezb-api:test :app:testDebugUnitTest` e `./gradlew :app:assembleDebug` (JDK 17; ~240 test, timeout per test 5 min).
- Test dei ViewModel: usare `app/src/test/.../ViewModelTestSupport.kt` (chiusura deterministica: cancelAndJoin → close del DB → resetMain), altrimenti Room si blocca a intermittenza.
- Ambiente: `rg` non è installato (usare `grep` o lo strumento Grep). `adb` non è nel PATH: `C:/Users/mirko/AppData/Local/Android/Sdk/platform-tools/adb.exe`.
- Telefono: Realme GT 2 (Android 14), debug wireless. L'utente fornisce "codice :porta"; `adb pair 192.168.1.56:<porta> <codice>`, poi `adb mdns services` per la porta di connessione (`_adb-tls-connect`), `adb connect` e `adb -s <ip:porta> install -r app/build/outputs/apk/debug/app-debug.apk`.

## 5. Questioni aperte e minori rinviati

- Con la navigazione a gesti di Android lo scorrimento dal bordo sinistro per il menu può essere preso dal Back di sistema: c'è sempre ☰.
- Nella cella Categoria e nei Dettagli l'icona (24 dp) è più stretta del vecchio riquadro (28 dp): il testo si sposta di ~4 dp. Da guardare sul telefono.
- Cassetto categorie: trascinarlo mentre si chiude dopo una scelta fa perdere la scelta (resta aperto, si riprova); righe e chip senza ruolo "pulsante" per i lettori di schermo; un nome di variabile oscurato (avviso del compilatore) in `CategoryPicker.kt`.
- Minori rinviati dalla 2a: `apriMenu` ricreato a ogni ricomposizione; `noKindSwipe` consuma anche i movimenti verticali; alcune attese deboli nei test; valuta ignorata in Conti; scroll ripetuto in Impostazioni.
- Dopo la 2b: fase 3 (testo/voce/foto → bozza, scontrino diviso, Debiti) e fase 4 (Analisi con grafici, andamento patrimonio, ricorrenze) — spec UI §11. Spike Tailscale incorporato prima dell'accesso fuori casa (design generale §6).

## 6. Riscontri dell'utente da ricordare

- La semplicità è inversamente proporzionale alla frequenza: le spese abituali con un tocco, il resto nei Dettagli.
- Colori per tipo: uscita rosso, entrata lime, trasferimento viola.
- L'articolo ("Cosa") va nella descrizione ed è usato, senza distinguere maiuscole, per riconoscere le abituali.
- Preferisce vedere bozze nel browser (companion) per le decisioni visive, e provare tutto sul telefono vero, non sull'emulatore.

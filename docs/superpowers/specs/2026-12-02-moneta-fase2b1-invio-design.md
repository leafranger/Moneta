# Moneta — fase 2b.1: coda e invio al server · Design

Scritto il 2026-12-02. Prima metà della fase 2b (documento di passaggio `docs/superpowers/handoff/2026-12-02-moneta-fase2b-avvio.md`). La seconda metà (2b.2: modifica di transazioni già sincronizzate e conflitti) avrà il suo design.

Riferimenti: design generale `2026-12-01-finanze-android-design.md` (§7 dati locali, §8 regole di sync, §13 criteri di accettazione); design dell'interfaccia `2026-12-01-moneta-ui-design.md` (§7 striscia avvisi, §8.2 negozi, §8.5 Movimenti, §8.8 Impostazioni; §14–§15 prevalgono).

## 1. Perché

Oggi le spese inserite sul telefono restano in locale come "in coda" e non arrivano mai su ezBookkeeping: l'app non può ancora sostituire la web UI nell'uso quotidiano. La 2b.1 fa arrivare sul server, **una sola volta**, ogni spesa e ogni negozio nuovo creati sul telefono, anche se creati offline, anche se l'invio si interrompe a metà.

## 2. Obiettivi, non-obiettivi, anti-obiettivi

**Obiettivi**
- Coda persistente (tabella `outbox`) delle creazioni fatte sul telefono: transazioni e negozi nuovi (tag del gruppo Luogo).
- Invio automatico (all'apertura, al ritorno in primo piano, subito dopo un salvataggio, con "Sincronizza ora", con il lavoro periodico), poi download come oggi.
- Nessun doppione sul server, neanche dopo timeout, chiusura dell'app o blocco durante l'invio.
- Creazione di un negozio nuovo dal selettore negozi ("Altro…").
- Errori veri visibili (striscia "Vedi", Movimenti, Impostazioni › Sincronizzazione) con azioni "Riprova" / "Elimina"; errori temporanei silenziosi.

**Non-obiettivi (2b.2 o dopo)**
- Modificare transazioni già sincronizzate o in errore; conflitti con `baseHash` e la loro interfaccia.
- Cancellare dal telefono transazioni già sul server.
- Conti persona (debiti/crediti), foto, scontrini divisi.

**Anti-obiettivi**
- Una spesa che arriva due volte sul server.
- Una spesa persa: la coda non si svuota mai senza conferma del server o azione esplicita dell'utente.
- Avvisi per stati normali (offline, qualcosa in coda): quelli restano la piccola indicazione in Inserisci (spec UI §7).

## 3. Vincoli e fatti verificati

- **Anti-duplicato del server (sorgente v2.2.0):** `[duplicate_checker] duplicate_submissions_interval`, predefinito **300 s**, acceso salvo valore 0; memoria **in RAM**, persa al riavvio del server. `transactions/add.json` con un `clientSessionId` già visto restituisce la transazione esistente.
  - **Prerequisito prima del primo invio vero:** verificare sul homelab che la configurazione non lo porti a 0 (checklist `docs/homelab-prerequisiti.md` §2). Se è spento, decide l'utente.
  - La finestra dei 4 minuti (6.3) è una costante. Se il controllo risultasse spento, la si porta a 0: ogni ritentativo passa dalla ricerca sul server. Non si costruisce altro. *Scelta di Claude.*
- `transaction/tags/add.json` **non** ha anti-duplicato.
- Il database si apre solo dopo lo sblocco (impronta/PIN): con l'app bloccata nessun invio è possibile. Al blocco `SyncJobs.stopAndJoin()` annulla le sync prima di chiudere il database.
- `EzbException.Network` copre sia "non connesso" sia "timeout dopo l'invio": per una scrittura l'esito sul server è sconosciuto.
- `PullSync` già non tocca le righe non `synced` e già rimuove le `synced` sparite dal server (punto 5 del passaggio: fatto).

## 4. Approcci considerati

| | Approccio | Pro | Contro |
|---|---|---|---|
| **A (scelto)** | Tabella `outbox` + `PushSync` dentro il flusso di sync esistente (`SyncJobs`), prima del pull | Schema del design generale §7; la 2b.2 aggiunge solo nuovi tipi di operazione; il blocco ferma tutto in modo pulito come oggi | Una tabella in più da tenere coerente con le transazioni |
| B | Le righe `pending` di `transactions` sono la coda | Meno codice oggi | Negozi nuovi, modifiche e cancellazioni non ci stanno; da rifare nella 2b.2 |
| C | Come A, ma invio con WorkManager (lavoro unico con vincolo di rete) | Sopravvive alla chiusura dell'app | Senza sblocco il database non si apre: il lavoro non può fare nulla; complessità senza guadagno |

L'utente ha scelto **A**.

## 5. Decisioni prese con l'utente

- `design/ui-moneta` unito in `main` (fast-forward); lavoro su `feat/moneta-fase2b`.
- Fase 2b divisa in 2b.1 (questo documento) e 2b.2 (modifiche e conflitti).
- Una spesa rifiutata dal server, nella 2b.1, si può solo **riprovare** o **eliminare**, con il motivo in chiaro. La correzione arriva nella 2b.2, con la stessa schermata di modifica delle transazioni sincronizzate.
- Approccio A.

## 6. Design

### 6.1 Dati (migrazione 2 → 3)

**Nuova tabella `outbox`** (una riga per operazione da inviare):

| Campo | Significato |
|---|---|
| `id` | chiave autoincrementale: dà l'ordine di invio |
| `op` | `create_tag` o `create_transaction` (la 2b.2 aggiungerà `modify_transaction`, `delete_transaction`) |
| `entityId` | `localId` della transazione o id locale del tag |
| `status` | `pending`, `processing`, `failed`, `needs_review` |
| `attempts` | tentativi fatti |
| `clientSessionId` | per `create_transaction`: inizialmente uguale al `localId`; cambia solo con "Invia comunque" (6.5). Così un nuovo timeout si ritenta sempre con l'ultimo id usato |
| `transientFailures` | esiti sconosciuti consecutivi non di rete (vedi 6.3); azzerato da qualunque risposta valida |
| `ambiguousSince` | secondi Unix del primo invio con esito sconosciuto; null se nessuno |
| `lastError` | testo leggibile dell'ultimo errore (mai il token) |
| `createdAt`, `updatedAt` | secondi Unix |

*Scelta di Claude:* niente colonna `payload`. La richiesta si costruisce al momento dell'invio dalla riga corrente della transazione: così la sostituzione degli ID dei negozi (design §8 regola 7) avviene da sé. La 2b.2 aggiungerà ciò che le serve con la sua migrazione.

**Tag locali:** la tabella `tags` riceve una colonna `pending` (booleana, predefinito falso). Un negozio creato sul telefono ha id `local:<uuid>` e `pending = true` finché il server non risponde. `TagDao.replaceAll` del pull **conserva** le righe `pending`.

**Transazioni:** nessun campo nuovo. Lo stato visibile resta `syncStatus` (`pending` → `synced`, oppure `failed` / `needs_review`), allineato allo stato della riga outbox nella stessa transazione del database.

Test di migrazione 2→3 con `MigrationTestHelper`, come per 1→2. Righe `pending` già presenti dalla 2a (salvate prima dell'aggiornamento): la migrazione crea per ciascuna la riga `create_transaction` in coda, così l'aggiornamento non perde nulla (§13).

### 6.2 Scrittura locale

- `LocalWriter.save` scrive transazione e riga `create_transaction` **nella stessa transazione** del database.
- Negozio nuovo: il modulo tiene il nome finché non si salva. Al salvataggio, nella stessa transazione del database: tag `local:<uuid>` nel gruppo Luogo (`pending`), riga `create_tag` in coda (prima di quella della spesa), spesa con quel tag. Così un modulo chiuso senza salvare non lascia negozi orfani.
- `undo(localId)` e "Elimina" su una spesa in coda tolgono anche la riga outbox e, se nessun'altra spesa lo usa ancora, il tag locale non inviato con la sua riga. Non si può eliminare una riga `processing` (invio in corso): il pulsante è disattivato per quel momento.
- Dopo un salvataggio riuscito si chiede subito un invio (vedi 6.4).

### 6.3 Invio (`PushSync`)

Gira dentro `SyncJobs`, un solo invio alla volta (mutex). Ordine: riprende le righe rimaste `processing` (vedi sotto), poi tutte le righe `pending` in ordine di `id`. Alla fine, se la coda non è bloccata da un errore di token, parte il pull.

**Prima di ogni invio** la riga passa a `processing` (scritto sul database). Se l'app viene chiusa o bloccata a metà, al giro dopo una riga `processing` vale come **invio con esito sconosciuto**.

**`create_tag`**
1. Cerca prima sul server (lista tag, compresi i nascosti) un tag con lo stesso nome, senza distinguere maiuscole e spazi ai bordi. Se è nel gruppo Luogo lo collega e non ne crea un altro: serve ai ritentativi (i tag non hanno anti-duplicato) e ai negozi creati nel frattempo nella web UI. Se è in un altro gruppo, la riga va in `failed` con il motivo "Esiste già un'etichetta «Nome» in un altro gruppo". *Scelta di Claude.*
2. Altrimenti `addTag`.
3. Con l'id remoto, in una transazione del database: sostituisce `local:<uuid>` con l'id remoto nella tabella `tags` (`pending = false`) e nei `tagIds` di tutte le transazioni che lo usano, poi toglie la riga di coda.

Un negozio rifiutato (`failed`) non ha una riga propria in Movimenti. Le spese che lo usano passano anch'esse a `failed`, con il motivo "Negozio «Nome» non accettato: …". **Riprova** su una di queste spese rimette in coda anche il negozio. **Elimina** toglie la spesa e, se nessun'altra lo usa, anche il negozio. *Scelta di Claude.*

**`create_transaction`**
- Si invia solo quando tutti i suoi tag sono remoti. Se un suo negozio è ancora in coda, la spesa aspetta e non conta come errore.
- La richiesta parte con il `clientSessionId` della riga di coda (all'inizio è il `localId`). Gli altri campi vengono dalla riga, come in `Mappers`.
- Se va a buon fine, in una transazione del database: `remoteId`, `syncStatus = synced` e `baseHash` calcolato dalla risposta. Poi la riga di coda viene tolta.
- Se esiste già una riga `synced` con quel `remoteId`, perché un pull l'ha scaricata nel frattempo, quella copia viene tolta. Resta la riga locale.

**Esiti e loro trattamento**

| Esito | Cosa succede |
|---|---|
| Successo | come sopra |
| `Network` | **esito sconosciuto**: `ambiguousSince` impostato se vuoto, riga torna `pending`; nessun avviso (fuori casa è normale, anche per giorni). L'invio si ferma e riprende al prossimo giro |
| `UnexpectedResponse`, `Api` con HTTP 5xx | come `Network`, più `transientFailures + 1` e ultimo errore registrato (6.5). Dopo **3** esiti così consecutivi la riga passa a `needs_review`, con il messaggio in `lastError`: un guasto che si ripete non blocca la coda in silenzio. *Scelta di Claude* |
| `Api` con HTTP 429 | il server non l'ha elaborata: riga `pending`, **senza** ambiguità; l'invio si ferma |
| `Unauthorized` | ferma tutto l'invio; righe intatte; `SyncState.TokenInvalid` (striscia "Rinnova" già esistente) |
| `Api` con altri HTTP 4xx (rifiuto vero: categoria o conto cancellati, dati non validi, 403, 404) | riga e transazione `failed`, `lastError` = messaggio del server; si passa alla riga dopo |

**Ritentativo dopo esito sconosciuto (design §8 regola 2).**
- Entro **4 minuti** da `ambiguousSince` si reinvia con lo stesso `clientSessionId`: il server, se l'aveva salvata, restituisce quella già creata. Il margine di 4 minuti sui 300 secondi del server è una *scelta di Claude*.
- Oltre i 4 minuti, prima di reinviare si cerca sul server, con `transactionsBetween(time − 60, time + 60)`, una transazione con stesso tipo, importo, conto (o conti), categoria e commento. Il commento si confronta dopo averlo ripulito degli spazi ai bordi e tagliato a 255 caratteri, da entrambe le parti.
- Un errore della ricerca che non sia di rete (es. un 4xx) non porta mai a `failed`: l'esito resta sconosciuto e conta come errore temporaneo (`pending`, `transientFailures` + 1, ultimo errore dell'invio; al terzo `needs_review`).
- L'esito sconosciuto vale da quando la riga è passata a `processing`.
  - Le candidate sono le transazioni del server il cui `remoteId` non è presente in **nessuna** riga locale. Un `remoteId` già in locale appartiene sempre a un'altra spesa, anche identica e creata dopo l'esito sconosciuto (due caffè uguali): prenderla vorrebbe dire cancellarla dal telefono e perdere una spesa. Una copia scaricata della spesa stessa non può esserci, perché il pull la collega direttamente (vedi sotto).
  - **Esattamente una:** la si collega (`remoteId` e `baseHash`, poi `synced`).
  - **Nessuna:** la spesa non è arrivata e si reinvia. *Scelta di Claude.* La regola 2 del design generale dice "nessuna con certezza → `needs_review`". Qui il server è stato letto e la spesa non c'è: reinviarla non può creare un doppione, salvo che l'utente l'abbia cancellata nella web UI proprio in quei minuti.
  - **Più di una:** `needs_review`.

**Pull e spese non ancora confermate.**
- Se un pull scarica una transazione nuova, cioè con un `remoteId` sconosciuto, che corrisponde con gli stessi criteri a una spesa locale senza `remoteId` che può essere già sul server, la collega invece di inserirla come riga nuova. Così il telefono non mostra la stessa spesa due volte e la coda si risolve da sé. Può essere già sul server una spesa:
  - `pending` o `processing` il cui invio è già partito almeno una volta (`attempts` > 0);
  - con esito sconosciuto (`ambiguousSince`) in qualunque stato, anche `failed` o `needs_review` in attesa di Riprova.
  - Non si collegano una spesa mai inviata né una rifiutata senza esito sconosciuto.
- Ogni download, compresa la prova di un token nuovo, passa dallo stesso Mutex dei giri di sync (`syncGate`): un pull non vede mai un invio in corso, quindi una riga `processing` è un invio interrotto (blocco, app chiusa) e si collega come le altre.
- Il pull collega anche una spesa `needs_review` o `failed` con esito sconosciuto quando trova una copia identica sul server: la spesa esce da "da controllare" senza che l'utente scelga. È un compromesso voluto (*scelta di Claude*): la copia è con ogni probabilità proprio quella spesa, e lasciarla come riga a parte farebbe reinviare un doppione dopo Riprova.
- Il pull non cambia `localUpdatedAt` delle righe `synced` che aggiorna né di quelle che collega.
- Se le corrispondenze sono più di una (due caffè uguali nello stesso minuto), le coppie si formano in ordine di ora e di creazione: spese identiche in tutti i campi sono intercambiabili. *Scelta di Claude.*
- Serve a chiudere il caso in cui una spesa salvata dal server ma non ancora marcata come ambigua venga scaricata come riga a parte, e poi reinviata.

**Blocco durante l'invio.**
- `stopAndJoin` annulla la coroutine. Le scritture sul database si fanno solo nelle transazioni descritte sopra, quindi o sono complete o non ci sono.
- La riga resta `processing`. Al giro dopo diventa un esito sconosciuto e segue le regole appena viste.

### 6.4 Quando gira

- `AppContainer.requestSync(force)` sostituisce `requestPull`. L'invio parte sempre se la coda ha righe `pending` o `processing`. Il pull segue la regola di oggi: dati più vecchi di 5 minuti, o `force`.
- Punti di avvio:
  - all'apertura e al ritorno in primo piano (come oggi);
  - subito dopo `LocalWriter.save`, solo l'invio, senza aspettare i 5 minuti;
  - "Sincronizza ora" (`force`);
  - lavoro periodico `PullWorker`, rinominato `SyncWorker` (6 ore, Wi-Fi, solo se sbloccata).
- Niente ritentativi a tempo dentro l'app: si riprova al prossimo avvio. *Scelta di Claude.* Offline è normale e gli avvii sono frequenti.
- `SyncState` resta com'è. Un invio fermato da `Network` dà `Offline`, come il pull.
- **Ultimo errore dell'invio:** si salva in `metadata` (chiave propria), così sopravvive al pull che segue, al blocco e al riavvio. Lo scrive ogni esito che non è un successo né un errore di rete, cioè un rifiuto o un esito sconosciuto non di rete, con l'operazione a cui si riferisce. Si cancella quando un invio svuota la coda senza errori.

- **Attesa di "Annulla".** Una spesa appena salvata non parte finché il suo "Annulla" è aperto: `PushSync` salta le righe `create_transaction` più giovani di `UserPrefs.undoSeconds` + 1 s (`createdAt` è troncato al secondo), e la shell chiede un invio quando la conferma si chiude senza "Annulla". Altrimenti "Annulla" toglierebbe la spesa dal telefono ma non dal server. *Scelta presa nel piano.*

### 6.5 Interfaccia

**Negozio nuovo (`RicercaNegozi` in `AmountScreen.kt`).**
- Al posto di "Negozi nuovi in arrivo…": se il testo cercato non corrisponde esattamente a un negozio esistente, la prima riga è **"+ Aggiungi «Nome»"** (nome ripulito degli spazi ai bordi, max 32 caratteri). Il tocco lo seleziona come negozio della spesa.
- Fino al salvataggio vive solo nel modulo. Dopo il salvataggio compare tra i negozi come gli altri, anche offline.
- Se il server non ha il gruppo Luogo (`Places.groupId` null), la riga non compare.

**Movimenti (`ui/transactions`).**
- Stato sulla riga: "in coda" per `pending`/`processing`; "errore" per `failed`; "da controllare" per `needs_review`. Gli ultimi due hanno il colore di errore.
- Dettaglio di una spesa:
  - `failed`: motivo dato dal server (`lastError`), **Riprova** (torna `pending` e chiede un invio; se l'invio precedente aveva esito sconosciuto, prima si cerca sul server: l'ambiguità resta, si azzerano solo stato ed errori temporanei) ed **Elimina** (con conferma, come oggi per le spese in coda);
  - in coda: **Elimina** è spento mentre la spesa è in invio (`processing`); se un invio precedente ha avuto esito sconosciuto, la conferma aggiunge "Se è già sul server, tornerà con la prossima sincronizzazione.";
  - `needs_review`: "Potrebbe essere già sul server: controlla in Movimenti dopo la prossima sincronizzazione". Azioni: **Invia comunque** (nuovo `clientSessionId` salvato nella riga di coda, azzera ambiguità e contatori, reinvia) ed **Elimina**, che toglie solo la copia sul telefono; se la spesa è sul server, il pull la riporta.

**Striscia avvisi e Impostazioni.**
- La striscia "N movimenti da controllare · Vedi" esiste già (`Alerts.kt`, conta `failed` + `needs_review`) e porta a Movimenti. Resta così.
- Impostazioni › Sincronizzazione ha già "In coda", "Da controllare" e "Sincronizza ora". Si aggiungono:
  - il conteggio dei negozi in coda, se ci sono;
  - l'ultimo errore dell'invio, se ce n'è uno (testo di `SyncState.Error`, mai il token). Sparisce quando la coda è vuota e non resta nessuna riga `failed` o `needs_review` (anche se l'ultima è stata eliminata a mano).

Testi UI in italiano, con il tono del design dell'interfaccia (§9).

### 6.6 Test (criteri del design generale §13)

Con un `RemoteSource` finto che imita l'anti-duplicato, con memoria di 5 minuti e un orologio controllabile:

- Spesa creata offline: chiusura e riapertura del database, poi invio. Sul server ce n'è **una**.
- Il server salva e poi va in timeout: ritentativo entro 4 minuti, una sola spesa sul server.
- Il server salva, va in timeout e poi "si riavvia" (memoria persa): oltre 4 minuti la spesa viene collegata, non duplicata.
- Il server non ha salvato e va in timeout: oltre 4 minuti la spesa viene reinviata.
- Due corrispondenze: `needs_review`.
- Pull durante un'ambiguità: collega, nessun doppione locale.
- Blocco a metà invio (riga lasciata `processing`): al giro dopo nessun doppione.
- Token revocato: invio fermo, coda e dati intatti, `TokenInvalid`.
- Negozio nuovo:
  - inviato prima della spesa;
  - id sostituito nella spesa;
  - collegato a uno uguale già presente sul server;
  - una spesa con un negozio in errore aspetta.
- Rifiuto 4xx: `failed` con il messaggio, e la riga dopo viene inviata comunque.
- 429 senza ambiguità; 3 esiti 5xx consecutivi → `needs_review`.
- Negozio rifiutato: le sue spese sono `failed`; Riprova rimette in coda anche il negozio.
- Pull che scarica una spesa ancora in coda: nessuna riga doppia; due spese uguali → due coppie.
- "Invia comunque": nuovo id salvato e usato anche nei ritentativi dopo.
- Ultimo errore: resta dopo il pull, si cancella con una coda svuotata senza errori.
- Migrazione 2→3: le righe `pending` esistenti entrano in coda.
- `undo` ed "Elimina": tolgono la riga di coda e il negozio locale non usato.

Prova finale sul telefono vero, a casa, contro il server.

## 7. Lasciato al builder

- Nomi di classi e DAO; forma della costruzione della richiesta da `TransactionEntity` (riusare `Mappers`).
- Se `HttpCore` sa distinguere "connessione mai stabilita" (`ConnectException`, `UnknownHostException`, timeout di connessione) da "timeout in lettura": in quel caso il primo **non** imposta `ambiguousSince`. Facoltativo.
- Se "Vedi" apre Movimenti già filtrato sulle righe da controllare, quando costa poco.
- Ordine e divisione dei compiti nel piano.

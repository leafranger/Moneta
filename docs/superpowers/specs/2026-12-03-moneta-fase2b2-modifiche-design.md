# Moneta — fase 2b.2: modifiche, cancellazioni e conflitti · Design

Scritto il 2026-12-03. Seconda metà della fase 2b (documento di passaggio `docs/superpowers/handoff/2026-12-02-moneta-fase2b2-avvio.md`). La prima metà è `2026-12-02-moneta-fase2b1-invio-design.md`, già unita in `main` (32c42b6).

Riferimenti: design generale `2026-12-01-finanze-android-design.md` (§7 dati, §8 sync, §13 criteri); design dell'interfaccia `2026-12-01-moneta-ui-design.md` (§7 striscia avvisi, §8.5 Movimenti, §8.8 Impostazioni; §14–§15 prevalgono). Bozze: `2026-12-03-moneta-fase2b2-bozze.html` (schermate 1–3 approvate; schermata 4, il modulo, rivista nel testo di §6.5; conflitto: layout B scelto).

## 1. Perché

Moneta deve poter sostituire la web UI di ezBookkeeping per le transazioni: fare tutto quello che la web UI permette (creare, leggere, modificare, cancellare), con un'esperienza migliore. Oggi una transazione già sul server si può solo guardare. La 2b.2 rende modificabile ed eliminabile ogni transazione dal telefono, senza mai sovrascrivere in silenzio una modifica fatta nella web UI.

Le cose che la web UI non sa fare (analisi per luogo, tracciamento dei singoli articoli come "Monster" o "Pizza") vengono dopo: questa fase non le costruisce, ma non deve ostacolarle.

## 2. Obiettivi, non-obiettivi, anti-obiettivi

**Obiettivi**
- **Modifica completa** di qualunque transazione (anche creata nella web UI) per i campi che la web UI permette di cambiare: tipo (se il server lo consente, §3), importo, importo di arrivo (trasferimenti tra valute), categoria, conti, data e ora, fuso orario (nascosto di serie, §6.5), tutti i tag, descrizione ("Cosa" e nota), nascondi importo. Le foto si **vedono** ma non si modificano.
- **Cancellazione** dal telefono di transazioni già sul server, con conferma.
- **Conflitti** (design generale §8 regola 4): rilevati con `baseHash`, mostrati con le due versioni e "Tieni questa".
- **Correzione di una spesa rifiutata** (`failed`) con lo stesso modulo della modifica.
- **Avvisi:** striscia "Vedi" per errori e conflitti; sezione Sincronizzazione in Impostazioni con l'elenco.
- **Movimenti rivisto** (segnalato dall'utente): icona e colore veri della categoria, righe e dettaglio più leggibili.

**Non-obiettivi (fasi successive)**
- Aggiungere o togliere foto (fase degli scontrini).
- CRUD di conti, categorie, tag, modelli: una fase ciascuno, dopo questa.
- Un metodo nuovo per gli articoli (oltre alla convenzione "Cosa — nota" della spec UI §14.3): da decidere insieme alle analisi per articolo.
- Righe dedicate nel modulo per singoli gruppi di tag ("Tipo", "Occasione"): verranno quando l'utente deciderà come usarli. Questa fase li mostra già divisi per gruppo (§6.5), così aggiungere una riga dedicata non richiede di rifare il modulo.
- Conti persona (debiti/crediti), scontrini divisi.

**Anti-obiettivi**
- Una modifica della web UI sovrascritta in silenzio dal telefono, o viceversa.
- Dati che il telefono non sa modificare (foto, posizione, fuso diverso) persi perché il telefono ha inviato una modifica.
- Due interfacce diverse per creare e modificare, che poi divergono.
- Una modifica o cancellazione persa: la coda non si svuota senza conferma del server o scelta esplicita dell'utente.

## 3. Vincoli e fatti

- **`transactions/modify.json` sostituisce l'intera transazione** (`TransactionModifyDto`: tutti i campi più `pictureIds`). Ogni campo non inviato rischia di essere azzerato.
- **Letti sul sorgente v2.2.0** (`pkg/models/transaction.go` per intero; `pkg/api/transactions.go` e `pkg/services/transactions.go` in parte; il piano conferma i punti segnati "da confermare"):
  1. **Cambio di tipo:** `TransactionModifyRequest` ha `type` e il servizio accetta il passaggio tra uscita, entrata e trasferimento. Il passaggio verso o da `MODIFY_BALANCE` (tipo 1) è rifiutato. Il selettore del tipo resta quindi attivo nel modulo, tranne per le correzioni di saldo.
  2. **Correzioni di saldo (tipo 1):** l'ora non si può cambiare (`ErrBalanceModificationTransactionCannotModifyTime`) e non hanno categoria. Nel modulo: tipo, ora e categoria bloccati.
  3. **`editable`** (risposta del server): falso se il conto (o il conto collegato di un trasferimento) è nascosto, o se l'ora della transazione è fuori dal periodo modificabile impostato dall'utente. Con `editable = false` il dettaglio non mostra Modifica né Elimina, come la web UI.
  4. **Foto:** il servizio scollega le foto che non sono più nell'elenco inviato, quindi un `pictureIds` vuoto le stacca tutte. Per questo il telefono **conserva e rimanda** le foto ricevute (§6.1). La risposta ha `pictures` (con `with_pictures` su `get.json`); i campi di ogni foto sono da confermare.
  5. **Posizione:** `geoLocation {latitude, longitude}`, omessa nella risposta se vale 0,0. Se ometterla nella modifica la cancelli è da confermare: il telefono la rimanda comunque.
  6. **Modifica senza cambiamenti:** il server risponde `ErrNothingWillBeUpdated` (da confermare il codice). Il telefono lo tratta come **successo**: succede per esempio quando un ritentativo trova la modifica già arrivata.
  7. Esiste già `EzbClient.transaction(id)` (`transactions/get.json`): serve al controllo prima dell'invio (§6.3).
- ezBookkeeping non ha numeri di versione né date di modifica (design generale §8): il rischio di sovrascrittura si riduce, non si azzera.
- **Fatti e scelte confermati alla chiusura (2026-12-04, dopo la prova sul telefono):**
  1. **Correzioni di saldo (tipo 1):** non si modificano dal telefono, solo si eliminano. Le modifiche di saldo restano alla web UI (deviazione dalla bozza del modulo sopra, dove erano "bloccate" ma aperte).
  2. **Foto solo come segnaposto:** le rotte `/pictures` (e `/icons`, per le icone personalizzate) del server v2.2.0 accettano solo un token non API nella query, quindi con il token API del telefono non si scaricano. Il dettaglio mostra il numero ("2 foto, visibili nella web UI"); `pictureBytes` è stato tolto. Il telefono conserva e rimanda comunque gli id delle foto (§6.1).
  3. **Migrazione 3 → 4:** cancella `last_full_pull` e forza un download completo al primo avvio, invece di mettere `baseHash = null` (deviazione da §6.1, più sicura; costo: un download completo in più).
  4. **`modify` e `delete` non diventano mai "esito sconosciuto" né `needs_review`:** il controllo prima dell'invio le rende idempotenti; dopo 3 errori temporanei vanno in `failed` (Riprova / Annulla).
  5. **Dopo un `modify` riuscito** `baseHash` = `contentHash` della riga inviata, non della risposta (che potrebbe non avere le foto).
  6. **Icone:** dal font Line Awesome 1.3.0 con tabella generata da `icon.ts` v2.2.0 (Task 13, `scripts/genera-icone-ezb.sh`); icona personalizzata o id sconosciuto → glifo "shapes". Provato sul Realme GT 2: uguali alla web UI.
  7. **Negozio in modifica:** la riga Negozio compare per ogni tipo se la transazione ne ha già uno, così il dato si conserva e si può togliere.
- Il controllo anti-duplicato del homelab è attivo (300 s). Riguarda solo le creazioni, già coperte dalla 2b.1.

## 4. Approcci considerati

**Interfaccia di modifica**
- **A — "+ Importo" in modalità modifica** (tastierino in primo piano, campi extra nei Dettagli). Scartato dopo le bozze: per correggere si vuole vedere subito tutto.
- **B — modulo a parte** solo per la modifica: due interfacce per gli stessi dati che divergono. Scartato.
- **Scelto — un modulo unico**, costruito con gli stessi componenti di "+ Importo" (tastierino, selettore di categoria a cassetto, selettore negozi, campo "Cosa" con suggerimenti). Si usa in tre posti: modifica, correzione di una spesa rifiutata, e i Dettagli di "+ Importo" (senza le righe già visibili su quella schermata). Un campo nuovo compare in tutti e tre. Il salvataggio cambia: in creazione accoda `create_transaction`, in modifica `modify_transaction`.

**Protezione dalle sovrascritture**
- **A — controllo subito prima dell'invio (scelto).** Prima di `modify` o `delete` il telefono rilegge la transazione dal server e confronta la sua impronta con `baseHash`. Se è diversa, non invia e segna un conflitto. Resta scoperto solo l'intervallo tra la lettura e l'invio.
- **B — solo al download.** Una chiamata in meno, ma una modifica fatta nella web UI tra un download e l'invio viene sovrascritta. Scartato: va contro gli anti-obiettivi.

**Coda:** una sola riga per transazione, che porta l'ultima versione salvata sul telefono, anche dopo più modifiche offline (scelta dell'utente insieme ad A).

## 5. Decisioni prese con l'utente

- Ambito: tutto quello che la web UI fa sulle transazioni. Conti, categorie, tag e modelli in fasi successive, una alla volta.
- Modifica e protezione: A e A (§4).
- "Modifica" nel dettaglio apre **subito il modulo completo**, non il tastierino.
- Bozze 1–3 approvate: elenco Movimenti, dettaglio, conferma di eliminazione.
- **Elimina rosso**, sempre con finestra di conferma.
- Conflitto: **due schede una sopra l'altra** (layout B), ciascuna con "Tieni questa".
- Fuso orario: Europe/Rome predefinito. La riga nel modulo compare solo se attivata in Impostazioni.
- Tag: tutti, **divisi per gruppo** ("in maniera categorica"). I gruppi "Tipo" e "Occasione" esistono sul server ma oggi non sono usati.
- "Cosa — nota" resta la convenzione per gli articoli. Un metodo migliore verrà con le analisi per articolo.

## 6. Design

### 6.1 Dati (migrazione 3 → 4)

`transactions`, colonne nuove:
- `pictureIds` (CSV) e i dati delle foto che servono a mostrarle (almeno l'URL o l'id per scaricarle): dal server, mai modificati dal telefono in questa fase.
- `geoLocation` (se il server la restituisce): conservata e rimandata così com'è.
- `localChanged` (o equivalente): la riga ha una modifica o una cancellazione del telefono non ancora confermata.
- `deletedLocally`: cancellata sul telefono, in attesa del server. La riga sparisce da Movimenti, dai totali e dalle analisi, ma resta fino alla conferma (serve per il conflitto "cancellata qui, modificata là").
- Per il conflitto, una copia della versione del server vista al momento del conflitto (`serverSnapshot`, JSON), oppure `null` se il server l'ha cancellata. Basta a disegnare la scheda "Sul server".

`baseHash`: impronta (es. SHA-256) di una forma canonica dei campi che il server restituisce e che contano (tipo, categoria, ora, fuso, conti, importi, nascondi importo, tag ordinati, descrizione, foto, posizione). Si aggiorna:
- a ogni download, per le righe accettate dal server;
- dopo ogni `add`/`modify` riuscito, con la risposta del server;
- quando l'utente risolve un conflitto (§6.4).

Le righe esistenti hanno `baseHash = null`: il primo download dopo l'aggiornamento lo calcola. Finché è `null`, una modifica locale fa comunque il controllo prima dell'invio e calcola l'hash dal server in quel momento (vale come "server invariato").

`outbox`: nuove operazioni `modify_transaction` e `delete_transaction`. Regole di unione per transazione (una sola riga attiva per `entityId`):
- `create` in coda + modifica → la riga resta `create` e invia la versione aggiornata (nessuna `modify`).
- `create` in coda + cancellazione → come l'attuale "Elimina" di una spesa mai inviata (`LocalWriter.discard`), con le sue garanzie su invio in corso ed esito sconosciuto.
- `modify` in coda + modifica → stessa riga, nessun cambiamento (il payload si legge al momento dell'invio).
- `modify` in coda + cancellazione → la riga diventa `delete`.
- Riga `processing`: modifica e cancellazione si bloccano finché l'invio non finisce (come oggi Elimina: "Invio in corso…").
- **`create` con esito sconosciuto** (`ambiguousSince` impostato, o `needs_review`): **modifica bloccata** finché l'esito non è noto. Reinviare con lo stesso `clientSessionId` restituirebbe la vecchia copia, segnandola `synced` con valori diversi; dopo la finestra si creerebbe un doppione. Il dettaglio lo spiega ("Non sappiamo ancora se è arrivata: si potrà modificare dopo il controllo") e offre le azioni di oggi (Invia comunque, Elimina). *(Scelta di Claude.)*

### 6.2 Scrittura locale

`LocalWriter` guadagna `modify(localId, campi)` e `delete(localId)`. Entrambi lavorano in una transazione del database, applicano subito la modifica alla riga locale (la UI la mostra subito, stato "in coda") e uniscono la riga di coda (§6.1). Un negozio nuovo creato dal modulo di modifica segue le regole della 2b.1 (`create_tag` prima, id `local:` sostituito all'invio).

Correzione di una spesa `failed`: il modulo salva la riga e la rimette in coda come oggi fa "Riprova", con le stesse regole sull'esito sconosciuto.

**Tornare indietro** *(scelta di Claude)*:
- Una **modifica** rifiutata (`failed`) o ancora in coda si può annullare con "Annulla la modifica": la coda si svuota e la riga riprende la versione del server. Se si è online, con `transaction(remoteId)` subito; altrimenti la riga è marcata "da riprendere dal server" (per esempio `baseHash = null` senza modifica locale) e il download successivo la sovrascrive.
- Una **cancellazione** rifiutata riporta la riga in Movimenti con lo stato "errore", con "Riprova" e "Annulla l'eliminazione". Quest'ultima toglie `deletedLocally` e svuota la coda.

**Dati che il modulo non mostra** *(scelta di Claude)*: tag nascosti, tag di gruppi cancellati e i tag Luogo oltre al primo (una transazione della web UI può averne più di uno; la riga Negozio ne mostra uno solo) restano sulla transazione e si rimandano invariati, come foto e posizione.

### 6.3 Invio (`PushSync`)

Per `modify_transaction` e `delete_transaction`:
1. `transaction(remoteId)` dal server.
   - Non trovata: per `delete` → successo (era già sparita), la riga locale si toglie. Per `modify` → conflitto "cancellata sul server".
   - Trovata, con impronta ≠ `baseHash` (e `baseHash` non nullo) → conflitto. La riga di coda resta ferma (stato `conflict`), `serverSnapshot` = versione letta.
2. Impronta uguale → `modify` (payload: riga locale più `pictureIds` e posizione conservati) o `delete`.
3. Esito:
   - `modify` riuscito: `baseHash` dalla risposta, riga `synced`, coda svuotata.
   - `delete` riuscito: riga tolta dal telefono.
   - Rifiuto vero: `failed` con il messaggio, come la 2b.1.
   - Rete, timeout, 5xx: si ritenta al giro dopo. `modify` e `delete` sono idempotenti; un ritentativo ripete il passo 1, e la propria modifica già arrivata ha l'impronta della versione locale. Quel caso si riconosce come successo, non come conflitto: se l'impronta del server è uguale a quella della riga locale, si considera arrivata.
   - Token invalido: tutto fermo, coda intatta (come la 2b.1).
- Ordine: i negozi nuovi restano prima di tutto. `modify` e `delete` dopo le creazioni, nell'ordine della coda.

### 6.4 Download e conflitti (`PullSync` / `upsertFromServer`)

Per ogni transazione del server con un `remoteId` già in locale:

| Server rispetto a `baseHash` | Locale | Esito |
| --- | --- | --- |
| uguale | nessuna modifica | niente (con `baseHash = null`: si accetta il server) |
| diverso | nessuna modifica | si accetta il server, nuovo `baseHash` |
| uguale | modificata o cancellata | si lascia stare: la invia la coda |
| diverso | modificata o cancellata | `conflict`, `serverSnapshot` |

Transazioni locali con `remoteId` assenti dal server nella finestra letta:
- `synced` → rimosse (come oggi);
- con una modifica locale → conflitto "cancellata sul server" (`serverSnapshot = null`);
- `deletedLocally` → rimosse e coda svuotata (fine della cancellazione).

**Risolvere un conflitto** (schermata "Conflitto", layout B):
- **Tieni il telefono:** `baseHash` = impronta della versione del server mostrata, la coda torna `pending` (`modify`, o `delete` se era una cancellazione). Il controllo prima dell'invio protegge da un'altra modifica nel frattempo. Se il server l'aveva cancellata: "Ripristina dal telefono" la ricrea come transazione nuova (`create_transaction` con un nuovo `clientSessionId`, `remoteId` azzerato).
- **Tieni il server:** la riga prende la versione del server, `synced`, coda svuotata. Se il server l'aveva cancellata: "Cancella anche qui".

Si aggiunge il test ancora mancante dalla 2b.1: `collegaLaSpesaInCoda` imposta `baseHash`.

### 6.5 Interfaccia

**Movimenti — elenco** (bozza 1): icona e colore della categoria del server, con lo stesso componente del selettore di categorie (`CategoryIcon` e `badge()`), senza cerchio; trasferimenti con la loro icona nel colore del tipo. Titolo: "Cosa" o la categoria. Sotto: negozio · conto (trasferimenti: "Da → A"). A destra: importo nel colore del tipo e ora; sotto l'importo lo stato se non è a posto (in coda, errore, da controllare, conflitto). Ogni intestazione di giorno mostra a destra il totale del giorno.

**Movimenti — dettaglio** (bozza 2): icona della categoria, titolo, tipo, importo grande. Poi una riga per informazione, con icona ed etichetta, solo se c'è: Categoria (con la principale), Negozio, Conto (o Da → A, con l'importo di arrivo se diverso), Quando, Tag (chip), Nota, Foto (miniature in sola lettura, scaricate con il token). In fondo **Elimina** (pieno rosso) e **Modifica** (primario). Stati speciali come oggi (errore con messaggio, da controllare con "Invia comunque", conflitto con "Risolvi").

**Conferma di eliminazione** (bozza 3): «Eliminare «titolo»?», importo e data, "Verrà cancellata anche dal server." (solo se ha un `remoteId`); "Annulla" / "Elimina" in rosso.

**Modulo** (unico, §4):
- In alto: chiudi, titolo ("Modifica"), "Salva". Selettore del tipo (bloccato per le correzioni di saldo, §3). Cambiare tipo svuota la categoria se non è del tipo nuovo, e per un trasferimento chiede il conto di arrivo. Importo grande: toccandolo si apre il tastierino di "+ Importo".
- Righe: Cosa (con suggerimenti), Categoria (cassetto a due livelli), Negozio (selettore negozi, con "+ Aggiungi"), Conto (per i trasferimenti Da e A; importo di arrivo se i conti hanno valute diverse), Quando, Fuso orario (solo con l'impostazione attiva), **Tag divisi per gruppo**, Nota, Nascondi importo, Foto (sola lettura).
- **Tag per gruppo:** il gruppo "Luogo" è la riga Negozio. Ogni altro gruppo del server ha una sezione con il suo nome e i suoi tag a chip; i tag senza gruppo stanno in "Altri tag". Massimo 10 tag per transazione (limite del server). Non si creano tag nuovi qui, salvo i negozi (CRUD dei tag in una fase futura).
- **Dettagli di "+ Importo"** = lo stesso modulo, senza le righe già presenti su quella schermata.
- Chiudere con modifiche non salvate chiede conferma.
- Fuso: una transazione con un fuso diverso da Europe/Rome lo mantiene. La riga del fuso, quando visibile, mostra quello della transazione.

**Conflitto** (layout B): striscia "Cambiata sia qui sia sul server" (o "Cancellata nella web UI"); due schede, "Sul telefono" e "Sul server", ciascuna con la transazione intera come nel dettaglio, i campi diversi in giallo (`MonetaColors.Waiting`) e "Tieni questa" sotto.

**Avvisi:** la striscia "Vedi" (spec UI §7) conta anche i conflitti. "Vedi" apre Impostazioni › Sincronizzazione, che elenca errori e conflitti (toccando una voce si apre il suo dettaglio).

**Impostazioni:** nuovo interruttore "Mostra il fuso orario nei moduli", spento di serie.

### 6.6 Test (criteri del design generale §13)

- Una transazione modificata sia sul telefono sia nella web UI produce un conflitto visibile, sia rilevato al download sia rilevato dal controllo prima dell'invio.
- Modificata sul telefono e cancellata nella web UI (e viceversa) → conflitto.
- Una transazione cancellata nella web UI sparisce dal telefono (già vero, con nuovi casi per le righe modificate).
- Più modifiche offline → un solo `modify` con l'ultima versione.
- Una modifica dal telefono conserva foto e posizione sul server.
- Un ritentativo dopo un timeout di `modify` non diventa un conflitto.
- Migrazione 3 → 4 con dati esistenti.
- Prova sul Realme GT 2 contro il homelab: modifica, cancellazione, conflitto creato a mano dalla web UI.

## 7. Lasciato al builder

- Forma canonica e funzione di hash; come conservare le foto (id, URL, cache delle miniature).
- Nomi delle colonne e degli stati; se `conflict` è uno stato della coda, della transazione o di entrambe.
- Struttura del modulo unico in Compose e come "+ Importo" ne riusa le parti senza peggiorare l'inserimento veloce.
- Quali minori rinviati della 2b.1 (handoff 2b.2 §6) toccare: vanno sistemati quelli nel codice che questa fase cambia (in particolare `PushSync` con più tipi di operazione e il riepilogo di `SyncRunner`).

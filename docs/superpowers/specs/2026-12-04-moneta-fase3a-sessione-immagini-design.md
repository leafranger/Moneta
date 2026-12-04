# Moneta — fase 3a: sessione, foto e icone personalizzate · Design

Scritto il 2026-12-04. Prima metà della fase 3 (la seconda, 3b, è l'AI sul telefono: OCR, voce, testo libero, scontrini divisi, debiti; si progetta a parte, dopo questa).

Riferimenti: passaggio `docs/superpowers/handoff/2026-12-03-moneta-dopo-fase2b2.md`; studio `docs/superpowers/research/2026-12-04-ezb-token-foto-icone.md` (§1 endpoint di login, rinnovo e revoca; §1.5 URL firmati; §3 opzione A); design generale `2026-12-01-finanze-android-design.md` (§6 autenticazione, §13 criteri); design dell'interfaccia `2026-12-01-moneta-ui-design.md` (§7 striscia avvisi, §8.8 Impostazioni, §14.6 menu laterale).

## 1. Perché

Le foto delle transazioni e le icone personalizzate delle categorie sono sul server, ma Moneta non le mostra: oggi ci sono riquadri grigi con "Visibili nella web UI" e una "forma" generica al posto dell'icona. ezBookkeeping 2.2.0 serve quei file solo con un token derivato da una **sessione** (login con password), mai con il token API che Moneta usa (studio §2). La 3a aggiunge una sessione accanto al token API, solo per ciò che il token API non può fare, e la usa per avere foto e icone visibili anche offline.

L'utente prevede che in futuro altre funzioni di ezBookkeeping richiedano la sessione. Per ora la sessione serve solo alle immagini. Passare a "solo sessione" (opzione A1 dello studio) resta possibile più avanti e non dovrebbe costare molto: il design non deve renderlo difficile.

In più: un'intestazione del menu laterale con il nome del profilo e l'immagine del drago dell'utente.

## 2. Obiettivi, non-obiettivi, anti-obiettivi

**Obiettivi**
- **Login di sessione** come la PWA: nome utente (o email) e password, poi il codice 2FA se attivo. Viene salvato solo il token di sessione `ebk-tk-…`, cifrato come il token API. La password non viene mai salvata.
- **Schermata di login all'avvio**, dopo l'impronta, se la sessione manca o è scaduta. Ha un pulsante secondario "Accedi senza login".
- **Rinnovo** della sessione e **revoca** del token vecchio (studio §1.3), più "Esci" da Impostazioni.
- **Foto visibili** nel dettaglio della transazione (miniature vere) e a schermo intero con zoom, **anche offline**, per le transazioni degli ultimi *X* giorni (impostabile).
- **Icone personalizzate** delle categorie al posto della "forma", sempre disponibili offline.
- **Spazio delle foto:** quanto occupano e "Libera spazio" in Impostazioni.
- **Intestazione del menu** con il drago e il nome del profilo.

**Non-obiettivi**
- Aggiungere, togliere o scattare foto: arriva nella 3b insieme all'OCR dello scontrino.
- Sostituire il token API con la sessione per la sincronizzazione (A1).
- Avatar del profilo dal server: il drago è incluso nell'app.
- Icone dei conti, correzioni di saldo (tipo 1) modificabili: indipendenti dalla sessione, restano per un'altra fase.
- Login OAuth2/OIDC.

**Anti-obiettivi**
- Una sessione scaduta o mancante che blocca la sincronizzazione o l'inserimento di una spesa. Senza sessione l'app fa tutto quello che fa oggi.
- La password, o un token in chiaro, sul disco, nei log o nel database. Questo vale anche per i `?token=` delle URL firmate.
- Foto degli scontrini leggibili sul telefono senza sblocco: le foto sono dati finanziari (PRODUCT.md, principio 5).
- Perdere quello che si sta scrivendo perché la sessione scade a metà.

## 3. Vincoli e fatti

- Login, 2FA, rinnovo, revoca e logout: endpoint e risposte nello studio §1.1 e §1.3 (`authorize.json`, `2fa/authorize.json`, `2fa/recovery.json`, `v1/tokens/refresh.json`, `v1/tokens/revoke.json`, `logout.json`). Il token `REQUIRE_2FA` vale 5 minuti. Il server accetta 5 tentativi falliti al minuto per IP.
- La sessione dura 30 giorni dall'ultimo rinnovo. Il rinnovo crea un token nuovo solo se l'ultimo ha più di 1 giorno. Il server **non** revoca il vecchio: lo fa il client.
- Token derivati per immagini (`.p` foto, `.i` icone): durano 1 ora, valgono per **tutte** le foto (o icone) dell'utente e arrivano solo dentro `originalUrl` delle risposte a richieste fatte con la sessione (`transactions/get.json?with_pictures=true`, `list/all.json?with_pictures=true`, `custom_icons/list.json`). Non esiste un endpoint che dia solo il token.
- `originalUrl` usa il `RootUrl` del server. Si tengono solo percorso e `token` e si ricostruisce l'URL sul `baseUrl` in uso (`EzbConfigs.lan`).
- Il database salva già `pictures` (JSON con `pictureId` e `originalUrl`) per ogni transazione, scaricato con il token API e quindi senza token. Così deve restare: nessun `?token=` nel database.
- Accesso al server solo da casa (fase 1 LAN). Fuori casa l'app non può verificare la sessione.
- Errori della sessione: 202003 scaduto; 202001 e 202002 non valido o revocato; 202005 serve la 2FA.
- La chiave Keystore vale 5 minuti dopo lo sblocco (`AUTH_VALIDITY_SECONDS`). Leggere e scrivere segreti segue le regole di `SecretStore` (`NeedsUnlock`).

**Confermati durante i task (2026-12-04):**
- `users/profile/get.json` accetta il token API: il nome del profilo arriva dal download (`PullSync`, metadati `PROFILE_USERNAME`/`PROFILE_NICKNAME`), e il confronto "stesso utente" usa quello. Il contratto `profiloConTokenApi` è scritto ma non ancora eseguito contro il server vero.
- Le icone personalizzate sono le categorie con `iconType` 1; il file è `icons/<iconId>.png`. Per tutte le altre si usa il glifo Line Awesome.
- Login e 2FA non seguono i redirect. Il download delle immagini usa un client senza token API, e la sessione nuova si crea a ogni chiamata e non resta in memoria nel client.
- Scadenza della sessione = emissione + 30 giorni (`SESSION_DAYS`), ricalcolata a ogni rinnovo.
- Se il token nuovo di un rinnovo non si può salvare (chiave Keystore scaduta), si chiude subito sul server e il vecchio resta in uso: al prossimo sblocco si riprova.
- Immagini: AES-GCM con chiave derivata (HMAC-SHA256) dalla passphrase del database, in `noBackupFilesDir/immagini`. Indice in `cached_images` (database 5).

## 4. Approcci considerati

- **Scelto: A2, token API per la sincronizzazione e sessione solo per le immagini.** Sincronizzazione e configurazione iniziale restano come sono. Il caso peggiore senza sessione è vedere i segnaposto di oggi, mai una spesa che non parte. Contro: due credenziali da gestire e revocare.
- **A1, solo sessione per tutto.** Una sola credenziale. Però si rimette mano alla sincronizzazione già provata, una sessione scaduta ferma anche gli invii, e si perde il limite per IP dei token API. Rinviato: l'utente lo considera un passo futuro e poco costoso.
- **Scartati** (studio §3): servizio di appoggio nel homelab (C), troppo da mantenere; configurazione del server (D) e immagini in base64 (E), che non esistono. La proposta upstream (B1, token API in header su `/pictures` e `/icons`) non è un'alternativa di costruzione. Se un giorno verrà accettata, la sessione si potrà togliere.

**Foto offline: scelto scarico anticipato con conservazione impostabile.** In alternativa si poteva scaricare solo all'apertura. È stato scartato perché l'utente vuole vedere le foto anche fuori casa.

## 5. Accesso (sessione)

### 5.1 Ordine delle schermate all'avvio

```
impronta/PIN ─▶ [manca il token API] ─▶ configurazione iniziale (com'è oggi)
             └▶ [sessione assente o scaduta, e non già saltata in questo sblocco] ─▶ Login
             └▶ app
```

- **Il login non sostituisce l'impronta.** Arriva sempre dopo lo sblocco.
- Alla prima installazione l'ordine è: impronta, token API, primo download, login.
- **Sessione valida** (presente, con scadenza nota nel futuro): il login si salta.
- **"Accedi senza login"** fa entrare nell'app senza sessione. Vale fino al prossimo sblocco con l'impronta: dopo un blocco (per inattività, manuale o al riavvio) la schermata ricompare se la sessione manca ancora.

### 5.2 Schermata di login

```
        (🐉)
       Moneta
  Accedi per vedere foto e icone

  [ Nome utente o email      ]
  [ Password             👁  ]
  [        Accedi            ]   ← primario
     Accedi senza login          ← secondario
```

- Passo 2FA (se `need2FA`): campo da 6 cifre con tastiera numerica, più "Usa un codice di recupero" (`2fa/recovery.json`). Se passano i 5 minuti del token temporaneo, si torna al passo 1 con un messaggio.
- Errori in italiano, senza dettagli tecnici: credenziali sbagliate, codice sbagliato, troppi tentativi ("Riprova tra un minuto"), server non raggiungibile ("Il login funziona solo da casa"). In quest'ultimo caso "Accedi senza login" resta in evidenza.
- La password resta in memoria solo per la richiesta e il campo si svuota subito dopo. Il campo non va nei log e non viene salvato nello stato salvabile (`rememberSaveable`).
- **Stesso utente del token API** (*scelta del design*): dopo il login si confronta l'utente della risposta (`AuthResponse.user`) con il profilo letto con il token API. Se sono diversi, il login viene rifiutato ("Questo non è l'account del token API") e la sessione revocata. Con due account le foto non si troverebbero mai, con errori che sembrano una sessione rotta. Se il profilo con il token API non si può leggere (§8), si confronta con l'utente salvato dal primo login riuscito.
- Login riuscito: si salvano token di sessione, scadenza (`expiredAt` dei claims se disponibile, altrimenti ora + 30 giorni) e id del token, poi si entra nell'app e parte un giro di immagini (§6.3).
- Stile: lo stesso tema e le stesse animazioni della configurazione iniziale. Il drago in alto come nell'intestazione del menu (§8).

### 5.3 Scadenza, rinnovo e revoca

- **Rinnovo:** a ogni avvio sbloccato e a ogni giro di sincronizzazione, se c'è una sessione, `tokens/refresh.json`. Se arriva `newToken`, si salva prima il token nuovo con la sua scadenza e poi si revoca `oldTokenId`, ignorando gli errori della revoca (come `src/stores/token.ts` della PWA). Il rinnovo va fuori dal lucchetto della sincronizzazione: un rinnovo fallito non tocca invio e download.
- **Scadenza nota sul telefono:** la data salvata. Passata quella data, la sessione è considerata scaduta anche offline.
- **Scadenza o revoca scoperte dal server** (202001, 202002 o 202003 su una richiesta con la sessione): si cancella il token di sessione (non quello API) e la sessione è "scaduta".
- **Riportare al login mentre si usa l'app:** quando la sessione diventa scaduta e l'utente è nell'app, la schermata di login compare **solo a un punto sicuro**: nessun modulo aperto con dati non salvati ("+ Importo", Modifica, Dettagli, conflitto). Se un modulo è aperto, il login aspetta che venga salvato o chiuso. Se l'utente è entrato con "Accedi senza login", in questo sblocco non viene riportato al login. *Scelta lasciata al builder:* come stabilire il "punto sicuro" (per esempio l'assenza di overlay che modificano dati in `ShellState`).
- **Senza sessione:** le immagini già salvate restano visibili. Le foto mai scaricate mostrano il segnaposto di oggi, con la nota "Accedi per vederla" al posto di "Visibili nella web UI". La sincronizzazione continua con il token API.
- **"Esci"** (Impostazioni): `logout.json` se raggiungibile, poi si cancella il token di sessione. Le immagini salvate restano, finché non si usa "Libera spazio".
- **Il token API rifiutato** resta gestito come oggi (striscia "Rinnova", design UI §7) e non porta al login di sessione.

### 5.4 Archiviazione

- Token di sessione in un file separato in `SecretStore` (per esempio `session.bin`), cifrato con la stessa chiave Keystore. Scadenza e id del token (non segreti, ma legati all'account) vanno in un piccolo file cifrato accanto o nei metadati cifrati del database. *Scelta lasciata al builder.*
- "Cancella tutti i dati dal telefono" cancella anche sessione e immagini.

## 6. Immagini

### 6.1 Archivio locale

- Cartella privata nella `noBackupFilesDir` (esclusa dal backup Android), un file per immagine, **cifrato**: le foto sono scontrini e valgono come il database (anti-obiettivo §2). *Scelta lasciata al builder:* la chiave. Una possibilità è una chiave derivata dalla passphrase del database, leggibile solo dopo lo sblocco come il database. Deve funzionare con il database chiuso dal blocco: niente immagini visibili né scaricate mentre l'app è bloccata.
- Chiave del file: il percorso senza query (`pictures/<id>.<ext>`, `icons/<id>.png`), mai il token.
- Indice (id, transazione, data della transazione, dimensione, data di download) nel database cifrato. Serve per la pulizia e per mostrare lo spazio. Basta una tabella nuova, con la migrazione del database dalla versione 4 alla 5, senza forzare il download completo. La stessa migrazione aggiunge alle categorie il tipo di icona (`iconType`, oggi non salvato) per riconoscere le icone personalizzate. Nota: il download completo giornaliero tiene in locale tutte le transazioni, quindi "sempre" funziona.

### 6.2 Conservazione e pulizia

- **"Tieni le foto per"** in Impostazioni, contato dalla data della transazione. *Proposta:* scelte 30, 60, 90, 180 giorni e "sempre", con 60 come predefinito (la finestra dei movimenti).
- Dopo ogni giro di immagini si cancellano le foto di transazioni più vecchie del limite, cancellate dal server o che non hanno più quella foto.
- Una foto più vecchia del limite, aperta con rete e sessione, si scarica e si mostra. Il giro successivo la cancella (regola semplice: niente eccezioni per le foto aperte a mano).
- **"Libera spazio"**: mostra quanto occupano le foto (es. "Foto: 84 MB") e, dopo una conferma, le cancella tutte. Il giro successivo riscarica quelle dentro il limite. Le icone personalizzate non sono toccate.

### 6.3 Giro delle immagini

- Parte dopo un giro di sincronizzazione riuscito e dopo un login, solo se c'è una sessione valida e il server è raggiungibile. Non è nel lucchetto della sincronizzazione e non ne cambia l'esito né la striscia degli avvisi.
- **Icone:** `custom_icons/list.json` con la sessione. Si scaricano le icone che mancano e si cancellano quelle sparite dalla lista.
- **Foto:** per le transazioni dentro il limite con foto non ancora salvate, si prende un token `.p` da una risposta con la sessione (per esempio `transactions/get.json?with_pictures=true` su una di quelle transazioni), lo si riusa per scaricare le altre e lo si riprende quando scade o se arriva 202003. Il token derivato non si salva da nessuna parte, resta solo in memoria.
- Download con OkHttp sullo stesso client LAN. Le URL firmate non vanno nei log (`HttpLoggingInterceptor` e simili): il logger del client registra solo il percorso.
- Si interrompe al blocco dell'app, come la sincronizzazione (`SessionHooks`/`SyncJobs`).
- Rete solo da casa: scaricare in anticipo è proprio ciò che rende le foto visibili fuori.

### 6.4 Dove si vedono

- **Dettaglio della transazione:** `PictureThumbs` mostra le miniature vere (fino a 4, poi "+N", come oggi). Una foto non ancora scaricata mostra il segnaposto con il motivo: "Accedi per vederla" (senza sessione), "Si scarica a casa" (sessione valida ma offline) o "Oltre i N giorni" (fuori dal limite e senza rete).
- **Schermo intero:** toccando una miniatura si apre la galleria. Si scorre tra le foto della transazione, con pizzica e doppio tocco per lo zoom. Si chiude con Back o trascinando verso il basso, nel rispetto di "Animazioni ridotte". Lo schermo intero mantiene `FLAG_SECURE`.
- **Icone personalizzate:** ovunque oggi `CategoryIcon` ricade sulla "forma" per un'icona personalizzata (selettore, righe di Movimenti, dettaglio, tile rapide), si mostra l'immagine salvata alla stessa dimensione. Senza file si torna alla "forma". *Da verificare nel piano:* come la categoria indica un'icona personalizzata (`docs/superpowers/specs/ezb-category-icons.md`).

## 7. Impostazioni

Una sezione nuova, **"Account web"**:
- stato: "Accesso come *nome* · scade il 3 gen" oppure "Non hai fatto l'accesso";
- "Accedi" (apre la schermata di login) oppure "Esci" (con conferma);
- "Tieni le foto per: 60 giorni";
- "Spazio delle foto: 84 MB" con "Libera spazio".

La sezione Sincronizzazione e "Sostituisci token" restano come sono.

## 8. Intestazione del menu laterale

```
┌──────────────────────────────┐
│ (🐉)  Mirko                  │
│       Connesso · a casa      │
├──────────────────────────────┤
│ ⚙  Impostazioni              │
```

- Al posto dell'icona dell'app e della scritta "Moneta", il drago (`C:\Users\mirko\Pictures\leafranger-dragon.jpg`, drago viola con occhiali bianchi su fondo nero) incluso nell'app come immagine, ritagliato in un cerchio o in un quadrato arrotondato come l'icona di oggi. Lo stato di connessione resta sotto il nome.
- Il nome è il **nickname del profilo** sul server, letto con il token API durante il download (`users/profile/get.json`, *da confermare nel piano che accetti il token API*) e salvato nei metadati cifrati. *Scelta del design:* se il token API non può leggere il profilo, il nome arriva dal campo `user` delle risposte di login e rinnovo. In quel caso, con "Accedi senza login" e prima di qualsiasi login, il nome è "Moneta". L'ordine della prima installazione non cambia.
- Nessuna azione nuova al tocco.

## 9. Criteri di accettazione

- Prima installazione: impronta, token API, login con 2FA, app. Riaprendo l'app entro 30 giorni il login non compare.
- "Accedi senza login" porta all'app. Dopo il blocco e un nuovo sblocco, il login ricompare.
- Sessione revocata dalla web UI (pagina Sessioni): alla prima richiesta da casa l'app se ne accorge e mostra il login al primo punto sicuro. Una spesa a metà non va persa. La sincronizzazione continua con il token API.
- Dopo una sincronizzazione da casa con sessione, in modalità aereo si vedono le foto delle transazioni degli ultimi 60 giorni e le icone personalizzate.
- Con il limite a 30 giorni, le foto più vecchie spariscono al giro successivo. "Libera spazio" porta lo spazio a 0 e il giro dopo riscarica.
- Nessun `?token=`, password o token di sessione nel database, nei log (logcat) o in file non cifrati. Le immagini sul disco non si aprono come JPEG o PNG.
- Rinnovo: con una sessione di più di un giorno, dopo l'avvio la pagina Sessioni della web UI mostra un solo token di Moneta (il vecchio è revocato).
- Il nome del profilo e il drago sono nel menu.
- `./gradlew :ezb-api:test :app:testDebugUnitTest` e `:app:assembleDebug` verdi. Prova sul Realme GT 2.

## 10. Lasciato al builder

- La struttura del codice: dove vive la sessione (un `SessionManager` accanto ad `AppContainer`), un client `ezb-api` per i nuovi endpoint (stessa `HttpCore`, endpoint fuori da `api/v1` per login e 2FA).
- Cifratura delle immagini e libreria di caricamento (Coil con un fetcher che decifra, oppure un loader proprio).
- Concorrenza e limiti dei download, dimensione delle miniature (decodifica ridotta).
- Come si indica il "punto sicuro" per il ritorno al login.
- Dettagli visivi della schermata di login e della galleria, dentro il tema esistente.

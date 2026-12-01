# Finanze — app Android per ezBookkeeping · Design

Data: 2026-12-01 · Stato: bozza da approvare · Sostituisce, per la parte client, il brief "Finanze PWA" (la PWA è scartata, vedi Approcci).

Documenti collegati: "ezBookkeeping – current setup" (30/11/2026), "Finanze PWA — Brief tecnico".

## 1. Perché

ezBookkeeping 2.2.0 gira in homelab e funziona come archivio, ma per l'uso quotidiano dal telefono ha due problemi:

1. **Accesso.** Da fuori casa serve l'app Tailscale, da accendere e spegnere a mano; mentre è attiva il DNS privato del telefono (`dns.adguard.net`, blocco pubblicità) non è usabile.
2. **Interfaccia.** La web UI non è comoda per lo scopo principale: aprire il telefono e registrare una spesa in pochi secondi.

In più l'utente vuole cose che ezBookkeeping non fa: negozio come dato vero, scontrini divisi tra persone con debiti/crediti, AI sul telefono senza dipendere dal PC fisso, analisi più utili.

## 2. Obiettivi, non-obiettivi, anti-obiettivi

**Obiettivi**

- App Android nativa, un solo utente (il proprietario), uso principale dal telefono (Realme GT 2).
- Si apre sull'inserimento; spese frequenti a un tap; tipo (uscita / entrata / trasferimento) a un tap o uno swipe.
- Inserimento da foto scontrino, voce e testo libero, con riconoscimento **sul telefono**, offline.
- Funziona sempre offline (consultazione completa e inserimento); si sincronizza con ezBookkeeping senza duplicati né perdite.
- Negozio come campo di prima classe; scontrini divisi per riga con ruoli (mio, pagato da X, di Y, offerto, ignorato) che generano debiti/crediti.
- Pagina Analisi: speso per periodo e categoria, entrate, dove (negozi), debiti/crediti per persona, più analisi aggiuntive (§9).
- Nessuna app Tailscale sul telefono e DNS privato intatto.

**Non-obiettivi (per ora)**

- iOS, tablet, web, multiutente (il padre potrà avere un account ezBookkeeping, ma non è un requisito dell'app).
- Notifiche push; import estratti conto Postepay/PayPal (restano attività separate).
- Fallback AI in cloud.
- Dettaglio visivo della UI: sarà oggetto di una sessione dedicata (vedi §12).

**Anti-obiettivi (fallimento anche se "funziona")**

- Qualunque esposizione nuova del homelab a internet: porte sul router, Tailscale Funnel, tunnel di terze parti che decifrano il traffico.
- Transazioni duplicate o perse dalla sincronizzazione.
- Dati finanziari leggibili da chi ha il telefono sbloccato ma non l'app, o dal backup Android.
- Modifiche a ezBookkeeping (codice, versione, database) per ottenere funzioni che l'app può fare da sola.
- Bozza AI salvata senza conferma esplicita.

## 3. Vincoli

- ezBookkeeping resta **l'unica fonte ufficiale** dei dati. Nessun nuovo database server-side.
- Versione server bloccata a 2.2.0; le API non documentate vanno isolate dietro l'adapter e coperte da test contro la 2.2.0.
- Stato homelab da preservare (indirizzi, reti, certificati, Tailnet Lock): vedi "current setup". Ogni modifica infrastrutturale: leggere lo stato, backup dei file, piano di rollback, un cambiamento per volta.
- Commenti e documentazione in italiano.
- Nessun segreto nel repository, nei log o nelle risposte.

## 4. Approcci considerati

### 4.1 Piattaforma

| Opzione | Esito | Motivo |
| --- | --- | --- |
| **Kotlin + Jetpack Compose** | **Scelto** | Accesso diretto a ML Kit, LiteRT/MediaPipe, SpeechRecognizer, Keystore, WorkManager e a una libreria Go (`tsnet`) via `gomobile`. Strumenti Android già presenti sul server |
| Flutter | Scartato | UI veloce da fare, ma Tailscale, LLM e Keystore richiedono codice nativo e canali di piattaforma: due app in una |
| React Native / Expo | Scartato | Stessi limiti di Flutter |
| PWA (brief precedente) | Scartato | Non può incorporare Tailscale (servirebbe sempre l'app Tailscale, cioè il problema 1), niente Keystore, LLM nel browser debole. Inoltre il problema dell'"origin unica" LAN/tailnet sparisce con un'app nativa |

### 4.2 Accesso al server

| Opzione | Esito | Motivo |
| --- | --- | --- |
| **Fase 1 — sync sul Wi-Fi di casa** | **Scelto, prima** | Zero esposizione nuova, rischio basso, app utile subito |
| **Fase 2 — Tailscale incorporato (`tsnet`)** | **Scelto, dopo uno spike** | Stessa esposizione di oggi (solo tailnet), niente VPN di sistema, DNS privato intatto. È la parte più rischiosa |
| App Tailscale accesa a mano | Scartato | È il problema da risolvere |
| Cloudflare Tunnel + Access | Scartato | Cloudflare termina TLS e vede i dati; serve un dominio proprio |
| Porta aperta + mTLS | Scartato | Apre una porta del router |
| Tailscale Funnel | Scartato | Login pubblico su internet |

### 4.3 AI

| Opzione | Esito | Motivo |
| --- | --- | --- |
| **OCR + dettatura + LLM testuale piccolo, tutto sul telefono** | **Scelto** | Offline, indipendente dal PC, leggero sul GT 2 |
| LLM multimodale sul telefono (foto → bozza) | Scartato | Troppo pesante per Snapdragon 888 / 8–12 GB |
| Endpoint AI di ezBookkeeping (Ollama sul PC) | Opzionale | Rinforzo facoltativo a casa con PC acceso; non necessario |

## 5. Architettura

```
┌────────────────────── Telefono (app Finanze) ──────────────────────┐
│ UI (Compose)                                                       │
│   ├─ Inserimento   ├─ Movimenti   ├─ Analisi   ├─ Conti/Persone    │
│ Dominio: bozze, ruoli scontrino, spese rapide, calcoli analisi     │
│ AI locale: ML Kit OCR · SpeechRecognizer · LLM (LiteRT/MediaPipe)  │
│ Repository locale: Room + SQLCipher (replica + outbox + allegati)  │
│ Sync Engine (WorkManager + all'apertura)                           │
│ Adapter API ezBookkeeping 2.2.0 (OkHttp)                           │
│ Trasporto: LAN (fase 1) | tsnet incorporato (fase 2)               │
└──────────────┬───────────────────────────────┬─────────────────────┘
               │ casa: 192.168.1.59:443        │ fuori: tailnet
               │ SNI/Host finanze.leafhomelab  │ finanze.taile13f20.ts.net
               ▼                               ▼
          Traefik ──────────► ezBookkeeping 2.2.0 ◄────── sidecar Tailscale
```

- **UI** non conosce il formato delle API: parla solo con il dominio e il repository locale.
- **Adapter API** è l'unico punto che conosce JSON, percorsi e quirk di ezBookkeeping 2.2.0.
- **Repository locale** è la fonte per la UI: la UI legge sempre da lì, mai dalla rete.
- **Sync Engine** è l'unico componente che sposta dati tra repository locale e adapter.

## 6. Accesso e trasporto

### Fase 1 — LAN

- L'app risolve `finanze.leafhomelab.duckdns.org` sempre a `192.168.1.59` (resolver personalizzato in OkHttp), così SNI, `Host` e certificato Let's Encrypt sono corretti e il DNS del telefono non serve. Traefik instrada per nome host: senza `Host` giusto risponde 404.
- "A casa" = la connessione a `192.168.1.59:443` risponde entro un timeout breve e `GET /api/v1/systems/version.json` restituisce 2.2.0. Nessuna dipendenza dal nome della rete Wi-Fi.
- Certificate pinning: sulla chiave pubblica intermedia Let's Encrypt o sulla CA, non sul certificato foglia (rinnovato ogni 90 giorni). Scelta di dettaglio lasciata al builder, con fallback documentato.

### Fase 2 — Tailscale incorporato

- Libreria Go con `tsnet` compilata con `gomobile` in un AAR. Espone all'app un dialer (o un proxy HTTP su `127.0.0.1` dentro il processo) verso `finanze.taile13f20.ts.net:443`. OkHttp lo usa solo per questo host.
- Stato `tsnet` nella directory privata dell'app (backup Android escluso).
- Primo avvio: login Tailscale una volta, poi firma del nodo sotto Tailnet Lock (`docker exec ezbookkeeping-ts tailscale lock sign nodekey:...`) e disattivazione della scadenza chiave dalla console admin.
- **Spike obbligatorio prima di costruire la fase 2**, criteri: si connette dal GT 2 su rete mobile; nessuna VPN di sistema; DNS privato intatto; tempo di prima connessione e consumo batteria accettabili; funziona dopo che Android ha ucciso il processo.
- Se lo spike fallisce, l'app resta in fase 1 (offline + sync a casa) e la decisione torna all'utente.

### Autenticazione

- Un **token API dedicato al telefono**, generato dall'utente in Settings > Security e incollato una volta nell'app (o letto da QR mostrato sul PC). Mai nel repository, nei log, negli URL.
- Conservato cifrato con una chiave del Keystore Android (non esportabile, preferibilmente StrongBox se disponibile).
- Sul server, limitazione IP dei token API (`APITokenAllowedRemoteIPs` nel codice 2.2.0; chiave di config `api_token_allowed_remote_ips` secondo il documento di setup, da verificare in `pkg/settings` prima di usarla) alla LAN e agli IP che ezBookkeeping vede dal sidecar. **Attenzione:** la limitazione è globale e vale per tutti i token API, compreso quello in `~/.ebk-token`, non solo per quello del telefono. È l'unica modifica di configurazione a ezBookkeeping prevista, ed è facoltativa.
- Token revocato o scaduto (risposta di errore di autenticazione): l'app blocca la sync, mantiene i dati locali e la coda, chiede un nuovo token.
- Telefono perso: revoca del token da Settings > Security; in fase 2 anche rimozione del nodo dal tailnet.

## 7. Dati locali

### Sicurezza

- Room con SQLCipher; chiave casuale a 256 bit, avvolta da una chiave Keystore che richiede autenticazione biometrica o PIN di sistema con validità limitata (es. 5 minuti) → blocco automatico dell'app per inattività.
- Foto in attesa salvate cifrate (Jetpack Security / Tink) nella directory privata.
- `android:allowBackup=false` (o regole di esclusione) per database, foto, token e stato tsnet.
- Logout: cancella token, database, allegati, stato tsnet e modelli scaricati se richiesto.
- Limiti dichiarati: protegge da accesso al telefono senza sblocco dell'app e da estrazione del backup; non protegge da un telefono compromesso con root.

### Schema (indicativo)

| Tabella | Contenuto |
| --- | --- |
| `transactions` | replica dei campi di `TransactionInfoResponse` + `localId` (UUID), `remoteId` (stringa o null), `syncStatus`, `baseHash` (hash dell'ultima versione vista sul server), `receiptGroupId`, `localUpdatedAt` |
| `accounts`, `categories`, `tags`, `tag_groups` | replica dal server |
| `templates` | template ezBookkeeping (tipo NORMAL) usati come spese rapide; più i suggerimenti calcolati localmente |
| `schedules` | template di tipo SCHEDULE (ricorrenze), sola lettura |
| `receipts` | scontrino: foto locale, testo OCR, righe (descrizione, prezzo, ruolo, persona) |
| `outbox` | operazione, entità, `localId`, payload, `clientSessionId`, creazione, tentativi, stato, ultimo errore |
| `metadata` | ultima sync per intervallo, versione server, preferenze |

Stati di sync: `pending`, `processing`, `synced`, `failed`, `needs_review`, `conflict`.

## 8. Sincronizzazione

Fatti verificati sul sorgente 2.2.0 (`pkg/models/transaction.go`, `pkg/api/transactions.go`, `cmd/webserver.go`):

- `transactions/add.json` accetta `clientSessionId`. Se il server ha `EnableDuplicateSubmissionsCheck` attivo e lo stesso `clientSessionId` è già stato visto, **non crea un duplicato e restituisce la transazione esistente** (successo). La durata della memoria anti-duplicato non è visibile (sta in `pkg/duplicatechecker`).
- `transactions/add_batch.json`: massimo 10, solo entrate e uscite, **nessun** `clientSessionId` → non usato dall'app.
- `TransactionInfoResponse` **non espone** `createdTime`/`updatedTime`: niente "modificato da" lato server.
- Liste: `transactions/list/all.json` con `start_time`/`end_time` (tutti i risultati, nessuna paginazione); `transactions/list.json` paginato (max 50) con `max_time`/`min_time` su `timeSequenceId`.
- `comment` massimo 255 caratteri; massimo 10 tag e 10 foto per transazione.

### Regole

1. **Ogni creazione** porta `clientSessionId = localId`. Prima della prima sync il builder verifica che `EnableDuplicateSubmissionsCheck` sia attivo sul server e quanto dura la memoria; se è spento, la decisione su attivarlo torna all'utente (è una modifica di config).
2. **Timeout ambiguo su add:** ritentare con lo stesso `clientSessionId` solo entro la durata della memoria anti-duplicato. Oltre, prima cercare sul server una transazione con stesso tipo, importo, conto, ora (±1 minuto) e categoria; se trovata, collegarla; se ce n'è più di una o nessuna con certezza, `needs_review`.
3. **Pull:** all'apertura e periodicamente quando il server è raggiungibile: conti, categorie, tag, template; transazioni con `list/all.json` su una finestra mobile (ultimi 60 giorni) e, una volta al giorno, lo storico completo (dati piccoli: ~250 KB oggi). Le transazioni presenti in locale come `synced` ma assenti sul server nella finestra letta sono state cancellate altrove → rimosse localmente.
4. **Rilevamento conflitti senza timestamp server:** per ogni transazione si conserva `baseHash`. Server cambiato (hash diverso da `baseHash`) e locale non modificato → si accetta il server. Locale modificato e server invariato → si invia la modifica. Entrambi cambiati, o modificata da una parte e cancellata dall'altra → `conflict`, mostrato all'utente con le due versioni. Niente last-write-wins cieco.
5. **Scontrini divisi:** generano più transazioni con lo stesso `receiptGroupId`; ognuna è un'operazione outbox indipendente e idempotente. Lo stato del gruppo è "completo" solo quando tutte sono `synced`.
6. **Quando gira:** all'apertura e al ritorno in primo piano; WorkManager periodico con vincolo di rete come miglioramento opportunistico.
7. **Ordine nella outbox:** creazioni di entità di supporto (tag Luogo nuovo, conto persona nuovo) prima delle transazioni che le usano; gli ID remoti vengono sostituiti nei payload in coda.

## 9. Funzioni

### Inserimento (schermata iniziale)

- Tipo uscita / entrata / trasferimento con un tap o uno swipe.
- **Spese rapide**: template ezBookkeeping (tipo NORMAL, sincronizzati con la web UI) più suggerimenti calcolati dallo storico (combinazioni ricorrenti di negozio, importo, conto, fascia oraria). Un tap = bozza pronta da confermare, oppure salvataggio diretto se l'utente lo imposta per quella spesa rapida.
- Campi: importo, conto, categoria/sottocategoria, **negozio**, altri tag, data e ora, descrizione.
- Pulsanti foto scontrino, dettatura, testo AI.

### Negozio

- Campo dedicato nell'app; sul server è un tag del gruppo `Luogo`. Negozio nuovo → creato con `transaction/tags/add.json` nel gruppo `Luogo`.

### Scontrini e ruoli

| Ruolo della riga | Transazioni generate |
| --- | --- |
| Mia, pagata da me | Uscita dal mio conto (somma delle righe "mie") |
| Mia, pagata da X | Uscita con conto di origine = conto debito "X" (categoria corretta, debito verso X cresce) |
| Di Y, pagata da me | Trasferimento dal mio conto al conto credito "Y" |
| Offerta da X | Nessun movimento; nota "offerto da X: <riga>" nella descrizione della spesa dello stesso scontrino |
| Ignorata | Nulla |

- Ruoli assegnabili toccando le righe o con una frase ("lo spritz me l'ha pagato Nicola, il panino non è mio"), sempre con anteprima delle transazioni e conferma.
- Conto persona creato al primo utilizzo (`accounts/add.json`), come da modello già pianificato. Rimborso = trasferimento tra conto personale e conto persona.
- **Righe dello scontrino:** l'elenco completo resta nel database dell'app (`receipts`); nella descrizione della transazione va un riassunto compatto entro i 255 caratteri. La foto viene caricata con `transaction/pictures/upload.json` (non documentato, verificare) e collegata con `pictureIds`, così lo scontrino resta anche sul server.

### Riconoscimento AI (sul telefono)

- **Foto:** ML Kit Text Recognition (modello latino incluso nell'app, offline) → testo con righe e posizioni.
- **Voce:** `SpeechRecognizer` di Android in italiano con riconoscimento offline (pacchetto lingua da scaricare); se non disponibile sul GT 2, Whisper (whisper.cpp) incluso nell'app.
- **Interpretazione:** prima un parser deterministico (importi, date relative come "ieri", parole chiave conto come "contanti"/"CONTANTE"); poi un LLM piccolo (famiglia Gemma, 1–2 miliardi di parametri, quantizzato, via LiteRT-LM o MediaPipe LLM Inference) che produce JSON vincolato a uno schema: righe, totale, negozio, categoria scelta **solo** tra le categorie esistenti, conto, tag, ruoli dalle frasi. Il modello non sta nell'APK. I modelli Gemma su Hugging Face richiedono l'accettazione della licenza con un account, quindi l'app non li scarica da internet: il file viene scaricato una volta sul laptop e copiato sul telefono (via `adb` o importazione dal file manager), con controllo hash nell'app. *Scelta di Claude.*
- Output = bozza modificabile; nessun salvataggio senza conferma.
- Se il modello non è disponibile o è troppo lento, il parser deterministico produce comunque una bozza parziale e l'inserimento manuale resta sempre possibile.
- Rinforzo facoltativo: a casa, "chiedi al PC" usa `llm/transactions/recognize_receipt_image.json` (non documentato, Ollama sul PC).

### Analisi

- Periodo: oggi, settimana, mese, anno, intervallo libero; confronto col periodo precedente.
- Uscite ed entrate per categoria e sottocategoria; da dove vengono le entrate.
- Dove: per negozio (tag Luogo).
- Debiti e crediti per persona (saldi dei conti persona) con storico.
- In più: proiezione di fine mese con le ricorrenze incluse; abitudini (quante volte, quanto, es. caffè); necessari contro sfizi (tag `Tipo`); con chi (tag `Con chi`); giorni e ore di spesa; storico prezzi per articolo (dalle righe degli scontrini); costo annuo degli abbonamenti.
- Tutto calcolato sul telefono dalla replica locale, offline.

### Conti e ricorrenze

- Saldi di Cash, PostePay, PayPal e conti persona; movimenti per conto; trasferimenti.
- Ricorrenze (template SCHEDULE: Claude Pro, Kena Mobile) mostrate con calendario e prossime scadenze, sola lettura: il motore resta quello del server.

### Impostazioni e diagnostica

- Stato connessione (casa / tailnet / offline), ultima sync, operazioni in coda e in errore, conflitti da risolvere.
- Gestione modello AI (scarica, elimina, prova velocità).
- Token (sostituisci, rimuovi), blocco app, logout con cancellazione dati.

## 10. Repository e lavoro tra laptop e homelab

- Un repository Git privato su GitHub, nome proposto `finanze-android`, con: codice app, modulo Go `tsnet`, `docs/` (questo design, decisioni, procedure di recovery), test dell'adapter contro ezBookkeeping 2.2.0.
- La sessione Claude sul laptop sviluppa l'app; la sessione in homelab legge lo stesso repo per le parti server (verifiche config, firma del nodo, test contro il server vero). Sincronizzazione con push/pull, mai copie manuali.
- Nessun segreto nel repo: token, chiavi Tailscale, `.env` esclusi da `.gitignore` e verificati prima di ogni commit.
- Build: Gradle sul laptop; il server ha già strumenti Android ma non è necessario usarli.

## 11. Prerequisiti homelab (prima della prima sync reale)

Da verificare sul server, non da assumere:

1. **Backup del database** ezBookkeeping verificato e ripristinabile (oggi esiste una sola copia manuale). La prima sync scrive sul database vero.
2. `EnableDuplicateSubmissionsCheck`: stato attuale e durata della memoria.
3. Endpoint foto (`EnableTransactionPictures`) attivo.
4. Chiave di config per la limitazione IP dei token e IP che ezBookkeeping vede dal sidecar.
5. Attività aperte del documento di setup ancora valide (vecchia auth key Tailscale, `.env.save`, `~/.ebk-token`, transazioni di test, saldi iniziali): non bloccanti per l'app, ma da chiudere.

## 12. Fasi

| Fase | Contenuto | Fatto quando |
| --- | --- | --- |
| 0 | Repo, prerequisiti §11, test dell'adapter contro 2.2.0 (anche endpoint non documentati) | Test verdi contro il server vero; backup ripristinato con successo |
| 1 | Scheletro app, database cifrato, token nel Keystore, pull iniziale, consultazione offline | Dati reali visibili offline sul GT 2 |
| 2 | Inserimento manuale, spese rapide, negozio, outbox, sync sicura, conflitti | Criteri di accettazione sync (§13) superati |
| 3 | AI locale: OCR, voce, LLM, ruoli scontrino, debiti | Scontrino reale diviso tra persone registrato correttamente |
| 4 | Analisi, conti, ricorrenze | Pagina Analisi su dati reali |
| 5 | Spike `tsnet`; se ok, accesso da fuori casa | Criteri §6 superati |
| 6 | Consolidamento: test sicurezza, quota, perdita rete, aggiornamenti app | Tutti i criteri §13 |

La UI/UX dettagliata (layout, stile, animazioni) si progetta in una sessione dedicata, prima della fase 2; le fasi 0–1 usano schermate essenziali.

## 13. Criteri di accettazione

- Si apre senza rete e mostra tutti i dati sincronizzati.
- Una spesa creata offline sopravvive a chiusura e riavvio e viene sincronizzata una sola volta.
- Un timeout dopo `add` non crea duplicati (test con server che salva e poi non risponde).
- Una transazione modificata sia sul telefono sia nella web UI produce un conflitto visibile, non una sovrascrittura silenziosa.
- Una transazione cancellata nella web UI sparisce dal telefono.
- Foto acquisite offline restano disponibili fino all'upload.
- Modello AI assente o lento non impedisce l'inserimento.
- Token revocato: sync bloccata, dati locali e coda intatti, richiesta di nuovo token.
- Database e token non estraibili dal backup Android; app bloccata dopo inattività.
- Aggiornamento dell'app non perde database né coda.
- Nessuna nuova porta, Funnel o tunnel esterno sul homelab.

## 14. Lasciato al builder

- Scelta esatta del modello LLM e del runtime dopo benchmark sul GT 2 (target: bozza da testo in meno di 5 s).
- Dettagli del pinning TLS, intervalli di WorkManager, dimensione della finestra di pull.
- Formato compatto delle righe nella descrizione (entro 255 caratteri).
- Struttura dei moduli Gradle.

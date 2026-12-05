# Moneta — fase 3b.1: bozza AI da foto, testo e voce · Design

Scritto il 2026-12-05. È la prima metà della fase 3b. La seconda, la **3b.2**, porta la scheda Debiti (saldi per persona, storico, "Ho restituito / Mi ha restituito") e si progetta a parte, dopo questa. La fase 3 si chiude con la versione 0.4.0.

Riferimenti:
- design generale `2026-12-01-finanze-android-design.md`: §9 "Scontrini e ruoli" e "Riconoscimento AI", §4.3 AI;
- design dell'interfaccia `2026-12-01-moneta-ui-design.md`: §8.3 e §8.4, colori §5 (lime = cose buone, arancio = debiti e incertezza);
- passaggio `docs/superpowers/handoff/2026-12-04-moneta-dopo-fase3a.md`;
- bozze approvate dall'utente: `2026-12-05-moneta-fase3b1-bozze-attesa.html` (attesa) e `2026-12-05-moneta-fase3b1-bozze-riepilogo.html` (riepilogo finale, v4).

## 1. Perché

L'utente vuole inserire **in fretta una registrazione complessa**: fotografa uno scontrino, oppure dice o scrive una frase, e ottiene una bozza già pronta che corregge solo se serve. Il caso che conta di più è **separare i conti**: "di questo scontrino ho preso solo questo e quello", "lo spritz di Nicola l'ho pagato io". Oggi in Moneta i pulsanti Scrivi, Foto e Voce di Inserisci sono segnaposto ("in arrivo").

L'utente preferisce che l'AI lavori **sul telefono** (local-first). Il cloud (Gemini) gli va bene solo come prova da accendere a mano: non vuole mandare sempre gli scontrini ai server di Google.

## 2. Obiettivi, non-obiettivi, anti-obiettivi

**Obiettivi**
- **Tre ingressi, una bozza.** Da Inserisci: **Foto** (scatto dello scontrino più una frase facoltativa, scritta o dettata), **Scrivi** (solo frase), **Voce** (dettatura che riempie la frase). Tutti producono la stessa bozza.
- **Divisione guidata dalla frase.** I ruoli delle righe li decide quello che l'utente dice (§5).
- **Attesa che mostra il lavoro**, non una rotellina (§6.2).
- **Riepilogo compatto** con Conferma e Modifica (§6.3).
- **Transazioni corrette alla conferma**: la spesa propria, i crediti e i debiti verso le persone come conti Credito (§7), la foto dello scontrino caricata e collegata sul server, e il riassunto delle righe nella descrizione.
- **Motore intercambiabile**: sul telefono per impostazione predefinita, Gemini come opzione di prova, e un motore "che guarda la foto" (strada B) aggiungibile in seguito senza toccare l'interfaccia.
- **Gestione del modello** in Impostazioni: installare, togliere, provarne la velocità.

**Non-obiettivi**
- La scheda Debiti di Conti con saldi, storico e rimborsi: è la 3b.2. Il saldo di ogni persona però si vede già nella web UI.
- Lo storico dei prezzi per articolo: le righe si salvano già (§7.4), l'analisi arriva con la fase 4.
- Aggiungere foto a una transazione esistente senza AI. *Proposta*, non chiesta dall'utente: il caricamento della foto (§7.3) la rende facile, ma resta fuori.
- Il motore della strada B (modello multimodale sul telefono): resta un candidato secondario e non si costruisce ora.
- "Chiedi al PC" (endpoint AI di ezBookkeeping con Ollama).

**Anti-obiettivi**
- **Una transazione salvata senza conferma esplicita** (PRODUCT.md). La bozza non è una transazione.
- **Uno scontrino o una frase che escono dal telefono senza che l'utente lo sappia.** Con Gemini spento non esce nulla. Con Gemini acceso l'utente ha letto un avviso chiaro.
- **Centesimi che non tornano.** Le somme e le divisioni le calcola il codice, mai il modello (§5.3).
- **Il modello che inventa** categorie, conti o persone che non esistono senza dirlo. Una persona nuova si vede come tale (§5.4).
- **Perdere la bozza** perché l'app si è bloccata durante l'attesa.
- **Inserimento manuale ostacolato.** Senza modello, o con il modello lento o in errore, "+ Importo" resta com'è. Testo e voce producono comunque una bozza parziale (§8.3).

## 3. Vincoli e fatti

- Telefono: Realme GT 2, Snapdragon 888, Android 14. Gemini Nano (AICore) non è disponibile su questo telefono.
- Server: ezBookkeeping 2.2.0, solo dalla rete di casa. Fuori casa la conferma mette le transazioni in coda, come oggi.
- Tipi di conto ezBookkeeping (`AccountDto.category`): 1 contanti, 2 conto corrente, 3 carta di credito, 4 virtuale, 5 debito, 6 credito, … L'utente oggi **non ha conti per persone**.
- Sincronizzazione: coda locale (`OutboxEntity`, `PushSync`) con anti-duplicato `clientSessionId`. Negozi nuovi già creati come tag del gruppo "Luogo".
- Foto: si caricano con `transaction/pictures/upload.json`, non documentato. Verificato sul sorgente 2.2.0 (`pkg/api/transaction_pictures.go`, `cmd/webserver.go`):
  - la rotta esiste solo con `enable_transaction_picture = true` nella configurazione del server (spenta di base); senza, il server risponde 404;
  - il token va nell'intestazione: il server accetta sia la sessione sia il token API. L'app usa la sessione della 3a, per scelta dell'utente;
  - campo multipart `picture`, più un `clientSessionId` facoltativo che evita una seconda copia se l'invio si ripete;
  - al massimo 10 MB (`max_transaction_picture_size`), un file vuoto è rifiutato;
  - formati riconosciuti dall'estensione del nome: jpg, jpeg, png, gif, webp;
  - la foto si collega con `pictureIds` in `add.json` o `modify.json`; `modify.json` aggiunge le foto nuove e stacca quelle non elencate.
- Descrizione della transazione: al massimo 255 caratteri.
- Nel design generale §9 i modelli e il runtime sono "Gemma 1–2B via LiteRT-LM o MediaPipe". MediaPipe LLM Inference è ora in sola manutenzione: si usa **LiteRT-LM** (API Kotlin stabile). L'utente può creare l'account Hugging Face che serve per i modelli Gemma.
- Velocità attesa, da misurare: un modello piccolo da circa 2 miliardi di parametri genera una decina di token al secondo su telefoni più recenti dell'888. Uno scontrino richiederà decine di secondi, e l'utente accetta di aspettare se l'attesa è interessante.
- Il blocco per inattività chiude il database cifrato (sessioni della 2a e della 3a).

## 4. Approcci considerati

- **Scelto: A, due passi sul telefono.** Prima ML Kit Text Recognition (modello latino incluso nell'app, offline, meno di un secondo) legge la foto: righe di testo con la loro posizione. Poi un modello di testo piccolo (LiteRT-LM) riceve testo e frase e produce la bozza in uno schema fisso, un pezzo alla volta.
  - Pro: i passi intermedi si possono mostrare (lettura sulla foto, righe che arrivano), il modello lavora solo su testo, quindi è più leggero e veloce, e lo stesso secondo passo serve a Scrivi e Voce.
  - Contro: due pezzi, e la lettura può sbagliare su scontrini stropicciati o a colonne.
- **Tenuto come secondario: B, un solo modello che guarda la foto** (Gemma multimodale, o MiniCPM-V da circa 1,3 miliardi di parametri). Capisce meglio l'impaginazione, ma sull'888 è più lento, usa 3–4 GB e non ha passi intermedi da mostrare. L'utente vuole poterlo aggiungere più avanti come motore. L'interfaccia dei motori (§8.1) deve permetterlo.
- **Opzione di prova: Gemini via API**, con la chiave dell'utente. Riceve foto e frase e restituisce lo stesso schema.
- **Scartati:**
  - **Gemini Nano**: non supportato sul GT 2.
  - **Modelli di decisione** (Jev, Laya, nanojev): sanno solo scegliere tra opzioni date e non estraggono righe e importi. Jev è anche un servizio a pagamento. Potrebbero aiutare a classificare, ma il modello principale lo fa già.
  - **Solo parser a regole**: non capisce "lo spritz di Nicola l'ho pagato io".

**Debiti e crediti: scelto un conto per persona di tipo Credito (6).** Saldo positivo: la persona deve all'utente. Saldo negativo: l'utente deve alla persona.
- Scartati due conti per persona (Credito più Debito): doppi, e il saldo netto va calcolato a mano.
- Scartato un conto unico più tag della persona: la web UI non mostrerebbe i saldi per persona, e un tag sbagliato falserebbe il saldo senza avvisi.
- Nella web UI i movimenti verso le persone appaiono come trasferimenti; in Moneta si mostrano in modo più chiaro (§6.3).

## 5. Come si interpreta

### 5.1 Ruoli delle righe

| Cosa dice l'utente (esempi) | Ruolo | Cosa si registra alla conferma |
| --- | --- | --- |
| *(nessuna frase)* | tutte **mie** | una spesa da conto scelto |
| "panino e acqua sono miei" | quelle righe **mie**, le altre **ignorate** | spesa con la somma delle righe mie; il resto l'hanno pagato gli altri per conto loro |
| "lo spritz di Nicola l'ho pagato io" | **di Nicola** | trasferimento conto → Nicola (Nicola deve all'utente) |
| "il mio caffè l'ha pagato Nicola" | **mia, pagata da Nicola** | spesa dalla categoria giusta **con conto di origine Nicola** (l'utente deve a Nicola) |
| "Nicola mi ha offerto l'acqua" | **offerta da Nicola** | nessun movimento; nota "offerto da Nicola: Acqua" nella descrizione della spesa |
| "il caffè è di Luca" (pagato da Luca) | **ignorata** | nulla |
| "il vino l'abbiamo diviso io e Nicola, ho pagato io" · "metà a testa" | **divisa** tra le persone, con le quote | la mia quota nella spesa; la quota di Nicola nel trasferimento verso Nicola |

**Divisa** serve per una riga condivisa, che non è né mia né di un altro: bottiglia di vino in due, pizza in tre. Una frase che vale per tutto ("metà a testa") rende divise tutte le righe. Una frase precisa ("la pizza metà a testa, la birra è mia") vale solo per quelle righe. Divisa si combina con chi ha pagato: con "metà a testa, ha pagato Nicola" la mia quota diventa una spesa con conto di origine Nicola. Il modello dà le **quote** (parti uguali o frazioni dette), non gli importi (§5.3). Nel chip si legge "Divisa · Nicola". Nella barra la riga si spezza tra le persone, e in Modifica si cambiano persone e quote.

### 5.2 Cosa riceve e cosa restituisce il motore

- **Ingresso:**
  - righe lette (testo e posizione) oppure nulla;
  - la frase;
  - data e ora attuali;
  - l'elenco chiuso di categorie (con id), conti, persone (conti Credito), negozi (tag Luogo) e tag usabili;
  - il conto abituale.
- **Uscita**, in uno schema fisso che il codice controlla:
  - negozio;
  - data e ora;
  - totale dello scontrino se letto;
  - righe (descrizione, importo in centesimi come letto, ruolo, persona o persone, quote se divisa, chi ha pagato);
  - categoria;
  - conto;
  - tag;
  - per ogni campo, se è **incerto**.
- Il modello sceglie categoria, conto, persona e tag **solo dall'elenco**. Un nome di persona fuori elenco è ammesso solo come "persona nuova" (§5.4). Qualsiasi altro valore fuori elenco si scarta e il campo diventa incerto.
- Le risposte non valide (schema rotto, importi illeggibili) non bloccano: si tiene ciò che è valido e il resto diventa incerto.

### 5.3 Conti fatti dal codice

- Gli importi delle righe vengono dalla lettura dello scontrino (o dalla frase). Le somme per ruolo e persona le fa il codice.
- Le righe divise si spezzano per quote al centesimo. L'eventuale centesimo che avanza va all'utente: è *una scelta del design*, da correggere in Modifica se serve.
- Se la somma delle righe non coincide con il totale letto, si mostra l'avviso arancio con la differenza (design UI §8.4). La bozza resta confermabile.

### 5.4 Persone

- Una persona è un conto di tipo Credito (6). Tutti i conti Credito sono persone: l'utente non ne ha altri.
- **Fino alla 3b.2** le persone **non** contano nel patrimonio di Conti, e **non** compaiono come conto proposto in "+ Importo". Restano sceglibili come destinazione dei trasferimenti e come conto in Modifica. In Conti stanno in fondo all'elenco, sotto "Persone", con il saldo. *Scelta di Claude*, perché il primo scontrino diviso non cambi il patrimonio né affolli i selettori.
- Se il nome non corrisponde a un conto esistente, la bozza mostra "Nicola (nuovo)". Il conto si crea solo **alla conferma**, con saldo iniziale 0, e solo se la bozza lo usa ancora.
- Il nome si confronta senza maiuscole né accenti. Se è ambiguo (due conti "Luca …"), la persona è incerta e si sceglie in Modifica.
- Ogni movimento con una persona riceve anche il tag della persona nel gruppo "Con chi". Il conto dice chi deve cosa, il tag dice con chi si era. Se il gruppo "Con chi" non esiste sul server, *va verificato nel piano* se si può creare via API. In caso contrario i tag di persona si saltano senza errori.

## 6. Interfaccia

### 6.1 Ingressi

- **Foto:** fotocamera a tutto schermo con guida per inquadrare. Dopo lo scatto c'è un campo frase facoltativo con il microfono ("Chi ha preso cosa? Facoltativo"), poi "Analizza". *Dettagli visivi lasciati al builder*, dentro il tema esistente.
- **Scrivi:** il campo frase da solo, poi "Analizza".
- **Voce:** apre il campo frase e la dettatura subito. La trascrizione si vede mentre parli (design UI §8.3), poi "Analizza".
- Dettatura: `SpeechRecognizer` in italiano, offline se il pacchetto lingua è installato. Se manca, la dettatura online di Android solo dopo un avviso. Whisper non entra in questa fase.

### 6.2 Attesa (bozza approvata: `…-bozze-attesa.html`)

1. **Lettura sulla foto:** una linea lime scorre sullo scontrino e ogni riga letta si accende di viola.
2. **Avanzamento:**
   - un anello con la percentuale, sempre visibile;
   - accanto, un **diario** di frasi brevi su cosa sta facendo e cosa ha capito, di cui si vedono le ultime 3. Per esempio "Ho letto 5 righe · Bar Centrale", "Totale 11,70 € — le righe tornano", «lo spritz di Nicola» → Nicola;
   - ogni frase ha un punto che gira mentre è in corso e un segno ✓ quando è finita.
3. **Bozza che arriva:** lo scontrino sale e sfuma, anello e diario salgono con lui. Da sotto entrano le righe **una alla volta**, ognuna con il chip del ruolo che compare con un piccolo salto (Mia, Nicola, Luca barrata e attenuata).
4. La percentuale segue passi reali: righe lette, righe interpretate, ruoli assegnati, riepilogo. Non è un tempo stimato.
5. Con "Animazioni ridotte" restano le dissolvenze, senza scorrimenti né salti.
6. Senza foto (Scrivi, Voce) si salta il passo 1: anello e diario partono subito.
7. "Annulla" è sempre disponibile durante l'attesa e torna a Inserisci. La bozza parziale si scarta.

### 6.3 Riepilogo (bozza approvata: `…-bozze-riepilogo.html`, v4)

Sotto l'elenco delle righe con i chip, una scheda compatta. Gerarchia, dall'alto:

1. **LA TUA SPESA 10,50 €** grande, con "da Contanti". È quanto esce dal conto dell'utente: righe mie più quelle pagate per altri.
2. **Barra divisa** tra Tu, ogni persona e la parte ignorata. **Tocca una parte** e sotto compare una riga asciutta come "Tu · Panino, Acqua · 5,50 €", "Nicola · Spritz · 5,00 €", "Luca · Caffè · 1,20 €". Le altre parti si attenuano. **Niente legenda a colonne.**
3. **Persone**, una riga per persona: "Nicola → Credito 5,00 €" oppure "Nicola → Debito 1,20 €". Il colore segue il design UI: lime per i crediti, arancio per i debiti.
4. Icona della categoria, **luogo**, categoria e ora ("Bar Centrale · Bar e caffè · oggi 9:38"), poi i **tag** come etichette.
5. **Modifica** (secondario) e **Conferma** (primario).

I campi incerti si mostrano con "?" arancio. "Conferma" resta attiva: l'utente decide.

- **Cambio rapido del ruolo:** un tocco sul chip di una riga apre il menu dei ruoli e delle persone (design UI §8.4). *Proposta di Claude*, accettata dall'utente: non serve passare da Modifica.
- **Modifica:** apre la bozza completa per correggere righe (testo, importo, aggiunta, eliminazione), ruoli, persone, conto, categoria, negozio, tag, data e ora. Al ritorno il riepilogo si ricalcola. *Lasciato al builder:* se riusare i selettori del modulo esistente (`TransactionForm`/Dettagli).

### 6.4 Testi

Testi asciutti e precisi, senza parentesi esplicative. Persone con il loro nome ("Nicola", non "di Nicola"). Formato degli importi italiano ("5,50 €").

## 7. Conferma: cosa si registra

### 7.1 Transazioni

Dall'esempio (Contanti, Bar Centrale, Bar e caffè):
- una **spesa** "Bar e caffè" di 5,50 € da Contanti (righe mie);
- un **trasferimento** Contanti → Nicola di 5,00 € (righe di Nicola pagate dall'utente).

In generale:
- **Spesa** con le righe mie pagate dall'utente: una, nella categoria scelta. Le quote mie delle righe divise contano come righe mie, secondo chi ha pagato.
- **Spesa** con le righe mie pagate da una persona: una per persona, con il conto di quella persona come origine e la stessa categoria.
- **Trasferimento** conto → persona: uno per persona, per le righe di quella persona pagate dall'utente.
- Righe offerte: solo una nota nella descrizione della spesa.
- Righe ignorate: nulla.

*Una categoria per scontrino* (la stessa per tutte le spese generate) è una scelta del design: le righe di categorie diverse (esempio: supermercato con detersivo) si gestiscono in Modifica cambiando la categoria della bozza. Una categoria per riga è un'idea futura.

Le transazioni di uno scontrino condividono un identificativo locale di gruppo. Il dettaglio in Movimenti mostra il gruppo (design UI §8.5, "scontrini divisi mostrano il gruppo"). Ogni transazione entra nella coda di invio di oggi con il suo `clientSessionId`, offline compreso. I conti nuovi delle persone vanno in coda prima delle transazioni che li usano, come oggi i negozi nuovi.

### 7.2 Descrizione

Riassunto compatto delle righe della transazione entro i 255 caratteri. Per esempio: "Panino crudo 4,50; Acqua 1,00 · offerto da Nicola: Caffè". Se non ci sta, si tronca con "…" e un conteggio ("+3 righe").

### 7.3 Foto

La foto dello scontrino si comprime (lato lungo a 2048 px circa, JPEG, *valori lasciati al builder*). Si salva cifrata nell'archivio immagini della 3a, poi si carica sul server e si collega con `pictureIds` alla spesa principale (la prima della lista §7.1).
- Il caricamento usa la **sessione della 3a**, e solo per questo scopo: decisione dell'utente. Senza sessione la foto aspetta. Se il server non permette il caricamento nemmeno con la sessione, la foto resta solo sul telefono e il criterio "foto collegata" si rimanda alla fase successiva.
- Il caricamento passa dalla coda: senza rete, o senza sessione, la foto aspetta e le transazioni partono senza. Appena possibile la foto si carica e si collega con una modifica.
- Una foto che non si riesce a caricare non blocca mai le transazioni.
- *Da verificare nel piano:* l'endpoint di upload, i limiti di dimensione e se `modify.json` con `pictureIds` funziona dopo la creazione.

### 7.4 Righe dello scontrino

L'elenco completo delle righe (testo, importo, ruolo, persona) resta nel database cifrato. È legato al gruppo e alle transazioni (design generale §9, tabella `receipts`) e servirà allo storico dei prezzi.

## 8. Motori e modello

### 8.1 Interfaccia dei motori

Un'interfaccia sola, con tre implementazioni previste:
1. **Telefono, testo**, approccio A: ML Kit più LiteRT-LM. È il predefinito.
2. **Gemini**: opzione di prova.
3. **Telefono, multimodale**, strada B: non costruita ora.

Ogni motore emette **eventi di avanzamento** per l'attesa (riga letta, riga interpretata, frase del diario, percentuale) e alla fine lo stesso risultato (§5.2). Validazione dello schema e calcoli (§5.3) stanno fuori dai motori e valgono per tutti.

### 8.2 Modello sul telefono

- **Soglie** (decise con l'utente): una frase in **15 s o meno**, uno scontrino di 10 righe in **90 s o meno**, **almeno 8 casi su 10** con ruoli e importi giusti. I casi si preparano all'inizio del piano: l'utente manda 3–4 foto di scontrini veri, ciascuna con la frase che direbbe, e Claude aggiunge frasi senza foto. Se nessun modello passa la prova, il predefinito resta il parser a regole (§8.3) più il modello migliore trovato, con l'avviso che è lento. Gemini resta un'opzione da accendere, e la strada B si rivaluta.
- **Quale modello:** si sceglie all'inizio del piano con una **prova di velocità e qualità sul GT 2**. Candidati: Gemma (il formato LiteRT della famiglia Gemma 3n o successivi), Qwen o simili di 1–2 miliardi di parametri, quantizzati. Misure:
  - tempo per una frase;
  - tempo per uno scontrino di 10 righe;
  - correttezza dei ruoli su una decina di casi scritti con l'utente;
  - memoria usata.
- **Installazione:**
  - **download dall'app**, solo su Wi-Fi, con avanzamento, controllo dell'hash e ripresa se si interrompe;
  - per i modelli che richiedono l'accettazione di una licenza con account (Gemma), **importazione da file** copiato dal PC (adb o file manager), sempre con controllo dell'hash. L'utente può creare l'account Hugging Face.
  - *Scelta lasciata al builder:* se l'app debba scaricare anche i modelli con licenza usando un token dell'utente.
- Il modello sta in una cartella privata dell'app, esclusa dal backup. Non è un segreto e non serve cifrarlo.
- **Impostazioni → Modello AI** (oggi voce "presto" del menu laterale):
  - modello installato e dimensione;
  - installa o importa, elimina;
  - "Prova la velocità": una frase di esempio, con tempo e token al secondo;
  - scelta del motore: Telefono oppure Gemini.

### 8.3 Senza modello

Se il modello non è installato, è lento oltre un limite *lasciato al builder*, o va in errore, un **parser a regole** riempie quello che può:
- importi;
- date relative ("ieri");
- parole chiave dei conti ("contanti");
- nomi di persone già esistenti;
- "metà".

Il risultato è una bozza parziale con i campi incerti. Con la foto, le righe lette da ML Kit restano tutte "mie" ed è l'utente a cambiarle con i chip. Un avviso breve in alto dice "Modello non disponibile: bozza semplice" e porta a Impostazioni → Modello AI.

### 8.4 Gemini (opzione di prova)

- Si accende in Impostazioni → Modello AI con la **chiave API dell'utente**, salvata cifrata come gli altri segreti (`SecretStore`) e mai nei log.
- Gemini riceve anche i **nomi** di categorie, conti, persone, negozi e tag, per scegliere bene. Alla prima accensione compare un avviso: foto, frase e quei nomi vanno a Google, e con il piano gratuito possono essere usate per migliorare i modelli. L'utente deve confermare.
- Con Gemini attivo, l'attesa e il riepilogo sono identici. Il diario dice "Analisi con Gemini". Senza rete, Moneta usa il motore del telefono e lo dice.
- Modello e versione dell'API: *lasciati al builder*, con risposte in uno schema fisso (structured output).

### 8.5 PC di casa (Ollama) — aggiunta del 2026-12-05

Scelto dopo il banco del Task 4: sul telefono gemma-3n E2B è scartato (limite di memoria GPU del Realme, lento, 1 caso su 7);
gemma3-1b su GPU è abbastanza veloce solo a schermo acceso e la sua qualità non è misurata. Le API AI di ezBookkeeping
(`/llm/transactions/recognize_text.json`, `recognize_receipt_image.json`) non bastano: prompt fisso del server, solo
transazioni intere, niente righe, persone o ruoli. Quindi l'app parla **direttamente con Ollama** sul PC di casa, esposto
dall'utente dietro lo stesso reverse proxy di ezBookkeeping.

- **Motore.** `OllamaEngine`, gemello di `GeminiEngine`: `POST <indirizzo>/api/chat` con `model`, un messaggio `user`
  con il prompt di `buildPrompt`, `stream: false`, `format` = schema JSON di `EngineOutput` (output strutturato di
  Ollama, JSON Schema standard), `options.temperature = 0`. La risposta è in `message.content`. Stesso trattamento
  dell'uscita di Gemini: `lenientDecode`, poi `LineParsed` per riga e `Done`.
- **Immagini.** Se il modello ha la capacità `vision` (da `POST /api/show`, campo `capabilities`), la foto va in
  `images` (base64) e il prompt è senza OCR, come Gemini. Altrimenti l'OCR di ML Kit gira sul telefono e al PC vanno le
  righe lette (`buildPrompt(lines, …)`), con gli eventi `LineRead` come il motore del telefono.
- **Impostazioni → Modello AI.** Terza scelta "PC di casa". Campi: indirizzo (es. `https://dominio/ollama`, anche con un
  percorso), nome del modello, header di accesso facoltativo (nome + valore). Il **valore** dell'header è un segreto: solo
  in `SecretStore`, mai in log, URL o `toString`; indirizzo, modello e nome dell'header stanno nelle preferenze.
  "Prova collegamento" chiama `/api/show`: dice se il modello c'è e se legge le immagini, e salva quest'ultima
  informazione (si rilegge a ogni prova). Nessun avviso come per Gemini: il PC è dell'utente. Accettato solo `https://`,
  oppure `http://` verso un indirizzo di rete locale (10/8, 172.16/12, 192.168/16, `.local`).
- **PC non raggiungibile → coda.** Errore di rete, tempo scaduto o risposta 502/503/504 del proxy: la bozza non passa al
  telefono. Resta salvata come bozza in sospeso non completa con lo stato "in attesa del PC" (foto e frase incluse), e il
  diario dice "PC di casa non raggiungibile: la bozza aspetta". Più bozze possono aspettare insieme; iniziarne una nuova
  non cancella quelle in attesa.
- **Nuovi tentativi** solo ad app sbloccata (il database è cifrato e chiuso col blocco): allo sblocco, quando torna la
  rete e ogni 2 minuti mentre l'app è aperta, una bozza alla volta, la più vecchia prima. Riuscita → la bozza diventa
  completa e il banner "Bozza in sospeso" la mostra come pronta. Nessun lavoro in background e nessuna notifica.
- **Sulla bozza in attesa:** "Riprova ora" e "Analizza sul telefono" (motore del telefono, solo su richiesta).
  Il banner dice "N bozze in attesa del PC" quando ce n'è almeno una.
- **Errori veri del PC** (401/403 header rifiutato, 404 modello assente, altro 4xx/5xx, risposta illeggibile): niente coda,
  si passa al motore del telefono come per Gemini, con il diario "PC di casa: <motivo breve>; analisi sul telefono".
- **Tempi.** Connessione 15 s, lettura 300 s, chiamata 330 s: al primo uso Ollama carica il modello, e un modello multimodale da 7B ci mette oltre un minuto.
- Con il motore "PC di casa" nessuna richiesta va a Google; con "telefono" nessuna va al PC.

## 9. La bozza non si perde

- La bozza, con la foto, le righe e lo stato di Modifica, si salva **cifrata** sul telefono, nel database e nell'archivio immagini della 3a, finché non viene confermata o scartata. Non è una transazione e non entra nella coda.
- Se l'app si blocca durante l'attesa, l'analisi si ferma. Al nuovo sblocco riparte dall'ultimo passo completato, oppure dall'inizio se il passo non si può riprendere.
- Una bozza aperta ricompare in Inserisci come scheda "Bozza in sospeso · Bar Centrale", con "Riprendi" e "Scarta". *Lasciato al builder:* il posto preciso. Al massimo una bozza in sospeso alla volta: iniziarne una nuova chiede di scartare la vecchia.

## 9b. Scontrini parzialmente inviati

Le transazioni di uno scontrino partono una per una dalla coda. Se una finisce in errore o in conflitto, le altre restano inviate. Il dettaglio del gruppo in Movimenti mostra lo stato di ciascuna, e la striscia degli avvisi funziona come oggi. *Scelta di Claude:* non si annulla il gruppo, perché ezBookkeeping non ha transazioni atomiche.

## 10. Criteri di accettazione

- **Scontrino reale diviso tra persone, registrato correttamente** (criterio della fase 3, design generale §12): foto di uno scontrino vero con la frase sui ruoli, poi riepilogo, poi Conferma. Sul server si trovano la spesa giusta, il trasferimento verso la persona (conto Credito creato alla prima volta), la foto collegata e la descrizione con le righe. Il saldo della persona nella web UI è quello atteso.
- "Il mio caffè l'ha pagato Nicola": una spesa con conto di origine Nicola, e il saldo di Nicola scende.
- Scrivi "pizza con Nicola 30 €, ho pagato io, metà a testa": una spesa da 15,00 € e un trasferimento verso Nicola da 15,00 €.
- Uno scontrino con "il vino l'abbiamo diviso io e Nicola" e le altre righe mie: la riga del vino appare "Divisa · Nicola", la barra la spezza, e alla conferma la quota di Nicola va nel trasferimento.
- Dopo il primo scontrino diviso il patrimonio in Conti non cambia per via del conto di Nicola.
- Durante l'attesa si vedono la lettura riga per riga, l'anello e il diario. Le righe e i chip arrivano uno alla volta. Con "Animazioni ridotte" restano solo dissolvenze.
- La barra divisa mostra le parti giuste e al tocco le righe asciutte di §6.3.
- Un chip si cambia al volo e il riepilogo si ricalcola. Modifica corregge tutto il resto.
- Senza modello installato si ottiene comunque una bozza parziale.
- In modalità aereo, la conferma mette tutto in coda e la sincronizzazione a casa invia senza doppioni.
- Con Gemini spento nessuna richiesta esce verso Google (verificato con i log di rete in debug). Con Gemini acceso l'avviso compare la prima volta.
- Bloccare l'app durante l'attesa e sbloccarla: la bozza è ancora lì.
- Nessuna chiave Gemini, foto o frase nei log o in file non cifrati.
- `./gradlew :ezb-api:test :app:testDebugUnitTest` e `:app:assembleDebug` verdi. Prova sul Realme GT 2.

## 11. Lasciato al builder

- Scelta finale del modello e dei parametri, dopo la prova sul GT 2 (§8.2). Limite di tempo prima di passare al parser.
- Struttura del codice: pacchetto dei motori, validazione dello schema, calcolo dei ruoli. Le tabelle nuove con la loro migrazione (bozza, gruppo, righe).
- Formato del prompt e dello schema di uscita, purché ogni valore scelto da un elenco sia un id dell'elenco.
- Dettagli visivi di fotocamera, campo frase, Modifica e scheda "Bozza in sospeso", dentro il tema e le bozze approvate.
- Compressione della foto, concorrenza dei caricamenti.
- Modello e chiamata di Gemini.

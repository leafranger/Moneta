# Changelog

Le novità di Moneta, versione per versione, scritte per chi usa l'app.
Formato: [Keep a Changelog](https://keepachangelog.com/it/1.1.0/); versioni [semver](https://semver.org/lang/it/)
(sotto la 1.0: l'ultimo numero sale durante una fase, quello di mezzo a fine fase).
Le note di ogni versione diventano il testo della release su GitHub e compaiono nella pagina Aggiornamenti dell'app.

## [Non rilasciato]

## [0.4.1] - 2026-12-07

### Novità
- Debiti: le persone a 0 € si nascondono con l'occhio (di serie nascoste), e da Conti si passa a Debiti con uno swipe.
- Eliminare una persona: nella sua pagina di modifica c'è il cestino. Se ha dei movimenti, Moneta lo dice e con "Elimina storico" li elimina insieme alla persona, dopo una seconda conferma. Funziona anche senza rete.

### Correzioni
- Debiti: le card mostrano solo il nome e il saldo, e il selettore Saldo / A–Z è più piccolo.
- Pagina della persona: "Ti deve" / "Gli devi" sopra il saldo, senza ripetere il numero. Debito è rosso, Credito lime, e Segna debito ha una riga sua.
- "+ Importo": il pulsante di conferma si vede di nuovo. "Debito" ora è una scelta nella riga Conto dei Dettagli e della pagina Modifica, solo per le uscite, e apre l'elenco delle persone. Modificando una spesa "Segna debito" la persona compare solo come "Debito · nome", non due volte.

### Da sapere
- Eliminare lo storico di una persona cambia i saldi dei conti usati e toglie le sue spese "Segna debito" dalle uscite. Non si può annullare.
- Una persona usata da un modello o da una ricorrenza attiva di ezBookkeeping non si elimina, nemmeno con "Elimina storico": lo segnala la coda di invio, e la persona e i suoi movimenti più vecchi restano. Con "Elimina storico" però i movimenti che vedi sul telefono partono prima e vengono eliminati. Meglio togliere prima la persona dal modello o dalla ricorrenza.

## [0.4.0] - 2026-12-06

### Novità
- **Scheda Debiti**: tutte le persone in un posto, con il saldo e le parole ("ti deve", "gli devi", "in pari"). Si ordinano A–Z o per saldo; la scelta resta.
- **Pagina della persona**: lo storico dei movimenti e tre azioni. "Debito" registra soldi che dai alla persona o una cosa che paghi per lei, "Credito" soldi che la persona dà a te (un rimborso o un prestito), "Segna debito" una tua spesa pagata da lei, con categoria. Aprono il dettaglio del movimento e si possono modificare.
- **Nuove persone**: scegli il nome, il colore, l'icona di ezBookkeeping o una tua immagine, e un saldo iniziale (il segno si cambia con "Cambia segno" nel tastierino). Si possono modificare dopo.
- **Chip Debito in "+ Importo"**: una spesa pagata da una persona si registra con il suo nome come conto.
- **Saldi subito aggiornati**, anche senza rete: ogni movimento cambia il saldo della persona e del conto appena lo salvi, e parte al server quando torni a casa.

### Da sapere
- Il segno del saldo: **negativo = ti deve**, positivo = gli devi. Lo stesso numero lo vedi nella bozza e nella pagina della persona.
- Le persone non si nascondono, e i nomi sono unici (maiuscole e minuscole contano come lo stesso nome).
- Le persone non fanno parte del patrimonio in Conti.
- Una persona nuova ha l'icona "persona" e il colore bianco, finché non li cambi. Un colore non valido si mostra bianco.
- Il saldo iniziale di una persona nuova vale dal 1° gennaio 2000, così puoi segnare anche debiti e crediti con una data passata. Nello storico compare senza data.

## [0.3.6] - 2026-12-06

### Correzioni
- "Dettatura online" si chiede una volta sola: dalla volta dopo la dettatura parte subito, senza riprovare quella del telefono che non sa l'italiano.
- Con il microfono bloccato la dettatura aspetta pause più lunghe prima di chiudersi, così suona meno spesso. Su alcuni telefoni il suono a ogni pausa resta.
- "Le righe superano il totale" non resta più per sempre: in Modifica bozza, sotto le righe, "Totale scontrino" si corregge dal tastierino o si toglie con "Togli".

### Da sapere
- Il PC di casa si può raggiungere anche dal Wi-Fi di casa, con l'indirizzo del server di casa seguito da /ollama.

## [0.3.5] - 2026-12-06

### Novità
- **Foto dalla galleria**: in Foto, "Galleria" ti fa scegliere uno scontrino già fotografato.
- **Dettatura come nei messaggi**: tieni premuto il microfono per parlare e lascia per fermare; scorri in su per bloccarlo e tocca Stop quando hai finito, scorri a sinistra per annullare.
- **Modifica della bozza rifatta**: ha lo stesso aspetto dell'inserimento dettagliato, con le righe in cima e sotto categoria, negozio, conto, data e tag.

### Correzioni
- "Modifica" nella bozza non va più a capo.
- La dettatura non si ferma più subito con "La dettatura non è riuscita" sui telefoni senza l'italiano offline.

## [0.3.4] - 2026-12-05

### Novità
- **Bozza da foto, frase o voce**: in Inserisci, "Foto", "Scrivi" e "Voce" non dicono più "In arrivo". Fotografa uno scontrino, scrivi o detta una frase ("lo spritz di Nicola l'ho pagato io") e Moneta prepara una bozza: mentre legge vedi lo scontrino che si accende riga per riga, la percentuale e cosa ha capito; poi le righe con chi le ha prese, quanto spendi tu, la barra divisa fra te e gli altri, chi ti deve e a chi devi. Un tocco sul ruolo di una riga lo cambia. Nulla si registra finché non premi "Conferma"; "Annulla" scarta la bozza. Per la foto e per la dettatura l'app chiede il permesso della fotocamera e del microfono solo quando li usi.
- **Modifica della bozza**: "Modifica" apre tutta la bozza. Puoi correggere testo e importo delle righe, aggiungerle o eliminarle, cambiare ruolo, persone, quote e chi ha pagato, e scegliere conto, categoria, negozio, tag, data e ora. Il riepilogo si ricalcola a ogni modifica. Se confermi una bozza senza categoria, Moneta te la chiede e apre Modifica.
- **Bozza in sospeso**: se esci da una bozza senza confermarla, o l'app si blocca mentre la analizza, in Inserisci trovi "Bozza in sospeso" con Riprendi e Scarta. Se ne inizi una nuova, Moneta ti chiede prima di scartare la vecchia.
- **Persone in Conti**: le persone con cui dividi le spese hanno la loro sezione in fondo alla scheda Conti, con il saldo: in verde chi ti deve dei soldi, in arancio a chi li devi tu. Non contano nel patrimonio e non compaiono fra i conti di "+ Importo".
- **Scontrino in Movimenti**: il dettaglio di una transazione nata da uno scontrino mostra le altre transazioni dello stesso scontrino, ognuna con il suo stato.
- **Scontrini divisi**: ogni riga può essere tua, di un'altra persona, divisa o offerta. Alla conferma Moneta registra la tua spesa e, per chi ti deve o a cui devi, un trasferimento verso il suo conto. Il conto di una persona si crea la prima volta che serve, una volta sola. Ogni transazione ha nella descrizione le sue righe.
- **Persone nella bozza**: chi non è ancora fra le tue persone compare come "Nicola (nuovo)". Con "Nuova persona", nel menu del ruolo o in "Pagato da", ne aggiungi una scrivendo il nome; se c'è già, Moneta usa quella.
- **Foto dello scontrino sul server**: la foto della bozza si collega alla spesa principale. Se non c'è rete o accesso web aspetta, e le transazioni partono lo stesso.
- **Modello AI nel menu**: scegli il motore tra PC di casa, Telefono e Gemini, scarica il modello solo con il Wi-Fi o importalo da un file, eliminalo e prova quanto è veloce. Per Gemini salvi la tua chiave; la prima volta Moneta ti mostra cosa va a Google e aspetta che tu lo accetti. Con Gemini spento non esce nulla verso Google.
- **Analisi sul PC di casa**: in Modello AI c'è la scelta "PC di casa". Scrivi l'indirizzo https di Ollama, il nome del modello e, se serve, un header di accesso; "Prova collegamento" dice se il modello c'è e se legge le foto. Se il PC non risponde, la bozza non si perde: resta in attesa con foto e frase, e Moneta la riprova da sola mentre l'app è aperta e sbloccata. In Inserisci vedi quante bozze aspettano il PC, con "Riprova ora" e "Analizza sul telefono". Se il PC risponde con un errore, l'analisi passa al telefono. Iniziare una nuova bozza non cancella quelle in attesa.

### Da sapere
- Per il PC di casa serve Ollama dietro il tuo reverse proxy https, con un header segreto: la guida è nel README.
- Il modello sul telefono è piccolo: la qualità sugli scontrini veri non è ancora misurata. Per le foto, il PC di casa è la scelta migliore.
- Le bozze in attesa del PC si riprovano solo con l'app aperta e sbloccata.

## [0.3.3] - 2026-12-04

### Correzioni
- Dopo "Accedi senza login" (o dopo "Esci") la schermata di accesso non ricompare più girando il telefono.
- Dopo il blocco, la schermata di accesso riparte pulita dal nome utente e dalla password.
- Il campo dell'accesso si chiama "Nome utente o email". Se il server non è raggiungibile, "Accedi senza login" è ben in vista.
- Nel modulo di modifica, sotto le miniature delle foto compare il motivo per cui una foto non si vede (accedi, si scarica a casa, oltre i giorni di conservazione).
- Foto con un indirizzo non riconosciuto non fanno più chiudere l'app.
- "Esci" non può più essere annullato da un rinnovo dell'accesso in corso, e un accesso rifiutato per un vecchio codice non chiude più quello nuovo.
- Il download delle foto non segue più i reindirizzamenti e scarta le risposte che non sono immagini.

## [0.3.2] - 2026-12-04

### Novità
- **Avviso di aggiornamento**: all'apertura Moneta controlla se c'è una versione nuova e lo dice con un avviso in basso; "Aggiorna" porta dritto alla pagina Aggiornamenti.
- **Pagina Aggiornamenti più pulita**: la versione installata in grande, lo stato solo quando c'è qualcosa da fare, ultimo controllo e scadenza dell'accesso in una riga.
- **Novità per versione** in riquadri che si aprono con un tocco, dalla più recente (già aperta); si vedono le ultime 11 versioni.

## [0.3.1] - 2026-12-04

### Correzioni
- Aggiornamenti: se l'accesso a GitHub è già scaduto, la pagina lo dice e spiega come rimediare.
- Aggiornamenti: l'etichetta "nuova" nel menu compare solo dove l'aggiornamento si può installare.

### Da sapere
- È la prima versione arrivata dall'app: se la stai leggendo dopo averla installata dalla pagina Aggiornamenti, il sistema funziona.

## [0.3.0] - 2026-12-04

### Novità
- **Aggiornamenti dall'app**: nuova voce "Aggiornamenti" nel menu laterale, con la versione installata, il controllo delle versioni nuove, il download e l'installazione con un tocco, e le novità di ogni versione (visibili anche offline).
- **Accesso all'account web** con nome utente e password, anche con il codice 2FA; si può entrare anche senza.
- **Foto delle transazioni**: miniature vere e galleria a schermo intero con zoom, anche senza rete.
- **Icone personalizzate delle categorie**, uguali a quelle della web UI.
- **Impostazioni**: account web, quanti giorni tenere le foto, spazio occupato e "Libera spazio"; nel menu laterale il nome del profilo.
- Modifica ed eliminazione delle transazioni già sincronizzate, con i conflitti da risolvere a mano scegliendo la versione da tenere.
- Invio al server delle spese salvate sul telefono e dei negozi nuovi, senza doppioni, e download delle novità.
- Inserimento rapido con le spese abituali, categorie a due livelli con icone, sblocco con impronta o PIN e dati cifrati sul telefono.

### Correzioni
- Lo zoom delle foto funziona sulle pagine sfogliate e la memoria delle immagini si svuota al blocco.
- Lo spazio delle foto si aggiorna subito dopo la cancellazione.

### Da sapere
- Questa è la prima versione firmata con la chiave delle release: chi ha installato Moneta via adb deve disinstallarla una volta (con la coda di invio vuota) e installare questa. Dalla prossima, gli aggiornamenti arrivano dall'app.

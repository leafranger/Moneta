# Moneta — ritocchi dei Debiti (dopo la 0.4.0)

Data: 2026-12-07. Design breve: le richieste vengono dalla prova della 0.4.0 sul telefono. Esce come **0.4.1**.
Parte da: `docs/superpowers/specs/2026-12-06-moneta-fase3b2-debiti-design.md` (convenzione del segno invariata: negativo = ti deve).

## Perché

L'utente ha provato la 0.4.0. Le schermate dei Debiti ripetono il numero, la riga Debito in "+ Importo" copre il pulsante di conferma, e manca il modo di eliminare una persona.

## Cosa cambia

### Scheda Debiti (decisioni dell'utente)
- La card della persona mostra solo icona, nome e saldo, **senza** "ti deve X / gli devi X".
- Un **pulsante a occhio** nasconde le persone con saldo 0 €. È **attivo all'inizio** (attivo = nascoste), con l'occhio chiuso da attivo e aperto da spento. *Scelta di Claude:* la scelta resta salvata come l'ordine (`UserPrefs`).
- Il selettore Saldo / A–Z è **più piccolo**.
- Con uno **swipe orizzontale** si passa da Conti a Debiti e ritorno. Ricorrenze resta spenta e non si raggiunge con lo swipe.

### Pagina della persona (decisioni dell'utente)
- Sopra il saldo, in piccolo, "Ti deve" o "Gli devi" (in pari: "In pari"). Il numero compare una volta sola.
- Pulsante **Debito rosso**, **Credito lime**. "Segna debito" va su **una riga sua**, a tutta larghezza, nel **viola primario**.
- Nella pagina di modifica, che si apre con la matita, c'è un **cestino** che elimina la persona (vedi sotto).

### Eliminare una persona (decisione dell'utente: A+B)
Il server (ezBookkeeping 2.2.0, `AccountService.DeleteAccount`) elimina un conto solo se ha al più il saldo iniziale, altrimenti risponde "conto in uso". Per questo:
1. **Senza movimenti**, oltre al saldo iniziale: una finestra "Eliminare <nome>?" con **Annulla** ed **Elimina**.
2. **Con movimenti**: la finestra dice "<nome> ha dei movimenti: eliminali prima dallo storico" con **Annulla** ed **Elimina storico**.
   Elimina storico apre una seconda finestra che spiega cosa succede, con **Annulla** ed **Elimina**:
   - spariscono N movimenti;
   - i saldi dei conti usati (per esempio Cash) cambiano;
   - le spese "Segna debito" escono dalle uscite;
   - non si può annullare.
   *Scelta di Claude:* la conferma finale elimina i movimenti **e poi la persona**, in un'unica azione, perché lo scopo era eliminarla.
- Funziona anche senza rete, come gli altri salvataggi. La persona sparisce subito, e in coda vanno le eliminazioni dei movimenti e poi quella del conto (`POST accounts/delete.json`), in quest'ordine.
- Se la persona non è ancora arrivata sul server, si toglie in locale con le sue operazioni in coda, senza chiamare il server.
- Se il server rifiuta l'eliminazione, per esempio perché dalla web UI è arrivato un movimento nuovo, l'errore resta visibile in coda come gli altri, e al download successivo la persona ricompare.
- Le transazioni con la persona come conto di arrivo (trasferimenti verso di lei) contano come movimenti.

### "+ Importo" e Modifica (decisione dell'utente)
- Si toglie la riga "Debito" sotto il pulsante Dettagli, perché nascondeva la conferma.
- **"Debito"** diventa una scelta in più nella riga **Conto** del modulo, accanto ai conti ("Mirko's Cash", "PayPal"…), solo per le **uscite**. Toccandola si apre l'elenco delle persone, lo stesso di oggi (`PersonSearch`). Scelta una persona, la scelta mostra "Debito · <nome>" ed è il conto della spesa.
- *Scelta di Claude:* il modulo è lo stesso nei Dettagli di "+ Importo" e nella pagina Modifica, quindi la scelta compare in tutti e due. Questo chiude il minore "EditScreen senza chip" della 0.4.0.

## Fuori dal lavoro
Nessun cambiamento al segno, ai saldi in coda, alla bozza o alla creazione delle persone. Le persone restano non nascondibili.

## Prova sul telefono
1. Debiti: le card senza parole. L'occhio nasconde e mostra le persone a 0 € e resta dopo il riavvio. Il selettore è più piccolo.
2. Lo swipe da Conti a Debiti e ritorno.
3. Pagina della persona: "Ti deve" / "Gli devi" sopra il numero, Debito rosso, Credito lime, Segna debito viola su una riga sua.
4. Una persona senza movimenti si elimina dopo una conferma, anche dal server (web UI).
5. Una persona con movimenti: il primo avviso, Elimina storico, la seconda conferma. La persona e i suoi movimenti spariscono da Moneta e dalla web UI, e i saldi di Cash tornano coerenti.
6. "+ Importo": il pulsante di conferma si vede. Nei Dettagli, nella riga Conto, "Debito" apre le persone e la spesa va sul conto della persona. Lo stesso nella pagina Modifica.

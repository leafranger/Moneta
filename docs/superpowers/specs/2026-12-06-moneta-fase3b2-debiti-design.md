# Moneta — fase 3b.2: Debiti (design)

Data: 2026-12-06. Ultima parte della fase 3: dopo questa si rilascia la **0.4.0**.
Riferimenti: design UI §8.7 (scheda Debiti), design generale §9 (ruoli dello scontrino e conti persona), spec 3b.1 §5.4 (persona = conto di tipo Credito).

## 1. Perché

Un debito o un credito con una persona nasce quando qualcuno paga per un altro: l'utente paga per Alberto o Alberto paga per l'utente. Con ogni persona c'è **un solo saldo**: i movimenti nei due sensi si compensano. Se l'utente deve 10 € ad Alberto e gli paga un gelato da 3,50 €, ora gli deve 6,50 €. I soldi spesso tornano **a pezzi**, non tutti in una volta ("questi sono i 5 € che ti dovevo"). Gli scontrini divisi della bozza AI non sono l'unica fonte: molti movimenti si segnano a mano.

Quello che conta di più per l'utente è **avere sott'occhio** chi gli deve soldi e a chi li deve lui.

## 2. Obiettivi

- Scheda **Debiti** dentro Conti: elenco delle persone con il saldo, ordinabile.
- **Pagina della persona**: saldo, storico, tre azioni ("Debito", "Credito", "Segna debito"), modifica dei dati.
- **Nuova persona** dall'app, con colore, icona e saldo iniziale.
- Tutte le modifiche alle persone si fanno dall'app.

### Non obiettivi

- Unire due persone doppie ("Nico" e "Nicola").
- Promemoria, notifiche, richieste di pagamento.
- Grafici e analisi dei debiti nel tempo: fase 4.
- Valute diverse dall'euro per le persone.
- La pillola "Ricorrenze", che resta disattivata.

### Anti-obiettivi

- Un saldo che si allontana da quello del server. Il saldo mostrato è sempre il saldo del server **più i movimenti ancora in coda** (§6.1): quando la coda si svuota coincide con il server. Moneta non tiene un conteggio a parte.
- Il segno confuso: in ogni punto dell'app che mostra un saldo, accanto al numero ci sono le parole ("ti deve", "gli devi", "in pari").
- Perdere lo storico: le persone non si cancellano mai dal server.

## 3. Convenzione del segno (decisa dall'utente)

Il saldo si legge **dalla parte della persona**:

- **negativo** = la persona è in debito: deve soldi all'utente;
- **positivo** = l'utente deve soldi alla persona;
- **0** = in pari.

Sul server vale il contrario: un conto Credito è positivo quando la persona deve soldi. Quindi **saldo mostrato = − saldo del conto sul server**. La conversione avviene in un solo punto del codice, e da lì passano tutte le schermate.

Colori (design UI §5): quando la persona ti deve, lime (`secondary`); quando le devi, arancio (`MonetaColors.DebtText`); in pari, `onSurfaceVariant`. Mai il colore da solo: sempre con le parole.

Esempi di etichetta: "Alberto · −10,00 € · ti deve 10,00 €", "Nicola · +6,50 € · gli devi 6,50 €", "Papà · 0,00 € · in pari".

**La bozza AI si allinea** (decisione dell'utente). Oggi il riepilogo dello scontrino diviso dice "Nicola → Credito 5,00 €" (lime) quando l'utente ha pagato per Nicola, e "Nicola → Debito 1,20 €" (arancio) quando ha pagato Nicola. Da ora usa la stessa convenzione e le stesse parole: "Nicola · −5,00 € · ti deve 5,00 €" e "Nicola · +1,20 € · gli devi 1,20 €", con gli stessi colori. Cambiano solo l'etichetta e il segno mostrato (`PersonBalance.label()` e chi la usa, test compresi). Il calcolo di `planReceipt` e i movimenti registrati restano uguali.

## 4. Approcci considerati

- **A. Scheda Debiti in Conti con azioni rapide (scelto, con le modifiche dell'utente).** Elenco, pagina della persona con pulsanti dedicati e un foglio piccolo per gli importi. Il caso più frequente ("ecco 5 €") costa pochi tocchi.
- **B. Tutto da "+ Importo".** Bastava permettere le persone nei conti del modulo. Scartato: ogni rimborso richiede Inserisci → Trasferimento → due conti, contro il "vedere e chiudere al volo".
- **C. Debiti come quinta scheda in basso.** Scartato: rompe la navigazione a quattro schede del design UI.

## 5. Cosa si vede

### 5.1 Scheda Debiti (Conti → pillola "Debiti", ora attiva)

```
 Conti | [Debiti] | Ricorrenze(presto)
 Ti devono 35,50 €        Devi 23,50 €
 Ordina:  [A–Z] | Saldo
 (G) Giulia      −35,50 €   ti deve
 (N) Nicola      +23,50 €   gli devi
 (P) Papà          0,00 €   in pari   (attenuata)
                                   (+)
```

- In alto i due totali ("Ti devono" lime, "Devi" arancio), come nella bozza grafica. *Scelta di Claude.*
- Ogni riga: icona della persona nel suo colore, nome, saldo con segno, parole. Le persone in pari sono attenuate ma restano al loro posto nell'ordine. *Scelta di Claude.*
- **Ordine** (decisione dell'utente): pillola "A–Z | Saldo".
  - A–Z: per nome, senza distinguere maiuscole e accenti.
  - Saldo: dal più negativo al più positivo (−5 → 0 → 5). In cima chi deve all'utente la cifra più alta. A parità di saldo, per nome.
  - La scelta si ricorda fra un'apertura e l'altra (impostazione locale). *Scelta di Claude.*
- **Pulsante (+) fluttuante** in basso a destra: nuova persona (§5.4).
- Tocco su una riga: pagina della persona.
- Elenco vuoto: stato vuoto con il testo "Nessuna persona. Tocca + per aggiungerne una."
- Il gruppo "Persone" **esce dalla scheda Conti**, che torna a mostrare solo i conti. *Scelta di Claude.*
- Le persone nascoste non compaiono.

### 5.2 Pagina della persona

```
 ←  Alberto                         ✎
      (A)  −10,00 €
           ti deve 10,00 €
 [ Debito ]  [ Credito ]  [ Segna debito ]
 ─ Storico ─
 oggi   Credito · Cash            +5,00
 ieri   Gelato · Debito · Cash    −3,50
 12/11  Cinema · Svago            +8,00
 01/11  Saldo iniziale           −20,00
```

- Intestazione: icona e colore della persona, saldo grande con parole e colore (§3).
- **Matita**: modifica (§5.5).
- **Storico**: tutti i movimenti con il conto della persona come origine o destinazione, dal più recente.
  - Ogni riga mostra data, titolo (l'articolo o la nota se c'è, altrimenti "Debito"/"Credito"/la categoria/"Saldo iniziale"), il conto dell'utente coinvolto e l'**effetto sul saldo mostrato**, con il segno della convenzione §3.
  - Tocco su una riga: il dettaglio del movimento già esistente in Movimenti (modifica, eliminazione, stato di invio).
  - I movimenti ancora in coda mostrano lo stato come in Movimenti.

### 5.3 Le tre azioni (decisione dell'utente)

| Pulsante | Quando | Cosa registra | Saldo mostrato |
| --- | --- | --- | --- |
| **Debito** | l'utente dà soldi alla persona o paga per lei (gelato, rimborso di un suo debito) | trasferimento **da un conto dell'utente al conto della persona** | scende |
| **Credito** | la persona dà soldi all'utente (rimborso, prestito) | trasferimento **dal conto della persona a un conto dell'utente** | sale |
| **Segna debito** | la persona paga qualcosa per l'utente (cinema) | **spesa dell'utente**, con la sua categoria, con **conto = la persona** | sale |

Debito e Credito aprono un **foglio** piccolo con:
- **Importo**, obbligatorio e maggiore di 0, con tastierino come in "+ Importo". Se l'azione va verso lo 0, c'è un chip "Tutto · 10,00 €" che inserisce l'importo che azzera il saldo. *Scelta di Claude.*
- **Conto** dell'utente: solo i conti normali, non nascosti e senza sotto-conti, niente persone. Predefinito: il conto predefinito delle Impostazioni.
- **Quando**: predefinito adesso, modificabile.
- **Nota**, facoltativa: va nella descrizione del movimento, per esempio "gelato".
- **Salva**: stessa spunta e snackbar "Annulla" degli altri salvataggi.

"Segna debito" apre il normale **"+ Importo" come uscita**, con il conto della persona già scelto. Il resto (categoria, articolo, negozio) si compila come sempre.

Tutti e tre i movimenti prendono il tag della persona nel gruppo "Con chi", se il gruppo esiste, come fa già la bozza. *Scelta di Claude.*

### 5.4 Nuova persona (pulsante +)

Foglio o pagina con:
- **Nome**, obbligatorio. Non può coincidere con un'altra persona visibile; il confronto ignora maiuscole e accenti, come la bozza. Se coincide con una persona **nascosta**, il foglio lo dice ("Alberto era nascosto: lo riattivi") e la si riattiva invece di crearne una nuova. Colore e icona valgono come modifica. Il saldo iniziale è disattivato, perché la persona era a 0; per cambiarlo si usano Debito e Credito. *Scelta di Claude.*
- **Colore**, facoltativo, predefinito **bianco** (`FFFFFF`). Scelta da una palette fissa di colori preimpostati. *Scelta di Claude.*
- **Icona**, facoltativa, predefinita **persona**: tra le icone di ezBookkeeping già usate per le categorie (`EzbIcons`), con un selettore. Niente icone personalizzate. *Scelta di Claude.*
- **Saldo iniziale**, facoltativo, predefinito 0. Si inserisce come importo più un interruttore "Mi deve / Gli devo", così il segno non si sbaglia. Il risultato segue §3. *Scelta di Claude.*

Funziona anche senza rete: la persona nasce sul telefono (in attesa) e parte con la sincronizzazione, come le persone create dalla bozza.

### 5.5 Modifica

Dalla matita: **nome, colore, icona**. Il saldo **non si modifica a mano**: cambia solo con i movimenti. Per correggerlo si usa Debito o Credito.

**Nascondi persona**: possibile solo con saldo 0. Va a "nascosta" sul server, lo storico resta. Rifarla con lo stesso nome la riattiva (§5.4). *Scelta di Claude.*

Le persone create dalla bozza (icona "1", colore `000000`) si mostrano come sono. Il nero su sfondo scuro va reso leggibile: si mostra come il colore predefinito (bianco). *Scelta di Claude.*

### 5.6 Persone in "+ Importo"

Oggi le persone sono escluse dai conti di "+ Importo" (`AmountViewModel.contiUsabili`, commento "fino alla 3b.2"). Da ora:
- **Uscita**: una persona si può scegliere come conto (serve a "Segna debito", ma vale per ogni spesa).
- **Trasferimento**: una persona si può scegliere come origine o come destinazione.
- **Entrata**: niente persone.

*Scelta di Claude*, proposta all'utente nel brainstorming e non contestata.

## 6. Dati e server

- **Persona = conto ezBookkeeping di categoria 6 (Credito)**, come nella 3b.1. Nessun dato solo locale: colore, icona e nome stanno sul server.
- **`AccountEntity`** acquista `icon`, `iconType` e `color`, letti dal server a ogni sincronizzazione (oggi si scartano). Serve la migrazione del database **6 → 7**.
- **Creazione**: si riusa `createPerson` del `LocalWriter` e l'operazione `create_account` della coda, estese con colore, icona e saldo iniziale. Il saldo iniziale va in `AccountCreateDto.balance` (con il segno del server, §3) e `balanceTime` = ora della creazione. Sul telefono il saldo locale parte subito con quel valore.
- **Modifica e nascondi**: nuove operazioni in coda, per esempio `update_account` e `hide_account`, verso `accounts/modify.json` e `accounts/hide.json`, con nuove chiamate in `EzbClient`. **Da verificare sul server v2.2.0:** i campi obbligatori di `AccountModifyRequest` (probabilmente bisogna rimandare anche categoria, valuta, commento e quindi leggere prima il conto) e di `AccountHideRequest`. Se il server cambia il conto nel frattempo, vince l'ultima modifica inviata. *Scelta di Claude.*
- **Movimenti Debito e Credito**: trasferimenti normali (stessa valuta) scritti con il `LocalWriter` e inviati dalla coda esistente. "Segna debito" è un'uscita normale.
- **Saldo iniziale nello storico**: ezBookkeeping registra il saldo iniziale come movimento di tipo "modifica saldo" (`TxType.MODIFY_BALANCE`). Nello storico compare come "Saldo iniziale" e non si modifica (oggi `canEdit` lo esclude già). Il builder verifica che la sincronizzazione lo porti sul telefono.

### 6.1 Saldo con i movimenti in coda (decisione dell'utente)

Oggi il telefono non aggiorna i saldi: `LocalWriter` non tocca `AccountEntity.balanceCents` e il saldo cambia solo quando `PullSync` lo ricarica dal server. Da ora:

- **saldo mostrato = saldo del server + effetto dei movimenti non ancora confermati dal server**: quelli nuovi in coda, le modifiche in coda (si toglie il vecchio effetto e si aggiunge il nuovo) e le eliminazioni in coda (si toglie l'effetto). Per una persona nuova in attesa il saldo del server è il saldo iniziale.
- Il saldo si **calcola**, non si scrive in `balanceCents`: una sincronizzazione lo sovrascriverebbe prima che la coda parta. Quando il server conferma un movimento, il suo effetto passa dal calcolo al saldo del server, senza contarlo due volte.
- Vale per **tutti i conti**, non solo per le persone: i saldi e il patrimonio della scheda Conti, i totali e l'ordine della scheda Debiti, il chip "Tutto", il controllo "Nascondi solo a 0". Un solo calcolo condiviso.
- I movimenti in errore definitivo o in conflitto non si contano finché non sono risolti. *Scelta di Claude.*

## 7. Vincoli

- Stile, tono e colori del design UI (§5, §6, §9; §14 dove lo contraddice). Testi in italiano, brevi, seconda persona.
- Funziona offline: tutto passa dalla coda esistente.
- Nessun segreto nei log. Conventional Commits in italiano. Changelog sotto "Non rilasciato".
- Test: `./gradlew :ezb-api:test :app:testDebugUnitTest` e `:app:assembleDebug` (JDK 17).
- Numero di versione: fine della fase 3 → **0.4.0**, rilasciata da `main` dopo il merge `--no-ff`, con conferma dell'utente prima della pubblicazione.

## 8. Lasciato al builder

- La struttura dei composable e dei ViewModel; se il foglio di Debito e Credito riusa pezzi di "+ Importo" (tastierino, scelta del conto, data).
- Come viene salvato l'ordine scelto (DataStore o le preferenze già usate per le altre impostazioni).
- La palette dei colori della persona (8–12 colori leggibili su sfondo scuro, compreso il bianco) e il sottoinsieme di icone proposto per primo nel selettore.
- L'animazione dell'elenco al cambio di ordine (rispettando "Animazioni ridotte").

## 9. Come si prova (Realme GT 2)

1. Debiti mostra tutte le persone (anche quelle della bozza) con segno, parole e colori giusti. I totali in alto tornano.
2. Ordine A–Z e Saldo: Saldo mette in cima chi deve di più all'utente. La scelta resta dopo il riavvio.
3. Alberto a −10 €. "Credito" 5 € in Cash, **senza rete**: subito saldo −5 € e Cash +5 €. A casa parte. Sul server c'è il trasferimento Alberto → Cash di 5 €, e dopo la sincronizzazione i saldi restano quelli, senza contarli due volte.
4. Alberto a +10 € (gli devo). "Debito" 3,50 € con nota "gelato": saldo +6,50 €. Nello storico "Gelato".
5. "Segna debito" cinema 8 € Svago: spesa in Svago con conto Alberto, saldo +8 €. Nelle uscite la spesa compare.
6. Chip "Tutto": il saldo va a 0 e la persona si attenua.
7. Nuova persona con colore, icona e saldo iniziale "Mi deve 20 €", in modalità aereo: compare subito a −20 €. A casa parte e sul server il conto Credito ha saldo 20 € e il colore e l'icona scelti.
8. Modifica nome, colore e icona: si vede subito e arriva sul server.
9. Nascondi con saldo 0: sparisce. Non si può con saldo diverso da 0. Ricrearla con lo stesso nome la riattiva con lo storico.
10. In "+ Importo" le persone si scelgono come conto di un'uscita e nei trasferimenti, non nelle entrate.
11. Il patrimonio in Conti non cambia per via delle persone, e la scheda Conti non mostra più il gruppo "Persone".
12. Un movimento dello storico si apre nel dettaglio e si modifica. Il saldo iniziale non si modifica.
13. Uno scontrino diviso in cui l'utente ha pagato per Nicola: il riepilogo della bozza dice "Nicola · −5,00 € · ti deve 5,00 €", e dopo la conferma la scheda di Nicola mostra lo stesso numero.
14. Una spesa da Cash modificata o eliminata senza rete: il saldo di Cash in Conti si aggiorna subito.

# Moneta — dopo la fase 3b.2 (Debiti)

Documento di passaggio. Scritto il 2026-12-06, alla chiusura della fase 3b.2. Struttura come `2026-12-05-moneta-dopo-fase3b1.md`.

## 1. Stato

- Branch `feat/moneta-fase3b2`: Task 1–9 completi. **Non unito in `main`**, nessuna versione rilasciata (le voci sono sotto "Non rilasciato" nel changelog).
- **Nulla è stato provato sul telefono**: restano la prova sul Realme GT 2 (§3) e la revisione finale con i minori rimandati (§4).
- Design: `docs/superpowers/specs/2026-12-06-moneta-fase3b2-debiti-design.md` (§3 il segno, §9 la prova); registro delle decisioni e dei minori: `.superpowers/sdd/2026-12-06-moneta-fase3b2-debiti/progress.md`.
- Versioni: la 3b.2 chiude la fase 3, quindi esce la **0.4.0**, con la conferma dell'utente prima di pubblicare.

## 2. Cosa fa la 3b.2

- Scheda **Debiti**: persone con saldo, parole e colori (ti deve = lime, gli devi = arancio, in pari = attenuato), senza totali, ordine A–Z o Saldo (ricordato).
- **Segno**: saldo mostrato = − saldo del server; negativo = "ti deve", positivo = "gli devi".
- **Pagina della persona**: storico, Debito, Credito e Segna debito (spesa pagata da lei, con categoria); i movimenti si aprono nel dettaglio e si modificano.
- **Nuova persona e modifica**: nome unico, colore, icona di ezBookkeeping o immagine propria (PNG fino a 256×256, caricata con la sessione), saldo iniziale con segno ("Cambia segno" nel tastierino). Predefiniti: icona `900`, colore `FFFFFF`, anche per le persone create dalla bozza.
- Chip **Debito** in "+ Importo" per le spese pagate da una persona.
- Tutto offline: ogni scrittura va nel database locale e nella coda; i saldi si aggiornano subito.
- Persone fuori dal patrimonio; il gruppo "Persone" non è più in Conti. Il saldo della bozza usa la stessa convenzione della scheda.

## 3. Prova sul telefono (criteri §9 della spec)

Da fare sul Realme GT 2 con la build di sviluppo, poi una riga nella tabella del README.

1. Debiti mostra tutte le persone (anche quelle della bozza) con segno, parole e colori giusti.
2. Ordine A–Z e Saldo: Saldo mette in cima chi deve di più all'utente; la scelta resta dopo il riavvio.
3. Alberto a −10 €. "Credito" 5 € in Cash, senza rete: subito saldo −5 € e Cash +5 €. A casa parte; sul server c'è il trasferimento Alberto → Cash di 5 € e dopo la sincronizzazione i saldi restano quelli, senza contarli due volte.
4. Alberto a +10 € (gli devo). "Debito" 3,50 € con nota "gelato": saldo +6,50 €; nello storico "Gelato · Debito".
5. "Segna debito" cinema 8 € Svago: spesa in Svago con conto Alberto, saldo +8 €; nelle uscite la spesa compare.
6. Un "Credito" che porta il saldo a 0: la persona si attenua e dice "in pari".
7. Nuova persona con colore personalizzato, icona di ezBookkeeping e saldo iniziale −20, in modalità aereo: compare subito a −20 € con "ti deve 20,00 €". A casa parte; sul server il conto Credito ha saldo 20 € e il colore e l'icona scelti. Un'altra persona con icona personalizzata: l'icona si vede in Moneta e nella web UI.
8. Modifica nome, colore e icona: si vede subito e arriva sul server. Un nome già usato da un'altra persona non si salva.
9. "Alberto" esiste già: "alberto" non si può creare; "Alberto B." sì.
10. In "+ Importo" una persona si sceglie solo nelle uscite, con il chip Debito (diventa il conto della spesa); nelle entrate e nei trasferimenti il chip non c'è. Passando a Entrata o Trasferimento la persona si toglie e torna il conto predefinito.
11. Il patrimonio in Conti non cambia per via delle persone, e la scheda Conti non mostra più il gruppo "Persone".
12. Un movimento dello storico si apre nel dettaglio e si modifica. Il saldo iniziale non si modifica.
13. Scontrino diviso in cui l'utente ha pagato per Nicola: il riepilogo dice "Nicola · −5,00 € · ti deve 5,00 €", e dopo la conferma la scheda di Nicola mostra lo stesso numero.
14. Una spesa da Cash modificata o eliminata senza rete: il saldo di Cash in Conti si aggiorna subito.
15. Nuova persona con saldo iniziale −20, poi un Debito con la data di una settimana fa: arriva sul server senza errori, e nello storico il saldo iniziale non ha data.

## 4. Limiti noti

Da sapere, perché si notano:
- Il "−" del saldo iniziale è il pulsante "Cambia segno" nel tastierino, non un tasto del tastierino.
- La schermata di modifica di un movimento non ha il chip Debito: la persona si vede nella riga Conto, che sembra toccabile ma non lo è.- Se il server rifiuta la modifica di una persona, la scheda torna ai valori del server al download successivo; se rifiuta l'icona, sul server resta `900` invece di quella precedente. Una modifica rifiutata non viene riprovata.
- Un saldo iniziale negativo portato a 0 può mostrare "−0,00".
- Dal dettaglio aperto dalla persona le foto fuori dalla finestra dei 60 giorni non si scaricano, e dalla galleria non si riapre il dettaglio.
- Senza sessione l'icona propria resta in attesa, senza limite di tempo, e la coda conta due righe per persona.
- Un tag persona può superare la lunghezza massima; un nome uguale a quello di una persona nascosta o fallita dà un errore silenzioso nel chip Debito.
- Le modifiche alle transazioni fuori dalla finestra dei 60 giorni non aggiornano subito i saldi.

Minori tecnici (codice duplicato, test mancanti, KDoc stantio, ordine degli id nelle persone, race fra salvataggio e scarto dell'icona): elenco completo nel registro (righe "minor (deferred)"), da trattare nella revisione finale.

Ancora aperti: quelli della 3b.1 (`2026-12-05-moneta-dopo-fase3b1.md` §4–5) e della 3a.

## 5. Test instabili noti

`TransactionsViewModelTest.erroreHaIlMotivo`, `AmountViewModelTest.figliaDiPrincipaleNascostaNonSiSceglie`, `AmountViewModelTest.categorieDelTipoGiusto`.

## 6. Prossimo

1. Prova sul Realme GT 2 (§3) e riga nel README.
2. Revisione finale con i minori del registro.
3. Merge in `main` con `--no-ff` (mai rebase o squash).
4. Release **0.4.0** con `scripts/rilascia.ps1` (prima `-Prova`): alza `versionCode`/`versionName`, sposta le voci del changelog in `## [0.4.0]`, commit `chore(release): 0.4.0`. Chiedi conferma all'utente prima di pubblicare.

## 7. Vincoli e abitudini

Italiano, Conventional Commits con `Co-Authored-By`, changelog e versioni come da `CLAUDE.md`, niente merge né push senza richiesta, `./gradlew :ezb-api:test :app:testDebugUnitTest` e `:app:assembleDebug` (JDK 17). Non toccare `scripts/UpdateAppWirelessDebug.ps1` (non tracciato). Nessun segreto, dominio o token nei documenti.

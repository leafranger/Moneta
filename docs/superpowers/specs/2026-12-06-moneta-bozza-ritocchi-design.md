# Moneta — ritocchi della bozza: modifica, voce, galleria · Design

Data: 2026-12-06. Ramo: `feat/moneta-bozza-ritocchi` (da `main` dopo la 0.3.4). Esce come PATCH 0.3.5.

## Perché
Prima prova sul telefono della 0.3.4 (bozza AI, fase 3b.1). L'utente l'ha trovata scomoda in quattro punti:
- la pagina "Modifica" della bozza è brutta e diversa dal resto dell'app;
- la dettatura non funziona: appena tocca il microfono compare "La dettatura non è riuscita";
- non si può usare la foto di uno scontrino già in galleria;
- il pulsante "Modifica" va a capo sull'ultima "a".

La qualità delle analisi è **fuori** da questo lavoro: le prove erano col motore del telefono per errore. Fuori anche
l'accesso da fuori casa (Tailscale dentro Moneta): viene dopo, con una prova usa e getta a parte.

## Obiettivi
1. Modifica della bozza con lo **stesso modulo** del dettaglio di "+ Importo" (`ui/form/TransactionForm.kt`).
2. Voce **come WhatsApp/Telegram**: tieni premuto per parlare, lasci per fermare; tenendo premuto, scorri in su per
   bloccare l'ascolto, poi un tocco su "Stop" lo ferma.
3. Pulsante **Galleria** in modalità foto.
4. "Modifica" su una riga sola.

## Non-obiettivi
- Qualità del motore e del parser a regole; motori, prompt, coda del PC: invariati.
- Registrazione audio vera (file, forma d'onda) e trascrizione sul PC: scartata per ora (servirebbe un servizio sul PC e
  da fuori non va finché non c'è Tailscale).
- Nuovi campi della bozza (nota libera, foto in più).

## Anti-obiettivi
- Due moduli diversi da mantenere: il modulo resta **uno** (`TransactionForm`), la bozza ci si adatta.
- Perdere testo dettato: niente di quanto riconosciuto va perso se Android chiude l'ascolto da sé mentre il dito è giù.
- Nuovi permessi per la galleria.

## Approcci scelti
**Modifica — 1A (scelto).** "Modifica" apre una pagina con `TransactionForm` per i campi della bozza, e sopra un gruppo
"Righe" nello stesso stile del modulo. Scartato 1B (aprire il modulo dettagliato per ogni transazione del piano): rompe
il modello a righe e ruoli, le transazioni si ricalcolano a ogni modifica.

**Voce — 2A (scelto).** `SpeechRecognizer` attivo solo mentre si tiene premuto; quando Android chiude l'ascolto
(fine frase) e il dito è ancora giù, si riapre e si accoda il testo. Scartato 2B (registrare l'audio e trascriverlo sul
PC con Whisper): servizio in più, non funziona fuori casa oggi.

## Come

### 1. Modifica della bozza
- Nuova pagina (sostituisce `ui/draft/DraftEditScreen.kt`, che si elimina) con barra in alto "Modifica bozza" e
  "Fatto". Corpo, nell'ordine:
  - gruppo **Righe**, disegnato come i gruppi del modulo (stessa forma, spaziature, tipografia di `Gruppo` /
    `RigaScelta` in `TransactionForm.kt`): per ogni riga testo, importo (tastierino `KeypadSheet` come in Modifica
    transazione) e chip del ruolo (`RoleChipMenu`, con quote, "Pagato da" e "Nuova persona" come oggi); "Aggiungi riga";
    eliminazione di una riga;
  - `TransactionForm` con le righe `CATEGORY`, `PLACE`, `ACCOUNT`, `WHEN`, `TAGS`. Niente `TIME_ZONE` (la bozza non ha un fuso: alla conferma vale quello del telefono), niente `ITEM` (al suo posto ci sono le righe), `NOTE`, `HIDE_AMOUNT`, `PICTURES`.
- Categoria e negozio aprono `CategoryPickerSheet` e `RicercaNegozi` come in `ui/edit/EditScreen.kt`; un negozio nuovo
  scritto lì diventa `Draft.place` con `placeTagId = null` (come un negozio nuovo proposto dal motore).
- Un **adattatore** puro, testabile: `Draft` + `Catalog` + scelte → `AmountUi`/`AmountChoices`, e `FormActions` che
  trasformano la bozza (`DraftViewModel.edit { … }`). Le funzioni pure di oggi (`withLine`, `withRole`, `withShares`,
  `withPaidBy`, `addLine`, `removeLine`, `parseEuroCents`) restano e si riusano.
- I campi incerti della bozza restano segnalati come oggi nel riepilogo; nella pagina di modifica un campo incerto si
  mostra con lo stesso segno usato nel riepilogo, se il modulo lo consente senza cambiarne l'aspetto per le transazioni.
- Il riepilogo si ricalcola a ogni modifica (già così). "Conferma senza categoria → Scegli la categoria e apre Modifica"
  resta.

### 2. Voce
- Il foglio della frase (`PhraseSheet`) ha un **microfono grande** in basso a destra, accanto al campo.
  - **Tieni premuto:** ascolto attivo, vibrazione breve, testo parziale che compare nel campo, indicatore rosso con il
    tempo trascorso. **Lasci:** ascolto fermato, il testo finale si aggiunge al campo.
  - **Scorri in su** oltre ~80 dp mentre tieni premuto: compare il lucchetto, l'ascolto resta attivo a dito alzato; il
    microfono diventa "Stop" e un tocco lo ferma.
  - **Scorri a sinistra** oltre ~100 dp: annulla l'ascolto e scarta il testo di questa dettatura.
  - Ascolto chiuso da Android mentre il dito è giù (o è bloccato): si riapre subito e si accoda. Un errore "nessuna
    parola" in quella situazione non è un errore: si riapre.
- **Guasto attuale:** su Android 13+ l'app sceglie il riconoscimento sul telefono appena il sistema dice che esiste, ma
  sul Realme manca la lingua → errore subito. Correzione: se il riconoscimento sul telefono dà errore di lingua non
  supportata/non disponibile o un errore del client al primo avvio, si passa a quello di serie (con l'avviso "Dettatura
  online" già esistente, una volta) e si riprova senza che l'utente rifaccia il gesto. I messaggi di errore restano
  brevi; mai "non è riuscita" senza aver provato il ripiego.
- "Voce" in Inserisci apre il foglio della frase con il microfono in evidenza e la scritta "Tieni premuto per parlare";
  non parte da solo.
- Permesso del microfono: chiesto al primo tocco come oggi; il gesto riparte dopo il permesso solo con una nuova
  pressione.

### 3. Galleria
- In modalità foto (`CaptureScreen`) un pulsante **Galleria** accanto allo scatto: `ActivityResultContracts.PickVisualMedia`
  (solo immagini), nessun permesso.
- La foto scelta segue lo stesso percorso dello scatto: rotazione EXIF applicata, riduzione (`PhotoCompress`) fuori dal
  thread principale, poi il foglio della frase. Formati non leggibili → messaggio breve, si resta sulla fotocamera.

### 4. "Modifica" a capo
- Nella riga in fondo al riepilogo i due pulsanti hanno lo stesso peso, oppure "Modifica" ha larghezza minima pari al
  testo; il testo non va mai a capo (`maxLines = 1`, `softWrap = false`).

## Vincoli
- Kotlin/Compose, stile e testi dell'app: italiano, asciutto, senza parentesi esplicative.
- Nessun permesso nuovo. Nessuna dipendenza nuova salvo quelle di AndroidX già usate.
- Verifica: `./gradlew :ezb-api:test :app:testDebugUnitTest :app:assembleDebug` (JDK 17); `grep`, non `rg`.
- Voci nel CHANGELOG sotto "Non rilasciato"; commit convenzionali in italiano.

## Lasciato al builder
- Soglie esatte del gesto (80 dp / 100 dp sono indicative), animazioni del microfono e del lucchetto (rispettando
  "Animazioni ridotte").
- Come segnare i campi incerti nel modulo, purché il modulo delle transazioni non cambi aspetto.
- Struttura dei file della nuova pagina di modifica e dell'adattatore.

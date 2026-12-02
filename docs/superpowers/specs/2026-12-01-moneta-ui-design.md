# Moneta — interfaccia e design system · Design

Data: 2026-12-01 · Stato: **bozza da approvare** · Branch: `design/ui-moneta`

Ambito: questo documento copre **l'interfaccia** (aspetto, struttura, comportamento delle schermate). Il lavoro sui dati della fase 2 (outbox, sync in scrittura, tag Luogo, conflitti) resta quello del design generale §8–§12; il piano della fase 2 li unisce.

Documenti collegati: `2026-12-01-finanze-android-design.md` (design generale, §9 Funzioni, §12 Fasi), `PRODUCT.md` (contesto prodotto), **`2026-12-01-moneta-ui-bozze.html`** (bozze interattive, aprire nel browser).

## 1. Perché

L'app si chiama ora **Moneta**. La fase 1 ha schermate provvisorie (Movimenti/Conti/Stato con il tema Material di serie). Prima della fase 2 serve un'interfaccia vera, centrata su come l'utente la usa davvero:

> Quando apro Moneta al bar è perché ho appena comprato qualcosa: voglio passare meno tempo possibile a segnarlo. **Transazione più frequente = inserimento meno complesso.** Le transazioni rare (es. avvenute giorni fa) sono quelle che richiedono più dettagli. Visivamente deve essere accattivante, con animazioni belle e soddisfacenti. *(utente)*

Per le Analisi l'utente vuole **grafici interattivi, confronti e trend**: come spende, come guadagna, con chi e quanto spesso ha debiti.

## 2. Obiettivi, non-obiettivi, anti-obiettivi

**Obiettivi**

- Spesa abituale registrata con **un tocco**; spesa nuova con importo + Salva; il resto dedotto (data/ora = adesso, conto abituale, negozio e categoria suggeriti).
- Testo, voce e foto producono una **bozza** confermabile; scontrino divisibile tra persone per riga.
- Analisi in schede con grafici interattivi e confronto col periodo precedente.
- Identità visiva propria (scuro, viola, lime) e movimento curato nei momenti che contano.

**Non-obiettivi (per ora)**

- Tema chiaro; tablet/schermi grandi; widget e scorciatoie della schermata home (idea per dopo, vedi §13).
- Colori dinamici di Android (Material You): l'identità è fissa.

**Anti-obiettivi (fallimento anche se funziona)**

- Un modulo con molti campi per registrare un caffè.
- Una bozza AI salvata senza conferma; un salvataggio con un tocco senza possibilità di annullarlo subito.
- Rosso e toni d'allarme sulle normali uscite.
- Animazioni che rallentano l'inserimento (nessuna animazione blocca un tocco successivo).
- Importi visibili senza sblocco (resta `FLAG_SECURE`).

## 3. Vincoli

- Kotlin + Jetpack Compose, Material 3 come base strutturale (navigazione, Back predittivo, insets, componenti).
- Tutto dalla replica locale; la UI non sa nulla del server (design generale §5).
- Italiano; importi in formato italiano (`1.350,00 €`), cifre tabellari.
- Nome visibile "Moneta"; l'identificativo `it.finanze.app` **non cambia** per ora (cambiarlo = app nuova sul telefono: token, sblocco e dati da rifare). *Proposta di Claude, non contestata.*

## 4. Approcci

Il "cosa" l'ha deciso l'utente con le bozze; il "come costruirlo" è stato lasciato a Claude. Approcci considerati per realizzare il design system in Compose:

| Approccio | Esito | Motivo |
| --- | --- | --- |
| **Material 3 con tema Moneta + pochi componenti propri** | **Scelto (Claude)** | Navigazione, Back, accessibilità, insets e componenti standard gratis; il carattere viene da colori, tipografia, forme e da 6–8 componenti su misura (tessere abituali, tastierino, selettore tipo, scheda bozza, riga scontrino, grafici). Meno codice da mantenere |
| Componenti interamente su misura | Scartato | Molto più lavoro (focus, accessibilità, stati) per un vantaggio visivo che il tema già dà |
| Material 3 di serie | Scartato | È ciò che c'è oggi: non soddisfa "accattivante" |

Grafici: **disegnati in Compose con `Canvas`** (linea, barre, ciambella, barre divergenti), non una libreria. *Scelta di Claude:* pochi tipi, serve controllo pieno su animazione, tocco e stile; nessuna dipendenza in più. Se il costo risultasse alto, alternativa: Vico.

Scelte fatte dall'utente durante il brainstorming (bozze nel file HTML):

| Decisione | Opzioni viste | Scelta |
| --- | --- | --- |
| Direzione visiva | Notte e lime · Carta e inchiostro · Verde moneta e ottone | **Notte e lime**, con **viola primario** e **lime secondario** |
| Dosaggio viola | Viola elettrico (pieno, testo bianco) · Lavanda (chiaro, testo scuro) | **Viola elettrico** |
| "+ Importo" | Prima l'importo · Prima il luogo | **Prima l'importo** |
| Analisi | Panoramica a scorrimento · Sezioni separate | **Sezioni separate** (schede) |
| Scontrino diviso | Ruolo per riga · Chi ha pagato + di chi è | **Ruolo per riga** |
| Conti | — | Sezione **Debiti** separata; **patrimonio** rappresentato con andamento e composizione |
| Blocco | — | Tempo **configurabile nelle Impostazioni** |
| Icona | M in moneta · moneta di taglio · più | **M + pila di monete** (riferimento fornito dall'utente) |

## 5. Principi di interfaccia

1. **Frequenza inversa alla complessità.** Ogni livello di dettaglio in più sta dietro un tocco in più, mai davanti.
2. **Default visibili, non domande.** "Adesso · Cash" si vede come etichetta: si tocca solo se è sbagliato.
3. **Ogni salvataggio dà soddisfazione ed è annullabile.** Spunta animata + snackbar con "Annulla" (5 s, configurabile).
4. **Offline è normale.** Lo stato di sync si mostra solo quando c'è qualcosa da sapere ("in coda" da molto, errore, conflitto).
5. **Il colore ha un significato.** Viola = azione/selezione; lime = cose buone (salvato, entrate, crediti, spesa in calo); arancio = debiti e incertezza; mai rosso per una normale uscita.

## 6. Design system

I valori sono il punto di partenza; si traducono in `MonetaTheme` (ColorScheme scuro + Typography + Shapes) più un oggetto `MonetaTokens` per ciò che Material non copre (colori semantici, movimento, grafici).

### 6.1 Colore (solo tema scuro)

| Ruolo Material 3 | Valore | Uso |
| --- | --- | --- |
| `primary` | `#7C4DFF` | Azione principale (Salva, + Importo, Conferma), tipo selezionato, filtro attivo |
| `onPrimary` | `#FFFFFF` | Contrasto 4,8:1 |
| `primaryContainer` / `on…` | `#3A2780` / `#E6DDFF` | Chip selezionato, indicatore della barra di navigazione, ruolo "Mia" |
| `secondary` / `onSecondary` | `#C6F432` / `#0E0F0C` | Spunta di conferma, entrate, crediti, variazioni favorevoli |
| `tertiary` | `#F0905E` | Debiti ("devi"), campi incerti della bozza |
| `background` / `surface` | `#0F0D14` | Sfondo (nero con una punta di viola) |
| `surfaceContainerLow` | `#16131D` | Barra di navigazione |
| `surfaceContainer` | `#1C1925` | Tessere, righe, card |
| `surfaceContainerHigh` | `#262131` | Stato premuto, bordi dei chip |
| `onSurface` / `onSurfaceVariant` | `#F3F1F8` / `#9C96AB` | Testo / testo secondario (6,8:1 su sfondo) |
| `outline` / `outlineVariant` | `#4A4458` / `#262131` | Bordi |
| `inverseSurface` / `inverseOnSurface` / `inversePrimary` | `#F3F1F8` / `#15121C` / `#5B2FE0` | Snackbar ("Annulla" in viola scuro) |
| `error` / `onError` | `#F2B8B5` / `#601410` | Solo errori veri (sync fallita, token rifiutato) |

Colori fuori dai ruoli Material (`MonetaTokens`):

- **icona/accento su scuro** `#A98BFF` (icone delle tessere e linea dei grafici; 7,2:1);
- **in attesa** `#F5B83D` (stato "in coda" e offline, sempre con icona + testo);
- **avviso grave** sfondo `#3A1F12`, testo `#FFD9C7` (striscia token rifiutato);
- **debito** pieno `#E76624` (barre), testo `#F0905E`.

Grafici a categorie (ordine fisso, validato con lo script del metodo dataviz: tutti i controlli superati in modalità scura): `#9887EF` viola, `#00A888` acqua, `#338CED` blu; oltre 3 serie si usano le categorie successive della palette di riferimento (`#D28E05`, `#E24D8B`) e poi "Altro" (`#6B6680`). Barre di grandezza (categorie ordinate) = una sola tinta `#A98BFF`. Confronto col periodo precedente = linea tratteggiata grigia `#6B6680`. Debiti/crediti = barre divergenti arancio ↔ lime con zero al centro. Mai il colore da solo: etichette o legenda sempre presenti.

### 6.2 Tipografia

- Carattere: **Sora** (Google Fonts, licenza OFL) incluso nell'app (`res/font`), pesi 400/500/600/700. Cifre tabellari (`fontFeatureSettings = "tnum"`) su tutti gli importi.
- Scala Material 3 riempita con Sora; misure in `sp` (segue la dimensione testo di sistema):

| Ruolo | Misura / peso | Uso |
| --- | --- | --- |
| displayLarge | 64 sp / 700, tracking −0,04 em | Importo nel tastierino |
| displaySmall | 42 sp / 700, −0,03 em | Cifra principale (Oggi, Patrimonio, totale Analisi) |
| headlineSmall | 24 sp / 700 | Totali secondari (Debiti) |
| titleMedium | 15–16 sp / 700 | Titoli di sezione, nomi |
| bodyLarge / bodyMedium | 14 / 13 sp / 400–600 | Righe, testo |
| labelMedium / labelSmall | 12 / 11 sp / 500–600 | Chip, didascalie, barra di navigazione |
| importo tessera (custom) | 19–20 sp / 700, −0,02 em | Importo nelle tessere abituali |

### 6.3 Forme, spaziatura, icone

- Raggi: chip e piccoli controlli 10 dp; tessere, righe, card 16 dp; pulsante principale 18 dp; selettori "a pillola" (tipo, periodo) completamente arrotondati. Elevazione con i livelli tonali delle superfici, niente ombre decorative (solo snackbar e fogli).
- Griglia da 4 dp; margini laterali 16 dp; spazio tra tessere 10 dp; tra sezioni 24 dp.
- Bersagli di tocco ≥ 48 dp (tasti del tastierino 50+ dp di altezza).
- Icone: **Material Symbols Rounded** (peso 400, riempite solo se selezionate), una sola famiglia. Niente emoji.

### 6.4 Movimento

Regola: **un momento curato per azione**, il resto è movimento standard Material (fade-through tra schede, shared-axis per entrare nei dettagli, container transform da tessera a dettaglio). Se le animazioni di sistema sono disattivate, Moneta usa dissolvenze brevi o cambi istantanei.

| Momento | Comportamento | Durata / curva |
| --- | --- | --- |
| Tocco su tessera abituale | La tessera si comprime (scala 0,95), poi bordo lime che pulsa; vibrazione leggera (`CONFIRM`) | 200 ms + 600 ms, molla |
| Conferma salvataggio | Snackbar che sale; la spunta lime "scatta" con rotazione; contatore "Oggi" che scorre al nuovo valore | 450 ms ingresso; spunta molla smorzata ~0,5 |
| Selettore tipo | Indicatore che scivola con leggero rimbalzo; tessere che entrano dal basso (8 dp + dissolvenza); lo swipe orizzontale segue il dito | 380 ms, molla |
| Tastierino | Ogni cifra entra con un piccolo salto; tasto premuto si comprime | 220 ms |
| Grafici | Linee si disegnano da sinistra, barre crescono dalla base, al primo ingresso e al cambio periodo; mirino che segue il dito con tooltip | 600 ms, uscita esponenziale |
| Blocco | Contenuto sfuma e si sfoca, compare la schermata di blocco | 300 ms |

Nessuna animazione impedisce l'input: un secondo tocco durante un'animazione è accettato subito.

### 6.5 Accessibilità

Contrasti verificati (testo ≥ 4,5:1, grafici ≥ 3:1); `contentDescription` su tutte le icone-azione; stati annunciati da TalkBack ("Caffè 1,20 € salvato"); layout testato con dimensione testo 1,3×; niente informazione affidata al solo colore.

## 7. Navigazione

`NavigationBar` Material con 4 destinazioni; Impostazioni da un'icona in alto a destra (in Conti e Analisi).

| Scheda | Icona | Contenuto |
| --- | --- | --- |
| **Inserisci** (avvio) | add_circle | Tipo, abituali, + Importo, testo, foto, voce |
| **Movimenti** | receipt_long | Elenco, ricerca, filtri, dettaglio/modifica |
| **Analisi** | insights | Schede Uscite · Entrate · Persone · Abitudini |
| **Conti** | account_balance | Schede Conti · Debiti · Ricorrenze |

L'app si apre **sempre** su Inserisci (anche al ritorno dopo un blocco, se erano passati più di N minuti; altrimenti dove l'utente era). Back di sistema e Back predittivo rispettati ovunque. Una **striscia di avviso** sopra il contenuto, in tutte le schede, per: token rifiutato (azione "Rinnova"), operazioni in errore o conflitti (azione "Vedi"). Gli stati normali (offline, 1 in coda) sono solo una piccola indicazione in alto in Inserisci.

## 8. Schermate

Le bozze interattive sono nel file HTML allegato e fissano aspetto e gerarchia; per il comportamento fa fede questo documento.

### 8.1 Inserisci

```
 9:41                    ☁̸ offline · 1 in coda
 Oggi
 8,40 €                          ← contatore animato
 ottobre 412 € · −6% sul mese scorso
 ( Uscita | Entrata | Trasferim. )   ← tap o swipe orizzontale
 ┌ Caffè        ┐ ┌ Giocata      ┐
 │ Bar Centrale │ │ Associazione │   abituali: 1 tocco = salvata
 │ −1,20 €      │ │ −5,00 €      │
 ┌ Spesa        ┐ ┌ Benzina      ┐
 │ Conad  ~25 € │ │ Eni  −40,00 €│   "~" = importo variabile → tastierino
 [ + Importo ] [✎] [📷] [🎙]
 Inserisci · Movimenti · Analisi · Conti
```

- **Abituali:** template NORMAL del server + suggerimenti calcolati dallo storico (stessa combinazione negozio/importo/conto ripetuta). Ordine automatico per probabilità nell'ora corrente; le tessere **fissate** dall'utente (Impostazioni) stanno sempre in testa, nel loro ordine. 4 visibili, le altre scorrendo (fino a 8). Tessera con importo fisso: tocco = salvataggio immediato + Annulla. **Questo è il comportamento predefinito per tutte le abituali** (template e suggerite), disattivabile per singola tessera: aggiorna il default del design generale §9 (lì: bozza, salvo impostazione), coerente con la richiesta "a un tap". *Scelta di Claude, proposta all'utente senza obiezioni.* Tessera con importo variabile ("~25 €"): tocco = tastierino con negozio, categoria e conto già compilati. Pressione lunga = apri come bozza modificabile.
- Il set di abituali cambia con il tipo (uscite, entrate, trasferimenti).
- "Oggi" mostra il totale delle uscite di oggi; la riga sotto confronta il mese con il precedente (lime se in calo).
- Primo uso / nessuna abituale: le tessere sono sostituite da un breve invito ("Le spese che ripeti appariranno qui") e da + Importo.

### 8.2 Spesa nuova ("+ Importo")

```
 ✕  ( Uscita | Entrata | Trasf. )
              12,50 €
 Dove? suggeriti per le 9:41
 [☕ Bar Centrale] [Forno Rossi] [Conad] [🔍 Altro…]
 [🕘 Adesso] [👛 Cash] [⋯ Dettagli]
   1 2 3 / 4 5 6 / 7 8 9 / , 0 ⌫
 [ ✓ Salva ]
```

- Si apre sul tastierino (proprio, non quello di sistema). Il primo negozio suggerito è già selezionato; la categoria viene dal negozio (ultima usata lì).
- "Altro…" apre una ricerca negozi con creazione di uno nuovo (tag del gruppo Luogo).
- **Dettagli** (foglio dal basso): data e ora, conto, categoria/sottocategoria, altri tag, descrizione, "dividi con…". È qui che si gestisce la spesa di giorni fa.
- Trasferimento: il campo "Dove" diventa "Da → A" (conti), con le coppie usate più spesso come chip.
- Entrata: al posto dei negozi compaiono come chip le **categorie di entrata** usate più spesso (Stipendio, Rimborso, Vendita…); nessun dato nuovo. *Scelta di Claude.*

### 8.3 Testo e voce → bozza

- Testo: campo libero; voce: dettatura Android che riempie lo stesso campo (si vede la trascrizione).
- Dopo l'interpretazione appare la **scheda bozza**: righe Importo, Dove, Categoria, Quando, Conto, Con chi, Diviso?. Campi incerti con "?" arancio; valori diversi dal default (es. "ieri") in lime. Ogni riga si tocca per correggerla. "Conferma" salva; nulla è salvato prima.
- Se c'è "con qualcuno", la riga "Diviso?" propone la divisione (apre il flusso 8.4 con righe semplici).
- Modello assente o lento: il parser deterministico riempie ciò che può; la bozza si mostra comunque (design generale §9).

### 8.4 Foto scontrino e divisione per riga

- Fotocamera a tutto schermo con guida di inquadratura; dopo lo scatto, la foto resta consultabile (icona in alto).
- Schermata scontrino: negozio, data/ora, totale in testa; **righe con ruolo** (chip): *Mia*, *di X*, *pagata da X*, *offerta da X*, *ignorata*. Tocco sul chip = menu dei ruoli e delle persone (più veloce del ciclo usato nella bozza); campo "scrivilo/dillo" per assegnare con una frase.
- **Riepilogo sempre visibile** sopra "Registra": "Uscita da Cash 9,50 €", "Nicola ti deve 5,00 €", "Devi a Nicola 3,00 €", "Offerto da Nicola: Acqua". Si aggiorna con animazione a ogni cambio.
- Righe ignorate barrate e attenuate. Totale righe ≠ totale scontrino → avviso arancio con la differenza.

### 8.5 Movimenti

- Elenco raggruppato per giorno; icona di categoria, nome, negozio (e "con X"), importo (entrate in lime). Filtri a chip (Tutti, Uscite, Entrate, …) e ricerca.
- Stato di sync solo se non è a posto: "in coda" (giallo), "errore" o "conflitto" (con azione).
- Tocco = dettaglio con modifica; scontrini divisi mostrano il gruppo di transazioni collegate.
- Conflitto: confronto delle due versioni affiancate, scelta "tieni questa" (design generale §8).

### 8.6 Analisi (schede)

Selettore di periodo comune (Oggi, Settimana, Mese, Anno, Intervallo…) e confronto automatico col periodo precedente.

- **Uscite:** totale; ripartizione per categoria (ciambella con legenda e valori; tocco su una fetta o voce = sottocategorie e negozi); andamento cumulativo contro il periodo precedente con **proiezione a fine periodo** (tratteggiata) e mirino al tocco; classifica negozi.
- **Entrate:** totale e fonti (barre), andamento mensile.
- **Persone:** saldo per persona (barre divergenti), frequenza ("6 volte in 3 mesi"), storico del saldo nel tempo, con chi si spende di più (tag "Con chi").
- **Abitudini:** spese ripetute (es. 24 caffè, 28,80 €, di solito alle 9), giorni e ore di spesa, necessari contro sfizi, abbonamenti con costo annuo, storico prezzi per articolo (fase 3+, dalle righe scontrino).

### 8.7 Conti (schede Conti · Debiti · Ricorrenze)

- **Conti:** patrimonio (debiti esclusi) con variazione dal mese scorso; **grafico dell'andamento a 6 mesi**; **barra di composizione** per conto; elenco conti con quota e saldo. Tocco su un conto = movimenti di quel conto.
- **Debiti:** due totali in alto ("Ti devono" lime, "Devi" arancio); una scheda per persona con saldo, barra divergente, frequenza, ultimo movimento e azioni **"Ho restituito / Mi ha restituito"** (crea il trasferimento di rimborso) e **Storico**. Persone in pari attenuate in fondo.
- **Ricorrenze:** prossime scadenze (Claude Pro, Kena Mobile…) in ordine di data, sola lettura.

### 8.8 Impostazioni

Sezioni: **Sicurezza** (Blocca dopo: 30 s / 1 / 2 / 5 min, predefinito 5), **Inserimento** (spese abituali: ordine, salvataggio con un tocco sì/no per ciascuna; conto predefinito; durata "Annulla"), **Sincronizzazione** (stato casa/offline, ultima sync, coda, errori, conflitti, "Sincronizza ora"; token: impronta, sostituisci), **Intelligenza** (modello: stato, importa, elimina, prova velocità), **Aspetto** (animazioni: segui Android / ridotte), **Cancella tutti i dati dal telefono** (con conferma). Assorbe l'attuale scheda Stato.

### 8.9 Blocco e primo avvio

- Il tempo massimo è 5 minuti perché la chiave del Keystore che apre database e token vale 5 minuti dopo l'autenticazione (`AUTH_VALIDITY_SECONDS = 300`): un blocco più lungo farebbe fallire le operazioni cifrate. *Scelta di Claude.*
- Schermata di blocco: icona, "Moneta è bloccata", motivo ("dopo 5 minuti senza uso"), pulsante impronta. Si attiva al ritorno dallo sfondo (già in fase 1) **e** dopo il tempo di inattività scelto con l'app in primo piano.
- Primo avvio / token: la schermata di setup esistente prende lo stile Moneta (incolla token, verifica, primo download con avanzamento).

## 9. Testi e tono

Italiano semplice, seconda persona, frasi brevi. I pulsanti dicono l'azione ("Salva", "Registra", "Ho restituito"). Gli errori dicono cosa è successo e cosa fare ("Il server ha rifiutato il token. Le spese restano qui. **Rinnova**"). Importi sempre con `€` dopo la cifra e separatori italiani; le uscite non portano il segno meno nei totali ("Oggi 8,40 €"), sì nelle righe.

## 10. Icona dell'app

"M" stilizzata dentro un arco aperto, con una pila di monete in basso a destra (dal riferimento dell'utente). **Variante scelta: sfondo notte** `#0F0D14`, arco viola `#7C4DFF`, M bianca, monete lime `#C6F432` con lato `#7FA11A`. Rispetto alla prima bozza la M è spostata a destra di 3 unità su 100 (richiesta dell'utente: un po' più di margine a sinistra). Vettoriale di riferimento nel file delle bozze, §7. Va prodotta come icona adattiva (primo piano + sfondo, 108 dp, area sicura 66 dp) e icona monocromatica per i temi di Android 13+.

## 11. Cosa arriva in quale fase

| Fase | Interfaccia |
| --- | --- |
| 2 | Conti come elenco restilizzato di conti e saldi (come oggi, nello stile nuovo; Impostazioni raggiungibili anche da qui). Design system (`MonetaTheme`, Sora, icone, componenti), navigazione a 4 schede, Inserisci con abituali, + Importo e Dettagli, Movimenti con dettaglio/modifica e conflitti, striscia avvisi, Impostazioni (con blocco per inattività configurabile), blocco restilizzato, setup restilizzato, nome "Moneta", icona |
| 3 | Testo/voce → bozza, fotocamera e scontrino diviso per riga, Debiti con "Ho restituito" |
| 4 | Analisi (4 schede, grafici), Conti con andamento patrimonio, Ricorrenze |

In fase 2 le schede non ancora pronte (Analisi) mostrano uno stato vuoto curato con ciò che arriverà, non una schermata provvisoria.

## 12. Lasciato al builder

- Come si riconoscono sul server i conti persona (debiti/crediti): convenzione da fissare nel piano della fase 2 guardando i conti reali, coerente con il design generale §9. Servono a escluderli dal patrimonio e a proporli come destinazione nei trasferimenti.
- Valori esatti di molle e durate (partendo da §6.4) dopo prova sul GT 2 a 120 Hz.
- Algoritmo di suggerimento delle abituali e dei negozi (fascia oraria, frequenza; posizione solo se in futuro l'utente lo chiede).
- Struttura dei composable e dei moduli; scelta fra Canvas proprio e libreria per i grafici se Canvas si rivela troppo costoso.
- Rifinitura dell'icona in vettoriale per l'icona adattiva.

## 13. Domande aperte

- Idee per dopo, non incluse: widget e scorciatoia sulla schermata home per le abituali; tema chiaro.


## 14. Revisione dopo la prima prova sul telefono (2026-12-02)

Decisioni dell'utente dopo aver provato la fase 2a sul Realme GT 2. **Dove questa sezione contraddice le precedenti, vale questa.**

### 14.1 Colori per tipo di movimento

L'utente ha scelto: **uscita = rosso**, **entrata = lime**, **trasferimento = viola**. Sostituisce l'anti-obiettivo "mai rosso sulle uscite" (§2, §5.5, §6.1): il rosso ora identifica il *tipo* uscita.

| Tipo | Pieno (pulsante, indicatore, segno) | Testo su pieno | Testo importi su sfondo | Alone |
| --- | --- | --- | --- | --- |
| Uscita | `#D93A3F` | `#FFFFFF` (4,6:1) | `#FF7A7A` | `rgba(217,58,63,.28)` |
| Entrata | `#C6F432` | `#0E0F0C` | `#C6F432` | `rgba(198,244,50,.20)` |
| Trasferimento | `#7C4DFF` | `#FFFFFF` | `#A98BFF` | `rgba(124,77,255,.30)` |

Il viola resta anche il colore del marchio (navigazione, selezioni non legate al tipo). Il rosso degli errori veri resta `error #F2B8B5` con icona e testo, distinto dal rosso del tipo uscita.

### 14.2 Tipo riconoscibile nella schermata di inserimento

In "+ Importo" (e nel selettore tipo di Inserisci): alone radiale in alto del colore del tipo, segno davanti all'importo (− uscita, + entrata, ⇄ trasferimento), indicatore del selettore e pulsante Salva del colore del tipo; il passaggio tra tipi è un'animazione di colore di 400 ms (dissolvenza con animazioni ridotte). Bozze: `2026-12-02-moneta-correzioni-bozze.html`, primo telefono.

### 14.3 Nome dell'articolo ("Cosa")

- Sotto l'importo c'è il campo **Cosa** (es. "Tè al limone", "Monster", "Giocata"), facoltativo, con i suggerimenti degli articoli comprati più spesso **in quel negozio**.
- Sul server va nella **descrizione** del movimento (`comment`, max 255). Se l'utente aggiunge una nota nei Dettagli, la descrizione è `<Cosa> — <nota>`; l'articolo è il testo prima di " — ".
- **Riconoscimento delle frequenze:** le abituali si raggruppano anche per articolo, confrontato senza distinguere maiuscole/minuscole e spazi ai bordi ("tè al limone" = "Tè al limone"). Esempi: "Tè al limone" al Bar Centrale, "Monster" alla H24, "Giocata" in associazione diventano tre abituali distinte. L'etichetta della tessera è l'articolo (scritto come l'ultima volta) e, sotto, il negozio.
- La categoria si deduce da articolo + negozio (ultima usata per quella coppia), poi dal solo negozio.
- In Movimenti il titolo della riga è l'articolo se c'è, altrimenti la categoria; sottotitolo: categoria · negozio.

### 14.4 Categorie con icona e colore del server

- Le categorie hanno icona e colore in ezBookkeeping (`icon`: id numerico del set Line Awesome definito in `src/consts/icon.ts` di ezBookkeeping; `color`: esadecimale senza #). Moneta li salva in locale (migrazione del database 1 → 2) e mostra l'icona Material Rounded equivalente su un quadrato arrotondato del colore della categoria; id sconosciuto → icona dedotta dal nome (§6 CategoryIcons) e colore `#6B6680`.
- Il tipo della categoria sul server è 1 entrata, 2 uscita, 3 trasferimento (diverso dal tipo del movimento: 2, 3, 4).
- **Selettore categoria** (bozze, terzo telefono): recenti in alto; categorie principali con icona e colore; tocco = si aprono le sottocategorie in griglia; tocco su una sottocategoria = scelta. Si apre dalla riga categoria, dai Dettagli e da Salva se la categoria manca (al posto della scritta "scegli la categoria nei Dettagli", eliminata).

### 14.5 Dettagli

Foglio che parte al 33% dell'altezza dall'alto, sfondo oscurato, ombra sul bordo superiore. Ordine: intestazione (tipo · importo, Cosa in grande, "Fatto"); Categoria; Dove; Quando (Adesso / Ieri / Scegli…); Conto (chip); Note. Ogni gruppo ha un'etichetta. Bozze: secondo telefono.

### 14.6 Menu laterale

L'icona Impostazioni in alto è sostituita da un **menu laterale** (`ModalNavigationDrawer`, icona ☰ in alto a sinistra in Inserisci, Movimenti, Analisi e Conti, oppure scorrimento dal bordo sinistro): intestazione con icona e stato di connessione; Impostazioni; Sincronizzazione (apre le Impostazioni alla sezione Sincronizzazione); Categorie, Negozi, Persone, Modello AI disattivati con "presto"; in fondo "Blocca ora". Bozze: quarto telefono.

### 14.7 Sblocco

Quando compare la schermata di blocco, la richiesta di impronta/PIN di sistema parte da sola (una volta per ogni blocco; se l'utente la annulla resta il pulsante).


## 15. Seconda revisione dopo la prova sul telefono (2026-12-02)

Approvata dall'utente. **Dove contraddice le sezioni precedenti (anche §14), vale questa.**

### 15.1 Inserisci con il tipo a colori

La schermata Inserisci riceve lo stesso trattamento del tipo di "+ Importo" (§14.2): alone radiale in alto nel colore del tipo, passaggio di colore di 400 ms al cambio di tipo (dissolvenza rapida con animazioni ridotte), pulsante "+ Importo" pieno nel colore del tipo con il testo "su pieno" (§14.1). Le tessere delle abituali e i totali restano come sono. I campi Cosa/Categoria/Luogo **non** vanno in Inserisci.

### 15.2 Barra in alto su ogni pagina

Un componente unico, `MonetaTopBar`: altezza 64 dp; a sinistra un'icona di navigazione (☰ "Menu" nelle pagine principali, ← "Indietro" in Impostazioni, ✕ "Chiudi" in Nuovo movimento); titolo `titleLarge`; a destra azioni facoltative. Titoli: "Inserisci" (a destra lo stato "offline / N in coda" con l'icona nuvola, se c'è), "Movimenti" (a destra la ricerca, come oggi), "Analisi", "Conti", "Impostazioni", "Nuovo movimento". In Analisi e Conti le schede a pillola passano sotto la barra. Senza barra: schermata di blocco e prima configurazione.

### 15.3 Selettore del tipo in "+ Importo"

Sotto la barra "Nuovo movimento", su una riga propria, **centrato** e largo quanto il suo contenuto (non a tutta larghezza): tre segmenti di larghezza uguale, ciascuno largo almeno 96 dp. In Inserisci il selettore resta a tutta larghezza.

### 15.4 Icone di categoria senza riquadro

L'icona di categoria non ha più il quadrato colorato: è l'icona sola, su fondo trasparente, tinta nel colore della categoria. Senza colore ("000000" o assente) → `onSurfaceVariant` (#9C96AB). Un colore con contrasto sotto 3:1 sullo sfondo (#0F0D14) si schiarisce (mescolato verso il bianco) finché arriva a 3:1. Vale ovunque compaia (cella Categoria, Dettagli, selettore). L'icona del negozio nei Dettagli segue la stessa forma (icona sola, `onSurfaceVariant`).

### 15.5 Selettore di categoria a cassetto, in due livelli

Sostituisce il selettore a tutto schermo di §14.4. È un cassetto dal basso (`ModalBottomSheet`, aperto per intero) che si apre dagli stessi punti (cella Categoria, Dettagli, Salva senza categoria).

- **Livello 1 — "Categorie":** intestazione con titolo e ✕; campo di ricerca; "Recenti" (chip orizzontali, scelta diretta); elenco delle categorie principali (icona, nome, numero di sottocategorie, freccia ›). La principale che contiene la scelta attuale è evidenziata.
- **Livello 2 — sottocategorie:** toccando una principale il contenuto scorre verso sinistra (entra da destra, 250 ms; dissolvenza con animazioni ridotte); intestazione con ← e il nome della principale; elenco delle sottocategorie (icona, nome, ✓ sulla scelta attuale). Toccare una sottocategoria la sceglie e chiude il cassetto.
- **Indietro:** ← o il tasto Indietro di Android dal livello 2 tornano al livello 1 (il contenuto scorre verso destra); dal livello 1 chiudono il cassetto.
- **Ricerca:** con testo nel campo, il livello 1 mostra un unico elenco di sottocategorie trovate (nome della sottocategoria o della principale), ciascuna con la principale sotto il nome; tocco = scelta.
- Il cassetto si apre al livello 1. Le principali nascoste o senza sottocategorie visibili non compaiono (come oggi `CategoryTree`).


### 15.6 Riga sotto il "Cosa" (2026-12-02, dopo la terza prova)

La striscia "Adesso · conto · Dettagli" è eliminata: il pulsante Salva finiva troppo in basso. Sotto il campo Cosa resta una sola riga: Categoria, Luogo (uscite; "Da → A" nei trasferimenti; assente nelle entrate) e un pulsante quadrato 52 dp con la matita ("Modifica dettagli") che apre il foglio dei Dettagli con tutto il modulo (quando, conto, note…).

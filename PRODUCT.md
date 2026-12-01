# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

Un solo utente, il proprietario (Realme GT 2, Android 14). Apre l'app quasi sempre fuori casa, subito dopo un acquisto (al bar, in associazione, al supermercato), con una mano e in pochi secondi. Più raramente la apre con calma per consultare le statistiche, sistemare movimenti passati o gestire debiti e crediti con altre persone.

## Product Purpose

Moneta registra spese, entrate e trasferimenti sul telefono e li sincronizza con ezBookkeeping 2.2.0 in homelab, che resta l'unico archivio ufficiale. Funziona sempre offline. Successo: una spesa abituale registrata in un tap; una nuova in pochi secondi; i dati arrivano sul server una volta sola, senza duplicati né perdite.

## Positioning

Non è un'app di banca né un gestionale: è un taccuino rapido personale. La complessità dell'inserimento è inversamente proporzionale alla frequenza della transazione (frase dell'utente: "transazione più frequente = inserzione meno complessa"). I dettagli (data passata, scontrino diviso tra persone) compaiono solo quando servono.

## Operating Context

- In piedi, fuori casa, spesso con una mano sola, a volte al sole; rete spesso assente (sync solo dalla rete di casa, in futuro Tailscale incorporato).
- Inserimento: spese abituali a un tap, importo manuale, testo libero interpretato dall'AI sul telefono, foto dello scontrino (OCR), dettatura.
- Negozio/luogo come dato importante (sul server: tag del gruppo "Luogo").
- Scontrini divisi tra persone con ruoli per riga (mia, pagata da X, di Y, offerta da X, ignorata); debiti come un conto per persona.
- Statistiche in una pagina principale separata.

## Capabilities and Constraints

- Kotlin + Jetpack Compose, Material 3; database locale cifrato (Room + SQLCipher); sblocco con impronta o PIN; `FLAG_SECURE` attivo.
- Fasi: 2 inserimento manuale + sync in scrittura; 3 AI sul telefono; 4 analisi. Design completo: `docs/superpowers/specs/2026-12-01-finanze-android-design.md`.
- Nessuna bozza AI salvata senza conferma esplicita.
- Da progettare nella UI: blocco per inattività in primo piano, avviso di token revocato visibile ovunque, icona dell'app.
- Lingua dell'interfaccia: italiano; importi in euro con formato italiano (1,20 €).

## Brand Commitments

- Nome: **Moneta** (prima "Finanze").
- Richiesta esplicita dell'utente: visivamente accattivante, con animazioni belle e soddisfacenti.
- Direzione scelta dall'utente (2026-12-01): tema scuro "Notte e lime", colore primario viola, secondario lime.

## Evidence on Hand

Dati reali sul server personale (conti Cash, PostePay, PayPal; ricorrenze Claude Pro, Kena Mobile). Nessun logo o icona esistente.

## Product Principles

1. Frequenza inversa alla complessità: il caso più comune costa un tap.
2. Default intelligenti al posto dei campi: data e ora di adesso, conto abituale, negozio e categoria suggeriti.
3. Ogni salvataggio dà un riscontro chiaro e soddisfacente, ed è annullabile subito.
4. Offline è lo stato normale, non un errore.
5. I dati finanziari non si vedono senza sblocco.

# Moneta — dopo la fase 3b.1 (bozza con AI)

Documento di passaggio. Scritto il 2026-12-05, alla chiusura della fase 3b.1. Struttura come `2026-12-04-moneta-dopo-fase3a.md`.

## 1. Stato

- Branch `feat/moneta-fase3b1`: Task 1–12 completi. **Non unito in `main`**, nessuna versione rilasciata (le voci sono sotto "Non rilasciato" nel changelog).
- Restano: la **prova sul Realme GT 2** (§3) e la **revisione finale** con i minori rimandati (§5).
- Piano: `docs/superpowers/plans/2026-12-05-moneta-fase3b1-bozza-ai.md`; design:
  `docs/superpowers/specs/2026-12-05-moneta-fase3b1-bozza-ai-design.md` (§8.5 il PC di casa, §10 i criteri).
- Registro delle decisioni e dei minori: `.superpowers/sdd/2026-12-05-moneta-fase3b1-bozza-ai/progress.md`.
- Versioni: la fase 3 finisce con la **0.4.0** dopo la 3b.2; fino ad allora le uscite sono PATCH (0.3.x).

## 2. Cosa fa la 3b.1

- Bozza da foto dello scontrino, frase scritta o dettata: attesa con scansione, anello e diario; riepilogo con righe, ruoli, barra divisa e chip; Modifica; Conferma o Annulla. Nulla si registra prima di Conferma.
- Calcolo dei ruoli e dei centesimi nel codice (`planReceipt`), mai nel modello. Scontrini divisi: spesa tua più trasferimenti verso i conti delle persone (categoria "Credito", creati alla prima volta, fuori dal patrimonio).
- Motori dietro un'interfaccia sola: **PC di casa**, il principale: Ollama dietro il reverse proxy https, con header di accesso cifrato. **Telefono**: ML Kit più un modello LiteRT-LM scaricato o importato dall'utente, sulla GPU, con ripiego sul processore e poi sull'analizzatore a regole. **Gemini**: facoltativo, con avviso alla prima volta.
- Coda delle bozze: se il PC non risponde la bozza resta in attesa con foto e frase e si riprova solo con l'app aperta e sbloccata ("Riprova ora", "Analizza sul telefono").
- Foto dello scontrino compressa, cifrata, caricata con la sessione della 3a e collegata alla spesa principale; senza rete o sessione aspetta.
- Database 6: bozze, gruppi di scontrino, righe. Persone in Conti con il saldo. Impostazioni → Modello AI (motore, download del modello, "Prova collegamento", chiave Gemini).

## 3. Prova sul telefono (criteri §10 della spec)

Da fare sul Realme GT 2 con la build di sviluppo, poi una riga nella tabella del README. Serve il PC di casa configurato come nel README.

1. Scontrino reale diviso con la frase sui ruoli: riepilogo, Conferma; sul server la spesa giusta, il trasferimento verso la persona, la foto collegata, la descrizione con le righe; saldo della persona nella web UI come atteso.
2. "Il mio caffè l'ha pagato Nicola": spesa con conto di origine Nicola, il saldo di Nicola scende.
3. "Pizza con Nicola 30 €, ho pagato io, metà a testa": spesa da 15,00 € e trasferimento verso Nicola da 15,00 €.
4. Scontrino con "il vino l'abbiamo diviso io e Nicola": la riga appare "Divisa · Nicola", la barra la spezza, la quota di Nicola va nel trasferimento.
5. Attesa: scansione, anello e diario; righe e chip arrivano uno alla volta. Con "Animazioni ridotte" restano solo dissolvenze.
6. Barra divisa: parti giuste e, al tocco, le righe asciutte. Un chip si cambia al volo e il riepilogo si ricalcola; Modifica corregge il resto.
7. Conferma in modalità aereo: tutto in coda; a casa la sincronizzazione invia senza doppioni.
8. Bloccare l'app durante l'attesa e sbloccarla: la bozza è ancora lì.
9. PC di casa raggiungibile: "Prova collegamento" dice modello presente e foto lette; la bozza arriva dal PC.
10. PC di casa spento: la bozza resta in attesa e compare il conteggio in Inserisci; riacceso, si analizza da sola (o con "Riprova ora"). "Analizza sul telefono" funziona.
11. Gemini spento: nessuna richiesta verso Google. Gemini acceso: l'avviso compare la prima volta.
12. Senza modello sul telefono: si ottiene comunque una bozza parziale.
13. Dopo il primo scontrino diviso il patrimonio in Conti non cambia per via delle persone.
14. Nessuna chiave, foto o frase nei log o in file non cifrati.

## 4. Limiti noti e scelta del modello aperta

- Motore principale: il PC di casa con Ollama. gemma-3n E2B è stato scartato.
- Il modello scelto per il telefono non è deciso. gemma3-1b è l'unico provato finora e la sua qualità sugli scontrini veri non è misurata. Le soglie di §8.2 sono frase in 15 s, scontrino in 90 s, 8 casi su 10: non sono verificate. La scelta finale del modello e dei parametri dipende dalla prova sul GT 2.
- Il caricamento della foto usa la sessione: senza login la foto resta in attesa.
- Le bozze in attesa del PC non si riprovano con l'app chiusa o bloccata.

## 5. Minori rinviati (per la revisione finale)

L'elenco è nel registro `.superpowers/sdd/2026-12-05-moneta-fase3b1-bozza-ai/progress.md` (righe "minor (deferred)"). Si trattano nella revisione finale, insieme a quelli ancora aperti della 3a (`2026-12-04-moneta-dopo-fase3a.md` §5).

## 6. Test instabili noti

`TransactionsViewModelTest.erroreHaIlMotivo`; dalla 3a anche `AmountViewModelTest.figliaDiPrincipaleNascostaNonSiSceglie` e `categorieDelTipoGiusto`.

## 7. Prossimo: fase 3b.2 Debiti

Gestione dei debiti con le persone: saldi, storico, chiusura dei conti. Si parte con il brainstorming, poi spec e piano. Prima si chiude la 3b.1: prova sul telefono, revisione finale, merge in `main` con `--no-ff`, release.

Idee future ancora aperte: analitica per luogo, singoli item, gruppi di tag "Tipo" e "Occasione", icone dei conti, storico dei prezzi dalle righe, passaggio a "solo sessione".

## 8. Vincoli e abitudini

Italiano, Conventional Commits con `Co-Authored-By`, changelog e versioni come da `CLAUDE.md`, niente merge né push senza richiesta, `./gradlew :ezb-api:test :app:testDebugUnitTest` e `:app:assembleDebug` (JDK 17), installazione sul Realme GT 2 via debug wireless (README). Non toccare `scripts/UpdateAppWirelessDebug.ps1` (non tracciato). Nessun segreto, dominio o token nei documenti.

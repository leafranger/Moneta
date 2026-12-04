# Moneta — dopo la fase 2b.2 (modifiche, cancellazioni e conflitti)

Documento di passaggio. Scritto il 2026-12-04, alla chiusura della fase 2b.2 sul branch `feat/moneta-fase2b2`. Struttura come `2026-12-02-moneta-fase2b2-avvio.md`.

## 1. Stato

- Branch `feat/moneta-fase2b2`: completo, provato sul Realme GT 2 (README, tabella delle prove). **Non unito in `main`, non pubblicato**: chiedere all'utente come chiuderlo.
- Piano: `docs/superpowers/plans/2026-12-03-moneta-fase2b2-modifiche.md` (Task 1–12, più Task 13 in appendice); design: `docs/superpowers/specs/2026-12-03-moneta-fase2b2-modifiche-design.md` (§3 con i fatti confermati).
- Ledger delle decisioni: `.superpowers/sdd/2026-12-03-moneta-fase2b2-modifiche/progress.md`.

## 2. Cosa fa la 2b.2

- Database versione 4 (migrazione 3 → 4 con download completo forzato), impronta del contenuto (`contentHash`/`baseHash`).
- `LocalWriter`: modificare, eliminare e tornare indietro (`revertChange`) anche le transazioni sincronizzate.
- `PushSync`: `modify` e `delete` con lettura prima dell'invio; `modify` senza cambiamenti = successo; mai "esito sconosciuto" né `needs_review` (3 errori temporanei → `failed`).
- `PullSync`: conflitti (modificata sul telefono e sul server, cancellata sul server con modifica in coda); le righe assenti dalla finestra si rileggono con `transaction(remoteId)`.
- Interfaccia: Movimenti con dettaglio, modulo unico di modifica, pagina del conflitto ("Tieni questa"), avvisi, Impostazioni › Sincronizzazione.
- Foto come segnaposto; icone dal font Line Awesome come la web UI (Task 13).

## 3. Limiti noti

- Le correzioni di saldo (tipo 1) non si modificano dal telefono, solo si eliminano.
- Foto e icone personalizzate: il server accetta solo un token non API su `/pictures` e `/icons`. Nessuna miniatura; le icone personalizzate appaiono come "shapes".
- Icone dei conti non mostrate (servirebbe una migrazione); tile rapide ancora per nome.
- ezBookkeeping non ha versioni né date di modifica: il rischio di sovrascrittura si riduce, non si azzera.
- Una transazione oltre 60 giorni, rimessa a posto con `revertChange`, si aggiorna solo al download completo (entro 24 h).

## 4. Test instabili noti

`AmountViewModelTest.figliaDiPrincipaleNascostaNonSiSceglie`, `categorieDelTipoGiusto` e `TransactionsViewModelTest.erroreHaIlMotivo`: falliscono a intermittenza; rilanciarli da soli.

## 5. Minori rinviati ancora aperti

Dalla revisione finale ("Can wait"):
- `formatTime` inutilizzato; `FinanzeDatabase` importa `PullSync` per una costante.
- "Annulla l'eliminazione" su un'eliminazione in coda è irraggiungibile (la riga è nascosta).

Dal Task 11:
- Import (`assertFailsWith`) e `baseUrl`/`HttpUrl` forse inutilizzati; ordine degli import in `AmountViewModel`.

Dal Task 13:
- Script `genera-icone-ezb.sh` non atomico; `icon.ts` scaricato senza checksum; `getValue` all'avvio; `assertTrue(!…)`; `EzbIcons.account()` senza chiamanti.

Dai task precedenti (ancora non toccati):
- `PushSync` ~500 righe e `AmountViewModel` ~800; `link()` dell'add usa `dto.baseHash()` della risposta; `conflict()` conserva `ambiguousSince`/`transientFailures`.
- Pull: metadati foto/`editable` non aggiornati su righe synced con impronta uguale; `markConflict` non aggiorna `outbox.updatedAt`; test mancanti (DELETE in conflitto sparita, DELETE locale con server cambiato).
- Interfaccia: data assoluta nel dettaglio invece di "Ieri, 20:14"; riga dei dettagli del conflitto tutta gialla; pagina conflitto vuota su riga non in conflitto; Back dal conflitto aperto da Impostazioni; chip dei tag senza effetto; scelta del fuso parte da −12:00; duplicazione selettori tra `EditScreen` e `AmountScreen`.
- Negozio `local:` orfano dopo modify/`revertChange`; `observeRecent` inutilizzato; `lastError` non azzerato al requeue.
- Minori della 2b.1 (vedi `2026-12-02-moneta-fase2b2-avvio.md` §6).

## 6. Idee future dell'utente

- Analitica per luogo.
- Tracciamento dei singoli item (es. "Monster", "Pizza").
- Gruppi di tag "Tipo" e "Occasione" come sezioni del modulo.
- Icone dei conti.
- Foto e icone personalizzate, se si trova un modo elegante di avere un token (studio di ezBookkeeping in corso: accesso della PWA mobile e token per `/pictures` e `/icons`).

## 7. Vincoli e abitudini

Italiano, Conventional Commits con `Co-Authored-By`, niente merge né push senza richiesta, `./gradlew :ezb-api:test :app:testDebugUnitTest` e `:app:assembleDebug` (JDK 17), `ViewModelTestSupport.kt` per i test dei ViewModel, `grep` al posto di `rg`, installazione sul Realme GT 2 via debug wireless (README). Non toccare `UpdateAppWirelessDebug.ps1` (non tracciato).

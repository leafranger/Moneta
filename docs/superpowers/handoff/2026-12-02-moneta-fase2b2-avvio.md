# Moneta — avvio della fase 2b.2 (modifiche e conflitti)

Documento di passaggio per la prossima sessione. Scritto il 2026-12-02, alla fine della fase 2b.1 (invio delle spese e dei negozi nuovi al server). Struttura come `2026-12-02-moneta-fase2b-avvio.md`.

## 1. Cosa fare nella prossima sessione

**Fase 2b.2: modificare le transazioni già sincronizzate e gestire i conflitti.** Oggi il dettaglio in Movimenti è di sola lettura per le spese `synced`.

Ambito:

1. **Modifica di transazioni sincronizzate** dal dettaglio in Movimenti, con invio di `modifyTransaction`.
2. **Conflitti con `baseHash`** (design generale §8 regola 4) e la loro interfaccia: confronto affiancato con "tieni questa" (spec UI §8), striscia di avviso con "Vedi" (spec UI §7), sezione Sincronizzazione in Impostazioni con errori e conflitti.
3. **Correzione di una spesa rifiutata** (`failed`) con la stessa schermata di modifica, invece del solo Riprova/Elimina.
4. **Cancellazioni dal telefono** di transazioni già sincronizzate (`deleteTransaction`, con le stesse garanzie della coda).

Fatto quando valgono i criteri di accettazione della sync (design generale §13) ancora scoperti, in particolare: una transazione modificata sia sul telefono sia nella web UI produce un conflitto visibile.

### Cosa ha consegnato la 2b.1 (branch `feat/moneta-fase2b`)

Piano: `docs/superpowers/plans/2026-12-02-moneta-fase2b1-invio.md`; design: `docs/superpowers/specs/2026-12-02-moneta-fase2b1-invio-design.md`.

- Database versione 3: tabella `outbox` (migrazione 2→3, con test).
- `LocalWriter` salva la spesa e la riga di coda nella stessa transazione.
- `PushSync`: negozi prima delle spese, `clientSessionId` per l'esito ambiguo (ritentativo entro 240 s, poi ricerca sul server ±60 s), `needs_review` dopo 3 esiti sconosciuti non di rete, `failed` sui rifiuti veri, token invalido ferma tutto e lascia la coda intatta.
- Attesa di "Annulla": una spesa appena salvata non parte finché la conferma è aperta (design §6.4).
- Il pull collega le copie scaricate delle spese ancora in coda; `SyncRunner` esegue invio e poi download; `SyncWorker` (6 ore, Wi-Fi) sostituisce `PullWorker`.
- Interfaccia: "+ Aggiungi «Nome»" nel selettore negozi; stati "in coda", "errore", "da controllare" in Movimenti; dettaglio con Riprova, Invia comunque ed Elimina.

## 2. Da decidere con l'utente all'inizio

- **Branch:** `feat/moneta-fase2b` (e prima `design/ui-moneta`) **non è unito** in `main`. Chiedere se unirlo prima di aprire il branch della 2b.2. Non fare merge senza richiesta esplicita.
- **Conti persona (debiti/crediti)**: convenzione ancora aperta (spec UI §12); serve solo se la 2b.2 tocca i trasferimenti verso persone.
- Esito del controllo di `duplicate_submissions_interval` sul homelab (`docs/homelab-prerequisiti.md` §2), se non ancora noto: se vale 0, `AMBIGUITY_WINDOW` va portato a 0.

## 3. Documenti da leggere, in ordine

1. `PRODUCT.md`.
2. `docs/superpowers/specs/2026-12-01-finanze-android-design.md`: §7 dati, **§8 sincronizzazione**, §13 criteri.
3. `docs/superpowers/specs/2026-12-02-moneta-fase2b1-invio-design.md`: com'è fatto l'invio.
4. `docs/superpowers/specs/2026-12-01-moneta-ui-design.md` (§14 e §15 prevalgono): §7 striscia avvisi, §8 Movimenti.
5. `docs/homelab-prerequisiti.md` e `README.md`.

## 4. Dove sta il codice ora

Tutto in `app/src/main/kotlin/it/finanze/app/`:

- `sync/PushSync.kt`: svuota la coda; esiti e ritentativi.
- `sync/SyncRunner.kt`: invio poi download dentro `SyncJobs`; `sync/SyncWorker.kt`: lavoro periodico.
- `sync/Matching.kt`: confronto spesa locale / spesa sul server (usato per l'esito ambiguo e per il pull).
- `data/local/`: `OutboxEntity`, `OutboxDao`, `LocalWriter` (punto in cui si accodano le operazioni; la 2b.2 aggiungerà `modify_transaction` e `delete_transaction`).
- `ezb-api`: `EzbClient` ha già `modifyTransaction` e `deleteTransaction`.

## 5. Vincoli e abitudini

Gli stessi di `2026-12-02-moneta-fase2b-avvio.md` §4: italiano, Conventional Commits con `Co-Authored-By`, niente merge né push, `./gradlew :ezb-api:test :app:testDebugUnitTest` e `:app:assembleDebug` (JDK 17), `ViewModelTestSupport.kt` per i test dei ViewModel, `grep` al posto di `rg`, installazione sul Realme GT 2 via debug wireless (README).

## 6. Minori rinviati dalla 2b.1

- Test instabili: `AmountViewModelTest.figliaDiPrincipaleNascostaNonSiSceglie` e `categorieDelTipoGiusto` falliscono a intermittenza (codice non toccato).
- `PushSync`: nessun test che la riga sia `processing` durante la chiamata; spesa letta prima della rete in `link` (sicuro oggi); un tag `local:` senza riga di coda fa attendere in silenzio (e salta la spesa per sempre, stato non prodotto oggi); la cascata `fail` del tag sovrascrive `LAST_PUSH_ERROR` col messaggio della spesa; un `fail` in un altro gruppo con DB chiuso può lasciare stato misto.
- Pull / matching: `sameExpense` ha 14 parametri posizionali; `data` importa `sync.matches`; `collegaLaSpesaInCoda` non verifica `baseHash`.
- `SyncRunner`: `syncState` non torna a `Idle` dopo `saveToken`/`resetAll` (avviso vecchio per un attimo); `tryToken` fuori dal lucchetto (solo download); un errore dell'invio è nascosto da un pull `Done` (nessun test); nessun test che `schedule` cancelli `finanze_pull`.
- UI errori: nessun testo di riserva se `failed` senza `lastError`; nessun test di Elimina su `needs_review`.
- Ancora aperti dalla 2a: vedi `2026-12-02-moneta-fase2b-avvio.md` §5.

## 7. Riscontri dell'utente da ricordare

Gli stessi di `2026-12-02-moneta-fase2b-avvio.md` §6: semplicità inversa alla frequenza, colori per tipo, "Cosa" nella descrizione, prove sul telefono vero.

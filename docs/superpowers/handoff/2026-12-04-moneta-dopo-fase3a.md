# Moneta — dopo la fase 3a (sessione, foto e icone personalizzate)

Documento di passaggio. Scritto il 2026-12-04, alla chiusura della fase 3a. Struttura come `2026-12-03-moneta-dopo-fase2b2.md`.

## 1. Stato

- Branch `feat/moneta-fase3a`: Task 1–8 completi e già pubblicati nella release **0.3.0** (uscita da `feat/aggiornamenti`, che parte
  da questo branch; il 2026-12-04 `feat/moneta-fase3a` è stato portato avanti fino a `feat/aggiornamenti`, senza merge). **Non unito in `main`.**
- Task 9 (questo documento) fatto. Restano: la **prova sul Realme GT 2** (§3) e la **revisione finale** con i minori rimandati (§5).
- Piano: `docs/superpowers/plans/2026-12-04-moneta-fase3a-sessione-immagini.md`; design:
  `docs/superpowers/specs/2026-12-04-moneta-fase3a-sessione-immagini-design.md` (§3 con i fatti confermati).
- Registro delle decisioni: `.superpowers/sdd/2026-12-04-moneta-fase3a-sessione-immagini/progress.md`.
- Versioni: la fase 3 finisce con la **0.4.0** (dopo la 3b); fino ad allora le uscite sono PATCH (0.3.x).

## 2. Cosa fa la 3a

- `ezb-api`: `EzbAuth` (login, 2FA, codice di recupero), `EzbSessionClient` (rinnovo, revoca, uscita, icone personalizzate,
  transazione con foto, download), `SignedUrls` (percorso e token dagli URL firmati), `EzbClient.profile()`.
- `SessionManager`: sessione cifrata in `SecretStore` accanto al token API, rinnovo con revoca del vecchio, scadenza a 30 giorni,
  `markExpired` sugli errori 202001/202002/202003. Nessun errore della sessione tocca la sincronizzazione.
- Database 5: `cached_images` (indice), `categories.iconType`, profilo nei metadati.
- `ImageStore` (AES-GCM, `noBackupFilesDir/immagini`) e `ImageSync` (icone, foto nella finestra, pulizia), dopo ogni sync riuscita
  e dopo il login, fuori dal lucchetto della sincronizzazione; si ferma al blocco.
- Interfaccia: schermata di login dopo l'impronta con "Accedi senza login", ritorno al login solo a un punto sicuro
  (`ShellState.atSafePoint`), miniature vere e galleria con zoom, icone personalizzate in `CategoryIcon`, Impostazioni
  "Account web" (stato, Accedi/Esci, giorni delle foto, spazio e "Libera spazio"), intestazione del menu con drago e nome.

## 3. Prova sul telefono (criteri §9 della spec)

Da fare sul Realme GT 2 con la build di sviluppo o con la 0.3.x installata, poi una riga nella tabella del README:

1. Prima installazione (o "Cancella tutti i dati"): impronta, token API, login con 2FA, app.
2. Riapertura entro 30 giorni: il login non compare.
3. "Accedi senza login" → app; blocco e nuovo sblocco → il login ricompare.
4. Sessione revocata dalla web UI (Sessioni) mentre è aperto "+ Importo": la spesa si salva, il login compare dopo; la sync continua.
5. Dopo una sync da casa con sessione, in modalità aereo: foto degli ultimi 60 giorni e icone personalizzate visibili.
6. Limite a 30 giorni: le foto più vecchie spariscono al giro dopo.
7. "Libera spazio": spazio a 0, il giro dopo riscarica.
8. Sessione con più di un giorno: dopo l'avvio la pagina Sessioni della web UI mostra un solo token di Moneta.
9. Nome del profilo e drago nel menu laterale.

## 4. Limiti noti

- Le foto non si aggiungono né si tolgono dal telefono: arriva nella 3b con l'OCR dello scontrino.
- Fuori casa la sessione non si verifica: vale la scadenza salvata.
- Icone dei conti non mostrate; correzioni di saldo (tipo 1) non modificabili.
- Contratto `profiloConTokenApi` mai eseguito contro il server vero (`EBK_TEST_TOKEN` assente).

## 5. Minori rinviati (per la revisione finale)

Da correggere (segnati così nel registro):
- `ImageSync.Round.newToken` perde il token `.p` buono se un lookup fallisce (assegnare solo se non null).
- `fetchOne` non prende il mutex del giro: una pulizia concorrente può cancellare una foto appena aperta.
- Lo stato di `LoginViewModel` sopravvive al blocco (passo del codice con un token temporaneo morto).
- Client di download che segue i redirect (token in query verso un altro host) → `followRedirects(false)`; nessun limite di dimensione.

Altri:
- `SessionManager`: `logout()`/`login()` senza `refreshLock`; `SecretStore.write` può lanciare `IllegalStateException` fuori dai catch;
  `token()` non ricontrolla `expiresAt` con l'app aperta; ramo 200018 morto.
- `ImageSync`: retry su qualsiasi Unauthorized; `EzbSessionClient` nuovo a ogni chiamata; errori locali di `run()` non gestiti.
- Test mancanti: 401 sul rinnovo, `profile()==null`, NEEDS_UNLOCK nel login, download singolo fallito, lista icone fallita,
  icona personalizzata della figlia, `iconType` 1 con id vuoto. Test crypto instabile in teoria (1/65536).
- Galleria: gesti non provati sul telefono; `retentionDays` letto solo alle emissioni; `picturePaths` più corta di `pictureCount`.
- Import non ordinati (CategoryIcon, Impostazioni); `PROFILE_USERNAME` non azzerato al cambio di token; `ShellState` costruito in due punti.
- Minori della 2b.2 ancora aperti: `2026-12-03-moneta-dopo-fase2b2.md` §5.

## 6. Test instabili noti

`AmountViewModelTest.figliaDiPrincipaleNascostaNonSiSceglie` (fallisce anche da solo, a intermittenza), `categorieDelTipoGiusto`,
`TransactionsViewModelTest.erroreHaIlMotivo`.

## 7. Prossimo: fase 3b

AI sul telefono dal design generale §12: OCR degli scontrini, voce, testo libero (LLM), scontrini divisi, debiti; in più
l'**aggiunta delle foto** alle transazioni (con l'OCR). Si parte con il brainstorming, poi spec e piano.

Idee future ancora aperte: analitica per luogo, singoli item, gruppi di tag "Tipo" e "Occasione", icone dei conti,
passaggio a "solo sessione" (A1).

## 8. Vincoli e abitudini

Italiano, Conventional Commits con `Co-Authored-By`, changelog e versioni come da `CLAUDE.md`, niente merge né push senza
richiesta (i rami di fase in `main` con `--no-ff`), `./gradlew :ezb-api:test :app:testDebugUnitTest` e `:app:assembleDebug` (JDK 17),
installazione sul Realme GT 2 via debug wireless (README). Non toccare `UpdateAppWirelessDebug.ps1` (non tracciato).

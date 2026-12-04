# Moneta — aggiornamenti da GitHub · Design

Scritto il 2026-12-04. Da fare prima di continuare la fase 3.

## 1. Perché

Oggi ogni versione nuova arriva sul telefono via `adb` con il debug wireless (`UpdateAppWirelessDebug.ps1`). Serve accendere il debug, avere il PC vicino e stare sulla stessa rete. L'utente vuole pubblicare le versioni su GitHub (repo privata `leafranger/Moneta`) e installarle **dall'app**, con un tasto, vedendo **numero di versione** e **novità** (changelog).

## 2. Obiettivi, non-obiettivi, anti-obiettivi

**Obiettivi**
- Il codice va su GitHub (`https://github.com/leafranger/Moneta`, oggi vuota): push di tutti i rami e dei tag.
- Ogni rilascio è una **GitHub Release** `vX.Y.Z` con l'APK firmato allegato e le note prese da `CHANGELOG.md`.
- Nell'app, una voce **"Aggiornamenti"** nel menu laterale apre una pagina che contiene tutto: versione installata, "Controlla aggiornamenti", scarica e installa, e il **visualizzatore del changelog**.
- **Versionamento** guidato da un `CLAUDE.md` di progetto: a ogni aggiornamento si alza la versione e si scrive la voce del changelog. Commit con messaggi convenzionali.

**Non-obiettivi**
- Controlli in background, notifiche, aggiornamenti silenziosi. Si controlla quando si apre la pagina o si tocca il tasto.
- GitHub Actions: si compila e si pubblica dal PC.
- Canali (beta/stabile), rollback a versioni vecchie dall'app.

**Anti-obiettivi**
- Il token di GitHub o le password della chiave **mai** nella repo, nei log o negli URL (come per gli altri segreti, README §Segreti).
- Un aggiornamento che cancella i dati locali. Dopo il passaggio alla chiave nuova (§5), ogni aggiornamento si installa sopra la versione esistente.
- Installare un APK non verificato. Android stesso rifiuta un APK con una firma diversa; in più l'app controlla che l'APK scaricato abbia la dimensione dichiarata da GitHub.

## 3. Approcci considerati

- **Accesso alla repo privata.** (a) Token GitHub di sola lettura dentro l'app, **scelto dall'utente**; (b) seconda repo pubblica solo per le release: niente token, ma APK scaricabile da chiunque; (c) aggiornamenti dal server di casa: funzionano solo in casa o con Tailscale.
- **Firma.** (1) Chiave di release nuova e dedicata, **scelta dall'utente**: richiede una sola reinstallazione; (2) continuare con la chiave di debug del PC: niente reinstallazione, ma si lega a un file di quel PC e l'APK resta di debug.
- **Dove si compila.** Script locale (scelta mia: la chiave non esce dal PC, niente segreti su GitHub) oppure GitHub Actions (la chiave e il token andrebbero tra i secrets).

## 4. Come funziona

### 4.1 Token di sola lettura (decisione dell'utente)
L'utente crea un **fine-grained personal access token** limitato alla repo `leafranger/Moneta`, con il solo permesso *Contents: Read* (basta per leggere release e asset). Lo mette nella variabile d'ambiente **`MONETA_GITHUB_TOKEN`** del PC. Gradle la legge durante la compilazione e la scrive in `BuildConfig.GITHUB_TOKEN`, quindi il token sta dentro l'APK. Se la variabile manca la build riesce lo stesso: la pagina Aggiornamenti dice "Aggiornamenti non configurati in questa build" e lo script di rilascio (§4.4) si rifiuta di pubblicare.

Proprietario e repo (`leafranger`, `Moneta`) sono costanti in `BuildConfig`, non segreti.

**Scadenza del token** (scelta mia): il token sta solo nell'APK, quindi quando scade l'app non può più aggiornarsi da sola. GitHub indica la scadenza di un token fine-grained nell'header `github-authentication-token-expiration` di ogni risposta. L'app la salva e la mostra nella pagina ("Accesso a GitHub valido fino al …"); nei 30 giorni prima della scadenza mostra un avviso. Per rimediare si crea un token nuovo, si aggiorna `MONETA_GITHUB_TOKEN` e si rilascia una versione nuova *prima* della scadenza: l'app vecchia la installa con il token che ancora funziona. Se il token è già scaduto, l'APK nuovo si installa a mano, scaricandolo dalla pagina della release su GitHub o via adb, sopra l'app esistente e senza perdere dati. Nessun campo per incollare un token nell'app.

### 4.2 Versioni
- `versionCode` (intero, +1 a ogni rilascio) e `versionName` (semver `MAJOR.MINOR.PATCH`) restano in `app/build.gradle.kts`: sono la sola fonte di verità.
- **Primo rilascio: `0.3.0`, versionCode 2**, pubblicato appena il sistema è pronto, dal ramo di lavoro. La fase 3 non è finita: alla fine della fase 3 (3a + 3b), unita a `main`, esce la **`0.4.0`** (decisione dell'utente). La `1.0.0` è più avanti.
- Semver, finché si è sotto la 1.0: MINOR a ogni fase completata (0.4.0 = fine fase 3), PATCH per tutto ciò che si rilascia durante una fase (funzioni parziali e correzioni: 0.3.1, 0.3.2, …). La 1.0.0 la decide l'utente.
- `CHANGELOG.md` nella radice, nel formato *Keep a Changelog* in italiano:
  ```
  ## [1.0.0] - 2026-12-04
  ### Novità
  - …
  ### Correzioni
  - …
  ```
  Le voci sono scritte per chi usa l'app, non per lo sviluppatore. Una sezione `## [Non rilasciato]` raccoglie le voci finché non si rilascia.
- **`CLAUDE.md` di progetto** con le regole: (1) a ogni aggiornamento rilasciabile alza `versionCode` di 1 e `versionName` secondo semver, e sposta le voci da "Non rilasciato" a una sezione con versione e data; (2) commit convenzionali `<tipo>[ambito facoltativo]: <descrizione>` con corpo e piè di pagina facoltativi e la descrizione in italiano, come nella storia attuale (`feat(foto): …`, `fix(sessione): …`); (3) come si rilascia (§4.4); (4) i segreti non entrano mai nella repo.

### 4.3 Firma e varianti
- **Chiave di release** creata una volta con `keytool` in `%USERPROFILE%\.moneta\moneta-release.jks`, fuori dalla repo. Le password stanno nelle variabili d'ambiente `MONETA_KEYSTORE_PASSWORD` e `MONETA_KEY_PASSWORD`; il percorso sta in `MONETA_KEYSTORE_PATH` (predefinito quello sopra) e l'alias è `moneta`. L'utente deve farne una copia di sicurezza: se la perde, non può più aggiornare senza reinstallare. Il `CLAUDE.md` lo ricorda.
- `release` è firmata con quella chiave, senza minificazione (scelta mia: R8 con Room, SQLCipher e kotlinx.serialization richiede regole da mantenere, e l'APK piccolo non serve).
- `debug` ottiene `applicationIdSuffix = ".debug"` ed etichetta "Moneta Debug" (scelta mia): così la build di sviluppo via adb convive sul telefono con quella installata dalle release e non va in conflitto di firma. Ha dati, PIN e token propri. Nella build debug la pagina Aggiornamenti mostra il changelog, ma non ha "Scarica e installa": installerebbe l'app di release accanto, invece di aggiornare quella di debug.

### 4.4 Rilascio dal PC — `scripts/rilascia.ps1`
1. Controlla che il ramo sia pulito, che `MONETA_GITHUB_TOKEN` e le variabili della chiave ci siano, che `versionName` non abbia già un tag e che `CHANGELOG.md` abbia la sezione `## [versionName]`.
2. `./gradlew :ezb-api:test :app:testDebugUnitTest :app:assembleRelease`.
3. Tag `vX.Y.Z`, push del ramo e del tag.
4. Crea la release via API REST di GitHub: titolo `Moneta X.Y.Z`, corpo uguale alla sezione del changelog, asset `moneta-X.Y.Z.apk`. **Per scrivere** non basta il token di sola lettura: lo script usa le credenziali che git ha già su questo PC (Git Credential Manager, `git credential fill`), senza mai stamparle. In alternativa legge `MONETA_GITHUB_PUBLISH_TOKEN`.

**Da quale ramo**: le release di fine fase (MINOR) escono da `main`; le PATCH durante una fase possono uscire dal ramo della fase. Regola che lo rende sicuro: i rami di fase si uniscono a `main` con un merge, **mai con rebase o squash**, così i tag restano nella storia di `main`. Lo script mostra il ramo e chiede conferma se non è `main`.

### 4.5 Nell'app
**Menu laterale**: voce nuova "Aggiornamenti" in `DrawerMenu`, con un pallino quando l'ultimo controllo ha trovato una versione più nuova. Apre una pagina sopra le schede (`Overlay.Updates`), come Impostazioni.

**Pagina Aggiornamenti**, schizzo:
```
←  Aggiornamenti
┌─────────────────────────────────┐
│ Moneta 1.0.0 (installata)       │
│ Disponibile: 1.1.0              │
│ [ Scarica e installa · 8,2 MB ] │   ← con barra di avanzamento
│ Ultimo controllo: oggi 09:12    │
└─────────────────────────────────┘
Novità
  1.1.0 · 10 dic 2026      NUOVA
   Novità
   • …
  1.0.0 · 4 dic 2026   INSTALLATA
   • …
```
- All'apertura controlla in automatico; c'è anche un tasto "Controlla" (ricarica).
- Stati: controllo in corso · aggiornata · disponibile · download (percentuale) · pronta da installare · errore (offline, token non valido o scaduto (401/403/404), download interrotto), ognuno con un messaggio in italiano.
- **Visualizzatore del changelog** (componente `ChangelogView`): l'elenco delle release da GitHub, dalla più nuova, con versione, data e note. Le note sono un markdown semplice: titoli `###`, elenchi `-`/`*` e **grassetto**; il resto come testo. Le versioni più nuove di quella installata sono evidenziate. L'ultima risposta viene salvata nelle preferenze, così il changelog si vede anche offline.

**Rete**: OkHttp (già nel progetto). `GET https://api.github.com/repos/leafranger/Moneta/releases` con `Authorization: Bearer <token>`, `X-GitHub-Api-Version`. La versione di una release si legge dal tag `vX.Y.Z`; è "più nuova" se ha un semver maggiore del `versionName` installato. Release in bozza o pre-release ignorate. Asset: il primo `.apk`, scaricato da `/releases/assets/{id}` con `Accept: application/octet-stream`. GitHub risponde con un redirect a un URL firmato su un altro host, e OkHttp toglie da solo l'header `Authorization` quando cambia host. Il file va nella cache dell'app e si cancella dopo l'installazione o al controllo successivo.

**Installazione**: `PackageInstaller` (sessione), permesso `REQUEST_INSTALL_PACKAGES`. La prima volta Android chiede di permettere a Moneta di "installare app sconosciute". La pagina spiega il passaggio e apre l'impostazione giusta. Poi Android mostra la conferma e chiude l'app. Android non la riapre da solo: l'utente la riapre e la trova aggiornata, e si sblocca come sempre. Prima di installare, la pagina avvisa: "Moneta si chiuderà: riaprila dopo l'installazione". Se il download si interrompe o l'installazione fallisce, l'app installata resta com'è.

### 4.6 Push iniziale
Prima del primo push si controlla che nella storia non ci siano segreti (`.env`, `local.properties`, token): oggi sono esclusi dal `.gitignore`, ma va verificato su tutti i commit. Poi `git remote add origin` e push di tutti i rami. Il lavoro va su un ramo `feat/aggiornamenti` partito da `feat/moneta-fase3a`, che poi si unisce di nuovo in `feat/moneta-fase3a` (scelta mia: la 0.3.0 deve contenere l'app attuale, e la 3a continua da lì).

### 4.7 Passaggio una tantum alla chiave nuova
L'app installata oggi è firmata con la chiave di debug, quindi la prima versione di release va installata dopo una disinstallazione, che cancella i dati locali. Procedura nel README: (1) aprire Moneta e verificare che la coda delle spese da inviare sia vuota (Impostazioni → Sincronizzazione); (2) disinstallare; (3) installare `moneta-0.3.0.apk` (scaricato dalla release o via adb); (4) rifare il login, il PIN e l'impronta; l'app riscarica i dati dal server. Da lì gli aggiornamenti arrivano dall'app.

## 5. Lasciato a chi costruisce
- Struttura delle classi (es. `update/UpdateRepository`, `UpdateViewModel`, `ApkInstaller`) e dei test: parsing di release e semver, parsing del markdown, stati del ViewModel con MockWebServer.
- Grafica della pagina, coerente con Impostazioni.
- Dettagli dello script PowerShell.

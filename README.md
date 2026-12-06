# Finanze (Moneta)

App Android personale che usa ezBookkeeping 2.2.0 (homelab) come archivio ufficiale dei dati.
Design: `docs/superpowers/specs/2026-12-01-finanze-android-design.md` (generale) e
`docs/superpowers/specs/2026-12-01-moneta-ui-design.md` (interfaccia).
Dopo la fase 3a: `docs/superpowers/handoff/2026-12-04-moneta-dopo-fase3a.md`.
Dopo la fase 3b.1 (bozza con AI): `docs/superpowers/handoff/2026-12-05-moneta-dopo-fase3b1.md`.
Dopo la fase 3b.2 (Debiti): `docs/superpowers/handoff/2026-12-06-moneta-dopo-fase3b2.md`.

## Moduli

- `ezb-api`: adapter HTTP verso ezBookkeeping 2.2.0, Kotlin puro (test sul laptop).
- `app`: app Android (Compose). Database locale cifrato (Room + SQLCipher), token e chiave nel Keystore,
  sblocco con impronta o PIN, consultazione offline, invio delle spese salvate e dei negozi nuovi al server di casa, e download.
  Dalla fase 3b.2 la scheda Debiti: le persone con il saldo (negativo = ti deve), la loro pagina con Debito, Credito e Segna debito, tutto offline con coda; le persone non fanno parte del patrimonio dei Conti.
  Dalla fase 3a anche una sessione dell'account web (login, 2FA) per scaricare foto e icone personalizzate, cifrate sul telefono.

## Build e test

Serve JDK 17 (quello installato di default; va bene anche il JDK di Android Studio).
`local.properties` (non versionato) deve contenere `sdk.dir` dell'Android SDK.

    ./gradlew :ezb-api:test :app:testDebugUnitTest
    ./gradlew :app:connectedDebugAndroidTest     # con emulatore o telefono collegato
    ./gradlew :app:assembleDebug                 # APK in app/build/outputs/apk/debug/

I test di contratto contro il server vero sono facoltativi e leggono il token solo da variabili d'ambiente:

    $env:EBK_TEST_TARGET='lan'; $env:EBK_TEST_TOKEN='<token>'; ./gradlew :ezb-api:contractTest

## Installare sul telefono (Realme GT 2, debug wireless)

Su Realme UI il debug wireless funziona solo se è attivo anche **Debug USB**, e l'accoppiamento va
fatto dopo averlo acceso (altrimenti la porta mostrata risulta chiusa).

1. Opzioni sviluppatore: attivare **Debug USB**, poi **Debug wireless**.
2. Prima volta: "Associa dispositivo con codice" e `adb pair <ip>:<porta> <codice>`.
3. Dopo: il telefono si annuncia da solo; `adb devices` lo mostra come `adb-…._adb-tls-connect._tcp`.
4. `adb -s <nome> install -r app/build/outputs/apk/debug/app-debug.apk` (si installa come "Moneta Debug", vedi sotto)

Ogni dispositivo usa il **proprio** token API (Settings > Security): se lo perdi, revochi solo quello.
La schermata Stato mostra l'impronta del token in uso (lunghezza e hash parziale) per confrontarli
senza mostrarli.

## Aggiornamenti e rilasci

Moneta si aggiorna da sola dalle [release](https://github.com/leafranger/Moneta/releases) della repo privata: menu laterale →
**Aggiornamenti** (versione installata, controllo, download e installazione, changelog). Versioni e note: `CHANGELOG.md`;
regole di versione, commit e segreti: `CLAUDE.md`.

La build installata via adb (`assembleDebug`) è un'app separata, **Moneta Debug** (`it.finanze.app.debug`), con dati, PIN e
token propri: convive con l'app delle release e non installa aggiornamenti.

### Rilasciare

Una volta sola:

1. Token GitHub *fine-grained* limitato a `leafranger/Moneta`, permesso **Contents: Read-only**, scadenza la più lunga
   possibile → variabile d'ambiente utente `MONETA_GITHUB_TOKEN`.
2. Chiave di firma (tieni una copia di sicurezza del file e delle password):

       keytool -genkeypair -v -keystore $env:USERPROFILE\.moneta\moneta-release.jks -alias moneta -keyalg RSA -keysize 4096 -validity 36500

   poi `MONETA_KEYSTORE_PASSWORD` e `MONETA_KEY_PASSWORD` come variabili d'ambiente utente.

A ogni rilascio: versione e changelog come da `CLAUDE.md`, commit, poi

    powershell -ExecutionPolicy Bypass -File scripts/rilascia.ps1 -Prova   # test, APK firmato, note
    powershell -ExecutionPolicy Bypass -File scripts/rilascia.ps1          # tag, push e release su GitHub

Per pubblicare lo script usa le credenziali di git di questo PC (o `MONETA_GITHUB_PUBLISH_TOKEN`).

### Passaggio alla chiave di release (una volta sola)

L'app installata via adb prima della 0.3.0 è firmata con la chiave di debug: Android non la aggiorna con un APK firmato
dalla chiave di release.

1. Apri Moneta e controlla in Impostazioni → Sincronizzazione che non ci siano spese in coda.
2. Disinstalla Moneta (si cancellano i dati locali; quelli sul server restano).
3. Installa `moneta-0.3.0.apk` dalla release su GitHub (o `adb install`).
4. Rifai token, PIN, impronta e login: l'app riscarica i dati.

Il token di lettura scade: la pagina Aggiornamenti mostra la data e avvisa 30 giorni prima. Prima della scadenza crea un
token nuovo, aggiorna `MONETA_GITHUB_TOKEN` e rilascia una versione: l'app la installa con il token vecchio ancora valido.
Se è già scaduto, scarica l'APK dalla pagina della release e installalo sopra l'app (i dati restano).

## Sincronizzazione

L'app invia al server le spese salvate sul telefono e i negozi nuovi (coda locale, una sola volta per spesa), poi scarica le novità.
Parte all'apertura, dopo ogni salvataggio (a "Annulla" chiuso), con "Sincronizza ora" e ogni 6 ore su Wi-Fi.
**Prerequisito sul server:** l'anti-duplicato di ezBookkeeping deve essere attivo (`duplicate_submissions_interval`, vedi `docs/homelab-prerequisiti.md` §2).
Dalla fase 2b.2 si possono modificare ed eliminare dal telefono anche le transazioni già sincronizzate, con i conflitti risolti a mano (le correzioni di saldo si possono solo eliminare).

## Account web (sessione)

Il token API serve a sincronizzazione e download. Foto e icone personalizzate invece ezBookkeeping le dà solo a una **sessione**
(login con nome utente e password, più il codice 2FA). Moneta chiede il login dopo l'impronta, se la sessione manca o è scaduta
("Accedi senza login" vale fino al prossimo blocco), salva solo il token di sessione cifrato, lo rinnova e revoca quello vecchio.
Senza sessione l'app fa tutto il resto: le foto mai scaricate restano un segnaposto.
Le foto delle transazioni degli ultimi N giorni (Impostazioni → Account web, predefinito 60) e le icone personalizzate si
scaricano a casa e restano visibili offline; "Libera spazio" le cancella.

## Modello AI (bozza da foto, frase e voce)

Moneta prepara la bozza di una spesa da una foto dello scontrino, da una frase scritta o dettata. Nulla si registra finché non premi "Conferma". Il motore si sceglie in Impostazioni → Modello AI.

- **PC di casa**, il motore principale: Ollama sul PC di casa. Legge meglio e non pesa sul telefono.
- **Telefono**: lettura dello scontrino con ML Kit e un modello LiteRT-LM che scarichi o importi tu, sulla GPU; se il modello manca o non risponde, un analizzatore a regole prepara una bozza parziale. Il modello si scarica solo con il Wi-Fi o si importa da un file.
- **Gemini**, facoltativo e di prova: serve una tua chiave. Con Gemini spento non esce nulla verso Google.

### PC di casa con Ollama

1. Sul PC di casa installa Ollama e scarica un modello. Senza il modello che legge le foto, Moneta legge lo scontrino sul telefono con ML Kit e manda al PC le righe di testo; con un modello che le legge, manda la foto stessa.
2. Esponi Ollama dietro lo stesso reverse proxy https di ezBookkeeping, con un controllo su un header segreto. Esempio per nginx, con nome e valore segnaposto:

       client_max_body_size 20m;
       location /ollama/ {
           if ($http_x_moneta_accesso != "VALORE-SEGRETO") { return 403; }
           proxy_pass http://127.0.0.1:11434/;
           proxy_read_timeout 300s;
       }

   Con Caddy:

       handle_path /ollama/* {
           @senza_header not header X-Moneta-Accesso "VALORE-SEGRETO"
           respond @senza_header 403
           reverse_proxy 127.0.0.1:11434
       }

3. In Moneta: Impostazioni → Modello AI → PC di casa. Scrivi l'indirizzo https (per esempio `https://il-tuo-dominio/ollama`), il nome del modello, il nome dell'header e il suo valore. Il valore resta cifrato sul telefono.
4. Premi "Prova collegamento": dice se il PC risponde, se il modello c'è e se legge le foto.

Se il PC è spento o non raggiungibile, la bozza non si perde: resta in attesa con foto e frase e Moneta la riprova da sola solo mentre l'app è aperta e sbloccata. In Inserisci vedi quante bozze aspettano, con "Riprova ora" e "Analizza sul telefono". L'indirizzo deve essere https.

## Prova su dispositivo

| Data | Dispositivo | Verificato |
| --- | --- | --- |
| 2026-12-01 | Emulatore Finanze_Test (Android 16) | Sblocco PIN; download reale (3 conti, server senza transazioni); token e database cifrati su disco; backup disattivato; modalità aereo → dati locali e "Fuori casa o server spento" in pochi secondi; ritorno rete → aggiornato |
| 2026-12-01 | Realme GT 2 (Android 14) | Installazione via debug wireless; sblocco; download reale; token e database cifrati; backup disattivato |
| 2026-12-02 | Realme GT 2 (Android 14) | Interfaccia Moneta (fasi 2a, 2a.1, 2a.2) provata dall'utente: inserimento, abituali, categorie con icone, menu laterale, sblocco automatico; correzioni dai riscontri. Le spese restano in locale (invio al server: fase 2b) |
| 2026-12-04 | Realme GT 2 (Android 14) | 0.3.3: "Accedi senza login" che resta con la rotazione e il tema; login pulito dopo il blocco; messaggio fuori casa; foto della web UI ancora visibili; "Esci". Non provato: motivo sotto le foto nel modulo di modifica |
| 2026-12-04 | Realme GT 2 (Android 14) | Fase 3a: foto caricate dalla web UI visibili nell'app (gli altri criteri §9 della spec non provati a mano) |
| (da fare) | Realme GT 2 (Android 14) | Fase 3b.2 (Debiti): non ancora provata sul telefono, i 14 punti sono nel passaggio `2026-12-06-moneta-dopo-fase3b2.md` §3 |
| 2026-12-04 | Realme GT 2 (Android 14) | Fase 2b.2: modifica con negozio e foto conservate; conflitto con "Tieni questa"; cancellata nella web UI con modifica in coda; eliminazione dal telefono; cambio di tipo (uscita → trasferimento); icone uguali alla web UI (font Line Awesome) |

## Terze parti

- Font **Sora** (`app/src/main/res/font/sora.ttf`), licenza SIL OFL 1.1: `docs/licenses/Sora-OFL.txt`.
- Font **Line Awesome** 1.3.0 di Icons8 (`la_solid_900.ttf`, `la_brands_400.ttf`), le icone di categorie e conti della
  web UI di ezBookkeeping: il pacchetto npm dichiara licenza MIT, e il suo `LICENSE.md` la offre "sotto MIT o Good Boy
  License" (`docs/licenses/LineAwesome-LICENSE.md`). Si rigenerano con `scripts/genera-icone-ezb.sh`
  (vedi `docs/superpowers/specs/ezb-category-icons.md`).

## Segreti

Token, chiavi Tailscale e file `.env` non entrano mai nel repository, nei log o negli URL.
Il `.gitignore` li esclude; controllare `git status` prima di ogni commit.

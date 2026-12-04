# Finanze (Moneta)

App Android personale che usa ezBookkeeping 2.2.0 (homelab) come archivio ufficiale dei dati.
Design: `docs/superpowers/specs/2026-12-01-finanze-android-design.md` (generale) e
`docs/superpowers/specs/2026-12-01-moneta-ui-design.md` (interfaccia).
Dopo la fase 2b.2: `docs/superpowers/handoff/2026-12-03-moneta-dopo-fase2b2.md`.

## Moduli

- `ezb-api`: adapter HTTP verso ezBookkeeping 2.2.0, Kotlin puro (test sul laptop).
- `app`: app Android (Compose). Database locale cifrato (Room + SQLCipher), token e chiave nel Keystore,
  sblocco con impronta o PIN, consultazione offline, invio delle spese salvate e dei negozi nuovi al server di casa, e download.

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
4. `adb -s <nome> install -r app/build/outputs/apk/debug/app-debug.apk`

Ogni dispositivo usa il **proprio** token API (Settings > Security): se lo perdi, revochi solo quello.
La schermata Stato mostra l'impronta del token in uso (lunghezza e hash parziale) per confrontarli
senza mostrarli.

## Sincronizzazione

L'app invia al server le spese salvate sul telefono e i negozi nuovi (coda locale, una sola volta per spesa), poi scarica le novità.
Parte all'apertura, dopo ogni salvataggio (a "Annulla" chiuso), con "Sincronizza ora" e ogni 6 ore su Wi-Fi.
**Prerequisito sul server:** l'anti-duplicato di ezBookkeeping deve essere attivo (`duplicate_submissions_interval`, vedi `docs/homelab-prerequisiti.md` §2).
Dalla fase 2b.2 si possono modificare ed eliminare dal telefono anche le transazioni già sincronizzate, con i conflitti risolti a mano (le correzioni di saldo si possono solo eliminare; le foto si vedono come segnaposto).

## Prova su dispositivo

| Data | Dispositivo | Verificato |
| --- | --- | --- |
| 2026-12-01 | Emulatore Finanze_Test (Android 16) | Sblocco PIN; download reale (3 conti, server senza transazioni); token e database cifrati su disco; backup disattivato; modalità aereo → dati locali e "Fuori casa o server spento" in pochi secondi; ritorno rete → aggiornato |
| 2026-12-01 | Realme GT 2 (Android 14) | Installazione via debug wireless; sblocco; download reale; token e database cifrati; backup disattivato |
| 2026-12-02 | Realme GT 2 (Android 14) | Interfaccia Moneta (fasi 2a, 2a.1, 2a.2) provata dall'utente: inserimento, abituali, categorie con icone, menu laterale, sblocco automatico; correzioni dai riscontri. Le spese restano in locale (invio al server: fase 2b) |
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

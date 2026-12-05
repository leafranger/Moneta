# Moneta — regole del progetto

App Android personale (client di ezBookkeeping). Panoramica, build e test: `README.md`.

## Versioni e changelog

A ogni modifica che finirà in un rilascio:

1. Aggiungi la voce in `CHANGELOG.md` sotto `## [Non rilasciato]` (sezioni `### Novità`, `### Correzioni`, `### Da sapere`),
   scritta per chi usa l'app, non per chi sviluppa.
2. Quando si rilascia, in `app/build.gradle.kts` alza `versionCode` di 1 e `versionName` secondo semver, e sposta le voci
   in una sezione `## [X.Y.Z] - AAAA-MM-GG`. Nello stesso commit: `chore(release): X.Y.Z`.
   - Sotto la 1.0: **PATCH** per tutto ciò che si rilascia durante una fase (0.3.1, 0.3.2, …), **MINOR** a fine fase
     (0.4.0 = fine della fase 3). La 1.0.0 la decide l'utente.
   - `versionCode` non scende e non si riusa mai: Android rifiuta un aggiornamento con un numero più basso.

## Commit

Messaggi convenzionali, con la descrizione in italiano:

```
<tipo>[ambito facoltativo]: <descrizione>

[corpo facoltativo]

[piè di pagina facoltativi]
```

Tipi: `feat`, `fix`, `docs`, `test`, `refactor`, `build`, `chore`, `perf`. Ambito = la parte toccata
(es. `feat(foto): …`, `fix(sessione): …`).

## Rami e rilasci

- I rami di fase si uniscono a `main` con un merge (`--no-ff`), **mai rebase o squash**: i tag delle versioni intermedie
  devono restare nella storia di `main`.
- Si rilascia con `scripts/rilascia.ps1` (prima `-Prova`). Le release di fine fase escono da `main`; le PATCH durante una
  fase possono uscire dal ramo della fase.
- La pubblicazione è un'azione verso l'esterno: chiedi conferma all'utente prima di lanciare lo script senza `-Prova`.

## Segreti

Mai nella repo, nei log, negli URL o nei messaggi: token di ezBookkeeping, token di GitHub, password della chiave.
Arrivano da variabili d'ambiente o, in mancanza, dal file `.env` nella radice (ignorato da git; lo leggono Gradle e lo script):

| Variabile | A cosa serve |
| --- | --- |
| `MONETA_GITHUB_TOKEN` | token fine-grained di **sola lettura** (Contents: Read) su `leafranger/Moneta`, messo nell'APK per leggere le release |
| `MONETA_KEYSTORE_PATH` | chiave di firma (predefinito `%USERPROFILE%\.moneta\moneta-release.jks`, alias `moneta`) |
| `MONETA_KEYSTORE_PASSWORD`, `MONETA_KEY_PASSWORD` | password della chiave |
| `MONETA_GITHUB_PUBLISH_TOKEN` | facoltativo: token per pubblicare; senza, lo script usa le credenziali di git |

La chiave `moneta-release.jks` ha una copia di sicurezza fuori dal PC: se si perde, non si può più aggiornare l'app senza
disinstallarla. Il token di lettura scade: prima della scadenza (la pagina Aggiornamenti la mostra) crea un token nuovo,
aggiorna la variabile e rilascia una versione.

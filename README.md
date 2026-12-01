# Finanze (Moneta)

App Android personale che usa ezBookkeeping 2.2.0 (homelab) come archivio ufficiale dei dati.
Design: `docs/superpowers/specs/2026-12-01-finanze-android-design.md`.

## Moduli

- `ezb-api`: adapter HTTP verso ezBookkeeping 2.2.0, Kotlin puro (test sul laptop).

## Build e test

Serve JDK 21 (va bene quello di Android Studio: `C:\Program Files\Android\Android Studio\jbr`).

    ./gradlew :ezb-api:test

I test di contratto contro il server vero sono facoltativi e leggono il token solo da variabili d'ambiente:

    $env:EBK_TEST_TARGET='lan'; $env:EBK_TEST_TOKEN='<token>'; ./gradlew :ezb-api:contractTest

## Segreti

Token, chiavi Tailscale e file `.env` non entrano mai nel repository, nei log o negli URL.
Il `.gitignore` li esclude; controllare `git status` prima di ogni commit.

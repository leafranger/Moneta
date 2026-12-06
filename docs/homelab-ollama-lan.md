# Homelab — Ollama dal Wi-Fi di casa

Checklist per la sessione Claude sul server homelab (Debian 13, `192.168.1.59`). Scopo: Moneta (0.3.6 o successive) raggiunge
il PC con Ollama anche a casa senza Tailscale, con l'indirizzo `https://finanze.leafhomelab.duckdns.org/ollama`. L'app
risolve già quel nome a `192.168.1.59` e manda l'header di accesso (`X-Moneta-Accesso`), come fa via Tailscale.

Regole, come in `homelab-prerequisiti.md`:

- Le voci sono di **sola lettura**, salvo quelle marcate **[richiede approvazione]**: prima si mostra il comando o la
  modifica all'utente e si aspetta il suo sì.
- Non stampare segreti: il valore dell'header non va mai letto né mostrato. Per controllarlo, solo `grep -c` o il nome.
- Annotare l'esito di ogni voce in "Esiti" in fondo, con data.

## 1. Com'è oggi (lettura)

1. La rotta Tailscale verso il gate e il servizio a cui punta:
   ```bash
   docker ps --format '{{.Names}}\t{{.Image}}' | grep -iE 'ollama|gate|tailscale'
   grep -n -iE 'ollama|gate' /opt/homelab/compose/finance/compose.yaml
   ```
   Annotare: nome del servizio del gate, porta interna, come viene tolto il prefisso `/ollama` (dal gate o da Traefik).
2. Il router Traefik di ezBookkeeping per `finanze.leafhomelab.duckdns.org`: nome del router, entrypoint, certresolver,
   middleware. Vanno ripresi uguali per la rotta nuova.

## 2. La rotta nuova [richiede approvazione]

Un router Traefik in più sul servizio del gate, stesso host di ezBookkeeping, solo per il percorso `/ollama`:

- regola: `Host(`finanze.leafhomelab.duckdns.org`) && PathPrefix(`/ollama`)`;
- stesso entrypoint e certificato del router di ezBookkeeping;
- priorità più alta di quella del router di ezBookkeeping, così `/ollama` non finisce a ezBookkeeping;
- togliere il prefisso `/ollama` solo se il gate non lo fa già (punto 1);
- **nessun** middleware che salti il controllo dell'header: le richieste devono passare dal gate.

Poi `docker compose up -d` del solo servizio toccato.

## 3. Prova (lettura)

Dal server, risolvendo il nome a casa:
```bash
curl -s -o /dev/null -w '%{http_code}\n' --resolve finanze.leafhomelab.duckdns.org:443:192.168.1.59 \
  https://finanze.leafhomelab.duckdns.org/ollama/api/tags
```
Atteso senza header: rifiuto del gate (401 o 403), **non** 404 (rotta mancante) e **non** 200 (gate saltato).
La prova con l'header la fa l'utente dall'app: Impostazioni → Modello AI → PC di casa → indirizzo
`https://finanze.leafhomelab.duckdns.org/ollama` → "Prova collegamento".

## Esiti

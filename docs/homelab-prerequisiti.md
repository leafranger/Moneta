# Prerequisiti homelab — fase 0

Checklist per la sessione Claude sul server homelab (Debian 13, `192.168.1.59`). Riferimenti: design §11, documento "ezBookkeeping – current setup".

Regole:

- Le voci sono di **sola lettura**, salvo quelle marcate **[richiede approvazione]**: per quelle prima si mostra il comando all'utente e si aspetta il suo sì.
- Non stampare segreti: niente `cat .env`, niente token nei log o nelle risposte. Per controllare una variabile usare `grep -c` o mostrare solo il nome.
- Annotare l'esito di ogni voce nella sezione "Esiti" in fondo, con data. Poi commit e push.

## 1. Backup e ripristino del database

La prima sincronizzazione dell'app scrive sul database vero: serve un backup che si sa ripristinare.

1. Spazio libero e copie esistenti (lettura):

   ```bash
   df -h /opt/homelab
   ls -la /opt/homelab/backups/
   ```

2. **[richiede approvazione]** Copia coerente con SQLite (funziona anche con l'app accesa).
   `sqlite3` gira come uid 1000, lo stesso di ezBookkeeping, e mai come root: un `sqlite3` lanciato da root
   sul database vivo può creare file `-wal`/`-shm` di proprietà di root e bloccare le scritture dell'app.
   Il nome del backup contiene l'ora, così una seconda esecuzione nello stesso giorno non sovrascrive la prima.

   ```bash
   DB=/opt/homelab/appdata/ezbookkeeping/data/ezbookkeeping.db
   BK=/opt/homelab/backups/ezbookkeeping-$(date +%F-%H%M).db
   sudo -u '#1000' sqlite3 -readonly "$DB" ".backup '$BK'"
   sudo -u '#1000' sqlite3 -readonly "$BK" "PRAGMA integrity_check;"
   ```

   Atteso: `ok`. Se uid 1000 non può scrivere in `/opt/homelab/backups/`, fermarsi e chiedere all'utente
   invece di passare a root.

3. **[richiede approvazione]** Prova di ripristino in un container temporaneo, isolato da `proxy` e `finance_tailnet`, raggiungibile solo da localhost:

   ```bash
   mkdir -p /tmp/ebk-restore/data && cp "$BK" /tmp/ebk-restore/data/ezbookkeeping.db
   sudo chown -R 1000:1000 /tmp/ebk-restore
   docker run -d --name ebk-restore-test -p 127.0.0.1:18080:8080 \
     -v /tmp/ebk-restore/data:/ezbookkeeping/data mayswind/ezbookkeeping:2.2.0
   curl -s http://127.0.0.1:18080/api/v1/systems/version.json   # atteso: errore di autenticazione JSON (server vivo)
   sudo -u '#1000' sqlite3 -readonly /tmp/ebk-restore/data/ezbookkeeping.db "SELECT COUNT(*) FROM \"transaction\" WHERE deleted = 0;"
   sudo -u '#1000' sqlite3 -readonly "$DB" "SELECT COUNT(*) FROM \"transaction\" WHERE deleted = 0;"
   ```

   Atteso: il container parte e risponde; i due conteggi coincidono. Il percorso interno dei dati (`/ezbookkeeping/data`) e il nome della tabella vanno verificati prima sul `compose.yaml` attuale e sullo schema (`.tables`).

4. **[richiede approvazione]** Pulizia: `docker rm -f ebk-restore-test && sudo rm -rf /tmp/ebk-restore`.

## 2. Controllo duplicati (`clientSessionId`)

L'app evita i doppioni inviando `clientSessionId`. Funziona solo se il server ha `EnableDuplicateSubmissionsCheck` attivo.

1. Nome della chiave e default nel sorgente v2.2.0 (`pkg/settings/setting.go`) e durata della memoria (`pkg/duplicatechecker/`). Annotare: nome variabile `EBK_...`, default, durata.
2. Valore attuale (lettura, nessun segreto):

   ```bash
   grep -in duplicate /opt/homelab/compose/finance/compose.yaml || echo "non impostato: vale il default"
   ```

3. Se è spento: **non cambiarlo**, annotarlo. Attivarlo è una modifica di configurazione da decidere con l'utente.

## 3. Foto delle transazioni

1. Chiave corrispondente a `EnableTransactionPictures` in `pkg/settings` v2.2.0 e default.
2. Valore attuale in `compose.yaml` (`grep -in picture`).
3. Dimensione massima consentita (`MaxTransactionPictureFileSize`) e formati accettati.

Letto sul sorgente v2.2.0 per la fase 2b.2 (dettagli nel KDoc di `PictureInfoDto`):

- Foto nelle risposte: `pictures` = lista di `{pictureId (stringa), originalUrl}`. `with_pictures=true` è accettato da `transactions/get.json` e da `transactions/list/all.json`.
- `originalUrl` = `<RootUrl>pictures/<id>.<estensione>`; `?token=` (token di sola foto) è aggiunto solo per i token di tipo normale, **non per i token API**.
- La rotta `/pictures/:fileName` legge il token solo dalla query e **rifiuta i token API**. Dalla fase 3a Moneta scarica foto e icone personalizzate con una **sessione** (login con nome e password, anche 2FA) tenuta accanto al token API: il token `.p` (foto) o `.i` (icone) arriva dentro `originalUrl` delle risposte con la sessione e vale 1 ora. Sincronizzazione e download dei dati restano sul token API. Dettagli: design `2026-12-04-moneta-fase3a-sessione-immagini-design.md` §3.
- `transactions/modify.json`: `pictureIds` omesso toglie le foto, `geoLocation` omessa azzera la posizione; vanno sempre rimandati.
- Con `EnableTransactionPictures` spento il server non restituisce foto: una modifica dal telefono manda allora una lista di foto vuota. Non si perde nulla: con le foto spente sul server non possono esistere foto collegate alle transazioni.
- Codici d'errore: transazione inesistente 205001, nulla da aggiornare 200004.

## 4. Limite IP dei token API

Facoltativo, solo da annotare: **non applicare**.

1. Nome esatto della chiave per `APITokenAllowedRemoteIPs` in `pkg/settings` v2.2.0 e formato (IP singoli, CIDR?).
2. Con che IP ezBookkeeping vede le richieste dal sidecar Tailscale e da Traefik: fare una richiesta dal telefono via tailnet e una dalla LAN, poi:

   ```bash
   docker logs --since 5m ezbookkeeping 2>&1 | grep -E "api/v1" | tail -5
   ```

3. Ricordare che il limite vale per **tutti** i token API, compreso quello in `~/.ebk-token`.

## 5. Attività aperte del documento di setup

Solo verifica, nessuna azione:

```bash
ls -la /opt/homelab/compose/finance/.env.save 2>/dev/null && echo "esiste ancora" || echo "assente"
ls -la ~/.ebk-token 2>/dev/null && echo "esiste ancora" || echo "assente"
```

Più, dalla web UI o via API: presenza delle transazioni di test (bar 2018-01-30, Coop 23,50) e dei saldi iniziali di Cash, PostePay, PayPal.

## Esiti

| Voce | Data | Esito |
| --- | --- | --- |
| 1. Backup e ripristino | | |
| 2. Controllo duplicati | 2026-12-03 | Acceso: `duplicate_submissions_interval = 300` in `/ezbookkeeping/conf/ezbookkeeping.ini` (originale v2.2.0), nessuna sovrascrittura in `compose.yaml`, `.env` o nelle variabili del container. Memoria in RAM di 5 minuti: la finestra di reinvio dell'app (240 s) resta valida. |
| 3. Foto | | |
| 4. Limite IP token | | |
| 5. Attività aperte | | |

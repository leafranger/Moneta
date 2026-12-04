# ezBookkeeping v2.2.0: perché le foto e le icone personalizzate non si scaricano con il token API, e cosa può fare Moneta

Data: 2026-12-04. Sorgente studiato: tag `v2.2.0` di https://github.com/mayswind/ezbookkeeping (tarball scaricato e solo letto). I riferimenti `file:riga` sono relativi alla radice del repository al tag v2.2.0. Confronto con `main` e con `v2.1.1` tramite l'API di GitHub.

## In breve

- Su `/pictures/:fileName` e `/icons/:fileName` v2.2.0 accetta **solo un token "derivato"**: un token normale con scope ristretto (foto o icone), che dura al massimo 1 ora (valore predefinito). Il server lo mette da solo nel campo `originalUrl` delle risposte JSON, **ma solo se la richiesta usa un token di sessione normale** (`ebk-tk-…`).
- Il token API (`ebk-ak-…`) viene rifiutato in due punti: il middleware della query string non accetta token API (`allowedAPIToken=false`), e le API JSON non derivano nessun token foto o icona per un token API, quindi `originalUrl` arriva senza `?token=`.
- Da v2.2.0 sulle rotte delle immagini è rifiutato anche il token di sessione completo: il frontend non manda più il proprio token ma usa l'URL già firmato che arriva dal server.
- Nessuna opzione di configurazione lo cambia. Nessuna API JSON restituisce i byte in base64. `main` (9 commit dopo v2.2.0, fino al 2026-12-01) non tocca niente di tutto questo.
- **Raccomandazione:** Moneta fa il login come la PWA (nome utente e password, più il codice 2FA se attivo), conserva solo il token di sessione normale cifrato nel Keystore (la password non viene salvata), lo rinnova con `/api/v1/tokens/refresh.json` e prende i token per le immagini dalle risposte JSON. In parallelo conviene proporre upstream un accesso per i token API tramite header.

---

## 1. Come fa il login la web UI / PWA mobile

### 1.1 Endpoint

| Passo | Endpoint | Riferimento |
| --- | --- | --- |
| Login con password | `POST /api/authorize.json` body `{loginName, password}` (`pkg/models/user.go:163-166`) | registrato in `cmd/webserver.go:279-281` (solo con `EnableInternalAuth`); handler `pkg/api/authorizations.go:61-176` |
| 2FA (TOTP) | `POST /api/2fa/authorize.json` body `{passcode}` (6 cifre, `pkg/models/two_factor.go:11-13`), header `Authorization: Bearer <token 2fa>` | `cmd/webserver.go:283-290`, middleware `TokenTwoFactorAuthorization` `pkg/middlewares/authorization.go:37-57`, handler `pkg/api/authorizations.go:179-…` |
| 2FA con codice di recupero | `POST /api/2fa/recovery.json` | `cmd/webserver.go:288` |
| OAuth 2.0 / OIDC (facoltativo) | `GET /oauth2/login`, `GET /oauth2/callback` (redirect a `desktop#/oauth2_callback?...&token=…`), poi `POST /api/oauth2/authorize.json` | `cmd/webserver.go:264-272, 292-298`; `pkg/api/oauth2_authentications.go:23-24`; provider `oidc`, `nextcloud`, `gitea`, `github` (`conf/ezbookkeeping.ini:564-607`) |
| Rinnovo | `POST /api/v1/tokens/refresh.json` (solo token normali) | `cmd/webserver.go:336`; handler `pkg/api/tokens.go:362-486` |
| Revoca di un token | `POST /api/v1/tokens/revoke.json` `{tokenId}` | `cmd/webserver.go:334` |
| Logout | `GET /api/logout.json` | `cmd/webserver.go:324` |

Flusso di `authorize.json` (`pkg/api/authorizations.go`):

- limite di tentativi falliti per IP (`CheckFailureCount`, riga 74; `max_failures_per_ip_per_minute = 5`, `conf/ezbookkeeping.ini:542-543`);
- se l'utente ha la 2FA attiva crea un token `REQUIRE_2FA` (riga 140), altrimenti un token normale (riga 142);
- risposta `AuthResponse {token, mapProxyToken?, need2FA, user, applicationCloudSettings, notificationContent}` (`pkg/models/auth_response.go:4-11`; costruita in `pkg/api/authorizations.go:600-639`). Con `need2FA=true` contiene solo `token` e `need2FA`.

Il passo 2FA cancella il token temporaneo (`authorizations.go:250-256`) e crea un token normale (riga 258). Un codice già usato viene rifiutato (righe 220-231).

Frontend: `src/lib/services.ts:324-345` (`authorize`, `authorize2FA`, `authorize2FAByBackupCode`), `src/stores/index.ts:98-124` (se `need2FA` mostra la pagina del codice, altrimenti `updateCurrentToken`) e `:146-186`.

### 1.2 Tipi di token

`pkg/core/token_claims.go:27-48`. Il formato testuale è `ebk-<tipo>[.<derivato>]-<base62 cifrato>` (`pkg/services/tokens.go:831-876`).

| Tipo | Prefisso | Uso | Durata |
| --- | --- | --- | --- |
| NORMAL (1) | `ebk-tk-` | sessione web/PWA | `token_expired_time`, predefinito 30 giorni (`pkg/settings/setting.go:198`, `conf/ezbookkeeping.ini:511-512`) |
| REQUIRE_2FA (2) | `ebk-2fa-` | solo per `/api/2fa/*` | `temporary_token_expired_time`, 5 minuti (`setting.go:200`) |
| EMAIL_VERIFY (3), PASSWORD_RESET (4) | `vfy`, `rst` | link via email | 60 minuti |
| MCP (5) | `ebk-mcp-` | solo `/mcp` | scelta dall'utente, anche senza scadenza (`tokens.go:164-189`) |
| OAUTH2_CALLBACK* (6, 7) | `olk`, `oauth2` | callback OAuth2 | 5 minuti |
| API (8) | `ebk-ak-` | API `/api/v1` | scelta dall'utente, senza scadenza = 9999-12-31 (`tokens.go:136-147`, `:32`) |

Token **derivati**, solo dal tipo NORMAL (`token_claims.go:61-79, 91-119`):

| Scope | Suffisso | Rotta | Durata predefinita |
| --- | --- | --- | --- |
| MapProxy (2) | `.m` | `/proxy/map/*`, `/_AMapService` | come la sessione (`tokens.go:238-245`) |
| UserAvatar (3) | `.a` | `/avatar/:fileName` | `user_avatar_token_expired_time` = 3600 s |
| UserCustomIcon (4) | `.i` | `/icons/:fileName` | `user_custom_icon_token_expired_time` = 3600 s |
| TransactionPicture (5) | `.p` | `/pictures/:fileName` | `transaction_picture_token_expired_time` = 3600 s |

Valori predefiniti: `pkg/settings/setting.go:198-205`. Lettura e limiti (minimo 60 s): `setting.go:1101-1161`. Commenti nel file di configurazione: `conf/ezbookkeeping.ini:511-534`.

Un token derivato non è salvato nel database. È lo stesso record della sessione madre, con dati aggiuntivi cifrati (scope e scadenza) e un suffisso nel tipo (`tokens.go:777-829`). La scadenza è il minimo tra il valore configurato, la scadenza dei claims e quella del record (`tokens.go:796`). Revocare la sessione madre rende subito inutilizzabili tutti i token derivati, perché la validazione cerca il record nel database (`tokens.go:452-457`). Il token derivato **non è legato a una foto o icona specifica**: vale per tutte le foto (o icone) dell'utente finché non scade. Il handler usa solo l'uid (`pkg/api/transaction_pictures.go:142-170`).

### 1.3 Rinnovo

`pkg/api/tokens.go:362-486`:

- se la sessione ha meno di `token_min_refresh_interval` (predefinito 1 giorno, `setting.go:199`), il server aggiorna solo `last_seen` e restituisce utente e impostazioni, senza `newToken` (righe 379-432);
- altrimenti crea un **nuovo** token normale con altri 30 giorni e restituisce `{newToken, newMapProxyToken, oldTokenId, user, …}` (righe 434-485; modello `pkg/models/token_record.go:65-72`);
- **il server non revoca il vecchio token**: lo fa il client chiamando `tokens/revoke.json` con `oldTokenId` (`src/stores/token.ts:81-95`).

Il frontend chiama il rinnovo a ogni avvio dell'app (`src/MobileApp.vue:234-237`, `src/DesktopApp.vue:186`) e dopo lo sblocco (`src/views/base/UnlockPageBase.ts:50`). In pratica la scadenza è mobile: la sessione non scade finché l'app viene aperta almeno una volta ogni 30 giorni.

### 1.4 Dove il frontend conserva il token

`src/lib/userstate.ts`: `localStorage['ebk_user_token']` (riga 16), cifrato con AES se è attivo il blocco dell'app (PIN/WebAuthn locale, righe 30-32, 136-151), più una copia in `sessionStorage` (righe 21-22). Le richieste usano `Authorization: Bearer <token>` (`src/lib/services.ts:252-256`). Il server imposta un cookie (`ebk_auth_token`, `pkg/core/context_web.go:36, 206-210`) solo per il proxy AMap.

### 1.5 Come si costruiscono gli URL di foto, icone e avatar

Il frontend **non costruisce** gli URL e **non aggiunge** token: usa `originalUrl` così come arriva dal server.

- Foto: `src/stores/transaction.ts:1884-1889` restituisce `pictureInfo.originalUrl`.
- Icone: `src/stores/userCustomIcon.ts:242-257`. La lista viene ricaricata quando passa `expiresAt` (riga 59, 79) e quando cambia il token di sessione (`src/stores/token.ts:84-86`).
- Il confronto tra icone ignora il parametro `token` (`src/lib/icon.ts:89-93`), e la cache del browser lo toglie dalla chiave (`src/lib/cache.ts:126-151`).

Lato server:

- URL base: `pkg/api/base.go:21-22` → `<RootUrl>icons/<id>.png`, `<RootUrl>pictures/<id>.<ext>`.
- `?token=<derivato>` viene aggiunto solo se il token non è vuoto: `pkg/models/transaction_picture_info.go:35-50`, `pkg/models/user_custom_icon.go:51-67`, avatar `pkg/api/base.go:224-254`.
- Il token derivato si ottiene **solo se la richiesta usa un token NORMAL**. Se il token non è normale, la funzione restituisce `""` senza errore:
  - foto: `pkg/api/transactions.go:3405-3425` (`claims.Type != USER_TOKEN_TYPE_NORMAL → return ""`, righe 3413-3415) e `pkg/api/transaction_pictures.go:193-213`;
  - icone: `pkg/api/user_custom_icons.go:330-350` (righe 338-340);
  - avatar: `pkg/api/base.go:233-235`.
- Endpoint che restituiscono URL di foto con token: `transactions/get.json?with_pictures=true` (`transactions.go:1245-1253`), le liste con `with_pictures` (`transactions.go:3347-3350, 3391-3396`; campi `WithPictures` in `pkg/models/transaction.go:257, 275, 293, 360`), add/modify (`transactions.go:1383, 1411, 1643`) e `transaction/pictures/upload.json` (`transaction_pictures.go:106, 129`).
- Endpoint per le icone: `custom_icons/list.json`, risposta `{items:[{id, displayOrder, originalUrl}], expiresAt}` (`pkg/models/user_custom_icon.go:38-48`, `pkg/api/user_custom_icons.go:51-80`).

**Non esiste un endpoint che crea solo un token immagini.** Il token derivato arriva solo dentro gli URL delle risposte qui sopra.

Storia: fino a v2.1.1 le rotte usavano `JWTAuthorizationByQueryString` e il frontend aggiungeva il **token di sessione** all'URL (`getTransactionPictureUrlWithToken`). In v2.2.0 sono arrivati i token derivati: commit `c7b19bc`, `217e055`, `f993fcb`, `d54b732`, e `38c60db` "disallow the use of parent tokens in scenarios that require derived tokens".

---

## 2. Perché il token API viene rifiutato su /pictures e /icons

Rotte: `cmd/webserver.go:197-211`.

```go
pictureRoute.Use(bindMiddleware(middlewares.TokenAuthorizationByQueryString(config, core.NormalTokenScopeTransactionPicture), config))
customIconRoute.Use(bindMiddleware(middlewares.TokenAuthorizationByQueryString(config, core.NormalTokenScopeUserCustomIcon), config))
```

Percorso nel codice:

1. `TokenAuthorizationByQueryString` → `tokenAuthorization(config, TOKEN_SOURCE_TYPE_ARGUMENT, false, scope)` (`pkg/middlewares/authorization.go:27-30`). Il terzo argomento è `allowedAPIToken = false`.
2. Il token viene letto **solo** dal parametro `token` della query (`authorization.go:202-217`; `pkg/core/context_web.go:35, 191-193`). L'header `Authorization` qui viene ignorato. Senza query si ottiene `ErrTokenIsEmpty`.
3. `services.Tokens.ParseToken(c, token, scope)` (`pkg/services/tokens.go:79-97` → `parseEncryptedToken` `:445-541`). Per un token API il record esiste e la firma è valida. I controlli di scope (`:493-532`) valgono solo per `USER_TOKEN_TYPE_NORMAL`, quindi il parsing va a buon fine.
4. Tornati in `tokenAuthorization` (`authorization.go:147-184`):
   - riga 162: il tipo deve essere NORMAL o API, quindi un token MCP o 2FA viene rifiutato qui;
   - **riga 168-172: `if claims.Type == USER_TOKEN_TYPE_API && !allowedAPIToken` → `ErrCurrentInvalidTokenType`** (codice 202004, come in `src/lib/services.ts:306`).

Cosa viene accettato, per un token NORMAL (`tokens.go:680-718`):

- **scope All** (la sessione vera e propria): ammesso solo quando la rotta non chiede scope (`len(allowedScopes) < 1`, righe 701-703). Su /pictures e /icons la rotta chiede uno scope, quindi **anche il token di sessione completo viene rifiutato**;
- **scope derivato**: deve coincidere con quello della rotta (righe 705-715), avere il suffisso giusto nel tipo (`.p` / `.i`, righe 506-522) e non essere scaduto (righe 694-697, 524-531);
- REQUIRE_2FA → `ErrCurrentTokenRequire2FA` (`authorization.go:156-160`); MCP, OAuth2, email e reset → `ErrCurrentInvalidTokenType` (riga 162).

**Su `/pictures` passa solo `ebk-tk.p-…` e su `/icons` solo `ebk-tk.i-…`**, cioè token derivati da una sessione NORMAL ancora valida. Un token derivato non è accettato da `/api/v1`: lì le rotte non chiedono scope e accettano solo lo scope All (`tokens.go:701-715`).

Il secondo motivo, già visto al punto 1.5: con un token API in header, le API JSON non creano il token derivato (`transactions.go:3413-3415`, `user_custom_icons.go:338-340`). Anche volendo, l'app non riceve un URL utilizzabile. Le API che creano token (`tokens/generate/*`, `tokens/refresh.json`, `revoke_all`) sono riservate ai token NORMAL (`cmd/webserver.go:332-336`, controllo in `pkg/middlewares/token_restriction.go:11-33`). Un token API non può quindi trasformarsi in nient'altro.

---

## 3. Opzioni per Moneta, in ordine

### Opzione A: login di sessione come la PWA (consigliata)

Come funziona:

1. Nuova schermata "Accedi": nome utente (o email) e password → `POST /api/authorize.json` (con `X-Timezone-Offset` come il resto del client).
2. Se `need2FA`: campo per il codice di 6 cifre → `POST /api/2fa/authorize.json` con `Bearer <token 2fa>`, entro 5 minuti. In alternativa il codice di recupero con `/api/2fa/recovery.json`.
3. Moneta conserva **solo** il token `ebk-tk-…`, cifrato nel Keystore come oggi il token API. La password resta in memoria per la sola durata della richiesta e non viene mai salvata.
4. A ogni avvio o sync: `POST /api/v1/tokens/refresh.json`. Se arriva `newToken`: salvarlo, poi `POST /api/v1/tokens/revoke.json {tokenId: oldTokenId}`, ignorando un eventuale errore (stessa sequenza di `src/stores/token.ts:67-101`).
5. Immagini:
   - icone: `GET custom_icons/list.json` → `originalUrl` con `?token=` ed `expiresAt`. Ricaricare la lista quando `expiresAt` è passato o dopo un rinnovo del token di sessione;
   - foto: `transactions/get.json?with_pictures=true` (o `list/all.json` già usata dalla sync) → `originalUrl` con `?token=`. Poiché il token `.p` vale per tutte le foto dell'utente per 1 ora, si può prendere da una qualsiasi risposta e riusare per altre `pictures/<id>.<ext>`;
   - download con OkHttp. **Chiave di cache = percorso senza query** (`pictures/<id>.<ext>`, `icons/<id>.png`), come fa la PWA; il token cambia a ogni risposta.

Accortezze tecniche:

- `originalUrl` usa il `RootUrl` del server (`pkg/api/base.go:36, 42`), probabilmente `https://finanze.leafhomelab.duckdns.org/`, che non coincide con l'host tailnet. Conviene prendere solo percorso e `token` e ricostruire l'URL sul `baseUrl` in uso (`EzbConfig`).
- Oggi la sync salva `pictures` (con `originalUrl`) nel database locale (`app/.../data/local/Entities.kt:100`). Con un token normale quegli URL conterrebbero un token di 1 ora: **togliere `token` prima di salvarli** e non loggarli (il KDoc di `PictureDto` lo segnala già).
- Errori da gestire: 202003 (token scaduto) e 202002 o 202001 (token revocato o non valido) → chiedere un nuovo login. 202005 (serve la 2FA).
- Tentativi falliti: 5 al minuto per IP (`conf/ezbookkeeping.ini:542-543`).

Cosa deve fare l'utente: inserire nome utente, password e codice 2FA una volta. Lo rifà solo se l'app resta inutilizzata per più di 30 giorni o se revoca la sessione. Sul server non cambia niente. `enable_api_token` può restare com'è.

Sicurezza:

- Nessuna password salvata sul telefono. Il token è nel Keystore, dietro lo sblocco dell'app già presente.
- La sessione compare nella pagina "Sessioni" della web UI con lo User-Agent di Moneta (`tokens/list.json`, `pkg/services/tokens.go:65-76`) e si può revocare da lì. Revocarla annulla subito anche i token foto e icone derivati.
- Scade da sola dopo 30 giorni di inattività. È meglio del token API attuale, che di solito non scade mai.
- Contro: un token normale vale più di un token API. Può fare tutto ciò che è riservato a `USER_TOKEN_TYPE_NORMAL`: modificare il profilo, chiudere tutte le sessioni, collegare OAuth, gestire le impostazioni cloud. Le operazioni distruttive o sensibili chiedono comunque la password: cancellare i dati (`pkg/api/data_managements.go:182, 278, 318`), cambiare la password (`users.go:280`), disattivare la 2FA (`twofactor_authorizations.go:255`), creare token API o MCP (`tokens.go:114, 161`).
- Il limite IP `api_token_allowed_remote_ips` vale solo per i token API (`pkg/middlewares/api_token_ip_limit.go:20-23`).
- I token nelle query string possono finire nei log di accesso di Traefik. Sono però token derivati, di sola lettura immagini e validi 1 ora, ed è lo stesso compromesso della web UI.

Varianti:

- **A1, consigliata:** il token di sessione **sostituisce** il token API per tutto il client. Una sola credenziale, un solo ciclo di vita. Le foto e le icone escono già firmate dalle risposte della sync.
- **A2:** si tiene il token API per la sync e si aggiunge il token di sessione solo per le immagini. Il codice di sync non cambia, ma le credenziali diventano due. Sul piano della sicurezza non si guadagna niente: il token normale salvato vale già di più. Ha senso solo come passo intermedio.

Manutenzione: media all'inizio (schermata di login, 2FA, rinnovo, gestione della scadenza, loader delle immagini con cache), poi bassa. Usa la stessa API della PWA ufficiale, che difficilmente cambierà senza preavviso. Va tenuto d'occhio solo il formato di `AuthResponse` e `TokenRefreshResponse`.

### Opzione B: proposta upstream (in parallelo, non come soluzione immediata)

Proporre a ezBookkeeping che i token API possano scaricare foto e icone. Due forme:

- B1, la più semplice: su `/pictures` e `/icons` accettare anche `Authorization: Bearer <token API>` nell'header, oltre al token derivato in query. È coerente con la scelta dell'autore di non mettere token "madre" nelle URL (commit `38c60db`).
- B2: far derivare token `.p` e `.i` anche dai token API (`ak.p`). Richiede modifiche a `deriveScopedNormalToken` (`tokens.go:778-806`) e a `parseEncryptedTokenId` (`tokens.go:563-570`), che oggi ammettono la derivazione solo da NORMAL.

L'utente deve aprire una issue o una PR e, quando la modifica esce, aggiornare il server oltre la 2.2.0.

Sicurezza: buona. Si resta sul token API e sulla sua revoca, senza token di sessione.

Manutenzione: nessuna una volta accettata. Tempi e accettazione però sono incerti. L'autore ha appena irrigidito questa parte, e `main` dopo v2.2.0 non ha niente in questa direzione: i 9 commit fino al 2026-12-01 riguardano traduzioni e import camt/QIF/beancount. La ricerca nelle issue con "api token" non trova richieste aperte su questo tema.

### Opzione C: piccolo servizio di appoggio nel homelab

Un servizio accanto a ezBookkeeping (dietro Traefik/Tailscale) che riceve `GET /moneta-img/pictures/<id>.<ext>` con `Authorization: Bearer <token API>`.

- C1: il servizio verifica il token chiamando ezBookkeeping (per esempio `transactions/get.json` o `custom_icons/list.json` con quel token) e poi legge il file dal volume dati montato in sola lettura. Lo storage è configurabile: filesystem locale (`pkg/storage/local_filesystem_storage.go:21, 84`), MinIO o WebDAV.
- C2: il servizio ha un proprio token di sessione e fa da tramite.

Cosa deve fare l'utente: scrivere, distribuire e aggiornare un container, modificare Traefik e il compose.

Sicurezza:

- C1 aggiunge una superficie d'attacco e deve fare bene il controllo di proprietà della foto (uid).
- C2 è peggiore: un servizio sempre acceso con una credenziale di sessione completa, più il problema di rinnovo e 2FA lato server.

Manutenzione: alta. Dipende dalla struttura interna dello storage, che non è un'API pubblica, e ogni aggiornamento di ezBookkeeping va riverificato. Va bene solo se l'opzione A è esclusa a priori.

### Opzione D: configurazione del server (non disponibile)

In `pkg/settings/setting.go` e `conf/ezbookkeeping.ini` non c'è nessuna chiave per accettare i token API su `/pictures` o `/icons`, o per servire le immagini senza autenticazione.

- `enable_api_token` (`ini:536-537`) abilita solo la creazione dei token API.
- `*_token_expired_time` (`ini:527-534`) cambia solo quanto durano i token derivati (si potrebbe alzare a ore o giorni, ma serve comunque una sessione normale).
- `enable_transaction_pictures` e `enable_user_custom_icon` accendono o spengono le rotte.

Unico effetto utile: con l'opzione A si potrebbe alzare `transaction_picture_token_expired_time` per riusare più a lungo lo stesso token foto. Non serve davvero, e ogni token in URL che vive più a lungo è un rischio in più.

### Opzione E: byte in base64 dentro un'API JSON (non disponibile)

Nessun endpoint `/api/v1` restituisce immagini in base64 o come data URL. L'unica codifica base64 di immagini nel codice è il tipo `MCPImageContent` (`pkg/mcp/model_context_protocol.go:165-211`), ma nessuno strumento MCP registrato la usa. Gli strumenti in `pkg/mcp/` sono: add/delete transazione e query di conti, categorie, tag, cambi e transazioni. Il QR del 2FA è un altro caso (`twofactor_authorizations.go`). Strada esclusa.

### Opzioni sconsigliate

- **Salvare la password sul telefono** e rifare il login quando serve: espone la credenziale più importante, non funziona con la 2FA (serve un codice nuovo ogni volta) e non offre niente in più rispetto al token di sessione rinnovabile.
- **Leggere il token dalla PWA** (WebView, localStorage): fragile, e il token è cifrato se è attivo il blocco dell'app (`src/lib/userstate.ts:30-32`).
- **Login OAuth2/OIDC dall'app**: possibile solo se il server ha un IdP configurato (`oauth2_provider`). Il flusso passa per una pagina web (`desktop#/oauth2_callback?...&token=`) e `/api/oauth2/authorize.json`. È molto più complesso dell'opzione A senza vantaggi in questo homelab, a meno che in futuro il login diventi solo OIDC.

---

## 4. Raccomandazione

1. **Fare l'opzione A1.** Moneta passa dal token API incollato a un login di sessione come la PWA, con 2FA se attiva, rinnovo a ogni avvio o sync e revoca del token vecchio. Tiene solo il token `ebk-tk-…` nel Keystore e non salva mai la password. Prende icone e foto dagli `originalUrl` firmati delle risposte (`custom_icons/list.json`, `transactions/*?with_pictures=true`), ricostruiti sul `baseUrl` in uso, con cache per id e senza token nel database locale o nei log. È lo stesso modello di sicurezza della web UI ufficiale, non richiede modifiche al server e rende la sessione visibile e revocabile.
2. Se non si vuole ancora toccare la sync, partire da A2 (token di sessione solo per le immagini) e passare ad A1 in seguito.
3. In parallelo aprire una issue upstream per l'opzione B1 (token API in header su `/pictures` e `/icons`). Se viene accettata, si potrà tornare al solo token API.
4. Escludere C, D ed E: nessuna opzione di configurazione, nessuna API in base64, e un servizio aggiuntivo costa troppo da mantenere per quello che dà.

Da aggiornare nella documentazione del progetto quando si decide: `docs/homelab-prerequisiti.md` §3 (ora dice "con un token API le foto non si scaricano"), il KDoc in `ezb-api/.../dto/TransactionDto.kt:17-26` e `PictureThumbs.kt` (nota "Visibili nella web UI").

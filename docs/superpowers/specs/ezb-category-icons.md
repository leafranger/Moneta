# Icone delle categorie (e dei conti) di ezBookkeeping

La web UI di ezBookkeeping disegna le icone con il font **Line Awesome**: ogni id indica una classe
`las la-<nome>` (solid) o `lab la-<nome>` (marchi). L'app usa gli stessi font e gli stessi glifi, così le
icone sono identiche a quelle della web UI (es. Cibo > Sushi, id 581 = `las la-fish`: il pesce).

- Fonte: `src/consts/icon.ts` di ezBookkeeping **v2.2.0** (`ALL_ACCOUNT_ICONS`, 51 voci;
  `ALL_CATEGORY_ICONS`, 236 voci). Line Awesome **1.3.0**, la versione nel `package.json` di ezBookkeeping a quel tag.
- Tabella id → (font, codepoint, nome): `app/src/main/kotlin/it/finanze/app/domain/EzbIconTable.kt`, **generata**,
  da non modificare a mano. Font: `app/src/main/res/font/la_solid_900.ttf` e `la_brands_400.ttf`
  (icon.ts non usa `lar`, regular). Licenza: `docs/licenses/LineAwesome-LICENSE.md`.
- Ripiego (`EzbIcons.FALLBACK`): id mancante, `"0"` o sconosciuto → `shapes` (561), lo stesso glifo che il server dà
  alle categorie create automaticamente. Nota: la web UI per un id sconosciuto mostra invece l'icona predefinita
  (1, `utensils`, per le categorie; 1, `wallet`, per i conti).
- Icone personalizzate (`iconType` 1): l'id è quello dell'immagine caricata, un numero a 64 bit generato dal server
  che non sta mai nella tabella, quindi l'app mostra `shapes`. Le immagini (`/icons/:fileName` con token in query)
  non si scaricano: il server rifiuta il token API dell'app. Per questo `iconType` non si salva nel database locale.
- Sottocategoria senza icona: usa quella della principale. Trasferimenti nell'elenco Movimenti: `exchange-alt`
  (4000, `EzbIcons.TRANSFER`) nel colore del tipo; la web UI non ha un glifo apposta per i trasferimenti.
- Colore: campo `color` del DTO, esadecimale senza # (default `000000` = nessun colore).

Gruppi degli id di categoria: 1–99 cibo e bevande, 100–199 abbigliamento, 200–299 casa, 300–399 trasporti,
400–499 comunicazione, 500–599 svago, 600–699 istruzione, 700–799 regali, 800–899 salute, 900–999 finanza,
1000–1999 varie, 2000–3999 entrate, 4000–4999 trasferimenti, 5000–5999 varie, 6000–9999 marchi.

## Rigenerare la tabella

Quando cambia la versione di ezBookkeeping sul server (nuove icone, o un'altra versione di Line Awesome), da Git
Bash nella radice del repository:

    scripts/genera-icone-ezb.sh v2.2.0          # tag di ezBookkeeping; Line Awesome dal suo package.json
    scripts/genera-icone-ezb.sh v2.2.0 1.3.0    # oppure con la versione di Line Awesome esplicita

Lo script scarica in una cartella temporanea `icon.ts` e `package.json` dal tag di ezBookkeeping e il pacchetto npm
`line-awesome` (controllando lo sha1 del registro), ne estrae solo CSS, TTF e licenza senza eseguire nulla, e riscrive
tabella, font e licenza. Si ferma se un'icona non ha codepoint nel CSS o usa un font non incluso. Poi:
`./gradlew :app:testDebugUnitTest --tests it.finanze.app.EzbIconsTest --tests it.finanze.app.EzbIconFontTest`
(il secondo controlla che ogni glifo esista davvero nel suo font) e aggiornare qui versioni e numero di voci.

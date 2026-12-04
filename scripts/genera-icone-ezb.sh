#!/usr/bin/env bash
# Rigenera le icone di ezBookkeeping per l'app: la tabella id → glifo Line Awesome
# (EzbIconTable.kt), i due font TTF e la licenza di Line Awesome.
#
# Uso, da Git Bash nella radice del repository:
#   scripts/genera-icone-ezb.sh [tag-ezbookkeeping] [versione-line-awesome]
# Predefiniti: v2.2.0 e la versione di "line-awesome" nel package.json di ezBookkeeping a quel tag.
#
# Scarica in una cartella temporanea src/consts/icon.ts e package.json dal tag di ezBookkeeping e
# il pacchetto npm di Line Awesome (controlla lo sha1 dichiarato dal registro). Dal pacchetto estrae
# solo CSS, TTF e licenza: non esegue nulla di ciò che scarica. Si ferma se icon.ts usa un'icona che
# il CSS non conosce o un font non incluso (es. "lar", regular).
set -euo pipefail

EZB_TAG="${1:-v2.2.0}"
RADICE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TABELLA="$RADICE/app/src/main/kotlin/it/finanze/app/domain/EzbIconTable.kt"
FONT="$RADICE/app/src/main/res/font"
LICENZA="$RADICE/docs/licenses/LineAwesome-LICENSE.md"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
cd "$TMP"

EZB_RAW="https://raw.githubusercontent.com/mayswind/ezbookkeeping/$EZB_TAG"
curl -sSfL -o icon.ts "$EZB_RAW/src/consts/icon.ts"
curl -sSfL -o package.json "$EZB_RAW/package.json"

LA_VER="${2:-$(sed -n 's/^ *"line-awesome": *"[^0-9]*\([0-9.]*\)".*/\1/p' package.json)}"
[ -n "$LA_VER" ] || { echo "Versione di line-awesome non trovata in package.json" >&2; exit 1; }

curl -sSfL -o meta.json "https://registry.npmjs.org/line-awesome/$LA_VER"
SHA_ATTESO="$(grep -o '"shasum":"[0-9a-f]*"' meta.json | head -1 | cut -d'"' -f4)"
curl -sSfL -o la.tgz "https://registry.npmjs.org/line-awesome/-/line-awesome-$LA_VER.tgz"
SHA="$(sha1sum la.tgz | cut -d' ' -f1)"
[ "$SHA" = "$SHA_ATTESO" ] || { echo "sha1 del pacchetto diverso dal registro: $SHA != $SHA_ATTESO" >&2; exit 1; }

DIST=package/dist/line-awesome
tar -xzf la.tgz package/LICENSE.md "$DIST/css/line-awesome.css" \
    "$DIST/fonts/la-solid-900.ttf" "$DIST/fonts/la-brands-400.ttf"

# Codepoint di ogni icona: righe ".la-<nome>:before {" seguite da 'content: "\<esadecimale>";'
# (le righe ".la.la-<nome>" sono alias di compatibilità e restano fuori).
awk '
    /^\.la-[a-z0-9-]+:before \{$/ { nome = substr($1, 5); sub(/:before$/, "", nome); next }
    nome != "" && /content:/ { match($0, /"\\[0-9a-f]+"/); print nome, substr($0, RSTART + 2, RLENGTH - 3); nome = "" }
' "$DIST/css/line-awesome.css" > codepoint.txt

# Voci di una mappa di icon.ts: "id prefisso nome" nell'ordine del file.
voci() {
    awk -v mappa="$1" '
        $0 ~ "^export const " mappa ":" { dentro = 1; next }
        dentro && /^};/ { exit }
        dentro && match($0, /^ *.[0-9]+.: *\{/) { id = $0; gsub(/[^0-9]/, "", id) }
        dentro && /icon: *.la[a-z] la-/ { match($0, /la[a-z] la-[a-z0-9-]+/); split(substr($0, RSTART, RLENGTH), p, " la-"); print id, p[1], p[2] }
    ' icon.ts
}

# Righe Kotlin della mappa: si ferma se manca un codepoint o il font.
righe() {
    voci "$1" | awk '
        NR == FNR { cp[$1] = $2; next }
        {
            if ($2 == "las") font = "SOLID"; else if ($2 == "lab") font = "BRANDS"
            else { print "font non incluso: " $2 " (id " $1 ")" > "/dev/stderr"; errore = 1; exit 1 }
            if (!($3 in cp)) { print "icona senza codepoint: " $3 " (id " $1 ")" > "/dev/stderr"; errore = 1; exit 1 }
            printf "        \"%s\" to EzbGlyph(%s, 0x%s, \"%s\"),\n", $1, font, cp[$3], $3
        }
    ' codepoint.txt -
}

CONTI="$(righe ALL_ACCOUNT_ICONS)"
CATEGORIE="$(righe ALL_CATEGORY_ICONS)"
[ -n "$CONTI" ] && [ -n "$CATEGORIE" ] || { echo "Mappe di icon.ts non trovate" >&2; exit 1; }

{
    echo "// File generato da scripts/genera-icone-ezb.sh, ezBookkeeping $EZB_TAG, Line Awesome $LA_VER — non modificare a mano."
    echo "package it.finanze.app.domain"
    echo
    echo "import it.finanze.app.domain.EzbIconFont.BRANDS"
    echo "import it.finanze.app.domain.EzbIconFont.SOLID"
    echo
    echo "/** Icone di sistema di ezBookkeeping (src/consts/icon.ts): id → glifo Line Awesome, nell'ordine del file. */"
    echo "internal object EzbIconTable {"
    echo
    echo "    /** ALL_ACCOUNT_ICONS. */"
    echo "    val conti: Map<String, EzbGlyph> = linkedMapOf("
    echo "$CONTI"
    echo "    )"
    echo
    echo "    /** ALL_CATEGORY_ICONS. */"
    echo "    val categorie: Map<String, EzbGlyph> = linkedMapOf("
    echo "$CATEGORIE"
    echo "    )"
    echo "}"
} > "$TABELLA"

mkdir -p "$FONT" "$(dirname "$LICENZA")"
cp "$DIST/fonts/la-solid-900.ttf" "$FONT/la_solid_900.ttf"
cp "$DIST/fonts/la-brands-400.ttf" "$FONT/la_brands_400.ttf"
cp package/LICENSE.md "$LICENZA"

echo "Scritti: $TABELLA ($(echo "$CONTI" | wc -l) conti, $(echo "$CATEGORIE" | wc -l) categorie), font e licenza (Line Awesome $LA_VER)"

#!/bin/sh
# make.sh <out folder>: draws the sheet of the blossoms, the moon and the clouds in the game's menus anew
#   orn.js      the drawings (SVG)            units.js   how big each piece is in the game, 0 = not used there
#   atlas.html  lays the pieces on one sheet  grey.js    keeps one grey channel
# -> <out folder>/yozakura.png and yozakura.txt; they belong in src/main/resources/assets/fzclient/textures/gui/
# Needs Git Bash, Microsoft Edge and node (or the installed launcher, which can run scripts too).
set -e
D=$(cygpath -m "$(cd "$(dirname "$0")" && pwd)"); mkdir -p "$1"; O=$(cygpath -m "$(cd "$1" && pwd)"); P=$(mktemp -d); W=2048; H=${H:-1024}
E="/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"
U="file:///$D/atlas.html#orn=file:///$D/orn.js&units=file:///$D/units.js&w=$W&h=$H&q=4"
A="--headless=new --no-first-run --disable-background-networking --disable-sync --allow-file-access-from-files --force-device-scale-factor=1 --force-color-profile=srgb --disable-gpu --virtual-time-budget=30000 --hide-scrollbars --window-size=$W,$H"
"$E" $A --user-data-dir="$(cygpath -w "$P/1")" --screenshot="$(cygpath -w "$P/sheet.png")" "$U" > /dev/null 2>&1 &
"$E" $A --user-data-dir="$(cygpath -w "$P/2")" --dump-dom "$U" 2> /dev/null | sed -n '/<pre id="list">/,/<\/pre>/p' | sed 's/^.*<pre id="list">//; s/<\/pre>.*//' > "$O/yozakura.txt" &
wait
if command -v node > /dev/null; then node "$D/grey.js" "$(cygpath -m "$P/sheet.png")" "$O/yozakura.png"
else ELECTRON_RUN_AS_NODE=1 "$LOCALAPPDATA/Programs/FzClient Launcher/FzClient Launcher.exe" "$D/grey.js" "$(cygpath -m "$P/sheet.png")" "$O/yozakura.png" < /dev/null; fi
head -1 "$O/yozakura.txt"; rm -rf "$P" 2> /dev/null || true

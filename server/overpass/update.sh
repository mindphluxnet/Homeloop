#!/bin/sh
# Spielt die täglichen Änderungen von Geofabrik in die laufende Overpass-Datenbank ein (kein Neuimport).
# Täglich per Cron, z. B.:  30 6 * * *  ~/overpass/update.sh >> ~/overpass/update.log 2>&1
#
# Je Region steht in state/<region>.seq, bis zu welcher Geofabrik-Änderung die Datenbank reicht. Beim ersten
# Lauf kommt die Nummer aus dem Kopf von import/<region>-latest.osm.pbf (der Auszug, aus dem importiert wurde).
# Nach einem Neuimport (prepare.sh + neue db) den Ordner state/ löschen.
set -eu
cd "$(dirname "$0")"
command -v osmium >/dev/null || { echo "osmium fehlt: sudo apt install osmium-tool"; exit 1; }

# dieselben Regionen wie beim Import (prepare.sh), weitere als Argumente
regions="niedersachsen bremen nordrhein-westfalen $*"
container=overpass
base=https://download.geofabrik.de/europe/germany

# nie zweimal gleichzeitig
exec 9>.update.lock
flock -n 9 || { echo "läuft schon"; exit 0; }

mkdir -p state
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

# Pfad einer Änderung: 4321 → 000/004/321
path() { printf '%09d' "$1" | sed 's/^\(...\)\(...\)\(...\)$/\1\/\2\/\3/'; }

echo "== $(date '+%F %T')"
newest=""
for r in $regions; do
    sf="state/$r.seq"
    if [ -f "$sf" ]; then
        seq=$(cat "$sf")
    else
        pbf="import/$r-latest.osm.pbf"
        [ -f "$pbf" ] || { echo "$r: weder $sf noch $pbf – übersprungen"; continue; }
        seq=$(osmium fileinfo -g header.option.osmosis_replication_sequence_number "$pbf")
        [ -n "$seq" ] || { echo "$r: keine Änderungsnummer im Kopf von $pbf"; exit 1; }
    fi
    curl -fsS -o "$tmp/$r.state" "$base/$r/updates/state.txt"
    last=$(sed -n 's/^sequenceNumber=//p' "$tmp/$r.state")
    ts=$(sed -n 's/^timestamp=//p' "$tmp/$r.state" | tr -d '\\')
    # ältester Stand aller Regionen = Stand der Datenbank
    newest=$(printf '%s\n%s\n' "$ts" "$newest" | grep . | sort | head -n 1)
    if [ "$last" -le "$seq" ]; then echo "$r: aktuell ($seq)"; echo "$seq" > "$tmp/$r.done"; continue; fi
    echo "$r: $seq → $last ($((last - seq)) Tage)"
    s=$((seq + 1))
    while [ "$s" -le "$last" ]; do
        curl -fsS -o "$tmp/$r-$(printf '%09d' "$s").osc.gz" "$base/$r/updates/$(path "$s").osc.gz"
        s=$((s + 1))
    done
    echo "$last" > "$tmp/$r.done"
done

set -- "$tmp"/*.osc.gz
if [ ! -e "$1" ]; then
    # Stand trotzdem merken: danach zählt state/, nicht mehr der Kopf der .pbf (die prepare.sh neu laden kann)
    for r in $regions; do [ -f "$tmp/$r.done" ] && [ ! -f "state/$r.seq" ] && cp "$tmp/$r.done" "state/$r.seq"; done
    echo "nichts Neues"; exit 0
fi

# zu einer Datei zusammenfassen: je Objekt nur die neueste Fassung (an den Landesgrenzen steckt manches doppelt)
osmium merge-changes -s -o "$tmp/change.osc" "$@"
echo "einspielen: $(grep -c '<\(node\|way\|relation\) ' "$tmp/change.osc") Objekte"
# ohne --db-dir: so schreibt update_database über den laufenden Dispatcher (mit --db-dir direkt in die Dateien,
# das verweigert er, solange der Server läuft); als Benutzer des Servers, damit die Dateien ihm gehören
docker exec -i -u overpass "$container" /app/bin/update_database \
    --compression-method=gz --map-compression-method=gz --flush-size=4 \
    --version="$newest" < "$tmp/change.osc"

# erst nach dem Einspielen den neuen Stand merken
for r in $regions; do
    [ -f "$tmp/$r.done" ] && cp "$tmp/$r.done" "state/$r.seq"
done
echo "fertig, Stand $newest"

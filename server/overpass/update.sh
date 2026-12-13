#!/bin/sh
# Applies Geofabrik's daily changes to the running Overpass database (no re-import).
# Daily via cron, e.g.:  30 6 * * *  ~/overpass/update.sh >> ~/overpass/update.log 2>&1
#
# For each region, state/<region>.seq records up to which Geofabrik change the database is current. On the first
# run the number comes from the header of import/<region>-latest.osm.pbf (the extract that was imported).
# After a re-import (prepare.sh + new db) delete the state/ folder.
set -eu
cd "$(dirname "$0")"
# Geofabrik folder and the extracts in it: the same as for the import (prepare.sh), more as arguments
base=https://download.geofabrik.de/europe/germany
regions="niedersachsen bremen nordrhein-westfalen $*"
container=overpass

command -v osmium >/dev/null || { echo "osmium missing: sudo apt install osmium-tool"; exit 1; }

# never run twice at the same time
exec 9>.update.lock
flock -n 9 || { echo "already running"; exit 0; }

mkdir -p state
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

# path of a change: 4321 → 000/004/321
path() { printf '%09d' "$1" | sed 's/^\(...\)\(...\)\(...\)$/\1\/\2\/\3/'; }

echo "== $(date '+%F %T')"
newest=""
for r in $regions; do
    sf="state/$r.seq"
    if [ -f "$sf" ]; then
        seq=$(cat "$sf")
    else
        pbf="import/$r-latest.osm.pbf"
        [ -f "$pbf" ] || { echo "$r: neither $sf nor $pbf – skipped"; continue; }
        seq=$(osmium fileinfo -g header.option.osmosis_replication_sequence_number "$pbf")
        [ -n "$seq" ] || { echo "$r: no sequence number in the header of $pbf"; exit 1; }
    fi
    curl -fsS -o "$tmp/$r.state" "$base/$r/updates/state.txt"
    last=$(sed -n 's/^sequenceNumber=//p' "$tmp/$r.state")
    ts=$(sed -n 's/^timestamp=//p' "$tmp/$r.state" | tr -d '\\')
    # oldest state of all regions = state of the database
    newest=$(printf '%s\n%s\n' "$ts" "$newest" | grep . | sort | head -n 1)
    if [ "$last" -le "$seq" ]; then echo "$r: up to date ($seq)"; echo "$seq" > "$tmp/$r.done"; continue; fi
    echo "$r: $seq → $last ($((last - seq)) days)"
    s=$((seq + 1))
    while [ "$s" -le "$last" ]; do
        curl -fsS -o "$tmp/$r-$(printf '%09d' "$s").osc.gz" "$base/$r/updates/$(path "$s").osc.gz"
        s=$((s + 1))
    done
    echo "$last" > "$tmp/$r.done"
done

set -- "$tmp"/*.osc.gz
if [ ! -e "$1" ]; then
    # remember the state anyway: from now on state/ counts, not the .pbf header (prepare.sh may download it again)
    for r in $regions; do [ -f "$tmp/$r.done" ] && [ ! -f "state/$r.seq" ] && cp "$tmp/$r.done" "state/$r.seq"; done
    echo "nothing new"; exit 0
fi

# merge into one file with only the newest version of each object (extracts overlap at the borders)
osmium merge-changes -s -o "$tmp/change.osc" "$@"
echo "applying: $(grep -c '<\(node\|way\|relation\) ' "$tmp/change.osc") objects"
# without --db-dir, update_database writes through the running dispatcher (with --db-dir it writes the files
# directly, which it refuses while the server is running); as the server's user so that it owns the files
docker exec -i -u overpass "$container" /app/bin/update_database \
    --compression-method=gz --map-compression-method=gz --flush-size=4 \
    --version="$newest" < "$tmp/change.osc"

# only remember the new state once it has been applied
for r in $regions; do
    [ -f "$tmp/$r.done" ] && cp "$tmp/$r.done" "state/$r.seq"
done
echo "done, state $newest"

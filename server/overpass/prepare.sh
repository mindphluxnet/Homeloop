#!/bin/sh
# Downloads the OSM extracts from Geofabrik and merges them into import/region.osm.bz2.
# More regions as arguments, e.g.: ./prepare.sh hessen
# (names as on https://download.geofabrik.de/europe/germany.html)
set -e
cd "$(dirname "$0")"

# Geofabrik folder and the extracts in it; keep in sync with update.sh
base=https://download.geofabrik.de/europe/germany
regions="niedersachsen bremen nordrhein-westfalen $*"

command -v osmium >/dev/null || { echo "osmium missing: sudo apt install osmium-tool"; exit 1; }
mkdir -p import
files=""
for r in $regions; do
    f="import/$r-latest.osm.pbf"
    echo "== $r"
    curl -fL -o "$f" -z "$f" "$base/$r-latest.osm.pbf"
    files="$files $f"
done
echo "== merging (takes a few minutes)"
osmium merge $files -o import/region.osm.bz2 --overwrite
ls -lh import/region.osm.bz2
echo "Done. Next: docker compose up -d   (first import: several hours; progress: docker logs -f overpass)"

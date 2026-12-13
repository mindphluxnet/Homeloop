#!/bin/sh
# Lädt die OSM-Auszüge von Geofabrik und fügt sie zu import/region.osm.bz2 zusammen.
# Weitere Regionen als Argumente, z. B.: ./prepare.sh hessen
# (Namen wie in https://download.geofabrik.de/europe/germany.html)
set -e
cd "$(dirname "$0")"
command -v osmium >/dev/null || { echo "osmium fehlt: sudo apt install osmium-tool"; exit 1; }
mkdir -p import
regions="niedersachsen bremen nordrhein-westfalen $*"
files=""
for r in $regions; do
    f="import/$r-latest.osm.pbf"
    echo "== $r"
    curl -fL -o "$f" -z "$f" "https://download.geofabrik.de/europe/germany/$r-latest.osm.pbf"
    files="$files $f"
done
echo "== zusammenfügen (dauert einige Minuten)"
osmium merge $files -o import/region.osm.bz2 --overwrite
ls -lh import/region.osm.bz2
echo "Fertig. Jetzt: docker compose up -d   (erster Import: einige Stunden, Fortschritt: docker logs -f overpass)"

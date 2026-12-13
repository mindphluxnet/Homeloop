# Eigener Overpass-Server für Homeloop

*[English version](README.md)*

Die öffentlichen Overpass-Server sind oft überlastet (HTTP 502, Zeitüberschreitung). Dieser Server im Heimnetz
liefert Straßen, Wald/Wasser, Gebäude und Ortsnamen, voreingestellt für Niedersachsen, Bremen und NRW.

Voraussetzungen: Linux mit Docker + Compose, ~30 GB frei, 4 GB RAM reichen.

## Einrichten

```sh
# Ordner auf den Server kopieren, z. B.
scp -r server/overpass zuhause:~/overpass
ssh zuhause
cd ~/overpass
sudo apt install osmium-tool
./prepare.sh               # Download + Zusammenfügen (~1,5 GB)
docker compose up -d
docker logs -f overpass    # erster Import: mit Festplatte einige Stunden
```

Nach dem Kopieren der Daten bleibt das Log stundenlang still – das ist der Import. Ob er arbeitet:
`docker stats overpass` (CPU, Speicher) und `du -sh db` (wächst).

Fertig ist der Import, wenn diese Abfrage JSON mit Gebäuden liefert:

```sh
curl -s http://localhost:12345/api/interpreter \
  --data-urlencode 'data=[out:json];way["building"](52.37,9.73,52.38,9.74);out geom qt;' | head -c 400
```

## App

Einstellungen → Kartendaten → „Eigener Server“: `http://<IP des Servers>:12345`
(IP statt Rechnername – Android löst Namen im Heimnetz oft nicht auf; `hostname -I` auf dem Server zeigt sie).
Die öffentlichen Server bleiben Ersatz, z. B. unterwegs.

## Aktualisieren

`update.sh` spielt die täglichen Änderungen von Geofabrik in die laufende Datenbank ein, ohne Neuimport
(Sekunden bis wenige Minuten, der Server bleibt erreichbar). Einmal von Hand testen, dann täglich per Cron:

```sh
./update.sh                       # erster Lauf: Stand aus den .pbf in import/, danach state/<region>.seq
crontab -e
30 6 * * *  ~/overpass/update.sh >> ~/overpass/update.log 2>&1
```

Geofabrik veröffentlicht einmal am Tag: Eine Änderung in OSM ist also am Folgetag auf dem Server
(öffentliche Overpass-Server: nach wenigen Minuten). Prüfen, wie aktuell der Server ist:
`curl -s http://localhost:12345/api/status` bzw. `timestamp_osm_base` in jeder Antwort.

Kompletter Neuimport (nur noch bei Problemen oder neuen Regionen):

```sh
docker compose down && rm -rf db state && ./prepare.sh && docker compose up -d
```

## Andere Regionen

Weitere Bundesländer: `./prepare.sh hessen`, neu importieren, danach `./update.sh hessen` (bzw. im Cron ergänzen).
Namen wie auf <https://download.geofabrik.de/europe/germany.html>.

Außerhalb Deutschlands oben in **beiden** Skripten, `prepare.sh` und `update.sh`, die zwei Zeilen anpassen: `base`
(der Geofabrik-Ordner, z. B. `https://download.geofabrik.de/europe/austria` oder `https://download.geofabrik.de/europe`)
und `regions` (Auszüge in diesem Ordner, z. B. `austria` oder `switzerland liechtenstein`). Danach neu importieren.

Bereits geladene Strecken behalten ihre Daten (Cache auf dem Handy).

# Your own Overpass server for Homeloop

*[Deutsche Fassung](README.de.md)*

The public Overpass servers are often overloaded (HTTP 502, timeouts). This server runs on your home network and
supplies roads, forests and water, buildings and place names. By default it covers Lower Saxony, Bremen and
North Rhine-Westphalia; see [Other regions](#other-regions) to change that.

Requirements: Linux with Docker and Docker Compose, about 30 GB of free disk space; 4 GB of RAM is enough.

## Setup

```sh
# copy the folder to the server, e.g.
scp -r server/overpass myserver:~/overpass
ssh myserver
cd ~/overpass
sudo apt install osmium-tool
./prepare.sh               # download and merge the extracts (~1.5 GB)
docker compose up -d
docker logs -f overpass    # first import: several hours on a hard disk
```

Once the data has been copied, the log stays silent for hours: that is the import. To check that it is working:
`docker stats overpass` (CPU, memory) and `du -sh db` (keeps growing).

The import is finished when this query returns JSON with buildings (the box is in Hanover; use coordinates inside
your own regions):

```sh
curl -s http://localhost:12345/api/interpreter \
  --data-urlencode 'data=[out:json];way["building"](52.37,9.73,52.38,9.74);out geom qt;' | head -c 400
```

## App

*Settings → Map data → Own server*: `http://<server IP>:12345`
(use the IP address rather than the host name: Android often can't resolve names on a home network; `hostname -I`
on the server shows it). The public servers remain as a fallback, e.g. when you're away from home.

## Updating

`update.sh` applies Geofabrik's daily changes to the running database without a new import (seconds to a few
minutes; the server stays available). Run it once by hand, then daily with cron:

```sh
./update.sh                       # first run: starts from the .pbf files in import/, then from state/<region>.seq
crontab -e
30 6 * * *  ~/overpass/update.sh >> ~/overpass/update.log 2>&1
```

Geofabrik publishes once a day, so a change in OSM reaches your server the next day (on the public Overpass
servers: within minutes). To see how current the server is: `curl -s http://localhost:12345/api/status`, or
`timestamp_osm_base` in any response.

Full re-import (only needed if something breaks or for new regions):

```sh
docker compose down && rm -rf db state && ./prepare.sh && docker compose up -d
```

## Other regions

Additional German states: `./prepare.sh hessen`, re-import, then `./update.sh hessen` (and add it to the cron
line). Names as on <https://download.geofabrik.de/europe/germany.html>.

Outside Germany, edit the two lines at the top of **both** `prepare.sh` and `update.sh`: `base` (the Geofabrik
folder, e.g. `https://download.geofabrik.de/europe/netherlands` or `https://download.geofabrik.de/europe`) and
`regions` (extracts inside that folder, e.g. `noord-holland utrecht` or `belgium luxembourg`). Then re-import.

Routes you have already loaded keep their data (it is cached on the phone).

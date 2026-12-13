# Homeloop

Ride your own outdoor routes on an indoor trainer.

Homeloop is an Android app for smart trainers. You load a route you rode outside, as a GPX or FIT file or straight
from Strava, and ride it again on the trainer. The real gradient sets the trainer's resistance, and a 3D world built
from OpenStreetMap and official elevation data scrolls past: roads, buildings, forests, rivers, railways, wind
turbines, traffic lights. It is a small, private alternative to Zwift for the roads you actually know.

The app is written in plain Kotlin with no third-party libraries, only the Android SDK and OpenGL ES 3.0.

> **Status:** a personal project that works day to day on the author's hardware (see below). Other trainers and
> controllers that use the standard Bluetooth profiles should work, but have not been tested. Bug reports and pull
> requests are welcome.

![Riding through a village along the Weser](docs/screenshots/ride-village.png)

| | |
|---|---|
| ![A climb, with the elevation profile of the route at the bottom](docs/screenshots/ride-climb.png) | ![Route list with elevation profiles](docs/screenshots/routes.png) |
| ![Training: FTP, ramp test and structured workouts](docs/screenshots/training.png) | ![Devices: trainer, cadence and heart rate sensors](docs/screenshots/devices.png) |

## Features

**Routes**
- Import GPX and FIT files (Garmin courses too), or fetch your outdoor rides and saved routes from Strava or Rydr.
- The GPS track is matched to the OpenStreetMap road network and gets its height from a terrain model, so the
  gradient is smooth and realistic, not GPS noise.
- **Turn-offs from your other routes:** where one of your other routes branches off and rejoins (or leads home), a
  notice appears shortly before. Turn with the controller or a tap to take a shortcut or a longer loop.

**Riding**
- Resistance in simulation mode (FTMS): speed comes from your power, as in Zwift. 24 virtual gears are shifted with
  a Zwift Click, or with on-screen buttons.
- Real weather at the route from Open-Meteo, with wind that affects speed and resistance. Simulated or no wind is
  also an option.
- Optional stops at traffic lights and stop signs from the map.
- Gradients in the 3D view can be exaggerated (1.5–2.5×) because climbs look flat on a screen. Resistance and numbers
  stay real.
- HUD with power, cadence, heart rate, speed, gradient, wind, calories, gear, distance, street name and cycle route,
  plus an elevation profile.

**Workouts**
- FTP ramp test and ten built-in structured workouts (endurance, tempo, sweet spot, threshold, over-unders, 30/30,
  VO2max, sprints) in ERG mode. The Click adjusts intensity or skips a block.
- A workout chart for each ride, which you can save or share.

**After the ride**
- Saved as TCX in `Download/Homeloop/`.
- Optional automatic upload to **Strava** and/or **[Rydr](https://github.com/mindphluxnet/Rydr)** (a self-hosted
  Strava replacement), marked as a virtual ride.

**Languages:** English and German. The app follows the phone's language.

## Hardware

| Device | Connection | Used for |
|---|---|---|
| Smart trainer with **FTMS** (tested: Van Rysel D100 direct drive with Zwift Cog) | Bluetooth LE, 0x1826 | Power, speed, cadence; gradient (SIM) and target power (ERG) |
| Power meter / trainer with **Cycling Power** only (0x1818) | Bluetooth LE | Power and cadence, no resistance control |
| **Zwift Click** (v1/v2, other Zwift controllers likely) | Bluetooth LE | Virtual shifting, turn-offs, workout controls |
| **Heart rate strap** (0x180D) | Bluetooth LE | Heart rate |
| Cadence sensor (0x1816) | Bluetooth LE | Cadence, if the trainer reports none |

Phone: Android 13 (API 33) or newer with OpenGL ES 3.0. Developed on a Redmi Note 15 Pro (Android 16). Landscape
only.

## Install

Signed APKs are attached to each [release](https://github.com/mindphluxnet/Homeloop/releases). Download the
`Homeloop-x.y.z.apk` on your phone and install it (Android 13 or newer; allow installing from your browser or file
manager when asked). Later releases install over it and keep your data.

A build you made yourself is signed with your own debug key, so it can't be updated with a release APK (or the other
way round) without uninstalling first, which deletes your routes and settings.

## Building

You need Android Studio (or JDK 17+ and the Android SDK with platform 37).

```sh
git clone https://github.com/mindphluxnet/Homeloop.git
cd Homeloop
./gradlew installDebug      # builds and installs on a connected phone
```

If Java isn't on your `PATH`, use the JDK that ships with Android Studio, e.g. on macOS:
`JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew installDebug`.

The debug build is deliberately not debuggable (`isDebuggable = false`): ART would otherwise build the 3D world about
four times slower. Logs go to logcat (tag `Hausrunde`) and to
`/sdcard/Android/data/app.hausrunde/files/log.txt`.

Releases are built by GitHub Actions (`.github/workflows/release.yml`) when a tag like `v0.2.0` is pushed; the version
name and code come from the tag. The workflow needs the repository secrets `HOMELOOP_KEYSTORE_BASE64`,
`HOMELOOP_KEYSTORE_PASSWORD` and `HOMELOOP_KEY_ALIAS`.

## Setup

1. **Devices:** tap *Scan*, then tap your trainer, Click and heart rate strap to remember them. They reconnect
   automatically.
2. **Settings:** set your weight, bike weight, chainring and cog, and your FTP on the *Training* tab.
3. **Routes:** *From file* or *From Strava*, then tap a route to ride. With no trainer connected you can ride in
   demo mode.

### Strava

Homeloop uses your own Strava API app, so no approval from Strava is needed:

1. Go to <https://www.strava.com/settings/api> and create an app. Set *Authorization Callback Domain* to `localhost`.
2. In Homeloop: *Settings → Strava*, enter the Client ID and Client Secret, tap *Connect* and allow
   *Upload your activities* and *View data about your private activities*.

Rydr works the same way: register Homeloop under *Settings → Apps* in Rydr and also enter the server address.

### Your own Overpass server (optional)

Map data comes from the public Overpass servers, which are often overloaded. For faster and more reliable loading
you can run your own server on your home network. See [`server/overpass/`](server/overpass/README.md) (Docker,
about 30 GB of disk space), then enter its address under *Settings → Map data*.

## Data sources

Map data is downloaded once per route and cached on the phone.

| Data | Source | License |
|---|---|---|
| Roads, buildings, land use, POIs | © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors, via Overpass API | ODbL |
| Terrain, worldwide | [Terrain Tiles](https://registry.opendata.aws/terrain-tiles/) (Mapzen/AWS, terrarium) | various, see link |
| Terrain 1 m, North Rhine-Westphalia | [Geobasis NRW](https://www.opengeodata.nrw.de/) DGM1 | dl-de/zero-2.0 |
| Terrain 1 m, Lower Saxony | [LGLN](https://ni-lgln-opengeodata.hub.arcgis.com/) DGM1 | CC BY 4.0 |
| Weather | [Open-Meteo](https://open-meteo.com/) | CC BY 4.0 |

Outside NRW and Lower Saxony the app uses the coarser worldwide terrain. More regional terrain models are welcome as
contributions.

## Project layout

```
app/src/main/java/app/hausrunde/
  Main*.kt         start screen tabs (routes, training, rides, devices, settings)
  Ride*.kt         riding: loading, HUD, turn-offs, debug
  Strava.kt        Strava/Rydr API (OAuth, upload, import)
  route/           GPX/FIT parsers, route processing, turn-offs
  geo/             map data (Overpass, terrain models), road graph, map matching
  ble/             Bluetooth LE: FTMS, Cycling Power, heart rate, Zwift Click
  sim/             physics, virtual gears, weather, TCX recorder
  render/          OpenGL world: terrain, roads, buildings, landscape objects
  workout/         ramp test, structured workouts
app/src/main/res/values*/strings.xml   UI texts (English default, German in values-de)
```

Code comments and the design notes in [`docs/DESIGN.de.md`](docs/DESIGN.de.md) are in German. The internal package
name is still `app.hausrunde` (the project's original name), so existing installs keep their data.

### Adding a language

Copy `app/src/main/res/values/strings.xml` to `values-<code>/strings.xml` (e.g. `values-fr`), translate the texts and
keep the placeholders (`%1$s`, `%d`, …). Pull requests welcome.

## Not affiliated

Homeloop is not affiliated with Zwift, Strava, Decathlon or Garmin. Product names are used only to describe
compatibility.

## License

[GNU General Public License v3.0](LICENSE)

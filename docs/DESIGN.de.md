# Homeloop – Aufbau und Entwurf (deutsch)

Android-App, mit der man die eigenen aufgezeichneten Trainingsrunden (.gpx / .fit) auf dem Rollentrainer
nachfährt: Steigung der echten Strecke steuert den Widerstand, dazu eine einfache 3D-Ansicht.

## Hardware

| Gerät | Anbindung | Zweck |
|---|---|---|
| Decathlon/Van Rysel D100 (Direct Drive) mit Zwift Cog | Bluetooth LE, FTMS (0x1826) | Leistung, Trittfrequenz, Geschwindigkeit lesen; Steigung setzen |
| Zwift Click | BLE, Zwift-Protokoll | virtuelles Schalten |
| Decathlon-Brustgurt | BLE Heart Rate (0x180D) | Puls |
| Handy: Redmi Note 15 Pro, Android 16 (API 36) | – | App |

## Technik

- Native Kotlin, **keine Fremdbibliotheken** (nur Android-SDK), UI aus Code gebaut (klassische Views).
- 3D mit **OpenGL ES 3.0** (`GLSurfaceView`), eigene kleine Shader.
- Build: Gradle 9.9.2 (Wrapper), AGP 9.5.2 mit eingebautem Kotlin, compileSdk 37, minSdk 33 (neue BLE-APIs).
  JDK: das von Android Studio (`/Applications/Android Studio.app/Contents/jbr/Contents/Home`).
- Bauen und aufs Handy: `JAVA_HOME=… ./gradlew installDebug`, `adb` liegt unter `~/Library/Android/sdk/platform-tools`.

## Module

```
app/src/main/java/app/hausrunde/
  MainActivity.kt      Startseite; Reiter in Main{Routes,Rides,Devices,Settings}.kt, dazu MainStrava, MainWidgets
  RideActivity.kt      Fahrt: Laden und Ablauf; Ride{Setup,Hud,Forks,Debug,Views}.kt
  Prefs.kt             Einstellungen (SharedPreferences)
  route/               GpxParser, FitParser, Route (Aufbereitung)
  geo/                 Geo (Kartendaten: GeoLoaders, Overpass*, DemLoader), RoadGraph, Match* (Netz-Zuordnung), …
  ble/                 Ble (Scan, Verbindungen), BleParsers, Conn (GATT-Warteschlange)
  sim/                 Sim (Physik, virtuelle Gänge, Trainer-Steigung), Recorder (TCX-Export)
  render/              World (Weltaufbau), Tile*/Terrain* (Gelände, Bäume), Road*/Roads/WayNet (Straßen, Gleise),
                       Land* (Objekte der Landschaft), Models* (Rad, Fahrer, Bäume, Windrad; glatte Körper in ModelsSmooth), House*
                       (Gebäude), WorldRenderer + Draw*,
                       Shader* (GLSL), Gl
  workout/             Session; RampTest (FTP-Test), Training (Ablauf) + Library (eingebaute Trainings)
  ui/                  ProfileView (Höhenprofil)
```

Dateien haben höchstens 400 Zeilen. Große Klassen sind nach Themen auf Dateien verteilt, als Erweiterungsfunktionen
(`internal fun Land.fuel(…)`); ihre Felder sind deshalb `internal` statt `private`.

## 1. Strecken

- **Import** über den Dateiauswahldialog (`ACTION_OPEN_DOCUMENT`, mehrere Dateien), Kopie nach `filesDir/routes/`.
  **Von Strava**: eigene Radfahrten draußen (ohne virtuelle/Trainer-Fahrten; GPS + Höhe aus den Streams → GPX) oder
  gespeicherte Radrouten (`/routes/{id}/export_gpx`, private nur mit Scope `read_all`). Name vor der Übernahme
  editierbar; übernommene IDs werden in der Auswahl markiert.
- **Streckenname** = Dateiname ohne Endung, `_` → Leerzeichen (z. B. `Meine_Runde_am_See.gpx` → „Meine Runde am
  See“). Das `<name>` im GPX bzw. der Kursname im FIT wird ignoriert (oft nur „Fahrt am Morgen“).
- **GPX**: `XmlPullParser`, `trkpt` (sonst `rtept`), `ele` optional.
- **FIT**: eigener Minimalparser. Header (12/14 Byte, „.FIT“), Definitions- und Datennachrichten inkl. Compressed-
  Timestamp-Header und Developer-Feldern (nur überspringen). Aus Nachricht 20 (`record`): Feld 0/1 Lat/Lon
  (sint32 Semicircles, ungültig 0x7FFFFFFF), Feld 2 `altitude` (uint16, /5 − 500), Feld 78 `enhanced_altitude`
  (uint32, /5 − 500, bevorzugt). Funktioniert auch für Garmin-Kurse.
- **Aufbereitung** (`Route`):
  - Projektion auf lokale Meter um den ersten Punkt (x = Ost, z = −Nord, y = Höhe).
  - Neu abtasten alle 5 m, Lage leicht glätten (±10 m), Höhe stark glätten (2× gleitender Mittelwert ±30 m),
    fehlende Höhen interpolieren.
  - Steigung aus der geglätteten Höhe (±10 m), begrenzt auf ±25 %.
  - Kennzahlen: Länge, Höhenmeter; Rückrechnung auf Lat/Lon für den Export.

## 2. Bluetooth

- Scan ohne Filter; Rolle aus Werbedaten: FTMS → Trainer, Herstellerkennung 0x094A (Zwift) oder Dienst 0xFC82 → Click,
  0x180D → Puls, 0x1818 (Cycling Power) → Trainer ohne Steuerung.
- Gemerkte Geräte (je Rolle eine Adressmenge) verbinden sich automatisch, sobald sie im Scan auftauchen;
  bei Abbruch neuer Versuch nach 3 s.
- Je Verbindung eine **GATT-Warteschlange** (Android verträgt nur eine Operation gleichzeitig), mit Zeitlimit.
- **Trainer (FTMS)**:
  - Notify `Indoor Bike Data` 0x2AD2: Flags auswerten (Bit 0 *invertiert* = Geschwindigkeit 0,01 km/h,
    Bit 2 Trittfrequenz 0,5 rpm, Bit 6 Leistung sint16, übrige Felder korrekt überspringen).
  - Indicate `Control Point` 0x2AD9, dann `0x00` (Request Control) und `0x07` (Start).
  - Steigung: `0x11` + Wind sint16 (0) + Steigung sint16 (0,01 %) + Crr uint8 (0,0001) + Cw uint8 (0,01 kg/m),
    höchstens 1× pro Sekunde und nur bei Änderung; immer nur den neuesten Wert in der Warteschlange halten.
    Nach einem Gangwechsel 0,5 s warten (weitere Wechsel verlängern), dann sofort senden – ohne 1-s-Sperre,
    damit schnelles Durchschalten als ein einziger Widerstandssprung ankommt.
  - Antworten `0x80 …` mitloggen.
- **Fallback Cycling Power** 0x2A63: Leistung + Trittfrequenz aus Kurbelumdrehungen (1/1024 s).
- **Batterie** (Reiter „Geräte“): Battery Service 0x180F / 0x2A19, falls vorhanden (lesen, abonnieren bzw. alle
  5 min fragen); Click ohne den Dienst: Nachricht `0x19`, Feld 2.
- **Puls** 0x2A37: Flag-Bit 0 → uint16, sonst uint8.
- **Zwift Click**: Dienst `00000001-19ca-4651-86e5-fa29dcdd09d1` (neuere Geräte 0xFC82), Kennungen
  `…0002…` (async, notify), `…0003…` (sync RX, schreiben), `…0004…` (sync TX, indicate).
  Nach dem Abonnieren `"RideOn"` an RX schreiben. Nachrichten:
  - `0x37` (Click v1): Protobuf, Feld 1 = Plus, Feld 2 = Minus, Wert 0 = gedrückt.
  - `0x23` (Ride/Click v2): Protobuf Feld 1 = Bitmaske, **Bit 0 = gedrückt**. Am echten Click v2 gemessen:
    rechte Taste 0x1000 (→ schwerer), linke Taste 0x100 (→ leichter). Ride-Schalter analog: rechts
    0x1000/0x2000 schwerer, links 0x100/0x200 leichter, Steuerkreuz 0x2 hoch / 0x8 runter. Steuerkreuz links 0x1 /
    rechts 0x4 (am Click bestätigt) biegen ab, übrige freie Tasten (A/B/X/Y) gelten als „abbiegen“ ohne Seite.
    Unbekannt aufgebaute Nachrichten (A/B/X/Y) werden geloggt statt geparst – ungeprüfte Längen ließen die App abstürzen.
    Der einfache Handshake („RideOn“) reicht, die Nachrichten kommen unverschlüsselt.
  - Unbekannte Tasten und Nachrichtentypen ins Log schreiben, damit sich die Belegung am echten Gerät klären lässt.
  - **Risiko**: Click v2 braucht womöglich mehr als den einfachen Handshake (Verschlüsselung). Deshalb gibt es von
    Anfang an Ersatz: große Bildschirmtasten zum Schalten, sichtbar nur ohne verbundenen Click (Lautstärketasten
    schalten nicht – sie änderten die Musiklautstärke mit). „Tasten tauschen“ gilt für den Click.
  - **Click v2, beide Hälften verbunden:** Es sind zwei BLE-Geräte (je eigene Batterie). Die linke reicht die Tasten
    der rechten weiter, beide merken heißt also doppelte Meldungen → dieselbe Taste vom anderen Gerät innerhalb von
    200 ms wird verworfen.
- Debug-Log (letzte ~40 Zeilen) auf dem Startbildschirm, zusätzlich in `filesDir/log.txt`
  und als `Log.i` (`adb logcat -s Hausrunde`). Die App ist auch im Debug-Build nicht debugbar (ART wäre sonst rund
  viermal langsamer beim Weltaufbau), `run-as` geht daher nicht.

## 3. Simulation

- **Geschwindigkeit kommt aus der Leistung** (wie bei Zwift), nicht vom Trainer:
  `F = P / max(v, 1) − [m·g·(Crr·cos α + sin α) + ½·ρ·CdA·v²]`, Integration in 20-ms-Schritten, kein Rückwärtsrollen.
  Werte (Entwurf): Crr 0,004, CdA 0,35, ρ 1,225, Masse = Fahrer + Rad (einstellbar, 75 + 8,5 kg).
- **Virtuelle Gänge**: 24 Übersetzungen, geometrisch von 0,75 bis 5,49 (Entwurf, an Zwift angelehnt), Start Gang 12.
  Physikalische Übersetzung = Kettenblatt / Cog (Einstellungen, Entwurf 50 / 14).
- **Widerstand am Trainer** (das eigentliche Fahrgefühl):
  - v_t = Trainergeschwindigkeit (sonst aus Trittfrequenz × phys. Übersetzung × 2,1 m),
    v_v = v_t · r_v / r_p.
  - Gewünschte Kraft am Rad im virtuellen Gang: F_v = m·g·(Crr + Steigung·Schwierigkeit) + ½ρCdA·v_v²,
    am Trainer: F_t = F_v · r_v / r_p.
  - Daraus die zu sendende Steigung: g_s = F_t / (m·g) − Crr, begrenzt auf −10 … +20 %. An den Trainer geht
    **Cw = 0** (Luftwiderstand steckt schon in F_v); mit Cw 0,51 und der hohen echten Trainergeschwindigkeit kamen
    in fast allen Gängen negative Steigungen heraus → Trainer auf Minimalwiderstand, Schalten ohne Wirkung.
  - Lehnt der Trainer den Steigungsbefehl ab, steht das im HUD („Trainer lehnt Steigung ab (Code)“).
  - „Trainer-Schwierigkeit“ (Entwurf 70 %) skaliert nur das Gefühl, nicht die Geschwindigkeit.
- **Kalorien**: getretene Arbeit / 4,184 / 0,24 (Wirkungsgrad) ≈ 1 kcal je kJ, im HUD, in der TCX (`<Calories>`)
  und in der Fahrtenliste.
- Pause → Steigung 0. Fahrzeit läuft nur bei Bewegung oder Leistung.
- **Demo-Modus** ohne Trainer: 85 rpm im gewählten virtuellen Gang, Leistung aus dem Widerstand. So lässt sich
  Grafik und Schalten am Schreibtisch testen.
- Daten älter als 3 s (Leistung, Trittfrequenz) bzw. 5 s (Puls) gelten als 0.

## 4. 3D-Welt (Platzhalter, aber stimmig)

- **Gelände** in Kacheln 192 × 192 m, Raster 12 m, nur im Umkreis von ~450 m um die Strecke. Erzeugung beim Laden,
  parallel auf allen Kernen, mit Fortschrittsanzeige.
- Höhe je Punkt: Straßenhöhe aus den nächsten Streckenpunkten (weich gewichtet, Gewicht
  `exp(−(d − d_min) / max(5, 0,3·d_min))`, damit Serpentinen keine Stufen und keine verdeckte Straße erzeugen),
  0,4 m unter der Straße, flaches Bankett bis 15 m, dann Hügel aus fBm-Rauschen, die mit dem Abstand höher werden.
- Farben: Gras mit Rauschen, Schotter am Straßenrand, Fels an steilen Hängen. Einfache Kegelbäume, wo ein
  Waldrauschen es erlaubt (Abstand zur Straße ≥ 14 m).
- **Straße** als Band (7 m, Asphalt) in Stücken à 500 m, weiße Randlinien, gestrichelte Mittellinie,
  mit Polygon-Offset über dem Gelände.
- Himmel als Verlauf, Nebel passend zum Horizont (Sicht ~1,5 km), einfache Richtungsbeleuchtung.
- **Echte Sonne** (`Sun`): Stand aus Datum, Uhrzeit und Streckenstart (vereinfachte NOAA-Formel), jede Sekunde
  neu. Licht-, Umgebungs-, Horizont-, Zenit- und Wolkenfarben aus Stützstellen über der Sonnenhöhe (Nacht,
  Dämmerung, Untergang, goldene Stunde, Tag); nachts Sterne und erleuchtete Fenster. Testhilfe `files/demo_time`
  (Ortszeit in Stunden).
- **Licht am Rad** (StVZO): Scheinwerfer am Lenker, Rücklicht an der Sattelstütze (selbstleuchtend), ab der
  Dämmerung Lichtkegel mit Hell-Dunkel-Grenze und roter Schein hinter dem Rad; Rückstrahler, Pedal- und
  Speichenreflektoren, Reflexstreifen an den Reifen.
- Gezeichnet wird nur, was näher als ~1,7 km und nicht deutlich hinter der Kamera liegt. Das gilt auch für
  **Windräder** (OSM, Punkt oder Fläche, Umkreis 2 km um die Strecke, Rotordurchmesser notfalls aus der
  Typbezeichnung wie N149/E-138/V112): sie blenden mit demselben Dunst wie das Gelände durchsichtig aus. Früher waren
  sie bis 9,5 km sichtbar und schwebten, weil der Boden darunter fehlte. Ebenso Hochspannungsmasten; ihre
  Leiterseile sind halb durchsichtig und verblassen zwischen 30 und 250 m (in echt sieht man auf Distanz nur die Masten).
- **Speicher:** Die fertigen Puffer der Welt liegen außerhalb des Java-Heaps (Grenze 512 MB) in eingeblendeten,
  sofort gelöschten Dateien im Cache (`render/Arena.kt`); vorher stürzten lange Strecken mit Abzweigen ab.
- **Überhöhung** (Einstellung, Standard 2×): Strecke und Höhenmodell werden nur für die Darstellung um die tiefste
  Stelle der Strecke vertikal gestreckt (`Route.exaggerated`, `World.build(relief)`), damit Anstiege am Bildschirm so
  wirken wie draußen. Gebäude/Bäume behalten ihre Größe; Physik, HUD und Höhenprofil nutzen die echten Höhen.
- Fahrer: Rennrad und Fahrer aus Rundprofilen mit weichen Normalen (`ModelsBike`, `ModelsRider`). Budget in
  Dreiecken: Rahmen ≤ 2500, Laufrad ≤ 1400, Oberkörper ≤ 3000, Beine ≤ 1200 (jedes Bild neu, ohne Allokationen). Kamera 4,5 m dahinter, 1,9 m hoch, weich nachgeführt.
  Die Streckenposition der Kamera wird je Bild mit dem Tempo fortgeschrieben und nur weich zur Simulation gezogen
  (die rückt im unregelmäßigen 20-ms-Takt des Hauptthreads vor → sonst Rütteln bei hohem Tempo).
- **Echte Geodaten** (`geo/`), beim ersten Laden einer Strecke aus dem Netz, danach aus `filesDir/geo` bzw. `filesDir/dem`;
  ohne Netz wie bisher erfundenes Gelände:
  - **Höhen**: in NRW das amtliche DGM (Geobasis NRW, offener WCS `wcs_nw_dgm`, ohne Bäume/Gebäude) in Kacheln
    2 × 2 km mit 8-m-Raster (UTM 32 über Krüger-Reihen, GeoTIFF float32/LZW mit eigenem Leser `Tiff`), Cache
    `filesDir/dgm_nrw`. Sonst Terrarium-Kacheln (AWS Open Data, SRTM, Zoom 13, ~12 m) als PNG via `BitmapFactory`.
    In Niedersachsen das DGM1 des LGLN (OpenGeoData, S3-Speicher `dgm1.s3.eu-de.cloud-object-storage.appdomain.cloud`):
    1-km-Kacheln je Befliegungslos (`L1603/Vollkacheln/dgm1_32_559_5827_1_ni_2016.tif`, an Losgrenzen auch
    `Randkacheln`). Ohne Gesamtindex: je Kachelspalte (Ostwert km) alle Lose per S3-Auflistung abfragen, Ergebnis
    unter `filesDir/dgm_ni/spalte_*.txt` (180 Tage). Geladen wird nur die eingebaute 2-m-Übersicht des GeoTIFF
    (Bereichsabfrage, LZW, ~0,9 MB/km²), Vollkachel vor Randkachel, Lücken aus weiteren gefüllt, auf 8 m gemittelt.
    Abweichung Streckenhöhe − Modell (Streuung): DGM NRW ~1–1,5 m, DGM NI ~0,8 m (Maschsee), SRTM ~3–5 m.
    Gelände = Höhenmodell + Versatz (aufgezeichnete Streckenhöhe − Modell, nur über ±20 m geglättet – der Versatz
    schwankt, weil SRTM Bäume/Dächer mitmisst; großräumig geglättet entstehen falsche Hänge neben der Straße).
    Unter der Fahrbahn: Höhe des nächsten Streckenstücks − 0,15 m (nicht das gewichtete Mittel, das liegt auf
    Kuppen zu tief), eben bis 12 m neben dem Fahrbahnrand, dann 15 m Übergang. Auf Brücken (OSM) zählt das Modell
    nicht für den Versatz. Steigung und Widerstand kommen weiter aus der aufgezeichneten Höhe.
  - Fahrbahn mit echten Flächennormalen (pauschal (0, 1, 0) wird an Anstiegen über Kamerahöhe als Unterseite
    schattiert → schwarze „schwebende“ Platte) und kleiner Böschung an den Rändern; Tiefenversatz nur konstant
    (der neigungsabhängige Anteil lässt die Straße in der Ferne durch Kuppen scheinen).
  - **Straßen**: OSM über Overpass (overpass-api.de, Ersatz overpass.private.coffee). Korridor ±550 m als
    500-m-Raster, je Zeile zu Rechtecken zusammengefasst (Umkreis um die Linie ist für die Server zu teuer).
    Ohne Einfahrten, Parkplatzgassen, Tunnel, Fußwege.
  - **Straßennetz** (Umbau, Details in `UMBAU.md`): `RoadGraph` aus den OSM-Wegen; die Strecke wird per
    Map-Matching (`Match`, HMM/Viterbi) auf das Netz gelegt und läuft dann alle 5 m auf der OSM-Mitte (Art, Breite,
    Brücke aus dem befahrenen Weg; Lücken ohne Weg und Sprünge zwischen unverbundenen Wegen als schmaler Weg).
    Ohne Kartendaten bleibt die Aufzeichnung. Straßenhöhen für das ganze Netz aus dem DGM (`RoadHeights`), ein
    Straßennetz zeichnet alle Kanten (`Roads`: Kreuzungen aus der Topologie, durchgehende Straße neigt sich zu
    abfallend einmündenden Wegen), das Gelände passt sich allen Straßen an (`Ground`: Damm 1:1,5, Einschnitt 1:1,
    an Straßen auf 3 m verfeinert; zwischen Einschnitt der tieferen und Damm der höheren Straße linear). Wo das
    3-m-Netz einen Weg um ≥ 50 cm unterschreitet (bis 150 m neben der Strecke), zeichnet `Roads` einen schrägen
    Böschungsstreifen bis unter das Netz, mit Endkappen, in Bodenfarbe marmoriert. Gleise und Bäche zeichnet `World.Net`; Bäume halten Abstand zu allen Wegen.
  - **Darstellung der Strecke** (`Route.laned`): rechte Spur je Weg, Ecken als Bogen (höchstens bis 0,3 m vor den
    Fahrbahnrand), Fahrer auf einem Catmull-Rom-Spline durch die Punkte mit Richtung aus dessen Tangente; Physik,
    Profil und Export bleiben auf der Wegmitte. Der Fahrer wird relativ zu seiner Lage gezeichnet (Genauigkeit weit
    vom Ursprung).
  - **Wald und Wasser** (`Areas`): OSM `landuse=forest`, `natural=wood|water`, `waterway=riverbank`, Multipolygone
    (Ringe aus den Mitgliedswegen zusammengesetzt, gerade-ungerade-Regel), Flüsse/Kanäle als Linien mit Breite.
    Je Geländekachel per Scanline in ein 4-m-Raster: Wald → Waldboden und dichte Bäume, Wasser → keine Bäume;
    außerhalb vereinzelte Bäume. Eigene Overpass-Abfrage und Cache (`…_areas_v1.json`).
  - **Wasserspiegel** (`Water`): je Gewässer eine ebene Fläche (4-m-Netz je Kachel). Höhe = 20-%-Quantil der
    Geländehöhe am Ufer im Umkreis von 300 m, minus 0,4 m (See) bzw. 1,1 m (Fluss/Kanal: `waterway=riverbank`,
    `water=river|canal|…` oder Linie), auf 64-m-Raster bilinear (Flüsse fallen ab, stetig über Kacheln); an der
    Strecke höchstens knapp unter dem Gelände dort. Uferlinie: vorzeichenbehafteter Abstand zum Ufer in der
    Vertexmaske, der Shader verwirft < 0. Das Absenken steckt in `World.height()` (gilt also auch für Bänke,
    Bäume, Wege): im Wasser unter den Spiegel, bei Flüssen auch bis 4 m außerhalb (12-m-Raster, sonst ragt es in
    schmale Flüsse), bei Seen außen nur sanft angeglichen; nicht an der Strecke. Shader: Wellennormale aus drei wandernden Rauschlagen (Stärke nach Wind, in der
    Ferne glatt), Himmel per Fresnel gespiegelt, Sonnenglitzern.
  - Brücken der Strecke ohne Böschung, Gelände darunter ≥ 2 m tiefer.
  - **Gebäude** (`Buildings`): OSM `building=*` im 350-m-Korridor, je Grundriss ein gedrehtes Rechteck
    (Ausrichtung aus den Kantenrichtungen, L-Formen auf die echte Fläche verkleinert). Höhe aus
    `building:levels`/`height`, sonst nach Art (Haus, Garage, Scheune, Halle, Block); Erdgeschoss an der höchsten Ecke (am Hang talseitig höherer Sockel); Satteldach mit Überstand
    oder flach; Dachkantenbretter, Vordach an etwa jeder zweiten Haustür, Schleppgauben auf manchen hohen Dächern
    (höchstens ~50 Dreiecke je Haus, keine Detailstufen).
    Kirchen (`LandChurches`): Turm mit Gesimsen, Schallöffnungen, Uhren und je Kirche anderem Helm (≤ 500 Dreiecke);
    Schiff ohne Wohnhausfenster, mit Spitzbogenfenstern und Strebepfeilern (≤ 200). Farben nach Art/Zufall (Putz, Klinker; Ziegel, Anthrazit). Gebäude über der Strecke entfallen,
    keine Bäume in Gebäuden. Walmdach (OSM `roof:shape`, sonst bei ~30 % der Wohnhäuser), Schornsteine.
    Fenster, Türen, Sockel, Ziegel, Wellblech, Bretter zeichnet der Shader aus Fassadenkoordinaten
    (Attribut 4, nur im Hauspuffer: u/v/Wandlänge in 1/64 m + Code für Art, Geschosse, Tür, Rahmenfarbe);
    in der Ferne zum Mittelwert ausgeblendet. Abfrage in Abschnitten à 10 km Strecke
    (`…_buildings_v2_<k>.json`, fehlende werden beim nächsten Mal nachgeladen), Lesen als Stream (`JsonReader`).
  - **Bäume** (Dreiecke nah/mittel/fern höchstens: Fichte 102/20/5, Laubbaum 252/32/10): Fichte mit sternförmigen
    Astquirlen, Laubkrone als zerklüftete Schale aus spitzen Büscheln; weiche Kronennormalen, eingebackene Verschattung, Laubrauschen und Gegenlicht im Shader,
    Drehung/Wuchs je Instanz; Kacheln ab 420 m mit einfachem Modell (gleiche Zahl Draw Calls).
  - **Kleine Abfragen** (Windräder, Ampeln/Leitungen/Hecken, Ortsnamen) werden nach 7 Tagen neu geholt (ein
    Durchgang über die Server ohne Pause); klappt das nicht, bleibt der alte Stand. Große Abfragen (Straßen,
    Gebäude, Wald, Felder) bleiben, bis man den Cache löscht.
  - **Eigener Overpass-Server** (Einstellung „Kartendaten“), z. B. im Heimnetz (`server/overpass/`, Docker,
    Niedersachsen/Bremen/NRW); wird zuerst gefragt, öffentliche Server (overpass-api.de, kumi.systems,
    private.coffee) als Ersatz.
  - **Bahn** (`railway=rail|light_rail|narrow_gauge`, ohne Tunnel/Abstellgleise): Schotterbett, Schwellen, Schienen als
    Bänder im Wegenetz, Höhe aus dem Höhenmodell über ±50 m geglättet (Damm/Brücke wie bei Straßen), Oberleitung
    (`electrified=contact_line`) mit Masten alle ~55 m. Keine Züge. Kreuzt ein Gleis die Strecke: Schienen über die
    Fahrbahn, Andreaskreuz je Richtung, Halbschranke (hochgeklappt) bzw. Blinklicht laut `crossing:barrier`/`crossing:light`.
  - **Bäche/Gräben** (`waterway=stream|ditch|drain`, ohne Durchlässe) als schmale Wasserbänder auf dem Gelände.
  - **Flächen** zusätzlich: Wohngebiet/Friedhof/Kleingärten (Rasen, mehr Gartenbäume), Gewerbe (Schotter/Pflaster),
    Steinbruch (heller Fels), Gebüsch und Heide (Sträucher). Maske je Zelle 16 Bit.
  - **Niederspannung** (`power=minor_line`): Holzmasten mit Querträger, Zwischenmasten bei Spannweiten > 45 m.
  - **Am Wegrand**: Bushaltestellen (`shelter=yes` → Wartehäuschen, sonst Schild), Bänke, Schutzhütten, Wegkreuze,
    Bildstöcke. Richtung aus `direction`, sonst zum nächsten Weg; Haltestellen an den Fahrbahnrand.
  - **Markierungen** auf der Strecke (nur Asphalt): Zebrastreifen; an `give_way` nur das Schild (keine Haifischzähne,
    in DE unüblich), für die Richtung, in der zuerst ein quer kreuzender Weg kommt.
  - **Läden, Tankstellen, Parkplätze**: Hallen mit `shop`-Punkt oder auf `landuse=retail` bekommen eine Ladenfront
    (helle Wand, Glasfront zur Seite mit Parkplatz davor). `amenity=parking` (ebenerdig) und Tankstellenflächen als
    Asphalt. `building=roof`/`carport` als Dach auf Stützen. Tankstelle: kartiertes Dach bekommt Zapfsäulen-Inseln,
    sonst ein Dach längs der Straße; dazu ein Preismast. Gebäuderechtecke haben die echte Grundfläche.
  - **Haltestellen** richten sich nur nach Fahrbahnen; liegt der Knoten auf der Straße, steht sie gegenüber der
    gleichnamigen. Ist das Wartehäuschen als Fläche kartiert, steht dort das Häuschen, am Knoten nur das Schild.
    Häuschen auf der Strecke (z. B. Radweg) rücken nach außen.
  - **Straßenname** im HUD (`name`, sonst `ref`, sonst Wegart), Radrouten (`route=bicycle`, wichtigste zuerst) als
    Beschriftung.
- Später denkbar: Tretanimation.

## 5. Bedienung

- **Startbildschirm**: Geräte (Suchen, verbinden, langes Tippen = vergessen, Status je Gerät), Strecken (Importieren,
  Liste mit km und Höhenmetern, Tippen = losfahren, langes Tippen = löschen), Einstellungen (Gewicht Fahrer/Rad,
  Kettenblatt, Cog, Schwierigkeit, Schalttasten tauschen), Log.
- **Fahrt** (quer, Bildschirm bleibt an, Vollbild): oben Kacheln Leistung, Trittfrequenz, Puls, Tempo, Steigung,
  Gang; darunter Strecke gefahren/gesamt, Zeit, Höhe; unten Höhenprofil mit Position; ohne verbundenen Click
  links unten „+“/„−“ zum Schalten; rechts Pause und Ende.
- **Straßenhöhe aus dem DGM** (`geo/Elevation.kt`): nach dem Einpassen bekommt die Strecke (und jeder Abzweig) die
  Höhe des amtlichen DGM (NRW/NI) an der Mittellinie, ±10 m geglättet; Steigung daraus. Die Aufzeichnung zählt nur
  noch dort, wo es keins gibt (Brücken ±10 m, außerhalb), verschoben um den Versatz zum DGM (über Lücken linear).
  Grund: zwei Durchfahrten derselben Stelle wichen um Meter ab (Gelände folgt der tieferen → Damm), und die stark
  geglättete GPS-Höhe kannte keine Mulden. In Senken liegt das Gelände neben der Straße so viel tiefer, wie die
  Fahrbahn bis ±15 m unter ihre Sehne fällt (`RouteIndex.sag`), sonst sticht das 12-m-Netz durch den Asphalt.
- **Abzweige** (`route/Branches.kt`): Beim Laden werden die anderen Strecken (in der Projektion der gewählten) über
  die Geometrie abgeglichen: „auf der Strecke“ = näher als 25 m in gleicher Richtung (auch rückwärts gefahren).
  Abseits-Stücke ≥ 500 m, die nach vorn zurückkehren oder heimführen und wirklich woanders verlaufen (> 80 m), sind
  Kandidaten. Gewählt: beste Abkürzung, beste Verlängerung, dann nach Längenunterschied (≥ 1,5 km); höchstens 4,
  Gabelungen ≥ 500 m auseinander, keine zwei über dieselben Straßen, zusammen ≤ 60 km und Welt ≤ 130 km.
  - Kartendaten für Strecke + Abzweige zusammen (anderer Cache als ohne). Abzweige werden mit 50 m Überlappung
    eingepasst und dort geschnitten, wo sie die Mittellinie der Strecke um > 6 m verlassen (nur gegen die Strecke um
    Gabelung/Rückkehr geprüft: Runden kommen über Straßen vom Anfang zurück). Höhe linear an beide Enden angeglichen.
  - Weltgeometrie = Strecke + Abzweige als Teile einer `Route` (`parts`, ohne Stück über die Lücke); Abzweig-Fahrbahn
    2 cm tiefer (an der Gabelung gewinnt die Strecke). Die gefahrene Strecke ist eine Folge von Ausschnitten daraus
    (`Detours.plan`), Sim/Renderer/Profil/Halte/Straßennamen wechseln beim Abbiegen; bis zur Gabelung deckungsgleich.
    Gleiche Bezugshöhe für die Überhöhung von Welt und Strecke. Streckenstücke werden nach Lage gezeichnet.
  - Hinweis 400 m vorher auf der Seite des Abzweigs (Art, Ort, ±km, Anstieg gegenüber der Strecke); Click ←/→,
    freie Taste oder Antippen = abbiegen, nochmal = abwählen (bis zur Gabelung), Gegenrichtung = ablehnen.
    Einstellung „Abzweige aus anderen Strecken“.
- **Diagnose**: Pause im Demo-Modus schreibt einen Höhenschnitt (quer ±30 m, 150 m voraus) ins Log.
- **Ende**: speichern als **TCX** (Leistung, Puls, Trittfrequenz, Tempo, Position) unter `Download/Homeloop/`
  → lässt sich zu Strava/Garmin hochladen (dort als virtuelle Fahrt markieren). FIT-Export eventuell später.
- **Strava-Upload** (`Strava.kt`): eigene API-App des Nutzers (strava.com/settings/api, Einzelnutzer-Modus, keine
  Freigabe durch Strava nötig), „Authorization Callback Domain“ = `localhost`. Client-ID/-Secret in den Einstellungen.
  OAuth über `oauth/mobile/authorize` (öffnet die Strava-App), Rücksprung `hausrunde://localhost/strava`,
  Scope `activity:write,read`; Token-Erneuerung automatisch. Nach „Speichern“ landet die TCX in `filesDir/upload/`,
  wird per `POST /uploads` hochgeladen, bis zur fertigen Aktivität abgefragt und dann per `PUT /activities/{id}`
  auf `sport_type = VirtualRide` gesetzt. Fehlgeschlagene Uploads bleiben liegen und werden beim nächsten Start
  bzw. über „Jetzt hochladen“ erneut versucht; Duplikate gelten als erledigt.

## 6. Trainings

Strukturierte Trainings wie bei Zwift, ohne Strecke: eigener Bildschirm mit großen Zahlen und Trainingsgrafik, der
Widerstand folgt dem Trainingsplan (ERG).

### Stufe 1: ERG, FTP, Rampentest (gebaut, erster Test auf dem Rad am 30.11.2026; Trainingsbildschirm noch nicht auf dem Rad erprobt)

Reiter „Training“ (`MainTraining.kt`), Ablauf in `workout/RampTest.kt`, Bildschirm in `WorkoutActivity.kt`. Physik und
Aufzeichnung laufen auf einer gedachten flachen Strecke; die TCX-Datei enthält weder Position noch Höhe. Die Uhr
steht ohne Leistungsdaten vom Trainer. Testhilfe im Demo-Modus: `files/demo_ramp` „Zeitraffer Höchstleistung“ (z. B.
`20 145`).

Grafik (`ui/WorkoutChart.kt`, Daten `workout/WorkoutData.kt`): Soll-Stufen in Zonenfarben, Leistung und Puls. In
„Fahrten“ als Bild ansehen, speichern (und in Strava von der Aktivität aus anhängen) oder teilen (`Workouts.kt`, Pictures/Homeloop/) – Strava nimmt über die API keine Bilder an.

- **ERG** über FTMS `Set Target Power` (`0x05` + Watt sint16). Beim Verbinden `Fitness Machine Feature` 0x2ACC
  (Target-Setting-Bit 3 = Leistung) und `Supported Power Range` 0x2AD8 lesen und loggen. Senden wie bei der
  Steigung: höchstens 1× pro Sekunde, nur der neueste Wert; nach Wechsel zurück zur Steigung sofort neu senden.
  Ablehnung im HUD anzeigen. Ob der D100 ERG kann und wie niedrig er regeln kann → am Gerät prüfen.
- **FTP** als Einstellung (W). Vorbelegung 200.
- **Rampentest:** 5 min Einfahren bei 50 W, dann ab 100 W jede Minute +20 W.
  Ende per Knopf oder automatisch, wenn 10 s lang die Trittfrequenz < 50 (nur, wenn eine gemessen wird) oder die Leistung < 80 % vom Soll ist.
  Danach 5 min Ausfahren. FTP = 75 % des besten gleitenden 60-s-Mittels; Vorschlag anzeigen, Übernehmen bestätigen.
- **Demo-Modus:** getretene Leistung = Soll (mit etwas Streuung), Testende über den Knopf.

### Stufe 2: Trainings (gebaut, noch nicht auf dem Rad erprobt)

Ablauf in `workout/Training.kt`, Trainings in `workout/Library.kt`. Gemeinsamer Bildschirm `SessionActivity.kt`,
darauf `WorkoutActivity.kt` (Rampentest) und `TrainingActivity.kt`.

- Modell: Training = Liste von Blöcken (Dauer, % FTP von–bis für Rampen, optional Hinweis zur Trittfrequenz, ERG oder
  frei). Fest eingebaut: Regeneration, Grundlage, Tempo, Kraftausdauer, Sweet Spot 3×12, Schwelle 2×20, Over-Unders,
  30/30, VO2max 5×4, Sprints. Je mit Ein- und Ausfahren. ERG nie unter 50 W.
- Sprintblöcke sind **frei** (flache Steigung, mit Schalten), weil ERG zu träge regelt.
- **Absturzschutz:** Trittfrequenz 3 s < 50 → Soll auf 50 % FTP, bei > 70 wieder über 10 s hochfahren. Ohne
  Trittfrequenzsensor: Leistung 5 s unter der Hälfte vom Soll (nach Sprüngen 8 s Schonfrist), zurück, sobald 3 s
  wieder 70 % des gesenkten Solls anliegen.
- Click +/−: in ERG-Blöcken Intensität ±5 % (70–130 %), in freien Blöcken schalten. Andere Taste bzw. Knopf: Block
  überspringen (höchstens alle 2 s). Dieselben Funktionen als Knöpfe auf dem Bildschirm.
- **Anzeige:** wie beim Rampentest, dazu Restzeit im Block und nächster Block. Hinweistöne vor dem Blockwechsel.
- Das Training endet nach Zeit. Pause hält die Trainingsuhr an.
- Reiter „Training“: Liste mit Dauer und Profil, Antippen startet.

### Später

- Import von `.zwo`-Dateien (XML), eigene Trainings.

## Reihenfolge

1. Gerüst baut und startet auf dem Handy (leerer Startbildschirm).
2. Strecken importieren + Kennzahlen anzeigen (GPX, FIT).
3. Fahrt im Demo-Modus mit 3D-Welt und HUD.
4. BLE: Puls, dann Trainer lesen, dann Trainer steuern.
5. Zwift Click (am echten Gerät mit Log klären).
6. TCX-Export.
7. Feinschliff Fahrgefühl: Schwierigkeit, Gänge, Masse des Trainermodells am echten D100 abgleichen.

## Offene Punkte / Entwürfe

- Spricht der D100 sauber FTMS-Simulation, und mit welcher Masse rechnet er intern? (→ am Gerät testen)
- Welche Click-Version ist es (v1 oder v2), und reicht der einfache Handshake?
- Zähnezahl des Zwift Cog und eigenes Kettenblatt eintragen.
- Alle Zahlen oben (Gänge, CdA, Crr, Schwierigkeit, Geländeparameter) sind Startwerte zum Ausprobieren.

## Stand

- Gradle-Gerüst, Wrapper, Manifest und `app/build.gradle.kts` liegen an, Quellcode fehlt noch. Noch nicht gebaut.

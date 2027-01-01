![PV Control: App und Widget für deine Sungrow-PV-Anlage](docs/bilder/kopf.png)

# PV Control

PV Control zeigt die Werte deiner Sungrow-Photovoltaikanlage aus iSolarCloud auf dem Android-Handy: in der App, als Widget auf dem Startbildschirm und in Android Auto.

**[⬇️ Aktuelle Version herunterladen (APK)](https://github.com/Onuaslan/isolar-widget/releases/download/latest/pv-widget.apk)**
Am Handy antippen und die Installation aus unbekannten Quellen erlauben. Benötigt Android 8 oder neuer.

## Die App

![Drei Ansichten der App: Jetzt und Prognose, Erträge, Ersparnis](docs/bilder/app.png)

- **Gerade:** PV-Leistung, Hausverbrauch, Akkustand und Netz auf einen Blick
- **Sonnen-Prognose:** erwarteter Ertrag für heute und die nächsten zwei Tage, mit Spanne aus mehreren Wettermodellen
- **Wasch-Empfehlung:** sagt dir, ob du jetzt waschen oder lieber warten solltest. Liefert die Anlage gerade genug, zählt das mehr als der Wetterbericht
- **Erträge:** Tagesverlauf sowie Woche, Monat und Jahr im Vergleich zum Vorjahr
- **Ersparnis:** gespartes Geld nach deinen eigenen Strompreisen

## Die Widgets

![Widgets in den Größen 4×3, 2×2 und 4×2, dunkel und hell](docs/bilder/widgets.png)

- **Ampel:** Grün heißt viel Überschuss oder der Akku lädt, Gelb wenig oder kein Überschuss, Rot Strom aus Netz oder Akku
- **Autarkie und Eigenverbrauch** von heute
- **Kurven** für Erzeugung und Verbrauch
- **↻** holt sofort neue Werte

## Unterwegs und im Haus

![Aufgeklapptes Handy, Android Auto und die Verbindung zu WP Control](docs/bilder/mehr.png)

- **Faltbare Handys und Querformat:** zwei Spalten nebeneinander
- **Android Auto:** alle wichtigen Werte als Kacheln
- **Live-Werte zu Hause:** Ein Tipp auf ↻ liest den Wechselrichter auf Wunsch direkt im WLAN aus (WiNet-Modul), sonst kommen die Werte aus iSolarCloud
- **WP Control:** meldet PV-Überschuss an die App WP Control, damit die Wärmepumpe Warmwasser macht
- **Hinweise:** Akku voll, Akku fast leer oder viel Überschuss, dazu eine Schnellkachel
- **Hell und Dunkel** mit mehreren Farben

Alle Bilder zeigen Beispielwerte.

## Einrichten

Du brauchst eine Sungrow-Anlage mit iSolarCloud-Konto und eine eigene Developer-App bei Sungrow.

1. Im [iSolarCloud Developer Portal](https://developer-api.isolarcloud.com/) anmelden und unter „Applications“ eine App anlegen. OAuth2.0 auf **Ja**, Redirect-URL: `isolarwidget://oauth`
2. Auf die Freigabe durch Sungrow warten.
3. In PV Control „Einstellungen & Zugang“ öffnen und die **Authorize-URL** aus dem Portal einfügen. Region und Application-ID werden daraus übernommen.
4. **Appkey** und **Secret Key** eintragen, „Bei iSolarCloud anmelden“ antippen und die Anlage auswählen.
5. Widget auf den Startbildschirm legen.

Die Region muss zu dem Server passen, auf dem dein iSolarCloud-Konto liegt (in Europa meist „Europa“).

**Aktualisierung:** Solange die Anlage erzeugt, kommen alle 5 Minuten neue Werte, sonst alle 15 und nachts alle 30 Minuten. Auf Honor-Handys dafür in den Einstellungen unter Akku → App-Start → PV Control „Manuell verwalten“ wählen und alle Schalter einschalten.

## Datenschutz

Zugangsdaten bleiben verschlüsselt auf deinem Gerät. Keine Werbung, kein Tracking, keine eigenen Server. Für die Prognose fragt die App Open-Meteo mit deinem gerundeten Standort ab. Mehr dazu in der [Datenschutzerklärung](docs/datenschutz.md).

<details>
<summary><b>Für Entwickler</b></summary>

Kotlin, Jetpack Compose, Glance (Widgets), WorkManager, Retrofit/OkHttp, DataStore, Car App Library. minSdk 26, targetSdk 36.

Widgets und Android Auto lesen nur den lokalen Zwischenspeicher, den Abruf erledigt der Hintergrunddienst.

| Ordner | Inhalt |
|---|---|
| `data/` | iSolarCloud-API, Anmeldung, Zwischenspeicher, Prognose, Heimnetz |
| `logic/` | Ampel, Wasch-Empfehlung, Prognose, Hinweise (ohne Android, mit Tests) |
| `ui/` | App-Oberfläche und Widgets |
| `auto/` | Android Auto |
| `live/`, `worker/` | Live-Modus, Hinweise, Hintergrund-Abruf |
| `link/` | Verbindung zu WP Control |

Bauen: Projekt in Android Studio öffnen oder `gradle :app:assembleDebug`. Tests: `gradle :app:testDebugUnitTest`. GitHub Actions baut bei jedem Push APK und Play-Bundle.

</details>

---

PV Control ist ein privates Projekt und keine App von Sungrow. iSolarCloud ist eine Marke der Sungrow Power Supply Co., Ltd. Wetterdaten: [Open-Meteo.com](https://open-meteo.com/) (CC BY 4.0).

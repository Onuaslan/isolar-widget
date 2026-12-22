# Datenschutzerklärung für „PV Control“

Stand: 28.11.2026

PV Control zeigt die Werte deiner eigenen Photovoltaik-Anlage aus dem Sungrow-Portal iSolarCloud an (App, Homescreen-Widgets, Android Auto). PV Control ist ein privates Projekt und **keine App von Sungrow**. iSolarCloud ist eine Marke der Sungrow Power Supply Co., Ltd.

## Welche Daten verarbeitet werden

| Daten | Zweck | Wo gespeichert |
|---|---|---|
| Zugangsdaten deiner iSolarCloud-Developer-App (Appkey, Secret Key, Application-ID) | Verbindung zu iSolarCloud | nur auf deinem Gerät, verschlüsselt |
| Optional: Adresse, Benutzer und Passwort deines Wechselrichter-Moduls im Heimnetz | Messwerte zu Hause direkt auslesen (nur lesend) | nur auf deinem Gerät, verschlüsselt |
| Anmelde-Token (OAuth) von iSolarCloud | Abruf deiner Anlagendaten ohne erneute Anmeldung | nur auf deinem Gerät, verschlüsselt |
| Anlagen-ID und Anlagenname | Auswahl deiner Anlage | nur auf deinem Gerät |
| Messwerte (z. B. PV-Leistung, Verbrauch, Akkustand, Netzbezug, Tageswerte, Tagesverlauf) | Anzeige in App, Widgets und Android Auto | als Zwischenspeicher nur auf deinem Gerät |

## Weitergabe

- Die App verbindet sich ausschließlich mit den Servern von iSolarCloud (Sungrow) in der von dir gewählten Region, verschlüsselt über HTTPS. Dort gilt die Datenschutzerklärung von Sungrow. Schaltest du „Zu Hause direkt auslesen“ ein, verbindet sie sich zusätzlich verschlüsselt mit dem Modul an deinem Wechselrichter, ausschließlich in deinem eigenen Heimnetz.
- Es gibt **keine eigenen Server**, **keine Werbung**, **keine Analyse- oder Tracking-Dienste** und keine Weitergabe an Dritte.
- Der Entwickler erhält keine deiner Daten.

## Löschen

- „Abmelden“ in den Einstellungen der App löscht Anmelde-Token, Anlagenauswahl und zwischengespeicherte Werte.
- Deinstallieren der App oder „Speicher/Daten löschen“ in den Android-Einstellungen entfernt alle Daten einschließlich der Zugangsdaten vom Gerät.
- Eine Datensicherung in die Google-Cloud ist abgeschaltet.

## Berechtigungen

- Internet und Netzwerkstatus: zum Abrufen der Werte von iSolarCloud.
- Liste installierter Apps (nur Start-Apps): damit ein Tipp aufs Widget die iSolarCloud-App öffnen kann. Diese Information verlässt das Gerät nicht.

## Kontakt

Fragen zum Datenschutz an die in Google Play angegebene Entwickler-E-Mail-Adresse oder über https://github.com/Onuaslan/isolar-widget/issues.

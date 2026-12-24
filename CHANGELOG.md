# Changelog

Was sich für die Nutzer der App ändert. Neue Einträge kommen unter „Unreleased“. Beim Release bekommt der Abschnitt automatisch Version und Datum.

## Unreleased

### Neu

- Nach dem Scannen gibt es eigene Felder für Dokumentdatum, Art und Absender. Die App füllt sie mit dem, was sie erkennt, und du kannst jedes einzeln ändern oder leeren. Der Name setzt sich daraus zusammen. Gibst du einen eigenen Namen ein, bleibt er, bis du ihn zurücksetzt
- Datum, Art und Absender werden mit dem Dokument gespeichert, auch wenn du es umbenennst. Bei deinen bisherigen Dokumenten sind Art und Absender leer
- Unter „Details bearbeiten“ kannst du jetzt neben dem Dokumentdatum auch Art und Absender ansehen, ändern und leeren, zum Beispiel um ältere Dokumente zu ergänzen. Der Dateiname bleibt dabei gleich
- Die Felder für Art und Absender bieten eine Auswahl an, die beim Tippen kürzer wird: die üblichen Arten und alles, was du bei deinen Dokumenten schon verwendest. Du kannst weiterhin auch etwas anderes eingeben. Groß- und Kleinschreibung übernimmt die App vom vorhandenen Eintrag
- Die App lernt Absender: Trägst du nach dem Scannen einen Absender ein oder korrigierst ihn, schlägt sie ihn beim nächsten Dokument mit derselben USt-IdNr., IBAN oder Webadresse selbst vor. Unter dem Feld steht, woran sie ihn erkannt hat, oder dass du den Vorschlag prüfen solltest. Alles Gelernte bleibt auf dem Handy und außerhalb von Cloud-Backups
- Ersetzt du einen gelernten Absender, den die App vorschlägt, unterscheidet sie zwei Fälle: Passt alles, woran sie ihn erkennt, auch zu diesem Dokument, benennt sie ihn um. Sonst merkt sie sich beide und achtet nicht mehr auf das, was beide gemeinsam haben, zum Beispiel deine eigene IBAN auf einer Lastschrift. Schon gespeicherte Dokumente behalten ihren Absender
- In den Einstellungen siehst du unter „Gelernte Absender“, welche Absender die App gelernt hat und woran sie sie erkennt. Falsche kannst du dort löschen. Deine Dokumente bleiben dabei unverändert
- In den Einstellungen kannst du unter „Darstellung“ wählen, ob die App hell oder dunkel ist. Ohne Auswahl richtet sie sich weiter nach deinem Handy

### Behoben

- Ist dein Handy dunkel eingestellt, blitzt die App beim Start nicht mehr hell auf

## 1.3.0 - 2026-12-24

### Neu

- Die App gibt es jetzt auf Deutsch und Englisch. Sie richtet sich nach der Sprache deines Handys. In den neuen Einstellungen, oben rechts über das Zahnrad, kannst du die Sprache auch selbst wählen

### Geändert

- Der Tab „Library“ heißt jetzt „Dokumente“
- Die installierte Version steht jetzt in den Einstellungen statt im Tab „Ordner“

### Behoben

- Die App stürzt nicht mehr ab, wenn du das Handy drehst, während sich der Scanner öffnet

## 1.2.0 - 2026-12-24

### Neu

- Nach dem Scannen erkennt die App, wann ein Dokument ausgestellt wurde, und trägt das als Dokumentdatum ein. Das passiert nur auf dem Handy, und du kannst das Datum vor dem Speichern ändern
- Nach dem Scannen schlägt die App einen Namen aus dem Inhalt vor, zum Beispiel „2026-12-03 Rechnung Stadtwerke Berlin“. Auch das passiert nur auf dem Handy. Erkennt sie nichts, bleibt es beim Namen mit der Scanzeit

### Geändert

- Erkennt die App nach dem Scannen kein Datum, bleibt das Dokumentdatum leer. Bisher stand dort das heutige Datum
- Die App hat keinen Internetzugriff mehr und kann deine Dokumente nirgendwohin senden
- Dokumentnamen, Dokumentdaten und Ordnerfarben landen nicht mehr im Google-Cloud-Backup. Bei der direkten Übertragung auf ein neues Handy ziehen sie weiterhin mit um
- Die App braucht jetzt mindestens Android 13. Auf älteren Handys lässt sich diese Version nicht installieren

### Behoben

- Ein Scan geht nicht mehr verloren, wenn die App beim Zurückkehren aus dem Scanner noch das Archiv lädt

## 1.1.0 - 2026-12-23

### Neu

- Die installierte Version steht jetzt unten im Tab „Folders“

## 1.0.0 - 2026-12-23

### Neu

- Dokumente mit der Kamera scannen oder aus der Galerie übernehmen und als PDF speichern
- Ein eigenes Archiv auf dem Handy wählen und PDFs dort in Ordnern ablegen
- Ordner mit Farben kennzeichnen
- Dokumente umbenennen und löschen
- Dokumenten ein Datum geben
- Nach Titel, Ordner und Datum suchen und die Liste sortieren

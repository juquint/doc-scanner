# Changelog

Was sich für die Nutzer der App ändert. Neue Einträge kommen unter „Unreleased“. Beim Release bekommt der Abschnitt automatisch Version und Datum.

## Unreleased

### Neu

- Deine Dokumente siehst du jetzt direkt in der App: Ein Tipp öffnet das PDF, ohne dass du in eine andere App wechselst. Dort kannst du es auch umbenennen, seine Details bearbeiten und es löschen
- Findet die Suche ein Dokument über seinen Text, öffnet es sich auf der Seite des Treffers
- Dokumente kannst du jetzt in einen anderen Ordner verschieben, aus der Liste und aus dem geöffneten Dokument. Datum, Art und Absender bleiben dabei erhalten
- Dokumente kannst du jetzt teilen, aus der Liste und aus dem geöffneten Dokument
- Mehrere Dokumente kannst du jetzt auf einmal teilen, verschieben oder löschen: Halte eines in der Liste gedrückt oder wähle „Auswählen“ in seinem Menü und tippe dann die anderen an. Das gestrichelte Quadrat oben wählt alles aus, was Suche und Filter gerade zeigen
- Dein Backup kannst du jetzt am PC durchsuchen: Die App legt am Backup-Ort die Seite DocScanner.html neben deine PDFs. Öffne sie zum Beispiel über das Netzlaufwerk im Browser. Du findest Dokumente wie in der App über Suche, Ordner, Art, Absender und Datum und öffnest sie mit einem Klick, nur im Text der Dokumente sucht sie nicht. Die Seite zeigt nur an und ändert nichts, und sie braucht kein Internet. Hast du schon ein Backup, entsteht sie nach dem Update, sobald du die App öffnest
- PDFs, die du schon auf dem Handy hast, legst du jetzt auch in deinem Archiv ab: Tippe auf „PDF importieren“ über „Scannen“ und wähle eine oder mehrere Dateien aus, oder teile PDFs aus einer anderen App, zum Beispiel aus einer E-Mail, mit DocScanner. Mehrere legst du nacheinander ab, und jedes beginnt mit dem Ordner, in den das vorige kam. Du kannst einzelne überspringen oder alle übrigen abbrechen. Datum, Art, Absender und Name schlägt die App wie nach dem Scannen vor. Im Dialog siehst du die erste Seite klein, ein Tipp vergrößert sie. Ein PDF mit Passwort oder Schaden kannst du trotzdem speichern. Die Originale bleiben, wo sie sind

### Geändert

- Beim Speichern eines Scans lässt die App Zeichen weg oder ersetzt sie, die Netzlaufwerke nicht erlauben: Aus „Rechnung 12:30?“ wird „Rechnung 12-30“
- Eine andere PDF-App, zum Beispiel zum Drucken oder Unterschreiben, erreichst du über „In anderer App öffnen“ im Menü des Dokuments
- Kommst du aus einem Dokument oder den Einstellungen zurück, steht die Dokumentenliste noch an derselben Stelle

### Behoben

- Bricht beim Speichern eines Scans die Verbindung ab oder beendet Android die App, bleibt im Archiv kein abgeschnittenes PDF mehr zurück, das wie gespeichert aussieht. Du kannst den Scan danach unter demselben Namen noch einmal speichern. Auf der FRITZ!Box kann es länger dauern, bis die App das Speichern meldet, weil sie wartet, bis alles angekommen ist
- Ein Scan geht nicht mehr aus Versehen verloren, bevor er gespeichert ist: Ein Tippen neben das Fenster nach dem Scannen ändert nichts mehr, und bei „Zurück“ fragt die App, ob sie den Scan verwerfen soll. „Abbrechen“ verwirft ihn wie bisher sofort
- Wechselst du nach dem Scannen in eine andere App und Android beendet DocScanner inzwischen, kannst du den Scan danach trotzdem noch speichern. Ordner, Angaben und Name stehen noch so im Fenster nach dem Scannen, wie du sie eingegeben hast
- Im Querformat und mit sehr großer Schrift erreichst du im Datumsfilter jetzt alle Monate und beide Daten eines eigenen Zeitraums. Auch im Kalender, in dem du ein Datum auswählst, sind im Querformat alle Tage erreichbar
- Lässt sich ein Dokument nicht löschen, zum Beispiel weil es am PC geöffnet ist oder die Verbindung abbricht, sagt die App das jetzt. Datum, Art und Absender bleiben erhalten
- Scheitert das Umbenennen eines Dokuments, das am PC geöffnet ist, bleibt keine Kopie mehr unbemerkt im Ordner
- Tippst du bei Art oder Absender etwas ein, beginnt die Auswahl darunter jetzt immer beim ersten Treffer, auch wenn du vorher darin gescrollt hast
- Sind am PC mehrere PDFs geöffnet, die du auf dem Handy gelöscht hast, sichert das Backup neue Dokumente jetzt trotzdem
- Löschst du mehrere Dokumente mit demselben Namen und eines davon ist noch am PC geöffnet, bleibt jedes davon 30 Tage im Papierkorb des Backups
- Löschst du beim Speichern oder Umbenennen alles vor „.pdf“, sagt die App jetzt, dass der Name nicht leer sein darf. Bisher stand das Dokument danach ohne Namen in der Liste

## 1.8.0 - 2026-12-27

### Neu

- Die App hat eigene Farben. In den Einstellungen wählst du unter „Farben“ zwischen „Papier und Tinte“, „Pflaume“ und „Wie das Handy“, jeweils hell und dunkel. Nach dem Update gilt „Papier und Tinte“, die bisherigen Farben bekommst du mit „Wie das Handy“ zurück. Die Farben deiner Ordner bleiben gleich
- Nach dem Scannen siehst du, in welchen Ordner das Dokument kommt. Du kannst dort einen anderen wählen oder einen neuen erstellen. Vorgeschlagen wird der Ordner, nach dem du gerade filterst, sonst der vom letzten Scan, auch nach einem Neustart der App
- Die erste Seite sagt jetzt, was die App macht und wo deine Dokumente liegen
- Hat dein Archiv noch keine Ordner, kannst du den ersten gleich auf der Seite mit den Dokumenten erstellen

### Geändert

- Die App hat ein eigenes Symbol: ein Blatt im Sucher, dessen umgeknickte Ecke zum Sucher gehört. Du siehst es auch beim Start der App. Färbt dein Handy die Symbole ein, passt es sich an
- Die Dokumentenliste beginnt weiter oben. Datum, Art, Absender und Sortierung findest du jetzt unter „Filtern und sortieren“, über den neuen Knopf im Suchfeld. Er zeigt, wie viele Filter aktiv sind
- Aktive Filter stehen unter den Ordnern. Mit dem ✕ entfernst du einen davon, ein Tippen daneben öffnet seine Auswahl
- Das Symbol jedes Dokuments hat die Farbe seines Ordners
- Öffnest du die Dokumentenliste, ist der Ordner, nach dem du filterst, in der Reihe der Ordner immer zu sehen, auch wenn er weit hinten steht
- Welche Farbe du für einen Ordner gewählt hast, erkennst du jetzt deutlicher, vor allem in der dunklen Darstellung
- Vor dem Dokumentdatum steht in der Liste nicht mehr „Dokument:“. „Datei:“ steht weiter dort, wo nur das Datum der Datei bekannt ist
- In den Einstellungen brauchen Sprache und Darstellung nur noch je eine Zeile, wie die neue Auswahl der Farben. Jede Zeile zeigt, was gerade gilt, und öffnet die Auswahl
- Den Speicherort des Archivs änderst du jetzt in den Einstellungen unter „Archiv“. Der Knopf dafür oben in der App ist weg
- Einen neuen Ordner erstellst du auf der Ordnerseite über „Neuer Ordner“ unten rechts und wählst dabei gleich seine Farbe. Das Eingabefeld, das dort immer zu sehen war, ist weg
- Gibt es einen Ordner mit dem Namen schon, sagt die App das jetzt, statt den vorhandenen als „bereit“ zu melden. Groß- und Kleinschreibung macht dabei keinen Unterschied
- Auf der Ordnerseite sehen alle Ordner gleich kräftig aus. Bisher war der Ordner hervorgehoben, in den der nächste Scan kam
- Ist die App auf Englisch eingestellt, zeigt sie auch die Arten auf Englisch und schlägt englische Namen vor, zum Beispiel „2026-12-03 Invoice Stadtwerke Berlin“. Vorhandene Dateien benennt sie nicht um. Du kannst eine Art in beiden Sprachen eingeben: Aus „Invoice“ wird in der deutschen App „Rechnung“
- Die Arten, die die App von sich aus anbietet, schreibt sie jetzt immer gleich: Aus „RECHNUNG“ wird „Rechnung“. Deine eigenen Arten behalten deine Schreibweise
- Die Suche findet Arten in Name, Ordner, Art und Absender in beiden Sprachen: „Invoice“ findet auch „Stromrechnung Mai“ und „Rechnung“ auch „Invoice Vodafone“. Im Text der Dokumente sucht sie weiter nur nach dem, was du eingibst
- Die Dokumentenliste erkennt Art und Absender im Namen auch, wenn dort Unterstriche oder Bindestriche statt Leerzeichen stehen, und zeigt sie dann nicht noch einmal
- Ein Scan, auf dem die App nichts erkennt, heißt in der deutschen App jetzt zum Beispiel „2026-12-03_143000_dokument.pdf“ statt „…_document.pdf“

### Behoben

- Ein Scan landet nicht mehr in einem anderen Ordner als dem, nach dem du die Dokumentenliste gerade filterst
- Beim Start der App blitzt nicht mehr kurz die Seite zum Einrichten des Archivs auf
- „Filter zurücksetzen“ steht nicht mehr doppelt da, wenn kein Dokument zu deinen Filtern passt

## 1.7.0 - 2026-12-27

### Neu

- Die Suche findet Dokumente auch über Wörter, die darin stehen. Dafür liest die App im Hintergrund alle Seiten, auch wenn sie geschlossen ist: zuerst neue Scans, dann alle Dokumente, die schon im Archiv liegen, vom neuesten zum ältesten. Bei vielen Dokumenten kann das eine Weile dauern. Bei schwachem Akku liest sie nicht, und ein Archiv auf einem Netzlaufwerk nur über WLAN ohne Datenlimit. Ändert sich ein PDF, liest sie es neu. Wird sie unterbrochen, macht sie später von selbst dort weiter. Ein beschädigtes PDF oder eins mit Passwort kann sie nicht lesen, du findest es aber weiter über Name, Ordner, Art und Absender. Was sie so findet, steht unter „Im Text gefunden“ unter den anderen Treffern, jeweils mit der Textstelle und ihrer Seite. Solange noch Dokumente fehlen, sagt die Suche, wie viele es sind. Den Fortschritt und die Dokumente, die sich nicht lesen lassen, zeigen die Einstellungen unter „Suche im Text“. Der gelesene Text bleibt auf dem Handy und kommt auch nicht ins Backup
- Du kannst Dokumente jetzt nach Art und Absender filtern, auch nach mehreren zugleich, zum Beispiel alle Rechnungen von Vodafone. Mit „Ohne Art“ und „Ohne Absender“ findest du Dokumente, bei denen noch etwas fehlt, und kannst sie nacheinander ergänzen
- „Filter zurücksetzen“ entfernt die Suche und alle Filter auf einmal. Einen einzelnen Filter entfernst du in seinem Fenster mit „Auswahl leeren“
- Die Dokumentenliste zeigt Art und Absender, wenn sie nicht schon im Namen stehen

### Geändert

- Die Suche findet Dokumente auch über Art und Absender. Bei mehreren Wörtern ist die Reihenfolge egal: „Vodafone Rechnung“ findet auch „2026-12-03 Rechnung Vodafone“
- Die Suche verzeiht andere Schreibweisen: „Muller“ findet auch „Müller“ und „strasse“ auch „Straße“, jeweils auch umgekehrt. Nummern wie eine IBAN findest du mit und ohne Leerzeichen

### Behoben

- Die Suche findet auch Dokumente, deren Name Umlaute enthält und von einem anderen Computer stammt, zum Beispiel einem Mac
- Lässt sich ein Backup nicht vollständig wiederherstellen, wartet die App jetzt immer bis zum angezeigten nächsten Versuch. Bisher fing sie manchmal sofort wieder von vorn an

## 1.6.0 - 2026-12-26

### Neu

- In den Einstellungen steht ganz unten „Was ist neu“. Dort kannst du nachlesen, was sich in jeder Version der App geändert hat. Nach einem Update weist dich die App über der Dokumentenliste einmal darauf hin

### Behoben

- Lässt sich beim Wiederherstellen eines Backups ein Dokument nicht holen, hält es das Backup nicht mehr für immer auf. Die Einstellungen nennen die betroffenen Dokumente, sobald nur noch sie fehlen, und du kannst ohne sie fortfahren. Ihre PDFs bleiben am Backup-Ort, Datum, Art und Absender stehen dann aber nicht mehr im Backup

## 1.5.0 - 2026-12-26

### Neu

- Du kannst dein Archiv jetzt an einem zweiten Ort sichern, zum Beispiel auf dem Speicher deiner FRITZ!Box. Wähle ihn in den Einstellungen unter „Backup“. Die App kopiert dann alle Dokumente mit Datum, Art, Absender und Ordnerfarben im Hintergrund dorthin, auch wenn sie geschlossen ist. Ist der Ort nicht erreichbar, holt sie das später nach
- Richtest du einen Backup-Ort ein, verlassen deine Dokumente das Handy: Die App gibt sie an die App weiter, die diesen Ort verwaltet. Die Kopien sind nicht verschlüsselt. Ohne Backup-Ort bleibt alles wie bisher auf dem Handy
- Das Backup läuft nur in WLANs ohne Datenlimit, solange du mobile Daten nicht erlaubst. In den Einstellungen siehst du, ob es gerade läuft, wann es zuletzt geklappt hat und wie viele Dokumente noch warten. Mit „Jetzt sichern“ startest du es selbst
- Löschst du ein Dokument auf dem Handy, kommt seine Kopie am Backup-Ort in den Ordner „docscanner-trash“ und wird dort nach 30 Tagen gelöscht
- Warten Dokumente seit 7 Tagen auf ein Backup, weist dich die App in der Dokumentenliste darauf hin
- Ein Backup lässt sich auf einem neuen Handy wiederherstellen: Wähle in den Einstellungen unter „Backup“ den Ordner, in dem es liegt. Die App holt dann alle Dokumente mit Ordnern, Farben, Datum, Art und Absender in dein Archiv, außer denen im Papierkorb. Was schon auf dem Handy ist, überschreibt sie nicht. Danach führt das neue Handy das Backup weiter

### Behoben

- Änderst du im Namen eines Dokuments nur Groß- und Kleinschreibung, wird das jetzt übernommen. Lässt der Speicherort es nicht zu, sagt die App das, statt Erfolg zu melden
- Beim Umbenennen behält ein Dokument sein Dateidatum und damit seinen Platz in der Sortierung nach Datei, wenn der Speicherort Umbenennen unterstützt
- Hast du einen Ordner außerhalb der App gelöscht und legst in der App einen mit demselben Namen an, ist er jetzt blau wie jeder neue Ordner und hat nicht mehr die Farbe des gelöschten

## 1.4.1 - 2026-12-25

### Behoben

- Kann Android das Archiv oder einen Ordner kurzzeitig nicht lesen, gehen Dokumentdatum, Art und Absender deiner Dokumente nicht mehr verloren. Die App meldet jetzt, dass das Laden fehlgeschlagen ist, statt ein leeres Archiv oder einen leeren Ordner zu zeigen
- Änderst du ein Dokument oder speicherst einen Scan, während die App das Archiv noch lädt, gehen seine Angaben nicht mehr verloren
- Ersetzt Android in einem neuen Ordnernamen Zeichen wie den Doppelpunkt, kannst du trotzdem gleich in den Ordner scannen
- Hast du einen Ordner außerhalb der App gelöscht, meldet sie danach nicht mehr, dass eine gelungene Änderung fehlgeschlagen ist
- Wählst du ein anderes Archiv, verschwinden die Dokumente und Ordner des bisherigen sofort. So kannst du beim Wechsel nicht mehr versehentlich noch etwas darin ändern
- Suchst, filterst oder sortierst du, während die App das Archiv noch lädt, oder wählst einen Ordner, bleibt das jetzt erhalten

## 1.4.0 - 2026-12-25

### Neu

- Nach dem Scannen gibt es eigene Felder für Dokumentdatum, Art und Absender. Die App füllt sie mit dem, was sie erkennt, und du kannst jedes einzeln ändern oder leeren. Der Name setzt sich daraus zusammen. Gibst du einen eigenen Namen ein, bleibt er, bis du ihn zurücksetzt
- Die Felder für Art und Absender bieten eine Auswahl an, die beim Tippen kürzer wird: die üblichen Arten und alles, was du schon verwendet hast. Du kannst auch etwas anderes eingeben
- Datum, Art und Absender werden mit dem Dokument gespeichert. Unter „Details bearbeiten“ kannst du sie ändern und bei älteren Dokumenten Art und Absender ergänzen. Der Dateiname bleibt dabei gleich
- Die App lernt Absender: Trägst du nach dem Scannen einen Absender ein oder korrigierst ihn, schlägt sie ihn beim nächsten Dokument von dort selbst vor. Sie erkennt ihn zum Beispiel an USt-IdNr., IBAN oder Webadresse. Unter dem Feld steht, woran sie ihn erkannt hat oder dass du den Vorschlag prüfen solltest
- Lag die App mit einem gelernten Absender falsch, korrigiere ihn einfach nach dem Scannen: Sie benennt ihn um oder merkt sich beide. Auch deine eigene IBAN auf einer Lastschrift führt sie dann nicht mehr in die Irre
- In den Einstellungen siehst du unter „Gelernte Absender“, was die App gelernt hat, und kannst Falsches löschen. Deine Dokumente bleiben dabei unverändert. Alles Gelernte bleibt auf dem Handy und außerhalb von Cloud-Backups
- In den Einstellungen kannst du unter „Darstellung“ wählen, ob die App hell oder dunkel ist. Ohne Auswahl richtet sie sich weiter nach deinem Handy

### Behoben

- Ist dein Handy dunkel eingestellt, blitzt die App beim Start nicht mehr hell auf
- Beendet Android die App im Hintergrund, während du gerade ein Dokument benennst oder seine Details bearbeitest, taucht deine Eingabe nicht mehr beim nächsten Dokument auf
- Hast du ein Dokument außerhalb der App gelöscht und speicherst danach einen Scan unter demselben Namen, übernimmt er nicht mehr das Dokumentdatum des gelöschten. Gibst du stattdessen einem anderen Dokument diesen Namen, meldet die App keinen Fehler mehr, und es behält sein eigenes Datum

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

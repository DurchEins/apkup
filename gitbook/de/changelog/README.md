---
description: Chronologische Release-Historie, Feature-Highlights und Patch-Notizen für ApkUp von v1.26.0-Beta bis v1.51.0.
icon: clock-rotate-left
layout:
  width: wide
---

# Änderungsprotokoll

Vollständige Release-Historie für ApkUp (<code class="expression">space.vars.latest_version</code> · Build <code class="expression">space.vars.version_code</code>). Über die Tag-Chips kannst du direkt nach **Feature-Update**, **Patch & Fix** oder **Major-Update** filtern.

{% updates format="full" %}
{% update date="2026-12-14" tags="feature" %}
## v1.51.0 (269) — Feature-Update

**Auto-Quellensuche, Updates-Menü & Split-APK-Schutz** — *Komfort & Stabilität*

### ✨ Neu

- **Quellen automatisch finden** Statt Repository-Adressen von Hand herauszusuchen, tippst du in den Quellen-Einstellungen jetzt einfach auf Automatisch erkennen ([#67](https://github.com/DurchEins/apkup/issues/67)). ApkUp durchsucht auf Wunsch GitHub, GitLab, Codeberg und F-Droid-Verzeichnisse, zeigt hilfreiche Hinweise wie Sterne und passende Paket-Treffer und füllt die Felder erst nach deiner Auswahl aus.
- **Updates-Tab mit kompaktem Kopf und komplettem App-Menü** Die Übersichtskarte oben im Updates-Tab passt jetzt in jeder Sprache sauber ohne unschöne Zeilenumbrüche und spart sich doppelte Beschriftungen, während Alle installieren einheitlich unten rechts sitzt ([#65](https://github.com/DurchEins/apkup/issues/65)). Gleichzeitig ist auf jeder Update-Karte das vertraute App-Menü zurück, mit dem du eine App direkt öffnen, die App-Info aufrufen oder ihre Quelle anpassen kannst ([#66](https://github.com/DurchEins/apkup/issues/66)).

### 🛠️ Behoben

- **Split-APKs und Fehler-Sprung auf Android 16 und 17 behoben** Große App-Pakete mit Sprach- oder Zusatzmodulen von APKMirror wie der Play Store oder die Play-Dienste werden wieder zuverlässig geprüft und installiert, statt als beschädigt abgegewiesen zu werden ([#72](https://github.com/DurchEins/apkup/issues/72)). Außerdem führt dich ein Tipp auf Zum Fehler springen jetzt verlässlich direkt zur betroffenen App oder öffnet die komplette Fehlerübersicht samt Wiederholen-Knopf.
- **Zuverlässiges Speichern in eigenen Ordnern** Wenn du einen eigenen Download-Ordner wählst, prüft ApkUp ab sofort sauber auf Android 16 und 17 sowie HyperOS, ob die Schreibrechte dauerhaft aktiv sind ([#81](https://github.com/DurchEins/apkup/issues/81)). Falls Android den Zugriff zurücksetzt und auf den Standard-Download-Ordner ausgewichen wird, erhältst du sofort einen klaren Hinweis statt einer stillen Umleitung.

### ⚡ Verbessert

- **Verlässliche App-Herkunft und transparente Importe** Die ursprüngliche Installationsquelle einer App bleibt über spätere Updates hinweg sauber erhalten, sodass Filter immer exakt aufgehen ([#42](https://github.com/DurchEins/apkup/issues/42)). Beim Import von ObtainX-Backups oder mit Sternen markierten Repositories siehst du zudem genau für jeden Eintrag, ob er übernommen, doppelt erkannt oder übersprungen wurde ([#41](https://github.com/DurchEins/apkup/issues/41)).
- **Spürbar schnellere Update-Checks und klarere Installationen** Abfragen über Google Play, F-Droid und APKMirror laufen flüssiger, und auch Rollbacks oder Download-Abbrüche blockieren die Oberfläche nicht mehr. Downgrades werden sauber von Signaturkonflikten getrennt, und Auto-Update-Benachrichtigungen bieten funktionierende Wiederholen-Aktionen sowie klare Hinweise bei eingeschränkten Installationsrechten ab Android 13.
- **Allgemeine Verbesserungen** Aktualisierte spanische und schwedische Übersetzungen, verbesserte Barrierefreiheit für Tastatur und Screenreader auf der Website sowie zahlreiche Stabilitäts- und Sicherheits-Feinschliffe. Schau gerne bei [r/ApkUp](https://www.reddit.com/r/ApkUp/) vorbei — ich freue mich auf Feedback und den Austausch mit euch!
- <sub>**Kleine Randnotiz** Split-APKs haben früher gern Verstecken gespielt — ab sofort bringt ApkUp Taschenlampe, Prüfsiegel und einen direkten Wegweiser zum Fehlerfenster mit.</sub>
{% endupdate %}

{% update date="2026-12-11" tags="patch" %}
## v1.50.2 (268) — Patch & Fix

- **Shizuku-Installer-Kompatibilität verbessert** Ein Community-Fix von [@Voya9e](https://github.com/Voya9e) behebt einen Parameter-Fehler bei Hintergrund-Installationen über Shizuku, sodass Updates dort noch zuverlässiger durchlaufen.
- **Erweiterte Prüfungen für Bundles & Rollback-Backups** Heruntergeladene App-Bundles werden vor dem Entpacken per Prüfsumme verifiziert, lokale Rollback-Sicherungen speichern eigene Prüfsummen und fehlerhafte Teildateien werden konsequent blockiert.
- **Allgemeine Verbesserungen** Strengere Cache- und Größenlimits beim Entpacken, dokumentierte App-Berechtigungen in der Datenschutzerklärung sowie interne Stabilitätsverbesserungen. Schau gerne bei [r/ApkUp](https://www.reddit.com/r/ApkUp/) vorbei — ich freue mich auf einen regen Austausch mit euch!
- **Kleine Randnotiz** Selbst unsere Sicherheitsprüfungen haben jetzt einen Sicherheitsgurt – und ein doppelter SHA-256-Knoten hält bekanntlich besser.
{% endupdate %}

{% update date="2026-12-07" tags="patch" %}
## v1.50.1 (267) — Patch & Fix

- **Direktes Öffnen per App-Link** Der Link zu ApkUp (`https://durcheins.github.io/apkup/open/`) ohne weitere Parameter öffnet die App jetzt direkt ohne Fehlermeldung, sodass du die App auch über einfache Web-Verknüpfungen bequem starten kannst.
- **Lesbarerer Update-Hinweis** Der interne Update-Dialog nutzt den verfügbaren Platz jetzt besser und blendet unnötige Textblöcke sauber aus.
- **Allgemeine Verbesserungen** Aktualisierte Hinweise auf unsere neue Reddit-Community [r/ApkUp](https://www.reddit.com/r/ApkUp/) sowie kleine Fehlerbehebungen und Feinschliffe.
- **Kleine Randnotiz** Wer künftig nur auf den nackten ApkUp-Link tippt, bekommt ab sofort direkt die App statt eines erhobenen Zeigefingers – höflicher wird's nicht.
{% endupdate %}

{% update date="2026-12-07" tags="feature" %}
## v1.50.0 (266) — Feature-Update

**34 Sprachen, Quellen-Badges & App-Links** — *Vielfalt & Komfort*

- **34 Sprachen & durchsuchbare Sprachauswahl** ApkUp spricht jetzt alle europäischen Sprachen sowie Japanisch und Vereinfachtes Chinesisch. Die neue durchsuchbare Sprachauswahl im Setup zeigt jede Sprache in ihrer Originalschrift samt lokalisiertem Untertitel und wechselt sofort ohne Umweg (inklusive Android-13+-`LocaleManager`-Anbindung).
- **Antippbare Quellen-Badges in Apps und Updates** Ein Tipp auf das Quellen-Badge einer App- oder Update-Karte öffnet jetzt direkt das passende Ziel, etwa die Repository-Seite, die F-Droid-Verwaltung, APKMirror-Einstellungen oder den Play Store.
- **Präzisere App-Herkunft & verlässliche Filter** ApkUp merkt sich die ursprüngliche Installationsquelle einer App dauerhaft, zeigt nachträgliche Updates separat an und liefert exakte Treffer bei Quellen-Sortierung und den letzten Updates.
- **Verbesserter ObtainX- & Git-Stars-Import** Neue ObtainX-v2-Sicherungen (`schemaVersion: 2`) werden zuverlässig erkannt, Zusammenführen und Ersetzen zeigen exakte Vorschau-Zahlen, und der Import von mit Sternen markierten Repositories erkennt jetzt noch mehr App-Projekte automatisch.
- **Direkte App-Links für ApkUp** Verifizierte Web-Links (`https://durcheins.github.io/apkup/open/`) und unterstützte Links zu ApkUp öffnen sich ab sofort direkt in der App und zeigen vor dem Übernehmen neuer Quellen oder Apps eine übersichtliche Bestätigung.
- **Neue Reddit-Community [r/ApkUp](https://www.reddit.com/r/ApkUp/)** Unser offizieller Subreddit für Fragen, Tipps, Release-Diskussionen und Feedback ist jetzt direkt in der App verlinkt — schau gerne vorbei, ich freue mich auf einen regen Austausch mit euch!
- **Allgemeine Verbesserungen** Aufgeräumte Fußzeile auf der Projekt-Website, feinere Sicherheitsprüfungen für externe Links sowie zahlreiche kleine Verbesserungen bei Darstellung und Stabilität.
- **Kleine Randnotiz** Nach vierunddreißig Sprachen träumt der Übersetzungs-Parser jetzt fließend auf Isländisch und Maltesisch, während die neuen App-Links zuverlässig jede Umleitung abfangen – ganz ohne Navigationsgerät.
{% endupdate %}

{% update date="2026-12-02" tags="feature" %}
## v1.49.0 (263) — Feature-Update

**Feine App-Filter, ObtainX & Git-Stars-Import** — *Komfort & Kontrolle*

- **Gezielte Quellen- und Status-Filter im Apps-Tab** Über die neuen kompakten Auswahlfelder oben im Apps-Tab filterst du deine Apps jetzt punktgenau nach einzelnen Quellen wie GitHub, GitLab, Codeberg, F-Droid, IzzyOnDroid, Google Play, APKMirror, Hersteller-Stores oder manuell installierten Apps. Ein Tipp auf einen Gruppennamen wählt alle Unterquellen direkt mit aus, während ein Zurücksetzen-Knopf dich jederzeit wieder zur kompletten Liste bringt.
- **Erkannte Herkunft direkt korrigierbar** App-Karten zeigen jetzt ihre erkannte Update-Quelle deutlich an und lassen sich im Detailfenster per Antippen korrigieren, falls eine manuell installierte App eigentlich über den Browser, einen Hersteller-Store oder ein eigenes Repository aktuell gehalten wird.
- **Aufgeräumtes Setup & gebündelter 3-Tab-Hub** Im Setup sind Automatisierung und Installation mit den drei Schnell-Modi Manuell, Ausgewogen und Vollautomatisch, Quellen-Priorität samt Live-Status sowie ignorierte Apps und Versionen jetzt jeweils kompakt in einem Eintrag gebündelt. Das gemeinsame Hub-Fenster vereint Datei- und Online-Importe, Exporte, Rollback-Sicherungen und das Diagnose-Protokoll platzsparend über drei Reiter. Beim Import erkennt ApkUp gesicherte Dateien von ApkUp, Obtainium, ObtainX inklusive Vorabversions-Regeln sowie App Watcher automatisch in einem Schritt, schlägt fehlende F-Droid-Quellen mit vor und lässt dich wählen zwischen Zusammenführen und Ersetzen.
- **Lieblings-Projekte von GitHub, GitLab und Codeberg importieren** Über den neuen Import für mit Sternen markierte Repositories überträgst du deine Favoriten mit vorhandenem Token oder einfach über deinen öffentlichen Benutzernamen direkt auf deine App-Verknüpfungen oder in die Beobachtungsliste. Eine dreistufige Erkennung findet passende Android-Paketnamen auch bei noch nicht installierten Apps automatisch, unterstützt von einem erweiterten Startkatalog aus rund einhundertachtzig beliebten Open-Source-Apps.
- **Schlaues F-Droid-Menü & Live-Anzeige für API-Kontingente** Aktivierte Plattformen wie GitHub, GitLab und Codeberg zeigen im Setup ab sofort Live-Restabfragen samt Rücksetz-Countdown, der Link zum Quellen-Status sitzt direkt darunter und bei GitHub-Limits weicht ApkUp automatisch auf Alternativen aus. Im F-Droid-Menü schlägt ApkUp passende offizielle Projekt-Repositories automatisch vor, sobald du etwa NewPipe oder microG bereits installiert hast.
- **Mitverfolgte Browser-Downloads & feinere Sicherheitsprüfungen** Startest du ein Update über den Browser, merkt sich ApkUp dein ausgewähltes Ziel und hakt die Meldung automatisch ab, sobald die neue Version installiert ist. Zusätzliche Prüfungen härten außerdem das Einlesen externer Dateien, Weiterleitungen und Filterregeln noch besser ab.
- **Allgemeine Verbesserungen** Noch klarere Bezeichnungen und ein neues Beobachten-Symbol (Auge mit Plus), sauber untereinander getrennte Changelog-Einträge, aufgeräumtes Detailfenster für beobachtete Apps, dauerhaft schimmernde Änderungs-Badges sowie zahlreiche kleine Fehlerbehebungen, Feinschliffe an Oberflächen und verbesserte Stabilität.
- **Kleine Randnotiz** Während des Umzugs ins neue Sicherungs-Menü wurden keine Apps oder Einstellungen verletzt, einige lästige Fehler freundlich gegen frischen Kaffee eingetauscht – und falls dir das kleine Auge im Apps-Tab alle paar Minuten zuzwinkert, liegt das definitiv nicht am Schlafmangel.
{% endupdate %}

{% update date="2026-11-30" tags="feature" %}
## v1.48.0 (245) — Feature-Update

**Direktes Deinstallieren & Geführter Start** — *Komfort & Transparenz*

- **Apps direkt aus Updates und App-Liste deinstallieren** Nutzer-Apps lassen sich ab sofort ohne Umweg über die Android-Systemeinstellungen direkt über ein Symbol auf der Update-Karte, über die Detailansichten in Updates und Apps sowie gebündelt über die Mehrfachauswahl entfernen. Nach der Bestätigung verschwindet die deinstallierte App sofort automatisch aus der Update-Liste, dem Zähler-Badge und dem Widget.
- **Kompaktere Karten & Detailansichten** Im Apps-Tab entfällt der platzraubende Schnellstart-Button direkt in der Zeile, damit Versions- und Quell-Hinweise wieder vollständig lesbar bleiben. Im Update-Detailfenster sind alle Nebenaktionen übersichtlich in drei kompakte Zeilen gebündelt.
- **Dunkler Erststart & 3-Schritte-Einrichtung** Beim allerersten App-Start erscheint ApkUp ab sofort im dunklen Design und führt in drei Schritten durch Darstellung (mit direkter Live-Umschaltung inklusive Barrierefrei-Modus), Update-Quellen und optionale Berechtigungen.
- **Offline-Lizenzübersicht & Transparenz** Unter Setup und Über öffnet der dezente Fußzeilen-Hinweis eine durchsuchbare Übersicht aller enthaltenen Open-Source-Bibliotheken samt vollständiger GPL-3.0-Lizenz; auf der Website und im Wiki bündelt eine neue Übersicht alle Technik-Kapitel sowie Hinweise zu Lizenzen und Drittanbieter-Software.
- **Allgemeine Verbesserungen** Kleinere Anpassungen an Oberflächen, Texten und der allgemeinen Stabilität.
{% endupdate %}

{% update date="2026-11-26" tags="feature" %}
## v1.47.0 (239) — Feature-Update

**Barrierefrei-Modus & WCAG 2.2** — *Barrierefreiheit*

- **Barrierefrei-Modus & Kontrast-Theme** Eine komplett angepasste, barrierefreie Oberfläche lässt sich jetzt direkt beim ersten Start oder jederzeit in den Einstellungen aktivieren.
  - **Start & Einstellungen** Feste, nicht überlappende Navigationsleiste, größere Schriften, abgeschaltete Animationen bei erhaltenem Vibrations-Feedback und klare Abgrenzungen.
  - **Kontraststarkes Sonnen-Theme (Auto / Hell / Dunkel)** Passt sich wahlweise automatisch am Sonnenstand an oder bleibt dauerhaft hell oder dunkel; Sonnenauf- und Sonnenuntergang lassen sich bequem in 15-Minuten-Schritten einstellen.
  - **Bessere Lesbarkeit & Ein-Tippen-Bedienung** Einspaltige Listen in Apps und Updates mit mehrzeiligen Filter-Buttons, beschrifteten Bildlauf-Knöpfen, größeren Schaltflächen, direktem Auswählen-Knopf sowie aufgeräumten Dialogen für ausgeblendete Apps, übersprungene Updates und Änderungsverlauf.
- **Aufgeräumtes Setup-Menü & Prüf-Hinweis** Überflüssige Ansichts- und Raster-Umschalter sowie die Live-Vorschau wurden aus den Einstellungen entfernt, Dynamic Color ist im Standard-Modus kompakter dargestellt, F-Droid und IzzyOnDroid sind klarer beschriftet und der Schutz vor Akku-Einschränkungen öffnet direkt den Systemdialog. Liefert eine Quelle vor dem Download keine Prüfsumme mit, zeigt ein dezentes Schild-Symbol neben der Zielversion per Antippen einen kurzen Hinweis an.
- **Startbildschirm-Widget (Preview) & Backup-Limits** Neues Startbildschirm-Widget (Preview-Version) für verfügbare Updates, wählbare Speicher- und Zeitlimits für automatische Sicherungskopien, Export des Update-Verlaufs sowie zusätzliche Sicherheitsabfragen vor Sammel-Updates.
- **Website, Barrierefreiheitserklärung & Unterstützung** Auf der Projekt-Website steht ab sofort eine neunsprachige Barrierefreiheitserklärung samt kontraststarkem 3-Wege-Theme-Umschalter bereit; in der App lässt sich die Version per Antippen samt Buildnummer kopieren und unter ApkUp unterstützen steht nun auch GitHub Sponsors bereit.
- **Allgemeine Verbesserungen** Kleinere Darstellungsfehler behoben, Sicherheitsprüfungen bei Downloads verfeinert und die allgemeine Stabilität verbessert.
{% endupdate %}

{% update date="2026-11-22" tags="feature" %}
## v1.46.0 (231) — Feature-Update

**Konfigurierbare Rollback-Backups** — *Sicherheitsnetz*

- **Erneuerte Google Play Engine** Direkte Play-Store-Anbindung auf dem Gerät ohne externen Dispenser-Server für mehr Privatsphäre sowie schnellere und zuverlässigere Update-Suchen und Downloads.
- **Konfigurierbare Rollback-Backups** Vor der Installation lassen sich jetzt automatisch Sicherheitskopien der installierten App anlegen. Im Setup-Tab bestimmst du nun flexibel das Speicherlimit bis zwei Gigabyte, die Aufbewahrungsdauer von sieben bis dreißig Tagen oder dauerhaft sowie die manuelle Bereinigung samt Anzeige des belegten Speichers.
- **Moderneres Setup-Menü** Überarbeitete Karten mit feinerer Abgrenzung, flüssigerer Anordnung und aufgeräumten Optionen sorgen für noch mehr Übersicht bei Sicherheitskopien und Update-Einstellungen.
- **Allgemeine Verbesserungen** Verfeinerte Oberflächen-Details, aktualisierte App-Metadaten sowie allgemeine Stabilitäts- und Wartungsupdates unter der Haube.
{% endupdate %}

{% update date="2026-11-22" tags="patch" %}
## v1.45.2 (227) — Patch & Bugfix

- **Aktualisierte Update- & Browser-Engines** Verbesserte Kompatibilität mit dem Google Play Store, APKMirror sowie dem integrierten In-App-Browser für reibungslose Update-Scans und Downloads.
- **Frischer Unterbau & höhere Sicherheit** Aktualisierte System- und Sicherheitsbibliotheken schützen Datenverarbeitung und Netzwerkabfragen noch zuverlässiger.
- **Allgemeine Verbesserungen** Schnellerer und modernerer App-Unterbau für flüssigere Abläufe sowie allgemeine Stabilitäts- und Wartungsupdates unter der Haube.
{% endupdate %}

{% update date="2026-11-21" tags="patch" %}
## v1.45.1 (223) — Patch & Bugfix

- **Neue ApkUp-Website & Web-Wiki** Unter [durcheins.github.io/apkup](https://durcheins.github.io/apkup/) startet die neue Projekt-Website mit Übersichten, Downloads und Schritt-für-Schritt-Hilfe; die Hilfeschaltfläche in den Einstellungen führt direkt zum neuen Web-Wiki.
- **ApkUp unterstützen & bewerten** Im Bereich [Über](apkup://support) findest du jetzt [gesammelt Unterstützungsmöglichkeiten](apkup://support) sowie direkte Bewertungs- und Stern-Links für GitHub, GitLab und unterstützte App-Stores.
- **Feinschliff für Interaktionen & Details** Live-Installationsschritte, schwebende Sammelaktionsleiste, schnelle App-Vorschau per langem Druck, direkt kopierbare Signatur-Fingerabdrücke und angepasste Seitenansichten auf breiteren Bildschirmen.
- **Nahtlose In-App-Ansicht** Externe Links, Anleitungen, Projektseiten und Web-Fallbacks öffnen sich jetzt direkt innerhalb von ApkUp, ohne dass du komplett in eine andere App wechseln musst.
- **Sicherheit & Zuverlässigkeit** Verbesserte Prüfungen vor Root-Rollbacks und bei Split-APKs, bereinigte Diagnose-Protokolle sowie Schutz vor fehlerhaften Filter-Mustern.
- **Allgemeine Verbesserungen** Behobenes Ziehen zum Aktualisieren ohne Überlappung, präzisere Status-Anzeigen bei Shizuku sowie kleinere Text- und Stabilitätskorrekturen in allen neun Sprachen.
{% endupdate %}

{% update date="2026-11-19" tags="feature" %}
## v1.45.0 (211) — Feature-Update

**Beta-Kanal & M3 Expressive** — *+ Neues Wiki*

- **Material 3 Expressive Look & Off-White** Einheitliches Amber-Farbschema im Dunkel- und sanften Off-White-Hellmodus sowie optionales Dynamic Color (Material You) in den Darstellungseinstellungen.
- **Lebendigere Aktionen & Fortschritt** Neue Wellen-Fortschrittsanzeigen bei Scans und Downloads, ein Split-Button für Alle updaten samt Schnellmenü sowie überarbeitete Karten und Dialoge.
- **Adaptive Navigation & Barrierefreiheit** Automatische Seitennavigation auf breiteren Displays und Tablets sowie automatische Rücksichtnahme auf deaktivierte Systemanimationen.
- **Opt-in Beta-Kanal für ApkUp-Updates** In den Einstellungen lässt sich jetzt optional der Beta-Kanal für ApkUp selbst aktivieren, um neue Vorabversionen frühzeitig direkt in der App zu testen.
- **Überarbeitetes Hilfe-Wiki & direkte Fehler-Links** Das komplette englische Hilfe-Wiki wurde neu strukturiert und alle Hilfe-Buttons bei Quellen-Fehlern springen jetzt direkt zum passenden Lösungsabschnitt.
- **Allgemeine Verbesserungen** Harmonisierte Status- und Hinweis-Badges, aufgeräumte Kopfzeilen ohne doppelte Verlaufs-Buttons sowie allgemeine Optimierungen bei Darstellung, Sprache und Bedienbarkeit.
{% endupdate %}

{% update date="2026-11-16" tags="feature" %}
## v1.44.0 (203) — Feature-Update

**Quellen-Priorität, Vorabversionen & Rollback** — *+ Zeitfenster & Kompatibilität*

- **Quellen-Priorität & App-Pinning** In den Einstellungen lässt sich per Halten und Ziehen festlegen, welche Update-Quelle Vorrang hat, und einzelne Apps können dauerhaft an eine Quelle angepinnt werden.
- **Vorabversions-Kanäle & Zeitfenster** Wähle im eigenen Kanal-Menü gezielt zwischen Beta, RC, Alpha oder Nightly (global oder pro App) und lege Ruhezeiten oder feste Zeitfenster für Hintergrund-Updates fest.
- **Automatische Rollback-Sicherungen** Vor jedem Update sichert ApkUp auf Wunsch die vorherige App-Version privat für einen schnellen Rollback (mit Root direkt oder ohne Root im geführten Zweischritt-Dialog) sowie zum Exportieren.
- **Kompatibilitätscheck & sicheres Speichern** Vor der Installation prüft ApkUp Android-Mindestversion und Prozessor-Architektur gegen Endlosschleifen, während das Speichern einzelner APKs in den Download-Ordner auch bei abweichender Signatur funktioniert.
- **Merkliste, App Watcher & Quellen-Status** Beobachtete Apps merken sich gesehene Versionen, lassen sich aus App Watcher importieren und zeigen im Setup eine übersichtliche Quellen-Diagnose samt eigenen F-Droid-Icons im Scan-Tray.
- **Allgemeine Verbesserungen** Vollständige Sicherung aller neuen Einstellungen im Backup, atomare Downloads sowie allgemeine Optimierungen bei Tempo, Stabilität und Bedienbarkeit.
{% endupdate %}

{% update date="2026-11-14" tags="feature" %}
## v1.43.1 (193) — Feature-Update

**Codeberg, F-Droid & Multi-Select** — *+ Watchlist & APK-Speicher*

- **Direkte Suche & Sortierung** Beide Hauptbereiche bieten nun eine sofortige Suche sowie Sortierungen nach Name, Quelle, Release-Datum oder letztem Update.
- **Mehrfachauswahl & dynamische Köpfe** Per langem Druck lassen sich mehrere Updates auswählen und gesammelt installieren, während obere Leisten beim Scrollen weich einfahren.
- **Codeberg, Forgejo & F-Droid-Quellen** Updates kommen nun auch von Codeberg, eigenen Forgejo-Servern sowie frei wählbaren F-Droid-Quellen samt schneller Open-Source-Erkennung.
- **Sparsamere Update-Prüfungen** F-Droid-Quellen laden künftig nur noch kleine Änderungen seit dem letzten Scan, und GitHub-Abfragen werden mit gespeichertem Token automatisch gebündelt.
- **Merkliste, APK-Speicher & Verlauf** Noch nicht installierte Apps lassen sich direkt vormerken, Installationsdateien gezielt in Ordnern sichern und frühere Updates im Verlauf einsehen.
- **Mehr Schutz & kluge Berechtigungen** Getrennte Signaturprüfungen verhindern unpassende Downloads, ein optionaler Root-Modus hilft ohne Shizuku aus und das Setup klappt vollständige Berechtigungen platzsparend ein.
- **Allgemeine Verbesserungen** Aufgeräumtere Quellen-Menüs mit automatischer Cloudflare-Hilfe, bestätigende Haken in Erfolgsmeldungen, geschützte Diagnoseprotokolle sowie allgemeine Verbesserungen bei Tempo und Stabilität.
{% endupdate %}

{% update date="2026-11-09" tags="patch" %}
## v1.41.25-Beta (180) — Patch & Bugfix

- **Kompakte Quellensuche** Platzsparende Quellensymbole mit Statusanzeige und dynamischem Aufklappen der aktiven Suche.
- **Intelligente Navigation & Gesten** Zuverlässige Zurück-Geste ohne Schleifen sowie flüssiges Minimieren per Wischbewegung.
- **Schnellere Einstellungen** Direkte Weiterleitung zu den passenden Berechtigungen und bequemere Verwaltung der Hintergrundnutzung.
- **Zuverlässigere Updates** Fehlerfreie Erkennung von Vorabversionen, reibungsloser Ablauf bei geteilten App-Paketen und frisches App-Icon.
- **Allgemeine Fehlerbehebungen** Zahlreiche Fehlerkorrekturen unter der Haube, flüssigere Übergänge und gesteigerte App-Stabilität.
{% endupdate %}

{% update date="2026-11-09" tags="feature" %}
## v1.41.18-Beta (173) — Feature-Update

**M3 Expressive Design & Neue Startseite** — *+ Split-Schalter*

- **Neue App-Startseite** Klare Trennung zwischen Benutzer- und System-Apps mit Zählern, schnellem Umschalten zwischen Liste und Raster sowie alphabetischen A–Z Abschnitten.
- **M3 Expressive Design** Frisches Farbkonzept in Warm Amber und Slate im Dark Mode bzw. edlem Titan im Light Mode, mit schwebender Navigation und rahmenlosen Karten.
- **Nativer APKMirror Direktdownload** Updates von APKMirror laden direkt in der App herunter – inklusive automatischer Sicherheitsabfragen-Auflösung ohne externen Browser.
- **Zweigeteilte Schnelleinstellungen** Wichtige Optionen für APKMirror, Shizuku, Zeitpläne, GitHub/GitLab sowie WLAN-Downloads lassen sich per Split-Schalter direkt schalten oder im Detail anpassen.
- **Autonome Updates über Shizuku** Gefundene Updates lassen sich auf Wunsch vollautomatisch und geräuschlos im Hintergrund installieren – mit Schutzregeln für Akku und WLAN.
- **WLAN-Download-Optionen** Separates Untermenü für Bedingungen bei Downloads und Hintergrundprüfungen samt Option für Downloads nur beim Laden.
- **Aufgeräumte Erweiterte Einstellungen** App-Verwaltung mit intuitiver Navigation für ausgeblendete Apps und übersprungene Versionen, System-Berechtigungen und Datensicherung kompakt gebündelt in einem einklappbaren Bereich.
- **Sichere Token-Verschlüsselung** API-Tokens und Einstellungen werden auf dem Gerät mit hardwaregestützter Keystore-Verschlüsselung geschützt.
- **Allgemeine Verbesserungen** Ruckelfreies Scrollen, optimierte Touch-Gesten, flüssigere Animationen und zahlreiche Stabilitätsverbesserungen.
{% endupdate %}

{% update date="2026-11-05" tags="patch" %}
## v1.40.1-Beta (153) — Patch & Bugfix

- **Erweiterte Obtainium-Unterstützung** Erkennung und Verknüpfung von mehrstufigen GitLab-Projektpfaden harmonisiert.
- **Allgemeine Verbesserungen** Interne Codebereinigung und Härtung zur Steigerung der Gesamtstabilität sowie Bereinigung ungenutzter Konfigurationen.
{% endupdate %}

{% update date="2026-11-05" tags="feature" %}
## v1.40.0-Beta (152) — Feature-Update

**F-Droid Index V2** — *+ Obtainium Sync*

- **F-Droid Index V2 Unterstützung** Die IzzyOnDroid-Paketquelle nutzt nun den modernen F-Droid Index V2 Standard. Dank winziger Prüfdateien und intelligenter Zwischenspeicherung werden Updates blitzschnell und mit minimalem Datenverbrauch ermittelt.
- **Obtainium Datensicherung & Export** ApkUp kann jetzt App-Verknüpfungen aus Obtainium nahtlos importieren und eigene Konfigurationen für Obtainium exportieren.
- **Allgemeine Verbesserungen** Optimierte Erkennung von selbst gehosteten GitLab-Quellen und verbesserte Download-Zuverlässigkeit.
{% endupdate %}

{% update date="2026-11-04" tags="patch" %}
## v1.39.6-Beta (151) — Patch & Bugfix

- **Neues Changelog im Monats-Design** Die Update-Übersicht ist nun nach echten Release-Monaten gruppiert, mit farbigen Versions-Tags und visuellen Highlight-Bannern für jedes Feature-Update.
- **Englisches Hilfe-Wiki** Alle Hilfe-Buttons bei Quellen-Fehlern öffnen jetzt direkt die neuen englischsprachigen Schritt-für-Schritt-Anleitungen.
- **Allgemeine Verbesserungen** Fehlerbehebungen und Darstellungsoptimierungen.
{% endupdate %}

{% update date="2026-10-29" tags="patch" %}
## v1.39.5-Beta (150) — Patch & Bugfix

- **Leicht verständliche Update-Texte** Alle Changelog-Einträge wurden sprachlich überarbeitet und von technischen Fachbegriffen sowie störenden Formatierungszeichen befreit.
- **Allgemeine Verbesserungen** Kleinere Korrekturen an der Textdarstellung.
{% endupdate %}

{% update date="2026-10-28" tags="patch" %}
## v1.39.4-Beta (149) — Patch & Bugfix

- **Einheitliche Open-Source-Lizenz** Alle Lizenzhinweise innerhalb der App wurden in sämtlichen Sprachen passend zum Basisprojekt auf GPL-3.0 vereinheitlicht.
- **Immer lesbare Versionsnummern** Lange Versionsnummern passen ihre Schriftgröße automatisch an, damit sie nirgendwo mehr mit Punkten abgeschnitten werden.
- **Allgemeine Verbesserungen** Aktualisierte Grundbausteine der App und zuverlässigere Download-Benachrichtigungen unter Android 16.
{% endupdate %}

{% update date="2026-10-26" tags="feature" %}
## v1.39.0-Beta (145) — Feature-Update

**24h-Download-Speicher** — *+ Sofort-Installation*

- **Downloads bleiben 24 Stunden gespeichert** Heruntergeladene Updates bleiben einen Tag lang in der App abrufbar. Falls du eine Installation abbrichst, startet ein Tipp auf „Installieren“ sie sofort neu – ohne erneuten Download.
- **Direkte Rückmeldung bei „Update prüfen“** Beim Tippen auf „Update prüfen“ im Bereich Über dreht sich das Pfeil-Symbol flüssig mit und zeigt direkt im Button einen grünen Haken an, sobald alles aktuell ist.
- **Schwebende Hinweis-Kapseln** Kurze Statusmeldungen schweben nun als dezente, abgerundete Leiste über der unteren Navigation, statt das Menü zu verdecken.
- **Aufgeräumte Einstellungen** Die erweiterten Einstellungen sind standardmäßig platzsparend eingeklappt und öffnen sich bei Bedarf mit einer sanften Animation.
- **Allgemeine Verbesserungen** Fehlerbehebungen und Leistungsverbesserungen.
{% endupdate %}

{% update date="2026-10-25" tags="feature" %}
## v1.38.0-Beta (143) — Feature-Update

**Nahtlose Installations-Fortsetzung** — *+ Smart-Retry*

- **Sofortiger Neustart nach abgebrochenem Dialog** Wenn ein Android-Installationsdialog geschlossen oder abgebrochen wird, blockiert die Warteschlange nicht mehr und die Installation lässt sich sofort wieder anstoßen.
- **Direkte Hilfe bei Fehlermeldungen** Wenn eine Update-Quelle streikt, führt dich der Hinweis-Button direkt zur passenden Schritt-für-Schritt-Lösung im Hilfe-Wiki.
- **Allgemeine Verbesserungen** Zuverlässigere Paket-Erkennung und stabilere Installations-Warteschlange.
{% endupdate %}

{% update date="2026-10-25" tags="feature" %}
## v1.32.0-Beta (138) — Feature-Update

**Direkte APKMirror-Downloads** — *+ Auto-Entpacken*

- **Direkte APKMirror-Downloads** App-Pakete und Updates von APKMirror werden nun direkt innerhalb der App heruntergeladen und automatisch entpackt.
- **Aktive Download-Warteschlange** Laufende Downloads lassen sich jederzeit über eine übersichtliche Warteschlangen-Ansicht verfolgen und einzeln abbrechen.
- **Zugangsschlüssel für GitHub & GitLab testen** Hinterlegte Zugangs-Tokens können direkt beim Eingeben mit einem Fingertipp auf Gültigkeit geprüft werden.
- **Allgemeine Verbesserungen** Neuer Datensparmodus für Updates nur über WLAN sowie verbesserte Hintergrund-Prüfung.
{% endupdate %}

{% update date="2026-10-19" tags="feature" %}
## v1.31.0-Beta (135) — Feature-Update

**Schwebendes Material-3-Dock** — *+ 7 Neue Sprachen*

- **Schwebende Navigationsleiste** Neues, abgerundetes Dock-Design am unteren Bildschirmrand mit sanften Übergängen und übersichtlichen Zähler-Badges.
- **7 neue App-Sprachen** ApkUp unterstützt nun zusätzlich Spanisch, Französisch, Portugiesisch, Italienisch, Russisch, Japanisch und Chinesisch.
- **Dynamische Quellen-Filter** In der App- und Update-Übersicht lässt sich die Liste gezielt nach einzelnen Update-Quellen filtern.
- **Allgemeine Verbesserungen** Schnellerer Wechsel zwischen den Tabs und flüssigere Scroll-Animationen.
{% endupdate %}

{% update date="2026-10-18" tags="feature" %}
## v1.30.0-Beta (130) — Feature-Update

**GitHub, GitLab & IzzyOnDroid** — *+ Auto-Updater*

- **GitHub, GitLab & IzzyOnDroid als Quellen** Direkte Repository-Verknüpfung für Apps inklusive automatischer Auswahl der passenden Geräte-Architektur.
- **Integrierter Selbst-Updater** ApkUp prüft auf Wunsch automatisch, ob eine neue App-Version auf GitHub bereitsteht, und installiert diese direkt.
- **Allgemeine Verbesserungen** Verbesserte Signatur-Prüfung vor der Installation zum Schutz vor inkompatiblen Update-Paketen.
{% endupdate %}

{% update date="2026-10-18" tags="feature" %}
## v1.27.0-Beta (127) — Feature-Update

**Neues In-App-Changelog** — *+ Play-Store-Pipeline*

- **In-App-Changelog bei neuen Versionen** Zeigt nach einem App-Update automatisch eine übersichtliche Zusammenfassung aller Neuerungen an.
- **Überarbeitete Play-Store-Installation** Mehrteilige App-Downloads aus dem Play Store werden zuverlässig zusammengeführt und installiert.
- **Allgemeine Verbesserungen** Parallele Download-Verarbeitung für mehrere gleichzeitige Updates.
{% endupdate %}

{% update date="2026-10-17" tags="feature" %}
## v1.26.0-Beta (126) — Feature-Update

**Material-You-Komplettdesign** — *+ Android 16*

- **Modernisierte Material-You-Oberfläche** Komplett überarbeitetes Erscheinungsbild mit dynamischen Systemfarben für Android 14 bis Android 16.
- **Hintergrund-Installation über Shizuku & Root** Updates können vollautomatisch und lautlos im Hintergrund installiert werden.
- **Sicherung & Wiederherstellung** Alle App-Einstellungen, Ignorierlisten und Repository-Verknüpfungen lassen sich als Datei sichern und wiederherstellen.
- **Allgemeine Verbesserungen** Grundlegende Modernisierung der gesamten App-Architektur.
{% endupdate %}
{% endupdates %}

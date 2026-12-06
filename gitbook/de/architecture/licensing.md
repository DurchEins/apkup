---
description: Projektlizenz GPL-3.0-or-later, APKUpdater-Herkunft, Weak-Copyleft-Regeln (LGPL, MPL, EPL, CDDL, EUPL) und APK-Pflichthinweise.
icon: scale-balanced
---

# Lizenzen & Drittanbieter-Hinweise

Diese Seite erklärt die Projektlizenz und übliche Lizenzpflichten für Softwarebibliotheken in verständlicher Sprache. Sie ist ein Leitfaden und keine Rechtsberatung – maßgeblich bleiben stets die konkreten Lizenz- und Hinweistexte jeder einzelnen Komponente.

## Projektlizenz von ApkUp

ApkUp basiert auf [APKUpdater von rumboalla](https://github.com/rumboalla/apkupdater), das unter der GNU General Public License (GPL) steht. ApkUp wurde stark weiterentwickelt, doch neuer Code hebt weder das Urheberrecht noch die Lizenzbedingungen für übernommenen Originalcode auf.

Der Projekthinweis in der [README](https://github.com/DurchEins/apkup/blob/main/README.md#-license--credits) erlaubt Empfängern die Nutzung unter GPL Version 3 **oder jeder neueren Version**. Die exakte SPDX-Kennung dafür lautet [`GPL-3.0-or-later`](https://spdx.org/licenses/GPL-3.0-or-later.html).

- **`GPL-3.0-only`:** Es wird ausschließlich GPL Version 3 angeboten.
- **`GPL-3.0-or-later`:** Empfänger dürfen GPL Version 3 oder eine spätere, von der Free Software Foundation veröffentlichte Version wählen.

„Oder später“ bedeutet nicht „beliebige Lizenz“ – GPL-Code lässt sich dadurch nicht einfach auf MIT umstellen. Wer ein auf GPL-Code basierendes Programm weitergibt, darf zwar Geld verlangen, muss aber die GPL-Bedingungen einhalten: Copyright- und Lizenzhinweise erhalten, den zugehörigen Quellcode bereitstellen und das Gesamtwerk unter der GPL lizenzieren.

Da ApkUp Code von APKUpdater enthält, würde ein Wechsel des gesamten Projekts auf MIT oder eine unvereinbare Lizenz die Zustimmung aller maßgeblichen Rechteinhaber oder das Entfernen und unabhängige Neuschreiben sämtlicher betroffener Teile erfordern. Wirklich eigenständiger neuer Code kann zwar abweichend lizenziert werden, ändert aber nichts an der Lizenz des kombinierten Programms ApkUp. Auch Beiträge weiterer Entwickler sind vor jeder Lizenzänderung zu berücksichtigen.

## Was „Weak Copyleft“ bedeutet

„Weak Copyleft“ (schwaches Copyleft) ist ein praktischer Sammelbegriff, aber kein Freifahrtschein ohne Pflichten. Solche Lizenzen halten meist einen abgegrenzten Teil unter ihrer Ursprungslizenz, lassen getrennten Teilen aber mehr Freiheit. Die genauen Grenzen variieren je nach Lizenz – die folgenden Beispiele sind bewusst vereinfacht.

<details>
<summary>LGPL: Die Bibliothek muss austauschbar bleiben</summary>

Nehmen wir eine proprietäre Foto-App mit einer LGPL-Bildbibliothek. Die App darf oft unter ihrer eigenen Lizenz bleiben, Empfänger müssen die LGPL-Bibliothek jedoch selbst tauschen oder verändern und weiter mit der App nutzen können. Lizenztext und Quellcode der Bibliothek sind wie vorgeschrieben bereitzustellen; eigene Änderungen an der Bibliothek unterliegen ebenfalls der LGPL. Bei statischem Linken können zusätzliche Objektdateien oder Relinking-Infos nötig sein (siehe [GNU LGPL FAQ](https://www.gnu.org/licenses/gpl-faq.html#LGPLStaticVsDynamic)).

**Kurz gesagt:** Die Bibliothek bleibt offen für Änderungen – die gesamte App muss nicht automatisch unter die LGPL gestellt werden.
</details>

<details>
<summary>MPL 2.0: Geänderte MPL-Dateien bleiben offen</summary>

Enthält ein Programm eine MPL-lizenzierte Datei `Parser.kt` neben eigenen Dateien `Main.kt` und `Settings.kt`, müssen bei Änderungen an `Parser.kt` und Weitergabe des Programms der Quellcode sowie die Änderungen von `Parser.kt` unter der MPL verfügbar gemacht werden. Dateien ohne MPL-Code können unter anderen Bedingungen bleiben; einzelne Dateien, die MPL-Code mischen, fallen jedoch unter die MPL-Grenze (siehe Mozillas [MPL 2.0 FAQ](https://www.mozilla.org/en-US/MPL/2.0/FAQ/)).

**Kurz gesagt:** Dateigebunden – geänderte MPL-Dateien bleiben unter MPL, getrennte Dateien können andere Lizenzen nutzen.
</details>

<details>
<summary>EPL 2.0: Änderungen am abgedeckten Programm haben Auflagen</summary>

Passt ein Unternehmen ein EPL-lizenziertes Java-Werkzeug an und verteilt es weiter, greifen die EPL-Bedingungen für abgedeckte Programme und abgeleitete Werke: Quellcodebereitstellung unter EPL und Erhalt aller Hinweise. Eigenständige Module können unter Umständen anders lizenziert sein, abhängig von der Definition des „Programms“ in [EPL 2.0 (Abschnitte 3 und 4)](https://www.eclipse.org/org/documents/epl-2.0/EPL-2.0.html).

**Kurz gesagt:** Das geänderte EPL-Programm bleibt samt Quellcode und Hinweisen offen; getrennte Teile können eigene Bedingungen haben.
</details>

<details>
<summary>CDDL: Betroffene Quelldateien und Änderungen müssen mitgeliefert werden</summary>

Ändert ein Entwickler eine Quelldatei aus einem CDDL-Projekt und liefert ein kompiliertes Produkt aus, verlangt die CDDL die Bereitstellung der abgedeckten Software im Quellcode inklusive CDDL- und Pflichthinweisen. Besonders wichtig: Laut [GNU-Lizenzliste](https://www.gnu.org/licenses/license-list.html#CDDL) gilt das dateibasierte Copyleft der CDDL als inkompatibel mit der GNU GPL. Exakte CDDL-Version und Kombination vor jeder Weitergabe prüfen!

**Kurz gesagt:** CDDL-Dateien und Änderungen bleiben unter CDDL – niemals ungeprüft mit GPL-Code mischen.
</details>

<details>
<summary>EUPL 1.2: Reziprok, aber mit Kompatibilitätsliste</summary>

Verändert eine Behörde ein EUPL-Programm und gibt es weiter, muss das Original oder abgeleitete Werk grundsätzlich unter EUPL (oder neuer) bleiben. EUPL 1.2 führt in seiner Kompatibilitätsklausel jedoch bestimmte kompatible Lizenzen – darunter die GPLv3 – für kombinierte abgeleitete Werke auf, sofern die Bedingungen erfüllt sind (siehe [offizieller EUPL-1.2-Text](https://interoperable-europe.ec.europa.eu/licence/european-union-public-licence-version-12-eupl)).

**Kurz gesagt:** EUPL-Code bleibt offen; die Kompatibilitätsliste greift nur bei exakter Erfüllung ihrer Vorgaben.
</details>

## Warum Bibliotheks-Lizenzen für eine APK wichtig sind

ApkUps GPL-Lizenz ersetzt nicht die Lizenzen eingebundener Drittanbieter-Bibliotheken in der APK. Jede Bibliothek kann eigene Urheberrechtshinweise, Lizenztexte und teils eine `NOTICE`-Datei mitbringen. Apache-2.0 erlaubt etwa den Einsatz in vielen Projekten, verlangt in Abschnitt 4 aber eine Kopie der Apache-Lizenz und den Erhalt anwendbarer Hinweise ([Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)).

Eine vollständige Drittanbieter-Hinweisliste sollte auf dem exakten Release-Build beruhen und umfassen:

1. Jede in das Release gepackte Bibliothek, inklusive **transitiver** Abhängigkeiten anderer Bibliotheken.
2. Bibliotheksname, exakte Version, Lizenzkennung, Urheberrechtshinweis und Link zum Upstream-Projekt.
3. Jeden erforderlichen `NOTICE`-Text sowie eine Kopie jedes mitzuliefernden Lizenztextes.
4. Eine Kompatibilitätsprüfung jeder Bibliothek mit ApkUps GPL-Code.

README und Website können darauf verweisen, doch ein reiner Weblink legt noch keine Pflichtkopien in oder neben eine verteilte APK. Ein In-App-Bildschirm für Open-Source-Lizenzen erleichtert Nutzern den Zugriff; die zugehörigen Texte müssen der Distribution dennoch beiliegen.

Die aktuellen Gradle-Abhängigkeiten umfassen beispielsweise AndroidX und OkHttp unter Apache-2.0 ([AndroidX-Lizenz](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt), [OkHttp-Projekt](https://github.com/square/okhttp)). Das sind nur Beispiele – eine vollständige Release-Inventur prüft immer die exakten Versionen, alle transitiven Abhängigkeiten und alle `NOTICE`-Dateien.

{% hint style="warning" %}
Die Dokumentation in diesem Repository ist **noch kein vollständiges, versionsgenaues Inventar aller direkten und transitiven Bibliotheken in der APK**. Ein vollständiges Inventar muss aus dem aufgelösten Abhängigkeitsbaum des Release-Builds erzeugt und gegen die Lizenz- und `NOTICE`-Dateien jeder Bibliothek geprüft werden. Bis dahin dient diese Seite als Erläuterung und nicht als formales Drittanbieter-Hinweisbündel einer APK.
{% endhint %}

## Praktische Release-Checkliste

- Vollständigen aufgelösten Abhängigkeitsbaum genau der Release-Variante erzeugen (nicht nur die direkten Gradle-Einträge).
- Für jede gepackte Komponente Lizenz, Copyright-Hinweise und etwaige `NOTICE`-Dateien prüfen.
- Bestätigen, dass die Kombination mit den geltenden GPL-Bedingungen von ApkUp vereinbar ist.
- Eine geprüfte `THIRD_PARTY_NOTICES.md` sowie die vollständigen erforderlichen Lizenz- und Hinweistexte ins Repository aufnehmen.
- Erforderliche Texte jeder verteilten APK beilegen und in der App leicht auffindbar machen (ein Website-Link ersetzt diesen Schritt nicht).
- Die Liste bei jeder Änderung an Abhängigkeiten oder Paketierung neu prüfen.

Ältere Release-Tags können andere Lizenzdateien aufweisen als der aktuelle Branch. Prüfe bei jeder Weitergabe immer den exakten Quell-Tag und die konkrete APK.

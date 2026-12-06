---
description: ApkUp mit TalkBack, Voice Access und Switch Access nutzen – und was der Accessible Mode und das kontrastreiche Sonnenstand-Theme ändern.
icon: universal-access
---

# Barrierefreiheit & Accessible Mode

**ApkUp** ist so gestaltet, dass es sich mit **TalkBack**, **Voice Access**, **Switch Access**, großer Anzeige-/Schriftskalierung und Kontrasteinstellungen komfortabel bedienen lässt – sowohl in der Android-App als auch auf der [ApkUp-Website](https://durcheins.github.io/apkup/accessibility/).

## Benutzerhandbuch

### Accessible Mode aktivieren

Den **Accessible Mode** (Barrierefrei-Modus) kannst du an zwei Stellen einschalten:

- **Beim ersten Start (Onboarding):** Wähle im Darstellungsschritt **Barrierefrei** statt **Standard**.
- **Jederzeit im Setup:** Öffne **Setup → Darstellung & Layout → Barrierefreie Oberfläche** (`Barrierefreie Oberfläche`), um ihn sofort ein- oder auszuschalten.

### Was der Accessible Mode ändert

- **Feste, nicht überlappende Navigationsleiste:** Auf Smartphones bleibt die untere Navigationsleiste sauber unter dem Inhalt verankert, statt über Listeneinträgen zu schweben; Benachrichtigungs-Badges sitzen klar neben dem Symbol.
- **Einspaltige Listen & größere Tippflächen:** **Apps** und **Updates** wechseln zu übersichtlichen einspaltigen Listen mit mindestens **48 dp** großen Touch-Zielen, mehrzeiligen Filter-Chips und beschrifteten Schaltflächen für „nach oben/unten scrollen“.
- **Mehrfachauswahl mit einem Tipp:** Jede Update-Karte zeigt eine eigene **Auswählen**-Schaltfläche, sodass du dich nie auf langes Drücken verlassen musst.
- **Getrennte Aktionsschaltflächen:** Statt kombinierter Split-Buttons erscheinen **Alle aktualisieren** und **Weitere Aktionen** als zwei getrennte, klar beschriftete Schaltflächen.
- **Ruhige Statusmeldungen & aufgeräumte Sheets:** Screenreader sagen Scan-/Download-Status höflich an, ohne zu unterbrechen; Bestätigungsdialoge stapeln ihre Schaltflächen vertikal; Sheets (Ausgeblendete Apps, Übersprungene Updates, In-App-Changelog) verzichten auf winzigen Text, dunkle Verläufe und reine Zieh-Griffe.
- **Keine ablenkenden Bewegungen:** Animationen sind deaktiviert, sanftes haptisches Feedback bleibt erhalten.

### Kontrastreiches Sonnenstand-Theme (Auto / Hell / Dunkel)

Unter **Setup → Darstellung & Layout → Theme** schaltet die Auswahl **Barrierefrei** eine eigene kontrastreiche Farbpalette frei:

{% tabs %}
{% tab title="Auto" %}
Wechselt automatisch je nach Sonnenauf- und -untergang zwischen kontrastreichem Hell und Dunkel. Mit den Schnellschaltern `-15 min` / `+15 min` oder der Zeitauswahl passt du die Übergangszeiten an.
{% endtab %}

{% tab title="Hell / Dunkel" %}
Sperrt das kontrastreiche Theme dauerhaft auf Hell oder Dunkel.
{% endtab %}
{% endtabs %}

{% hint style="info" %}
**Dynamische Farben** werden automatisch pausiert, sobald die **Barrierefreie Oberfläche** aktiv ist, damit garantierte Kontrastverhältnisse nie von Hintergrundbildfarben überschrieben werden.
{% endhint %}

## Häufige Fragen (FAQ)

<details>
<summary>Kann ich das kontrastreiche Theme nutzen, ohne die Listenlayouts zu ändern?</summary>

Ja! Wähle unter **Theme** die Option **Barrierefrei** und lasse die **Barrierefreie Oberfläche** ausgeschaltet, wenn du nur die kontrastreichen Farben möchtest.

</details>

<details>
<summary>Wo kann ich eine Barriere melden?</summary>

Bitte eröffne ein Issue bei den [GitHub Issues](https://github.com/DurchEins/apkup/issues) oder teile Feedback in den [GitHub Discussions](https://github.com/DurchEins/apkup/discussions) – jede Meldung hilft, ApkUp für alle besser zu machen.

</details>

<details>
<summary>Gibt es eine vollständige Barrierefreiheitserklärung?</summary>

Lies [ACCESSIBILITY.md](https://github.com/DurchEins/apkup/blob/main/ACCESSIBILITY.md) im Repository.

</details>

{% hint style="info" %}
Du suchst Compose-Tokens, WCAG-AAA-Kontrastdetails oder `check-a11y.mjs`? Siehe [UI, Barrierefreiheit & Website-Architektur](https://app.gitbook.com/s/XSPACE_ARCHITECTURE_DE/ui-accessibility-website).
{% endhint %}

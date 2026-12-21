package com.apkup.ui.preview

import android.content.res.Configuration
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.apkup.ui.component.ChangelogBadgeType
import com.apkup.ui.component.ChangelogBanner
import com.apkup.ui.component.ChangelogEntry
import com.apkup.ui.component.ChangelogRelease
import com.apkup.ui.component.ChangelogReleaseBlock
import com.apkup.ui.theme.AppTheme

private val v152PreviewRelease = ChangelogRelease(
    date = "21. Dezember 2026",
    version = "1.52.0 (270)",
    badgeLabel = "Feature-Update",
    badgeType = ChangelogBadgeType.FEATURE,
    banner = ChangelogBanner(
        title = "KI-Agenten, Tasker-Automatisierung & App-Shortcuts",
        badgeText = "Offen & Sicher"
    ),
    entries = listOf(
        ChangelogEntry(
            icon = "•",
            title = "Geöffnete Apps bei Auto-Updates schützen und große Serien fortsetzen",
            description = "In den Automatisierungs-Einstellungen legst du auf Wunsch fest, ob automatische Hintergrund-Updates pausieren sollen, solange eine App gerade geöffnet oder in Zuletzt verwendet ist.",
            sectionTitle = "✨ Neue Funktionen"
        ),
        ChangelogEntry(
            icon = "•",
            title = "App-Shortcuts und direkte Sprunglinks",
            description = "Ein langes Drücken auf das ApkUp-Symbol bietet ab sofort vier direkte Schnellzugriffe für Update-Suche, Einstellungen, App-Liste und Merkliste — ganz ohne aktivierte KI-Einstellung.",
            sectionTitle = "✨ Neue Funktionen"
        ),
        ChangelogEntry(
            icon = "•",
            title = "KI-Agenten und Automatisierung auf Wunsch",
            description = "Standardmäßig komplett deaktiviert; auf Wunsch gibst du in vier Stufen frei, ob Assistenten oder Tasker Update-Stände abfragen, Bereiche öffnen oder geprüfte Updates anstoßen dürfen.",
            sectionTitle = "✨ Neue Funktionen"
        ),
        ChangelogEntry(
            icon = "•",
            title = "Klarere Hinweise bei Paketkonflikten und Selbst-Updates",
            description = "Paketkonflikte werden klar von Signaturfehlern getrennt, nennen das beteiligte Paket und sperren keine gesunden Quellen mehr.",
            sectionTitle = "🛡️ Sicherheit & Fehlerbehebungen"
        ),
        ChangelogEntry(
            icon = "•",
            title = "Flüssigeres Scrollen, schnellerer App-Start und direktere Downloads",
            description = "Zwischengespeicherte App-Symbole verhindern Flackern, F-Droid-Indizes werden in einem Durchgang geprüft und nachgereihte Downloads starten sofort.",
            sectionTitle = "⚡ Performance & Bedienung"
        ),
        ChangelogEntry(
            icon = "•",
            title = "Allgemeine Verbesserungen",
            description = "Aktualisierte Download-Kanäle inklusive neuem Appteka-Eintrag, spanische und schwedische Übersetzungen sowie Stabilitäts-Feinschliffe.",
            sectionTitle = "🧩 Weitere Verbesserungen"
        )
    )
)

@Preview(
    name = "In-App Changelog v1.52.0 — Dark",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
    widthDp = 412,
    heightDp = 1080
)
@Composable
private fun ChangelogV152DarkPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.padding(16.dp)
        ) {
            androidx.compose.foundation.layout.Box(modifier = Modifier.padding(20.dp)) {
                ChangelogReleaseBlock(
                    release = v152PreviewRelease,
                    isLatest = true,
                    onLinkClick = {}
                )
            }
        }
    }
}

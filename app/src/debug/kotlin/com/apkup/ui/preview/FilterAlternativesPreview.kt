package com.apkup.ui.preview

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.apkup.ui.theme.AppTheme

@Composable
private fun PreviewHeaderBanner(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun DropdownMenuOptionRow(
    label: String,
    count: String,
    selected: Boolean = false,
    hasSubmenu: Boolean = false,
    indented: Boolean = false
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (indented) 16.dp else 0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (count == "(0)") {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = count,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (hasSubmenu) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * Alternative 1: Compact Dropdown Pills (non-scrolling top bar + structured menu preview).
 */
@Preview(name = "Alt 1: Kompakte Dropdown-Pills", showBackground = true, widthDp = 390)
@Composable
fun FilterAlt1DropdownPillsPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PreviewHeaderBanner(
                    title = "Alternative 1 · Kompakte Dropdown-Pills",
                    subtitle = "Kein Scrollen — Quelle & Status als 2 saubere Menüs"
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = true,
                        onClick = {},
                        label = { Text("Quelle: GitHub", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        shape = CircleShape,
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = false,
                        onClick = {},
                        label = { Text("Status: Alle", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        shape = CircleShape,
                        modifier = Modifier.weight(0.85f)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        DropdownMenuOptionRow("Google Play Store", "(89)")
                        DropdownMenuOptionRow("APKMirror", "(0)")
                        DropdownMenuOptionRow("F-Droid", "(0)", hasSubmenu = true)
                        DropdownMenuOptionRow("Git (ausgeklappt)", "(1)", hasSubmenu = false)
                        DropdownMenuOptionRow("GitHub", "(1)", selected = true, indented = true)
                        DropdownMenuOptionRow("GitLab", "(0)", indented = true)
                        DropdownMenuOptionRow("Codeberg", "(0)", indented = true)
                        DropdownMenuOptionRow("Andere", "(16)", hasSubmenu = true)
                    }
                }
            }
        }
    }
}

/**
 * Alternative 2: 1 Filter Button + Active Removable Chips + Structured Filter BottomSheet.
 */
@OptIn(ExperimentalLayoutApi::class)
@Preview(name = "Alt 2: 1 Filter-Button + BottomSheet", showBackground = true, widthDp = 390)
@Composable
fun FilterAlt2ButtonAndSheetPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PreviewHeaderBanner(
                    title = "Alternative 2 · 1 Filter-Button + BottomSheet",
                    subtitle = "Nur aktive Filter als Chips · volle Übersicht im Sheet"
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = {},
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.heightIn(min = 36.dp)
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Filter (2)", style = MaterialTheme.typography.labelLarge)
                    }
                    FilterChip(
                        selected = true,
                        onClick = {},
                        label = { Text("GitHub") },
                        trailingIcon = { Icon(Icons.Filled.Clear, contentDescription = null, modifier = Modifier.size(14.dp)) },
                        shape = CircleShape
                    )
                    FilterChip(
                        selected = true,
                        onClick = {},
                        label = { Text("Kürzlich") },
                        trailingIcon = { Icon(Icons.Filled.Clear, contentDescription = null, modifier = Modifier.size(14.dp)) },
                        shape = CircleShape
                    )
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Quellen", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(selected = false, onClick = {}, label = { Text("Play Store (89)") }, shape = CircleShape)
                            FilterChip(selected = true, onClick = {}, label = { Text("GitHub (1)") }, leadingIcon = { Icon(Icons.Filled.Check, null, Modifier.size(15.dp)) }, shape = CircleShape)
                            FilterChip(selected = false, onClick = {}, label = { Text("F-Droid (0)") }, shape = CircleShape)
                            FilterChip(selected = false, onClick = {}, label = { Text("Andere (16)") }, shape = CircleShape)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                        Text("Status", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Checkbox(checked = true, onCheckedChange = {})
                            Text("Kürzlich aktualisiert", style = MaterialTheme.typography.bodyMedium)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = {}) { Text("Zurücksetzen") }
                            Button(onClick = {}, shape = CircleShape) { Text("Anwenden (1 App)") }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Alternative 3: Hybrid (Fixed [Filter] Button on left + Short Top-Level Quick Chips on right).
 */
@Preview(name = "Alt 3: Hybrid Filter + Schnell-Chips", showBackground = true, widthDp = 390)
@Composable
fun FilterAlt3HybridSmartBarPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PreviewHeaderBanner(
                    title = "Alternative 3 · Hybrid Smart-Bar",
                    subtitle = "1-Tap für Hauptgruppen · Details im Filter-Sheet ohne Doppelreihe"
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = {},
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.heightIn(min = 34.dp)
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Filter (2)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    }
                    FilterChip(
                        selected = false,
                        onClick = {},
                        label = { Text("Alle") },
                        shape = CircleShape
                    )
                    FilterChip(
                        selected = false,
                        onClick = {},
                        label = { Text("Play Store") },
                        shape = CircleShape
                    )
                    FilterChip(
                        selected = true,
                        onClick = {},
                        label = { Text("GitHub") },
                        leadingIcon = { Icon(Icons.Filled.Check, null, Modifier.size(15.dp)) },
                        shape = CircleShape
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Tippen auf „Filter“ öffnet alle F-Droid-, Git- und „Andere“-Unterquellen + Statusfilter in einem ruhigen Sheet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }
    }
}

/**
 * Alternative 4: 4-Segment Bar + Sleek Contextual Sub-Row underneath.
 */
@OptIn(ExperimentalLayoutApi::class)
@Preview(name = "Alt 4: Segmented Bar + Kontext-Zeile", showBackground = true, widthDp = 390)
@Composable
fun FilterAlt4SegmentedContextPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PreviewHeaderBanner(
                    title = "Alternative 4 · Segmented Bar + Kontext-Zeile",
                    subtitle = "Feste 4 Hauptbereiche ohne horizontales Scrollen"
                )
                val segments = listOf("Alle", "Play", "FOSS/Git", "Andere")
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    segments.forEachIndexed { idx, label ->
                        SegmentedButton(
                            selected = idx == 2,
                            onClick = {},
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = segments.size)
                        ) {
                            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = true,
                        onClick = {},
                        label = { Text("GitHub (1)") },
                        leadingIcon = { Icon(Icons.Filled.Check, null, Modifier.size(15.dp)) },
                        shape = CircleShape
                    )
                    FilterChip(
                        selected = false,
                        onClick = {},
                        label = { Text("F-Droid (0)") },
                        shape = CircleShape
                    )
                    FilterChip(
                        selected = false,
                        onClick = {},
                        label = { Text("IzzyOnDroid (0)") },
                        shape = CircleShape
                    )
                    FilterChip(
                        selected = false,
                        onClick = {},
                        label = { Text("Beobachtet") },
                        shape = CircleShape
                    )
                }
            }
        }
    }
}

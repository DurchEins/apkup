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
import com.apkup.data.ui.AutoUpdateDeferMode
import com.apkup.ui.screen.AutoUpdateDeferModeSection
import com.apkup.ui.theme.AppTheme

@Preview(name = "Smart Auto-Update Defer — Dark (Foreground)", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun SmartAutoUpdateDeferForegroundDarkPreview() {
    AppTheme(darkTheme = true, highContrast = false, accessibleUi = false) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.padding(16.dp)
        ) {
            AutoUpdateDeferModeSection(
                selectedMode = AutoUpdateDeferMode.FOREGROUND_ONLY,
                isAccessible = false,
                onSelectMode = {},
                modifier = Modifier.padding(14.dp)
            )
        }
    }
}

@Preview(name = "Smart Auto-Update Defer — Light (+ Recents, 1.5x)", fontScale = 1.5f, showBackground = true)
@Composable
private fun SmartAutoUpdateDeferRecentsLightPreview() {
    AppTheme(darkTheme = false, highContrast = true, accessibleUi = true) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.padding(16.dp)
        ) {
            AutoUpdateDeferModeSection(
                selectedMode = AutoUpdateDeferMode.FOREGROUND_AND_RECENTS,
                isAccessible = true,
                onSelectMode = {},
                modifier = Modifier.padding(14.dp)
            )
        }
    }
}

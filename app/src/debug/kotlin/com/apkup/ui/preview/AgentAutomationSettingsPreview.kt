package com.apkup.ui.preview

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.apkup.ui.screen.SettingsAgentAutomationContent
import com.apkup.ui.theme.AppTheme

@Composable
private fun AgentAutomationPreviewFrame(
    darkTheme: Boolean,
    highContrast: Boolean,
    accessibleUi: Boolean,
    masterEnabled: Boolean,
    broadcastAutomationEnabled: Boolean,
    readCheckEnabled: Boolean,
    interactiveAskEnabled: Boolean,
    installOnCommandEnabled: Boolean
) {
    AppTheme(
        darkTheme = darkTheme,
        highContrast = highContrast,
        accessibleUi = accessibleUi
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                SettingsAgentAutomationContent(
                    masterEnabled = masterEnabled,
                    broadcastAutomationEnabled = broadcastAutomationEnabled,
                    readCheckEnabled = readCheckEnabled,
                    interactiveAskEnabled = interactiveAskEnabled,
                    installOnCommandEnabled = installOnCommandEnabled,
                    permissionName = "com.apkup.permission.AUTOMATION",
                    onMasterChanged = {},
                    onBroadcastAutomationChanged = {},
                    onReadCheckChanged = {},
                    onInteractiveAskChanged = {},
                    onInstallOnCommandChanged = {},
                    onCopyPermission = {}
                )
            }
        }
    }
}

@Preview(name = "Standard Dark - Master Off", showBackground = true, widthDp = 380)
@Composable
fun AgentAutomationStandardDarkOffPreview() {
    AgentAutomationPreviewFrame(
        darkTheme = true,
        highContrast = false,
        accessibleUi = false,
        masterEnabled = false,
        broadcastAutomationEnabled = false,
        readCheckEnabled = false,
        interactiveAskEnabled = false,
        installOnCommandEnabled = false
    )
}

@Preview(name = "Standard Dark - All Enabled", showBackground = true, widthDp = 380)
@Composable
fun AgentAutomationStandardDarkAllEnabledPreview() {
    AgentAutomationPreviewFrame(
        darkTheme = true,
        highContrast = false,
        accessibleUi = false,
        masterEnabled = true,
        broadcastAutomationEnabled = true,
        readCheckEnabled = true,
        interactiveAskEnabled = true,
        installOnCommandEnabled = true
    )
}

@Preview(name = "WCAG 2.2 Accessible Light", showBackground = true, widthDp = 380, fontScale = 1.15f)
@Composable
fun AgentAutomationAccessibleLightPreview() {
    AgentAutomationPreviewFrame(
        darkTheme = false,
        highContrast = true,
        accessibleUi = true,
        masterEnabled = true,
        broadcastAutomationEnabled = false,
        readCheckEnabled = true,
        interactiveAskEnabled = false,
        installOnCommandEnabled = true
    )
}

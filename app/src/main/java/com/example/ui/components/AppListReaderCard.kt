package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.viewmodel.AppListCardData
import com.example.viewmodel.AppListSource

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppListReaderCard(
    data: AppListCardData,
    onLaunchApp: (String) -> Unit,
    onSpeakSummary: (String) -> Unit,
    onEnableAccessibility: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isHomeExact = data.source == AppListSource.HOME_SCREEN_ACCESSIBILITY
    val badgeColor = if (isHomeExact) HudEmerald else JarvisGoldBright
    val badgeText = when (data.source) {
        AppListSource.HOME_SCREEN_ACCESSIBILITY -> "HOME SCREEN • ${data.apps.size} APPS"
        AppListSource.INSTALLED_PACKAGE_MANAGER_FALLBACK -> "FALLBACK • ${data.apps.size} APPS"
        AppListSource.INSTALLED_PACKAGE_MANAGER -> "INSTALLED • ${data.apps.size} APPS"
    }

    HudGlassCard(
        modifier = modifier.testTag("app_list_reader_card"),
        accentGold = !isHomeExact,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Default.Apps,
                    contentDescription = null,
                    tint = badgeColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = data.title,
                    style = MaterialTheme.typography.labelLarge.copy(
                        color = badgeColor,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.7f))
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = badgeColor,
                            fontWeight = FontWeight.Bold
                        ),
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                IconButton(
                    onClick = { onSpeakSummary(data.spokenSummary) },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.VolumeUp,
                        contentDescription = "Read app list aloud",
                        tint = ArcCyanBright,
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss app list card",
                        tint = HudTextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Text(
            text = data.subtitle,
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )

        if (data.apps.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                data.apps.forEach { appName ->
                    Surface(
                        shape = RoundedCornerShape(9.dp),
                        color = HudDeepSpace,
                        border = BorderStroke(1.dp, HudBorderCyan),
                        modifier = Modifier.clickable { onLaunchApp(appName) }
                    ) {
                        Text(
                            text = appName,
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = HudTextPrimary,
                                fontWeight = FontWeight.Medium
                            ),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        if (data.showEnableAccessibilityButton) {
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onEnableAccessibility,
                colors = ButtonDefaults.buttonColors(
                    containerColor = JarvisGold,
                    contentColor = HudDeepSpace
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("enable_accessibility_from_chat_button")
            ) {
                Icon(
                    imageVector = Icons.Default.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Enable Accessibility for Exact Home Screen Scan",
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

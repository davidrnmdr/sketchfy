package com.sketchify.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.ThemeId
import com.sketchify.sync.GoogleOAuthConfig
import com.sketchify.ui.icons.SketchifyLogoMark
import com.sketchify.ui.theme.AppearanceSettingsPanel
import com.sketchify.ui.theme.SketchifyTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SYNC_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

internal enum class DesktopSettingsTab {
    APPEARANCE,
    SYNC_AND_EXPORT,
}

@Composable
internal fun SyncSettingsModal(
    isOpen: Boolean,
    syncState: DesktopSyncState,
    exportState: DesktopExportState = DesktopExportState(),
    themes: List<SketchifyThemeDefinition> = BuiltInThemes.all,
    activeThemeId: ThemeId = ThemeId.CATPPUCCIN_MOCHA,
    initialTab: DesktopSettingsTab = DesktopSettingsTab.APPEARANCE,
    loadInitialConfig: () -> GoogleOAuthConfig?,
    onSaveCredentials: (clientId: String, clientSecret: String) -> Unit,
    onSignIn: (clientId: String, clientSecret: String) -> Unit,
    onCancelSignIn: () -> Unit = {},
    onSignOut: () -> Unit,
    onSyncNow: () -> Unit,
    onExportVault: () -> Unit = {},
    onSelectTheme: (ThemeId) -> Unit = {},
    onSaveCustomTheme: (SketchifyThemeDefinition) -> Unit = {},
    onDuplicateTheme: (ThemeId) -> Unit = {},
    onDeleteCustomTheme: (ThemeId) -> Unit = {},
    onImportThemeJson: (String) -> Result<SketchifyThemeDefinition> = {
        Result.failure(UnsupportedOperationException("Theme import is not configured"))
    },
    onCopyThemeJson: (ThemeId) -> Boolean = { false },
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!isOpen) return

    SyncSettingsModalContent(
        syncState = syncState,
        exportState = exportState,
        themes = themes,
        activeThemeId = activeThemeId,
        initialTab = initialTab,
        loadInitialConfig = loadInitialConfig,
        onSaveCredentials = onSaveCredentials,
        onSignIn = onSignIn,
        onCancelSignIn = onCancelSignIn,
        onSignOut = onSignOut,
        onSyncNow = onSyncNow,
        onExportVault = onExportVault,
        onSelectTheme = onSelectTheme,
        onSaveCustomTheme = onSaveCustomTheme,
        onDuplicateTheme = onDuplicateTheme,
        onDeleteCustomTheme = onDeleteCustomTheme,
        onImportThemeJson = onImportThemeJson,
        onCopyThemeJson = onCopyThemeJson,
        onDismiss = onDismiss,
        modifier = modifier,
    )
}

@Composable
private fun SyncSettingsModalContent(
    syncState: DesktopSyncState,
    exportState: DesktopExportState,
    themes: List<SketchifyThemeDefinition>,
    activeThemeId: ThemeId,
    initialTab: DesktopSettingsTab,
    loadInitialConfig: () -> GoogleOAuthConfig?,
    onSaveCredentials: (clientId: String, clientSecret: String) -> Unit,
    onSignIn: (clientId: String, clientSecret: String) -> Unit,
    onCancelSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSyncNow: () -> Unit,
    onExportVault: () -> Unit,
    onSelectTheme: (ThemeId) -> Unit,
    onSaveCustomTheme: (SketchifyThemeDefinition) -> Unit,
    onDuplicateTheme: (ThemeId) -> Unit,
    onDeleteCustomTheme: (ThemeId) -> Unit,
    onImportThemeJson: (String) -> Result<SketchifyThemeDefinition>,
    onCopyThemeJson: (ThemeId) -> Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SketchifyTheme.colors
    val initialConfig = remember { loadInitialConfig() }
    val clientIdState = remember { TextFieldState(initialConfig?.clientId.orEmpty()) }
    val clientSecretState = remember { TextFieldState(initialConfig?.clientSecret.orEmpty()) }
    var showSecret by remember { mutableStateOf(false) }
    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backdrop.copy(alpha = 0.72f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onDismiss()
                    true
                } else {
                    false
                }
            }
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(12.dp),
            color = colors.panel,
            border = BorderStroke(1.dp, colors.surface1),
            shadowElevation = 16.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                SettingsHeader(onDismiss = onDismiss)
                SettingsTabStrip(
                    selectedTab = selectedTab,
                    onSelectTab = { selectedTab = it },
                )
                HorizontalDivider(color = colors.surface1, thickness = 1.dp)

                when (selectedTab) {
                    DesktopSettingsTab.APPEARANCE -> {
                        AppearanceSettingsPanel(
                            themes = themes,
                            activeThemeId = activeThemeId,
                            onSelectTheme = onSelectTheme,
                            onSaveCustomTheme = onSaveCustomTheme,
                            onDuplicateTheme = onDuplicateTheme,
                            onDeleteCustomTheme = onDeleteCustomTheme,
                            onImportThemeJson = onImportThemeJson,
                            onCopyThemeJson = onCopyThemeJson,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                        )
                    }

                    DesktopSettingsTab.SYNC_AND_EXPORT -> {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            SyncStatusCard(syncState = syncState)

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Google Desktop OAuth Credentials",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.secondary,
                                )
                                CredentialField(
                                    label = "Client ID",
                                    placeholder = "1234567890-xxxx.apps.googleusercontent.com",
                                    state = clientIdState,
                                )
                                SecretCredentialField(
                                    label = "Client Secret",
                                    placeholder = "GOCSPX-...",
                                    state = clientSecretState,
                                    revealed = showSecret,
                                    onToggleReveal = { showSecret = !showSecret },
                                )
                                Text(
                                    text = "Encrypted locally using Windows DPAPI. See docs/google-drive-oauth-setup.md for the 5-minute setup guide.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.overlay2,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ModalActionButton(
                                    label = "Save Credentials",
                                    accentColor = colors.secondary,
                                    enabled = !syncState.isSigningIn,
                                    onClick = {
                                        onSaveCredentials(
                                            clientIdState.text.toString(),
                                            clientSecretState.text.toString(),
                                        )
                                    },
                                )

                                Spacer(modifier = Modifier.weight(1f))

                                if (syncState.isSigningIn) {
                                    ModalActionButton(
                                        label = "Cancel",
                                        accentColor = colors.danger,
                                        enabled = true,
                                        onClick = onCancelSignIn,
                                    )
                                } else if (!shouldShowSignInAction(syncState)) {
                                    ModalActionButton(
                                        label = if (syncState.status == SyncStatusKind.SYNCING) "Syncing…" else "Sync Now",
                                        accentColor = colors.blue,
                                        enabled = syncState.status != SyncStatusKind.SYNCING,
                                        onClick = onSyncNow,
                                    )
                                    ModalActionButton(
                                        label = "Sign Out",
                                        accentColor = colors.danger,
                                        enabled = true,
                                        onClick = onSignOut,
                                    )
                                } else {
                                    ModalActionButton(
                                        label = "Sign in with Google",
                                        accentColor = colors.primary,
                                        enabled = true,
                                        onClick = {
                                            onSignIn(
                                                clientIdState.text.toString(),
                                                clientSecretState.text.toString(),
                                            )
                                        },
                                    )
                                }
                            }

                            HorizontalDivider(color = colors.surface1, thickness = 1.dp)

                            VaultExportSection(
                                exportState = exportState,
                                onExportVault = onExportVault,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTabStrip(
    selectedTab: DesktopSettingsTab,
    onSelectTab: (DesktopSettingsTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SettingsTabButton(
            label = "Appearance",
            selected = selectedTab == DesktopSettingsTab.APPEARANCE,
            onClick = { onSelectTab(DesktopSettingsTab.APPEARANCE) },
        )
        SettingsTabButton(
            label = "Sync & Export",
            selected = selectedTab == DesktopSettingsTab.SYNC_AND_EXPORT,
            onClick = { onSelectTab(DesktopSettingsTab.SYNC_AND_EXPORT) },
        )
    }
}

@Composable
private fun SettingsTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(7.dp),
        color = if (selected) colors.primary else colors.surface0,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.surface1),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else colors.subtext1,
        )
    }
}

@Composable
private fun VaultExportSection(
    exportState: DesktopExportState,
    onExportVault: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Local Vault Export",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.secondary,
                )
                Text(
                    text = "Export active Notes as Markdown with active Theme SVG ink and images.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.overlay2,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            ModalActionButton(
                label = if (exportState.isExporting) "Exporting…" else "Export Vault…",
                accentColor = colors.success,
                enabled = !exportState.isExporting,
                onClick = onExportVault,
            )
        }
        exportState.statusMessage?.let { message ->
            val statusColor = when {
                exportState.isError -> colors.danger
                exportState.isExporting -> colors.sky
                else -> colors.success
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = statusColor,
            )
        }
    }
}

@Composable
private fun SettingsHeader(onDismiss: () -> Unit) {
    val colors = SketchifyTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SketchifyLogoMark(
                tint = colors.primary,
                modifier = Modifier.height(20.dp),
                contentDescription = null,
            )
            Text(
                text = "Settings",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )
        }
        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onDismiss),
            shape = RoundedCornerShape(6.dp),
            color = colors.surface0,
            border = BorderStroke(1.dp, colors.surface1),
        ) {
            Text(
                text = "Close",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.subtext0,
            )
        }
    }
}

@Composable
private fun SyncStatusCard(syncState: DesktopSyncState) {
    val colors = SketchifyTheme.colors
    val accent = syncStatusColor(syncState.status)
    val badgeText = syncStatusBadgeLabel(syncState)
    val lastSyncedLabel = syncState.lastSyncedAtEpochMs?.let { epochMs ->
        val formatted = Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .toLocalTime()
            .format(SYNC_TIME_FORMATTER)
        "Last synced at $formatted"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = colors.background,
        border = BorderStroke(1.dp, colors.surface1),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                )
                if (lastSyncedLabel != null) {
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = lastSyncedLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.overlay2,
                    )
                }
            }
            Text(
                text = syncState.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = colors.subtext1,
            )
        }
    }
}

@Composable
private fun CredentialField(
    label: String,
    placeholder: String,
    state: TextFieldState,
) {
    val colors = SketchifyTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.subtext0,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(6.dp),
            color = colors.background,
            border = BorderStroke(1.dp, colors.surface1),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (state.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = TextStyle(
                            color = colors.overlay0,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                        ),
                    )
                }
                BasicTextField(
                    state = state,
                    modifier = Modifier.fillMaxWidth(),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = TextStyle(
                        color = colors.text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                    ),
                    cursorBrush = SolidColor(colors.primary),
                )
            }
        }
    }
}

@Composable
private fun SecretCredentialField(
    label: String,
    placeholder: String,
    state: TextFieldState,
    revealed: Boolean,
    onToggleReveal: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.subtext0,
            )
            Text(
                text = if (revealed) "Hide" else "Show",
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onToggleReveal)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = colors.blue,
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(6.dp),
            color = colors.background,
            border = BorderStroke(1.dp, colors.surface1),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (state.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = TextStyle(
                            color = colors.overlay0,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                        ),
                    )
                }
                BasicSecureTextField(
                    state = state,
                    modifier = Modifier.fillMaxWidth(),
                    textObfuscationMode = if (revealed) {
                        TextObfuscationMode.Visible
                    } else {
                        TextObfuscationMode.Hidden
                    },
                    textStyle = TextStyle(
                        color = colors.text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                    ),
                    cursorBrush = SolidColor(colors.primary),
                )
            }
        }
    }
}

@Composable
private fun ModalActionButton(
    label: String,
    accentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val effectiveColor = if (enabled) accentColor else SketchifyTheme.colors.overlay0
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(7.dp),
        color = effectiveColor.copy(alpha = if (enabled) 0.18f else 0.08f),
        border = BorderStroke(1.dp, effectiveColor.copy(alpha = if (enabled) 0.55f else 0.25f)),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = effectiveColor,
        )
    }
}

internal fun shouldShowSignInAction(syncState: DesktopSyncState): Boolean =
    !syncState.isSignedIn || syncState.status == SyncStatusKind.AUTH_REQUIRED

internal fun syncStatusBadgeLabel(syncState: DesktopSyncState): String = when (syncState.status) {
    SyncStatusKind.SIGNED_OUT -> "Offline"
    SyncStatusKind.IDLE -> "Ready"
    SyncStatusKind.SYNCING -> "Syncing"
    SyncStatusKind.SYNCED -> "Synced"
    SyncStatusKind.AUTH_REQUIRED -> "Sign in"
    SyncStatusKind.ERROR -> "Error"
}

@Composable
@ReadOnlyComposable
internal fun syncStatusColor(status: SyncStatusKind): Color = when (status) {
    SyncStatusKind.SIGNED_OUT -> SketchifyTheme.colors.overlay1
    SyncStatusKind.IDLE -> SketchifyTheme.colors.blue
    SyncStatusKind.SYNCING -> SketchifyTheme.colors.sky
    SyncStatusKind.SYNCED -> SketchifyTheme.colors.success
    SyncStatusKind.AUTH_REQUIRED -> SketchifyTheme.colors.warning
    SyncStatusKind.ERROR -> SketchifyTheme.colors.danger
}

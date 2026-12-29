package com.sketchify.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchify.android.auth.AndroidOAuthHelper
import com.sketchify.android.ui.MobileFormattingBar
import com.sketchify.data.InkCanvasStore
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.ThemeId
import com.sketchify.graph.BlobGraphScreen
import com.sketchify.ink.ui.InkFocusOverlay
import com.sketchify.ink.ui.InkInteractionPolicy
import com.sketchify.ink.ui.InlineInkCanvasBlock
import com.sketchify.ui.editor.ImportedImagePayload
import com.sketchify.ui.editor.MAX_IMAGE_IMPORT_BYTES
import com.sketchify.ui.editor.NoteEditorScreen
import com.sketchify.ui.help.ShortcutsHelpPanel
import com.sketchify.ui.icons.SketchifyIcons
import com.sketchify.ui.icons.SketchifyLogoMark
import com.sketchify.ui.search.QuickSearchModal
import com.sketchify.ui.theme.AppearanceSettingsPanel
import com.sketchify.ui.theme.SketchifyTheme
import com.sketchify.ui.trash.TrashScreen
import com.sketchify.ui.tree.NoteTreeSidebar
import com.sketchify.ui.tree.buildVisibleTree
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicReference

private const val TOAST_DURATION_MS = 3_500L
private const val CUSTOM_TAB_RETURN_GRACE_MS = 400L
private val SYNC_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

private enum class AndroidSettingsTab {
    APPEARANCE,
    SYNC,
}

class MainActivity : ComponentActivity() {
    private val app: SketchifyApplication
        get() = application as SketchifyApplication

    private val mainUiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val pendingImageAfterBlockId = AtomicReference<BlockId?>(null)
    private var customTabDismissCheckJob: Job? = null

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        val afterBlockId = pendingImageAfterBlockId.getAndSet(null)
        if (uri != null) {
            importPickedImageUri(uri, afterBlockId)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val initialTheme = app.controller.state.value.activeTheme
        applySystemBarStyle(initialTheme)
        super.onCreate(savedInstanceState)

        app.oauthHelper.handleRedirectIntent(intent)

        setContent {
            val state by app.controller.state.collectAsState()
            val activeTheme = state.activeTheme

            LaunchedEffect(activeTheme.id, activeTheme.isDark, activeTheme.palette.panel) {
                applySystemBarStyle(activeTheme)
            }

            SketchifyTheme(theme = activeTheme) {
                SketchifyAndroidShell(
                    controller = app.controller,
                    readOnlyInkStore = app.readOnlyInkStore,
                    onLaunchPhotoPicker = { afterBlockId -> launchPhotoPicker(afterBlockId) },
                    onStartSignIn = { clientId ->
                        app.controller.signInWithGoogle(clientId) { authUrl ->
                            val currentTheme = app.controller.state.value.activeTheme
                            AndroidOAuthHelper.openChromeCustomTab(
                                activity = this,
                                url = authUrl,
                                isDark = currentTheme.isDark,
                                toolbarColorArgb = currentTheme.palette.panel,
                            )
                        }
                    },
                )
            }
        }
    }

    private fun applySystemBarStyle(theme: SketchifyThemeDefinition) {
        val panelArgb = theme.palette.panel
        val barStyle = if (theme.isDark) {
            SystemBarStyle.dark(panelArgb)
        } else {
            SystemBarStyle.light(panelArgb, panelArgb)
        }
        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle,
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (app.oauthHelper.handleRedirectIntent(intent)) {
            customTabDismissCheckJob?.cancel()
            customTabDismissCheckJob = null
        }
    }

    override fun onPause() {
        super.onPause()
        app.oauthHelper.markCustomTabBackgrounded()
    }

    override fun onResume() {
        super.onResume()
        if (app.oauthHelper.consumeCustomTabReturnWithoutRedirect()) {
            customTabDismissCheckJob?.cancel()
            customTabDismissCheckJob = mainUiScope.launch {
                delay(CUSTOM_TAB_RETURN_GRACE_MS)
                if (app.oauthHelper.hasPendingSignIn) {
                    app.controller.cancelSignIn("Google sign-in was cancelled")
                }
            }
        }
    }

    override fun onDestroy() {
        mainUiScope.cancel()
        super.onDestroy()
    }

    private fun launchPhotoPicker(afterBlockId: BlockId?) {
        pendingImageAfterBlockId.set(afterBlockId)
        pickImageLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    private fun importPickedImageUri(uri: Uri, afterBlockId: BlockId?) {
        val resolver = applicationContext.contentResolver
        val controller = app.controller
        app.ioScope.launch {
            val payload = readImagePayload(resolver, uri)
            if (payload == null) {
                controller.showToast("Unsupported or oversized image (max 15 MB PNG/JPEG/WebP)")
            } else {
                controller.importImage(payload, afterBlockId = afterBlockId)
            }
        }
    }

    private fun readImagePayload(
        resolver: android.content.ContentResolver,
        uri: Uri,
    ): ImportedImagePayload? {
        return try {
            val bytes = resolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_IMAGE_IMPORT_BYTES) return null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            } ?: return null

            if (bytes.isEmpty()) return null
            val mimeType = detectImageMimeFromBytes(bytes)
                ?: resolver.getType(uri)?.trim()?.lowercase()
                ?: return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            ImportedImagePayload(
                bytes = bytes,
                mimeType = mimeType,
                widthPx = bounds.outWidth,
                heightPx = bounds.outHeight,
            )
        } catch (_: Throwable) {
            null
        }
    }
}

private fun detectImageMimeFromBytes(bytes: ByteArray): String? = when {
    bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte() -> "image/png"
    bytes.size >= 3 &&
        bytes[0] == 0xFF.toByte() &&
        bytes[1] == 0xD8.toByte() &&
        bytes[2] == 0xFF.toByte() -> "image/jpeg"
    bytes.size >= 12 &&
        bytes[0] == 0x52.toByte() &&
        bytes[1] == 0x49.toByte() &&
        bytes[2] == 0x46.toByte() &&
        bytes[3] == 0x46.toByte() &&
        bytes[8] == 0x57.toByte() &&
        bytes[9] == 0x45.toByte() &&
        bytes[10] == 0x42.toByte() &&
        bytes[11] == 0x50.toByte() -> "image/webp"
    else -> null
}

@Composable
private fun SketchifyAndroidShell(
    controller: AndroidWorkspaceController,
    readOnlyInkStore: InkCanvasStore,
    onLaunchPhotoPicker: (BlockId?) -> Unit,
    onStartSignIn: (String) -> Unit,
) {
    val state by controller.state.collectAsState()
    val colors = SketchifyTheme.colors
    val context = LocalContext.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val visibleTreeNodes = remember(state.activeNotes, state.expandedNoteIds) {
        buildVisibleTree(state.activeNotes, state.expandedNoteIds)
    }
    val readOnlyInkPolicy = remember { InkInteractionPolicy(readOnly = true) }
    var focusedCanvasId by remember { mutableStateOf<CanvasId?>(null) }
    var settingsInitialTab by remember { mutableStateOf(AndroidSettingsTab.APPEARANCE) }

    val activeNoteId = state.editorState?.note?.id
    LaunchedEffect(activeNoteId, state.activeView) {
        focusedCanvasId = null
    }

    LaunchedEffect(state.toastMessage) {
        if (state.toastMessage != null) {
            delay(TOAST_DURATION_MS)
            controller.dismissToast()
        }
    }

    val hasBackTarget = focusedCanvasId != null ||
        state.isSettingsOpen ||
        state.isQuickSearchOpen ||
        state.isHelpOpen ||
        drawerState.isOpen ||
        state.activeView != AndroidWorkspaceView.EDITOR

    BackHandler(enabled = hasBackTarget) {
        when {
            focusedCanvasId != null -> focusedCanvasId = null
            state.isSettingsOpen -> controller.closeSettings()
            state.isQuickSearchOpen -> controller.closeQuickSearch()
            state.isHelpOpen -> controller.closeHelp()
            drawerState.isOpen -> scope.launch { drawerState.close() }
            state.activeView != AndroidWorkspaceView.EDITOR -> controller.returnToEditor()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = focusedCanvasId == null && state.activeView != AndroidWorkspaceView.GRAPH,
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = colors.panel,
                    drawerContentColor = colors.text,
                    modifier = Modifier.fillMaxHeight(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .statusBarsPadding()
                            .navigationBarsPadding(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SketchifyLogoMark(
                                tint = colors.primary,
                                modifier = Modifier.height(22.dp),
                            )
                            Text(
                                text = "Sketchify",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.text,
                            )
                        }
                        HorizontalDivider(color = colors.surface1, thickness = 1.dp)
                        NoteTreeSidebar(
                            nodes = visibleTreeNodes,
                            activeNoteId = activeNoteId,
                            trashedCount = state.trashedNotes.size,
                            onSelectNote = { noteId ->
                                controller.selectNote(noteId)
                                scope.launch { drawerState.close() }
                            },
                            onCreateNote = { parentId ->
                                controller.createNote(parentId)
                                scope.launch { drawerState.close() }
                            },
                            onReparent = { noteId, parentId -> controller.reparentNote(noteId, parentId) },
                            onTrashNote = { controller.trashNote(it) },
                            onOpenGraph = {
                                controller.openGraph()
                                scope.launch { drawerState.close() }
                            },
                            onOpenTrash = {
                                controller.openTrash()
                                scope.launch { drawerState.close() }
                            },
                            onOpenHelp = {
                                controller.openHelp()
                                scope.launch { drawerState.close() }
                            },
                            onSyncNow = {
                                controller.syncNow()
                                scope.launch { drawerState.close() }
                            },
                            onToggleExpand = { controller.toggleExpand(it) },
                            allNotes = state.activeNotes,
                            syncStatusLabel = syncStatusBadgeLabel(state.syncState),
                            syncStatusColor = syncStatusColor(state.syncState.status),
                            onOpenSettings = {
                                settingsInitialTab = AndroidSettingsTab.APPEARANCE
                                controller.openSettings()
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            },
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                AndroidTopAppBar(
                    title = when (state.activeView) {
                        AndroidWorkspaceView.EDITOR -> state.editorState?.note?.title?.ifBlank { "Untitled Note" } ?: "Sketchify"
                        AndroidWorkspaceView.GRAPH -> "Note Graph"
                        AndroidWorkspaceView.TRASH -> "Trash"
                    },
                    syncState = state.syncState,
                    onOpenMenu = { scope.launch { drawerState.open() } },
                    onOpenSearch = { controller.openQuickSearch() },
                    onSyncClick = {
                        if (state.syncState.isSignedIn && state.syncState.status != AndroidSyncStatus.AUTH_REQUIRED) {
                            controller.syncNow()
                        } else {
                            settingsInitialTab = AndroidSettingsTab.SYNC
                            controller.openSettings()
                        }
                    },
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    when (state.activeView) {
                        AndroidWorkspaceView.GRAPH -> {
                            BlobGraphScreen(
                                activeNotes = state.activeNotes,
                                rawEdges = state.activeLinkEdges,
                                activeNoteId = activeNoteId,
                                onOpenNote = { controller.selectNote(it) },
                                onClose = { controller.returnToEditor() },
                                modifier = Modifier.navigationBarsPadding(),
                            )
                        }

                        AndroidWorkspaceView.TRASH -> {
                            TrashScreen(
                                trashedNotes = state.trashedNotes,
                                onRestore = { controller.restoreNote(it) },
                                onPurge = { controller.purgeNote(it) },
                                onClose = { controller.returnToEditor() },
                                modifier = Modifier.navigationBarsPadding(),
                            )
                        }

                        AndroidWorkspaceView.EDITOR -> {
                            val editorState = state.editorState
                            if (editorState != null) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    NoteEditorScreen(
                                        state = editorState,
                                        backlinks = state.backlinks,
                                        resolveLink = { noteId, sectionId ->
                                            controller.resolveLinkLabel(noteId, sectionId)
                                        },
                                        onAction = { controller.dispatchEditorAction(it) },
                                        onNavigateLink = { noteId, sectionId ->
                                            controller.selectNote(noteId, sectionId)
                                        },
                                        onPasteImage = { onLaunchPhotoPicker(editorState.focusedBlockId) },
                                        inkCanvasSlot = { block ->
                                            InlineInkCanvasBlock(
                                                block = block,
                                                store = readOnlyInkStore,
                                                stylusSource = null,
                                                policy = readOnlyInkPolicy,
                                                onExpandFocus = { cid -> focusedCanvasId = cid },
                                                onHeightChanged = {},
                                                refreshKey = state.syncReloadGeneration,
                                            )
                                        },
                                        allNotes = state.activeNotes,
                                        imageAssetStore = controller.imageAssetStore,
                                        onRequestImagePicker = { afterBlockId ->
                                            onLaunchPhotoPicker(afterBlockId)
                                        },
                                        allowInsertInkCanvas = false,
                                        modifier = Modifier.weight(1f),
                                    )

                                    MobileFormattingBar(
                                        onAction = { formatAction ->
                                            controller.applyMobileFormatAction(
                                                action = formatAction,
                                                onRequestImagePicker = onLaunchPhotoPicker,
                                            )
                                        },
                                    )
                                }
                            } else {
                                EmptyMobileWorkspace(
                                    onCreateNote = { controller.createNote(null) },
                                )
                            }
                        }
                    }
                }
            }
        }

        focusedCanvasId?.let { canvasId ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.backdrop)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                InkFocusOverlay(
                    canvasId = canvasId,
                    store = readOnlyInkStore,
                    stylusSource = null,
                    policy = readOnlyInkPolicy,
                    onClose = { focusedCanvasId = null },
                )
            }
        }

        QuickSearchModal(
            isOpen = state.isQuickSearchOpen,
            onQuery = { controller.updateSearchQuery(it) },
            hits = state.searchHits,
            onSelectHit = { controller.selectSearchHit(it) },
            onDismiss = { controller.closeQuickSearch() },
            modifier = Modifier
                .statusBarsPadding()
                .navigationBarsPadding(),
        )

        ShortcutsHelpPanel(
            isOpen = state.isHelpOpen,
            onDismiss = { controller.closeHelp() },
            modifier = Modifier
                .statusBarsPadding()
                .navigationBarsPadding(),
        )

        if (state.isSettingsOpen) {
            AndroidSyncSettingsModal(
                syncState = state.syncState,
                themes = state.availableThemes,
                activeThemeId = state.activeTheme.id,
                initialTab = settingsInitialTab,
                onSaveClientId = { controller.saveClientId(it) },
                onSignIn = onStartSignIn,
                onCancelSignIn = { controller.cancelSignIn("Google sign-in cancelled") },
                onSignOut = { controller.signOut() },
                onSyncNow = { controller.syncNow() },
                onSelectTheme = { controller.selectTheme(it) },
                onSaveCustomTheme = { controller.saveCustomTheme(it) },
                onDuplicateTheme = { controller.duplicateTheme(it) },
                onDeleteCustomTheme = { controller.deleteCustomTheme(it) },
                onImportThemeJson = { controller.importThemeJson(it) },
                onCopyThemeJson = { themeId ->
                    val json = controller.exportThemeJson(themeId)
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    if (json != null && clipboard != null) {
                        runCatching {
                            clipboard.setPrimaryClip(ClipData.newPlainText("Sketchify Theme JSON", json))
                        }.isSuccess
                    } else {
                        false
                    }
                },
                onDismiss = { controller.closeSettings() },
            )
        }

        state.toastMessage?.let { message ->
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 72.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { controller.dismissToast() },
                shape = RoundedCornerShape(8.dp),
                color = colors.surface0,
                border = BorderStroke(1.dp, colors.surface2),
                shadowElevation = 8.dp,
            ) {
                Text(
                    text = message,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    color = colors.text,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun AndroidTopAppBar(
    title: String,
    syncState: AndroidSyncState,
    onOpenMenu: () -> Unit,
    onOpenSearch: () -> Unit,
    onSyncClick: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    val syncAccent = syncStatusColor(syncState.status)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.panel)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TopBarPillButton(
                label = "☰",
                accent = colors.text,
                onClick = onOpenMenu,
            )
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                color = colors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TopBarPillButton(
                label = "Search",
                accent = colors.subtext1,
                onClick = onOpenSearch,
            )
            TopBarPillButton(
                label = syncStatusBadgeLabel(syncState),
                accent = syncAccent,
                leadingIcon = SketchifyIcons.Sync,
                onClick = onSyncClick,
            )
        }
        HorizontalDivider(color = colors.surface1, thickness = 1.dp)
    }
}

@Composable
private fun TopBarPillButton(
    label: String,
    accent: Color,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(7.dp),
        color = SketchifyTheme.colors.surface0,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = label,
                color = accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun AndroidSyncSettingsModal(
    syncState: AndroidSyncState,
    themes: List<SketchifyThemeDefinition>,
    activeThemeId: ThemeId,
    initialTab: AndroidSettingsTab,
    onSaveClientId: (String) -> Unit,
    onSignIn: (String) -> Unit,
    onCancelSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSyncNow: () -> Unit,
    onSelectTheme: (ThemeId) -> Unit,
    onSaveCustomTheme: (SketchifyThemeDefinition) -> Unit,
    onDuplicateTheme: (ThemeId) -> Unit,
    onDeleteCustomTheme: (ThemeId) -> Unit,
    onImportThemeJson: (String) -> Result<SketchifyThemeDefinition>,
    onCopyThemeJson: (ThemeId) -> Boolean,
    onDismiss: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    val clientIdState = remember(syncState.savedClientId) {
        TextFieldState(syncState.savedClientId)
    }
    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.backdrop.copy(alpha = 0.78f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .statusBarsPadding()
            .imePadding()
            .navigationBarsPadding()
            .padding(18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 560.dp)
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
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
                    TopBarPillButton(
                        label = "Close",
                        accent = colors.subtext0,
                        onClick = onDismiss,
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AndroidSettingsTabButton(
                        label = "Appearance",
                        selected = selectedTab == AndroidSettingsTab.APPEARANCE,
                        onClick = { selectedTab = AndroidSettingsTab.APPEARANCE },
                    )
                    AndroidSettingsTabButton(
                        label = "Sync",
                        selected = selectedTab == AndroidSettingsTab.SYNC,
                        onClick = { selectedTab = AndroidSettingsTab.SYNC },
                    )
                }

                HorizontalDivider(color = colors.surface1, thickness = 1.dp)

                when (selectedTab) {
                    AndroidSettingsTab.APPEARANCE -> {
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
                                .padding(16.dp),
                        )
                    }

                    AndroidSettingsTab.SYNC -> {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            AndroidSyncStatusCard(syncState)

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "Android OAuth Client ID (PKCE)",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.secondary,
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
                                        if (clientIdState.text.isEmpty()) {
                                            Text(
                                                text = "1234567890-xxxx.apps.googleusercontent.com",
                                                style = TextStyle(
                                                    color = colors.overlay0,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 12.sp,
                                                ),
                                            )
                                        }
                                        BasicTextField(
                                            state = clientIdState,
                                            modifier = Modifier.fillMaxWidth(),
                                            lineLimits = TextFieldLineLimits.SingleLine,
                                            textStyle = TextStyle(
                                                color = colors.text,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 12.sp,
                                            ),
                                            cursorBrush = SolidColor(colors.primary),
                                        )
                                    }
                                }
                                Text(
                                    text = "Stored in Android Keystore EncryptedSharedPreferences. No client secret is needed on Android.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.overlay2,
                                )
                                Text(
                                    text = "In Google Cloud Console, enable Advanced settings → Custom URI scheme on your Android OAuth client (com.sketchify.android).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.subtext0,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ModalActionChip(
                                    label = "Save ID",
                                    accent = colors.secondary,
                                    enabled = !syncState.isSigningIn,
                                    onClick = { onSaveClientId(clientIdState.text.toString()) },
                                )
                                Spacer(modifier = Modifier.weight(1f))
                                if (syncState.isSigningIn) {
                                    ModalActionChip(
                                        label = "Cancel",
                                        accent = colors.danger,
                                        enabled = true,
                                        onClick = onCancelSignIn,
                                    )
                                } else if (syncState.isSignedIn && syncState.status != AndroidSyncStatus.AUTH_REQUIRED) {
                                    ModalActionChip(
                                        label = if (syncState.status == AndroidSyncStatus.SYNCING) "Syncing…" else "Sync Now",
                                        accent = colors.blue,
                                        enabled = syncState.status != AndroidSyncStatus.SYNCING,
                                        onClick = onSyncNow,
                                    )
                                    ModalActionChip(
                                        label = "Sign Out",
                                        accent = colors.danger,
                                        enabled = true,
                                        onClick = onSignOut,
                                    )
                                } else {
                                    ModalActionChip(
                                        label = "Sign in with Google",
                                        accent = colors.primary,
                                        enabled = true,
                                        onClick = { onSignIn(clientIdState.text.toString()) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AndroidSettingsTabButton(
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
            color = if (selected) MaterialTheme.colorScheme.onPrimary else colors.subtext1,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun AndroidSyncStatusCard(syncState: AndroidSyncState) {
    val colors = SketchifyTheme.colors
    val accent = syncStatusColor(syncState.status)
    val lastSyncedLabel = syncState.lastSyncedAtEpochMs?.let { epochMs ->
        val formatted = Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .toLocalTime()
            .format(SYNC_TIME_FORMATTER)
        "Last synced $formatted"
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
                .padding(12.dp),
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
                    text = syncStatusBadgeLabel(syncState),
                    color = accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (lastSyncedLabel != null) {
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = lastSyncedLabel,
                        color = colors.overlay2,
                        fontSize = 11.sp,
                    )
                }
            }
            Text(
                text = syncState.statusMessage,
                color = colors.subtext1,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun ModalActionChip(
    label: String,
    accent: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val effective = if (enabled) accent else SketchifyTheme.colors.overlay0
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(7.dp),
        color = effective.copy(alpha = if (enabled) 0.18f else 0.08f),
        border = BorderStroke(1.dp, effective.copy(alpha = if (enabled) 0.55f else 0.25f)),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            color = effective,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun EmptyMobileWorkspace(onCreateNote: () -> Unit) {
    val colors = SketchifyTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        SketchifyLogoMark(
            tint = colors.primary.copy(alpha = 0.72f),
            modifier = Modifier.height(52.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "No active notes",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.text,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Create a note or sign in to Google Drive to pull your vault.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.subtext0,
        )
        Spacer(modifier = Modifier.height(16.dp))
        ModalActionChip(
            label = "+ New Note",
            accent = colors.primary,
            enabled = true,
            onClick = onCreateNote,
        )
    }
}

private fun syncStatusBadgeLabel(syncState: AndroidSyncState): String = when (syncState.status) {
    AndroidSyncStatus.SIGNED_OUT -> "Offline"
    AndroidSyncStatus.IDLE -> "Ready"
    AndroidSyncStatus.SYNCING -> "Syncing"
    AndroidSyncStatus.SYNCED -> "Synced"
    AndroidSyncStatus.AUTH_REQUIRED -> "Sign in"
    AndroidSyncStatus.ERROR -> "Error"
}

@Composable
@ReadOnlyComposable
private fun syncStatusColor(status: AndroidSyncStatus): Color = when (status) {
    AndroidSyncStatus.SIGNED_OUT -> SketchifyTheme.colors.overlay1
    AndroidSyncStatus.IDLE -> SketchifyTheme.colors.blue
    AndroidSyncStatus.SYNCING -> SketchifyTheme.colors.sky
    AndroidSyncStatus.SYNCED -> SketchifyTheme.colors.success
    AndroidSyncStatus.AUTH_REQUIRED -> SketchifyTheme.colors.warning
    AndroidSyncStatus.ERROR -> SketchifyTheme.colors.danger
}

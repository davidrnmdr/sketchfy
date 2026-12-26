package com.sketchfy.android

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cash.sqldelight.db.SqlDriver
import com.sketchfy.android.auth.AndroidEncryptedAuthStorage
import com.sketchfy.android.auth.AndroidOAuthHelper
import com.sketchfy.android.auth.AndroidOAuthRedirect
import com.sketchfy.android.ui.MobileFormattingBar
import com.sketchfy.data.AndroidDriverFactory
import com.sketchfy.data.AndroidImageAssetStore
import com.sketchfy.data.AndroidInkCanvasStore
import com.sketchfy.data.InkCanvasStore
import com.sketchfy.data.NoteRepository
import com.sketchfy.db.SketchfyDatabase
import com.sketchfy.domain.model.BlockId
import com.sketchfy.domain.model.CanvasId
import com.sketchfy.graph.BlobGraphScreen
import com.sketchfy.ink.ui.InkFocusOverlay
import com.sketchfy.ink.ui.InkInteractionPolicy
import com.sketchfy.ink.ui.InlineInkCanvasBlock
import com.sketchfy.ink.ui.ReadOnlyInkCanvasStore
import com.sketchfy.sync.DriveSyncEngine
import com.sketchfy.sync.KtorDriveTransport
import com.sketchfy.ui.editor.ImportedImagePayload
import com.sketchfy.ui.editor.MAX_IMAGE_IMPORT_BYTES
import com.sketchfy.ui.editor.NoteEditorScreen
import com.sketchfy.ui.help.ShortcutsHelpPanel
import com.sketchfy.ui.search.QuickSearchModal
import com.sketchfy.ui.theme.CatppuccinMocha
import com.sketchfy.ui.theme.SketchfyTheme
import com.sketchfy.ui.trash.TrashScreen
import com.sketchfy.ui.tree.NoteTreeSidebar
import com.sketchfy.ui.tree.buildVisibleTree
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicReference

private const val MANTLE_ARGB = 0xFF181825.toInt()
private const val TOAST_DURATION_MS = 3_500L
private val SYNC_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

class MainActivity : ComponentActivity() {
    private lateinit var driver: SqlDriver
    private lateinit var httpClient: HttpClient
    private lateinit var oauthHelper: AndroidOAuthHelper
    private lateinit var controller: AndroidWorkspaceController
    private lateinit var readOnlyInkStore: InkCanvasStore

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingImageAfterBlockId = AtomicReference<BlockId?>(null)

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        val afterBlockId = pendingImageAfterBlockId.getAndSet(null)
        if (uri != null) {
            importPickedImageUri(uri, afterBlockId)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(MANTLE_ARGB),
            navigationBarStyle = SystemBarStyle.dark(MANTLE_ARGB),
        )
        super.onCreate(savedInstanceState)

        val vaultDir = AndroidDriverFactory.resolveVaultDir(this)
        driver = AndroidDriverFactory.createDriver(this)
        httpClient = HttpClient(OkHttp)
        oauthHelper = AndroidOAuthHelper(http = httpClient)

        val db = SketchfyDatabase(driver)
        val repository = NoteRepository(db = db, clock = System::currentTimeMillis)
        val controllerRef = AtomicReference<AndroidWorkspaceController?>(null)

        // Android UI is strictly read-only for Ink; only DriveSyncEngine holds the writable store.
        val writableInkStore = AndroidInkCanvasStore(vaultDir = vaultDir, onDirty = null)
        readOnlyInkStore = ReadOnlyInkCanvasStore(writableInkStore)

        val imageStore = AndroidImageAssetStore(
            vaultDir = vaultDir,
            onDirty = { imageId, ext ->
                repository.markEntityDirty(DriveSyncEngine.ENTITY_TYPE_IMAGE, "${imageId.value}.$ext")
                controllerRef.get()?.notifyLocalMutation()
            },
        )
        val authStorage = AndroidEncryptedAuthStorage(this)

        controller = AndroidWorkspaceController(
            repository = repository,
            imageAssetStore = imageStore,
            syncDependencies = AndroidSyncDependencies(
                writableInkStore = writableInkStore,
                tokenStore = authStorage,
                loadOAuthConfig = authStorage::loadOAuthConfig,
                saveClientId = authStorage::saveClientId,
                transportFactory = { config -> KtorDriveTransport(http = httpClient, clientConfig = config) },
                signInWithCustomTab = { clientId -> oauthHelper.signIn(this, clientId) },
                cancelPendingSignIn = oauthHelper::cancelPending,
            ),
        )
        controllerRef.set(controller)

        oauthHelper.handleRedirectIntent(intent)

        setContent {
            SketchfyTheme {
                SketchfyAndroidShell(
                    controller = controller,
                    readOnlyInkStore = readOnlyInkStore,
                    onLaunchPhotoPicker = { afterBlockId -> launchPhotoPicker(afterBlockId) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        oauthHelper.handleRedirectIntent(intent)
    }

    override fun onDestroy() {
        activityScope.cancel()
        if (::controller.isInitialized) {
            try {
                controller.close()
            } catch (_: Throwable) {
                // Best-effort cleanup on shutdown.
            }
        }
        if (::httpClient.isInitialized) {
            try {
                httpClient.close()
            } catch (_: Throwable) {
                // Best-effort cleanup on shutdown.
            }
        }
        if (::driver.isInitialized) {
            try {
                driver.close()
            } catch (_: Throwable) {
                // Best-effort cleanup on shutdown.
            }
        }
        super.onDestroy()
    }

    private fun launchPhotoPicker(afterBlockId: BlockId?) {
        pendingImageAfterBlockId.set(afterBlockId)
        pickImageLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    private fun importPickedImageUri(uri: Uri, afterBlockId: BlockId?) {
        activityScope.launch {
            val payload = readImagePayload(uri)
            if (payload == null) {
                controller.showToast("Unsupported or oversized image (max 15 MB PNG/JPEG/WebP)")
            } else {
                controller.importImage(payload, afterBlockId = afterBlockId)
            }
        }
    }

    private fun readImagePayload(uri: Uri): ImportedImagePayload? {
        return try {
            val bytes = contentResolver.openInputStream(uri)?.use { input ->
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
                ?: contentResolver.getType(uri)?.trim()?.lowercase()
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
private fun SketchfyAndroidShell(
    controller: AndroidWorkspaceController,
    readOnlyInkStore: InkCanvasStore,
    onLaunchPhotoPicker: (BlockId?) -> Unit,
) {
    val state by controller.state.collectAsState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val visibleTreeNodes = remember(state.activeNotes, state.expandedNoteIds) {
        buildVisibleTree(state.activeNotes, state.expandedNoteIds)
    }
    val readOnlyInkPolicy = remember { InkInteractionPolicy(readOnly = true) }
    var focusedCanvasId by remember { mutableStateOf<CanvasId?>(null) }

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
            .background(CatppuccinMocha.Base),
    ) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = focusedCanvasId == null && state.activeView != AndroidWorkspaceView.GRAPH,
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = CatppuccinMocha.Mantle,
                    drawerContentColor = CatppuccinMocha.Text,
                    modifier = Modifier.fillMaxHeight(),
                ) {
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
                            controller.openSettings()
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier
                            .statusBarsPadding()
                            .navigationBarsPadding(),
                    )
                }
            },
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                AndroidTopAppBar(
                    title = when (state.activeView) {
                        AndroidWorkspaceView.EDITOR -> state.editorState?.note?.title?.ifBlank { "Untitled Note" } ?: "Sketchfy"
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
                    .background(CatppuccinMocha.Crust)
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
                onSaveClientId = { controller.saveClientId(it) },
                onSignIn = { controller.signInWithGoogle(it) },
                onSignOut = { controller.signOut() },
                onSyncNow = { controller.syncNow() },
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
                color = CatppuccinMocha.Surface0,
                border = BorderStroke(1.dp, CatppuccinMocha.Surface2),
                shadowElevation = 8.dp,
            ) {
                Text(
                    text = message,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    color = CatppuccinMocha.Text,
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
    val syncAccent = syncStatusColor(syncState.status)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CatppuccinMocha.Mantle)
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
                accent = CatppuccinMocha.Text,
                onClick = onOpenMenu,
            )
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                color = CatppuccinMocha.Text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TopBarPillButton(
                label = "Search",
                accent = CatppuccinMocha.Subtext1,
                onClick = onOpenSearch,
            )
            TopBarPillButton(
                label = syncStatusBadgeLabel(syncState),
                accent = syncAccent,
                onClick = onSyncClick,
            )
        }
        HorizontalDivider(color = CatppuccinMocha.Surface1, thickness = 1.dp)
    }
}

@Composable
private fun TopBarPillButton(
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(7.dp),
        color = CatppuccinMocha.Surface0,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            color = accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun AndroidSyncSettingsModal(
    syncState: AndroidSyncState,
    onSaveClientId: (String) -> Unit,
    onSignIn: (String) -> Unit,
    onSignOut: () -> Unit,
    onSyncNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val clientIdState = remember(syncState.savedClientId) {
        TextFieldState(syncState.savedClientId)
    }
    val enteredId = clientIdState.text.toString().trim()
    val expectedScheme = AndroidOAuthRedirect.reverseClientIdSchemeOrNull(enteredId)
    val schemeMismatch = expectedScheme != null &&
        !expectedScheme.equals(BuildConfig.CONFIGURED_OAUTH_SCHEME, ignoreCase = true)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CatppuccinMocha.Crust.copy(alpha = 0.78f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(12.dp),
            color = CatppuccinMocha.Mantle,
            border = BorderStroke(1.dp, CatppuccinMocha.Surface1),
            shadowElevation = 16.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Google Drive Sync",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = CatppuccinMocha.Text,
                    )
                    TopBarPillButton(
                        label = "Close",
                        accent = CatppuccinMocha.Subtext0,
                        onClick = onDismiss,
                    )
                }

                HorizontalDivider(color = CatppuccinMocha.Surface1, thickness = 1.dp)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    AndroidSyncStatusCard(syncState)

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Android OAuth Client ID (PKCE)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = CatppuccinMocha.Lavender,
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(6.dp),
                            color = CatppuccinMocha.Base,
                            border = BorderStroke(1.dp, CatppuccinMocha.Surface1),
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
                                            color = CatppuccinMocha.Overlay0,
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
                                        color = CatppuccinMocha.Text,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                    ),
                                    cursorBrush = SolidColor(CatppuccinMocha.Mauve),
                                )
                            }
                        }
                        Text(
                            text = "Stored in Android Keystore EncryptedSharedPreferences. No client secret is needed on Android.",
                            style = MaterialTheme.typography.bodySmall,
                            color = CatppuccinMocha.Overlay2,
                        )
                        if (schemeMismatch) {
                            Text(
                                text = "Redirect scheme notice: this APK registered ${BuildConfig.CONFIGURED_OAUTH_SCHEME}. Build with sketchfy.androidClientId in local.properties to register $expectedScheme.",
                                style = MaterialTheme.typography.bodySmall,
                                color = CatppuccinMocha.Yellow,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ModalActionChip(
                            label = "Save ID",
                            accent = CatppuccinMocha.Lavender,
                            enabled = !syncState.isSigningIn,
                            onClick = { onSaveClientId(clientIdState.text.toString()) },
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        if (syncState.isSignedIn && syncState.status != AndroidSyncStatus.AUTH_REQUIRED) {
                            ModalActionChip(
                                label = if (syncState.status == AndroidSyncStatus.SYNCING) "Syncing…" else "Sync Now",
                                accent = CatppuccinMocha.Blue,
                                enabled = syncState.status != AndroidSyncStatus.SYNCING && !syncState.isSigningIn,
                                onClick = onSyncNow,
                            )
                            ModalActionChip(
                                label = "Sign Out",
                                accent = CatppuccinMocha.Red,
                                enabled = !syncState.isSigningIn,
                                onClick = onSignOut,
                            )
                        } else {
                            ModalActionChip(
                                label = if (syncState.isSigningIn) "Waiting…" else "Sign in with Google",
                                accent = CatppuccinMocha.Mauve,
                                enabled = !syncState.isSigningIn,
                                onClick = { onSignIn(clientIdState.text.toString()) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AndroidSyncStatusCard(syncState: AndroidSyncState) {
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
        color = CatppuccinMocha.Base,
        border = BorderStroke(1.dp, CatppuccinMocha.Surface1),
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
                        color = CatppuccinMocha.Overlay2,
                        fontSize = 11.sp,
                    )
                }
            }
            Text(
                text = syncState.statusMessage,
                color = CatppuccinMocha.Subtext1,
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
    val effective = if (enabled) accent else CatppuccinMocha.Overlay0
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CatppuccinMocha.Base)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "No active notes",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = CatppuccinMocha.Text,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Create a note or sign in to Google Drive to pull your vault.",
            style = MaterialTheme.typography.bodySmall,
            color = CatppuccinMocha.Subtext0,
        )
        Spacer(modifier = Modifier.height(16.dp))
        ModalActionChip(
            label = "+ New Note",
            accent = CatppuccinMocha.Mauve,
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

private fun syncStatusColor(status: AndroidSyncStatus): Color = when (status) {
    AndroidSyncStatus.SIGNED_OUT -> CatppuccinMocha.Overlay1
    AndroidSyncStatus.IDLE -> CatppuccinMocha.Blue
    AndroidSyncStatus.SYNCING -> CatppuccinMocha.Sky
    AndroidSyncStatus.SYNCED -> CatppuccinMocha.Green
    AndroidSyncStatus.AUTH_REQUIRED -> CatppuccinMocha.Yellow
    AndroidSyncStatus.ERROR -> CatppuccinMocha.Red
}

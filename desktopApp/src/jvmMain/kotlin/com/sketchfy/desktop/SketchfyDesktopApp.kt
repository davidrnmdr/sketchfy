package com.sketchfy.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.sketchfy.data.DesktopDriverFactory
import com.sketchfy.data.InkCanvasStore
import com.sketchfy.data.JvmImageAssetStore
import com.sketchfy.data.JvmInkCanvasStore
import com.sketchfy.data.NoteRepository
import com.sketchfy.db.SketchfyDatabase
import com.sketchfy.desktop.auth.DesktopOAuthConfigStore
import com.sketchfy.desktop.auth.DesktopOAuthHelper
import com.sketchfy.desktop.auth.DesktopTokenStore
import com.sketchfy.desktop.stylus.Win32PointerBridge
import com.sketchfy.domain.model.BlockId
import com.sketchfy.domain.model.BuiltInThemes
import com.sketchfy.domain.model.CanvasId
import com.sketchfy.domain.model.InkCanvasBlock
import com.sketchfy.graph.BlobGraphScreen
import com.sketchfy.ink.input.StylusInputSource
import com.sketchfy.ink.ui.InkFocusOverlay
import com.sketchfy.ink.ui.InkInteractionPolicy
import com.sketchfy.ink.ui.InkSurfaceRegistry
import com.sketchfy.ink.ui.InlineInkCanvasBlock
import com.sketchfy.sync.DriveSyncEngine
import com.sketchfy.sync.KtorDriveTransport
import com.sketchfy.ui.editor.EditorAction
import com.sketchfy.ui.editor.ImageImportService
import com.sketchfy.ui.editor.NoteEditorScreen
import com.sketchfy.ui.help.ShortcutsHelpPanel
import com.sketchfy.ui.search.QuickSearchModal
import com.sketchfy.ui.theme.SketchfyTheme
import com.sketchfy.ui.trash.TrashScreen
import com.sketchfy.ui.tree.NoteTreeSidebar
import com.sketchfy.ui.tree.buildVisibleTree
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.delay
import java.awt.Frame
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private const val TOAST_DURATION_MS = 3500L

internal fun resolveVaultDir(): Path {
    val localAppData = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
    return if (localAppData != null) {
        Path.of(localAppData, "Sketchfy")
    } else {
        Path.of(System.getProperty("user.home"), ".sketchfy")
    }
}

fun main() = application {
    val vaultDir = remember { resolveVaultDir() }
    val driver = remember { DesktopDriverFactory.createDriver(vaultDir.resolve("sketchfy.db")) }
    val httpClient = remember { HttpClient(CIO) }
    val surfaceRegistry = remember { InkSurfaceRegistry() }
    val pointerBridge = remember {
        Win32PointerBridge(
            consumePredicate = { clientXPx, clientYPx ->
                surfaceRegistry.shouldConsumePointer(clientXPx, clientYPx)
            },
        )
    }

    val (controller, inkCanvasStore) = remember {
        val db = SketchfyDatabase(driver)
        val repository = NoteRepository(db = db, clock = System::currentTimeMillis)
        val controllerRef = AtomicReference<DesktopWorkspaceController?>(null)
        val inkStore = JvmInkCanvasStore(
            vaultDir = vaultDir,
            onDirty = { canvasId ->
                repository.markEntityDirty(DriveSyncEngine.ENTITY_TYPE_INK, canvasId.value)
                controllerRef.get()?.notifyLocalMutation()
            },
        )
        val imageStore = JvmImageAssetStore(
            vaultDir = vaultDir,
            onDirty = { imageId, ext ->
                repository.markEntityDirty(DriveSyncEngine.ENTITY_TYPE_IMAGE, "${imageId.value}.$ext")
                controllerRef.get()?.notifyLocalMutation()
            },
        )
        val imageImportService = ImageImportService(store = imageStore, clock = System::currentTimeMillis)
        val tokenStore = DesktopTokenStore(vaultDir.resolve("google-oauth-tokens.dpapi"))
        val oauthConfigStore = DesktopOAuthConfigStore(vaultDir.resolve("google-oauth-config.dpapi"))
        val createdController = DesktopWorkspaceController(
            repository = repository,
            imageAssetStore = imageStore,
            imageImportService = imageImportService,
            clock = System::currentTimeMillis,
            syncDependencies = DesktopSyncDependencies(
                inkCanvasStore = inkStore,
                tokenStore = tokenStore,
                loadOAuthConfig = oauthConfigStore::load,
                saveOAuthConfig = oauthConfigStore::save,
                transportFactory = { config -> KtorDriveTransport(http = httpClient, clientConfig = config) },
                signInWithBrowser = { config ->
                    DesktopOAuthHelper(
                        clientConfig = config,
                        http = httpClient,
                        themePaletteProvider = {
                            controllerRef.get()?.state?.value?.activeTheme?.palette
                                ?: BuiltInThemes.CatppuccinMocha.palette
                        },
                    ).signInWithBrowser()
                },
            ),
        )
        controllerRef.set(createdController)
        createdController to inkStore
    }

    val resourcesClosed = remember { AtomicBoolean(false) }
    val closeResourcesOnce = remember {
        {
            if (resourcesClosed.compareAndSet(false, true)) {
                try {
                    controller.close()
                } catch (_: Throwable) {
                    // Best-effort cleanup on shutdown.
                }
                try {
                    httpClient.close()
                } catch (_: Throwable) {
                    // Best-effort cleanup on shutdown.
                }
                try {
                    driver.close()
                } catch (_: Throwable) {
                    // Best-effort cleanup on shutdown.
                }
            }
        }
    }

    Window(
        onCloseRequest = {
            pointerBridge.detach()
            closeResourcesOnce()
            exitApplication()
        },
        title = "Sketchfy",
        state = rememberWindowState(width = 1280.dp, height = 820.dp),
        onPreviewKeyEvent = { event -> handleGlobalKeyEvent(event, controller, surfaceRegistry) },
    ) {
        LaunchedEffect(window) {
            while (!window.isDisplayable) {
                delay(16L)
            }
            try {
                pointerBridge.attach(window)
            } catch (t: Throwable) {
                controller.showToast("Stylus bridge unavailable: ${t.message ?: t::class.simpleName}")
            }
        }

        DisposableEffect(window) {
            onDispose {
                pointerBridge.detach()
                closeResourcesOnce()
            }
        }

        SketchfyDesktopShell(
            controller = controller,
            inkCanvasStore = inkCanvasStore,
            stylusSource = pointerBridge,
            surfaceRegistry = surfaceRegistry,
            parentFrame = window,
        )
    }
}

private fun handleGlobalKeyEvent(
    event: KeyEvent,
    controller: DesktopWorkspaceController,
    surfaceRegistry: InkSurfaceRegistry,
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val primaryModifier = event.isCtrlPressed || event.isMetaPressed
    if (!primaryModifier) return false

    if (event.key == Key.K && !event.isShiftPressed) {
        controller.toggleQuickSearch()
        return true
    }

    if (event.key == Key.V && !event.isShiftPressed) {
        val current = controller.state.value
        if (current.activeView == WorkspaceView.EDITOR &&
            !current.isQuickSearchOpen &&
            !current.isHelpOpen &&
            !current.isSettingsOpen &&
            surfaceRegistry.focusedCanvasId == null
        ) {
            val clipboardImage = DesktopClipboard.readImageFromSystemClipboard()
            if (clipboardImage != null) {
                controller.importImagePayload(clipboardImage)
                return true
            }
        }
    }

    return false
}

@Composable
private fun SketchfyDesktopShell(
    controller: DesktopWorkspaceController,
    inkCanvasStore: InkCanvasStore,
    stylusSource: StylusInputSource,
    surfaceRegistry: InkSurfaceRegistry,
    parentFrame: Frame?,
) {
    val state by controller.state.collectAsState()
    val visibleTreeNodes = remember(state.activeNotes, state.expandedNoteIds) {
        buildVisibleTree(state.activeNotes, state.expandedNoteIds)
    }
    val desktopInkPolicy = remember { InkInteractionPolicy(readOnly = false) }
    var focusedCanvas by remember { mutableStateOf<Pair<BlockId, CanvasId>?>(null) }
    var canvasRevisions by remember { mutableStateOf<Map<CanvasId, Int>>(emptyMap()) }

    val activeNoteId = state.editorState?.note?.id
    LaunchedEffect(activeNoteId, state.activeView) {
        focusedCanvas = null
    }

    val isBlockedByModal = state.isQuickSearchOpen ||
        state.isHelpOpen ||
        state.isSettingsOpen ||
        state.activeView == WorkspaceView.TRASH ||
        state.activeView == WorkspaceView.GRAPH
    LaunchedEffect(isBlockedByModal) {
        surfaceRegistry.setBlockedByModal(isBlockedByModal)
    }

    LaunchedEffect(focusedCanvas) {
        surfaceRegistry.setFocusedCanvas(focusedCanvas?.second)
    }

    LaunchedEffect(state.toastMessage) {
        if (state.toastMessage != null) {
            delay(TOAST_DURATION_MS)
            controller.dismissToast()
        }
    }

    SketchfyTheme(theme = state.activeTheme) {
        val colors = SketchfyTheme.colors
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background),
        ) {
        Row(modifier = Modifier.fillMaxSize()) {
            NoteTreeSidebar(
                nodes = visibleTreeNodes,
                activeNoteId = state.editorState?.note?.id,
                trashedCount = state.trashedNotes.size,
                onSelectNote = { controller.selectNote(it) },
                onCreateNote = { controller.createNote(it) },
                onReparent = { noteId, parentId -> controller.reparentNote(noteId, parentId) },
                onTrashNote = { controller.trashNote(it) },
                onOpenGraph = { controller.openGraph() },
                onOpenTrash = { controller.openTrash() },
                onOpenHelp = { controller.openHelp() },
                onSyncNow = { controller.syncNow() },
                onToggleExpand = { controller.toggleExpand(it) },
                allNotes = state.activeNotes,
                syncStatusLabel = syncStatusBadgeLabel(state.syncState),
                syncStatusColor = syncStatusColor(state.syncState.status),
                onOpenSettings = { controller.openSettings() },
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                when (state.activeView) {
                    WorkspaceView.TRASH -> {
                        TrashScreen(
                            trashedNotes = state.trashedNotes,
                            onRestore = { controller.restoreNote(it) },
                            onPurge = { controller.purgeNote(it) },
                            onClose = { controller.closeTrash() },
                        )
                    }

                    WorkspaceView.GRAPH -> {
                        BlobGraphScreen(
                            activeNotes = state.activeNotes,
                            rawEdges = state.activeLinkEdges,
                            activeNoteId = state.editorState?.note?.id,
                            onOpenNote = { controller.selectNote(it) },
                            onClose = { controller.closeGraph() },
                        )
                    }

                    WorkspaceView.EDITOR -> {
                        val editorState = state.editorState
                        if (editorState != null) {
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
                                onPasteImage = { pasteClipboardImage(controller) },
                                inkCanvasSlot = { block ->
                                    InlineInkCanvasBlock(
                                        block = block,
                                        store = inkCanvasStore,
                                        stylusSource = stylusSource,
                                        policy = desktopInkPolicy,
                                        onExpandFocus = { cid -> focusedCanvas = block.id to cid },
                                        onHeightChanged = { newHeight ->
                                            val latestBlock = controller.state.value.editorState?.note?.blocks
                                                ?.firstOrNull { it.id == block.id } as? InkCanvasBlock
                                                ?: block
                                            controller.dispatchEditorAction(
                                                EditorAction.UpdateInkBlock(
                                                    blockId = block.id,
                                                    logicalHeight = newHeight,
                                                    background = latestBlock.background,
                                                ),
                                            )
                                        },
                                        onBackgroundChanged = { newBackground ->
                                            val latestBlock = controller.state.value.editorState?.note?.blocks
                                                ?.firstOrNull { it.id == block.id } as? InkCanvasBlock
                                                ?: block
                                            controller.dispatchEditorAction(
                                                EditorAction.UpdateInkBlock(
                                                    blockId = block.id,
                                                    logicalHeight = latestBlock.logicalHeight,
                                                    background = newBackground,
                                                ),
                                            )
                                        },
                                        onInteract = {
                                            controller.dispatchEditorAction(EditorAction.FocusBlock(null))
                                        },
                                        onSaveError = { message ->
                                            controller.showToast("Failed to save ink canvas: $message")
                                        },
                                        surfaceRegistry = surfaceRegistry,
                                        refreshKey = (canvasRevisions[block.canvasId] ?: 0) + state.syncReloadGeneration,
                                        clockMs = System::currentTimeMillis,
                                    )
                                },
                                allNotes = state.activeNotes,
                                imageAssetStore = controller.imageAssetStore,
                                onRequestImagePicker = { afterBlockId ->
                                    pickAndImportImage(controller, parentFrame, afterBlockId)
                                },
                            )
                        } else {
                            EmptyWorkspaceView(
                                onCreateNote = { controller.createNote(null) },
                            )
                        }
                    }
                }
            }
        }

        focusedCanvas?.let { (blockId, canvasId) ->
            InkFocusOverlay(
                canvasId = canvasId,
                store = inkCanvasStore,
                stylusSource = stylusSource,
                policy = desktopInkPolicy,
                onClose = {
                    focusedCanvas = null
                    canvasRevisions = canvasRevisions + (canvasId to ((canvasRevisions[canvasId] ?: 0) + 1))
                },
                onCanvasMetadataChanged = { logicalHeight, background ->
                    controller.dispatchEditorAction(
                        EditorAction.UpdateInkBlock(
                            blockId = blockId,
                            logicalHeight = logicalHeight,
                            background = background,
                        ),
                    )
                },
                onSaveError = { message ->
                    controller.showToast("Failed to save ink canvas: $message")
                },
                surfaceRegistry = surfaceRegistry,
                isFocusActive = !isBlockedByModal,
                clockMs = System::currentTimeMillis,
            )
        }

        QuickSearchModal(
            isOpen = state.isQuickSearchOpen,
            onQuery = { controller.updateSearchQuery(it) },
            hits = state.searchHits,
            onSelectHit = { controller.selectSearchHit(it) },
            onDismiss = { controller.closeQuickSearch() },
        )

        ShortcutsHelpPanel(
            isOpen = state.isHelpOpen,
            onDismiss = { controller.closeHelp() },
        )

        SyncSettingsModal(
            isOpen = state.isSettingsOpen,
            syncState = state.syncState,
            exportState = state.exportState,
            themes = state.availableThemes,
            activeThemeId = state.activeTheme.id,
            loadInitialConfig = { controller.loadEditableOAuthConfig() },
            onSaveCredentials = { clientId, clientSecret ->
                controller.saveOAuthConfig(clientId, clientSecret)
            },
            onSignIn = { clientId, clientSecret ->
                if (controller.saveOAuthConfig(clientId, clientSecret)) {
                    controller.signInWithGoogle()
                }
            },
            onCancelSignIn = { controller.cancelSignIn() },
            onSignOut = { controller.signOut() },
            onSyncNow = { controller.syncNow() },
            onExportVault = {
                DesktopClipboard.pickExportDirectory(parentFrame)?.let { dir ->
                    controller.exportVaultToDirectory(dir)
                }
            },
            onSelectTheme = { controller.selectTheme(it) },
            onSaveCustomTheme = { controller.saveCustomTheme(it) },
            onDuplicateTheme = { controller.duplicateTheme(it) },
            onDeleteCustomTheme = { controller.deleteCustomTheme(it) },
            onImportThemeJson = { controller.importThemeJson(it) },
            onCopyThemeJson = { themeId ->
                val json = controller.exportThemeJson(themeId)
                if (json != null && DesktopClipboard.copyTextToSystemClipboard(json)) {
                    controller.showToast("Theme JSON copied")
                } else {
                    controller.showToast("Could not copy Theme JSON")
                }
            },
            onDismiss = { controller.closeSettings() },
        )

        state.toastMessage?.let { message ->
            WorkspaceToastBanner(
                message = message,
                onDismiss = { controller.dismissToast() },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(20.dp),
            )
        }
    }
    }
}

private fun pasteClipboardImage(controller: DesktopWorkspaceController) {
    val payload = DesktopClipboard.readImageFromSystemClipboard()
    if (payload != null) {
        controller.importImagePayload(payload)
    } else {
        controller.showToast("Clipboard does not contain a supported image")
    }
}

private fun pickAndImportImage(
    controller: DesktopWorkspaceController,
    parentFrame: Frame?,
    afterBlockId: BlockId?,
) {
    when (val result = DesktopClipboard.pickImageFile(parentFrame)) {
        ImagePickResult.Cancelled -> Unit
        is ImagePickResult.Invalid -> controller.showToast(result.reason)
        is ImagePickResult.Selected -> controller.importImagePayload(result.payload, afterBlockId = afterBlockId)
    }
}

@Composable
private fun EmptyWorkspaceView(onCreateNote: () -> Unit) {
    val colors = SketchfyTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "No active notes",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.text,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Create a new note or restore one from Trash.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.subtext0,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onCreateNote),
            shape = RoundedCornerShape(8.dp),
            color = colors.primary.copy(alpha = 0.18f),
            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.5f)),
        ) {
            Text(
                text = "+ New Note",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = colors.primary,
            )
        }
    }
}

@Composable
private fun WorkspaceToastBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SketchfyTheme.colors
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onDismiss),
        shape = RoundedCornerShape(8.dp),
        color = colors.surface0,
        border = BorderStroke(1.dp, colors.surface2),
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = colors.text,
            )
            Text(
                text = "×",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = colors.subtext0,
            )
        }
    }
}

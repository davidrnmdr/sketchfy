package com.sketchify.android

import android.app.Application
import app.cash.sqldelight.db.SqlDriver
import com.sketchify.android.auth.AndroidEncryptedAuthStorage
import com.sketchify.android.auth.AndroidOAuthHelper
import com.sketchify.data.AndroidDriverFactory
import com.sketchify.data.AndroidImageAssetStore
import com.sketchify.data.AndroidInkCanvasStore
import com.sketchify.data.InkCanvasStore
import com.sketchify.data.NoteRepository
import com.sketchify.db.SketchifyDatabase
import com.sketchify.ink.ui.ReadOnlyInkCanvasStore
import com.sketchify.sync.DriveSyncEngine
import com.sketchify.sync.KtorDriveTransport
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.atomic.AtomicReference

/**
 * Application-scoped dependency container so SQLite, Ktor HttpClient, OAuth PKCE session,
 * and active Drive syncs survive MainActivity configuration changes and recreations.
 */
class SketchifyApplication : Application() {
    lateinit var driver: SqlDriver
        private set
    lateinit var httpClient: HttpClient
        private set
    lateinit var oauthHelper: AndroidOAuthHelper
        private set
    lateinit var readOnlyInkStore: InkCanvasStore
        private set
    lateinit var controller: AndroidWorkspaceController
        private set

    val ioScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()

        val vaultDir = AndroidDriverFactory.resolveVaultDir(this)
        driver = AndroidDriverFactory.createDriver(this)
        httpClient = HttpClient(OkHttp)
        oauthHelper = AndroidOAuthHelper(http = httpClient)

        val db = SketchifyDatabase(driver)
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
                signInWithBrowser = { clientId, launchBrowser ->
                    oauthHelper.signIn(clientId = clientId, launchBrowser = launchBrowser)
                },
                cancelPendingSignIn = { reason -> oauthHelper.cancelPending(reason) },
            ),
        )
        controllerRef.set(controller)
    }
}

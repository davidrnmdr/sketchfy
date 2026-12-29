package com.sketchify.android.auth

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.sketchify.android.BuildConfig
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.sync.GoogleOAuthConfig
import com.sketchify.sync.GoogleOAuthUrlBuilder
import com.sketchify.sync.KtorDriveTransport
import com.sketchify.sync.OAuthTokens
import com.sketchify.sync.TokenStore
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

private const val ENCRYPTED_PREFS_NAME = "sketchify_oauth_encrypted"
private const val KEY_TOKENS_JSON = "oauth_tokens_json"
private const val KEY_CLIENT_ID = "android_oauth_client_id"
private const val DEFAULT_AUTH_TIMEOUT_MS = 300_000L

private val AuthJson = Json {
    ignoreUnknownKeys = true
    isLenient = false
}

internal sealed interface OAuthCallbackOutcome {
    data class AuthorizationCode(val code: String) : OAuthCallbackOutcome
    data class Failure(val reason: String) : OAuthCallbackOutcome
    data object Ignored : OAuthCallbackOutcome
}

internal object AndroidOAuthRedirect {
    const val DEFAULT_APP_SCHEME: String = "com.sketchify.android"
    const val REDIRECT_PATH: String = "/oauth2redirect"
    const val GOOGLE_CLIENT_ID_SUFFIX: String = ".apps.googleusercontent.com"

    fun reverseClientIdSchemeOrNull(clientId: String): String? {
        val trimmed = clientId.trim()
        if (!trimmed.endsWith(GOOGLE_CLIENT_ID_SUFFIX, ignoreCase = true)) return null
        val prefix = trimmed.dropLast(GOOGLE_CLIENT_ID_SUFFIX.length)
        if (prefix.isEmpty()) return null
        if (!prefix.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }) return null
        return "com.googleusercontent.apps.$prefix"
    }

    fun resolveRedirectScheme(
        clientId: String,
        configuredOAuthScheme: String = BuildConfig.CONFIGURED_OAUTH_SCHEME,
    ): String {
        val reversed = reverseClientIdSchemeOrNull(clientId)
            ?: throw IllegalArgumentException(
                "Android OAuth Client ID must end with $GOOGLE_CLIENT_ID_SUFFIX",
            )
        return if (configuredOAuthScheme.equals(reversed, ignoreCase = true)) {
            reversed
        } else {
            DEFAULT_APP_SCHEME
        }
    }

    fun buildRedirectUri(
        clientId: String,
        configuredOAuthScheme: String = BuildConfig.CONFIGURED_OAUTH_SCHEME,
    ): String = "${resolveRedirectScheme(clientId, configuredOAuthScheme)}:$REDIRECT_PATH"

    fun parseCallback(
        scheme: String?,
        path: String?,
        code: String?,
        state: String?,
        error: String?,
        errorDescription: String?,
        expectedScheme: String,
        expectedState: String,
    ): OAuthCallbackOutcome {
        if (!scheme.equals(expectedScheme, ignoreCase = true) || path != REDIRECT_PATH) {
            return OAuthCallbackOutcome.Ignored
        }
        if (!error.isNullOrBlank()) {
            val detail = errorDescription?.takeIf { it.isNotBlank() } ?: error
            return OAuthCallbackOutcome.Failure("Google OAuth error: $detail")
        }
        if (state != expectedState) {
            return OAuthCallbackOutcome.Failure("OAuth callback state mismatch")
        }
        if (code.isNullOrBlank()) {
            return OAuthCallbackOutcome.Failure("Missing OAuth authorization code")
        }
        return OAuthCallbackOutcome.AuthorizationCode(code)
    }
}

internal object AndroidPkceGenerator {
    private val secureRandom = SecureRandom()
    private val base64Url = Base64.getUrlEncoder().withoutPadding()

    fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return base64Url.encodeToString(bytes)
    }

    fun computeS256Challenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
        return base64Url.encodeToString(digest)
    }

    fun generateState(): String {
        val bytes = ByteArray(24)
        secureRandom.nextBytes(bytes)
        return base64Url.encodeToString(bytes)
    }
}

class AndroidEncryptedAuthStorage(context: Context) : TokenStore {
    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    override fun load(): OAuthTokens? {
        val raw = prefs.getString(KEY_TOKENS_JSON, null) ?: return null
        return try {
            AuthJson.decodeFromString(OAuthTokens.serializer(), raw)
        } catch (_: Throwable) {
            null
        }
    }

    override fun save(tokens: OAuthTokens) {
        val encoded = AuthJson.encodeToString(OAuthTokens.serializer(), tokens)
        prefs.edit().putString(KEY_TOKENS_JSON, encoded).apply()
    }

    override fun clear() {
        prefs.edit().remove(KEY_TOKENS_JSON).apply()
    }

    fun loadClientId(): String {
        val stored = prefs.getString(KEY_CLIENT_ID, null)?.trim().orEmpty()
        return stored.ifEmpty { BuildConfig.DEFAULT_ANDROID_OAUTH_CLIENT_ID.trim() }
    }

    fun saveClientId(clientId: String) {
        val trimmed = clientId.trim()
        prefs.edit().putString(KEY_CLIENT_ID, trimmed).apply()
    }

    fun loadOAuthConfig(): GoogleOAuthConfig? {
        val clientId = loadClientId()
        return if (clientId.isEmpty()) {
            null
        } else {
            // Android uses PKCE S256 only; Google does not issue a client_secret for Android OAuth clients.
            GoogleOAuthConfig(clientId = clientId, clientSecret = null)
        }
    }

    companion object {
        // security-crypto 1.1.0 marks EncryptedSharedPreferences/MasterKey deprecated in favor of
        // raw Tink; suppressed locally so we stay on the stable 1.1.0 release per Plan 5 spec.
        @Suppress("DEPRECATION")
        private fun createEncryptedPrefs(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                ENCRYPTED_PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }
}

class AndroidOAuthHelper(
    private val http: HttpClient,
    private val timeoutMs: Long = DEFAULT_AUTH_TIMEOUT_MS,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val configuredOAuthScheme: String = BuildConfig.CONFIGURED_OAUTH_SCHEME,
) {
    private data class PendingAuthSession(
        val expectedScheme: String,
        val expectedState: String,
        val codeVerifier: String,
        val redirectUri: String,
        val deferredCode: CompletableDeferred<Result<String>>,
        var customTabBackgrounded: Boolean = false,
    )

    private val lock = Any()
    private var pendingSession: PendingAuthSession? = null

    val hasPendingSignIn: Boolean
        get() = synchronized(lock) { pendingSession?.deferredCode?.isActive == true }

    suspend fun signIn(
        clientId: String,
        launchBrowser: (authUrl: String) -> Unit,
    ): Result<OAuthTokens> {
        val trimmedId = clientId.trim()
        if (trimmedId.isEmpty()) {
            return Result.failure(IllegalArgumentException("Android OAuth Client ID is required"))
        }

        if (AndroidOAuthRedirect.reverseClientIdSchemeOrNull(trimmedId) == null) {
            return Result.failure(
                IllegalArgumentException(
                    "Android Client ID must end with ${AndroidOAuthRedirect.GOOGLE_CLIENT_ID_SUFFIX}",
                ),
            )
        }
        val expectedScheme = AndroidOAuthRedirect.resolveRedirectScheme(trimmedId, configuredOAuthScheme)
        val redirectUri = "$expectedScheme:${AndroidOAuthRedirect.REDIRECT_PATH}"
        val codeVerifier = AndroidPkceGenerator.generateCodeVerifier()
        val codeChallenge = AndroidPkceGenerator.computeS256Challenge(codeVerifier)
        val expectedState = AndroidPkceGenerator.generateState()
        val deferredCode = CompletableDeferred<Result<String>>()

        val session = PendingAuthSession(
            expectedScheme = expectedScheme,
            expectedState = expectedState,
            codeVerifier = codeVerifier,
            redirectUri = redirectUri,
            deferredCode = deferredCode,
        )

        synchronized(lock) {
            pendingSession?.deferredCode?.complete(
                Result.failure(IllegalStateException("Superseded by a new sign-in attempt")),
            )
            pendingSession = session
        }

        return try {
            val authUrl = GoogleOAuthUrlBuilder.buildAuthorizationUrl(
                clientId = trimmedId,
                redirectUri = redirectUri,
                codeChallenge = codeChallenge,
                state = expectedState,
            )

            withContext(mainDispatcher) {
                launchBrowser(authUrl)
            }

            // Use withTimeoutOrNull so timeout returns Result.failure rather than throwing
            // TimeoutCancellationException (a CancellationException subclass) and cancelling the caller.
            val callbackResult = withTimeoutOrNull(timeoutMs) {
                deferredCode.await()
            } ?: return Result.failure(IllegalStateException("Google sign-in timed out"))

            val authCode = callbackResult.getOrElse { error ->
                return Result.failure(error)
            }

            val config = GoogleOAuthConfig(clientId = trimmedId, clientSecret = null)
            val transport = KtorDriveTransport(http = http, clientConfig = config)
            val tokens = transport.exchangeAuthCode(
                code = authCode,
                codeVerifier = codeVerifier,
                redirectUri = redirectUri,
            )
            Result.success(tokens)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            synchronized(lock) {
                if (pendingSession === session) {
                    pendingSession = null
                }
            }
        }
    }

    fun handleRedirectIntent(intent: Intent?): Boolean {
        val uri: Uri = intent?.data ?: return false
        return handleCallback(
            scheme = uri.scheme,
            path = uri.path,
            code = uri.getQueryParameter("code"),
            state = uri.getQueryParameter("state"),
            error = uri.getQueryParameter("error"),
            errorDescription = uri.getQueryParameter("error_description"),
        )
    }

    internal fun handleCallback(
        scheme: String?,
        path: String?,
        code: String?,
        state: String?,
        error: String?,
        errorDescription: String?,
    ): Boolean {
        val session = synchronized(lock) { pendingSession } ?: return false
        val outcome = AndroidOAuthRedirect.parseCallback(
            scheme = scheme,
            path = path,
            code = code,
            state = state,
            error = error,
            errorDescription = errorDescription,
            expectedScheme = session.expectedScheme,
            expectedState = session.expectedState,
        )
        return when (outcome) {
            is OAuthCallbackOutcome.AuthorizationCode -> {
                synchronized(lock) {
                    if (pendingSession === session) {
                        session.customTabBackgrounded = false
                    }
                }
                session.deferredCode.complete(Result.success(outcome.code))
                true
            }
            is OAuthCallbackOutcome.Failure -> {
                synchronized(lock) {
                    if (pendingSession === session) {
                        session.customTabBackgrounded = false
                    }
                }
                session.deferredCode.complete(Result.failure(IllegalStateException(outcome.reason)))
                true
            }
            OAuthCallbackOutcome.Ignored -> false
        }
    }

    fun markCustomTabBackgrounded() {
        synchronized(lock) {
            if (pendingSession?.deferredCode?.isActive == true) {
                pendingSession?.customTabBackgrounded = true
            }
        }
    }

    fun consumeCustomTabReturnWithoutRedirect(): Boolean = synchronized(lock) {
        val session = pendingSession
        if (session != null && session.deferredCode.isActive && session.customTabBackgrounded) {
            session.customTabBackgrounded = false
            true
        } else {
            false
        }
    }

    fun cancelPending(reason: String? = null) {
        val session = synchronized(lock) {
            val current = pendingSession
            pendingSession = null
            current
        } ?: return
        if (reason != null) {
            session.deferredCode.complete(Result.failure(IllegalStateException(reason)))
        } else {
            session.deferredCode.cancel()
        }
    }

    companion object {
        fun openChromeCustomTab(
            activity: Activity,
            url: String,
            isDark: Boolean = true,
            toolbarColorArgb: Int = BuiltInThemes.CatppuccinMocha.palette.panel,
        ) {
            val schemeParams = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(toolbarColorArgb)
                .setNavigationBarColor(toolbarColorArgb)
                .build()
            val customTabsIntent = CustomTabsIntent.Builder()
                .setColorScheme(
                    if (isDark) CustomTabsIntent.COLOR_SCHEME_DARK else CustomTabsIntent.COLOR_SCHEME_LIGHT,
                )
                .setDefaultColorSchemeParams(schemeParams)
                .setShowTitle(true)
                .build()
            customTabsIntent.launchUrl(activity, Uri.parse(url))
        }
    }
}

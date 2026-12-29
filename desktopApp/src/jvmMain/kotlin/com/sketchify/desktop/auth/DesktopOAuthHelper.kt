package com.sketchify.desktop.auth

import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.ThemeJsonCodec
import com.sketchify.domain.model.ThemePalette
import com.sketchify.sync.GoogleOAuthConfig
import com.sketchify.sync.GoogleOAuthUrlBuilder
import com.sketchify.sync.KtorDriveTransport
import com.sketchify.sync.OAuthTokens
import com.sketchify.sync.TokenStore
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.awt.Desktop
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemoryLayout.PathElement.groupElement
import java.lang.foreign.MemorySegment
import java.lang.foreign.StructLayout
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Windows DPAPI (`CryptProtectData` / `CryptUnprotectData`) bindings via Java 25 FFM.
 * Encrypts secrets bound to the current Windows user profile without managing a raw key file.
 */
object WindowsDpapi {
    private const val CRYPTPROTECT_UI_FORBIDDEN: Int = 0x1

    private val DATA_BLOB_LAYOUT: StructLayout = MemoryLayout.structLayout(
        ValueLayout.JAVA_INT.withName("cbData"),
        MemoryLayout.paddingLayout(4),
        ValueLayout.ADDRESS.withName("pbData"),
    )

    private val CB_DATA_OFFSET: Long = DATA_BLOB_LAYOUT.byteOffset(groupElement("cbData"))
    private val PB_DATA_OFFSET: Long = DATA_BLOB_LAYOUT.byteOffset(groupElement("pbData"))

    private val CAPTURE_STATE_LAYOUT: StructLayout = Linker.Option.captureStateLayout()
    private val GET_LAST_ERROR_OFFSET: Long = CAPTURE_STATE_LAYOUT.byteOffset(groupElement("GetLastError"))
    private val CAPTURE_GET_LAST_ERROR: Linker.Option = Linker.Option.captureCallState("GetLastError")

    private val linker: Linker = Linker.nativeLinker()
    private val globalArena: Arena = Arena.global()
    private val crypt32: SymbolLookup by lazy { SymbolLookup.libraryLookup("crypt32.dll", globalArena) }
    private val kernel32: SymbolLookup by lazy { SymbolLookup.libraryLookup("kernel32.dll", globalArena) }

    private val cryptProtectDataHandle: MethodHandle by lazy {
        downcall(
            crypt32,
            "CryptProtectData",
            FunctionDescriptor.of(
                ValueLayout.JAVA_INT, // BOOL
                ValueLayout.ADDRESS,  // DATA_BLOB *pDataIn
                ValueLayout.ADDRESS,  // LPCWSTR szDataDescr
                ValueLayout.ADDRESS,  // DATA_BLOB *pOptionalEntropy
                ValueLayout.ADDRESS,  // PVOID pvReserved
                ValueLayout.ADDRESS,  // CRYPTPROTECT_PROMPTSTRUCT *pPromptStruct
                ValueLayout.JAVA_INT, // DWORD dwFlags
                ValueLayout.ADDRESS,  // DATA_BLOB *pDataOut
            ),
            CAPTURE_GET_LAST_ERROR,
        )
    }

    private val cryptUnprotectDataHandle: MethodHandle by lazy {
        downcall(
            crypt32,
            "CryptUnprotectData",
            FunctionDescriptor.of(
                ValueLayout.JAVA_INT, // BOOL
                ValueLayout.ADDRESS,  // DATA_BLOB *pDataIn
                ValueLayout.ADDRESS,  // LPWSTR *ppszDataDescr
                ValueLayout.ADDRESS,  // DATA_BLOB *pOptionalEntropy
                ValueLayout.ADDRESS,  // PVOID pvReserved
                ValueLayout.ADDRESS,  // CRYPTPROTECT_PROMPTSTRUCT *pPromptStruct
                ValueLayout.JAVA_INT, // DWORD dwFlags
                ValueLayout.ADDRESS,  // DATA_BLOB *pDataOut
            ),
            CAPTURE_GET_LAST_ERROR,
        )
    }

    private val localFreeHandle: MethodHandle by lazy {
        downcall(
            kernel32,
            "LocalFree",
            FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS),
        )
    }

    fun isSupported(): Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("win")

    fun protect(plaintext: ByteArray): ByteArray {
        requireWindows()
        return Arena.ofConfined().use { arena ->
            val capturedState = arena.allocate(CAPTURE_STATE_LAYOUT)
            val inputBlob = allocateInputBlob(arena, plaintext)
            val outputBlob = arena.allocate(DATA_BLOB_LAYOUT)
            val ok = cryptProtectDataHandle.invoke(
                capturedState,
                inputBlob,
                MemorySegment.NULL,
                MemorySegment.NULL,
                MemorySegment.NULL,
                MemorySegment.NULL,
                CRYPTPROTECT_UI_FORBIDDEN,
                outputBlob,
            ) as Int
            if (ok == 0) {
                val err = capturedState.get(ValueLayout.JAVA_INT, GET_LAST_ERROR_OFFSET)
                throw IllegalStateException("Windows DPAPI CryptProtectData failed (Win32 error $err)")
            }
            extractAndFreeOutputBlob(outputBlob)
        }
    }

    fun unprotect(ciphertext: ByteArray): ByteArray {
        requireWindows()
        return Arena.ofConfined().use { arena ->
            val capturedState = arena.allocate(CAPTURE_STATE_LAYOUT)
            val inputBlob = allocateInputBlob(arena, ciphertext)
            val outputBlob = arena.allocate(DATA_BLOB_LAYOUT)
            val ok = cryptUnprotectDataHandle.invoke(
                capturedState,
                inputBlob,
                MemorySegment.NULL,
                MemorySegment.NULL,
                MemorySegment.NULL,
                MemorySegment.NULL,
                CRYPTPROTECT_UI_FORBIDDEN,
                outputBlob,
            ) as Int
            if (ok == 0) {
                val err = capturedState.get(ValueLayout.JAVA_INT, GET_LAST_ERROR_OFFSET)
                throw IllegalStateException("Windows DPAPI CryptUnprotectData failed (Win32 error $err)")
            }
            extractAndFreeOutputBlob(outputBlob)
        }
    }

    private fun allocateInputBlob(arena: Arena, bytes: ByteArray): MemorySegment {
        val dataSeg = if (bytes.isEmpty()) {
            arena.allocate(1L)
        } else {
            arena.allocateFrom(ValueLayout.JAVA_BYTE, *bytes)
        }
        val blob = arena.allocate(DATA_BLOB_LAYOUT)
        blob.set(ValueLayout.JAVA_INT, CB_DATA_OFFSET, bytes.size)
        blob.set(ValueLayout.ADDRESS, PB_DATA_OFFSET, dataSeg)
        return blob
    }

    private fun extractAndFreeOutputBlob(outputBlob: MemorySegment): ByteArray {
        val outSize = outputBlob.get(ValueLayout.JAVA_INT, CB_DATA_OFFSET)
        val outPtr = outputBlob.get(ValueLayout.ADDRESS, PB_DATA_OFFSET)
        try {
            if (outSize <= 0 || outPtr == MemorySegment.NULL || outPtr.address() == 0L) {
                return ByteArray(0)
            }
            return outPtr.reinterpret(outSize.toLong()).toArray(ValueLayout.JAVA_BYTE)
        } finally {
            if (outPtr != MemorySegment.NULL && outPtr.address() != 0L) {
                localFreeHandle.invoke(outPtr)
            }
        }
    }

    private fun requireWindows() {
        if (!isSupported()) {
            throw UnsupportedOperationException("Windows DPAPI is only available on Windows")
        }
    }

    private fun downcall(
        lookup: SymbolLookup,
        name: String,
        descriptor: FunctionDescriptor,
        vararg options: Linker.Option,
    ): MethodHandle {
        val symbol = lookup.find(name).orElseThrow { UnsatisfiedLinkError("Missing Win32 symbol: $name") }
        return linker.downcallHandle(symbol, descriptor, *options)
    }
}

class DesktopTokenStore(
    private val tokenFile: Path,
) : TokenStore {
    override fun load(): OAuthTokens? {
        if (Files.notExists(tokenFile)) return null
        return try {
            val encrypted = Files.readAllBytes(tokenFile)
            if (encrypted.isEmpty()) return null
            val plaintext = WindowsDpapi.unprotect(encrypted)
            AuthJson.decodeFromString(OAuthTokens.serializer(), plaintext.toString(StandardCharsets.UTF_8))
        } catch (_: Throwable) {
            null
        }
    }

    override fun save(tokens: OAuthTokens) {
        val plaintext = AuthJson.encodeToString(OAuthTokens.serializer(), tokens).toByteArray(StandardCharsets.UTF_8)
        val encrypted = WindowsDpapi.protect(plaintext)
        atomicWriteBytes(tokenFile, encrypted)
    }

    override fun clear() {
        Files.deleteIfExists(tokenFile)
    }
}

class DesktopOAuthConfigStore(
    private val configFile: Path,
) {
    fun load(): GoogleOAuthConfig? {
        if (Files.notExists(configFile)) return null
        return try {
            val encrypted = Files.readAllBytes(configFile)
            if (encrypted.isEmpty()) return null
            val plaintext = WindowsDpapi.unprotect(encrypted)
            val stored = AuthJson.decodeFromString(
                StoredOAuthConfigDto.serializer(),
                plaintext.toString(StandardCharsets.UTF_8),
            )
            val clientId = stored.clientId.trim()
            if (clientId.isEmpty()) return null
            GoogleOAuthConfig(
                clientId = clientId,
                clientSecret = stored.clientSecret?.trim()?.takeIf { it.isNotEmpty() },
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun save(config: GoogleOAuthConfig) {
        val dto = StoredOAuthConfigDto(
            clientId = config.clientId.trim(),
            clientSecret = config.clientSecret?.trim()?.takeIf { it.isNotEmpty() },
        )
        val plaintext = AuthJson.encodeToString(StoredOAuthConfigDto.serializer(), dto)
            .toByteArray(StandardCharsets.UTF_8)
        val encrypted = WindowsDpapi.protect(plaintext)
        atomicWriteBytes(configFile, encrypted)
    }

    fun clear() {
        Files.deleteIfExists(configFile)
    }
}

class DesktopOAuthHelper(
    private val clientConfig: GoogleOAuthConfig,
    private val http: HttpClient,
    private val closeHttpOnComplete: Boolean = false,
    private val openBrowser: (URI) -> Unit = ::openSystemBrowser,
    private val timeoutMs: Long = DEFAULT_AUTH_TIMEOUT_MS,
    private val serverFactory: (InetSocketAddress) -> HttpServer = { addr -> HttpServer.create(addr, 0) },
    private val themePaletteProvider: () -> ThemePalette = { BuiltInThemes.CatppuccinMocha.palette },
) {
    constructor(clientConfig: GoogleOAuthConfig) : this(
        clientConfig = clientConfig,
        http = HttpClient(CIO),
        closeHttpOnComplete = true,
    )

    suspend fun signInWithBrowser(): Result<OAuthTokens> {
        var server: HttpServer? = null
        var executor: ExecutorService? = null

        return try {
            if (clientConfig.clientId.isBlank()) {
                return Result.failure(IllegalArgumentException("Google OAuth Client ID is required"))
            }

            val codeVerifier = PkceGenerator.generateCodeVerifier()
            val codeChallenge = PkceGenerator.computeS256Challenge(codeVerifier)
            val expectedState = PkceGenerator.generateState()
            val callbackResult = CompletableDeferred<Result<String>>()

            val createdServer = serverFactory(InetSocketAddress(IPV4_LOOPBACK, 0))
            server = createdServer
            val createdExecutor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "sketchify-oauth-callback").apply { isDaemon = true }
            }
            executor = createdExecutor
            createdServer.executor = createdExecutor

            val port = createdServer.address.port
            val redirectUri = "http://127.0.0.1:$port$CALLBACK_PATH"

            createdServer.createContext(CALLBACK_PATH) { exchange ->
                handleCallbackExchange(
                    exchange = exchange,
                    expectedState = expectedState,
                    callbackResult = callbackResult,
                )
            }
            createdServer.start()

            val authUrl = GoogleOAuthUrlBuilder.buildAuthorizationUrl(
                clientId = clientConfig.clientId,
                redirectUri = redirectUri,
                codeChallenge = codeChallenge,
                state = expectedState,
            )

            withContext(Dispatchers.IO) {
                openBrowser(URI.create(authUrl))
            }

            val authCode = (withTimeoutOrNull(timeoutMs) {
                callbackResult.await()
            } ?: return Result.failure(IllegalStateException("Google sign-in timed out")))
                .getOrElse { error ->
                    return Result.failure(error)
                }

            val transport = KtorDriveTransport(http = http, clientConfig = clientConfig)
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
            try {
                server?.stop(0)
            } finally {
                try {
                    executor?.shutdownNow()
                } finally {
                    if (closeHttpOnComplete) {
                        http.close()
                    }
                }
            }
        }
    }

    private fun handleCallbackExchange(
        exchange: HttpExchange,
        expectedState: String,
        callbackResult: CompletableDeferred<Result<String>>,
    ) {
        try {
            val params = parseQueryParams(exchange.requestURI.rawQuery)
            val error = params["error"]
            val state = params["state"]
            val code = params["code"]

            when {
                !error.isNullOrBlank() -> {
                    val detail = params["error_description"] ?: error
                    sendHtmlResponse(
                        exchange = exchange,
                        statusCode = 400,
                        title = "Sign-in cancelled",
                        message = "Google returned an error ($detail). You can close this tab and retry in Sketchify.",
                        isError = true,
                    )
                    callbackResult.complete(Result.failure(IllegalStateException("Google OAuth error: $detail")))
                }
                state != expectedState -> {
                    sendHtmlResponse(
                        exchange = exchange,
                        statusCode = 400,
                        title = "Security check failed",
                        message = "OAuth state verification failed. Please close this tab and try signing in again.",
                        isError = true,
                    )
                    callbackResult.complete(Result.failure(SecurityException("OAuth callback state mismatch")))
                }
                code.isNullOrBlank() -> {
                    sendHtmlResponse(
                        exchange = exchange,
                        statusCode = 400,
                        title = "Missing authorization code",
                        message = "Google did not return an authorization code. Close this tab and retry.",
                        isError = true,
                    )
                    callbackResult.complete(Result.failure(IllegalStateException("Missing OAuth authorization code")))
                }
                else -> {
                    sendHtmlResponse(
                        exchange = exchange,
                        statusCode = 200,
                        title = "Signed in to Sketchify",
                        message = "Google Drive sync is authorized. You can close this tab and return to Sketchify.",
                        isError = false,
                    )
                    callbackResult.complete(Result.success(code))
                }
            }
        } catch (e: Throwable) {
            callbackResult.complete(Result.failure(e))
        } finally {
            exchange.close()
        }
    }

    private fun sendHtmlResponse(
        exchange: HttpExchange,
        statusCode: Int,
        title: String,
        message: String,
        isError: Boolean,
    ) {
        val palette = themePaletteProvider()
        val bg = ThemeJsonCodec.formatHexRgb(palette.background)
        val panel = ThemeJsonCodec.formatHexRgb(palette.panel)
        val border = ThemeJsonCodec.formatHexRgb(palette.surface1)
        val text = ThemeJsonCodec.formatHexRgb(palette.text)
        val subtext = ThemeJsonCodec.formatHexRgb(palette.subtext1)
        val accent = ThemeJsonCodec.formatHexRgb(if (isError) palette.danger else palette.success)
        val html = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <title>Sketchify — ${escapeHtml(title)}</title>
              <style>
                body {
                  margin: 0;
                  min-height: 100vh;
                  display: flex;
                  align-items: center;
                  justify-content: center;
                  background: $bg;
                  color: $text;
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif;
                }
                .card {
                  max-width: 440px;
                  padding: 28px 32px;
                  border-radius: 12px;
                  background: $panel;
                  border: 1px solid $border;
                  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.45);
                }
                h1 {
                  margin: 0 0 12px 0;
                  font-size: 20px;
                  color: $accent;
                }
                p {
                  margin: 0;
                  font-size: 14px;
                  line-height: 1.5;
                  color: $subtext;
                }
              </style>
            </head>
            <body>
              <div class="card">
                <h1>${escapeHtml(title)}</h1>
                <p>${escapeHtml(message)}</p>
              </div>
            </body>
            </html>
        """.trimIndent()
        val bodyBytes = html.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        exchange.sendResponseHeaders(statusCode, bodyBytes.size.toLong())
        exchange.responseBody.use { out ->
            out.write(bodyBytes)
        }
    }

    companion object {
        private const val CALLBACK_PATH = "/callback"
        private const val DEFAULT_AUTH_TIMEOUT_MS = 300_000L
        private val IPV4_LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

        internal fun parseQueryParams(rawQuery: String?): Map<String, String> {
            if (rawQuery.isNullOrBlank()) return emptyMap()
            val result = LinkedHashMap<String, String>()
            for (pair in rawQuery.split('&')) {
                if (pair.isEmpty()) continue
                val eq = pair.indexOf('=')
                if (eq < 0) {
                    val key = URLDecoder.decode(pair, StandardCharsets.UTF_8)
                    result[key] = ""
                } else {
                    val key = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8)
                    val value = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8)
                    result[key] = value
                }
            }
            return result
        }

        private fun escapeHtml(text: String): String = buildString(text.length) {
            for (ch in text) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(ch)
                }
            }
        }

        private fun openSystemBrowser(uri: URI) {
            if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                throw UnsupportedOperationException("System browser launch is not supported on this platform")
            }
            Desktop.getDesktop().browse(uri)
        }
    }
}

internal object PkceGenerator {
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

@Serializable
private data class StoredOAuthConfigDto(
    val clientId: String,
    val clientSecret: String? = null,
)

private val AuthJson = Json {
    ignoreUnknownKeys = true
    isLenient = false
}

private fun atomicWriteBytes(target: Path, bytes: ByteArray) {
    val parent = target.parent
    if (parent != null) {
        Files.createDirectories(parent)
    }
    val tempFile = Files.createTempFile(parent ?: Path.of("."), target.fileName.toString(), ".tmp")
    try {
        Files.write(tempFile, bytes)
        try {
            Files.move(
                tempFile,
                target,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING)
        }
    } catch (e: Throwable) {
        Files.deleteIfExists(tempFile)
        throw e
    }
}

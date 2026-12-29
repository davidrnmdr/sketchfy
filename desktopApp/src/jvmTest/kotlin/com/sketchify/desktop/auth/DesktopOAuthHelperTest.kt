package com.sketchify.desktop.auth

import com.sketchify.sync.GoogleOAuthConfig
import com.sketchify.sync.OAuthTokens
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopOAuthHelperTest {

    private fun withTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("sketchify-oauth-test-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `PkceGenerator matches RFC 7636 Appendix B S256 test vector`() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, PkceGenerator.computeS256Challenge(verifier))

        val generated = PkceGenerator.generateCodeVerifier()
        assertEquals(43, generated.length)
        assertTrue(generated.all { it.isLetterOrDigit() || it == '-' || it == '_' })
    }

    @Test
    fun `WindowsDpapi encrypts and decrypts payloads without exposing plaintext`() {
        if (!WindowsDpapi.isSupported()) return

        val secret = "refresh-token-top-secret-12345".toByteArray(StandardCharsets.UTF_8)
        val encrypted1 = WindowsDpapi.protect(secret)
        val encrypted2 = WindowsDpapi.protect(secret)

        assertFalse(encrypted1.contentEquals(secret))
        assertFalse(encrypted1.contentEquals(encrypted2), "DPAPI should use random entropy per encryption")
        assertContentEquals(secret, WindowsDpapi.unprotect(encrypted1))
        assertContentEquals(secret, WindowsDpapi.unprotect(encrypted2))

        assertContentEquals(ByteArray(0), WindowsDpapi.unprotect(WindowsDpapi.protect(ByteArray(0))))

        val dpapiError = assertFailsWith<IllegalStateException> {
            WindowsDpapi.unprotect("corrupted-not-dpapi".toByteArray(StandardCharsets.UTF_8))
        }
        val errMsg = assertNotNull(dpapiError.message)
        assertTrue(errMsg.contains("Win32 error "), "Expected Win32 error code in message: $errMsg")
        assertFalse(errMsg.contains("Win32 error 0)"), "captureCallState(GetLastError) must capture non-zero Win32 error: $errMsg")
    }

    @Test
    fun `DesktopTokenStore and DesktopOAuthConfigStore persist encrypted files via DPAPI`() = withTempDir { dir ->
        if (!WindowsDpapi.isSupported()) return@withTempDir

        val tokenFile = dir.resolve("tokens.dpapi")
        val tokenStore = DesktopTokenStore(tokenFile)
        assertNull(tokenStore.load())

        val tokens = OAuthTokens(
            accessToken = "ya29.access-secret-value",
            refreshToken = "1//refresh-secret-value",
            expiresAtEpochMs = 1_900_000_000_000L,
        )
        tokenStore.save(tokens)

        val rawTokenBytes = Files.readAllBytes(tokenFile).toString(StandardCharsets.ISO_8859_1)
        assertFalse(rawTokenBytes.contains("refresh-secret-value"), "Token file must be DPAPI-encrypted")
        assertEquals(tokens, tokenStore.load())

        tokenStore.clear()
        assertNull(tokenStore.load())
        assertTrue(Files.notExists(tokenFile))

        val configFile = dir.resolve("oauth-config.dpapi")
        val configStore = DesktopOAuthConfigStore(configFile)
        assertNull(configStore.load())

        val config = GoogleOAuthConfig(
            clientId = "123456.apps.googleusercontent.com",
            clientSecret = "GOCSPX-super-secret-value",
        )
        configStore.save(config)
        val rawConfigBytes = Files.readAllBytes(configFile).toString(StandardCharsets.ISO_8859_1)
        assertFalse(rawConfigBytes.contains("GOCSPX-super-secret-value"), "Client secret must be DPAPI-encrypted")
        assertEquals(config, configStore.load())

        // Corrupt file degrades gracefully to null instead of crashing
        Files.writeString(configFile, "not-valid-dpapi-blob")
        assertNull(configStore.load())
    }

    @Test
    fun `signInWithBrowser completes loopback PKCE flow and exchanges code for tokens`() {
        runBlocking {
        var tokenExchangeForm = ""
        var capturedAuthUri: URI? = null
        var callbackHttpStatus = -1
        var callbackHtml = ""

        val mockEngine = MockEngine { request ->
            tokenExchangeForm = request.body.toByteArray().decodeToString()
            respond(
                content = """{"access_token":"acc-loopback","refresh_token":"ref-loopback","expires_in":3600}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }

        val helper = DesktopOAuthHelper(
            clientConfig = GoogleOAuthConfig(clientId = "desktop-cid", clientSecret = "desktop-sec"),
            http = HttpClient(mockEngine),
            openBrowser = { uri ->
                capturedAuthUri = uri
                val parsed = Url(uri.toString())
                val redirectUri = parsed.parameters["redirect_uri"]!!
                val state = parsed.parameters["state"]!!
                thread(isDaemon = true) {
                    val conn = URI.create("$redirectUri?code=browser-code-77&state=$state")
                        .toURL()
                        .openConnection() as HttpURLConnection
                    callbackHttpStatus = conn.responseCode
                    callbackHtml = conn.inputStream.bufferedReader().readText()
                    conn.disconnect()
                }
            },
            timeoutMs = 10_000L,
        )

        val result = helper.signInWithBrowser()
        assertTrue(result.isSuccess, "Expected success but got ${result.exceptionOrNull()}")

        val tokens = result.getOrThrow()
        assertEquals("acc-loopback", tokens.accessToken)
        assertEquals("ref-loopback", tokens.refreshToken)
        assertEquals(200, callbackHttpStatus)
        assertTrue(callbackHtml.contains("Signed in to Sketchify"))

        val authUrl = Url(assertNotNull(capturedAuthUri).toString())
        val sentChallenge = authUrl.parameters["code_challenge"]!!
        val exchangedParams = DesktopOAuthHelper.parseQueryParams(tokenExchangeForm)
        assertEquals("browser-code-77", exchangedParams["code"])
        assertEquals("desktop-cid", exchangedParams["client_id"])
        assertEquals("desktop-sec", exchangedParams["client_secret"])
        assertEquals(
            sentChallenge,
            PkceGenerator.computeS256Challenge(exchangedParams["code_verifier"]!!),
            "Exchanged code_verifier must hash to the S256 code_challenge sent to browser",
        )
        }
    }

    @Test
    fun `signInWithBrowser rejects mismatched CSRF state without calling token endpoint`() {
        runBlocking {
        val tokenCalls = AtomicInteger(0)
        var callbackHttpStatus = -1

        val mockEngine = MockEngine { _ ->
            tokenCalls.incrementAndGet()
            respond("""{"access_token":"should-not-happen"}""", HttpStatusCode.OK)
        }

        val helper = DesktopOAuthHelper(
            clientConfig = GoogleOAuthConfig(clientId = "desktop-cid", clientSecret = "desktop-sec"),
            http = HttpClient(mockEngine),
            openBrowser = { uri ->
                val redirectUri = Url(uri.toString()).parameters["redirect_uri"]!!
                thread(isDaemon = true) {
                    val conn = URI.create("$redirectUri?code=stolen-code&state=forged-state")
                        .toURL()
                        .openConnection() as HttpURLConnection
                    callbackHttpStatus = conn.responseCode
                    conn.errorStream?.close()
                    conn.disconnect()
                }
            },
            timeoutMs = 10_000L,
        )

        val result = helper.signInWithBrowser()
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertEquals(400, callbackHttpStatus)
        assertEquals(0, tokenCalls.get())
        }
    }

    @Test
    fun `signInWithBrowser binds explicitly to IPv4 127_0_0_1 loopback address`() {
        runBlocking {
            var boundAddress: InetSocketAddress? = null
            val mockEngine = MockEngine { _ ->
                respond(
                    content = """{"access_token":"acc","refresh_token":"ref","expires_in":3600}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
            val helper = DesktopOAuthHelper(
                clientConfig = GoogleOAuthConfig(clientId = "desktop-cid"),
                http = HttpClient(mockEngine),
                openBrowser = { uri ->
                    val parsed = Url(uri.toString())
                    val redirectUri = parsed.parameters["redirect_uri"]!!
                    val state = parsed.parameters["state"]!!
                    thread(isDaemon = true) {
                        val conn = URI.create("$redirectUri?code=ok&state=$state")
                            .toURL()
                            .openConnection() as HttpURLConnection
                        conn.responseCode
                        conn.inputStream.close()
                        conn.disconnect()
                    }
                },
                timeoutMs = 10_000L,
                serverFactory = { addr ->
                    boundAddress = addr
                    HttpServer.create(addr, 0)
                },
            )

            val result = helper.signInWithBrowser()
            assertTrue(result.isSuccess)
            val addr = assertNotNull(boundAddress)
            assertTrue(addr.address is Inet4Address, "Loopback bind must be IPv4, got ${addr.address}")
            assertEquals("127.0.0.1", addr.address.hostAddress)
        }
    }

    @Test
    fun `signInWithBrowser catches server bind IOException and closes owned HttpClient on all failure paths`() {
        runBlocking {
            val httpForBindFailure = HttpClient(MockEngine { _ -> respond("", HttpStatusCode.OK) })
            val bindFailHelper = DesktopOAuthHelper(
                clientConfig = GoogleOAuthConfig(clientId = "desktop-cid"),
                http = httpForBindFailure,
                closeHttpOnComplete = true,
                openBrowser = { error("browser must not open when bind fails") },
                serverFactory = { throw IOException("simulated port bind failure") },
            )

            val bindResult = bindFailHelper.signInWithBrowser()
            assertTrue(bindResult.isFailure)
            assertTrue(bindResult.exceptionOrNull() is IOException)
            assertFalse(httpForBindFailure.isActive, "Owned HttpClient must be closed when HttpServer.create throws")

            val httpForBlankClient = HttpClient(MockEngine { _ -> respond("", HttpStatusCode.OK) })
            val blankClientHelper = DesktopOAuthHelper(
                clientConfig = GoogleOAuthConfig(clientId = "   "),
                http = httpForBlankClient,
                closeHttpOnComplete = true,
                openBrowser = { error("browser must not open when clientId is blank") },
            )

            val blankResult = blankClientHelper.signInWithBrowser()
            assertTrue(blankResult.isFailure)
            assertTrue(blankResult.exceptionOrNull() is IllegalArgumentException)
            assertFalse(httpForBlankClient.isActive, "Owned HttpClient must be closed on blank clientId early return")
        }
    }

    @Test
    fun `signInWithBrowser timeout returns Result failure instead of throwing CancellationException`() {
        runBlocking {
            val http = HttpClient(MockEngine { _ -> error("Token endpoint must not be called on timeout") })
            val helper = DesktopOAuthHelper(
                clientConfig = GoogleOAuthConfig(clientId = "desktop-cid"),
                http = http,
                closeHttpOnComplete = true,
                openBrowser = { _ -> /* Simulate abandoned browser tab */ },
                timeoutMs = 50L,
            )

            val result = helper.signInWithBrowser()
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message?.contains("timed out", ignoreCase = true) == true)
            assertFalse(http.isActive, "Owned HttpClient must be closed on timeout")
        }
    }
}

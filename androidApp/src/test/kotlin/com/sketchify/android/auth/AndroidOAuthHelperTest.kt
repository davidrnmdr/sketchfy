package com.sketchify.android.auth

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidOAuthHelperTest {

    @Test
    fun `resolveRedirectScheme uses package scheme by default and reversed client ID when configured`() {
        val clientId = "1234567890-abc123def.apps.googleusercontent.com"
        val reversed = "com.googleusercontent.apps.1234567890-abc123def"
        assertEquals(reversed, AndroidOAuthRedirect.reverseClientIdSchemeOrNull(clientId))

        assertEquals(
            "com.sketchify.android:/oauth2redirect",
            AndroidOAuthRedirect.buildRedirectUri(
                clientId = clientId,
                configuredOAuthScheme = AndroidOAuthRedirect.DEFAULT_APP_SCHEME,
            ),
        )
        assertEquals(
            "$reversed:/oauth2redirect",
            AndroidOAuthRedirect.buildRedirectUri(
                clientId = clientId,
                configuredOAuthScheme = reversed,
            ),
        )
    }

    @Test
    fun `reverseClientIdSchemeOrNull rejects blank or non-Google client IDs`() {
        assertNull(AndroidOAuthRedirect.reverseClientIdSchemeOrNull(""))
        assertNull(AndroidOAuthRedirect.reverseClientIdSchemeOrNull("   "))
        assertNull(AndroidOAuthRedirect.reverseClientIdSchemeOrNull(".apps.googleusercontent.com"))
        assertNull(AndroidOAuthRedirect.reverseClientIdSchemeOrNull("not-a-google-id"))
        assertNull(AndroidOAuthRedirect.reverseClientIdSchemeOrNull("bad/char.apps.googleusercontent.com"))
    }

    @Test
    fun `parseCallback verifies scheme path state and returns authorization code`() {
        val expectedScheme = "com.googleusercontent.apps.123-abc"
        val expectedState = "state-xyz"

        val ok = AndroidOAuthRedirect.parseCallback(
            scheme = expectedScheme,
            path = "/oauth2redirect",
            code = "auth-code-42",
            state = expectedState,
            error = null,
            errorDescription = null,
            expectedScheme = expectedScheme,
            expectedState = expectedState,
        )
        assertEquals(OAuthCallbackOutcome.AuthorizationCode("auth-code-42"), ok)

        val mismatch = AndroidOAuthRedirect.parseCallback(
            scheme = expectedScheme,
            path = "/oauth2redirect",
            code = "auth-code-42",
            state = "wrong-state",
            error = null,
            errorDescription = null,
            expectedScheme = expectedScheme,
            expectedState = expectedState,
        )
        assertTrue(mismatch is OAuthCallbackOutcome.Failure)

        val ignored = AndroidOAuthRedirect.parseCallback(
            scheme = "https",
            path = "/oauth2redirect",
            code = "auth-code-42",
            state = expectedState,
            error = null,
            errorDescription = null,
            expectedScheme = expectedScheme,
            expectedState = expectedState,
        )
        assertEquals(OAuthCallbackOutcome.Ignored, ignored)
    }

    @Test
    fun `PKCE generator produces RFC 7636 S256 challenge`() {
        val verifier = AndroidPkceGenerator.generateCodeVerifier()
        val challenge = AndroidPkceGenerator.computeS256Challenge(verifier)
        assertTrue(verifier.length >= 43)
        assertTrue(challenge.length == 43)
        assertNotEquals(verifier, challenge)
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            AndroidPkceGenerator.computeS256Challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun `signIn uses com_sketchify_android scheme by default and exchanges PKCE code without client_secret`() = runBlocking {
        val clientId = "987654321-mobile.apps.googleusercontent.com"
        val expectedScheme = AndroidOAuthRedirect.DEFAULT_APP_SCHEME
        var capturedFormParams: Map<String, String> = emptyMap()

        val mockEngine = MockEngine { request ->
            assertEquals("https://oauth2.googleapis.com/token", request.url.toString())
            val form = request.body as FormDataContent
            capturedFormParams = form.formData.entries().associate { (k, v) -> k to v.first() }
            respond(
                content = """{"access_token":"at-123","refresh_token":"rt-456","expires_in":3600}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val http = HttpClient(mockEngine)
        val helper = AndroidOAuthHelper(
            http = http,
            timeoutMs = 5_000L,
            mainDispatcher = Dispatchers.Unconfined,
            configuredOAuthScheme = AndroidOAuthRedirect.DEFAULT_APP_SCHEME,
        )

        var launchedUrl: String? = null
        val signInDeferred = async {
            helper.signIn(clientId = clientId) { url ->
                launchedUrl = url
                val parsed = Url(url)
                val state = parsed.parameters["state"]!!
                assertEquals("S256", parsed.parameters["code_challenge_method"])
                assertEquals("$expectedScheme:/oauth2redirect", parsed.parameters["redirect_uri"])
                assertTrue(
                    helper.handleCallback(
                        scheme = expectedScheme,
                        path = "/oauth2redirect",
                        code = "code-abc",
                        state = state,
                        error = null,
                        errorDescription = null,
                    ),
                )
            }
        }

        val result = signInDeferred.await()
        assertTrue(result.isSuccess)
        val tokens = result.getOrThrow()
        assertEquals("at-123", tokens.accessToken)
        assertEquals("rt-456", tokens.refreshToken)
        assertFalse(helper.hasPendingSignIn)
        assertTrue(!launchedUrl.isNullOrBlank())

        assertEquals(clientId, capturedFormParams["client_id"])
        assertEquals("code-abc", capturedFormParams["code"])
        assertEquals("$expectedScheme:/oauth2redirect", capturedFormParams["redirect_uri"])
        assertEquals("authorization_code", capturedFormParams["grant_type"])
        assertTrue(!capturedFormParams["code_verifier"].isNullOrBlank())
        assertFalse("Android PKCE flow must never send client_secret", "client_secret" in capturedFormParams)
        http.close()
    }

    @Test
    fun `signIn uses reversed client ID scheme when APK was built with matching configuredOAuthScheme`() = runBlocking {
        val clientId = "987654321-mobile.apps.googleusercontent.com"
        val reversedScheme = "com.googleusercontent.apps.987654321-mobile"
        var capturedRedirectUri: String? = null

        val mockEngine = MockEngine { request ->
            val form = request.body as FormDataContent
            capturedRedirectUri = form.formData["redirect_uri"]
            respond(
                content = """{"access_token":"at-rev","refresh_token":"rt-rev","expires_in":3600}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val http = HttpClient(mockEngine)
        val helper = AndroidOAuthHelper(
            http = http,
            timeoutMs = 5_000L,
            mainDispatcher = Dispatchers.Unconfined,
            configuredOAuthScheme = reversedScheme,
        )

        val result = helper.signIn(clientId = clientId) { url ->
            val parsed = Url(url)
            val state = parsed.parameters["state"]!!
            assertEquals("$reversedScheme:/oauth2redirect", parsed.parameters["redirect_uri"])
            assertTrue(
                helper.handleCallback(
                    scheme = reversedScheme,
                    path = "/oauth2redirect",
                    code = "code-rev",
                    state = state,
                    error = null,
                    errorDescription = null,
                ),
            )
        }

        assertTrue(result.isSuccess)
        assertEquals("$reversedScheme:/oauth2redirect", capturedRedirectUri)
        http.close()
    }

    @Test
    fun `signIn timeout returns Result failure instead of throwing CancellationException`() = runBlocking {
        val http = HttpClient(MockEngine { error("Token endpoint must not be called on timeout") })
        val helper = AndroidOAuthHelper(
            http = http,
            timeoutMs = 50L,
            mainDispatcher = Dispatchers.Unconfined,
        )

        val result = helper.signIn("123-timeout.apps.googleusercontent.com") { _ ->
            // Simulate user abandoning Chrome Custom Tabs without redirect
        }

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("timed out", ignoreCase = true) == true)
        assertFalse(helper.hasPendingSignIn)
        http.close()
    }

    @Test
    fun `cancelPending completes signIn with Result failure and clears pending state`() = runBlocking {
        val http = HttpClient(MockEngine { error("Token endpoint must not be called when cancelled") })
        val helper = AndroidOAuthHelper(
            http = http,
            timeoutMs = 5_000L,
            mainDispatcher = Dispatchers.Unconfined,
        )

        val job = async {
            helper.signIn("123-cancel.apps.googleusercontent.com") { _ ->
                helper.markCustomTabBackgrounded()
            }
        }
        while (!helper.hasPendingSignIn) {
            delay(10L)
        }
        assertTrue(helper.consumeCustomTabReturnWithoutRedirect())
        helper.cancelPending("User closed browser")

        val result = job.await()
        assertTrue(result.isFailure)
        assertEquals("User closed browser", result.exceptionOrNull()?.message)
        assertFalse(helper.hasPendingSignIn)
        http.close()
    }
}

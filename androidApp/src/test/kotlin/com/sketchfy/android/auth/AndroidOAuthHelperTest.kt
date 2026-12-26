package com.sketchfy.android.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidOAuthHelperTest {

    @Test
    fun `reverseClientIdSchemeOrNull builds Google reversed client ID scheme`() {
        val clientId = "1234567890-abc123def.apps.googleusercontent.com"
        assertEquals(
            "com.googleusercontent.apps.1234567890-abc123def",
            AndroidOAuthRedirect.reverseClientIdSchemeOrNull(clientId),
        )
        assertEquals(
            "com.googleusercontent.apps.1234567890-abc123def:/oauth2redirect",
            AndroidOAuthRedirect.buildRedirectUri(clientId),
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
        // RFC 7636 Appendix B test vector
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            AndroidPkceGenerator.computeS256Challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }
}

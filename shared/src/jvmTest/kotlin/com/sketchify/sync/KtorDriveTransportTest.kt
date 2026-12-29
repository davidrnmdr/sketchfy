package com.sketchify.sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KtorDriveTransportTest {

    private fun jsonHeaders() = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    @Test
    fun `GoogleOAuthUrlBuilder builds RFC-compliant Google Drive OAuth URL`() {
        val urlString = GoogleOAuthUrlBuilder.buildAuthorizationUrl(
            clientId = "12345.apps.googleusercontent.com",
            redirectUri = "http://127.0.0.1:54321/callback",
            codeChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            state = "csrf-state-xyz",
        )
        val parsed = Url(urlString)
        assertEquals("accounts.google.com", parsed.host)
        assertEquals("/o/oauth2/v2/auth", parsed.encodedPath)
        assertEquals("12345.apps.googleusercontent.com", parsed.parameters["client_id"])
        assertEquals("http://127.0.0.1:54321/callback", parsed.parameters["redirect_uri"])
        assertEquals("code", parsed.parameters["response_type"])
        assertEquals("https://www.googleapis.com/auth/drive.file", parsed.parameters["scope"])
        assertEquals("offline", parsed.parameters["access_type"])
        assertEquals("consent", parsed.parameters["prompt"])
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", parsed.parameters["code_challenge"])
        assertEquals("S256", parsed.parameters["code_challenge_method"])
        assertEquals("csrf-state-xyz", parsed.parameters["state"])
    }

    @Test
    fun `ensureFolder returns existing folder id and escapes Drive query literals`() {
        runBlocking {
        var capturedQuery: String? = null
        var capturedAuth: String? = null
        val engine = MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            capturedQuery = request.url.parameters["q"]
            capturedAuth = request.headers[HttpHeaders.Authorization]
            respond(
                content = """{"files":[{"id":"folder-existing-1"}]}""",
                status = HttpStatusCode.OK,
                headers = jsonHeaders(),
            )
        }
        val transport = KtorDriveTransport(HttpClient(engine), GoogleOAuthConfig("cid"))

        val folderId = transport.ensureFolder("tok-1", "Aaron's \\ Notes", parentId = "root-folder")

        assertEquals("folder-existing-1", folderId)
        assertEquals("Bearer tok-1", capturedAuth)
        assertEquals(
            "name = 'Aaron\\'s \\\\ Notes' and mimeType = 'application/vnd.google-apps.folder' and trashed = false and 'root-folder' in parents",
            capturedQuery,
        )
        }
    }

    @Test
    fun `ensureFolder creates folder when lookup returns empty`() {
        runBlocking {
        val methods = mutableListOf<HttpMethod>()
        var createBody: String? = null
        val engine = MockEngine { request ->
            methods.add(request.method)
            when (request.method) {
                HttpMethod.Get -> {
                    assertTrue(request.url.parameters["q"].orEmpty().contains("'root' in parents"))
                    respond("""{"files":[]}""", HttpStatusCode.OK, jsonHeaders())
                }
                HttpMethod.Post -> {
                    createBody = request.body.toByteArray().decodeToString()
                    respond("""{"id":"folder-new-99"}""", HttpStatusCode.OK, jsonHeaders())
                }
                else -> error("Unexpected method ${request.method}")
            }
        }
        val transport = KtorDriveTransport(HttpClient(engine), GoogleOAuthConfig("cid"))

        val folderId = transport.ensureFolder("tok-1", "Sketchify", parentId = null)

        assertEquals("folder-new-99", folderId)
        assertEquals(listOf(HttpMethod.Get, HttpMethod.Post), methods)
        assertTrue(createBody.orEmpty().contains("\"name\":\"Sketchify\""))
        assertTrue(createBody.orEmpty().contains("\"mimeType\":\"application/vnd.google-apps.folder\""))
        assertFalse(createBody.orEmpty().contains("\"parents\""))
        }
    }

    @Test
    fun `listFiles paginates across nextPageToken and parses RFC3339 timestamps`() {
        runBlocking {
        val seenPageTokens = mutableListOf<String?>()
        val engine = MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            val token = request.url.parameters["pageToken"]
            seenPageTokens.add(token)
            if (token == null) {
                respond(
                    content = """
                        {
                          "nextPageToken": "page-2",
                          "files": [
                            {
                              "id": "f1",
                              "name": "note-1.json",
                              "parents": ["notes-dir"],
                              "mimeType": "application/json",
                              "modifiedTime": "2026-12-25T20:44:22.123Z",
                              "trashed": false
                            }
                          ]
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = jsonHeaders(),
                )
            } else {
                respond(
                    content = """
                        {
                          "files": [
                            {
                              "id": "f2",
                              "name": "note-2.json",
                              "parents": ["notes-dir"],
                              "mimeType": "application/json",
                              "modifiedTime": "2026-12-26T01:00:00Z",
                              "trashed": false
                            }
                          ]
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = jsonHeaders(),
                )
            }
        }
        val transport = KtorDriveTransport(HttpClient(engine), GoogleOAuthConfig("cid"))

        val files = transport.listFiles("tok-1", "notes-dir")

        assertEquals(listOf(null, "page-2"), seenPageTokens)
        assertEquals(2, files.size)
        assertEquals("f1", files[0].fileId)
        assertEquals(Instant.parse("2026-12-25T20:44:22.123Z").toEpochMilli(), files[0].modifiedTimeEpochMs)
        assertEquals("f2", files[1].fileId)
        assertEquals(Instant.parse("2026-12-26T01:00:00Z").toEpochMilli(), files[1].modifiedTimeEpochMs)
        }
    }

    @Test
    fun `uploadFile uses POST with parents for new files and preserves binary payload`() {
        runBlocking {
        var capturedMethod: HttpMethod? = null
        var capturedPath: String? = null
        var capturedUploadType: String? = null
        var capturedContentType: String? = null
        var capturedBody: ByteArray = ByteArray(0)

        val engine = MockEngine { request ->
            capturedMethod = request.method
            capturedPath = request.url.encodedPath
            capturedUploadType = request.url.parameters["uploadType"]
            capturedContentType = request.body.contentType?.toString()
            capturedBody = request.body.toByteArray()
            respond(
                content = """{"id":"created-42","name":"img.png","parents":["images-dir"],"mimeType":"image/png","modifiedTime":"2026-12-25T10:00:00Z"}""",
                status = HttpStatusCode.OK,
                headers = jsonHeaders(),
            )
        }
        val transport = KtorDriveTransport(HttpClient(engine), GoogleOAuthConfig("cid"))
        val binaryPayload = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x00, 0xFF.toByte()) +
            "sketchify_boundary_7f3a9c2e".encodeToByteArray()

        val meta = transport.uploadFile(
            accessToken = "tok-1",
            parentId = "images-dir",
            name = "img.png",
            mimeType = "image/png",
            bytes = binaryPayload,
            existingFileId = null,
        )

        assertEquals(HttpMethod.Post, capturedMethod)
        assertEquals("/upload/drive/v3/files", capturedPath)
        assertEquals("multipart", capturedUploadType)
        assertTrue(capturedContentType.orEmpty().startsWith("multipart/related; boundary=sketchify_boundary_7f3a9c2e_1"))
        val bodyStr = capturedBody.decodeToString()
        assertTrue(bodyStr.contains("\"parents\":[\"images-dir\"]"))
        assertTrue(bodyStr.contains("Content-Type: image/png"))
        assertEquals("created-42", meta.fileId)
        assertEquals("images-dir", meta.parentId)
        }
    }

    @Test
    fun `uploadFile uses PATCH without parents for existing files and maps 404 to NotFound`() {
        runBlocking {
        var capturedMethod: HttpMethod? = null
        var capturedPath: String? = null
        var capturedBodyText = ""

        val patchEngine = MockEngine { request ->
            capturedMethod = request.method
            capturedPath = request.url.encodedPath
            capturedBodyText = request.body.toByteArray().decodeToString()
            respond(
                content = """{"id":"file-77","name":"note.json","parents":["notes-dir"],"mimeType":"application/json"}""",
                status = HttpStatusCode.OK,
                headers = jsonHeaders(),
            )
        }
        val transport = KtorDriveTransport(HttpClient(patchEngine), GoogleOAuthConfig("cid"))
        val updated = transport.uploadFile(
            accessToken = "tok-1",
            parentId = "notes-dir",
            name = "note.json",
            mimeType = "application/json",
            bytes = """{"hello":"world"}""".encodeToByteArray(),
            existingFileId = "file-77",
        )

        assertEquals(HttpMethod.Patch, capturedMethod)
        assertEquals("/upload/drive/v3/files/file-77", capturedPath)
        assertFalse(capturedBodyText.contains("\"parents\""), "PATCH upload must not include parents in metadata")
        assertTrue(capturedBodyText.contains("\"name\":\"note.json\""))
        assertEquals("file-77", updated.fileId)

        val notFoundEngine = MockEngine { _ ->
            respond("""{"error":{"code":404}}""", HttpStatusCode.NotFound, jsonHeaders())
        }
        val notFoundTransport = KtorDriveTransport(HttpClient(notFoundEngine), GoogleOAuthConfig("cid"))
        val err = assertFailsWith<DriveTransportException.NotFound> {
            notFoundTransport.uploadFile("tok-1", "notes-dir", "note.json", "application/json", ByteArray(1), "stale-id")
        }
        assertEquals("stale-id", err.fileId)
        }
    }

    @Test
    fun `downloadFile returns bytes on 200, null on 404, and throws Unauthorized on 401`() {
        runBlocking {
        val expected = byteArrayOf(1, 2, 3, 4, 5)
        val engine = MockEngine { request ->
            assertEquals("media", request.url.parameters["alt"])
            when {
                request.url.encodedPath.endsWith("/ok-id") ->
                    respond(expected, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/octet-stream"))
                request.url.encodedPath.endsWith("/missing-id") ->
                    respond("not found", HttpStatusCode.NotFound)
                else ->
                    respond("unauthorized", HttpStatusCode.Unauthorized)
            }
        }
        val transport = KtorDriveTransport(HttpClient(engine), GoogleOAuthConfig("cid"))

        assertContentEquals(expected, transport.downloadFile("tok", "ok-id"))
        assertNull(transport.downloadFile("tok", "missing-id"))
        assertFailsWith<DriveTransportException.Unauthorized> {
            transport.downloadFile("tok", "expired-id")
        }
        }
    }

    @Test
    fun `deleteFile maps 204 success, 404 NotFound, and 401 Unauthorized`() {
        runBlocking {
        val engine = MockEngine { request ->
            assertEquals(HttpMethod.Delete, request.method)
            when {
                request.url.encodedPath.endsWith("/ok") -> respond("", HttpStatusCode.NoContent)
                request.url.encodedPath.endsWith("/gone") -> respond("", HttpStatusCode.NotFound)
                else -> respond("", HttpStatusCode.Unauthorized)
            }
        }
        val transport = KtorDriveTransport(HttpClient(engine), GoogleOAuthConfig("cid"))

        transport.deleteFile("tok", "ok")
        val notFound = assertFailsWith<DriveTransportException.NotFound> {
            transport.deleteFile("tok", "gone")
        }
        assertEquals("gone", notFound.fileId)
        assertFailsWith<DriveTransportException.Unauthorized> {
            transport.deleteFile("tok", "unauth")
        }
        }
    }

    @Test
    fun `getStartPageToken and listChanges parse Drive changes feed accurately`() {
        runBlocking {
        val engine = MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("/changes/startPageToken") ->
                    respond("""{"startPageToken":"105"}""", HttpStatusCode.OK, jsonHeaders())
                request.url.encodedPath.endsWith("/changes") -> {
                    assertEquals("105", request.url.parameters["pageToken"])
                    assertEquals("true", request.url.parameters["includeRemoved"])
                    respond(
                        content = """
                            {
                              "newStartPageToken": "109",
                              "changes": [
                                {
                                  "fileId": "f-updated",
                                  "removed": false,
                                  "file": {
                                    "id": "f-updated",
                                    "name": "n1.json",
                                    "parents": ["notes-dir"],
                                    "mimeType": "application/json",
                                    "modifiedTime": "2026-12-25T12:00:00Z",
                                    "trashed": false
                                  }
                                },
                                {
                                  "fileId": "f-deleted",
                                  "removed": true
                                }
                              ]
                            }
                        """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders(),
                    )
                }
                else -> error("Unexpected path ${request.url.encodedPath}")
            }
        }
        val transport = KtorDriveTransport(HttpClient(engine), GoogleOAuthConfig("cid"))

        assertEquals("105", transport.getStartPageToken("tok"))
        val page = transport.listChanges("tok", "105")
        assertNull(page.nextPageToken)
        assertEquals("109", page.newStartPageToken)
        assertEquals(2, page.changes.size)
        assertEquals("f-updated", page.changes[0].fileId)
        assertFalse(page.changes[0].removed)
        assertEquals("n1.json", page.changes[0].file?.name)
        assertEquals("f-deleted", page.changes[1].fileId)
        assertTrue(page.changes[1].removed)
        assertNull(page.changes[1].file)
        }
    }

    @Test
    fun `refreshAccessToken includes client_secret only when configured and maps invalid_grant to Unauthorized`() {
        runBlocking {
        val capturedBodies = mutableListOf<String>()
        val engine = MockEngine { request ->
            val form = request.body.toByteArray().decodeToString()
            capturedBodies.add(form)
            if (form.contains("revoked-token")) {
                respond(
                    content = """{"error":"invalid_grant","error_description":"Token has been expired or revoked."}""",
                    status = HttpStatusCode.BadRequest,
                    headers = jsonHeaders(),
                )
            } else {
                respond(
                    content = """{"access_token":"fresh-access","expires_in":3600}""",
                    status = HttpStatusCode.OK,
                    headers = jsonHeaders(),
                )
            }
        }

        val desktopTransport = KtorDriveTransport(
            http = HttpClient(engine),
            clientConfig = GoogleOAuthConfig(clientId = "desktop-cid", clientSecret = "desktop-secret"),
            clock = { 10_000L },
        )
        val desktopTokens = desktopTransport.refreshAccessToken("ref-1")
        assertEquals("fresh-access", desktopTokens.accessToken)
        assertEquals("ref-1", desktopTokens.refreshToken)
        assertEquals(10_000L + 3_600_000L, desktopTokens.expiresAtEpochMs)
        assertTrue(capturedBodies[0].contains("client_secret=desktop-secret"))
        assertTrue(capturedBodies[0].contains("grant_type=refresh_token"))

        val androidTransport = KtorDriveTransport(
            http = HttpClient(engine),
            clientConfig = GoogleOAuthConfig(clientId = "android-cid", clientSecret = null),
            clock = { 20_000L },
        )
        androidTransport.refreshAccessToken("ref-2")
        assertFalse(capturedBodies[1].contains("client_secret="))
        assertTrue(capturedBodies[1].contains("client_id=android-cid"))

        assertFailsWith<DriveTransportException.Unauthorized> {
            desktopTransport.refreshAccessToken("revoked-token")
        }
        }
    }

    @Test
    fun `exchangeAuthCode sends PKCE verifier and optional client_secret`() {
        runBlocking {
        var capturedForm = ""
        val engine = MockEngine { request ->
            assertEquals("https://oauth2.googleapis.com/token", request.url.toString())
            capturedForm = request.body.toByteArray().decodeToString()
            respond(
                content = """{"access_token":"acc-1","refresh_token":"ref-new","expires_in":1800}""",
                status = HttpStatusCode.OK,
                headers = jsonHeaders(),
            )
        }
        val transport = KtorDriveTransport(
            http = HttpClient(engine),
            clientConfig = GoogleOAuthConfig(clientId = "cid-1", clientSecret = "sec-1"),
            clock = { 50_000L },
        )

        val tokens = transport.exchangeAuthCode(
            code = "auth-code-99",
            codeVerifier = "verifier-abc",
            redirectUri = "http://127.0.0.1:43210/callback",
        )

        assertEquals("acc-1", tokens.accessToken)
        assertEquals("ref-new", tokens.refreshToken)
        assertEquals(50_000L + 1_800_000L, tokens.expiresAtEpochMs)
        assertTrue(capturedForm.contains("grant_type=authorization_code"))
        assertTrue(capturedForm.contains("code=auth-code-99"))
        assertTrue(capturedForm.contains("code_verifier=verifier-abc"))
        assertTrue(capturedForm.contains("client_id=cid-1"))
        assertTrue(capturedForm.contains("client_secret=sec-1"))
        }
    }

    @Test
    fun `parseRfc3339ToEpochMs matches java time Instant across formats and rejects malformed input`() {
        val samples = listOf(
            "1970-01-01T00:00:00Z",
            "2024-02-29T23:59:59.999Z",
            "2026-12-25T20:44:22.123456Z",
            "2026-12-25T22:44:22+02:00",
            "2026-12-25T15:44:22.5-05:00",
        )
        for (sample in samples) {
            assertEquals(
                Instant.parse(sample).toEpochMilli(),
                KtorDriveTransport.parseRfc3339ToEpochMs(sample),
                "Mismatch for $sample",
            )
        }
        assertEquals(0L, KtorDriveTransport.parseRfc3339ToEpochMs(null))
        assertEquals(0L, KtorDriveTransport.parseRfc3339ToEpochMs("not-a-timestamp"))
    }
}

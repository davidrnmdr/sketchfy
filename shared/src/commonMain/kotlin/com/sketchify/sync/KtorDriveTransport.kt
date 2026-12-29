package com.sketchify.sync

import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HeaderValueParam
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

object GoogleOAuthUrlBuilder {
    const val DRIVE_FILE_SCOPE: String = "https://www.googleapis.com/auth/drive.file"
    const val AUTHORIZATION_ENDPOINT: String = "https://accounts.google.com/o/oauth2/v2/auth"
    const val TOKEN_ENDPOINT: String = "https://oauth2.googleapis.com/token"

    fun buildAuthorizationUrl(
        clientId: String,
        redirectUri: String,
        codeChallenge: String,
        state: String,
        scope: String = DRIVE_FILE_SCOPE,
    ): String = URLBuilder(AUTHORIZATION_ENDPOINT).apply {
        parameters.append("client_id", clientId)
        parameters.append("redirect_uri", redirectUri)
        parameters.append("response_type", "code")
        parameters.append("scope", scope)
        parameters.append("access_type", "offline")
        parameters.append("prompt", "consent")
        parameters.append("code_challenge", codeChallenge)
        parameters.append("code_challenge_method", "S256")
        parameters.append("state", state)
    }.buildString()
}

class KtorDriveTransport(
    private val http: HttpClient,
    private val clientConfig: GoogleOAuthConfig,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : DriveTransport {

    override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String =
        executeDriveCall {
            val escapedName = escapeDriveQueryLiteral(name)
            val parentClause = if (parentId != null) {
                "'${escapeDriveQueryLiteral(parentId)}' in parents"
            } else {
                "'root' in parents"
            }
            val query = "name = '$escapedName' and mimeType = '$MIME_FOLDER' and trashed = false and $parentClause"

            val listResponse = http.get(FILES_ENDPOINT) {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                parameter("q", query)
                parameter("spaces", "drive")
                parameter("fields", "files(id)")
                parameter("pageSize", "1")
            }
            val listBody = requireSuccessBody(listResponse, notFoundResourceId = parentId)
            val existing = DriveJson.decodeFromString(DriveFileListDto.serializer(), listBody)
            existing.files.firstOrNull()?.id?.takeIf { it.isNotBlank() }?.let { return@executeDriveCall it }

            val createMetadata = DriveCreateFolderRequestDto(
                name = name,
                mimeType = MIME_FOLDER,
                parents = parentId?.let { listOf(it) },
            )
            val createResponse = http.post(FILES_ENDPOINT) {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                parameter("fields", "id")
                setBody(
                    TextContent(
                        text = DriveJson.encodeToString(DriveCreateFolderRequestDto.serializer(), createMetadata),
                        contentType = ContentType.Application.Json,
                    ),
                )
            }
            val createdBody = requireSuccessBody(createResponse, notFoundResourceId = parentId)
            val created = DriveJson.decodeFromString(DriveFileDto.serializer(), createdBody)
            if (created.id.isBlank()) {
                throw DriveTransportException.Network("Google Drive returned empty folder id for '$name'")
            }
            created.id
        }

    override suspend fun listFiles(accessToken: String, parentId: String): List<DriveFileMetadata> =
        executeDriveCall {
            val query = "'${escapeDriveQueryLiteral(parentId)}' in parents and trashed = false"
            val results = mutableListOf<DriveFileMetadata>()
            var pageToken: String? = null

            do {
                val response = http.get(FILES_ENDPOINT) {
                    header(HttpHeaders.Authorization, "Bearer $accessToken")
                    parameter("q", query)
                    parameter("spaces", "drive")
                    parameter("fields", "nextPageToken,files(id,name,parents,mimeType,modifiedTime,trashed)")
                    parameter("pageSize", "1000")
                    if (pageToken != null) {
                        parameter("pageToken", pageToken)
                    }
                }
                val body = requireSuccessBody(response, notFoundResourceId = parentId)
                val page = DriveJson.decodeFromString(DriveFileListDto.serializer(), body)
                for (dto in page.files) {
                    results.add(dto.toMetadata(defaultParentId = parentId))
                }
                pageToken = page.nextPageToken?.takeIf { it.isNotBlank() }
            } while (pageToken != null)

            results
        }

    override suspend fun uploadFile(
        accessToken: String,
        parentId: String,
        name: String,
        mimeType: String,
        bytes: ByteArray,
        existingFileId: String?,
    ): DriveFileMetadata = executeDriveCall {
        val metadataJson = if (existingFileId == null) {
            DriveJson.encodeToString(
                DriveUploadCreateMetadataDto.serializer(),
                DriveUploadCreateMetadataDto(name = name, parents = listOf(parentId)),
            )
        } else {
            DriveJson.encodeToString(
                DriveUploadPatchMetadataDto.serializer(),
                DriveUploadPatchMetadataDto(name = name),
            )
        }
        val boundary = pickSafeBoundary(metadataJson.encodeToByteArray(), bytes)
        val multipartBytes = buildMultipartRelatedBody(
            boundary = boundary,
            metadataJson = metadataJson,
            mediaMimeType = mimeType,
            mediaBytes = bytes,
        )
        val contentType = ContentType(
            contentType = "multipart",
            contentSubtype = "related",
            parameters = listOf(HeaderValueParam("boundary", boundary)),
        )

        val response = if (existingFileId == null) {
            http.post(UPLOAD_FILES_ENDPOINT) {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                parameter("uploadType", "multipart")
                parameter("fields", FILE_FIELDS)
                setBody(ByteArrayContent(multipartBytes, contentType))
            }
        } else {
            http.patch("$UPLOAD_FILES_ENDPOINT/${existingFileId.encodeURLPathPart()}") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                parameter("uploadType", "multipart")
                parameter("fields", FILE_FIELDS)
                setBody(ByteArrayContent(multipartBytes, contentType))
            }
        }

        val body = requireSuccessBody(response, notFoundResourceId = existingFileId ?: parentId)
        val dto = DriveJson.decodeFromString(DriveFileDto.serializer(), body)
        dto.toMetadata(
            defaultParentId = parentId,
            defaultName = name,
            defaultMimeType = mimeType,
        )
    }

    override suspend fun downloadFile(accessToken: String, fileId: String): ByteArray? =
        executeDriveCall {
            val response = http.get("$FILES_ENDPOINT/${fileId.encodeURLPathPart()}") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                parameter("alt", "media")
            }
            when (response.status) {
                HttpStatusCode.NotFound -> null
                HttpStatusCode.Unauthorized -> throw DriveTransportException.Unauthorized()
                else -> {
                    if (!response.status.isSuccess()) {
                        val errorText = response.bodyAsText().take(MAX_ERROR_BODY_LEN)
                        throw DriveTransportException.Network(
                            "Google Drive download failed (${response.status.value}): $errorText",
                        )
                    }
                    response.bodyAsBytes()
                }
            }
        }

    override suspend fun deleteFile(accessToken: String, fileId: String): Unit =
        executeDriveCall {
            val response = http.delete("$FILES_ENDPOINT/${fileId.encodeURLPathPart()}") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
            }
            when (response.status) {
                HttpStatusCode.Unauthorized -> throw DriveTransportException.Unauthorized()
                HttpStatusCode.NotFound -> throw DriveTransportException.NotFound(fileId)
                else -> {
                    if (!response.status.isSuccess()) {
                        val errorText = response.bodyAsText().take(MAX_ERROR_BODY_LEN)
                        throw DriveTransportException.Network(
                            "Google Drive delete failed (${response.status.value}): $errorText",
                        )
                    }
                }
            }
        }

    override suspend fun getStartPageToken(accessToken: String): String =
        executeDriveCall {
            val response = http.get("$CHANGES_ENDPOINT/startPageToken") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
            }
            val body = requireSuccessBody(response)
            val dto = DriveJson.decodeFromString(DriveStartPageTokenDto.serializer(), body)
            if (dto.startPageToken.isBlank()) {
                throw DriveTransportException.Network("Google Drive returned empty startPageToken")
            }
            dto.startPageToken
        }

    override suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage =
        executeDriveCall {
            val response = http.get(CHANGES_ENDPOINT) {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                parameter("pageToken", pageToken)
                parameter("spaces", "drive")
                parameter("includeRemoved", "true")
                parameter(
                    "fields",
                    "nextPageToken,newStartPageToken,changes(fileId,removed,file($FILE_FIELDS))",
                )
            }
            val body = requireSuccessBody(response)
            val dto = DriveJson.decodeFromString(DriveChangesPageDto.serializer(), body)
            DriveChangesPage(
                changes = dto.changes.map { change ->
                    DriveChange(
                        fileId = change.fileId,
                        removed = change.removed,
                        file = change.file?.toMetadata(defaultParentId = ""),
                    )
                },
                nextPageToken = dto.nextPageToken?.takeIf { it.isNotBlank() },
                newStartPageToken = dto.newStartPageToken?.takeIf { it.isNotBlank() },
            )
        }

    override suspend fun refreshAccessToken(refreshToken: String): OAuthTokens =
        executeDriveCall {
            val formParams = Parameters.build {
                append("client_id", clientConfig.clientId)
                clientConfig.clientSecret?.takeIf { it.isNotBlank() }?.let { secret ->
                    append("client_secret", secret)
                }
                append("refresh_token", refreshToken)
                append("grant_type", "refresh_token")
            }
            val response = http.post(GoogleOAuthUrlBuilder.TOKEN_ENDPOINT) {
                setBody(FormDataContent(formParams))
            }
            parseTokenResponse(response, fallbackRefreshToken = refreshToken)
        }

    suspend fun exchangeAuthCode(
        code: String,
        codeVerifier: String,
        redirectUri: String,
    ): OAuthTokens = executeDriveCall {
        val formParams = Parameters.build {
            append("client_id", clientConfig.clientId)
            clientConfig.clientSecret?.takeIf { it.isNotBlank() }?.let { secret ->
                append("client_secret", secret)
            }
            append("code", code)
            append("code_verifier", codeVerifier)
            append("redirect_uri", redirectUri)
            append("grant_type", "authorization_code")
        }
        val response = http.post(GoogleOAuthUrlBuilder.TOKEN_ENDPOINT) {
            setBody(FormDataContent(formParams))
        }
        parseTokenResponse(response, fallbackRefreshToken = "")
    }

    private suspend fun parseTokenResponse(
        response: HttpResponse,
        fallbackRefreshToken: String,
    ): OAuthTokens {
        val body = response.bodyAsText()
        if (response.status == HttpStatusCode.Unauthorized) {
            throw DriveTransportException.Unauthorized("Google OAuth rejected credentials (401)")
        }
        if (response.status == HttpStatusCode.BadRequest) {
            val errorDto = try {
                DriveJson.decodeFromString(OAuthErrorDto.serializer(), body)
            } catch (_: Throwable) {
                null
            }
            if (errorDto?.error == "invalid_grant") {
                val detail = errorDto.errorDescription ?: "invalid_grant"
                throw DriveTransportException.Unauthorized("Google OAuth token expired or revoked: $detail")
            }
            throw DriveTransportException.Network(
                "Google OAuth request rejected (400): ${errorDto?.errorDescription ?: body.take(MAX_ERROR_BODY_LEN)}",
            )
        }
        if (!response.status.isSuccess()) {
            throw DriveTransportException.Network(
                "Google OAuth token endpoint failed (${response.status.value}): ${body.take(MAX_ERROR_BODY_LEN)}",
            )
        }

        val dto = DriveJson.decodeFromString(OAuthTokenResponseDto.serializer(), body)
        if (dto.accessToken.isBlank()) {
            throw DriveTransportException.Network("Google OAuth returned empty access_token")
        }
        return OAuthTokens(
            accessToken = dto.accessToken,
            refreshToken = dto.refreshToken?.takeIf { it.isNotBlank() } ?: fallbackRefreshToken,
            expiresAtEpochMs = clock() + (dto.expiresIn * 1_000L),
        )
    }

    private suspend fun requireSuccessBody(
        response: HttpResponse,
        notFoundResourceId: String? = null,
    ): String {
        val body = response.bodyAsText()
        when (response.status) {
            HttpStatusCode.Unauthorized -> throw DriveTransportException.Unauthorized()
            HttpStatusCode.NotFound -> {
                if (notFoundResourceId != null) {
                    throw DriveTransportException.NotFound(notFoundResourceId)
                }
                throw DriveTransportException.Network(
                    "Google Drive resource not found (404): ${body.take(MAX_ERROR_BODY_LEN)}",
                )
            }
            else -> {
                if (!response.status.isSuccess()) {
                    throw DriveTransportException.Network(
                        "Google Drive request failed (${response.status.value}): ${body.take(MAX_ERROR_BODY_LEN)}",
                    )
                }
                return body
            }
        }
    }

    private suspend inline fun <T> executeDriveCall(block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: DriveTransportException) {
        throw e
    } catch (e: Throwable) {
        throw DriveTransportException.Network(
            message = e.message ?: "Google Drive transport error",
            cause = e,
        )
    }

    private fun DriveFileDto.toMetadata(
        defaultParentId: String,
        defaultName: String = "",
        defaultMimeType: String = "",
    ): DriveFileMetadata = DriveFileMetadata(
        fileId = id,
        name = name.ifBlank { defaultName },
        parentId = parents.firstOrNull().orEmpty().ifBlank { defaultParentId },
        mimeType = mimeType.ifBlank { defaultMimeType },
        modifiedTimeEpochMs = parseRfc3339ToEpochMs(modifiedTime),
        trashed = trashed,
    )

    companion object {
        private const val FILES_ENDPOINT = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD_FILES_ENDPOINT = "https://www.googleapis.com/upload/drive/v3/files"
        private const val CHANGES_ENDPOINT = "https://www.googleapis.com/drive/v3/changes"
        private const val MIME_FOLDER = "application/vnd.google-apps.folder"
        private const val FILE_FIELDS = "id,name,parents,mimeType,modifiedTime,trashed"
        private const val MAX_ERROR_BODY_LEN = 300
        private const val DEFAULT_BOUNDARY = "sketchify_boundary_7f3a9c2e"

        private val DriveJson = Json {
            ignoreUnknownKeys = true
            isLenient = false
        }

        internal fun escapeDriveQueryLiteral(value: String): String =
            value.replace("\\", "\\\\").replace("'", "\\'")

        internal fun buildMultipartRelatedBody(
            boundary: String,
            metadataJson: String,
            mediaMimeType: String,
            mediaBytes: ByteArray,
        ): ByteArray {
            val headerPart = buildString {
                append("--").append(boundary).append("\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(metadataJson).append("\r\n")
                append("--").append(boundary).append("\r\n")
                append("Content-Type: ").append(mediaMimeType).append("\r\n\r\n")
            }.encodeToByteArray()
            val footerPart = "\r\n--$boundary--\r\n".encodeToByteArray()

            val result = ByteArray(headerPart.size + mediaBytes.size + footerPart.size)
            headerPart.copyInto(result, destinationOffset = 0)
            mediaBytes.copyInto(result, destinationOffset = headerPart.size)
            footerPart.copyInto(result, destinationOffset = headerPart.size + mediaBytes.size)
            return result
        }

        private fun pickSafeBoundary(metadataBytes: ByteArray, mediaBytes: ByteArray): String {
            var candidate = DEFAULT_BOUNDARY
            var suffix = 1
            while (containsSubarray(metadataBytes, candidate.encodeToByteArray()) ||
                containsSubarray(mediaBytes, candidate.encodeToByteArray())
            ) {
                candidate = "${DEFAULT_BOUNDARY}_$suffix"
                suffix++
            }
            return candidate
        }

        private fun containsSubarray(haystack: ByteArray, needle: ByteArray): Boolean {
            if (needle.isEmpty() || needle.size > haystack.size) return false
            val lastStart = haystack.size - needle.size
            outer@ for (i in 0..lastStart) {
                for (j in needle.indices) {
                    if (haystack[i + j] != needle[j]) continue@outer
                }
                return true
            }
            return false
        }

        internal fun parseRfc3339ToEpochMs(raw: String?): Long {
            val text = raw?.trim().orEmpty()
            if (text.length < 20) return 0L
            if (text[4] != '-' || text[7] != '-' || (text[10] != 'T' && text[10] != 't') ||
                text[13] != ':' || text[16] != ':'
            ) {
                return 0L
            }

            val year = text.substring(0, 4).toIntOrNull() ?: return 0L
            val month = text.substring(5, 7).toIntOrNull() ?: return 0L
            val day = text.substring(8, 10).toIntOrNull() ?: return 0L
            val hour = text.substring(11, 13).toIntOrNull() ?: return 0L
            val minute = text.substring(14, 16).toIntOrNull() ?: return 0L
            val second = text.substring(17, 19).toIntOrNull() ?: return 0L

            if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..60) {
                return 0L
            }

            var idx = 19
            var millis = 0L
            if (idx < text.length && text[idx] == '.') {
                idx++
                val fracStart = idx
                while (idx < text.length && text[idx].isDigit()) {
                    idx++
                }
                val frac = text.substring(fracStart, idx)
                if (frac.isEmpty()) return 0L
                val padded = (frac + "000").substring(0, 3)
                millis = padded.toLongOrNull() ?: return 0L
            }

            val tzOffsetSeconds = when {
                idx == text.length - 1 && (text[idx] == 'Z' || text[idx] == 'z') -> 0L
                idx + 6 == text.length && (text[idx] == '+' || text[idx] == '-') && text[idx + 3] == ':' -> {
                    val sign = if (text[idx] == '+') 1L else -1L
                    val tzHours = text.substring(idx + 1, idx + 3).toLongOrNull() ?: return 0L
                    val tzMinutes = text.substring(idx + 4, idx + 6).toLongOrNull() ?: return 0L
                    if (tzHours > 23 || tzMinutes > 59) return 0L
                    sign * (tzHours * 3600L + tzMinutes * 60L)
                }
                else -> return 0L
            }

            val daysSinceEpoch = daysFromCivil(year, month, day)
            val totalSeconds = daysSinceEpoch * 86_400L +
                hour * 3_600L +
                minute * 60L +
                second -
                tzOffsetSeconds
            return totalSeconds * 1_000L + millis
        }

        private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
            val adjustedYear = if (month <= 2) year - 1 else year
            val era = (if (adjustedYear >= 0) adjustedYear else adjustedYear - 399) / 400
            val yearOfEra = adjustedYear - era * 400
            val adjustedMonth = month + if (month > 2) -3 else 9
            val dayOfYear = (153 * adjustedMonth + 2) / 5 + day - 1
            val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
            return era * 146_097L + dayOfEra - 719_468L
        }
    }
}

@Serializable
private data class DriveCreateFolderRequestDto(
    val name: String,
    val mimeType: String,
    val parents: List<String>? = null,
)

@Serializable
private data class DriveUploadCreateMetadataDto(
    val name: String,
    val parents: List<String>,
)

@Serializable
private data class DriveUploadPatchMetadataDto(
    val name: String,
)

@Serializable
private data class DriveFileDto(
    val id: String = "",
    val name: String = "",
    val parents: List<String> = emptyList(),
    val mimeType: String = "",
    val modifiedTime: String? = null,
    val trashed: Boolean = false,
)

@Serializable
private data class DriveFileListDto(
    val files: List<DriveFileDto> = emptyList(),
    val nextPageToken: String? = null,
)

@Serializable
private data class DriveStartPageTokenDto(
    val startPageToken: String = "",
)

@Serializable
private data class DriveChangeDto(
    val fileId: String = "",
    val removed: Boolean = false,
    val file: DriveFileDto? = null,
)

@Serializable
private data class DriveChangesPageDto(
    val changes: List<DriveChangeDto> = emptyList(),
    val nextPageToken: String? = null,
    val newStartPageToken: String? = null,
)

@Serializable
private data class OAuthTokenResponseDto(
    @SerialName("access_token") val accessToken: String = "",
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long = 3600L,
)

@Serializable
private data class OAuthErrorDto(
    val error: String = "",
    @SerialName("error_description") val errorDescription: String? = null,
)

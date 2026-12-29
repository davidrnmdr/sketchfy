package com.sketchify.sync

import kotlinx.serialization.Serializable

data class GoogleOAuthConfig(
    val clientId: String,
    val clientSecret: String? = null,
)

@Serializable
data class OAuthTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochMs: Long,
)

interface TokenStore {
    fun load(): OAuthTokens?
    fun save(tokens: OAuthTokens)
    fun clear()
}

data class DriveFileMetadata(
    val fileId: String,
    val name: String,
    val parentId: String,
    val mimeType: String,
    val modifiedTimeEpochMs: Long = 0L,
    val trashed: Boolean = false,
)

data class DriveChange(
    val fileId: String,
    val removed: Boolean,
    val file: DriveFileMetadata? = null,
)

data class DriveChangesPage(
    val changes: List<DriveChange>,
    val nextPageToken: String? = null,
    val newStartPageToken: String? = null,
)

sealed class DriveTransportException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    class Unauthorized(
        message: String = "Google Drive access token rejected (401)",
        cause: Throwable? = null,
    ) : DriveTransportException(message, cause)

    class NotFound(
        val fileId: String,
        message: String = "Google Drive file not found: $fileId",
        cause: Throwable? = null,
    ) : DriveTransportException(message, cause)

    class Network(
        message: String,
        cause: Throwable? = null,
    ) : DriveTransportException(message, cause)
}

interface DriveTransport {
    suspend fun ensureFolder(accessToken: String, name: String, parentId: String? = null): String
    suspend fun listFiles(accessToken: String, parentId: String): List<DriveFileMetadata>
    suspend fun uploadFile(
        accessToken: String,
        parentId: String,
        name: String,
        mimeType: String,
        bytes: ByteArray,
        existingFileId: String? = null,
    ): DriveFileMetadata
    suspend fun downloadFile(accessToken: String, fileId: String): ByteArray?
    suspend fun deleteFile(accessToken: String, fileId: String)
    suspend fun getStartPageToken(accessToken: String): String
    suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage
    suspend fun refreshAccessToken(refreshToken: String): OAuthTokens
}

sealed interface SyncResult {
    data class Success(
        val pushed: Int,
        val pulled: Int,
        val conflicts: Int,
    ) : SyncResult

    data object AuthRequired : SyncResult

    data class NetworkError(val message: String) : SyncResult
}

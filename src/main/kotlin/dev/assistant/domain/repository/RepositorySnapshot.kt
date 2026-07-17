package dev.assistant.domain.repository

import kotlinx.serialization.Serializable

@Serializable
data class RepositorySnapshot(
    val provider: String,
    val owner: String,
    val name: String,
    val ref: String,
    val defaultBranch: String?,
    val resolvedBranch: String?,
    val commitSha: String?,
    val syncedAt: String,
    val remoteTreeTruncated: Boolean,
    val files: List<RepositorySnapshotFile>,
    val skippedFiles: List<SkippedRepositoryFile>,
)

@Serializable
data class RepositorySnapshotFile(
    val path: String,
    val sha: String?,
    val size: Long?,
    val localPath: String,
    val truncated: Boolean,
)

@Serializable
data class SkippedRepositoryFile(
    val path: String,
    val reason: String,
)

data class RepositoryDocument(
    val path: String,
    val sha: String?,
    val size: Long?,
    val content: String,
    val truncated: Boolean,
)
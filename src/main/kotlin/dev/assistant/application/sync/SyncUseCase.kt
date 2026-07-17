package dev.assistant.application.sync

import dev.assistant.config.AppConfig
import dev.assistant.domain.repository.RepositoryDocument
import dev.assistant.domain.repository.RepositorySnapshot
import dev.assistant.domain.repository.RepositorySnapshotFile
import dev.assistant.domain.repository.SkippedRepositoryFile
import dev.assistant.infrastructure.mcp.McpClientFactory
import dev.assistant.infrastructure.storage.FileRepositorySnapshotStorage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.nio.file.Path
import java.time.Instant

class SyncUseCase(
    private val config: AppConfig,
    private val mcpClientFactory: McpClientFactory,
    private val snapshotStorage: FileRepositorySnapshotStorage,
) {

    fun sync(): SyncReport {
        val githubServer = config.mcp.servers["github"]
            ?: error("MCP server 'github' is not configured")

        mcpClientFactory.create(
            serverName = "github",
            serverConfig = githubServer,
        ).use { client ->
            client.connect()

            val repositoryPayload = client.callTool(
                name = "github_get_repository",
                arguments = buildJsonObject {
                    put("owner", config.repository.owner)
                    put("repo", config.repository.name)
                },
            )

            val branchPayload = client.callTool(
                name = "github_get_branch",
                arguments = buildJsonObject {
                    put("owner", config.repository.owner)
                    put("repo", config.repository.name)
                    put("branch", config.repository.ref)
                },
            )

            val filesPayload = client.callTool(
                name = "github_list_files",
                arguments = buildJsonObject {
                    put("owner", config.repository.owner)
                    put("repo", config.repository.name)
                    put("ref", config.repository.ref)
                    put("recursive", true)
                },
            )

            val repository = repositoryPayload.resultObject()
            val branch = branchPayload.resultObject()
            val fileTree = filesPayload.resultObject()

            val allRemoteFiles = fileTree["files"]
                ?.jsonArray
                ?.map { it.jsonObject }
                .orEmpty()

            val skipped = mutableListOf<SkippedRepositoryFile>()

            val matchedFiles = allRemoteFiles.filter { file ->
                val path = file.string("path") ?: return@filter false

                val included = RepositoryPathMatcher.shouldInclude(
                    path = path,
                    include = config.repository.include,
                    exclude = config.repository.exclude,
                )

                if (!included) {
                    skipped += SkippedRepositoryFile(
                        path = path,
                        reason = "not matched by include/exclude rules",
                    )
                }

                included
            }

            val documents = matchedFiles.mapNotNull { file ->
                val path = file.string("path")
                    ?: return@mapNotNull null

                runCatching {
                    val filePayload = client.callTool(
                        name = "github_get_file",
                        arguments = buildJsonObject {
                            put("owner", config.repository.owner)
                            put("repo", config.repository.name)
                            put("path", path)
                            put("ref", config.repository.ref)
                            put("maxChars", 200_000)
                        },
                    )

                    val fileResult = filePayload.resultObject()

                    RepositoryDocument(
                        path = path,
                        sha = fileResult.string("sha") ?: file.string("sha"),
                        size = fileResult.long("size") ?: file.long("size"),
                        content = fileResult.string("content").orEmpty(),
                        truncated = fileResult.boolean("truncated") ?: false,
                    )
                }.getOrElse { error ->
                    skipped += SkippedRepositoryFile(
                        path = path,
                        reason = error.message ?: "failed to read file",
                    )

                    null
                }
            }

            val snapshotFiles = documents.map { document ->
                RepositorySnapshotFile(
                    path = document.path,
                    sha = document.sha,
                    size = document.size,
                    localPath = "documents/${document.path}",
                    truncated = document.truncated,
                )
            }

            val snapshot = RepositorySnapshot(
                provider = config.repository.provider,
                owner = config.repository.owner,
                name = config.repository.name,
                ref = config.repository.ref,
                defaultBranch = repository.string("defaultBranch"),
                resolvedBranch = branch.string("name"),
                commitSha = branch.string("commitSha"),
                syncedAt = Instant.now().toString(),
                remoteTreeTruncated = fileTree.boolean("truncated") ?: false,
                files = snapshotFiles,
                skippedFiles = skipped,
            )

            val storagePath = snapshotStorage.save(
                snapshot = snapshot,
                documents = documents,
            )

            return SyncReport(
                repository = "${config.repository.owner}/${config.repository.name}",
                ref = config.repository.ref,
                commitSha = snapshot.commitSha,
                totalRemoteFiles = allRemoteFiles.size,
                matchedFiles = matchedFiles.size,
                savedDocuments = documents.size,
                skippedFiles = skipped.size,
                storagePath = storagePath,
            )
        }
    }

    private fun JsonObject.resultObject(): JsonObject {
        return this["result"]?.jsonObject ?: this
    }

    private fun JsonObject.string(name: String): String? {
        return this[name]?.jsonPrimitive?.contentOrNull
    }

    private fun JsonObject.long(name: String): Long? {
        return this[name]?.jsonPrimitive?.longOrNull
    }

    private fun JsonObject.boolean(name: String): Boolean? {
        return this[name]?.jsonPrimitive?.booleanOrNull
    }
}

data class SyncReport(
    val repository: String,
    val ref: String,
    val commitSha: String?,
    val totalRemoteFiles: Int,
    val matchedFiles: Int,
    val savedDocuments: Int,
    val skippedFiles: Int,
    val storagePath: Path,
)
package dev.assistant.config

import kotlinx.serialization.Serializable
import java.nio.file.Path

@Serializable
data class AssistantConfigFile(
    val repository: RepositoryConfig,
    val localProject: LocalProjectConfig? = null,
    val mcp: McpConfig,
    val storage: StorageConfig = StorageConfig(),
    val sync: SyncConfig = SyncConfig(),
    val llm: LlmConfig,
    val embeddings: EmbeddingsConfig,
)

@Serializable
data class RepositoryConfig(
    val provider: String,
    val owner: String,
    val name: String,
    val ref: String = "main",
    val include: List<String> = emptyList(),
    val exclude: List<String> = emptyList(),
)

@Serializable
data class LocalProjectConfig(
    val path: String,
)

@Serializable
data class McpConfig(
    val servers: Map<String, McpServerConfig> = emptyMap(),
)

@Serializable
data class McpServerConfig(
    val transport: String,
    val command: String? = null,
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val url: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class StorageConfig(
    val path: String = ".assistant/storage",
)

@Serializable
data class SyncConfig(
    val mode: String = "snapshot-and-index",
)

@Serializable
data class LlmConfig(
    val provider: String,
    val model: String,
    val baseUrl: String,
    val apiKeyEnv: String,
)

@Serializable
data class EmbeddingsConfig(
    val provider: String,
    val model: String,
    val baseUrl: String,
)

data class AppConfig(
    val configPath: Path,
    val repository: RepositoryConfig,
    val localProjectPath: Path?,
    val mcp: McpConfig,
    val storagePath: Path,
    val sync: SyncConfig,
    val llm: LlmConfig,
    val embeddings: EmbeddingsConfig,
)
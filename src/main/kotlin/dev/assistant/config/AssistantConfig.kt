package dev.assistant.config

import kotlinx.serialization.Serializable
import java.nio.file.Path

@Serializable
data class AssistantConfigFile(
    val targetProjectPath: String,
    val ragIndexPath: String = ".assistant/rag-index",
    val reportsPath: String = ".assistant/reports",
    val llm: LlmConfig = LlmConfig(),
    val embeddings: EmbeddingsConfig = EmbeddingsConfig(),
)

@Serializable
data class LlmConfig(
    val provider: String = "ollama",
    val model: String = "qwen2.5:3b",
    val baseUrl: String = "http://localhost:11434/",
)

@Serializable
data class EmbeddingsConfig(
    val provider: String = "ollama",
    val model: String = "bge-m3",
    val baseUrl: String = "http://localhost:11434/",
)

data class AppConfig(
    val configPath: Path,
    val targetProjectPath: Path,
    val ragIndexPath: Path,
    val reportsPath: Path,
    val llm: LlmConfig,
    val embeddings: EmbeddingsConfig,
)
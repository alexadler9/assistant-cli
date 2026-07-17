package dev.assistant.domain.rag

import kotlinx.serialization.Serializable

@Serializable
data class DocumentChunk(
    val id: String,
    val sourcePath: String,
    val chunkIndex: Int,
    val text: String,
    val startLine: Int? = null,
    val endLine: Int? = null,
)

@Serializable
data class IndexedChunk(
    val chunk: DocumentChunk,
    val embedding: List<Double>,
)

@Serializable
data class RagIndex(
    val repository: String,
    val ref: String,
    val commitSha: String?,
    val createdAt: String,
    val embeddingProvider: String,
    val embeddingModel: String,
    val chunks: List<IndexedChunk>,
)
package dev.assistant.application.rag

import dev.assistant.domain.rag.IndexedChunk
import dev.assistant.infrastructure.embedding.EmbeddingGateway
import dev.assistant.infrastructure.storage.FileRagIndexReader
import kotlin.math.sqrt

class RagSearcher(
    private val embeddingGateway: EmbeddingGateway,
    private val indexReader: FileRagIndexReader,
    private val topK: Int = 6,
) {

    fun search(query: String): List<RagSearchResult> {
        val index = indexReader.readOrNull()
            ?: return emptyList()

        if (index.chunks.isEmpty()) {
            return emptyList()
        }

        val queryEmbedding = embeddingGateway.embed(listOf(query)).first()

        return index.chunks
            .map { indexedChunk ->
                RagSearchResult(
                    indexedChunk = indexedChunk,
                    score = cosineSimilarity(
                        left = queryEmbedding,
                        right = indexedChunk.embedding,
                    ),
                    repository = index.repository,
                    ref = index.ref,
                    commitSha = index.commitSha,
                )
            }
            .sortedByDescending { it.score }
            .take(topK)
    }

    private fun cosineSimilarity(
        left: List<Double>,
        right: List<Double>,
    ): Double {
        if (left.isEmpty() || right.isEmpty() || left.size != right.size) {
            return 0.0
        }

        var dot = 0.0
        var leftNorm = 0.0
        var rightNorm = 0.0

        for (index in left.indices) {
            dot += left[index] * right[index]
            leftNorm += left[index] * left[index]
            rightNorm += right[index] * right[index]
        }

        val denominator = sqrt(leftNorm) * sqrt(rightNorm)

        return if (denominator == 0.0) {
            0.0
        } else {
            dot / denominator
        }
    }
}

data class RagSearchResult(
    val indexedChunk: IndexedChunk,
    val score: Double,
    val repository: String,
    val ref: String,
    val commitSha: String?,
)
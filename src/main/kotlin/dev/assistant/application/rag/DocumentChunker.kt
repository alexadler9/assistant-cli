package dev.assistant.application.rag

import dev.assistant.domain.rag.DocumentChunk
import dev.assistant.domain.repository.RepositoryDocument

interface DocumentChunker {
    fun chunk(documents: List<RepositoryDocument>): List<DocumentChunk>
}
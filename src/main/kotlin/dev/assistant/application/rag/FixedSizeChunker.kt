package dev.assistant.application.rag

import dev.assistant.domain.rag.DocumentChunk
import dev.assistant.domain.repository.RepositoryDocument

class FixedSizeChunker(
    private val maxChars: Int = 2_400,
    private val overlapLines: Int = 8,
) : DocumentChunker {

    override fun chunk(documents: List<RepositoryDocument>): List<DocumentChunk> {
        return documents.flatMap { document ->
            chunkDocument(document)
        }
    }

    private fun chunkDocument(document: RepositoryDocument): List<DocumentChunk> {
        val normalizedContent = document.content
            .replace("\r\n", "\n")
            .replace("\r", "\n")

        if (normalizedContent.isBlank()) {
            return emptyList()
        }

        val lines = normalizedContent.lines()
        val chunks = mutableListOf<DocumentChunk>()

        var startLineIndex = 0
        var chunkIndex = 0

        while (startLineIndex < lines.size) {
            var endLineExclusive = startLineIndex
            var chars = 0

            while (endLineExclusive < lines.size) {
                val nextLineSize = lines[endLineExclusive].length + 1

                if (endLineExclusive > startLineIndex && chars + nextLineSize > maxChars) {
                    break
                }

                chars += nextLineSize
                endLineExclusive++
            }

            val chunkText = lines
                .subList(startLineIndex, endLineExclusive)
                .joinToString("\n")
                .trim()

            if (chunkText.isNotBlank()) {
                chunks += DocumentChunk(
                    id = "${document.path}#$chunkIndex",
                    sourcePath = document.path,
                    chunkIndex = chunkIndex,
                    text = chunkText,
                    startLine = startLineIndex + 1,
                    endLine = endLineExclusive,
                )
            }

            if (endLineExclusive >= lines.size) {
                break
            }

            val nextStart = maxOf(
                a = 0,
                b = endLineExclusive - overlapLines,
            )

            startLineIndex = if (nextStart <= startLineIndex) {
                endLineExclusive
            } else {
                nextStart
            }

            chunkIndex++
        }

        return chunks
    }
}
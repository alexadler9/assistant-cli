package dev.assistant.infrastructure.storage

import dev.assistant.domain.rag.DocumentChunk
import dev.assistant.domain.rag.RagIndex
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

class FileRagIndexStorage(
    private val json: Json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    },
) {

    fun save(
        snapshotRoot: Path,
        chunks: List<DocumentChunk>,
        index: RagIndex,
    ): RagIndexSaveResult {
        Files.createDirectories(snapshotRoot)

        val chunksPath = snapshotRoot.resolve("chunks.json")
        val indexPath = snapshotRoot.resolve("rag-index.json")

        Files.writeString(
            chunksPath,
            json.encodeToString(chunks),
        )

        Files.writeString(
            indexPath,
            json.encodeToString(index),
        )

        return RagIndexSaveResult(
            chunksPath = chunksPath,
            indexPath = indexPath,
        )
    }
}

data class RagIndexSaveResult(
    val chunksPath: Path,
    val indexPath: Path,
)
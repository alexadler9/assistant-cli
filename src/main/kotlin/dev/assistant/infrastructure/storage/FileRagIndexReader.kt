package dev.assistant.infrastructure.storage

import dev.assistant.config.AppConfig
import dev.assistant.domain.rag.RagIndex
import kotlinx.serialization.json.Json
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText

class FileRagIndexReader(
    private val config: AppConfig,
    private val json: Json = Json {
        ignoreUnknownKeys = true
    },
) {

    fun read(): RagIndex {
        return readOrNull()
            ?: error("RAG index not found: ${indexPath()}. Run /sync first.")
    }

    fun readOrNull(): RagIndex? {
        val path = indexPath()

        if (!path.exists()) {
            return null
        }

        return json.decodeFromString<RagIndex>(
            path.readText(Charsets.UTF_8),
        )
    }

    fun indexPath(): Path {
        val repoKey = "${config.repository.provider}__${config.repository.owner}__${config.repository.name}"
            .replace("/", "_")
            .replace("\\", "_")

        return config.storagePath
            .resolve("repositories")
            .resolve(repoKey)
            .resolve("refs")
            .resolve(config.repository.ref)
            .resolve("rag-index.json")
            .normalize()
    }
}
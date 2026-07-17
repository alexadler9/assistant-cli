package dev.assistant.infrastructure.storage

import dev.assistant.config.AppConfig
import dev.assistant.domain.repository.RepositoryDocument
import dev.assistant.domain.repository.RepositorySnapshot
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists

class FileRepositorySnapshotStorage(
    private val config: AppConfig,
    private val json: Json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    },
) {

    fun save(
        snapshot: RepositorySnapshot,
        documents: List<RepositoryDocument>,
    ): Path {
        val root = snapshotRoot()

        deleteDirectoryIfExists(root)
        Files.createDirectories(root)

        val documentsByPath = documents.associateBy { it.path }

        snapshot.files.forEach { file ->
            val document = documentsByPath[file.path]
                ?: return@forEach

            val targetPath = safeResolve(
                root = root,
                relativePath = file.localPath,
            )

            Files.createDirectories(targetPath.parent)
            Files.writeString(targetPath, document.content)
        }

        Files.writeString(
            root.resolve("snapshot.json"),
            json.encodeToString(snapshot),
        )

        return root
    }

    private fun snapshotRoot(): Path {
        val repoKey = "${config.repository.provider}__${config.repository.owner}__${config.repository.name}"
            .replace("/", "_")
            .replace("\\", "_")

        return config.storagePath
            .resolve("repositories")
            .resolve(repoKey)
            .resolve("refs")
            .resolve(config.repository.ref)
            .normalize()
    }

    private fun safeResolve(
        root: Path,
        relativePath: String,
    ): Path {
        val normalizedRoot = root.normalize()
        val resolved = normalizedRoot
            .resolve(relativePath)
            .normalize()

        require(resolved.startsWith(normalizedRoot)) {
            "Unsafe storage path: $relativePath"
        }

        return resolved
    }

    private fun deleteDirectoryIfExists(path: Path) {
        if (!path.exists()) return

        Files.walk(path)
            .sorted(Comparator.reverseOrder())
            .forEach { Files.deleteIfExists(it) }
    }
}
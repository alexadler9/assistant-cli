package dev.assistant.config

import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.absolute
import kotlin.io.path.exists
import kotlin.io.path.readText

class AssistantConfigLoader(
    private val json: Json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    },
) {

    fun load(
        configPath: Path = Path.of("assistant.config.json"),
    ): AppConfig {
        val absoluteConfigPath = configPath.absolute().normalize()

        if (!absoluteConfigPath.exists()) {
            error(
                """
                Config file not found: $absoluteConfigPath
                
                Create assistant.config.json in project root.
                You can copy assistant.config.example.json and update targetProjectPath.
                """.trimIndent()
            )
        }

        val configFile = json.decodeFromString<AssistantConfigFile>(
            absoluteConfigPath.readText(Charsets.UTF_8),
        )

        val baseDir = absoluteConfigPath.parent ?: Path.of(".").absolute()

        val targetProjectPath = resolvePath(baseDir, configFile.targetProjectPath)

        if (!Files.isDirectory(targetProjectPath)) {
            error("Target project path does not exist or is not a directory: $targetProjectPath")
        }

        return AppConfig(
            configPath = absoluteConfigPath,
            targetProjectPath = targetProjectPath,
            ragIndexPath = resolvePath(baseDir, configFile.ragIndexPath),
            reportsPath = resolvePath(baseDir, configFile.reportsPath),
            llm = configFile.llm,
            embeddings = configFile.embeddings,
        )
    }

    private fun resolvePath(
        baseDir: Path,
        rawPath: String,
    ): Path {
        val path = Path.of(rawPath)

        return if (path.isAbsolute) {
            path.normalize()
        } else {
            baseDir.resolve(path).normalize()
        }
    }
}
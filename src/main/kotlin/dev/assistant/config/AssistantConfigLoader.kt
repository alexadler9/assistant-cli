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
                
                Create assistant.config.json in assistant-cli project root.
                You can copy assistant.config.example.json and update repository/MCP settings.
                """.trimIndent()
            )
        }

        val configFile = json.decodeFromString<AssistantConfigFile>(
            absoluteConfigPath.readText(Charsets.UTF_8),
        )

        val baseDir = absoluteConfigPath.parent
            ?: Path.of(".").absolute().normalize()

        val localProjectPath = configFile.localProject?.path?.let { rawPath ->
            resolvePath(
                baseDir = baseDir,
                rawPath = rawPath,
            )
        }

        val storagePath = resolvePath(
            baseDir = baseDir,
            rawPath = configFile.storage.path,
        )

        val mcpConfig = resolveMcpConfig(
            mcpConfig = configFile.mcp,
            localProjectPath = localProjectPath,
        )

        Files.createDirectories(storagePath)

        validate(configFile)

        return AppConfig(
            configPath = absoluteConfigPath,
            repository = configFile.repository,
            localProjectPath = localProjectPath,
            mcp = mcpConfig,
            storagePath = storagePath,
            sync = configFile.sync,
            llm = configFile.llm,
            embeddings = configFile.embeddings,
        )
    }

    private fun validate(configFile: AssistantConfigFile) {
        require(configFile.repository.provider.isNotBlank()) {
            "repository.provider is blank"
        }

        require(configFile.repository.owner.isNotBlank()) {
            "repository.owner is blank"
        }

        require(configFile.repository.name.isNotBlank()) {
            "repository.name is blank"
        }

        require(configFile.repository.ref.isNotBlank()) {
            "repository.ref is blank"
        }

        require(configFile.mcp.servers.containsKey("github")) {
            "MCP server 'github' is not configured"
        }

        require(configFile.llm.provider.isNotBlank()) {
            "llm.provider is blank"
        }

        require(configFile.llm.model.isNotBlank()) {
            "llm.model is blank"
        }

        require(configFile.llm.baseUrl.isNotBlank()) {
            "llm.baseUrl is blank"
        }

        require(configFile.llm.apiKeyEnv.isNotBlank()) {
            "llm.apiKeyEnv is blank"
        }

        require(configFile.embeddings.provider.isNotBlank()) {
            "embeddings.provider is blank"
        }

        require(configFile.embeddings.model.isNotBlank()) {
            "embeddings.model is blank"
        }

        require(configFile.embeddings.baseUrl.isNotBlank()) {
            "embeddings.baseUrl is blank"
        }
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

    private fun resolveMcpConfig(
        mcpConfig: McpConfig,
        localProjectPath: Path?,
    ): McpConfig {
        if (localProjectPath == null) {
            return mcpConfig
        }

        val resolvedServers = mcpConfig.servers.mapValues { (serverName, serverConfig) ->
            if (serverName != "projectFiles") {
                serverConfig
            } else {
                serverConfig.copy(
                    env = serverConfig.env + mapOf(
                        "PROJECT_ROOT" to localProjectPath.toString(),
                    ),
                )
            }
        }

        return mcpConfig.copy(
            servers = resolvedServers,
        )
    }
}
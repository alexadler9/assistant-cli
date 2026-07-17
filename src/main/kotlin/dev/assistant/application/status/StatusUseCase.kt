package dev.assistant.application.status

import dev.assistant.config.AppConfig
import dev.assistant.infrastructure.mcp.StdioMcpClient
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path

class StatusUseCase(
    private val config: AppConfig,
) {

    fun load(): StatusReport {
        Files.createDirectories(config.storagePath)

        val githubTokenPresent = !System.getenv("GITHUB_TOKEN").isNullOrBlank()
        val llmApiKeyPresent = !System.getenv(config.llm.apiKeyEnv).isNullOrBlank()

        val githubServer = config.mcp.servers["github"]
            ?: error("MCP server 'github' is not configured")

        StdioMcpClient(
            serverName = "github",
            serverConfig = githubServer,
        ).use { client ->
            client.connect()

            val tools = client.listTools()

            val repositoryPayload = client.callTool(
                name = "github_get_repository",
                arguments = buildJsonObject {
                    put("owner", config.repository.owner)
                    put("repo", config.repository.name)
                },
            )

            val branchPayload = client.callTool(
                name = "github_get_branch",
                arguments = buildJsonObject {
                    put("owner", config.repository.owner)
                    put("repo", config.repository.name)
                    put("branch", config.repository.ref)
                },
            )

            val repository = repositoryPayload.resultObject()
            val branch = branchPayload.resultObject()

            return StatusReport(
                repositoryProvider = config.repository.provider,
                repository = repository.string("fullName")
                    ?: "${config.repository.owner}/${config.repository.name}",
                configuredRef = config.repository.ref,
                defaultBranch = repository.string("defaultBranch"),
                resolvedBranch = branch.string("name"),
                commitSha = branch.string("commitSha"),
                storagePath = config.storagePath,
                githubMcpConnected = true,
                githubMcpTransport = githubServer.transport,
                githubMcpToolsCount = tools.size,
                githubMcpTools = tools.map { it.name },
                githubTokenPresent = githubTokenPresent,
                llmProvider = config.llm.provider,
                llmModel = config.llm.model,
                llmBaseUrl = config.llm.baseUrl,
                llmApiKeyEnv = config.llm.apiKeyEnv,
                llmApiKeyPresent = llmApiKeyPresent,
                embeddingsProvider = config.embeddings.provider,
                embeddingsModel = config.embeddings.model,
                embeddingsBaseUrl = config.embeddings.baseUrl,
            )
        }
    }

    private fun JsonObject.resultObject(): JsonObject {
        return this["result"]?.jsonObject ?: this
    }

    private fun JsonObject.string(name: String): String? {
        return this[name]?.jsonPrimitive?.contentOrNull
    }
}

data class StatusReport(
    val repositoryProvider: String,
    val repository: String,
    val configuredRef: String,
    val defaultBranch: String?,
    val resolvedBranch: String?,
    val commitSha: String?,
    val storagePath: Path,

    val githubMcpConnected: Boolean,
    val githubMcpTransport: String,
    val githubMcpToolsCount: Int,
    val githubMcpTools: List<String>,
    val githubTokenPresent: Boolean,

    val llmProvider: String,
    val llmModel: String,
    val llmBaseUrl: String,
    val llmApiKeyEnv: String,
    val llmApiKeyPresent: Boolean,

    val embeddingsProvider: String,
    val embeddingsModel: String,
    val embeddingsBaseUrl: String,
)
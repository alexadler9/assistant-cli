package dev.assistant.application.ask

import dev.assistant.config.AppConfig
import dev.assistant.infrastructure.mcp.McpClientFactory
import dev.assistant.infrastructure.mcp.McpTool
import kotlinx.serialization.json.*

class McpProjectToolExecutor(
    private val config: AppConfig,
    private val mcpClientFactory: McpClientFactory,
    private val sourceLinkBuilder: GitHubSourceLinkBuilder,
    private val json: Json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    },
) : ProjectToolExecutor {

    override fun listTools(): List<McpTool> {
        val githubServer = config.mcp.servers["github"]
            ?: error("MCP server 'github' is not configured")

        mcpClientFactory.create(
            serverName = "github",
            serverConfig = githubServer,
        ).use { client ->
            client.connect()
            return client.listTools()
        }
    }

    override fun execute(
        toolCalls: List<AskToolCall>,
    ): List<ExecutedToolResult> {
        if (toolCalls.isEmpty()) {
            return emptyList()
        }

        val githubServer = config.mcp.servers["github"]
            ?: error("MCP server 'github' is not configured")

        mcpClientFactory.create(
            serverName = "github",
            serverConfig = githubServer,
        ).use { client ->
            client.connect()

            val availableTools = client.listTools()
                .associateBy { it.name }

            return toolCalls
                .take(MAX_TOOL_CALLS)
                .mapNotNull { call ->
                    val tool = availableTools[call.name]
                        ?: return@mapNotNull null

                    val guardedArguments = applyRepositoryGuard(
                        arguments = call.arguments,
                        inputSchema = tool.inputSchema,
                    )

                    val source = sourceFor(
                        toolName = tool.name,
                        arguments = guardedArguments,
                    )

                    runCatching {
                        val result = client.callTool(
                            name = tool.name,
                            arguments = guardedArguments,
                        )

                        ExecutedToolResult(
                            toolName = tool.name,
                            arguments = guardedArguments,
                            source = source,
                            content = json.encodeToString(JsonObject.serializer(), result),
                        )
                    }.getOrElse { error ->
                        ExecutedToolResult(
                            toolName = tool.name,
                            arguments = guardedArguments,
                            source = source,
                            content = "Tool call failed: ${error.message}",
                        )
                    }
                }
        }
    }

    private fun applyRepositoryGuard(
        arguments: JsonObject,
        inputSchema: JsonObject?,
    ): JsonObject {
        val properties = inputSchema
            ?.get("properties") as? JsonObject
            ?: JsonObject(emptyMap())

        val guarded = arguments.toMutableMap()

        fun toolAccepts(name: String): Boolean {
            return properties.containsKey(name) || arguments.containsKey(name)
        }

        // Safety boundary: модель не может увести tool call в другой repo/ref.
        if (toolAccepts("owner")) {
            guarded["owner"] = JsonPrimitive(config.repository.owner)
        }

        if (toolAccepts("repo")) {
            guarded["repo"] = JsonPrimitive(config.repository.name)
        }

        if (toolAccepts("ref")) {
            guarded["ref"] = JsonPrimitive(config.repository.ref)
        }

        if (toolAccepts("branch")) {
            guarded["branch"] = JsonPrimitive(config.repository.ref)
        }

        if (toolAccepts("recursive") && !guarded.containsKey("recursive")) {
            guarded["recursive"] = JsonPrimitive(true)
        }

        if (toolAccepts("maxChars") && !guarded.containsKey("maxChars")) {
            guarded["maxChars"] = JsonPrimitive(200_000)
        }

        return JsonObject(guarded)
    }

    private fun sourceFor(
        toolName: String,
        arguments: JsonObject,
    ): ProjectAssistantSource {
        val path = arguments.string("path")
            ?: arguments.string("file")

        if (path != null) {
            return sourceLinkBuilder.fileSource(
                path = path,
                ref = arguments.string("ref") ?: config.repository.ref,
                startLine = null,
                endLine = null,
                type = "mcp",
                tool = toolName,
            )
        }

        val branch = arguments.string("branch")
        if (branch != null) {
            return ProjectAssistantSource(
                type = "mcp",
                path = "branch:$branch",
                tool = toolName,
                title = "GitHub branch: $branch",
                url = "https://github.com/${config.repository.owner}/${config.repository.name}/tree/$branch",
            )
        }

        val ref = arguments.string("ref") ?: config.repository.ref

        return sourceLinkBuilder.repositoryTreeSource(
            ref = ref,
            tool = toolName,
        )
    }

    private fun JsonObject.string(name: String): String? {
        return this[name]?.jsonPrimitive?.contentOrNull
    }

    private companion object {
        const val MAX_TOOL_CALLS = 3
    }
}

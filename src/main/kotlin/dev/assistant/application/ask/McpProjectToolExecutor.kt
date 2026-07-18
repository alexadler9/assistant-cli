package dev.assistant.application.ask

import dev.assistant.config.AppConfig
import dev.assistant.config.McpServerConfig
import dev.assistant.infrastructure.mcp.McpClientFactory
import dev.assistant.infrastructure.mcp.McpTool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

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
        return loadToolsByServer()
            .values
            .flatten()
            .map { it.tool }
    }

    override fun execute(
        toolCalls: List<AskToolCall>,
    ): List<ExecutedToolResult> {
        if (toolCalls.isEmpty()) {
            return emptyList()
        }

        val toolsByName = loadToolsByServer()
            .values
            .flatten()
            .associateBy { it.tool.name }

        return toolCalls
            .take(MAX_TOOL_CALLS)
            .mapNotNull { call ->
                val availableTool = toolsByName[call.name]
                    ?: return@mapNotNull null

                if (!availableTool.tool.readOnly) {
                    return@mapNotNull blockedReadOnlyResult(
                        call = call,
                        availableTool = availableTool,
                    )
                }

                executeSingleToolCall(
                    call = call,
                    availableTool = availableTool,
                )
            }
    }

    override fun executeConfirmedChanges(
        changes: List<ProjectChangePreview>,
    ): List<ExecutedToolResult> {
        if (changes.isEmpty()) {
            return emptyList()
        }

        val toolsByName = loadToolsByServer()
            .values
            .flatten()
            .associateBy { it.tool.name }

        return changes
            .take(MAX_CONFIRMED_CHANGES)
            .map { change ->
                val availableTool = toolsByName[change.applyTool]

                if (availableTool == null) {
                    return@map blockedConfirmedChangeResult(
                        change = change,
                        message = "Apply tool is unavailable: ${change.applyTool}",
                    )
                }

                val requestedPath = change.applyArguments.string("path")
                val allowed = availableTool.serverName == PROJECT_FILES_SERVER &&
                    !availableTool.tool.readOnly &&
                    availableTool.tool.name in CONFIRMED_PROJECT_MUTATING_TOOLS &&
                    requestedPath == change.path

                if (!allowed) {
                    return@map blockedConfirmedChangeResult(
                        change = change,
                        message = "Confirmed change does not match an allowed local file mutation",
                    )
                }

                executeSingleToolCall(
                    call = AskToolCall(
                        name = change.applyTool,
                        arguments = change.applyArguments,
                    ),
                    availableTool = availableTool,
                )
            }
    }

    private fun blockedConfirmedChangeResult(
        change: ProjectChangePreview,
        message: String,
    ): ExecutedToolResult {
        return ExecutedToolResult(
            toolName = change.applyTool,
            arguments = change.applyArguments,
            source = localProjectSource(
                toolName = change.applyTool,
                arguments = change.applyArguments,
            ),
            content = "Tool call blocked: $message",
            payload = null,
        )
    }

    private fun blockedReadOnlyResult(
        call: AskToolCall,
        availableTool: AvailableMcpTool,
    ): ExecutedToolResult {
        return ExecutedToolResult(
            toolName = availableTool.tool.name,
            arguments = call.arguments,
            source = sourceFor(
                serverName = availableTool.serverName,
                toolName = availableTool.tool.name,
                arguments = call.arguments,
            ),
            content = "Tool call blocked: mutating tools are not allowed in the read-only agent loop",
            payload = null,
        )
    }

    private fun executeSingleToolCall(
        call: AskToolCall,
        availableTool: AvailableMcpTool,
    ): ExecutedToolResult {
        val guardedArguments = applyGuards(
            serverName = availableTool.serverName,
            toolName = availableTool.tool.name,
            arguments = call.arguments,
            inputSchema = availableTool.tool.inputSchema,
        )

        val source = sourceFor(
            serverName = availableTool.serverName,
            toolName = availableTool.tool.name,
            arguments = guardedArguments,
        )

        return mcpClientFactory.create(
            serverName = availableTool.serverName,
            serverConfig = availableTool.serverConfig,
        ).use { client ->
            client.connect()

            runCatching {
                val result = client.callTool(
                    name = availableTool.tool.name,
                    arguments = guardedArguments,
                )

                ExecutedToolResult(
                    toolName = availableTool.tool.name,
                    arguments = guardedArguments,
                    source = source,
                    content = json.encodeToString(JsonObject.serializer(), result),
                    payload = result,
                )
            }.getOrElse { error ->
                ExecutedToolResult(
                    toolName = availableTool.tool.name,
                    arguments = guardedArguments,
                    source = source,
                    content = "Tool call failed: ${error.message}",
                    payload = null,
                )
            }
        }
    }

    private fun loadToolsByServer(): Map<String, List<AvailableMcpTool>> {
        return config.mcp.servers.mapValues { (serverName, serverConfig) ->
            runCatching {
                mcpClientFactory.create(
                    serverName = serverName,
                    serverConfig = serverConfig,
                ).use { client ->
                    client.connect()
                    client.listTools().map { tool ->
                        AvailableMcpTool(
                            serverName = serverName,
                            serverConfig = serverConfig,
                            tool = tool,
                        )
                    }
                }
            }.getOrElse {
                emptyList()
            }
        }
    }

    private fun applyGuards(
        serverName: String,
        toolName: String,
        arguments: JsonObject,
        inputSchema: JsonObject?,
    ): JsonObject {
        return when (serverName) {
            GITHUB_SERVER -> applyGitHubRepositoryGuard(
                arguments = arguments,
                inputSchema = inputSchema,
            )

            PROJECT_FILES_SERVER -> applyProjectFilesGuard(
                toolName = toolName,
                arguments = arguments,
                inputSchema = inputSchema,
            )

            else -> arguments
        }
    }

    private fun applyProjectFilesGuard(
        toolName: String,
        arguments: JsonObject,
        inputSchema: JsonObject?,
    ): JsonObject {
        val properties = inputSchema
            ?.get("properties") as? JsonObject
            ?: JsonObject(emptyMap())

        val guarded = arguments.toMutableMap()

        fun clampInt(name: String, default: Int, maximum: Int) {
            if (!properties.containsKey(name) && !guarded.containsKey(name)) {
                return
            }

            val requested = guarded[name]
                ?.jsonPrimitive
                ?.intOrNull
                ?: default

            guarded[name] = JsonPrimitive(requested.coerceIn(1, maximum))
        }

        when (toolName) {
            "project_list_files" -> {
                clampInt(name = "maxResults", default = 300, maximum = 500)
            }

            "project_search_text" -> {
                clampInt(name = "maxResults", default = 200, maximum = 500)
                clampInt(name = "contextLines", default = 1, maximum = 3)
            }

            "project_read_file" -> {
                clampInt(name = "maxChars", default = 30_000, maximum = 40_000)
            }

            "project_git_diff" -> {
                clampInt(name = "maxChars", default = 40_000, maximum = 60_000)
            }

            "project_preview_write_file",
            "project_preview_replace_in_file" -> {
                clampInt(name = "maxDiffChars", default = 40_000, maximum = 60_000)
            }
        }

        return JsonObject(guarded)
    }

    private fun applyGitHubRepositoryGuard(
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

        // Safety boundary: модель не может увести GitHub tool call в другой repo/ref.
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
        serverName: String,
        toolName: String,
        arguments: JsonObject,
    ): ProjectAssistantSource {
        if (serverName == PROJECT_FILES_SERVER || toolName.startsWith("project_")) {
            return localProjectSource(
                toolName = toolName,
                arguments = arguments,
            )
        }

        return githubSourceFor(
            toolName = toolName,
            arguments = arguments,
        )
    }

    private fun localProjectSource(
        toolName: String,
        arguments: JsonObject,
    ): ProjectAssistantSource {
        val path = arguments.string("path")
            ?: arguments.string("directory")
            ?: arguments.string("query")?.let { "search:$it" }
            ?: "project-files"

        val title = when (toolName) {
            "project_search_text" -> "Local text search: ${arguments.string("query") ?: path}"
            "project_list_files" -> "Local file list: $path"
            "project_read_file" -> "Local file: $path"
            "project_write_file" -> "Local file write: $path"
            "project_replace_in_file" -> "Local file replace: $path"
            "project_preview_write_file" -> "Local file write preview: $path"
            "project_preview_replace_in_file" -> "Local file replace preview: $path"
            "project_git_diff" -> "Local git diff: $path"
            else -> "Local project files: $path"
        }

        return ProjectAssistantSource(
            type = "mcp",
            path = path,
            tool = toolName,
            title = title,
            url = null,
        )
    }

    private fun githubSourceFor(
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

    private data class AvailableMcpTool(
        val serverName: String,
        val serverConfig: McpServerConfig,
        val tool: McpTool,
    )

    private companion object {
        const val GITHUB_SERVER = "github"
        const val PROJECT_FILES_SERVER = "projectFiles"
        const val MAX_TOOL_CALLS = 8
        const val MAX_CONFIRMED_CHANGES = 8

        val CONFIRMED_PROJECT_MUTATING_TOOLS = setOf(
            "project_write_file",
            "project_replace_in_file",
        )
    }
}
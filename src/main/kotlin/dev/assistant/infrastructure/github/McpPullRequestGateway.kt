package dev.assistant.infrastructure.github

import dev.assistant.application.review.PullRequestChangedFile
import dev.assistant.application.review.PullRequestGateway
import dev.assistant.application.review.PullRequestInfo
import dev.assistant.application.review.PullRequestReviewInput
import dev.assistant.config.AppConfig
import dev.assistant.infrastructure.mcp.McpClient
import dev.assistant.infrastructure.mcp.McpClientFactory
import dev.assistant.infrastructure.mcp.McpTool
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class McpPullRequestGateway(
    private val config: AppConfig,
    private val mcpClientFactory: McpClientFactory,
) : PullRequestGateway {

    override fun load(number: Int): PullRequestReviewInput {
        val serverConfig = config.mcp.servers["github"]
            ?: error("MCP server 'github' is not configured")

        val client = mcpClientFactory.create("github", serverConfig)

        return try {
            client.connect()

            val toolsByName = client.listTools().associateBy { it.name }

            val pullRequest = parsePullRequest(
                result = callResult(
                    client = client,
                    toolsByName = toolsByName,
                    toolName = TOOL_GET_PULL_REQUEST,
                    pullRequestNumber = number,
                ),
                fallbackNumber = number,
            )

            val changedFiles = parseChangedFiles(
                result = callResult(
                    client = client,
                    toolsByName = toolsByName,
                    toolName = TOOL_GET_PULL_REQUEST_FILES,
                    pullRequestNumber = number,
                ),
            )

            val diff = parseDiff(
                result = callResult(
                    client = client,
                    toolsByName = toolsByName,
                    toolName = TOOL_GET_PULL_REQUEST_DIFF,
                    pullRequestNumber = number,
                ),
            )

            PullRequestReviewInput(
                pullRequest = pullRequest,
                changedFiles = changedFiles,
                diff = diff,
            )
        } finally {
            client.close()
        }
    }

    private fun callResult(
        client: McpClient,
        toolsByName: Map<String, McpTool>,
        toolName: String,
        pullRequestNumber: Int,
    ): JsonElement {
        val tool = toolsByName[toolName]
            ?: error("MCP tool '$toolName' is not available")

        val response = client.callTool(
            name = toolName,
            arguments = buildPullRequestArguments(
                tool = tool,
                pullRequestNumber = pullRequestNumber,
            ),
        )

        if (response["ok"]?.jsonPrimitive?.booleanOrNull == false) {
            val message = response.string("message", "error") ?: response.toString()
            error("MCP tool '$toolName' failed: $message")
        }

        return response["result"] ?: response
    }

    private fun buildPullRequestArguments(
        tool: McpTool,
        pullRequestNumber: Int,
    ): JsonObject {
        val propertyNames = tool.inputSchema
            ?.get("properties")
            .asObjectOrNull()
            ?.keys
            .orEmpty()

        fun accepts(name: String): Boolean {
            return propertyNames.isEmpty() || name in propertyNames
        }

        val pullRequestNumberKey = PR_NUMBER_ARGUMENT_NAMES
            .firstOrNull(::accepts)
            ?: "pullNumber"

        return buildJsonObject {
            if (accepts("owner")) {
                put("owner", config.repository.owner)
            }

            if (accepts("repo")) {
                put("repo", config.repository.name)
            }

            if (accepts("repository")) {
                put("repository", config.repository.name)
            }

            put(pullRequestNumberKey, pullRequestNumber)
        }
    }

    private fun parsePullRequest(
        result: JsonElement,
        fallbackNumber: Int,
    ): PullRequestInfo {
        val json = result.asObjectOrNull()
            ?: error("Unexpected pull request result: $result")

        val user = json["user"].asObjectOrNull()
        val head = json["head"].asObjectOrNull()
        val base = json["base"].asObjectOrNull()

        return PullRequestInfo(
            number = json.int("number") ?: fallbackNumber,
            title = json.string("title") ?: "PR #$fallbackNumber",
            state = json.string("state") ?: "unknown",
            url = json.string(
                "html_url",
                "htmlUrl",
                "url",
                "webUrl",
                "permalink",
            ),
            author = user?.string("login", "name")
                ?: json.string(
                    "author",
                    "authorLogin",
                    "login",
                    "user",
                ),
            headRef = head?.string("ref", "name")
                ?: json.string("headRef", "head_ref", "sourceBranch"),
            baseRef = base?.string("ref", "name")
                ?: json.string("baseRef", "base_ref", "targetBranch"),
            changedFiles = json.int("changed_files", "changedFiles"),
            additions = json.int("additions"),
            deletions = json.int("deletions"),
        )
    }

    private fun parseChangedFiles(result: JsonElement): List<PullRequestChangedFile> {
        val files = when (result) {
            is JsonArray -> result
            is JsonObject -> {
                result["files"].asArrayOrNull()
                    ?: result["items"].asArrayOrNull()
                    ?: result["data"].asArrayOrNull()
                    ?: JsonArray(emptyList())
            }
            else -> JsonArray(emptyList())
        }

        return files.mapNotNull { file ->
            val json = file.asObjectOrNull() ?: return@mapNotNull null
            val path = json.string("filename", "path", "file") ?: return@mapNotNull null

            PullRequestChangedFile(
                path = path,
                status = json.string("status"),
                additions = json.int("additions"),
                deletions = json.int("deletions"),
                changes = json.int("changes"),
                patch = json.string("patch"),
            )
        }
    }

    private fun parseDiff(result: JsonElement): String {
        return when (result) {
            is JsonPrimitive -> result.contentOrNull.orEmpty()
            is JsonObject -> {
                result.string("diff", "content", "text", "patch")
                    ?: result.toString()
            }
            else -> result.toString()
        }
    }

    private fun JsonElement?.asObjectOrNull(): JsonObject? {
        return this as? JsonObject
    }

    private fun JsonElement?.asArrayOrNull(): JsonArray? {
        return this as? JsonArray
    }

    private fun JsonObject.string(vararg keys: String): String? {
        for (key in keys) {
            val value = this[key] as? JsonPrimitive ?: continue
            val content = value.contentOrNull ?: continue
            return content
        }

        return null
    }

    private fun JsonObject.int(vararg keys: String): Int? {
        for (key in keys) {
            val value = this[key] as? JsonPrimitive ?: continue
            val content = value.contentOrNull ?: continue
            val number = content.toIntOrNull() ?: continue
            return number
        }

        return null
    }

    private companion object {
        const val TOOL_GET_PULL_REQUEST = "github_get_pull_request"
        const val TOOL_GET_PULL_REQUEST_FILES = "github_get_pull_request_files"
        const val TOOL_GET_PULL_REQUEST_DIFF = "github_get_pull_request_diff"

        val PR_NUMBER_ARGUMENT_NAMES = listOf(
            "pullNumber",
            "pull_number",
            "prNumber",
            "pr_number",
            "number",
        )
    }
}
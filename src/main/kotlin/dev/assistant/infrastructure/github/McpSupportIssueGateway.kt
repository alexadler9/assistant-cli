package dev.assistant.infrastructure.github

import dev.assistant.application.support.SupportIssue
import dev.assistant.application.support.SupportIssueComment
import dev.assistant.application.support.SupportIssueContext
import dev.assistant.application.support.SupportIssueGateway
import dev.assistant.config.AppConfig
import dev.assistant.infrastructure.mcp.McpClientFactory
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

class McpSupportIssueGateway(
    private val config: AppConfig,
    private val mcpClientFactory: McpClientFactory,
) : SupportIssueGateway {

    override fun load(issueNumber: Int): SupportIssueContext {
        val serverConfig = config.mcp.servers["github"]
            ?: error("MCP server 'github' is not configured")

        val client = mcpClientFactory.create("github", serverConfig)

        return try {
            client.connect()

            val toolsByName = client.listTools().associateBy { it.name }

            requireTool(toolsByName, TOOL_GET_ISSUE)
            requireTool(toolsByName, TOOL_GET_ISSUE_COMMENTS)

            val issueJson = callTool(
                client = client,
                name = TOOL_GET_ISSUE,
                arguments = buildJsonObject {
                    put("owner", config.repository.owner)
                    put("repo", config.repository.name)
                    put("issueNumber", issueNumber)
                },
            )

            val commentsJson = callTool(
                client = client,
                name = TOOL_GET_ISSUE_COMMENTS,
                arguments = buildJsonObject {
                    put("owner", config.repository.owner)
                    put("repo", config.repository.name)
                    put("issueNumber", issueNumber)
                },
            )

            SupportIssueContext(
                issue = parseIssue(issueJson, issueNumber),
                comments = parseComments(commentsJson),
            )
        } finally {
            client.close()
        }
    }

    private fun requireTool(
        toolsByName: Map<String, Any>,
        name: String,
    ) {
        if (name !in toolsByName) {
            error("MCP tool '$name' is not available")
        }
    }

    private fun callTool(
        client: dev.assistant.infrastructure.mcp.McpClient,
        name: String,
        arguments: JsonObject,
    ): JsonElement {
        val response = client.callTool(name, arguments)

        if (response["ok"]?.asPrimitiveOrNull()?.booleanOrNull == false) {
            val message = response.string("message") ?: response.toString()
            error("MCP tool '$name' failed: $message")
        }

        return response["result"]
            ?: error("MCP tool '$name' returned no result")
    }

    private fun parseIssue(
        element: JsonElement,
        fallbackNumber: Int,
    ): SupportIssue {
        val json = element.asObjectOrNull()
            ?: error("Unexpected issue result: $element")

        val user = json["user"].asObjectOrNull()

        return SupportIssue(
            number = json.int("number") ?: fallbackNumber,
            title = json.string("title") ?: "Issue #$fallbackNumber",
            body = json.string("body") ?: "",
            state = json.string("state") ?: "unknown",
            author = user?.string("login") ?: json.string("author"),
            labels = parseLabels(json),
            url = json.string("htmlUrl", "html_url", "url"),
            isPullRequest = json.boolean("isPullRequest") ?: false,
        )
    }

    private fun parseComments(element: JsonElement): List<SupportIssueComment> {
        val array = element.asArrayOrNull()
            ?: error("Unexpected issue comments result: $element")

        return array.mapNotNull { item ->
            val json = item.asObjectOrNull() ?: return@mapNotNull null
            val user = json["user"].asObjectOrNull()

            SupportIssueComment(
                id = json.long("id"),
                body = json.string("body") ?: "",
                author = user?.string("login") ?: json.string("author"),
                url = json.string("htmlUrl", "html_url", "url"),
                createdAt = json.string("createdAt", "created_at"),
            )
        }
    }

    private fun parseLabels(json: JsonObject): List<String> {
        val labelNames = json["labelNames"].asArrayOrNull()
        if (labelNames != null) {
            return labelNames.mapNotNull { it.asPrimitiveOrNull()?.contentOrNull }
        }

        val labels = json["labels"].asArrayOrNull() ?: return emptyList()

        return labels.mapNotNull { label ->
            when (label) {
                is JsonPrimitive -> label.contentOrNull
                is JsonObject -> label.string("name")
                else -> null
            }
        }
    }

    private fun JsonObject.string(vararg keys: String): String? {
        for (key in keys) {
            val value = this[key].asPrimitiveOrNull() ?: continue
            return value.contentOrNull
        }
        return null
    }

    private fun JsonObject.int(vararg keys: String): Int? {
        for (key in keys) {
            val value = this[key].asPrimitiveOrNull() ?: continue
            return value.intOrNull
        }
        return null
    }

    private fun JsonObject.long(vararg keys: String): Long? {
        for (key in keys) {
            val value = this[key].asPrimitiveOrNull() ?: continue
            return value.longOrNull
        }
        return null
    }

    private fun JsonObject.boolean(vararg keys: String): Boolean? {
        for (key in keys) {
            val value = this[key].asPrimitiveOrNull() ?: continue
            return value.booleanOrNull
        }
        return null
    }

    private fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject

    private fun JsonElement?.asArrayOrNull(): JsonArray? = this as? JsonArray

    private fun JsonElement?.asPrimitiveOrNull(): JsonPrimitive? = this as? JsonPrimitive

    private companion object {
        const val TOOL_GET_ISSUE = "github_get_issue"
        const val TOOL_GET_ISSUE_COMMENTS = "github_get_issue_comments"
    }
}
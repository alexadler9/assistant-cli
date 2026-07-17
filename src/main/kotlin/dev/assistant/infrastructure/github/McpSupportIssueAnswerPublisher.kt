package dev.assistant.infrastructure.github

import dev.assistant.application.support.SupportIssueAnswerPublishResult
import dev.assistant.application.support.SupportIssueAnswerPublisher
import dev.assistant.config.AppConfig
import dev.assistant.infrastructure.mcp.McpClientFactory
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class McpSupportIssueAnswerPublisher(
    private val config: AppConfig,
    private val mcpClientFactory: McpClientFactory,
) : SupportIssueAnswerPublisher {

    override fun publish(
        issueNumber: Int,
        body: String,
    ): SupportIssueAnswerPublishResult {
        val serverConfig = config.mcp.servers["github"]
            ?: error("MCP server 'github' is not configured")

        val client = mcpClientFactory.create("github", serverConfig)

        return try {
            client.connect()

            val toolsByName = client.listTools().associateBy { it.name }

            if (TOOL_CREATE_ISSUE_COMMENT !in toolsByName) {
                error("MCP tool '$TOOL_CREATE_ISSUE_COMMENT' is not available")
            }

            val response = client.callTool(
                name = TOOL_CREATE_ISSUE_COMMENT,
                arguments = buildJsonObject {
                    put("owner", config.repository.owner)
                    put("repo", config.repository.name)
                    put("issueNumber", issueNumber)
                    put("body", body)
                },
            )

            if (response["ok"]?.jsonPrimitive?.booleanOrNull == false) {
                val message = response.string("message") ?: response.toString()
                error("MCP tool '$TOOL_CREATE_ISSUE_COMMENT' failed: $message")
            }

            val result = response["result"] as? JsonObject

            SupportIssueAnswerPublishResult(
                commentUrl = result?.string("htmlUrl", "html_url", "url"),
            )
        } finally {
            client.close()
        }
    }

    private fun JsonObject.string(vararg keys: String): String? {
        for (key in keys) {
            val value = this[key] as? JsonPrimitive ?: continue
            return value.contentOrNull
        }
        return null
    }

    private companion object {
        const val TOOL_CREATE_ISSUE_COMMENT = "github_create_issue_comment"
    }
}
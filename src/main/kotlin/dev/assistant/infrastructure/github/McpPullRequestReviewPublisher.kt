package dev.assistant.infrastructure.github

import dev.assistant.application.review.PullRequestReviewPublishResult
import dev.assistant.application.review.PullRequestReviewPublisher
import dev.assistant.config.AppConfig
import dev.assistant.infrastructure.mcp.McpClientFactory
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class McpPullRequestReviewPublisher(
    private val config: AppConfig,
    private val mcpClientFactory: McpClientFactory,
) : PullRequestReviewPublisher {

    override fun publish(
        pullRequestNumber: Int,
        body: String,
    ): PullRequestReviewPublishResult {
        val serverConfig = config.mcp.servers["github"]
            ?: error("MCP server 'github' is not configured")

        val client = mcpClientFactory.create("github", serverConfig)

        return try {
            client.connect()

            val toolsByName = client.listTools().associateBy { it.name }

            if (TOOL_CREATE_PULL_REQUEST_COMMENT !in toolsByName) {
                error("MCP tool '$TOOL_CREATE_PULL_REQUEST_COMMENT' is not available")
            }

            val response = client.callTool(
                name = TOOL_CREATE_PULL_REQUEST_COMMENT,
                arguments = buildJsonObject {
                    put("owner", config.repository.owner)
                    put("repo", config.repository.name)
                    put("pullNumber", pullRequestNumber)
                    put("body", body)
                },
            )

            if (response["ok"]?.jsonPrimitive?.booleanOrNull == false) {
                val message = response.string("message") ?: response.toString()
                error("MCP tool '$TOOL_CREATE_PULL_REQUEST_COMMENT' failed: $message")
            }

            val result = response["result"] as? JsonObject

            PullRequestReviewPublishResult(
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
        const val TOOL_CREATE_PULL_REQUEST_COMMENT = "github_create_pull_request_comment"
    }
}
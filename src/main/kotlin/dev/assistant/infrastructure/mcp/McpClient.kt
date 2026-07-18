package dev.assistant.infrastructure.mcp

import kotlinx.serialization.json.JsonObject

interface McpClient : AutoCloseable {

    fun connect()

    fun listTools(): List<McpTool>

    fun callTool(
        name: String,
        arguments: JsonObject,
    ): JsonObject
}

data class McpTool(
    val name: String,
    val description: String?,
    val inputSchema: JsonObject?,
    val readOnly: Boolean = false,
)

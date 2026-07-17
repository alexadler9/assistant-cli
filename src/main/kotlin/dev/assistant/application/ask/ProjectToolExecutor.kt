package dev.assistant.application.ask

import dev.assistant.infrastructure.mcp.McpTool

interface ProjectToolExecutor {

    fun listTools(): List<McpTool>

    fun execute(
        toolCalls: List<AskToolCall>,
    ): List<ExecutedToolResult>
}
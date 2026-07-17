package dev.assistant.infrastructure.mcp

import dev.assistant.config.McpServerConfig

class McpClientFactory {

    fun create(
        serverName: String,
        serverConfig: McpServerConfig,
    ): McpClient {
        return when (serverConfig.transport) {
            "stdio" -> StdioMcpClient(
                serverName = serverName,
                serverConfig = serverConfig,
            )

            else -> error("Unsupported MCP transport '${serverConfig.transport}' for server '$serverName'")
        }
    }
}
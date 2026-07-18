package dev.assistant.infrastructure.mcp


import dev.assistant.config.McpServerConfig
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class StdioMcpClient(
    private val serverName: String,
    private val serverConfig: McpServerConfig,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    },
) : McpClient {

    private val nextId = AtomicInteger(1)

    private var process: Process? = null
    private var reader: BufferedReader? = null
    private var writer: BufferedWriter? = null

    override fun connect() {
        check(serverConfig.transport == "stdio") {
            "MCP server '$serverName' has unsupported transport: ${serverConfig.transport}"
        }

        val command = serverConfig.command
            ?: error("MCP server '$serverName' has empty command")

        val processBuilder = ProcessBuilder(listOf(command) + serverConfig.args)
        val environment = processBuilder.environment()

        serverConfig.env.forEach { (key, value) ->
            environment[key] = resolveEnvReference(value)
        }

        val startedProcess = processBuilder.start()

        process = startedProcess
        reader = BufferedReader(InputStreamReader(startedProcess.inputStream, StandardCharsets.UTF_8))
        writer = BufferedWriter(OutputStreamWriter(startedProcess.outputStream, StandardCharsets.UTF_8))

        thread(
            name = "mcp-$serverName-stderr",
            isDaemon = true,
        ) {
            val debugMcpLogs = System.getenv("ASSISTANT_DEBUG_MCP") == "true"

            startedProcess.errorStream.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    if (debugMcpLogs) {
                        System.err.println("[mcp/$serverName] $line")
                    }
                }
            }
        }

        initialize()
    }

    override fun listTools(): List<McpTool> {
        val result = sendRequest(
            method = "tools/list",
            params = buildJsonObject {},
        )

        return result["tools"]
            ?.jsonArray
            ?.map { toolElement ->
                val tool = toolElement.jsonObject

                val annotations = tool["annotations"] as? JsonObject

                McpTool(
                    name = tool["name"]?.jsonPrimitive?.content ?: "unknown",
                    description = tool["description"]?.jsonPrimitive?.contentOrNull,
                    inputSchema = tool["inputSchema"] as? JsonObject,
                    readOnly = annotations
                        ?.get("readOnlyHint")
                        ?.jsonPrimitive
                        ?.booleanOrNull
                        ?: false,
                )
            }
            .orEmpty()
    }

    override fun callTool(
        name: String,
        arguments: JsonObject,
    ): JsonObject {
        val result = sendRequest(
            method = "tools/call",
            params = buildJsonObject {
                put("name", name)
                put("arguments", arguments)
            },
        )

        val text = result["content"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("text")
            ?.jsonPrimitive
            ?.contentOrNull
            ?: error("MCP tool '$name' returned empty text content")

        return json.parseToJsonElement(text).jsonObject
    }

    override fun close() {
        runCatching {
            writer?.close()
        }

        runCatching {
            reader?.close()
        }

        process?.destroy()

        process = null
        reader = null
        writer = null
    }

    private fun initialize() {
        sendRequest(
            method = "initialize",
            params = buildJsonObject {
                put("protocolVersion", "2025-06-18")
                putJsonObject("capabilities") {}
                putJsonObject("clientInfo") {
                    put("name", "assistant-cli")
                    put("version", "0.1.0")
                }
            },
        )

        sendNotification("notifications/initialized")
    }

    private fun sendRequest(
        method: String,
        params: JsonObject,
    ): JsonObject {
        val id = nextId.getAndIncrement()

        val request = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }

        send(request)

        while (true) {
            val line = readerOrError().readLine()
                ?: error("MCP server '$serverName' closed stdout")

            if (line.isBlank()) {
                continue
            }

            val response = json.parseToJsonElement(line).jsonObject
            val responseId = response["id"]?.jsonPrimitive?.intOrNull

            if (responseId != id) {
                continue
            }

            response["error"]?.let { errorElement ->
                error("MCP error from '$serverName': $errorElement")
            }

            return response["result"]?.jsonObject ?: buildJsonObject {}
        }
    }

    private fun sendNotification(method: String) {
        val notification = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
        }

        send(notification)
    }

    private fun send(message: JsonObject) {
        val writer = writer ?: error("MCP client '$serverName' is not connected")

        writer.write(json.encodeToString(message))
        writer.newLine()
        writer.flush()
    }

    private fun readerOrError(): BufferedReader {
        return reader ?: error("MCP client '$serverName' is not connected")
    }

    private fun resolveEnvReference(value: String): String {
        val prefix = "\${env:"
        val suffix = "}"

        if (!value.startsWith(prefix) || !value.endsWith(suffix)) {
            return value
        }

        val envName = value.removePrefix(prefix).removeSuffix(suffix)

        return System.getenv(envName).orEmpty()
    }
}
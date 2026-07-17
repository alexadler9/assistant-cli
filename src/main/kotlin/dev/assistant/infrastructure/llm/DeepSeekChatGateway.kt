package dev.assistant.infrastructure.llm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

class DeepSeekChatGateway(
    private val baseUrl: String,
    private val model: String,
    private val apiKey: String,
    private val httpClient: HttpClient = HttpClient.newHttpClient(),
    private val json: Json = Json {
        ignoreUnknownKeys = true
    },
) : ChatGateway {

    override fun chat(messages: List<ChatMessage>): String {
        val endpoint = URI.create("${baseUrl.trimEnd('/')}/chat/completions")

        val body = json.encodeToString(
            DeepSeekChatRequest(
                model = model,
                messages = messages.map {
                    DeepSeekMessage(
                        role = it.role,
                        content = it.content,
                    )
                },
                temperature = 0.2,
                maxTokens = 1_200,
            ),
        )

        val request = HttpRequest.newBuilder(endpoint)
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $apiKey")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()

        val response = httpClient.send(
            request,
            HttpResponse.BodyHandlers.ofString(),
        )

        if (response.statusCode() !in 200..299) {
            error("DeepSeek request failed: HTTP ${response.statusCode()} ${response.body()}")
        }

        val decoded = json.decodeFromString<DeepSeekChatResponse>(response.body())

        return decoded.choices
            .firstOrNull()
            ?.message
            ?.content
            ?.trim()
            ?: error("DeepSeek returned empty response")
    }
}

@Serializable
private data class DeepSeekChatRequest(
    val model: String,
    val messages: List<DeepSeekMessage>,
    val temperature: Double,
    @SerialName("max_tokens")
    val maxTokens: Int,
)

@Serializable
private data class DeepSeekMessage(
    val role: String,
    val content: String,
)

@Serializable
private data class DeepSeekChatResponse(
    val choices: List<DeepSeekChoice> = emptyList(),
)

@Serializable
private data class DeepSeekChoice(
    val message: DeepSeekMessage? = null,
)
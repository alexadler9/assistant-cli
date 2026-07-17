package dev.assistant.infrastructure.embedding

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

class OllamaEmbeddingGateway(
    private val baseUrl: String,
    private val model: String,
    private val batchSize: Int = 16,
    private val httpClient: HttpClient = HttpClient.newHttpClient(),
    private val json: Json = Json {
        ignoreUnknownKeys = true
    },
) : EmbeddingGateway {

    override fun embed(texts: List<String>): List<List<Double>> {
        if (texts.isEmpty()) {
            return emptyList()
        }

        return texts.chunked(batchSize).flatMap { batch ->
            embedBatch(batch)
        }
    }

    private fun embedBatch(texts: List<String>): List<List<Double>> {
        val endpoint = URI.create("${baseUrl.trimEnd('/')}/api/embed")

        val body = json.encodeToString(
            OllamaEmbedRequest(
                model = model,
                input = texts,
                truncate = true,
            ),
        )

        val request = HttpRequest.newBuilder(endpoint)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()

        val response = httpClient.send(
            request,
            HttpResponse.BodyHandlers.ofString(),
        )

        if (response.statusCode() !in 200..299) {
            error("Ollama embeddings request failed: HTTP ${response.statusCode()} ${response.body()}")
        }

        val decoded = json.decodeFromString<OllamaEmbedResponse>(response.body())

        if (decoded.embeddings.size != texts.size) {
            error("Ollama returned ${decoded.embeddings.size} embeddings for ${texts.size} texts")
        }

        return decoded.embeddings
    }
}

@Serializable
private data class OllamaEmbedRequest(
    val model: String,
    val input: List<String>,
    val truncate: Boolean,
)

@Serializable
private data class OllamaEmbedResponse(
    val embeddings: List<List<Double>> = emptyList(),
)
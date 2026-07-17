package dev.assistant.application.ask

import kotlinx.serialization.json.Json

class ProjectAssistantAnswerParser(
    private val json: Json = Json {
        ignoreUnknownKeys = true
    },
) {

    fun parse(raw: String): ProjectAssistantAnswer {
        val jsonText = extractJsonObject(raw)

        return json.decodeFromString<ProjectAssistantAnswer>(jsonText)
    }

    private fun extractJsonObject(raw: String): String {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')

        require(start != -1 && end != -1 && end > start) {
            "LLM response does not contain JSON object: $raw"
        }

        return raw.substring(start, end + 1)
    }
}
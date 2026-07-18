package dev.assistant.application.ask

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

class ProjectAssistantAnswerParser(
    private val json: Json = Json {
        ignoreUnknownKeys = true
    },
) {

    fun parse(raw: String): ProjectAssistantAnswer {
        return runCatching {
            val jsonText = extractJsonObject(raw)
            json.decodeFromString<ProjectAssistantAnswer>(jsonText)
        }.getOrElse { originalError ->
            parseCompletedAnswerField(raw)
                ?: throw originalError
        }
    }

    private fun extractJsonObject(raw: String): String {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')

        require(start != -1 && end != -1 && end > start) {
            "LLM response does not contain a complete JSON object: $raw"
        }

        return raw.substring(start, end + 1)
    }

    /**
     * Аварийный fallback: если модель успела закончить answer, но оборвала хвост sources,
     * сохраняем полезный ответ и не показываем непроверенные источники.
     */
    private fun parseCompletedAnswerField(raw: String): ProjectAssistantAnswer? {
        val keyStart = raw.indexOf("\"answer\"")
        if (keyStart == -1) {
            return null
        }

        val colonIndex = raw.indexOf(':', startIndex = keyStart + "\"answer\"".length)
        if (colonIndex == -1) {
            return null
        }

        var valueStart = colonIndex + 1
        while (valueStart < raw.length && raw[valueStart].isWhitespace()) {
            valueStart++
        }

        if (valueStart >= raw.length || raw[valueStart] != '"') {
            return null
        }

        var escaped = false
        var index = valueStart + 1

        while (index < raw.length) {
            val char = raw[index]

            if (escaped) {
                escaped = false
            } else {
                when (char) {
                    '\\' -> escaped = true
                    '"' -> {
                        val stringLiteral = raw.substring(valueStart, index + 1)
                        val answer = runCatching {
                            json.decodeFromString<String>(stringLiteral)
                        }.getOrNull() ?: return null

                        return ProjectAssistantAnswer(
                            answer = answer,
                            sources = emptyList(),
                        )
                    }
                }
            }

            index++
        }

        return null
    }
}

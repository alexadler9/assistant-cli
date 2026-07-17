package dev.assistant.application.review

import kotlinx.serialization.json.Json

class PullRequestReviewAnswerParser(
    private val json: Json = Json {
        ignoreUnknownKeys = true
    },
) {

    fun parse(text: String): GeneratedPullRequestReview {
        val jsonText = extractJsonObject(text)

        return runCatching {
            json.decodeFromString<GeneratedPullRequestReview>(jsonText)
        }.getOrElse {
            GeneratedPullRequestReview(
                summary = "The model returned a non-JSON review. Raw response is included in recommendations",
                recommendations = listOf(text.trim()),
            )
        }
    }

    private fun extractJsonObject(text: String): String {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')

        if (start == -1 || end == -1 || end <= start) {
            return text
        }

        return text.substring(start, end + 1)
    }
}
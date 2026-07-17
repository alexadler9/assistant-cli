package dev.assistant.application.review

import kotlinx.serialization.Serializable

@Serializable
data class GeneratedPullRequestReview(
    val summary: String,
    val potentialBugs: List<String> = emptyList(),
    val architectureIssues: List<String> = emptyList(),
    val recommendations: List<String> = emptyList(),
) {

    fun toMarkdown(): String {
        return buildString {
            appendLine("## AI Review")
            appendLine()
            appendLine(summary.trim())
            appendLine()

            appendSection(
                title = "Potential bugs",
                items = potentialBugs,
            )

            appendSection(
                title = "Architecture issues",
                items = architectureIssues,
            )

            appendSection(
                title = "Recommendations",
                items = recommendations,
            )
        }.trim()
    }

    private fun StringBuilder.appendSection(
        title: String,
        items: List<String>,
    ) {
        appendLine("### $title")

        if (items.isEmpty()) {
            appendLine("- Nothing found.")
        } else {
            items.forEach { item ->
                appendLine("- ${item.trim()}")
            }
        }

        appendLine()
    }
}
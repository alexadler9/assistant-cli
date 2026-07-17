package dev.assistant.application.support

data class GeneratedSupportAnswer(
    val answer: String,
    val needsHumanReview: Boolean,
    val internalNotes: List<String> = emptyList(),
) {
    fun toMarkdown(): String {
        return buildString {
            appendLine("<!-- ai-support-assistant -->")
            appendLine()
            appendLine("## Support assistant")
            appendLine()
            appendLine(answer.trim())

            if (needsHumanReview) {
                appendLine()
                appendLine("> This answer may need human review before applying any changes")
            }

            if (internalNotes.isNotEmpty()) {
                appendLine()
                appendLine("### Notes")
                internalNotes.forEach { note ->
                    appendLine("- ${note.trim()}")
                }
            }
        }.trim()
    }
}
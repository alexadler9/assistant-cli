package dev.assistant.application.support

class SupportContextQueryBuilder {

    fun build(context: SupportIssueContext): String {
        val issue = context.issue

        val labels = if (issue.labels.isEmpty()) {
            "none"
        } else {
            issue.labels.joinToString()
        }

        val commentsPreview = context.comments
            .takeLast(MAX_COMMENTS)
            .joinToString(separator = "\n\n") { comment ->
                """
                Comment by ${comment.author ?: "unknown"}:
                ${comment.body}
                """.trimIndent()
            }
            .take(MAX_COMMENTS_CHARS)

        return """
            Support ticket context search query

            Issue:
            #${issue.number} ${issue.title}

            Labels:
            $labels

            Body:
            ${issue.body}

            Recent dialogue:
            $commentsPreview
        """.trimIndent()
    }

    private companion object {
        const val MAX_COMMENTS = 5
        const val MAX_COMMENTS_CHARS = 8_000
    }
}
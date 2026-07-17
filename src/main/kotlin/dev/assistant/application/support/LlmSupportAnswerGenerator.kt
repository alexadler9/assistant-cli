package dev.assistant.application.support

import dev.assistant.infrastructure.llm.ChatGateway
import dev.assistant.infrastructure.llm.ChatMessage

class LlmSupportAnswerGenerator(
    private val chatGateway: ChatGateway,
) : SupportAnswerGenerator {

    override fun generate(
        context: SupportIssueContext,
        ragContext: List<SupportRagContextSource>,
    ): GeneratedSupportAnswer {
        val response = chatGateway.chat(
            messages = listOf(
                ChatMessage(
                    role = "system",
                    content = buildSystemPrompt(),
                ),
                ChatMessage(
                    role = "user",
                    content = buildUserPrompt(context, ragContext),
                ),
            ),
        )

        return GeneratedSupportAnswer(
            answer = response.trim(),
            needsHumanReview = false,
        )
    }

    private fun buildSystemPrompt(): String {
        return """
            Ты AI-ассистент поддержки пользователей для software project.

            Тебе даны:
            - GitHub issue как support ticket;
            - история комментариев issue как диалог с пользователем;
            - RAG context из FAQ/документации продукта.

            Задача:
            Подготовь полезный ответ пользователю в issue.

            Правила:
            - Отвечай на языке пользователя.
            - Используй RAG context как основную базу знаний.
            - Учитывай title, body, labels и последние комментарии issue.
            - Если это follow-up, продолжай диалог, а не начинай с нуля.
            - Не выдумывай факты, которых нет в issue или документации.
            - Не проси пользователя проверить всё подряд; дай короткий приоритетный список.
            - Если причина похожа на конкретную проблему из документации, объясни почему.
            - Если данных недостаточно, честно скажи, чего не хватает.
            - Не упоминай внутреннюю механику RAG/MCP/LLM.
            - Не говори, что ты прочитал chunk-и.
            - Формат ответа: Markdown.
        """.trimIndent()
    }

    private fun buildUserPrompt(
        context: SupportIssueContext,
        ragContext: List<SupportRagContextSource>,
    ): String {
        val issue = context.issue

        val labels = if (issue.labels.isEmpty()) {
            "none"
        } else {
            issue.labels.joinToString()
        }

        val comments = context.comments
            .takeLast(MAX_COMMENTS)
            .joinToString(separator = "\n\n") { comment ->
                """
                Comment by ${comment.author ?: "unknown"}:
                ${comment.body}
                """.trimIndent()
            }
            .ifBlank { "No comments yet." }

        val docs = ragContext
            .joinToString(separator = "\n\n") { source ->
                """
                SOURCE: ${source.path}:${source.startLine ?: "?"}-${source.endLine ?: "?"}
                ${source.preview}
                """.trimIndent()
            }
            .ifBlank { "No RAG context found." }

        return """
            Support ticket:

            Issue:
            #${issue.number} ${issue.title}

            State:
            ${issue.state}

            Author:
            ${issue.author ?: "unknown"}

            Labels:
            $labels

            Body:
            ${issue.body}

            Recent dialogue:
            $comments

            Product documentation context:
            $docs

            Write the support answer now.
        """.trimIndent()
    }

    private companion object {
        const val MAX_COMMENTS = 8
    }
}
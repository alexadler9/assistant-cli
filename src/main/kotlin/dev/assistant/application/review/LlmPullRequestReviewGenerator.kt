package dev.assistant.application.review

import dev.assistant.infrastructure.llm.ChatGateway
import dev.assistant.infrastructure.llm.ChatMessage


class LlmPullRequestReviewGenerator(
    private val chatGateway: ChatGateway,
    private val parser: PullRequestReviewAnswerParser,
) : PullRequestReviewGenerator {

    override fun generate(
        input: PullRequestReviewInput,
        ragContext: List<ReviewRagContextSource>,
    ): GeneratedPullRequestReview {
        val response = chatGateway.chat(
            messages = listOf(
                ChatMessage(
                    role = "system",
                    content = buildSystemPrompt(),
                ),
                ChatMessage(
                    role = "user",
                    content = buildUserPrompt(
                        input = input,
                        ragContext = ragContext,
                    ),
                ),
            )
        )

        return parser.parse(response)
    }

    private fun buildSystemPrompt(): String {
        return """
            Ты AI code reviewer для software project.
    
            Тебе даны:
            - PR metadata
            - changed files
            - unified diff
            - RAG context из существующего кода и документации проекта
    
            Задача:
            Сделай code review изменений в PR.
    
            Смотри в первую очередь на:
            - потенциальные баги;
            - архитектурные проблемы;
            - нарушение уже существующих паттернов проекта;
            - несоответствие изменения документации или уже существующему поведению;
            - проблемы с обработкой ошибок;
            - проблемы с безопасностью, если они видны из diff/context;
            - риск сломать существующие публичные API, команды, контракты или сценарии использования.
    
            Правила:
            - Не предполагаешь заранее стек, архитектуру или назначение проекта.
            - Специфику проекта выводи только из PR metadata, diff и RAG context.
            - Не придумывай проблемы, если данных недостаточно.
            - Не пиши общие советы без привязки к diff.
            - Не комментируй стиль ради стиля.
            - Если проблема связана с конкретным файлом, упомяни файл.
            - RAG context используй только как контекст проекта, а не как изменения PR.
            - Diff является источником истины о том, что меняется в PR.
            - Не требуй изменений, которые не следуют из diff или project context.
    
            Верни строго JSON без markdown.
    
            Формат:
            {
              "summary": "краткое описание PR и общего впечатления",
              "potentialBugs": [
                "конкретный потенциальный баг"
              ],
              "architectureIssues": [
                "конкретная архитектурная проблема"
              ],
              "recommendations": [
                "конкретная рекомендация"
              ]
            }
    
            Если в секции ничего нет, верни пустой список.
        """.trimIndent()
    }

    private fun buildUserPrompt(
        input: PullRequestReviewInput,
        ragContext: List<ReviewRagContextSource>,
    ): String {
        return """
            PR METADATA:
            number: ${input.pullRequest.number}
            title: ${input.pullRequest.title}
            state: ${input.pullRequest.state}
            author: ${input.pullRequest.author ?: "unknown"}
            branches: ${input.pullRequest.baseRef ?: "unknown"} <- ${input.pullRequest.headRef ?: "unknown"}
            additions: ${input.pullRequest.additions ?: "unknown"}
            deletions: ${input.pullRequest.deletions ?: "unknown"}

            CHANGED FILES:
            ${formatChangedFiles(input.changedFiles)}

            RAG CONTEXT:
            ${formatRagContext(ragContext)}

            DIFF:
            ${input.diff.take(MAX_DIFF_CHARS)}
        """.trimIndent()
    }

    private fun formatChangedFiles(files: List<PullRequestChangedFile>): String {
        if (files.isEmpty()) {
            return "No changed files"
        }

        return files.joinToString(separator = "\n") { file ->
            "- ${file.path} status=${file.status ?: "unknown"} +${file.additions ?: 0}/-${file.deletions ?: 0}"
        }
    }

    private fun formatRagContext(context: List<ReviewRagContextSource>): String {
        if (context.isEmpty()) {
            return "No RAG context found"
        }

        return context.joinToString(separator = "\n\n") { source ->
            val lines = if (source.startLine != null && source.endLine != null) {
                "${source.startLine}-${source.endLine}"
            } else {
                "unknown"
            }

            """
            SOURCE:
            path: ${source.path}
            lines: $lines
            score: ${"%.4f".format(source.score)}
            preview:
            ${source.preview}
            """.trimIndent()
        }
    }

    private companion object {
        const val MAX_DIFF_CHARS = 45_000
    }
}
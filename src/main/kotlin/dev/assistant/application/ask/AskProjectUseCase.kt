package dev.assistant.application.ask

import dev.assistant.application.rag.RagSearchResult
import dev.assistant.application.rag.RagSearcher
import dev.assistant.infrastructure.llm.ChatGateway
import dev.assistant.infrastructure.llm.ChatMessage
import dev.assistant.infrastructure.mcp.McpTool

class AskProjectUseCase(
    private val ragSearcher: RagSearcher,
    private val chatGateway: ChatGateway,
    private val answerParser: ProjectAssistantAnswerParser,
    private val toolDecisionParser: AskToolDecisionParser,
    private val toolExecutor: ProjectToolExecutor,
    private val sourceLinkBuilder: GitHubSourceLinkBuilder,
) {

    fun ask(question: String): AskProjectResult {
        val searchResults = ragSearcher.search(question)

        val availableTools = runCatching {
            toolExecutor.listTools()
        }.getOrElse {
            emptyList()
        }

        if (searchResults.isEmpty() && availableTools.isEmpty()) {
            return AskProjectResult(
                answer = "Не удалось получить контекст: RAG-индекс отсутствует или пуст, а MCP tools недоступны",
                sources = emptyList(),
            )
        }

        val decision = decideToolUsage(
            question = question,
            searchResults = searchResults,
            availableTools = availableTools,
        )

        val relevantSearchResults = selectRelevantSearchResults(
            searchResults = searchResults,
            relevantChunkIds = decision.relevantChunkIds,
        )

        if (decision.action == ACTION_NO_RELEVANT_CONTEXT) {
            return noRelevantContextResult()
        }

        val toolResults = if (decision.action == ACTION_CALL_TOOLS) {
            toolExecutor.execute(decision.toolCalls)
        } else {
            emptyList()
        }

        if (relevantSearchResults.isEmpty() && toolResults.isEmpty()) {
            return noRelevantContextResult()
        }

        val rawAnswer = chatGateway.chat(
            messages = listOf(
                ChatMessage(
                    role = "system",
                    content = buildAnswerSystemPrompt(),
                ),
                ChatMessage(
                    role = "user",
                    content = buildAnswerUserPrompt(
                        question = question,
                        searchResults = relevantSearchResults,
                        toolResults = toolResults,
                    ),
                ),
            ),
        )

        val parsed = answerParser.parse(rawAnswer)

        val validatedSources = validateSources(
            parsedSources = parsed.sources,
            searchResults = relevantSearchResults,
            toolResults = toolResults,
        )

        return AskProjectResult(
            answer = parsed.answer,
            sources = validatedSources,
        )
    }

    private fun decideToolUsage(
        question: String,
        searchResults: List<RagSearchResult>,
        availableTools: List<McpTool>,
    ): AskToolDecision {
        val rawDecision = chatGateway.chat(
            messages = listOf(
                ChatMessage(
                    role = "system",
                    content = buildToolDecisionSystemPrompt(),
                ),
                ChatMessage(
                    role = "user",
                    content = buildToolDecisionUserPrompt(
                        question = question,
                        searchResults = searchResults,
                        availableTools = availableTools,
                    ),
                ),
            ),
        )

        return runCatching {
            toolDecisionParser.parse(rawDecision)
        }.getOrElse {
            AskToolDecision(
                action = ACTION_NO_RELEVANT_CONTEXT,
                reason = "Tool decision parsing failed",
                relevantChunkIds = emptyList(),
                toolCalls = emptyList(),
            )
        }
    }

    private fun buildToolDecisionSystemPrompt(): String {
        return """
            Ты planner внутри developer assistant.
    
            Тебе даны:
            - USER QUESTION
            - RETRIEVED SNAPSHOT CONTEXT
            - AVAILABLE MCP TOOLS с description и inputSchema
    
            Нужно выбрать одно действие:
            - answer_with_context:
              один или несколько retrieved chunks напрямую помогают ответить
              на вопрос о проекте.
            - call_tools:
              для ответа нужен точный, полный, актуальный или внешний источник,
              доступный через AVAILABLE MCP TOOLS.
            - no_relevant_context:
              вопрос не относится к проекту либо ни retrieved chunks,
              ни доступные tools не позволяют обоснованно на него ответить.
              
            Правила выбора retrieved context:
            - RETRIEVED SNAPSHOT CONTEXT содержит кандидатов, а не гарантированно релевантные источники.
            - Выбирай только chunks, которые напрямую помогают ответить на USER QUESTION.
            - Не выбирай chunk только потому, что он присутствует в top-K.
            - Не выбирай chunk из-за случайного совпадения общих слов.
            - Для выбранных chunks верни их точные chunkId в relevantChunkIds.
            - Если подходящих chunks нет, relevantChunkIds должен быть пустым.
            - Финальный ответ будет видеть только chunks из relevantChunkIds.
            
            Для задач с файлами проекта:
            - ориентируйся на descriptions и schemas доступных tools;
            - не используй semantic retrieval / RAG как единственный источник истины для задач вида "найди все места", потому что он возвращает релевантные фрагменты, но не гарантирует полноту;
            - после точного поиска прочитай релевантные найденные файлы, если нужно объяснить смысл найденных мест;
            - если пользователь просит создать или изменить файл, сначала собери контекст из релевантных файлов, затем подготовь изменение через доступный инструмент записи/замены файла;
            - если изменение файла нетривиальное, сначала получи diff или итоговое содержимое и объясни, что будет изменено.
    
            Важное правило про авторитетность источников:
            - RETRIEVED SNAPSHOT CONTEXT — это найденные фрагменты кода и документации из локального индекса.
            - Он подходит для вопросов о реализации, архитектуре, компонентах и поведении, описанных в коде/доках.
            - Он НЕ является авторитетным источником для состояния GitHub-хостинга, metadata репозитория, refs, branches, default branch, дерева файлов на GitHub или точного live-содержимого файла.
            - Если вопрос спрашивает состояние внешней системы/репозитория сейчас, используй MCP tool, если среди AVAILABLE MCP TOOLS есть подходящий по description/inputSchema.
    
            Правила выбора tools:
            - Выбирай tools только из AVAILABLE MCP TOOLS.
            - Не придумывай tool names.
            - Не придумывай capabilities, которых нет в description/inputSchema.
            - Arguments формируй только по inputSchema выбранного tool-а.
            - Не вызывай tools "на всякий случай".
            - Максимум 8 tool calls.
    
            Верни строго JSON без markdown.
    
            Формат ответа по RAG:
            {
              "action": "answer_with_context",
              "reason": "почему выбранные chunks отвечают на вопрос",
              "relevantChunkIds": [
                "exact_chunk_id"
              ],
              "toolCalls": []
            }
            
            Формат при вызове tools:
            {
              "action": "call_tools",
              "reason": "почему нужен точный или внешний источник",
              "relevantChunkIds": [],
              "toolCalls": [
                {
                  "name": "tool_name_from_available_tools",
                  "arguments": {}
                }
              ]
            }
            
            Нет контекста:
            {
              "action": "no_relevant_context",
              "reason": "почему вопрос не поддерживается контекстом проекта",
              "relevantChunkIds": [],
              "toolCalls": []
            }
        """.trimIndent()
    }

    private fun buildToolDecisionUserPrompt(
        question: String,
        searchResults: List<RagSearchResult>,
        availableTools: List<McpTool>,
    ): String {
        val toolsText = if (availableTools.isEmpty()) {
            "No available MCP tools."
        } else {
            availableTools.joinToString(separator = "\n\n") { tool ->
                """
                TOOL
                name: ${tool.name}
                description: ${tool.description ?: "no description"}
                inputSchema:
                ${tool.inputSchema ?: "{}"}
                """.trimIndent()
            }
        }

        val ragPreview = if (searchResults.isEmpty()) {
            "No retrieved snapshot context"
        } else {
            searchResults.take(5).joinToString(separator = "\n\n") { result ->
                val chunk = result.indexedChunk.chunk
                val lines = if (chunk.startLine != null && chunk.endLine != null) {
                    "${chunk.startLine}-${chunk.endLine}"
                } else {
                    "unknown"
                }

                """
                RETRIEVED SNAPSHOT CHUNK
                chunkId: ${chunk.id}
                path: ${chunk.sourcePath}
                lines: $lines
                score: ${"%.4f".format(result.score)}
                textPreview:
                ${chunk.text.take(700)}
                """.trimIndent()
            }
        }

        return """
            USER QUESTION:
            $question
    
            AVAILABLE MCP TOOLS:
            $toolsText
    
            RETRIEVED SNAPSHOT CONTEXT:
            $ragPreview
        """.trimIndent()
    }

    private fun buildAnswerSystemPrompt(): String {
        return """
            Ты developer assistant для конкретного GitHub-проекта.
    
            Отвечай только на основе:
            - RETRIEVED SNAPSHOT CONTEXT CHUNKS
            - MCP TOOL RESULTS
            
            RETRIEVED SNAPSHOT CONTEXT CHUNKS уже прошли отдельный этап
            проверки релевантности. Не используй знания о проекте,
            которых нет в этих chunks или MCP results.

            Добавляй в sources только те источники, которые действительно
            использованы для утверждений в answer.

            Если источник присутствует во входных данных, но не использован
            в ответе, не добавляй его в sources.

            Если входные данные не позволяют ответить, скажи, что релевантного
            контекста недостаточно, и верни пустой sources.
    
            Не выдумывай факты о проекте.
            Если данных недостаточно, честно скажи, чего не хватает.
    
            Если MCP TOOL RESULTS есть и они отвечают на вопрос, считай их более авторитетными,
            чем retrieved snapshot context для live/внешнего состояния репозитория.
    
            Верни строго JSON без markdown:
            {
              "answer": "текст ответа",
              "sources": [
                {
                  "type": "rag",
                  "path": "path/from/context",
                  "chunkId": "chunkId/from/context",
                  "startLine": null,
                  "endLine": null,
                  "tool": null
                },
                {
                  "type": "mcp",
                  "path": "sourcePath/from/tool/result",
                  "chunkId": null,
                  "startLine": null,
                  "endLine": null,
                  "tool": "tool_name"
                }
              ]
            }
    
            Для RAG-source обязательно указывай chunkId из RETRIEVED SNAPSHOT CONTEXT CHUNKS.
            Для MCP-source используй sourcePath и tool из MCP TOOL RESULTS.
            Не добавляй sources, которых нет во входных данных.
        """.trimIndent()
    }

    private fun buildAnswerUserPrompt(
        question: String,
        searchResults: List<RagSearchResult>,
        toolResults: List<ExecutedToolResult>,
    ): String {
        val ragContext = if (searchResults.isEmpty()) {
            "No retrieved context chunks"
        } else {
            searchResults.joinToString(separator = "\n\n") { result ->
                val chunk = result.indexedChunk.chunk
                val source = sourceLinkBuilder.fileSource(
                    path = chunk.sourcePath,
                    ref = sourceRef(searchResults),
                    startLine = chunk.startLine,
                    endLine = chunk.endLine,
                    type = "rag",
                    chunkId = chunk.id,
                )

                """
                RETRIEVED CONTEXT CHUNK
                chunkId: ${chunk.id}
                path: ${chunk.sourcePath}
                lines: ${formatLines(chunk.startLine, chunk.endLine)}
                sourceTitle: ${source.title ?: chunk.sourcePath}
                sourceUrl: ${source.url ?: "unknown"}
                score: ${"%.4f".format(result.score)}
                text:
                ${chunk.text}
                """.trimIndent()
            }
        }

        val toolContext = if (toolResults.isEmpty()) {
            "No MCP tools were called."
        } else {
            toolResults.joinToString(separator = "\n\n") { result ->
                """
                MCP TOOL RESULT
                tool: ${result.toolName}
                sourcePath: ${result.source.path}
                sourceTitle: ${result.source.title ?: result.source.path}
                sourceUrl: ${result.source.url ?: "unknown"}
                arguments:
                ${result.arguments}
                content:
                ${result.content}
                """.trimIndent()
            }
        }

        return """
            QUESTION:
            $question

            RETRIEVED CONTEXT CHUNKS:
            $ragContext

            MCP TOOL RESULTS:
            $toolContext
        """.trimIndent()
    }

    private fun validateSources(
        parsedSources: List<ProjectAssistantSource>,
        searchResults: List<RagSearchResult>,
        toolResults: List<ExecutedToolResult>,
    ): List<ProjectAssistantSource> {
        val ragChunksById = searchResults
            .map { it.indexedChunk.chunk }
            .associateBy { it.id }

        val sourceRef = sourceRef(searchResults)

        val toolSourcesByKey = toolResults
            .map { result ->
                result.source.path to result.source.tool to result.source
            }
            .toMap()

        val normalizedParsedSources = parsedSources.mapNotNull { source ->
            when (source.type) {
                "rag" -> {
                    val chunkId = source.chunkId ?: return@mapNotNull null
                    val chunk = ragChunksById[chunkId] ?: return@mapNotNull null

                    sourceLinkBuilder.fileSource(
                        path = chunk.sourcePath,
                        ref = sourceRef,
                        startLine = chunk.startLine,
                        endLine = chunk.endLine,
                        type = "rag",
                        chunkId = chunk.id,
                    )
                }

                "mcp" -> {
                    toolSourcesByKey[source.path to source.tool]
                }

                else -> null
            }
        }

        return normalizedParsedSources.distinctBy { source ->
            listOf(
                source.type,
                source.path,
                source.startLine,
                source.endLine,
                source.tool,
            )
        }
    }

    private fun sourceRef(searchResults: List<RagSearchResult>): String {
        return searchResults.firstOrNull()?.commitSha
            ?: searchResults.firstOrNull()?.ref
            ?: "main"
    }

    private fun formatLines(
        startLine: Int?,
        endLine: Int?,
    ): String {
        return when {
            startLine != null && endLine != null -> "$startLine-$endLine"
            startLine != null -> startLine.toString()
            else -> "unknown"
        }
    }

    private fun selectRelevantSearchResults(
        searchResults: List<RagSearchResult>,
        relevantChunkIds: List<String>,
    ): List<RagSearchResult> {
        if (relevantChunkIds.isEmpty()) {
            return emptyList()
        }

        val allowedChunkIds = relevantChunkIds.toSet()

        return searchResults.filter { result ->
            result.indexedChunk.chunk.id in allowedChunkIds
        }
    }

    private fun noRelevantContextResult(): AskProjectResult {
        return AskProjectResult(
            answer = "Для этого вопроса не найден релевантный контекст в проекте",
            sources = emptyList(),
        )
    }

    private companion object {

        const val ACTION_CALL_TOOLS = "call_tools"
        const val ACTION_NO_RELEVANT_CONTEXT = "no_relevant_context"
    }
}

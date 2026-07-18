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
        val availableTools = loadReadOnlyTools()

        if (searchResults.isEmpty() && availableTools.isEmpty()) {
            return AskProjectResult(
                answer = "Не удалось получить контекст: RAG-индекс отсутствует или пуст, а read-only MCP tools недоступны",
                sources = emptyList(),
            )
        }

        val loopResult = runReadOnlyAgentLoop(
            question = question,
            searchResults = searchResults,
            availableTools = availableTools,
        ) ?: return noRelevantContextResult()

        val relevantSearchResults = selectRelevantSearchResults(
            searchResults = searchResults,
            relevantChunkIds = loopResult.relevantChunkIds,
        )

        if (relevantSearchResults.isEmpty() && loopResult.toolResults.isEmpty()) {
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
                        toolResults = loopResult.toolResults,
                    ),
                ),
            ),
        )

        val parsed = answerParser.parse(rawAnswer)
        val validatedSources = validateSources(
            parsedSources = parsed.sources,
            searchResults = relevantSearchResults,
            toolResults = loopResult.toolResults,
        )

        return AskProjectResult(
            answer = parsed.answer,
            sources = validatedSources,
        )
    }

    private fun loadReadOnlyTools(): List<McpTool> {
        return runCatching {
            toolExecutor.listTools()
                .filter { it.readOnly }
        }.getOrElse {
            emptyList()
        }
    }

    private fun runReadOnlyAgentLoop(
        question: String,
        searchResults: List<RagSearchResult>,
        availableTools: List<McpTool>,
    ): AgentLoopResult? {
        val observations = mutableListOf<ExecutedToolResult>()
        val executedCallKeys = mutableSetOf<String>()
        val allowedToolNames = availableTools.mapTo(mutableSetOf()) { it.name }

        var relevantChunkIds = emptyList<String>()
        var totalToolCalls = 0

        repeat(MAX_AGENT_STEPS) {
            val decision = decideToolUsage(
                question = question,
                searchResults = searchResults,
                availableTools = availableTools,
                observations = observations,
            )

            relevantChunkIds = decision.relevantChunkIds

            when (decision.action) {
                ACTION_FINISH,
                ACTION_ANSWER_WITH_CONTEXT -> {
                    return AgentLoopResult(
                        relevantChunkIds = relevantChunkIds,
                        toolResults = observations.toList(),
                    )
                }

                ACTION_NO_RELEVANT_CONTEXT -> return null

                ACTION_CALL_TOOLS -> {
                    val remainingCalls = MAX_TOTAL_TOOL_CALLS - totalToolCalls
                    if (remainingCalls <= 0) {
                        return observations.takeIf { it.isNotEmpty() }?.let {
                            AgentLoopResult(
                                relevantChunkIds = relevantChunkIds,
                                toolResults = it,
                            )
                        }
                    }

                    val newCalls = decision.toolCalls
                        .asSequence()
                        .filter { it.name in allowedToolNames }
                        .filter { executedCallKeys.add(toolCallKey(it)) }
                        .take(remainingCalls)
                        .toList()

                    if (newCalls.isEmpty()) {
                        return observations.takeIf { it.isNotEmpty() }?.let {
                            AgentLoopResult(
                                relevantChunkIds = relevantChunkIds,
                                toolResults = it,
                            )
                        }
                    }

                    observations += toolExecutor.execute(newCalls)
                    totalToolCalls += newCalls.size
                }

                else -> {
                    return observations.takeIf { it.isNotEmpty() }?.let {
                        AgentLoopResult(
                            relevantChunkIds = relevantChunkIds,
                            toolResults = it,
                        )
                    }
                }
            }
        }

        return if (observations.isNotEmpty() || relevantChunkIds.isNotEmpty()) {
            AgentLoopResult(
                relevantChunkIds = relevantChunkIds,
                toolResults = observations.toList(),
            )
        } else {
            null
        }
    }

    private fun decideToolUsage(
        question: String,
        searchResults: List<RagSearchResult>,
        availableTools: List<McpTool>,
        observations: List<ExecutedToolResult>,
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
                        observations = observations,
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
            - AVAILABLE READ-ONLY MCP TOOLS с description и inputSchema
            - TOOL OBSERVATIONS от уже выполненных шагов

            Это многошаговый цикл. На каждом шаге выбери ровно одно действие:
            - call_tools: вызвать один или несколько read-only tools и затем получить новые observations;
            - finish: данных уже достаточно, можно переходить к финальному ответу;
            - no_relevant_context: ни контекст, ни tools не позволяют обоснованно ответить.

            Правила работы с retrieved context:
            - RETRIEVED SNAPSHOT CONTEXT содержит кандидатов, а не гарантированно релевантные источники.
            - Выбирай только chunks, которые напрямую помогают ответить на USER QUESTION.
            - Не выбирай chunk только потому, что он присутствует в top-K.
            - Для chunks, которые должны попасть в финальный ответ, верни точные chunkId в relevantChunkIds.
            - Если подходящих chunks нет, relevantChunkIds должен быть пустым.

            Правила многошаговой работы с файлами:
            - Для задач вида "найди все места" сначала используй детерминированный точный поиск, а не RAG.
            - После поиска изучи TOOL OBSERVATIONS и прочитай найденные файлы, если нужно объяснить смысл мест использования.
            - Не вызывай чтение файла с выдуманным путём: путь должен появиться в retrieved context или предыдущих observations.
            - Не повторяй тот же tool call с теми же arguments: такие вызовы будут отфильтрованы runtime-ом.
            - Если observation содержит truncated=true, не утверждай, что результат полный: сузь область поиска или явно сообщи о лимите.
            - Если observations уже достаточны, верни finish.
            - Не пытайся создавать или изменять файлы: в этом цикле доступны только read-only tools.

            Важное правило про авторитетность источников:
            - RETRIEVED SNAPSHOT CONTEXT подходит для проиндексированной реализации и документации.
            - Для точного текущего содержимого локальных файлов и полного поиска используй подходящий read-only MCP tool.
            - Для live-состояния GitHub используй подходящий GitHub read-only tool.

            Правила выбора tools:
            - Выбирай tools только из AVAILABLE READ-ONLY MCP TOOLS.
            - Не придумывай tool names или capabilities.
            - Arguments формируй только по inputSchema выбранного tool-а.
            - Не вызывай tools "на всякий случай".
            - За один шаг вызывай только те tools, аргументы для которых уже известны.

            Верни строго JSON без markdown.

            Вызов tools:
            {
              "action": "call_tools",
              "reason": "зачем нужен следующий шаг",
              "relevantChunkIds": [],
              "toolCalls": [
                {
                  "name": "tool_name_from_available_tools",
                  "arguments": {}
                }
              ]
            }

            Завершение исследования:
            {
              "action": "finish",
              "reason": "почему данных уже достаточно",
              "relevantChunkIds": ["exact_chunk_id_if_needed"],
              "toolCalls": []
            }

            Нет релевантного контекста:
            {
              "action": "no_relevant_context",
              "reason": "почему источники не позволяют ответить",
              "relevantChunkIds": [],
              "toolCalls": []
            }
        """.trimIndent()
    }

    private fun buildToolDecisionUserPrompt(
        question: String,
        searchResults: List<RagSearchResult>,
        availableTools: List<McpTool>,
        observations: List<ExecutedToolResult>,
    ): String {
        val toolsText = if (availableTools.isEmpty()) {
            "No available read-only MCP tools."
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
            "No retrieved snapshot context."
        } else {
            searchResults.take(MAX_RAG_PREVIEW_CHUNKS).joinToString(separator = "\n\n") { result ->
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
                ${chunk.text.take(MAX_RAG_PREVIEW_CHARS)}
                """.trimIndent()
            }
        }

        val observationsText = formatToolResults(
            toolResults = observations,
            emptyText = "No tools have been called yet.",
        )

        return """
            USER QUESTION:
            $question

            AVAILABLE READ-ONLY MCP TOOLS:
            $toolsText

            RETRIEVED SNAPSHOT CONTEXT:
            $ragPreview

            TOOL OBSERVATIONS:
            $observationsText
        """.trimIndent()
    }

    private fun buildAnswerSystemPrompt(): String {
        return """
            Ты developer assistant для конкретного проекта.

            Отвечай только на основе:
            - RETRIEVED SNAPSHOT CONTEXT CHUNKS
            - MCP TOOL RESULTS

            RETRIEVED SNAPSHOT CONTEXT CHUNKS уже прошли отдельный этап проверки релевантности.
            Не используй знания о проекте, которых нет в этих chunks или MCP results.

            Добавляй в sources только те источники, которые действительно использованы для утверждений в answer.
            Если источник присутствует во входных данных, но не использован в ответе, не добавляй его в sources.
            Если входные данные не позволяют ответить, скажи, что релевантного контекста недостаточно, и верни пустой sources.

            Не выдумывай факты о проекте.
            Если данных недостаточно, честно скажи, чего не хватает.
            Для точного текущего состояния считай MCP TOOL RESULTS более авторитетными, чем snapshot context.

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
            "No retrieved context chunks."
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

        val toolContext = formatToolResults(
            toolResults = toolResults,
            emptyText = "No MCP tools were called.",
        )

        return """
            QUESTION:
            $question

            RETRIEVED CONTEXT CHUNKS:
            $ragContext

            MCP TOOL RESULTS:
            $toolContext
        """.trimIndent()
    }

    private fun formatToolResults(
        toolResults: List<ExecutedToolResult>,
        emptyText: String,
    ): String {
        if (toolResults.isEmpty()) {
            return emptyText
        }

        return toolResults.joinToString(separator = "\n\n") { result ->
            """
            MCP TOOL RESULT
            tool: ${result.toolName}
            sourcePath: ${result.source.path}
            sourceTitle: ${result.source.title ?: result.source.path}
            sourceUrl: ${result.source.url ?: "unknown"}
            arguments:
            ${result.arguments}
            content:
            ${result.content.take(MAX_TOOL_RESULT_CHARS)}
            """.trimIndent()
        }.take(MAX_TOOL_CONTEXT_CHARS)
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

    private fun toolCallKey(call: AskToolCall): String {
        return "${call.name}:${call.arguments}"
    }

    private fun noRelevantContextResult(): AskProjectResult {
        return AskProjectResult(
            answer = "Для этого вопроса не найден релевантный контекст в проекте",
            sources = emptyList(),
        )
    }

    private data class AgentLoopResult(
        val relevantChunkIds: List<String>,
        val toolResults: List<ExecutedToolResult>,
    )

    private companion object {
        const val ACTION_CALL_TOOLS = "call_tools"
        const val ACTION_FINISH = "finish"
        const val ACTION_ANSWER_WITH_CONTEXT = "answer_with_context"
        const val ACTION_NO_RELEVANT_CONTEXT = "no_relevant_context"

        const val MAX_AGENT_STEPS = 6
        const val MAX_TOTAL_TOOL_CALLS = 8
        const val MAX_RAG_PREVIEW_CHUNKS = 5
        const val MAX_RAG_PREVIEW_CHARS = 700
        const val MAX_TOOL_RESULT_CHARS = 20_000
        const val MAX_TOOL_CONTEXT_CHARS = 100_000
    }
}

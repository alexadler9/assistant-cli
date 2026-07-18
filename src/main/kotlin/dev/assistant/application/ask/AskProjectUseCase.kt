package dev.assistant.application.ask

import dev.assistant.application.rag.RagSearchResult
import dev.assistant.application.rag.RagSearcher
import dev.assistant.infrastructure.llm.ChatGateway
import dev.assistant.infrastructure.llm.ChatMessage
import dev.assistant.infrastructure.mcp.McpTool
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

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

        var loopResult = runReadOnlyAgentLoop(
            question = question,
            searchResults = searchResults,
            availableTools = availableTools,
        ) ?: return noRelevantContextResult()

        if (loopResult.taskIntent == TASK_INTENT_CHANGE && !loopResult.previewReady) {
            val recoveryResults = prepareChangePreview(
                question = question,
                availableTools = availableTools,
                observations = loopResult.toolResults,
            )
            val combinedResults = loopResult.toolResults + recoveryResults

            loopResult = loopResult.copy(
                toolResults = combinedResults,
                previewReady = hasSuccessfulPreview(combinedResults),
            )
        }

        val relevantSearchResults = selectRelevantSearchResults(
            searchResults = searchResults,
            relevantChunkIds = loopResult.relevantChunkIds,
        )

        if (relevantSearchResults.isEmpty() && loopResult.toolResults.isEmpty()) {
            return noRelevantContextResult()
        }

        val changeProposal = buildChangeProposal(loopResult.toolResults)

        if (loopResult.taskIntent == TASK_INTENT_CHANGE && !loopResult.previewReady) {
            return previewFailureResult(loopResult.toolResults)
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
            maxTokens = ANSWER_MAX_TOKENS,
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
            changeProposal = changeProposal,
        )
    }

    fun applyChangeProposal(
        proposal: ProjectChangeProposal,
    ): ProjectChangeApplyResult {
        if (proposal.changes.isEmpty()) {
            return ProjectChangeApplyResult(
                allApplied = false,
                items = emptyList(),
                diff = "",
                diffTruncated = false,
            )
        }

        if (proposal.changes.any { it.diffTruncated }) {
            return ProjectChangeApplyResult(
                allApplied = false,
                items = proposal.changes.map { change ->
                    ProjectChangeApplyItem(
                        path = change.path,
                        applied = false,
                        message = "Применение запрещено: preview diff был обрезан",
                    )
                },
                diff = "",
                diffTruncated = true,
            )
        }

        val executionResults = toolExecutor.executeConfirmedChanges(proposal.changes)
        val items = proposal.changes.mapIndexed { index, change ->
            val result = executionResults.getOrNull(index)
            val applied = result?.isSuccessfulMutation() == true

            ProjectChangeApplyItem(
                path = change.path,
                applied = applied,
                message = if (applied) null else result?.failureMessage() ?: "Изменение не было выполнено",
            )
        }

        val appliedPaths = items
            .filter { it.applied }
            .map { it.path }

        val diffResults = if (appliedPaths.isEmpty()) {
            emptyList()
        } else {
            toolExecutor.execute(
                appliedPaths.map { path ->
                    AskToolCall(
                        name = PROJECT_GIT_DIFF_TOOL,
                        arguments = JsonObject(
                            mapOf(
                                "path" to JsonPrimitive(path),
                                "maxChars" to JsonPrimitive(POST_APPLY_DIFF_MAX_CHARS),
                            ),
                        ),
                    )
                },
            )
        }

        val diff = diffResults
            .mapNotNull { result -> result.payload?.resultObject()?.string("diff") }
            .filter { it.isNotBlank() }
            .joinToString(separator = "\n")

        val diffTruncated = diffResults.any { result ->
            result.payload
                ?.resultObject()
                ?.get("truncated")
                ?.jsonPrimitive
                ?.booleanOrNull == true
        }

        return ProjectChangeApplyResult(
            allApplied = items.isNotEmpty() && items.all { it.applied },
            items = items,
            diff = diff,
            diffTruncated = diffTruncated,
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
        var taskIntent: String? = null
        var totalToolCalls = 0

        repeat(MAX_AGENT_STEPS) {
            val previewReady = hasSuccessfulPreview(observations)
            val decision = decideToolUsage(
                question = question,
                searchResults = searchResults,
                availableTools = availableTools,
                observations = observations,
                fixedTaskIntent = taskIntent,
                previewReady = previewReady,
            )

            relevantChunkIds = decision.relevantChunkIds
            taskIntent = resolveTaskIntent(
                current = taskIntent,
                proposed = decision.taskIntent,
            )

            when (decision.action) {
                ACTION_FINISH,
                ACTION_ANSWER_WITH_CONTEXT -> {
                    if (taskIntent == TASK_INTENT_CHANGE && !previewReady) {
                        return@repeat
                    }

                    return AgentLoopResult(
                        relevantChunkIds = relevantChunkIds,
                        toolResults = observations.toList(),
                        taskIntent = taskIntent ?: TASK_INTENT_READ_ONLY,
                        previewReady = previewReady,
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
                                taskIntent = taskIntent ?: TASK_INTENT_READ_ONLY,
                                previewReady = hasSuccessfulPreview(it),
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
                                taskIntent = taskIntent ?: TASK_INTENT_READ_ONLY,
                                previewReady = hasSuccessfulPreview(it),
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
                            taskIntent = taskIntent ?: TASK_INTENT_READ_ONLY,
                            previewReady = hasSuccessfulPreview(it),
                        )
                    }
                }
            }
        }

        return if (observations.isNotEmpty() || relevantChunkIds.isNotEmpty()) {
            AgentLoopResult(
                relevantChunkIds = relevantChunkIds,
                toolResults = observations.toList(),
                taskIntent = taskIntent ?: TASK_INTENT_READ_ONLY,
                previewReady = hasSuccessfulPreview(observations),
            )
        } else {
            null
        }
    }

    private fun prepareChangePreview(
        question: String,
        availableTools: List<McpTool>,
        observations: List<ExecutedToolResult>,
    ): List<ExecutedToolResult> {
        val previewTools = availableTools.filter { it.name in PREVIEW_TOOL_NAMES }
        if (previewTools.isEmpty() || observations.isEmpty()) {
            return emptyList()
        }

        val toolsText = previewTools.joinToString(separator = "\n\n") { tool ->
            """
            TOOL
            name: ${tool.name}
            description: ${tool.description ?: "no description"}
            inputSchema:
            ${tool.inputSchema ?: "{}"}
            """.trimIndent()
        }

        val rawDecision = chatGateway.chat(
            messages = listOf(
                ChatMessage(
                    role = "system",
                    content = buildChangePreviewSystemPrompt(),
                ),
                ChatMessage(
                    role = "user",
                    content = """
                        USER GOAL:
                        $question

                        AVAILABLE PREVIEW TOOLS:
                        $toolsText

                        COMPLETED PROJECT RESEARCH:
                        ${formatToolResults(observations, "No project research is available.")}
                    """.trimIndent(),
                ),
            ),
            maxTokens = PREVIEW_PLANNER_MAX_TOKENS,
        )

        val decision = runCatching {
            toolDecisionParser.parse(rawDecision)
        }.getOrElse {
            return emptyList()
        }

        val previewCalls = decision.toolCalls
            .asSequence()
            .filter { it.name in PREVIEW_TOOL_NAMES }
            .distinctBy(::toolCallKey)
            .take(MAX_PREVIEW_TOOL_CALLS)
            .toList()

        return toolExecutor.execute(previewCalls)
    }

    private fun buildChangePreviewSystemPrompt(): String {
        return """
            Ты формируешь последний шаг изменения файлов после уже завершённого исследования проекта.

            Твоя единственная задача — вызвать одну или несколько AVAILABLE PREVIEW TOOLS и подготовить реальный unified diff без записи файлов.
            Не возвращай текстовый совет вместо tool call.
            Не вызывай поиск или чтение: используй только COMPLETED PROJECT RESEARCH.
            Сам выбери путь, имя и формат документа по соглашениям, найденным в проекте.
            Для изменения существующего большого файла предпочитай точечную замену подходящего блока, а не полную перезапись всего файла.
            Для нового документа используй preview создания файла.
            Не придумывай tool names. Arguments должны строго соответствовать inputSchema.
            Предлагаемое содержимое должно быть законченным, но компактным.

            Верни строго JSON без markdown:
            {
              "action": "call_tools",
              "taskIntent": "change",
              "reason": "какое изменение будет подготовлено",
              "relevantChunkIds": [],
              "toolCalls": [
                {
                  "name": "preview_tool_name",
                  "arguments": {}
                }
              ]
            }
        """.trimIndent()
    }

    private fun decideToolUsage(
        question: String,
        searchResults: List<RagSearchResult>,
        availableTools: List<McpTool>,
        observations: List<ExecutedToolResult>,
        fixedTaskIntent: String?,
        previewReady: Boolean,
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
                        fixedTaskIntent = fixedTaskIntent,
                        previewReady = previewReady,
                    ),
                ),
            ),
            maxTokens = PLANNER_MAX_TOKENS,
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
            - AVAILABLE SAFE MCP TOOLS с description и inputSchema
            - TOOL OBSERVATIONS от уже выполненных шагов

            Это многошаговый цикл. На каждом шаге выбери ровно одно действие:
            - call_tools: вызвать один или несколько безопасных tools без сохранения изменений и затем получить новые observations;
            - finish: данных уже достаточно, можно переходить к финальному ответу;
            - no_relevant_context: ни контекст, ни tools не позволяют обоснованно ответить.

            На первом шаге также классифицируй цель пользователя:
            - taskIntent = "read_only", если пользователь просит найти, объяснить, проверить или проанализировать;
            - taskIntent = "change", если пользователь просит создать, обновить, сгенерировать, задокументировать или иным способом изменить файл проекта.
            Если EXECUTION STATE уже содержит fixedTaskIntent, сохрани именно его на всех следующих шагах.

            Правила работы с retrieved context:
            - RETRIEVED SNAPSHOT CONTEXT содержит кандидатов, а не гарантированно релевантные источники.
            - Выбирай только chunks, которые напрямую помогают ответить на USER QUESTION.
            - Не выбирай chunk только потому, что он присутствует в top-K.
            - Для chunks, которые должны попасть в финальный ответ, верни точные chunkId в relevantChunkIds.
            - Если подходящих chunks нет, relevantChunkIds должен быть пустым.

            Правила многошаговой работы с файлами:
            - Пользователь формулирует цель, а не пошаговую инструкцию. Сам определи, какие безопасные действия нужны для результата.
            - Для задач вида "найди все места" сначала используй детерминированный точный поиск, а не RAG.
            - После поиска изучи TOOL OBSERVATIONS и прочитай только те найденные файлы, которые нужны для понимания результата. Не требуй от пользователя заранее указывать количество файлов.
            - Для создания или обновления документации сначала выясни по структуре проекта и существующим документам подходящее расположение, имя и формат файла.
            - Если пользователь не указал путь или имя нового документа, выбери их по соглашениям репозитория и объясни выбор в финальном ответе.
            - Новый документ должен быть законченным, но компактным: обычно до 1000 слов, если цель не требует большего объёма.
            - Не вызывай чтение файла с выдуманным путём: путь должен появиться в retrieved context или предыдущих observations.
            - Не повторяй тот же tool call с теми же arguments: такие вызовы будут отфильтрованы runtime-ом.
            - Если observation содержит truncated=true, не утверждай, что результат полный: сузь область поиска или явно сообщи о лимите.
            - Если observations уже достаточны, верни finish.
            - Реальные tools записи недоступны в этом цикле и не должны вызываться.
            - Если taskIntent = "change", сначала исследуй связанные файлы, затем используй доступную preview-capability, которая явно готовит diff без записи.
            - Для taskIntent = "change" нельзя завершать работу только текстовым советом или содержимым документа в answer. Результатом должен быть preview diff.
            - Пока EXECUTION STATE сообщает changePreviewReady=false, действие finish для taskIntent = "change" запрещено. Вызови следующий нужный tool.
            - Не вызывай preview-capability для taskIntent = "read_only".
            - После успешного preview изменения уже достаточно данных: верни finish.
            - Никогда не утверждай, что preview уже применён к проекту.

            Важное правило про авторитетность источников:
            - RETRIEVED SNAPSHOT CONTEXT подходит для проиндексированной реализации и документации.
            - Для точного текущего содержимого локальных файлов и полного поиска используй подходящий read-only MCP tool.
            - Для live-состояния GitHub используй подходящий GitHub read-only tool.

            Правила выбора tools:
            - Выбирай tools только из AVAILABLE SAFE MCP TOOLS.
            - Не придумывай tool names или capabilities.
            - Arguments формируй только по inputSchema выбранного tool-а.
            - Не вызывай tools "на всякий случай".
            - За один шаг вызывай только те tools, аргументы для которых уже известны.

            Верни строго JSON без markdown.

            Вызов tools:
            {
              "action": "call_tools",
              "taskIntent": "read_only_or_change",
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
              "taskIntent": "read_only_or_change",
              "reason": "почему данных уже достаточно",
              "relevantChunkIds": ["exact_chunk_id_if_needed"],
              "toolCalls": []
            }

            Нет релевантного контекста:
            {
              "action": "no_relevant_context",
              "taskIntent": "read_only_or_change",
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
        fixedTaskIntent: String?,
        previewReady: Boolean,
    ): String {
        val toolsText = if (availableTools.isEmpty()) {
            "No available safe MCP tools."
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

        val taskIntentState = fixedTaskIntent ?: "not_selected"

        return """
            EXECUTION STATE:
            fixedTaskIntent: $taskIntentState
            changePreviewReady: $previewReady

            USER QUESTION:
            $question

            AVAILABLE SAFE MCP TOOLS:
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

            Если MCP TOOL RESULTS содержат preview изменения файла:
            - это только предложение, файл ещё не изменён;
            - кратко объясни, что предлагается изменить и почему выбран такой путь/формат;
            - явно скажи, что изменения не применены;
            - не дублируй содержимое создаваемого документа или полный unified diff в answer: host выведет diff отдельно;
            - ответ должен быть компактным: не более 8 коротких абзацев.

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


    private fun buildChangeProposal(
        toolResults: List<ExecutedToolResult>,
    ): ProjectChangeProposal? {
        val changes = toolResults
            .mapNotNull(::parseChangePreview)
            .filter { it.changed }
            .distinctBy { it.operationId }

        return changes
            .takeIf { it.isNotEmpty() }
            ?.let(::ProjectChangeProposal)
    }

    private fun parseChangePreview(
        toolResult: ExecutedToolResult,
    ): ProjectChangePreview? {
        if (toolResult.toolName !in PREVIEW_TOOL_NAMES) {
            return null
        }

        val payload = toolResult.payload ?: return null
        val ok = payload["ok"]
            ?.jsonPrimitive
            ?.booleanOrNull
            ?: false

        if (!ok) {
            return null
        }

        val result = payload["result"]?.jsonObject ?: return null
        val operationId = result.string("operationId") ?: return null
        val path = result.string("path") ?: return null
        val applyTool = result.string("applyTool") ?: return null
        val applyArguments = result["applyArguments"] as? JsonObject ?: return null
        val changed = result["changed"]
            ?.jsonPrimitive
            ?.booleanOrNull
            ?: false
        val diff = result.string("diff").orEmpty()
        val diffTruncated = result["diffTruncated"]
            ?.jsonPrimitive
            ?.booleanOrNull
            ?: false
        val originalSha256 = (result["originalSha256"] as? JsonPrimitive)
            ?.contentOrNull

        return ProjectChangePreview(
            operationId = operationId,
            path = path,
            applyTool = applyTool,
            applyArguments = applyArguments,
            originalSha256 = originalSha256,
            changed = changed,
            diff = diff,
            diffTruncated = diffTruncated,
        )
    }

    private fun ExecutedToolResult.isSuccessfulMutation(): Boolean {
        val response = payload ?: return false
        val result = response.resultObject() ?: return false
        return response["ok"]
            ?.jsonPrimitive
            ?.booleanOrNull == true &&
            result["written"]
                ?.jsonPrimitive
                ?.booleanOrNull == true
    }

    private fun ExecutedToolResult.failureMessage(): String? {
        return payload
            ?.get("message")
            ?.jsonPrimitive
            ?.contentOrNull
            ?: content.takeIf { it.startsWith("Tool call failed:") || it.startsWith("Tool call blocked:") }
    }

    private fun JsonObject.resultObject(): JsonObject? {
        return this["result"] as? JsonObject
    }

    private fun JsonObject.string(name: String): String? {
        return (this[name] as? JsonPrimitive)?.contentOrNull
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

    private fun resolveTaskIntent(
        current: String?,
        proposed: String,
    ): String {
        if (current != null) {
            return current
        }

        return when (proposed) {
            TASK_INTENT_CHANGE -> TASK_INTENT_CHANGE
            else -> TASK_INTENT_READ_ONLY
        }
    }

    private fun hasSuccessfulPreview(
        toolResults: List<ExecutedToolResult>,
    ): Boolean {
        return toolResults.any { result ->
            result.toolName in PREVIEW_TOOL_NAMES &&
                result.payload
                    ?.get("ok")
                    ?.jsonPrimitive
                    ?.booleanOrNull == true
        }
    }

    private fun toolCallKey(call: AskToolCall): String {
        return "${call.name}:${call.arguments}"
    }

    private fun previewFailureResult(
        toolResults: List<ExecutedToolResult>,
    ): AskProjectResult {
        val failureMessage = toolResults
            .asReversed()
            .firstNotNullOfOrNull { result ->
                if (result.toolName !in PREVIEW_TOOL_NAMES) {
                    return@firstNotNullOfOrNull null
                }

                result.payload
                    ?.get("message")
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?: result.content.takeIf { it.startsWith("Tool call failed:") }
            }

        val answer = buildString {
            append("Не удалось подготовить безопасный preview изменения. Файлы проекта не изменены.")
            if (!failureMessage.isNullOrBlank()) {
                append(" Причина: ")
                append(failureMessage)
            }
        }

        return AskProjectResult(
            answer = answer,
            sources = emptyList(),
        )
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
        val taskIntent: String,
        val previewReady: Boolean,
    )

    private companion object {
        const val ACTION_CALL_TOOLS = "call_tools"
        const val ACTION_FINISH = "finish"
        const val ACTION_ANSWER_WITH_CONTEXT = "answer_with_context"
        const val ACTION_NO_RELEVANT_CONTEXT = "no_relevant_context"

        const val TASK_INTENT_READ_ONLY = "read_only"
        const val TASK_INTENT_CHANGE = "change"

        const val PLANNER_MAX_TOKENS = 6_000
        const val PREVIEW_PLANNER_MAX_TOKENS = 7_000
        const val ANSWER_MAX_TOKENS = 2_400
        const val POST_APPLY_DIFF_MAX_CHARS = 60_000

        const val PROJECT_GIT_DIFF_TOOL = "project_git_diff"

        const val MAX_AGENT_STEPS = 8
        const val MAX_TOTAL_TOOL_CALLS = 12
        const val MAX_PREVIEW_TOOL_CALLS = 2
        const val MAX_RAG_PREVIEW_CHUNKS = 5
        const val MAX_RAG_PREVIEW_CHARS = 700
        const val MAX_TOOL_RESULT_CHARS = 20_000
        const val MAX_TOOL_CONTEXT_CHARS = 100_000

        val PREVIEW_TOOL_NAMES = setOf(
            "project_preview_write_file",
            "project_preview_replace_in_file",
        )
    }
}

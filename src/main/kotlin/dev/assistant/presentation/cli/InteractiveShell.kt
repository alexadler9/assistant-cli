package dev.assistant.presentation.cli

import dev.assistant.application.ask.AskProjectUseCase
import dev.assistant.application.ask.ProjectAssistantSource
import dev.assistant.application.ask.ProjectChangeApplyResult
import dev.assistant.application.ask.ProjectChangeProposal
import dev.assistant.application.status.StatusUseCase
import dev.assistant.application.sync.SyncUseCase
import dev.assistant.config.AppConfig
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class InteractiveShell(
    private val config: AppConfig,
    private val statusUseCase: StatusUseCase,
    private val syncUseCase: SyncUseCase,
    private val askProjectUseCase: AskProjectUseCase,
) {

    fun start() {
        println("Assistant CLI")
        println("Repository: ${config.repository.owner}/${config.repository.name}")
        println("Ref: ${config.repository.ref}")
        println("Введите /commands, чтобы посмотреть доступные команды")
        println("Введите /exit, чтобы завершить работу")
        println()

        var pendingProposal: ProjectChangeProposal? = null

        while (true) {
            print("> ")

            val input = readlnOrNull()
                ?.trim()
                .orEmpty()

            if (input.isBlank()) {
                continue
            }

            val pending = pendingProposal
            if (pending != null) {
                when (input.lowercase()) {
                    "да", "yes", "y" -> {
                        applyPendingProposal(pending)
                        pendingProposal = null
                        continue
                    }

                    "нет", "no", "n" -> {
                        pendingProposal = null
                        println("Предложение отменено. Файлы проекта не изменены.")
                        continue
                    }

                    else -> {
                        pendingProposal = null
                        println("Предыдущее предложение отменено: получена новая команда.")
                    }
                }
            } else if (input.lowercase() in CONFIRMATION_WORDS) {
                println("Нет ожидающих изменений для применения.")
                continue
            }

            when {
                input == "/exit" -> {
                    println("Bye")
                    return
                }

                input == "/commands" -> {
                    printShellHelp()
                }

                input == "/config" -> {
                    printConfig()
                }

                input == "/status" -> {
                    printStatus()
                }

                input == "/sync" -> {
                    syncRepository()
                }

                input.startsWith("/ask ") -> {
                    val question = input.removePrefix("/ask ").trim()
                    pendingProposal = handleAsk(question)
                }

                else -> {
                    pendingProposal = handleAsk(input)
                }
            }
        }
    }

    private fun printShellHelp() {
        println(
            """
            Доступные команды:
              <текст задачи>    Задать задачу ассистенту
              /ask <вопрос>     Задать вопрос о целевом проекте
              /config           Показать загруженную конфигурацию
              /status           Проверить конфиг, токены, storage и MCP-настройки
              /commands         Показать список команд
              /sync             Синхронизировать репозиторий и сохранить snapshot/index
              /exit             Завершить работу
            """.trimIndent()
        )
    }

    private fun printConfig() {
        println("Config: ${config.configPath}")
        println("Repository: ${config.repository.provider}:${config.repository.owner}/${config.repository.name}")
        println("Ref: ${config.repository.ref}")
        println("Local project: ${config.localProjectPath ?: "not configured"}")
        println("Storage: ${config.storagePath}")
        println("Sync mode: ${config.sync.mode}")
        println("MCP servers: ${config.mcp.servers.keys.joinToString()}")
        println("LLM: ${config.llm.provider} / ${config.llm.model} / ${config.llm.baseUrl}")
        println("LLM API key env: ${config.llm.apiKeyEnv}")
        println("Embeddings: ${config.embeddings.provider} / ${config.embeddings.model} / ${config.embeddings.baseUrl}")
    }

    private fun printStatus() {
        runCatching {
            statusUseCase.load()
        }.onSuccess { report ->
            println("Repository: ${report.repositoryProvider}:${report.repository}")
            println("Configured ref: ${report.configuredRef}")
            println("Default branch: ${report.defaultBranch ?: "unknown"}")
            println("Resolved branch: ${report.resolvedBranch ?: "unknown"}")
            println("Commit SHA: ${report.commitSha ?: "unknown"}")
            println("Storage: ${report.storagePath}")
            println()

            println("MCP github: ${if (report.githubMcpConnected) "connected" else "not connected"}")
            println("MCP transport: ${report.githubMcpTransport}")
            println("MCP tools count: ${report.githubMcpToolsCount}")
            println("MCP tools: ${report.githubMcpTools.joinToString()}")
            println("GITHUB_TOKEN: ${presentMissing(report.githubTokenPresent)}")
            println()

            println("LLM: ${report.llmProvider} / ${report.llmModel}")
            println("LLM base URL: ${report.llmBaseUrl}")
            println("${report.llmApiKeyEnv}: ${presentMissing(report.llmApiKeyPresent)}")
            println()

            println("Embeddings: ${report.embeddingsProvider} / ${report.embeddingsModel}")
            println("Embeddings base URL: ${report.embeddingsBaseUrl}")
        }.onFailure { error ->
            println("Status check failed: ${error.message}")
        }
    }

    private fun handleAsk(question: String): ProjectChangeProposal? {
        if (question.isBlank()) {
            println("Question is empty")
            return null
        }

        return runCatching {
            runWithProgressMessage("Агент думает") {
                askProjectUseCase.ask(question)
            }
        }.fold(
            onSuccess = { result ->
                println("Ответ:")
                println(result.answer)

                if (result.sources.isNotEmpty()) {
                    println()
                    println("Источники:")

                    result.sources.forEach { source ->
                        println("- ${formatSource(source)}")
                    }
                }

                result.changeProposal?.let { proposal ->
                    println()
                    println("Предлагаемые изменения (не применены):")

                    proposal.changes.forEachIndexed { index, change ->
                        println()
                        println("${index + 1}. ${change.path}")

                        if (change.diff.isBlank()) {
                            println("Изменений нет")
                        } else {
                            println(change.diff.trimEnd())
                        }

                        if (change.diffTruncated) {
                            println("[diff обрезан по лимиту]")
                        }
                    }

                    println()
                    println("Применить эти изменения? Введите: да / нет")
                }

                result.changeProposal
            },
            onFailure = { error ->
                println("Ask failed: ${error.message}")
                null
            },
        )
    }

    private fun applyPendingProposal(proposal: ProjectChangeProposal) {
        val result = runCatching {
            runWithProgressMessage("Применяю изменения") {
                askProjectUseCase.applyChangeProposal(proposal)
            }
        }.getOrElse { error ->
            println("Не удалось применить изменения: ${error.message}")
            return
        }

        printApplyResult(result)
    }

    private fun printApplyResult(result: ProjectChangeApplyResult) {
        println(if (result.allApplied) "Изменения применены:" else "Результат применения изменений:")

        result.items.forEach { item ->
            val status = if (item.applied) "применено" else "не применено"
            val details = item.message?.let { ": $it" }.orEmpty()
            println("- ${item.path}: $status$details")
        }

        if (result.diff.isNotBlank()) {
            println()
            println("Итоговый git diff:")
            println(result.diff.trimEnd())
        }

        if (result.diffTruncated) {
            println("[итоговый diff обрезан по лимиту]")
        }
    }

    private fun syncRepository() {
        println("Sync started...")

        runCatching {
            syncUseCase.sync()
        }.onSuccess { report ->
            println("Sync completed")
            println("Repository: ${report.repository}")
            println("Ref: ${report.ref}")
            println("Commit SHA: ${report.commitSha ?: "unknown"}")
            println("Remote files: ${report.totalRemoteFiles}")
            println("Matched files: ${report.matchedFiles}")
            println("Saved documents: ${report.savedDocuments}")
            println("Skipped files: ${report.skippedFiles}")
            println("Storage: ${report.storagePath}")
            println("Chunks: ${report.chunks}")
            println("Indexed chunks: ${report.indexedChunks}")
            println("Chunks file: ${report.chunksPath}")
            println("RAG index: ${report.indexPath}")
        }.onFailure { error ->
            println("Sync failed: ${error.message}")
        }
    }

    private fun presentMissing(value: Boolean): String {
        return if (value) "present" else "missing"
    }

    private fun formatSource(source: ProjectAssistantSource): String {
        val title = source.title ?: fallbackSourceTitle(source)

        return if (source.url != null) {
            "$title\n  ${source.url}"
        } else {
            title
        }
    }

    private fun fallbackSourceTitle(source: ProjectAssistantSource): String {
        if (source.type == "mcp") {
            val tool = source.tool ?: "mcp"
            return "MCP $tool: ${source.path}"
        }

        if (source.startLine != null && source.endLine != null) {
            return "${source.path}:${source.startLine}-${source.endLine}"
        }

        return source.path
    }

    private fun <T> runWithProgressMessage(
        message: String,
        block: () -> T,
    ): T {
        val running = AtomicBoolean(true)

        val progressThread = thread(
            name = "cli-progress",
            isDaemon = true,
        ) {
            var dots = 0

            while (running.get()) {
                val dotsText = ".".repeat(dots)
                val padding = " ".repeat(3 - dots)

                print("\r$message$dotsText$padding")
                System.out.flush()

                Thread.sleep(PROGRESS_FRAME_DELAY_MS)

                dots = (dots + 1) % 4
            }
        }

        return try {
            block()
        } finally {
            running.set(false)
            progressThread.join(PROGRESS_THREAD_JOIN_TIMEOUT_MS)
            clearCurrentConsoleLine()
        }
    }

    private fun clearCurrentConsoleLine() {
        print("\r")
        print(" ".repeat(CONSOLE_LINE_CLEAR_WIDTH))
        print("\r")
        System.out.flush()
    }

    private companion object {
        const val PROGRESS_FRAME_DELAY_MS = 350L
        const val PROGRESS_THREAD_JOIN_TIMEOUT_MS = 1_000L
        const val CONSOLE_LINE_CLEAR_WIDTH = 140

        val CONFIRMATION_WORDS = setOf(
            "да", "yes", "y",
            "нет", "no", "n",
        )
    }
}
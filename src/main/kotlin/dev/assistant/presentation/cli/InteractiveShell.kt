package dev.assistant.presentation.cli

import dev.assistant.application.status.StatusUseCase
import dev.assistant.application.sync.SyncUseCase
import dev.assistant.config.AppConfig

class InteractiveShell(
    private val config: AppConfig,
    private val statusUseCase: StatusUseCase,
    private val syncUseCase: SyncUseCase,
) {

    fun start() {
        println("Assistant CLI")
        println("Repository: ${config.repository.owner}/${config.repository.name}")
        println("Ref: ${config.repository.ref}")
        println("Введите /commands, чтобы посмотреть доступные команды")
        println("Введите /exit, чтобы завершить работу")
        println()

        while (true) {
            print("> ")

            val input = readlnOrNull()
                ?.trim()
                .orEmpty()

            if (input.isBlank()) {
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
                    handleAsk(question)
                }

                else -> {
                    println("Неизвестная команда. Введите /commands")
                }
            }
        }
    }

    private fun printShellHelp() {
        println(
            """
            Доступные команды:
              /ask <вопрос>     Задать вопрос о целевом проекте
              /config           Показать загруженную конфигурацию
              /status           Проверить конфиг, токены, storage и MCP-настройки
              /commands         Показать список команд
              /sync             Синхронизировать репозиторий и сохранить snapshot
              /exit             Завершить работу
            """.trimIndent()
        )
    }

    private fun printConfig() {
        println("Config: ${config.configPath}")
        println("Repository: ${config.repository.provider}:${config.repository.owner}/${config.repository.name}")
        println("Ref: ${config.repository.ref}")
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

    private fun presentMissing(value: Boolean): String {
        return if (value) "present" else "missing"
    }

    private fun handleAsk(question: String) {
        if (question.isBlank()) {
            println("Question is empty")
            return
        }

        println("Developer assistant is not connected yet")
        println("Question: $question")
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
        }.onFailure { error ->
            println("Sync failed: ${error.message}")
        }
    }
}
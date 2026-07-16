package dev.assistant.presentation.cli

import dev.assistant.config.AppConfig

class InteractiveShell(
    private val config: AppConfig,
) {

    fun start() {
        println("Assistant CLI")
        println("Целевой проект: ${config.targetProjectPath}")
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
                    println("Bye.")
                    return
                }

                input == "/commands" -> {
                    printShellHelp()
                }

                input == "/config" -> {
                    printConfig()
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
              /commands         Показать список команд
              /exit             Завершить работу
            """.trimIndent()
        )
    }

    private fun printConfig() {
        println("Config: ${config.configPath}")
        println("Target project: ${config.targetProjectPath}")
        println("RAG index: ${config.ragIndexPath}")
        println("Reports: ${config.reportsPath}")
        println("LLM: ${config.llm.provider} / ${config.llm.model} / ${config.llm.baseUrl}")
        println("Embeddings: ${config.embeddings.provider} / ${config.embeddings.model} / ${config.embeddings.baseUrl}")
    }

    private fun handleAsk(question: String) {
        if (question.isBlank()) {
            println("Question is empty")
            return
        }

        println("Developer assistant is not connected yet")
        println("Question: $question")
    }
}
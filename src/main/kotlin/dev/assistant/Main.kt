package dev.assistant

import dev.assistant.application.status.StatusUseCase
import dev.assistant.application.sync.SyncUseCase
import dev.assistant.config.AssistantConfigLoader
import dev.assistant.infrastructure.mcp.McpClientFactory
import dev.assistant.infrastructure.storage.FileRepositorySnapshotStorage
import dev.assistant.presentation.cli.InteractiveShell
import java.nio.file.Path

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--help" || args.firstOrNull() == "help") {
        printHelp()
        return
    }

    val configPath = resolveConfigPath(args)
    val config = AssistantConfigLoader().load(configPath)

    val statusUseCase = StatusUseCase(config)

    val mcpClientFactory = McpClientFactory()
    val snapshotStorage = FileRepositorySnapshotStorage(config)
    val syncUseCase = SyncUseCase(
        config = config,
        mcpClientFactory = mcpClientFactory,
        snapshotStorage = snapshotStorage,
    )

    if (args.isEmpty()) {
        InteractiveShell(
            config = config,
            statusUseCase = statusUseCase,
            syncUseCase = syncUseCase,
        ).start()
        return
    }

    when (val command = args.first()) {
        "config" -> {
            println("Config: ${config.configPath}")
            println("Repository: ${config.repository.provider}:${config.repository.owner}/${config.repository.name}")
            println("Ref: ${config.repository.ref}")
            println("Storage: ${config.storagePath}")
            println("MCP servers: ${config.mcp.servers.keys.joinToString()}")
            println("LLM: ${config.llm.provider} / ${config.llm.model}")
            println("Embeddings: ${config.embeddings.provider} / ${config.embeddings.model}")
        }

        else -> {
            println("Неизвестная команда: $command")
            printHelp()
        }
    }
}

private fun resolveConfigPath(
    args: Array<String>,
): Path {
    val configArg = args.firstOrNull { it.startsWith("--config=") }

    if (configArg != null) {
        return Path.of(configArg.substringAfter("="))
    }

    val configIndex = args.indexOf("--config")

    if (configIndex != -1 && configIndex + 1 < args.size) {
        return Path.of(args[configIndex + 1])
    }

    return Path.of("assistant.config.json")
}

private fun printHelp() {
    println(
        """
        Assistant CLI
        
        Запуск:
          assistant-cli                  Открыть интерактивный режим
          assistant-cli config           Показать загруженный конфиг
          assistant-cli --config <path>  Использовать другой config-файл

        Интерактивные команды:
          /ask <вопрос>     Задать вопрос о целевом проекте
          /config           Показать загруженную конфигурацию
          /commands         Показать список команд
          /exit             Завершить работу
        """.trimIndent()
    )
}
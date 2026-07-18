package dev.assistant

import dev.assistant.application.ask.AskProjectUseCase
import dev.assistant.application.ask.AskToolDecisionParser
import dev.assistant.application.ask.GitHubSourceLinkBuilder
import dev.assistant.application.ask.McpProjectToolExecutor
import dev.assistant.application.ask.ProjectAssistantAnswerParser
import dev.assistant.application.rag.FixedSizeChunker
import dev.assistant.application.rag.RagSearcher
import dev.assistant.application.review.LlmPullRequestReviewGenerator
import dev.assistant.application.review.PullRequestReviewAnswerParser
import dev.assistant.application.review.ReviewCommandParser
import dev.assistant.application.review.ReviewPullRequestUseCase
import dev.assistant.application.status.StatusUseCase
import dev.assistant.application.support.LlmSupportAnswerGenerator
import dev.assistant.application.support.SupportAnswerIssueCommandParser
import dev.assistant.application.support.SupportAnswerIssueUseCase
import dev.assistant.application.sync.SyncUseCase
import dev.assistant.config.AssistantConfigLoader
import dev.assistant.infrastructure.embedding.OllamaEmbeddingGateway
import dev.assistant.infrastructure.github.McpPullRequestGateway
import dev.assistant.infrastructure.github.McpPullRequestReviewPublisher
import dev.assistant.infrastructure.github.McpSupportIssueAnswerPublisher
import dev.assistant.infrastructure.github.McpSupportIssueGateway
import dev.assistant.infrastructure.llm.DeepSeekChatGateway
import dev.assistant.infrastructure.mcp.McpClientFactory
import dev.assistant.infrastructure.storage.FileRagIndexReader
import dev.assistant.infrastructure.storage.FileRagIndexStorage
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
    val ragIndexStorage = FileRagIndexStorage()
    val embeddingGateway = OllamaEmbeddingGateway(
        baseUrl = config.embeddings.baseUrl,
        model = config.embeddings.model,
    )
    val syncUseCase = SyncUseCase(
        config = config,
        mcpClientFactory = mcpClientFactory,
        snapshotStorage = snapshotStorage,
        chunker = FixedSizeChunker(),
        embeddingGateway = embeddingGateway,
        ragIndexStorage = ragIndexStorage,
    )

    val ragIndexReader = FileRagIndexReader(config)
    val ragSearcher = RagSearcher(
        embeddingGateway = embeddingGateway,
        indexReader = ragIndexReader,
    )
    val deepSeekApiKey = System.getenv(config.llm.apiKeyEnv)
        ?: error("${config.llm.apiKeyEnv} is not set")
    val chatGateway = DeepSeekChatGateway(
        baseUrl = config.llm.baseUrl,
        model = config.llm.model,
        apiKey = deepSeekApiKey,
    )
    val sourceLinkBuilder = GitHubSourceLinkBuilder(config)

    val projectToolExecutor = McpProjectToolExecutor(
        config = config,
        mcpClientFactory = mcpClientFactory,
        sourceLinkBuilder = sourceLinkBuilder,
    )
    val askProjectUseCase = AskProjectUseCase(
        ragSearcher = ragSearcher,
        chatGateway = chatGateway,
        answerParser = ProjectAssistantAnswerParser(),
        toolDecisionParser = AskToolDecisionParser(),
        toolExecutor = projectToolExecutor,
        sourceLinkBuilder = sourceLinkBuilder,
    )

    val reviewCommandParser = ReviewCommandParser()
    val pullRequestGateway = McpPullRequestGateway(
        config = config,
        mcpClientFactory = mcpClientFactory,
    )
    val reviewGenerator = LlmPullRequestReviewGenerator(
        chatGateway = chatGateway,
        parser = PullRequestReviewAnswerParser(),
    )
    val reviewPublisher = McpPullRequestReviewPublisher(
        config = config,
        mcpClientFactory = mcpClientFactory,
    )
    val reviewPullRequestUseCase = ReviewPullRequestUseCase(
        pullRequestGateway = pullRequestGateway,
        ragSearcher = ragSearcher,
        reviewGenerator = reviewGenerator,
        reviewPublisher = reviewPublisher,
    )

    val supportAnswerIssueCommandParser = SupportAnswerIssueCommandParser()
    val supportIssueGateway = McpSupportIssueGateway(
        config = config,
        mcpClientFactory = mcpClientFactory,
    )
    val supportAnswerGenerator = LlmSupportAnswerGenerator(
        chatGateway = chatGateway,
    )
    val supportIssueAnswerPublisher = McpSupportIssueAnswerPublisher(
        config = config,
        mcpClientFactory = mcpClientFactory,
    )
    val supportAnswerIssueUseCase = SupportAnswerIssueUseCase(
        issueGateway = supportIssueGateway,
        ragSearcher = ragSearcher,
        answerGenerator = supportAnswerGenerator,
        answerPublisher = supportIssueAnswerPublisher,
    )

    if (args.isEmpty()) {
        InteractiveShell(
            config = config,
            statusUseCase = statusUseCase,
            syncUseCase = syncUseCase,
            askProjectUseCase = askProjectUseCase,
        ).start()
        return
    }

    when (val command = args.first()) {
        "config" -> {
            println("Config: ${config.configPath}")
            println("Repository: ${config.repository.provider}:${config.repository.owner}/${config.repository.name}")
            println("Ref: ${config.repository.ref}")
            println("Local project: ${config.localProjectPath ?: "not configured"}")
            println("Storage: ${config.storagePath}")
            println("MCP servers: ${config.mcp.servers.keys.joinToString()}")
            println("LLM: ${config.llm.provider} / ${config.llm.model}")
            println("Embeddings: ${config.embeddings.provider} / ${config.embeddings.model}")
        }

        "index-repository", "sync" -> {
            val report = syncUseCase.sync()

            println("Index completed")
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
        }

        "review-pr" -> {
            val options = reviewCommandParser.parse(args.drop(1))
            val result = reviewPullRequestUseCase.review(options)

            println("PR review")
            println("Pull request: #${result.pullRequestNumber} ${result.title}")
            println("State: ${result.state}")
            println("URL: ${result.url ?: "unknown"}")
            println("Author: ${result.author ?: "unknown"}")
            println("Branches: ${result.baseRef ?: "unknown"} <- ${result.headRef ?: "unknown"}")
            println("Changed files: ${result.changedFilesCount}")
            println("Additions: ${result.additions ?: "unknown"}")
            println("Deletions: ${result.deletions ?: "unknown"}")
            println("Diff chars: ${result.diffChars}")
            println("Mode: ${if (result.publish) "publish" else "dry-run"}")

            println()
            println("Files:")

            if (result.files.isEmpty()) {
                println("- none")
            } else {
                result.files.take(30).forEach { file ->
                    val status = file.status ?: "unknown"
                    val additions = file.additions ?: 0
                    val deletions = file.deletions ?: 0
                    println("- ${file.path} [$status, +$additions/-$deletions]")
                }

                if (result.files.size > 30) {
                    println("- ...and ${result.files.size - 30} more")
                }
            }

            println()
            println("RAG context:")
            println("Chunks: ${result.ragContext.size}")

            if (result.ragContext.isEmpty()) {
                println("- none")
            } else {
                result.ragContext.forEach { source ->
                    val lines = if (source.startLine != null && source.endLine != null) {
                        ":${source.startLine}-${source.endLine}"
                    } else {
                        ""
                    }

                    println("- ${source.path}$lines score=${"%.4f".format(source.score)}")
                }
            }

            println()
            println(result.reviewMarkdown)

            println()
            println(result.message)
        }

        "support-answer-issue" -> {
            val options = supportAnswerIssueCommandParser.parse(args.drop(1))
            val result = supportAnswerIssueUseCase.answer(options)

            println("Support issue")
            println("Issue: #${result.issue.number} ${result.issue.title}")
            println("State: ${result.issue.state}")
            println("URL: ${result.issue.url ?: "unknown"}")
            println("Author: ${result.issue.author ?: "unknown"}")
            println("Labels: ${if (result.issue.labels.isEmpty()) "none" else result.issue.labels.joinToString()}")
            println("Comments: ${result.comments.size}")
            println()
            println("Body:")
            println(result.issue.body.trim().ifBlank { "<empty>" })

            val lastComment = result.comments.lastOrNull()
            if (lastComment != null) {
                println()
                println("Last comment by ${lastComment.author ?: "unknown"}:")
                println(lastComment.body.trim().ifBlank { "<empty>" })
            }

            println()
            println("Generated answer:")
            println(result.answerMarkdown)

            println()
            if (result.published) {
                println("Published: yes")
                println("Comment URL: ${result.commentUrl ?: "unknown"}")
            } else {
                println("Published: no")
            }

            println()
            println(result.message)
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
          assistant-cli                                         Открыть интерактивный режим
          assistant-cli config                                  Показать загруженный конфиг
          assistant-cli --config <path>                         Использовать другой config-файл
          assistant-cli index-repository                        Построить snapshot репозитория и RAG index
          assistant-cli review-pr --number <number> --dry-run   Проанализировать PR без публикации ревью
          assistant-cli review-pr --number <number> --publish   Проанализировать PR и опубликовать ревью
          assistant-cli support-answer-issue --number <number> --dry-run     Сгенерировать ответ поддержки без публикации
          assistant-cli support-answer-issue --number <number> --publish     Сгенерировать и опубликовать ответ в GitHub Issue
          
        Интерактивные команды:
          /ask <вопрос>     Задать вопрос о целевом проекте
          /config           Показать загруженную конфигурацию
          /commands         Показать список команд
          /exit             Завершить работу
        """.trimIndent()
    )
}
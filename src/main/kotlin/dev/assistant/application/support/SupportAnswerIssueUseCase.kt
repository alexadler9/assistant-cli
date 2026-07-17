package dev.assistant.application.support

import dev.assistant.application.rag.RagSearcher

data class SupportAnswerIssueResult(
    val issue: SupportIssue,
    val comments: List<SupportIssueComment>,
    val ragContext: List<SupportRagContextSource>,
    val generatedAnswer: GeneratedSupportAnswer,
    val answerMarkdown: String,
    val message: String,
)

class SupportAnswerIssueUseCase(
    private val issueGateway: SupportIssueGateway,
    private val ragSearcher: RagSearcher,
    private val answerGenerator: SupportAnswerGenerator,
    private val contextQueryBuilder: SupportContextQueryBuilder = SupportContextQueryBuilder(),
) {

    fun answer(options: SupportAnswerIssueCommandOptions): SupportAnswerIssueResult {
        val context = issueGateway.load(options.issueNumber)

        if (context.issue.isPullRequest) {
            error("Issue #${options.issueNumber} is a pull request, not a support issue")
        }

        val contextQuery = contextQueryBuilder.build(context)

        val ragContext = ragSearcher
            .search(contextQuery)
            .take(8)
            .map { chunk ->
                chunk.indexedChunk.chunk
            }
            .map { chunk ->
                SupportRagContextSource(
                    path = chunk.sourcePath,
                    chunkId = chunk.id,
                    startLine = chunk.startLine,
                    endLine = chunk.endLine,
                    preview = chunk.text.take(500),
                )
            }

        val generatedAnswer = answerGenerator.generate(
            context = context,
            ragContext = ragContext,
        )

        return SupportAnswerIssueResult(
            issue = context.issue,
            comments = context.comments,
            ragContext = ragContext,
            generatedAnswer = generatedAnswer,
            answerMarkdown = generatedAnswer.toMarkdown(),
            message = "Support answer generated",
        )
    }
}
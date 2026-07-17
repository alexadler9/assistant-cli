package dev.assistant.application.support

import dev.assistant.application.rag.RagSearcher

data class SupportAnswerIssueResult(
    val issue: SupportIssue,
    val comments: List<SupportIssueComment>,
    val ragContext: List<SupportRagContextSource>,
    val generatedAnswer: GeneratedSupportAnswer,
    val answerMarkdown: String,
    val publish: Boolean,
    val dryRun: Boolean,
    val published: Boolean,
    val commentUrl: String?,
    val message: String,
)

class SupportAnswerIssueUseCase(
    private val issueGateway: SupportIssueGateway,
    private val ragSearcher: RagSearcher,
    private val answerGenerator: SupportAnswerGenerator,
    private val answerPublisher: SupportIssueAnswerPublisher,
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

        val answerMarkdown = generatedAnswer.toMarkdown()

        val publishResult = if (options.publish) {
            answerPublisher.publish(
                issueNumber = context.issue.number,
                body = answerMarkdown,
            )
        } else {
            null
        }

        return SupportAnswerIssueResult(
            issue = context.issue,
            comments = context.comments,
            ragContext = ragContext,
            generatedAnswer = generatedAnswer,
            answerMarkdown = answerMarkdown,
            publish = options.publish,
            dryRun = options.dryRun,
            published = publishResult != null,
            commentUrl = publishResult?.commentUrl,
            message = if (publishResult != null) {
                "Support answer generated and published"
            } else {
                "Support answer generated"
            },
        )
    }
}
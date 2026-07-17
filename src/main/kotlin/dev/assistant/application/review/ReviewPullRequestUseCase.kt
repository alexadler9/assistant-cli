package dev.assistant.application.review

import dev.assistant.application.rag.RagSearcher

class ReviewPullRequestUseCase(
    private val pullRequestGateway: PullRequestGateway,
    private val ragSearcher: RagSearcher,
    private val reviewGenerator: PullRequestReviewGenerator,
    private val reviewPublisher: PullRequestReviewPublisher,
    private val contextQueryBuilder: ReviewContextQueryBuilder = ReviewContextQueryBuilder(),
) {

    fun review(options: ReviewCommandOptions): ReviewPullRequestResult {
        val input = pullRequestGateway.load(options.pullRequestNumber)

        val contextQuery = contextQueryBuilder.build(input)

        val ragContext = ragSearcher.search(contextQuery)
            .take(MAX_RAG_CONTEXT_CHUNKS)
            .map { result ->
                val chunk = result.indexedChunk.chunk

                ReviewRagContextSource(
                    path = chunk.sourcePath,
                    chunkId = chunk.id,
                    startLine = chunk.startLine,
                    endLine = chunk.endLine,
                    score = result.score,
                    preview = chunk.text.take(RAG_PREVIEW_CHARS),
                )
            }

        val review = reviewGenerator.generate(
            input = input,
            ragContext = ragContext,
        )

        val publishResult = if (options.publish) {
            reviewPublisher.publish(
                pullRequestNumber = input.pullRequest.number,
                body = review.toMarkdown(),
            )
        } else {
            null
        }

        return ReviewPullRequestResult(
            pullRequestNumber = input.pullRequest.number,
            title = input.pullRequest.title,
            state = input.pullRequest.state,
            url = input.pullRequest.url,
            author = input.pullRequest.author,
            headRef = input.pullRequest.headRef,
            baseRef = input.pullRequest.baseRef,
            changedFilesCount = input.changedFiles.size,
            additions = input.pullRequest.additions,
            deletions = input.pullRequest.deletions,
            diffChars = input.diff.length,
            files = input.changedFiles,
            ragContext = ragContext,
            review = review,
            reviewMarkdown = review.toMarkdown(),
            publish = options.publish,
            dryRun = options.dryRun,
            published = publishResult != null,
            commentUrl = publishResult?.commentUrl,
            message = if (publishResult != null) {
                "PR data loaded through MCP. RAG context loaded. Review generated and published"
            } else {
                "PR data loaded through MCP. RAG context loaded. Review generated"
            },
        )
    }

    private companion object {
        const val MAX_RAG_CONTEXT_CHUNKS = 8
        const val RAG_PREVIEW_CHARS = 350
    }
}

data class ReviewPullRequestResult(
    val pullRequestNumber: Int,
    val title: String,
    val state: String,
    val url: String?,
    val author: String?,
    val headRef: String?,
    val baseRef: String?,
    val changedFilesCount: Int,
    val additions: Int?,
    val deletions: Int?,
    val diffChars: Int,
    val files: List<PullRequestChangedFile>,
    val ragContext: List<ReviewRagContextSource>,
    val review: GeneratedPullRequestReview,
    val reviewMarkdown: String,
    val publish: Boolean,
    val dryRun: Boolean,
    val published: Boolean,
    val commentUrl: String?,
    val message: String,
)
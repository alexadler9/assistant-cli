package dev.assistant.application.review

import dev.assistant.application.rag.RagSearcher

class ReviewPullRequestUseCase(
    private val pullRequestGateway: PullRequestGateway,
    private val ragSearcher: RagSearcher,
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
            publish = options.publish,
            dryRun = options.dryRun,
            message = "PR data loaded through MCP. RAG context loaded. Review generation is not connected yet",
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
    val publish: Boolean,
    val dryRun: Boolean,
    val message: String,
)
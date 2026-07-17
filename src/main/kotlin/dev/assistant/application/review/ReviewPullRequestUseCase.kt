package dev.assistant.application.review

class ReviewPullRequestUseCase(
    private val pullRequestGateway: PullRequestGateway,
) {

    fun review(options: ReviewCommandOptions): ReviewPullRequestResult {
        val input = pullRequestGateway.load(options.pullRequestNumber)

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
            publish = options.publish,
            dryRun = options.dryRun,
            message = "PR data loaded through MCP. Review generation is not connected yet.",
        )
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
    val publish: Boolean,
    val dryRun: Boolean,
    val message: String,
)
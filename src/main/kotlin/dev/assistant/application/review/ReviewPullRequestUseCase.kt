package dev.assistant.application.review

class ReviewPullRequestUseCase {

    fun review(options: ReviewCommandOptions): ReviewPullRequestResult {
        return ReviewPullRequestResult(
            pullRequestNumber = options.pullRequestNumber,
            publish = options.publish,
            dryRun = options.dryRun,
            message = "PR review pipeline is not connected yet",
        )
    }
}

data class ReviewPullRequestResult(
    val pullRequestNumber: Int,
    val publish: Boolean,
    val dryRun: Boolean,
    val message: String,
)
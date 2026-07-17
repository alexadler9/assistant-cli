package dev.assistant.application.review

interface PullRequestReviewPublisher {

    fun publish(
        pullRequestNumber: Int,
        body: String,
    ): PullRequestReviewPublishResult
}

data class PullRequestReviewPublishResult(
    val commentUrl: String?,
)
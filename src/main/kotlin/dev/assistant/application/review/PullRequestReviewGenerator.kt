package dev.assistant.application.review

interface PullRequestReviewGenerator {

    fun generate(
        input: PullRequestReviewInput,
        ragContext: List<ReviewRagContextSource>,
    ): GeneratedPullRequestReview
}
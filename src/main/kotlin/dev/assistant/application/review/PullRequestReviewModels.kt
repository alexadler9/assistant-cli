package dev.assistant.application.review

data class PullRequestReviewInput(
    val pullRequest: PullRequestInfo,
    val changedFiles: List<PullRequestChangedFile>,
    val diff: String,
)

data class PullRequestInfo(
    val number: Int,
    val title: String,
    val state: String,
    val url: String?,
    val author: String?,
    val headRef: String?,
    val baseRef: String?,
    val changedFiles: Int?,
    val additions: Int?,
    val deletions: Int?,
)

data class PullRequestChangedFile(
    val path: String,
    val status: String?,
    val additions: Int?,
    val deletions: Int?,
    val changes: Int?,
    val patch: String?,
)

data class ReviewRagContextSource(
    val path: String,
    val chunkId: String,
    val startLine: Int?,
    val endLine: Int?,
    val score: Double,
    val preview: String,
)

interface PullRequestGateway {
    fun load(number: Int): PullRequestReviewInput
}
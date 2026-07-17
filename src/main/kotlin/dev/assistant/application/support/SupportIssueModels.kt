package dev.assistant.application.support

data class SupportIssueContext(
    val issue: SupportIssue,
    val comments: List<SupportIssueComment>,
)

data class SupportIssue(
    val number: Int,
    val title: String,
    val body: String,
    val state: String,
    val author: String?,
    val labels: List<String>,
    val url: String?,
    val isPullRequest: Boolean,
)

data class SupportIssueComment(
    val id: Long?,
    val body: String,
    val author: String?,
    val url: String?,
    val createdAt: String?,
)

data class SupportRagContextSource(
    val path: String,
    val chunkId: String,
    val startLine: Int?,
    val endLine: Int?,
    val preview: String,
)

interface SupportIssueGateway {
    fun load(issueNumber: Int): SupportIssueContext
}
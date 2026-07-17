package dev.assistant.application.support

interface SupportIssueAnswerPublisher {
    fun publish(
        issueNumber: Int,
        body: String,
    ): SupportIssueAnswerPublishResult
}

data class SupportIssueAnswerPublishResult(
    val commentUrl: String?,
)
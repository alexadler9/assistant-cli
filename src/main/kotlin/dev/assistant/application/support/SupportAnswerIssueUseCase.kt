package dev.assistant.application.support

data class SupportAnswerIssueResult(
    val issue: SupportIssue,
    val comments: List<SupportIssueComment>,
    val message: String,
)

class SupportAnswerIssueUseCase(
    private val issueGateway: SupportIssueGateway,
) {

    fun answer(options: SupportAnswerIssueCommandOptions): SupportAnswerIssueResult {
        val context = issueGateway.load(options.issueNumber)

        if (context.issue.isPullRequest) {
            error("Issue #${options.issueNumber} is a pull request, not a support issue")
        }

        return SupportAnswerIssueResult(
            issue = context.issue,
            comments = context.comments,
            message = "Support issue context loaded",
        )
    }
}
package dev.assistant.application.support

data class SupportAnswerIssueCommandOptions(
    val issueNumber: Int,
    val publish: Boolean,
    val dryRun: Boolean,
)

class SupportAnswerIssueCommandParser {

    fun parse(args: List<String>): SupportAnswerIssueCommandOptions {
        var issueNumber: Int? = null
        var publish = false
        var dryRun = true

        var index = 0
        while (index < args.size) {
            when (val arg = args[index]) {
                "--number" -> {
                    val value = args.getOrNull(index + 1)
                        ?: error("Missing value after --number")
                    issueNumber = value.toIntOrNull()
                        ?: error("Issue number must be an integer: $value")
                    index += 2
                }

                "--dry-run" -> {
                    publish = false
                    dryRun = true
                    index += 1
                }

                "--publish" -> {
                    publish = true
                    dryRun = false
                    index += 1
                }

                else -> error("Unknown support-answer-issue argument: $arg")
            }
        }

        return SupportAnswerIssueCommandOptions(
            issueNumber = issueNumber ?: error("Missing required argument --number"),
            publish = publish,
            dryRun = dryRun,
        )
    }
}
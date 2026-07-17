package dev.assistant.application.review

class ReviewCommandParser {

    fun parse(args: List<String>): ReviewCommandOptions {
        val number = readPrNumber(args)

        val publish = args.contains("--publish")
        val dryRun = args.contains("--dry-run") || !publish

        return ReviewCommandOptions(
            pullRequestNumber = number,
            publish = publish,
            dryRun = dryRun,
        )
    }

    private fun readPrNumber(args: List<String>): Int {
        val numberFromNamedArg = args
            .firstOrNull { it.startsWith("--number=") }
            ?.substringAfter("=")

        val numberFromSeparatedArg = args
            .indexOf("--number")
            .takeIf { it != -1 && it + 1 < args.size }
            ?.let { index -> args[index + 1] }

        val rawNumber = numberFromNamedArg ?: numberFromSeparatedArg

        return rawNumber
            ?.toIntOrNull()
            ?: error("PR number is required. Use: review-pr --number <number> [--dry-run|--publish]")
    }
}
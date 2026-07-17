package dev.assistant.application.review

data class ReviewCommandOptions(
    val pullRequestNumber: Int,
    val publish: Boolean,
    val dryRun: Boolean,
)
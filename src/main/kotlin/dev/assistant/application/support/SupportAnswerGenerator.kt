package dev.assistant.application.support

interface SupportAnswerGenerator {
    fun generate(
        context: SupportIssueContext,
        ragContext: List<SupportRagContextSource>,
    ): GeneratedSupportAnswer
}
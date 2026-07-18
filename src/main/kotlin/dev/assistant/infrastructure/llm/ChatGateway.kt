package dev.assistant.infrastructure.llm

interface ChatGateway {

    fun chat(
        messages: List<ChatMessage>,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
    ): String

    private companion object {
        const val DEFAULT_MAX_TOKENS = 1_200
    }
}

data class ChatMessage(
    val role: String,
    val content: String,
)

package dev.assistant.infrastructure.llm

interface ChatGateway {

    fun chat(messages: List<ChatMessage>): String
}

data class ChatMessage(
    val role: String,
    val content: String,
)
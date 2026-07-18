package dev.assistant.application.ask

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class ProjectAssistantAnswer(
    val answer: String,
    val sources: List<ProjectAssistantSource> = emptyList(),
)

@Serializable
data class ProjectAssistantSource(
    val type: String = "rag",
    val path: String,
    val chunkId: String? = null,
    val startLine: Int? = null,
    val endLine: Int? = null,
    val tool: String? = null,
    val title: String? = null,
    val url: String? = null,
)

data class AskProjectResult(
    val answer: String,
    val sources: List<ProjectAssistantSource>,
)

@Serializable
data class AskToolDecision(
    val action: String = "answer_with_context",
    val reason: String? = null,
    val relevantChunkIds: List<String> = emptyList(),
    val toolCalls: List<AskToolCall> = emptyList(),
)

@Serializable
data class AskToolCall(
    val name: String,
    val arguments: JsonObject = JsonObject(emptyMap()),
)

data class ExecutedToolResult(
    val toolName: String,
    val arguments: JsonObject,
    val source: ProjectAssistantSource,
    val content: String,
)
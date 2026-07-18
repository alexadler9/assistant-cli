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
    val changeProposal: ProjectChangeProposal? = null,
)

data class ProjectChangeProposal(
    val changes: List<ProjectChangePreview>,
)

data class ProjectChangePreview(
    val operationId: String,
    val path: String,
    val applyTool: String,
    val applyArguments: JsonObject,
    val originalSha256: String?,
    val changed: Boolean,
    val diff: String,
    val diffTruncated: Boolean,
)

data class ProjectChangeApplyResult(
    val allApplied: Boolean,
    val items: List<ProjectChangeApplyItem>,
    val diff: String,
    val diffTruncated: Boolean,
)

data class ProjectChangeApplyItem(
    val path: String,
    val applied: Boolean,
    val message: String? = null,
)

@Serializable
data class AskToolDecision(
    val action: String = "no_relevant_context",
    val goalType: String = "answer",
    val taskIntent: String = "read_only",
    val requiredPreviewCount: Int = 0,
    val changeRequirements: List<String> = emptyList(),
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
    val payload: JsonObject? = null,
)

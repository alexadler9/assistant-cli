package dev.assistant.application.ask

import dev.assistant.config.AppConfig

class GitHubSourceLinkBuilder(
    private val config: AppConfig,
) {

    fun fileSource(
        path: String,
        ref: String,
        startLine: Int?,
        endLine: Int?,
        type: String,
        chunkId: String? = null,
        tool: String? = null,
    ): ProjectAssistantSource {
        val normalizedPath = path.replace("\\", "/")
        val lineSuffix = lineSuffix(startLine, endLine)
        val url = buildFileUrl(
            path = normalizedPath,
            ref = ref,
            startLine = startLine,
            endLine = endLine,
        )

        return ProjectAssistantSource(
            type = type,
            path = normalizedPath,
            chunkId = chunkId,
            startLine = startLine,
            endLine = endLine,
            tool = tool,
            title = "$normalizedPath$lineSuffix",
            url = url,
        )
    }

    fun repositoryTreeSource(
        ref: String,
        tool: String,
    ): ProjectAssistantSource {
        val url = "https://github.com/${config.repository.owner}/${config.repository.name}/tree/$ref"

        return ProjectAssistantSource(
            type = "mcp",
            path = "${config.repository.owner}/${config.repository.name}",
            tool = tool,
            title = "Repository tree",
            url = url,
        )
    }

    fun genericMcpSource(
        path: String,
        ref: String,
        tool: String,
    ): ProjectAssistantSource {
        val normalizedPath = path.replace("\\", "/")

        return if (looksLikeFilePath(normalizedPath)) {
            fileSource(
                path = normalizedPath,
                ref = ref,
                startLine = null,
                endLine = null,
                type = "mcp",
                tool = tool,
            )
        } else {
            ProjectAssistantSource(
                type = "mcp",
                path = normalizedPath,
                tool = tool,
                title = normalizedPath,
                url = null,
            )
        }
    }

    private fun buildFileUrl(
        path: String,
        ref: String,
        startLine: Int?,
        endLine: Int?,
    ): String {
        val base = "https://github.com/${config.repository.owner}/${config.repository.name}/blob/$ref/$path"

        return when {
            startLine != null && endLine != null && startLine != endLine -> {
                "$base#L$startLine-L$endLine"
            }

            startLine != null -> {
                "$base#L$startLine"
            }

            else -> base
        }
    }

    private fun lineSuffix(
        startLine: Int?,
        endLine: Int?,
    ): String {
        return when {
            startLine != null && endLine != null && startLine != endLine -> ":$startLine-$endLine"
            startLine != null -> ":$startLine"
            else -> ""
        }
    }

    private fun looksLikeFilePath(path: String): Boolean {
        return "/" in path || "." in path
    }
}
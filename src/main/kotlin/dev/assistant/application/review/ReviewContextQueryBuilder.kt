package dev.assistant.application.review

class ReviewContextQueryBuilder {

    fun build(input: PullRequestReviewInput): String {
        val changedFiles = input.changedFiles.joinToString(separator = "\n") { file ->
            "- ${file.path} status=${file.status ?: "unknown"} +${file.additions ?: 0}/-${file.deletions ?: 0}"
        }

        val patchPreview = input.changedFiles
            .asSequence()
            .mapNotNull { file ->
                val patch = file.patch ?: return@mapNotNull null

                """
                FILE: ${file.path}
                ADDED_OR_CHANGED_LINES:
                ${extractImportantPatchLines(patch)}
                """.trimIndent()
            }
            .joinToString(separator = "\n\n")
            .take(MAX_PATCH_PREVIEW_CHARS)

        val diffPreview = if (patchPreview.isBlank()) {
            input.diff.take(MAX_PATCH_PREVIEW_CHARS)
        } else {
            patchPreview
        }

        return """
            Pull request review context search query

            PR:
            #${input.pullRequest.number} ${input.pullRequest.title}

            Branches:
            ${input.pullRequest.baseRef ?: "unknown"} <- ${input.pullRequest.headRef ?: "unknown"}

            Changed files:
            $changedFiles

            Diff preview:
            $diffPreview
        """.trimIndent()
    }

    private fun extractImportantPatchLines(patch: String): String {
        return patch
            .lineSequence()
            .filter { line ->
                when {
                    line.startsWith("+++") -> false
                    line.startsWith("---") -> false
                    line.startsWith("@@") -> true
                    line.startsWith("+") -> true
                    line.startsWith("-") -> true
                    else -> false
                }
            }
            .joinToString(separator = "\n")
            .take(MAX_FILE_PATCH_PREVIEW_CHARS)
    }

    private companion object {
        const val MAX_PATCH_PREVIEW_CHARS = 12_000
        const val MAX_FILE_PATCH_PREVIEW_CHARS = 2_000
    }
}
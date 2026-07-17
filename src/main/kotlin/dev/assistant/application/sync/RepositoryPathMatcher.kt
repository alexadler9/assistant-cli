package dev.assistant.application.sync

object RepositoryPathMatcher {

    fun shouldInclude(
        path: String,
        include: List<String>,
        exclude: List<String>,
    ): Boolean {
        val normalizedPath = path.replace("\\", "/")

        val included = include.isEmpty() || include.any { pattern ->
            globMatches(
                pattern = pattern,
                path = normalizedPath,
            )
        }

        if (!included) return false

        val excluded = exclude.any { pattern ->
            globMatches(
                pattern = pattern,
                path = normalizedPath,
            )
        }

        return !excluded
    }

    private fun globMatches(
        pattern: String,
        path: String,
    ): Boolean {
        val regex = globToRegex(pattern)
        return regex.matches(path)
    }

    private fun globToRegex(pattern: String): Regex {
        val normalizedPattern = pattern.replace("\\", "/")
        val builder = StringBuilder()
        var index = 0

        builder.append("^")

        while (index < normalizedPattern.length) {
            val char = normalizedPattern[index]

            when (char) {
                '*' -> {
                    val nextIsStar = index + 1 < normalizedPattern.length &&
                            normalizedPattern[index + 1] == '*'

                    if (nextIsStar) {
                        builder.append(".*")
                        index += 2
                    } else {
                        builder.append("[^/]*")
                        index += 1
                    }
                }

                '?' -> {
                    builder.append("[^/]")
                    index += 1
                }

                '.', '(', ')', '[', ']', '{', '}', '+', '$', '^', '|', '\\' -> {
                    builder.append("\\").append(char)
                    index += 1
                }

                else -> {
                    builder.append(char)
                    index += 1
                }
            }
        }

        builder.append("$")

        return Regex(builder.toString())
    }
}
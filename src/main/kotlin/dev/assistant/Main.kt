package dev.assistant

fun main(args: Array<String>) {
    if (args.isEmpty()) {
        printHelp()
        return
    }

    when (val command = args.first()) {
        "--help", "help" -> printHelp()
        else -> {
            println("Unknown command: $command")
            printHelp()
        }
    }
}

private fun printHelp() {
    println(
        """
        Assistant CLI
        
        Commands:
          help      Show available commands
          
        Planned:
          index     Build RAG index for target project
          ask       Ask questions about target project
          review    Review code changes
          support   Answer support ticket questions
          file-agent Work with project files
        """.trimIndent()
    )
}
package com.samantha.core

import java.util.Locale

sealed interface CommandIntent {
    data class SaveNote(val text: String) : CommandIntent
    data class SearchMemory(val query: String) : CommandIntent
    data class SearchWeb(val query: String) : CommandIntent
    data object Stop : CommandIntent
    data object Unknown : CommandIntent
    data class Invalid(val reason: CommandError) : CommandIntent
}

enum class CommandError { EMPTY, TOO_LONG, MISSING_ARGUMENT, ARGUMENT_TOO_LONG, MALFORMED_SEPARATOR }

/** Parses untrusted transcripts into intentions without granting permission to execute them. */
object CommandParser {
    private data class Rule(
        val prefix: String,
        val maximumLength: Int,
        val allowEmpty: Boolean,
        val intent: (String) -> CommandIntent,
    )

    private val rules = listOf(
        Rule("запомни", 4000, false) { CommandIntent.SaveNote(it) },
        Rule("моя память", 256, true) { CommandIntent.SearchMemory(it) },
        Rule("найди в интернете", 256, false) { CommandIntent.SearchWeb(it) },
    )

    fun parse(transcript: String): CommandIntent {
        if (transcript.length > 4096) return CommandIntent.Invalid(CommandError.TOO_LONG)
        val command = transcript.trim()
        if (command.isEmpty()) return CommandIntent.Invalid(CommandError.EMPTY)
        val folded = command.lowercase(Locale.ROOT)
        if (folded == "стоп") return CommandIntent.Stop
        for (rule in rules) {
            if (!folded.startsWith(rule.prefix)) continue
            val end = rule.prefix.length
            if (end < command.length && !command[end].isWhitespace() && !isPunctuation(command[end])) continue
            return parseArgument(command, end, rule)
        }
        return CommandIntent.Unknown
    }

    private fun parseArgument(command: String, prefixEnd: Int, rule: Rule): CommandIntent {
        var start = prefixEnd
        while (start < command.length && command[start].isWhitespace()) start++
        if (start < command.length && isPunctuation(command[start])) {
            start++
            while (start < command.length && command[start].isWhitespace()) start++
        }
        if (start < command.length && isPunctuation(command[start])) {
            return CommandIntent.Invalid(CommandError.MALFORMED_SEPARATOR)
        }
        val argument = command.substring(start).trim()
        if (argument.isEmpty() && !rule.allowEmpty) return CommandIntent.Invalid(CommandError.MISSING_ARGUMENT)
        if (argument.length > rule.maximumLength) return CommandIntent.Invalid(CommandError.ARGUMENT_TOO_LONG)
        return rule.intent(argument)
    }

    private fun isPunctuation(character: Char): Boolean = character == ',' || character == ':'
}

// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context

/**
 * Final transcript post-processing: user replacements first, then whole-utterance editing commands.
 * Inspired by Kõnele's voice editing model (via Lysan, Apache-2.0/GPL-3.0); TinyFlow keeps it as a small,
 * pure pipeline so later stages (for example an optional on-device LLM cleanup pass) can plug in here.
 */
internal sealed interface VoiceAction {
    data class Text(val value: String) : VoiceAction
    data object UndoLast : VoiceAction
    data object DeleteWord : VoiceAction
    data object Backspace : VoiceAction
    data object ClearField : VoiceAction
    data object SelectAll : VoiceAction
    data object Copy : VoiceAction
    data object Cut : VoiceAction
    data object Paste : VoiceAction
    data object Enter : VoiceAction
}

internal class ReplacementRule(private val regex: Regex, private val replacement: String) {
    fun apply(input: String): String = runCatching { regex.replace(input, replacement) }.getOrDefault(input)

    companion object {
        /** One rule per line: `phrase => replacement`, or `re:pattern => replacement` for regular expressions. */
        fun parse(text: String): List<ReplacementRule> {
            val rules = mutableListOf<ReplacementRule>()
            for (raw in text.lineSequence()) {
                val line = raw.trimEnd('\r').trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val split = line.indexOf("=>")
                if (split <= 0) continue
                val pattern = line.substring(0, split).trim()
                val replacement = unescape(line.substring(split + 2).trim())
                if (pattern.isEmpty()) continue
                val regex = runCatching {
                    if (pattern.startsWith("re:")) {
                        Regex(pattern.removePrefix("re:"), RegexOption.IGNORE_CASE)
                    } else {
                        Regex("\\b${Regex.escape(pattern)}\\b", RegexOption.IGNORE_CASE)
                    }
                }.getOrNull() ?: continue
                val final = if (pattern.startsWith("re:")) replacement else Regex.escapeReplacement(replacement)
                rules.add(ReplacementRule(regex, final))
            }
            return rules
        }

        private fun unescape(raw: String): String {
            if ('\\' !in raw) return raw
            val out = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                val ch = raw[i]
                if (ch == '\\' && i + 1 < raw.length) {
                    when (raw[i + 1]) {
                        'n' -> { out.append('\n'); i += 2; continue }
                        't' -> { out.append('\t'); i += 2; continue }
                        '\\' -> { out.append('\\'); i += 2; continue }
                    }
                }
                out.append(ch)
                i++
            }
            return out.toString()
        }
    }

    override fun equals(other: Any?): Boolean =
        other is ReplacementRule && other.regex.pattern == regex.pattern && other.replacement == replacement

    override fun hashCode(): Int = 31 * regex.pattern.hashCode() + replacement.hashCode()
}

internal object Utterance {
    private val trailingPunctuation = Regex("[.?!,;:。？！，；：]+$")
    private val literalPrefix = Regex("^literal\\s+(.+)$", RegexOption.IGNORE_CASE)

    fun normalizeForCommand(text: String): String =
        text.trim().replace(trailingPunctuation, "").trim().lowercase()

    /**
     * Leading separator for consecutive dictations into the same editor, using only what TinyFlow
     * itself inserted. Never reads editor contents; commands and punctuation attach as spoken.
     */
    fun spacingBefore(previous: CharSequence, next: String): String {
        if (previous.isEmpty() || next.isEmpty()) return ""
        if (previous.last().isWhitespace() || next.first().isWhitespace()) return ""
        val first = next.first()
        return if (first.isLetterOrDigit() || first in "\"'\u201c\u2018(@#") " " else ""
    }

    /** Lowercase and drop trailing sentence punctuation for terminals and code fields. */
    fun terminalText(raw: String): String =
        raw.trim().replace(trailingPunctuation, "").trim().lowercase()

    /** Returns null when nothing should be inserted or executed. */
    fun process(raw: String, commands: Boolean, replacements: List<ReplacementRule>, terminal: Boolean = false): VoiceAction? {
        var text = if (terminal) terminalText(raw) else raw.trim()
        for (rule in replacements) text = rule.apply(text).trim()
        if (text.isEmpty()) return null
        if (!commands) return VoiceAction.Text(text)

        literalPrefix.matchEntire(text)?.let { return VoiceAction.Text(it.groupValues[1].trim()) }
        return when (normalizeForCommand(text)) {
            "new line", "next line" -> VoiceAction.Text("\n")
            "new paragraph", "next paragraph" -> VoiceAction.Text("\n\n")
            "delete that", "scratch that", "undo that", "undo" -> VoiceAction.UndoLast
            "delete word", "delete last word" -> VoiceAction.DeleteWord
            "backspace" -> VoiceAction.Backspace
            "clear all", "delete everything" -> VoiceAction.ClearField
            "select all" -> VoiceAction.SelectAll
            "copy", "copy that" -> VoiceAction.Copy
            "cut", "cut that" -> VoiceAction.Cut
            "paste", "paste that" -> VoiceAction.Paste
            "press enter", "send that", "submit" -> VoiceAction.Enter
            "period", "full stop" -> VoiceAction.Text(".")
            "comma" -> VoiceAction.Text(",")
            "question mark" -> VoiceAction.Text("?")
            "exclamation mark", "exclamation point" -> VoiceAction.Text("!")
            else -> VoiceAction.Text(text)
        }
    }
}

internal object VoicePrefs {
    const val COMMANDS = "commands"
    const val REPLACEMENTS = "replacements"
    const val AUTO_FINISH = "autoFinish"
    const val CONTEXT = "context"
    private fun prefs(context: Context) = context.getSharedPreferences("voice", Context.MODE_PRIVATE)
    fun commands(context: Context): Boolean = prefs(context).getBoolean(COMMANDS, true)
    fun autoFinish(context: Context): Boolean = prefs(context).getBoolean(AUTO_FINISH, true)
    fun context(context: Context): String = prefs(context).getString(CONTEXT, "") ?: ""
    fun replacements(context: Context): String = prefs(context).getString(REPLACEMENTS, "") ?: ""
    fun rules(context: Context): List<ReplacementRule> = ReplacementRule.parse(replacements(context))
}

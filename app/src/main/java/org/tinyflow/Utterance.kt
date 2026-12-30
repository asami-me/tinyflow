// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context

/**
 * Final transcript post-processing: user replacements, conservative filler cleanup, then whole-utterance
 * editing commands. Inspired by Kõnele's voice editing model (via Lysan, Apache-2.0/GPL-3.0); TinyFlow keeps
 * it as a small, pure pipeline so later stages (for example an optional system AI rewrite) can plug in here.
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
    private val trailingOtherPunctuation = Regex("[?!,;:。？！，；：]+$")
    private val trailingWordDots = Regex("(?<=[\\p{L}\\p{N}])\\.+$")
    private val literalPrefix = Regex("^literal\\s+(.+)$", RegexOption.IGNORE_CASE)
    // Conservative hesitation sounds only. Ambiguous discourse words (like "يعني", "طب", "بص", "آه")
    // stay untouched so meaning is never changed; add those as replacement rules if desired.
    private const val LATIN_FILLER = "(?:um+|uh+|erm+|hmm+|a+h+|e+h+)"
    private const val ARABIC_FILLER = "[اأإآ]ممم+"
    private const val FILLER_TOKEN = "(?:$LATIN_FILLER|$ARABIC_FILLER)"
    // Two-meem "أمم" is a real word (nations); allow it only beside a hesitation comma.
    private const val FILLER_COMMA = "(?:$LATIN_FILLER|[اأإآ]مم+)"
    private const val FILLER_BOUNDARY = "(?<![\\p{L}\\p{N}\\p{M}])"
    private const val FILLER_END = "(?![\\p{L}\\p{N}\\p{M}])"
    private val sentencePrefix = Regex("(?:^|[.!?؟…]\\s+)$")
    private val sentenceWord = Regex("([.!?؟…]\\s+)(\\p{Ll})")
    private val spaces = Regex("[ \\t]{2,}")
    private val fillerSentenceStart = Regex("(^|[.!?؟…]\\s+)($FILLER_TOKEN)\\s*[.!?؟]+\\s*",
        RegexOption.IGNORE_CASE)
    private val fillerFollowedByComma = Regex("$FILLER_BOUNDARY$FILLER_COMMA\\s*[,،]\\s*", RegexOption.IGNORE_CASE)
    private val fillerPrecededByComma = Regex("\\s*[,،]\\s*$FILLER_BOUNDARY$FILLER_COMMA$FILLER_END", RegexOption.IGNORE_CASE)
    private val fillerBeforePunctuation = Regex("\\s*$FILLER_BOUNDARY$FILLER_TOKEN\\s*([.!?;:؟…])",
        RegexOption.IGNORE_CASE)
    private val fillerToken = Regex("$FILLER_BOUNDARY$FILLER_TOKEN$FILLER_END", RegexOption.IGNORE_CASE)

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

    /** Lowercase and drop trailing sentence punctuation, keeping command dot tokens like `.` and `..`. */
    fun terminalText(raw: String): String = raw.trim()
        .replace(trailingOtherPunctuation, "")
        .replace(trailingWordDots, "")
        .replace(trailingOtherPunctuation, "")
        .trim().lowercase()

    /** Drops hesitation sounds and the commas/spaces around them without rewording the rest. */
    fun removeFillers(text: String, capitalize: Boolean = true): String {
        var out = text
        var changed = false
        var guard = 0
        var removedAtSentenceStart = false
        fun track(source: String, index: Int) {
            if (index == 0 || sentencePrefix.containsMatchIn(source.substring(0, index))) {
                removedAtSentenceStart = true
            }
        }
        do {
            val before = out
            out = fillerSentenceStart.replace(out) { m ->
                changed = true
                removedAtSentenceStart = true
                m.groupValues[1]
            }
            val a = out
            out = fillerFollowedByComma.replace(a) { m -> track(a, m.range.first); changed = true; "" }
            val b = out
            out = fillerPrecededByComma.replace(b) { m -> track(b, m.range.first); changed = true; "" }
            val c = out
            out = fillerBeforePunctuation.replace(c) { m ->
                track(c, m.range.first); changed = true; m.groupValues[1]
            }
            val d = out
            out = fillerToken.replace(d) { m -> track(d, m.range.first); changed = true; "" }
        } while (out != before && ++guard < 6)
        // No filler matched: return the transcript byte-for-byte, including terminals and dotfiles.
        if (!changed) return text
        out = spaces.replace(out, " ").trim()
        if (out.none { it.isLetterOrDigit() }) return ""
        if (capitalize && removedAtSentenceStart) {
            out = out.replaceFirstChar { if (it.isLowerCase()) it.uppercaseChar() else it }
            out = sentenceWord.replace(out) { m -> m.groupValues[1] + m.groupValues[2].uppercase() }
        } else if (capitalize && text.trimStart().firstOrNull()?.isUpperCase() == true &&
            out.firstOrNull()?.isLowerCase() == true) {
            out = out.replaceFirstChar { it.uppercaseChar() }
        }
        return out
    }

    /** Returns null when nothing should be inserted or executed. */
    fun process(raw: String, commands: Boolean, replacements: List<ReplacementRule>, terminal: Boolean = false,
                fillers: Boolean = true): VoiceAction? {
        var text = if (terminal) terminalText(raw) else raw.trim()
        for (rule in replacements) text = rule.apply(text).trim()
        if (text.isEmpty()) return null
        if (commands) {
            literalPrefix.matchEntire(text)?.let { return VoiceAction.Text(it.groupValues[1].trim()) }
        }
        if (fillers) {
            text = removeFillers(text, capitalize = !terminal)
            if (text.isEmpty()) return null
        }
        if (!commands) return VoiceAction.Text(text)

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
    const val FILLERS = "fillers"
    const val CONTEXT = "context"
    private fun prefs(context: Context) = context.getSharedPreferences("voice", Context.MODE_PRIVATE)
    fun commands(context: Context): Boolean = prefs(context).getBoolean(COMMANDS, true)
    fun autoFinish(context: Context): Boolean = prefs(context).getBoolean(AUTO_FINISH, false)
    fun fillers(context: Context): Boolean = prefs(context).getBoolean(FILLERS, true)
    fun context(context: Context): String = prefs(context).getString(CONTEXT, "") ?: ""
    fun replacements(context: Context): String = prefs(context).getString(REPLACEMENTS, "") ?: ""
    fun rules(context: Context): List<ReplacementRule> = ReplacementRule.parse(replacements(context))
}

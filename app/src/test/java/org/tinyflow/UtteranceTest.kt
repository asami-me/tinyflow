// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.*
import org.junit.Test

class UtteranceTest {
    @Test fun plainTextStaysText() {
        assertEquals(VoiceAction.Text("Hello world"), Utterance.process("  Hello world  ", true, emptyList()))
    }

    @Test fun commandsAreWholeUtteranceAndIgnoreCaseAndTrailingPunctuation() {
        assertEquals(VoiceAction.Text("\n"), Utterance.process("New line.", true, emptyList()))
        assertEquals(VoiceAction.Text("\n\n"), Utterance.process("next paragraph", true, emptyList()))
        assertEquals(VoiceAction.UndoLast, Utterance.process("Delete that!", true, emptyList()))
        assertEquals(VoiceAction.UndoLast, Utterance.process("scratch that", true, emptyList()))
        assertEquals(VoiceAction.DeleteWord, Utterance.process("delete last word", true, emptyList()))
        assertEquals(VoiceAction.Backspace, Utterance.process("backspace", true, emptyList()))
        assertEquals(VoiceAction.ClearField, Utterance.process("delete everything", true, emptyList()))
        assertEquals(VoiceAction.SelectAll, Utterance.process("select all", true, emptyList()))
        assertEquals(VoiceAction.Copy, Utterance.process("copy that", true, emptyList()))
        assertEquals(VoiceAction.Cut, Utterance.process("cut", true, emptyList()))
        assertEquals(VoiceAction.Paste, Utterance.process("paste that", true, emptyList()))
        assertEquals(VoiceAction.Enter, Utterance.process("send that", true, emptyList()))
        assertEquals(VoiceAction.Text("."), Utterance.process("period", true, emptyList()))
        assertEquals(VoiceAction.Text("?"), Utterance.process("Question mark?", true, emptyList()))
        assertEquals(VoiceAction.Text("!"), Utterance.process("exclamation point", true, emptyList()))
    }

    @Test fun commandsCanBeDisabled() {
        assertEquals(VoiceAction.Text("new line"), Utterance.process("new line", false, emptyList()))
    }

    @Test fun literalEscapeTypesCommandWords() {
        assertEquals(VoiceAction.Text("new line"), Utterance.process("literal new line", true, emptyList()))
    }

    @Test fun blankInputIsIgnored() {
        assertNull(Utterance.process("   ", true, emptyList()))
        assertNull(Utterance.process("\n", false, emptyList()))
    }

    @Test fun replacementRulesApplyPhrasesAndRegex() {
        val rules = ReplacementRule.parse("""
            # comment
            gonna => going to
            re:\b(um|uh)\b\s* =>
            re:(\w+)cat => ${'$'}1CAT
            invalid line without arrow
        """.trimIndent())
        assertEquals(3, rules.size)
        assertEquals(VoiceAction.Text("I am going to test"), Utterance.process("I am gonna test", false, rules))
        assertEquals(VoiceAction.Text("well done"), Utterance.process("well um done", false, rules))
        assertEquals(VoiceAction.Text("tomCAT"), Utterance.process("tomcat", false, rules))
    }

    @Test fun replacementRunsBeforeCommandCheck() {
        val rules = ReplacementRule.parse("full stop => period")
        assertEquals(VoiceAction.Text("."), Utterance.process("full stop", true, rules))
    }
}

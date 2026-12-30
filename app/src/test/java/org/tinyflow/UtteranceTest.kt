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

    @Test fun terminalModeLowercasesAndDropsTrailingPunctuationBeforeReplacements() {
        val rules = ReplacementRule.parse("get status => git status")
        assertEquals(VoiceAction.Text("echo hello world"),
            Utterance.process("Echo Hello world...", true, emptyList(), terminal = true))
        assertEquals(VoiceAction.Text("git status"),
            Utterance.process("Get status.", true, rules, terminal = true))
        assertEquals(VoiceAction.Enter, Utterance.process("Press enter.", true, emptyList(), terminal = true))
        assertEquals(VoiceAction.Text("\n"), Utterance.process("New line.", true, emptyList(), terminal = true))
        assertEquals(VoiceAction.Text("."), Utterance.process("Period.", true, emptyList(), terminal = true))
    }

    @Test fun terminalLikeRequiresTextWithoutSuggestions() {
        assertTrue(isTerminalLike(0x80001))
        assertFalse(isTerminalLike(0x00001))
        assertFalse(isTerminalLike(0x00000))
    }

    @Test fun spacingSeparatesConsecutiveDictationsOnly() {
        assertEquals(" ", Utterance.spacingBefore("Hello.", "World"))
        assertEquals(" ", Utterance.spacingBefore("Hello", "\"quoted\""))
        assertEquals("", Utterance.spacingBefore("", "Hello"))
        assertEquals("", Utterance.spacingBefore("Hello ", "World"))
        assertEquals("", Utterance.spacingBefore("Hello.", "\n"))
        assertEquals("", Utterance.spacingBefore("Hello.", "."))
        assertEquals("", Utterance.spacingBefore("Hello.", ""))
    }

    @Test fun fillersAreRemovedWithoutRewording() {
        assertEquals(VoiceAction.Text("I think, we should go."),
            Utterance.process("Um, I think, uh, we should go.", true, emptyList()))
        assertEquals(VoiceAction.Text("We should go."), Utterance.process("We should go, um.", true, emptyList()))
        assertEquals(VoiceAction.Text("I think we should go"),
            Utterance.process("I think um we should go", true, emptyList()))
        assertEquals(VoiceAction.Text("Let's go."), Utterance.process("Um, let's go.", true, emptyList()))
        assertEquals(VoiceAction.Text("I think, we should go."),
            Utterance.process("I think, um, uh, we should go.", true, emptyList()))
        assertEquals(VoiceAction.Text("I think. We should ship it tomorrow."),
            Utterance.process("I think. Ah, we should ship it tomorrow.", true, emptyList()))
    }

    @Test fun fillerRemovalKeepsAmbiguousArabicWords() {
        assertEquals(VoiceAction.Text("يعني إيه؟"), Utterance.process("أمم، يعني إيه؟", true, emptyList()))
        assertEquals(VoiceAction.Text("أنا في الطريق إلى البيت."),
            Utterance.process("اممم أنا في الطريق إلى البيت.", true, emptyList()))
        assertEquals(VoiceAction.Text("كأس أمم أفريقيا"),
            Utterance.process("كأس أمم أفريقيا", true, emptyList()))
    }

    @Test fun fillerRemovalKeepsTerminalDotfilesAndRealWords() {
        assertEquals(VoiceAction.Text("cat .env"), Utterance.process("cat .env", true, emptyList(), terminal = true))
        assertEquals(VoiceAction.Text("cd .."), Utterance.process("cd ..", true, emptyList(), terminal = true))
        assertEquals(VoiceAction.Text("git add ."), Utterance.process("git add .", true, emptyList(), terminal = true))
        assertEquals(VoiceAction.Text("vim :wq"), Utterance.process("vim :wq", true, emptyList(), terminal = true))
        assertEquals(VoiceAction.Text("cat .env"), Utterance.process("cat .env um", true, emptyList(), terminal = true))
        assertEquals(VoiceAction.Text("5 mm lens"), Utterance.process("5 mm lens", true, emptyList()))
        assertEquals(VoiceAction.Text("ER diagram"), Utterance.process("ER diagram", true, emptyList()))
    }

    @Test fun fillerOwnSentenceDoesNotLeaveDoublePunctuation() {
        assertEquals(VoiceAction.Text("Hello. How are you?"),
            Utterance.process("Hello. Um. How are you?", true, emptyList()))
        assertEquals(VoiceAction.Text("Hello. How are you?"),
            Utterance.process("Hello. uh. how are you?", true, emptyList()))
        assertEquals(VoiceAction.Text("I think."), Utterance.process("I think um.", true, emptyList()))
    }

    @Test fun fillersCanBeDisabledAndLiteralEscapeKeepsFillerWords() {
        assertEquals(VoiceAction.Text("Um, hello."),
            Utterance.process("Um, hello.", true, emptyList(), fillers = false))
        assertEquals(VoiceAction.Text("um"), Utterance.process("literal um", true, emptyList()))
        assertNull(Utterance.process("um, uh.", true, emptyList()))
    }

    @Test fun terminalModeStripsFillersAndKeepsLowercase() {
        assertEquals(VoiceAction.Text("echo hello world"),
            Utterance.process("Um, Echo Hello world...", true, emptyList(), terminal = true))
    }
}

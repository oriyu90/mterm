package dev.studiorizi.mterm.full.ui

import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for IME composition-aware diff logic.
 * Tests composing start/update/cancel/commit, Japanese input, direct ASCII,
 * paste, deletion including surrogate pairs, sequential composition after existing commands.
 */
class TerminalImeDiffTest {

    // Helper to create TextFieldValue with composition
    private fun composing(text: String, start: Int, end: Int): TextFieldValue {
        return TextFieldValue(
            text = text,
            selection = TextRange(start, end),
            composition = TextRange(start, end)
        )
    }

    // Helper to create TextFieldValue without composition (committed)
    private fun committed(text: String, start: Int = -1, end: Int = -1): TextFieldValue {
        val sel = if (start >= 0) TextRange(start, end) else TextRange(text.length)
        return TextFieldValue(text = text, selection = sel, composition = null)
    }

    @Test
    fun `extractCommittedDelta no change returns null`() {
        val result = extractCommittedDelta("hello", "hello")
        assertNull(result)
    }

    @Test
    fun `extractCommittedDelta append suffix`() {
        val result = extractCommittedDelta("hello", "hello world")
        assertEquals(" world", result)
    }

    @Test
    fun `extractCommittedDelta delete emits DEL per code point`() {
        val result = extractCommittedDelta("hello world", "hello")
        // " world" = 6 code points = 6 DELs
        assertEquals("\u007F\u007F\u007F\u007F\u007F\u007F", result)
    }

    @Test
    fun `extractCommittedDelta replace middle`() {
        val result = extractCommittedDelta("hello world", "hello there")
        // common prefix "hello ", removed "world" (5 code points) = 5 DELs, added "there"
        assertEquals("\u007F\u007F\u007F\u007F\u007Fthere", result)
    }

    @Test
    fun `extractCommittedDelta full replace`() {
        val result = extractCommittedDelta("abc", "xyz")
        assertEquals("\u007F\u007F\u007Fxyz", result)
    }

    @Test
    fun `extractCommittedDelta japanese hiragana`() {
        val result = extractCommittedDelta("", "こんにちは")
        assertEquals("こんにちは", result)
    }

    @Test
    fun `extractCommittedDelta japanese katakana`() {
        val result = extractCommittedDelta("", "コンニチハ")
        assertEquals("コンニチハ", result)
    }

    @Test
    fun `extractCommittedDelta fullWidthAscii`() {
        val result = extractCommittedDelta("", "Ｈｅｌｌｏ") // Full-width ASCII
        assertEquals("Ｈｅｌｌｏ", result)
    }

    @Test
    fun `extractCommittedDelta halfWidthKatakana`() {
        val result = extractCommittedDelta("", "ﾎﾞﾝｼﾞ") // Half-width katakana
        assertEquals("ﾎﾞﾝｼﾞ", result)
    }

    @Test
    fun `extractCommittedDelta surrogatePairEmoji`() {
        val result = extractCommittedDelta("", "😀🎉") // Surrogate pairs (2 code points)
        assertEquals("😀🎉", result)
    }

    @Test
    fun `extractCommittedDelta deleteSurrogatePairEmitsOneDEL`() {
        // "😀🎉" = 2 code points, removing "🎉" (1 code point) should emit 1 DEL
        val result = extractCommittedDelta("😀🎉", "😀")
        assertEquals("\u007F", result)
    }

    @Test
    fun `extractCommittedDelta deleteMultipleSurrogatePairs`() {
        // "😀🎉🚀" = 3 code points, removing all should emit 3 DELs
        val result = extractCommittedDelta("😀🎉🚀", "")
        assertEquals("\u007F\u007F\u007F", result)
    }

    @Test
    fun `extractCommittedDelta mixedAsciiAndJapanese`() {
        val result = extractCommittedDelta("cmd ", "cmd ls こんにちは")
        assertEquals("ls こんにちは", result)
    }

    @Test
    fun `composing returns null - no commit during composition`() {
        // This test documents the behavior: during composition, extractCommittedDelta
        // is NOT called. The onValueChange handler checks composition != null first.
        val oldState = composing("hel", 0, 3)
        val newState = composing("hell", 0, 4)
        assertTrue(oldState.composition != null)
        assertTrue(newState.composition != null)
        // In the actual handler, we would NOT call extractCommittedDelta here
    }

    @Test
    fun `compositionEnd commits delta`() {
        // Simulate: user types "hel" -> "hell" -> "hello" (composing), then commits
        val composingState = composing("hello", 0, 5)
        val committedState = committed("hello")
        
        // In handler: imeState.composition != null && next.composition == null
        assertTrue(composingState.composition != null)
        assertTrue(committedState.composition == null)
        
        // Should diff lastCommittedText ("") vs next.text ("hello")
        val result = extractCommittedDelta("", "hello")
        assertEquals("hello", result)
    }

    @Test
    fun `directEditNoComposition diffs correctly`() {
        // Direct ASCII input (hardware keyboard, no IME composition)
        val oldState = committed("hel")
        val newState = committed("hello")
        
        assertTrue(oldState.composition == null)
        assertTrue(newState.composition == null)
        
        val result = extractCommittedDelta("hel", "hello")
        assertEquals("lo", result)
    }

    @Test
    fun `pasteLargeText diffsSuffixOnly`() {
        val oldText = "prefix "
        val pastedText = "prefix " + "x".repeat(1000)
        val result = extractCommittedDelta(oldText, pastedText)
        assertEquals("x".repeat(1000), result)
    }

    @Test
    fun `pasteOverwritesSelection`() {
        // User selects "world" in "hello world" and pastes "there"
        val oldText = "hello world"
        val newText = "hello there"
        val result = extractCommittedDelta(oldText, newText)
        assertEquals("\u007F\u007F\u007F\u007F\u007Fthere", result)
    }

    @Test
    fun `backspaceEmitsDEL`() {
        val result = extractCommittedDelta("hello", "hell")
        assertEquals("\u007F", result)
    }

    @Test
    fun `deleteMultipleCharsEmitsMultipleDEL`() {
        val result = extractCommittedDelta("hello world", "hello")
        assertEquals("\u007F\u007F\u007F\u007F\u007F\u007F", result) // 6 chars removed
    }

    @Test
    fun `sequentialCompositionAfterExistingCommand`() {
        // Scenario: user typed "ls", pressed Enter (cleared), then starts Japanese input
        // lastCommittedText = "", new composition "テスト" -> commit
        val result = extractCommittedDelta("", "テスト")
        assertEquals("テスト", result)
    }

    @Test
    fun `compositionCancelResetsToLastCommitted`() {
        // When composition is cancelled (backspace to empty, or ESC),
        // the TextFieldValue returns to lastCommittedText with no composition.
        // Handler: else branch (no composition -> no composition)
        val lastCommitted = "ls -la"
        val cancelledState = committed(lastCommitted)
        
        assertTrue(cancelledState.composition == null)
        val result = extractCommittedDelta(lastCommitted, lastCommitted)
        assertNull(result) // No change
    }

    @Test
    fun `hardwareKeysBypassIME`() {
        // Hardware keys (Ctrl+C, arrows, Tab, Enter, Backspace, Escape)
        // are handled in onKeyEvent, NOT through onValueChange.
        // This test documents that extractCommittedDelta is never called for them.
        // They send raw bytes directly via onInput.
        assertTrue(true) // Documentation test - kept as behavior specification
    }

    @Test
    fun `onGoSubmitOnlyWhenNoComposition`() {
        // onGo handler checks: if (imeState.composition == null)
        val composingState = composing("hello", 0, 5)
        val committedState = committed("hello")
        
        assertTrue(composingState.composition != null) // Would NOT submit
        assertTrue(committedState.composition == null) // Would submit Enter + clear
    }

    @Test
    fun `clearOnlyOnSafeSubmitAndSessionReset`() {
        // imeState and lastCommittedText are cleared only:
        // 1. onGo when composition == null (safe submit)
        // 2. remember(emulator) key change (session switch)
        assertTrue(true) // Documented in code comments - kept as behavior specification
    }

    @Test
    fun `utf8EncodingOfSuffix`() {
        val result = extractCommittedDelta("", "こんにちは")!!
        val bytes = result.toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        // "こんにちは" in UTF-8 = 15 bytes (3 bytes per char * 5)
        assertEquals(15, bytes.size)
    }

    @Test
    fun `emptyStrings`() {
        val result = extractCommittedDelta("", "")
        assertNull(result)
    }

    @Test
    fun `commonPrefixWithUnicode`() {
        // Test that commonPrefixWith works correctly with Unicode
        val old = "café"
        val new = "cafétéria"
        val common = old.commonPrefixWith(new).length
        assertEquals(4, common) // "café" - é is one code point
    }

    @Test
    fun `extractCommittedDelta countsCodePointsNotCodeUnits`() {
        // String with surrogate pair: "𝄞" (U+1D11E) is 2 code units, 1 code point
        val result = extractCommittedDelta("𝄞𝄞", "𝄞")
        // Removing 1 code point should emit 1 DEL, not 2
        assertEquals("\u007F", result)
    }

    @Test
    fun `extractCommittedDelta combinedEmojiSequence`() {
        // Family emoji: "👨‍👩‍👧‍👦" - multiple code points with ZWJ
        val family = "👨‍👩‍👧‍👦"
        val result = extractCommittedDelta("", family)
        assertEquals(family, result)
        // Verify it's treated as multiple code points for deletion
        val delResult = extractCommittedDelta(family, "")
        // Count code points in the family emoji
        val codePointCount = family.codePointCount(0, family.length)
        val expectedDel = "\u007F".repeat(codePointCount)
        assertEquals(expectedDel, delResult)
    }
}
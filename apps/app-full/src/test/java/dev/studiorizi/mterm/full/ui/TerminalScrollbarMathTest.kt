package dev.studiorizi.mterm.full.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for scrollbar math functions.
 * Tests call the actual production functions from TerminalScrollbarMath object.
 * Tests updated to match production-safe behavior (handles non-finite, zero/negative track, etc.)
 */
class TerminalScrollbarMathTest {

    companion object {
        private const val MIN_THUMB_SIZE_PX = 48f
    }

    @Test
    fun computeThumbSizePx_normal() {
        val viewport = 1000f
        val content = 2000f
        val track = 1000f
        val expected = TerminalScrollbarMath.computeThumbSizePx(viewport, content, track, MIN_THUMB_SIZE_PX)
        assertEquals(500f, expected, 0.001f)
    }

    @Test
    fun computeThumbSizePx_minTouchTarget() {
        val viewport = 100f
        val content = 10000f
        val track = 1000f
        val expected = TerminalScrollbarMath.computeThumbSizePx(viewport, content, track, MIN_THUMB_SIZE_PX)
        assertEquals(MIN_THUMB_SIZE_PX, expected, 0.001f)
    }

    @Test
    fun computeThumbSizePx_noOverflow() {
        val viewport = 1000f
        val content = 1000f
        val track = 1000f
        val expected = TerminalScrollbarMath.computeThumbSizePx(viewport, content, track, MIN_THUMB_SIZE_PX)
        // viewport >= content -> thumb fills track
        assertEquals(track, expected, 0.001f)
    }

    @Test
    fun computeThumbSizePx_viewportLargerThanContent() {
        val viewport = 2000f
        val content = 1000f
        val track = 1000f
        val expected = TerminalScrollbarMath.computeThumbSizePx(viewport, content, track, MIN_THUMB_SIZE_PX)
        assertEquals(track, expected, 0.001f)
    }

    @Test
    fun computeThumbSizePx_tinyViewport() {
        val viewport = 10f
        val content = 1000f
        val track = 10f
        val expected = TerminalScrollbarMath.computeThumbSizePx(viewport, content, track, MIN_THUMB_SIZE_PX)
        // track (10) < minThumb (48) -> clamped to track (10)
        assertEquals(10f, expected, 0.001f)
    }

    @Test
    fun computeThumbSizePx_zeroTrackHeight() {
        val viewport = 1000f
        val content = 2000f
        val track = 0f
        val expected = TerminalScrollbarMath.computeThumbSizePx(viewport, content, track, MIN_THUMB_SIZE_PX)
        // zero track -> 0
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeThumbSizePx_negativeTrackHeight() {
        val viewport = 1000f
        val content = 2000f
        val track = -100f
        val expected = TerminalScrollbarMath.computeThumbSizePx(viewport, content, track, MIN_THUMB_SIZE_PX)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeThumbSizePx_zeroContentSize() {
        val viewport = 1000f
        val content = 0f
        val track = 1000f
        val expected = TerminalScrollbarMath.computeThumbSizePx(viewport, content, track, MIN_THUMB_SIZE_PX)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeThumbSizePx_nanInputs() {
        val expected = TerminalScrollbarMath.computeThumbSizePx(Float.NaN, 1000f, 1000f, MIN_THUMB_SIZE_PX)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeThumbSizePx_infiniteInputs() {
        val expected = TerminalScrollbarMath.computeThumbSizePx(Float.POSITIVE_INFINITY, 1000f, 1000f, MIN_THUMB_SIZE_PX)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeThumbSizePx_zeroMinThumb() {
        val viewport = 1000f
        val content = 2000f
        val track = 1000f
        val minThumb = 0f
        val expected = TerminalScrollbarMath.computeThumbSizePx(viewport, content, track, minThumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeThumbOffsetPx_top() {
        val value = 0f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeThumbOffsetPx(value, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeThumbOffsetPx_bottom() {
        val value = 1000f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeThumbOffsetPx(value, maxValue, track, thumb)
        assertEquals(track - thumb, expected, 0.001f)
    }

    @Test
    fun computeThumbOffsetPx_middle() {
        val value = 500f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeThumbOffsetPx(value, maxValue, track, thumb)
        assertEquals(250f, expected, 0.001f)
    }

    @Test
    fun computeThumbOffsetPx_clampedNegative() {
        val value = -100f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeThumbOffsetPx(value, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeThumbOffsetPx_clampedOverMax() {
        val value = 2000f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeThumbOffsetPx(value, maxValue, track, thumb)
        assertEquals(track - thumb, expected, 0.001f)
    }

    @Test
    fun computeThumbOffsetPx_maxValueZero() {
        val value = 0f
        val maxValue = 0f
        val track = 1000f
        val thumb = 1000f
        val expected = TerminalScrollbarMath.computeThumbOffsetPx(value, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeThumbOffsetPx_trackEqualsThumb() {
        val value = 0f
        val maxValue = 0f
        val track = 100f
        val thumb = 100f
        val expected = TerminalScrollbarMath.computeThumbOffsetPx(value, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeThumbOffsetPx_thumbLargerThanTrack() {
        val value = 500f
        val maxValue = 1000f
        val track = 100f
        val thumb = 200f
        val expected = TerminalScrollbarMath.computeThumbOffsetPx(value, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeThumbOffsetPx_nanInputs() {
        val expected = TerminalScrollbarMath.computeThumbOffsetPx(Float.NaN, 1000f, 1000f, 500f)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeValueFromDragPx_top() {
        val dragOffset = 0f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeValueFromDragPx(dragOffset, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeValueFromDragPx_bottom() {
        val dragOffset = 500f // track - thumb
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeValueFromDragPx(dragOffset, maxValue, track, thumb)
        assertEquals(maxValue, expected, 0.001f)
    }

    @Test
    fun computeValueFromDragPx_middle() {
        val dragOffset = 250f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeValueFromDragPx(dragOffset, maxValue, track, thumb)
        assertEquals(500f, expected, 0.001f)
    }

    @Test
    fun computeValueFromDragPx_overscrollNegative() {
        val dragOffset = -100f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeValueFromDragPx(dragOffset, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeValueFromDragPx_overscrollPositive() {
        val dragOffset = 600f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeValueFromDragPx(dragOffset, maxValue, track, thumb)
        assertEquals(maxValue, expected, 0.001f)
    }

    @Test
    fun computeValueFromDragPx_maxValueZero() {
        val dragOffset = 100f
        val maxValue = 0f
        val track = 1000f
        val thumb = 1000f
        val expected = TerminalScrollbarMath.computeValueFromDragPx(dragOffset, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeValueFromDragPx_trackEqualsThumb() {
        val dragOffset = 0f
        val maxValue = 1000f
        val track = 100f
        val thumb = 100f
        val expected = TerminalScrollbarMath.computeValueFromDragPx(dragOffset, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeValueFromDragPx_nanInputs() {
        val expected = TerminalScrollbarMath.computeValueFromDragPx(Float.NaN, 1000f, 1000f, 500f)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeValueFromTapPx_top() {
        val tapY = 0f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeValueFromTapPx(tapY, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeValueFromTapPx_bottom() {
        val tapY = 1000f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeValueFromTapPx(tapY, maxValue, track, thumb)
        assertEquals(maxValue, expected, 0.001f)
    }

    @Test
    fun computeValueFromTapPx_middle() {
        val tapY = 500f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeValueFromTapPx(tapY, maxValue, track, thumb)
        // Tap at 500, thumb 500 -> target offset = 500 - 250 = 250 -> value = 500
        assertEquals(500f, expected, 0.001f)
    }

    @Test
    fun computeValueFromTapPx_clampsToTrack() {
        val tapY = -100f
        val maxValue = 1000f
        val track = 1000f
        val thumb = 500f
        val expected = TerminalScrollbarMath.computeValueFromTapPx(tapY, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeValueFromTapPx_maxValueZero() {
        val tapY = 100f
        val maxValue = 0f
        val track = 1000f
        val thumb = 1000f
        val expected = TerminalScrollbarMath.computeValueFromTapPx(tapY, maxValue, track, thumb)
        assertEquals(0f, expected, 0.001f)
    }

    @Test
    fun computeValueFromTapPx_nanInputs() {
        val expected = TerminalScrollbarMath.computeValueFromTapPx(Float.NaN, 1000f, 1000f, 500f)
        assertEquals(0f, expected, 0.001f)
    }

    // --- isPinnedToBottom tests ---

    @Test
    fun isPinnedToBottom_pinnedAtBottom() {
        // value == maxValue -> pinned
        assertTrue(TerminalScrollbarMath.isPinnedToBottom(1000, 1000, 48))
    }

    @Test
    fun isPinnedToBottom_oneLineAboveThreshold() {
        // value == maxValue - stickPx - 1 -> not pinned (one pixel above threshold)
        assertTrue(!TerminalScrollbarMath.isPinnedToBottom(1000 - 48 - 1, 1000, 48))
    }

    @Test
    fun isPinnedToBottom_exactlyAtThresholdBoundary() {
        // value == maxValue - stickPx -> pinned (exactly at boundary)
        assertTrue(TerminalScrollbarMath.isPinnedToBottom(1000 - 48, 1000, 48))
    }

    @Test
    fun isPinnedToBottom_farAbove() {
        // value far from bottom -> not pinned
        assertTrue(!TerminalScrollbarMath.isPinnedToBottom(0, 1000, 48))
        assertTrue(!TerminalScrollbarMath.isPinnedToBottom(500, 1000, 48))
    }

    @Test
    fun isPinnedToBottom_maxValueZero() {
        // maxValue == 0 (content fits) -> always pinned (value == maxValue == 0)
        assertTrue(TerminalScrollbarMath.isPinnedToBottom(0, 0, 48))
    }
}
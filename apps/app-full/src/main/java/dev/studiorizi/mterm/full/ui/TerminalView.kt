package dev.studiorizi.mterm.full.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.consumeAllChanges
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.graphicsLayer
import dev.studiorizi.mterm.full.R
import kotlin.math.roundToInt
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.studiorizi.mterm.core.terminal_emulator.Cell
import dev.studiorizi.mterm.core.terminal_emulator.TerminalEmulator
import dev.studiorizi.mterm.core.terminal_emulator.SearchHit
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.nio.charset.StandardCharsets

/**
 * Terminal surface bound to a [TerminalEmulator].
 *
 * Rows render as [Text] lines with per-cell colors (robust: no Canvas text
 * drawing, which crashes on zero-size first frames). The block cursor is a
 * reversed-color cell. [tick] drives recomposition whenever PTY output
 * arrives. Colors come from [palette] so the app theme (light/dark/retro)
 * re-skins the console without touching emulation.
 *
 * Text input arrives via the invisible [BasicTextField] (IME; its own cursor
 * is hidden) and hardware key events (control keys, arrows, enter,
 * backspace). Size changes debounce into [onResize] (rows/cols for TIOCSWINSZ).
 *
 * Find-in-terminal: [highlights] maps unified line indexes (scrollback first,
 * then screen — the same addressing [dev.studiorizi.mterm.core.terminal_emulator.TerminalSearch]
 * returns) to char ranges in the rendered line text; [currentHighlight]
 * marks the active match. [revealRequest] is a (line, sequence) pair that
 * scrolls the line into view; the sequence must change for each navigation
 * so steady output ticks don't yank the scroll position.
 *
 * Scrollbar: always-visible right-edge draggable thumb. Pure internal math
 * with boundary tests (thumb size min touch target, offset clamp, drag/tap
 * mapping, maxValue 0). Thumb drag updates ScrollState without crashing
 * before layout; track is visible even with no overflow.
 */
@Composable
fun TerminalView(
    emulator: TerminalEmulator?,
    tick: Long,
    fontSizeSp: Float,
    focused: Boolean,
    onInput: (ByteArray) -> Unit,
    onResize: (rows: Int, cols: Int) -> Unit,
    modifier: Modifier = Modifier,
    palette: TerminalPalette = DarkTerminalPalette,
    highlights: Map<Int, List<IntRange>> = emptyMap(),
    currentHighlight: SearchHit? = null,
    revealRequest: Pair<Int, Int>? = null,
    focusRequester: FocusRequester = remember { FocusRequester() },
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var hasFocus by remember { mutableStateOf(false) }
    // Keyed on the session's emulator: switching sessions starts clean so
    // the prefix-diff never leaks one session's text into another.
    var imeState by remember(emulator) { mutableStateOf(TextFieldValue("")) }
    var lastCommittedText by remember(emulator) { mutableStateOf("") }
    var lastSizePx by remember { mutableStateOf(0 to 0) }
    var resizeJob by remember { mutableStateOf<Job?>(null) }
    val scroll = rememberScrollState()

    // Snapshot the visible content. tick is read so recomposition follows output.
    @Suppress("UNUSED_EXPRESSION")
    tick.coerceAtLeast(0)
    val snapshot = remember(tick, emulator) {
        emulator?.let { emu ->
            val sbCount = emu.scrollbackSize()
            // Cap rendered scrollback for frame budget (newest 300 lines).
            val from = (sbCount - MAX_RENDER_SCROLLBACK).coerceAtLeast(0)
            val back = (from until sbCount).mapNotNull { emu.getScrollbackCells(it) }
            val rows = (0 until emu.rows).mapNotNull { emu.getRowCells(it) }
            Snapshot(
                back = back,
                // Unified line index of back[0] (scrollback-first addressing,
                // shared with TerminalSearch results).
                backFrom = from,
                sbCount = sbCount,
                rows = rows,
                cursorRow = emu.cursorRow,
                cursorCol = emu.cursorCol,
            )
        }
    }

    // Pinned-to-bottom flag: re-sampled only when a scroll gesture ENDS
    // (true→false). The initial composition must keep the initialized true:
    // value=0 with overflowing content means "never scrolled", not "user
    // scrolled away". New output follows the bottom while pinned; once the
    // user scrolls away the viewport must not move on new output; scrolling
    // back to the bottom re-pins.
    var pinnedToBottom by remember { mutableStateOf(true) }
    var wasScrolling by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { scroll.isScrollInProgress }.collect { scrolling ->
            if (wasScrolling && !scrolling) {
                pinnedToBottom = TerminalScrollbarMath.isPinnedToBottom(scroll.value, scroll.maxValue, SCROLL_STICK_PX)
            }
            wasScrolling = scrolling
        }
    }
    // Follow new output while pinned to the bottom. snapshotFlow re-fires on
    // every maxValue (content size) change — including the layout that first
    // creates overflow — so a burst that grows the buffer is always followed;
    // if a jump lands before layout commits, the next maxValue change retries.
    // User scrolling never triggers this (maxValue only), and an in-progress
    // gesture or an un-pinned viewport is respected.
    LaunchedEffect(Unit) {
        snapshotFlow { scroll.maxValue }.collect { max ->
            if (pinnedToBottom && !scroll.isScrollInProgress && scroll.value != max) {
                scroll.scrollTo(max)
            }
        }
    }

    // Find navigation: reveal the active match line. Keyed on the request
    // pair only — output ticks must not move the viewport. The snapshot is
    // read through updated-state so navigation always maps against fresh
    // content without re-firing on every tick.
    val lineHeightPx = with(density) { (fontSizeSp * LINE_HEIGHT_FACTOR).sp.toPx() }
    val latestSnapshot = rememberUpdatedState(snapshot)
    LaunchedEffect(revealRequest) {
        val target = revealRequest?.first
        val snap = latestSnapshot.value
        if (target != null && snap != null) {
            val raw = if (target < snap.sbCount) {
                target - snap.backFrom
            } else {
                snap.back.size + (target - snap.sbCount)
            }
            // Matches older than the rendered window clamp to the top; the
            // caller shows an "above visible buffer" notice for those.
            val ordinal = raw.coerceIn(0, snap.back.size + snap.rows.size - 1)
            if (ordinal >= 0 && ordinal < snap.back.size + snap.rows.size) {
                scroll.scrollTo((ordinal * lineHeightPx).toInt().coerceAtLeast(0))
            }
        }
    }

    LaunchedEffect(focused) {
        if (focused) {
            try {
                focusRequester.requestFocus()
            } catch (_: IllegalStateException) {
                // Not attached yet; the tap handler retries.
            }
        }
    }

    val lineHeight = (fontSizeSp * LINE_HEIGHT_FACTOR).sp
    // Monospace advance is ~0.6em; used only to estimate cols for TIOCSWINSZ.
    val cellWidthPx = with(density) { (fontSizeSp.sp.toPx() * CELL_ADVANCE_FACTOR) }

    val keyboardController = LocalSoftwareKeyboardController.current

    Box(
        modifier = modifier
            .background(palette.background)
            .onSizeChanged { size ->
                lastSizePx = size.width to size.height
                resizeJob?.cancel()
                resizeJob = scope.launch {
                    delay(RESIZE_DEBOUNCE_MS)
                    val (w, h) = lastSizePx
                    if (w > 0 && h > 0) {
                        val fontPx = with(density) { fontSizeSp.sp.toPx() }
                        // Subtract scrollbar track width from available width for PTY cols
                        val scrollbarTrackWidthPx = with(density) { SCROLLBAR_TRACK_WIDTH_DP.dp.toPx() }
                        val availWidthPx = w - scrollbarTrackWidthPx
                        val cols = (availWidthPx / (fontPx * CELL_ADVANCE_FACTOR)).toInt().coerceIn(2, 500)
                        val rows = (h / (fontPx * LINE_HEIGHT_FACTOR)).toInt().coerceIn(2, 500)
                        onResize(rows, cols)
                    }
                }
            },
    ) {
        // Main layout: Row with terminal content (scrollable Column) + scrollbar
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            // Terminal content area - takes all available width minus scrollbar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(scroll)
                    .pointerInput(Unit) {
                        // Tap anywhere on terminal to focus and show keyboard
                        detectTapGestures(
                            onTap = {
                                try {
                                    focusRequester.requestFocus()
                                    keyboardController?.show()
                                } catch (_: IllegalStateException) {
                                    // Not attached yet
                                }
                            },
                        )
                    }
            ) {
                if (snapshot != null) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        snapshot.back.forEachIndexed { index, cells ->
                            val unified = snapshot.backFrom + index
                            TerminalLine(
                                cells,
                                cursorCol = -1,
                                showCursor = false,
                                fontSizeSp = fontSizeSp,
                                lineHeight = lineHeight,
                                palette = palette,
                                highlights = highlights[unified].orEmpty(),
                                current = currentHighlight
                                    ?.takeIf { it.line == unified }
                                    ?.let { it.startCol until it.endCol },
                            )
                        }
                        snapshot.rows.forEachIndexed { index, cells ->
                            val unified = snapshot.sbCount + index
                            TerminalLine(
                                cells,
                                cursorCol = if (index == snapshot.cursorRow) snapshot.cursorCol else -1,
                                showCursor = hasFocus && index == snapshot.cursorRow,
                                fontSizeSp = fontSizeSp,
                                lineHeight = lineHeight,
                                palette = palette,
                                highlights = highlights[unified].orEmpty(),
                                current = currentHighlight
                                    ?.takeIf { it.line == unified }
                                    ?.let { it.startCol until it.endCol },
                            )
                        }
                    }
                }
            }

            // Always-visible scrollbar track on the right edge
            ScrollbarTrack(
                scrollState = scroll,
                palette = palette,
                modifier = Modifier
                    .fillMaxHeight()
                    .width(SCROLLBAR_TRACK_WIDTH_DP.dp)
                    .padding(top = 0.dp, bottom = 0.dp, start = 0.dp, end = 0.dp),
            )
        }

        // 1dp transparent IME field - attached but not covering content
        BasicTextField(
            value = imeState,
            onValueChange = { next ->
                when {
                    next.composition != null -> {
                        // Composing: update visual field only, emit nothing, don't update committed text
                        imeState = next
                    }
                    imeState.composition != null && next.composition == null -> {
                        // Composition ended = commit: diff lastCommittedText vs next.text
                        val committed = extractCommittedDelta(lastCommittedText, next.text)
                        committed?.let { onInput(it.toByteArray(StandardCharsets.UTF_8)) }
                        lastCommittedText = next.text
                        imeState = next
                    }
                    else -> {
                        // Normal edit/paste (no composition -> no composition): diff lastCommittedText vs next.text
                        val committed = extractCommittedDelta(lastCommittedText, next.text)
                        committed?.let { onInput(it.toByteArray(StandardCharsets.UTF_8)) }
                        lastCommittedText = next.text
                        imeState = next
                    }
                }
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Text,
                autoCorrectEnabled = false,
                capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(
                onGo = {
                    // Safe submit: only when composition is null
                    if (imeState.composition == null) {
                        onInput(byteArrayOf(0x0D))
                        imeState = TextFieldValue("")
                        lastCommittedText = ""
                    }
                },
            ),
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .alpha(0f)
                .clearAndSetSemantics {}
                .focusRequester(focusRequester)
                .onFocusChanged { hasFocus = it.isFocused }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val bytes: ByteArray? = when (event.key) {
                        Key.Enter, Key.NumPadEnter -> byteArrayOf(0x0D)
                        Key.Backspace -> byteArrayOf(0x7F)
                        Key.Tab -> byteArrayOf(0x09)
                        Key.Escape -> byteArrayOf(0x1B)
                        Key.DirectionUp -> byteArrayOf(0x1B, '['.code.toByte(), 'A'.code.toByte())
                        Key.DirectionDown -> byteArrayOf(0x1B, '['.code.toByte(), 'B'.code.toByte())
                        Key.DirectionRight -> byteArrayOf(0x1B, '['.code.toByte(), 'C'.code.toByte())
                        Key.DirectionLeft -> byteArrayOf(0x1B, '['.code.toByte(), 'D'.code.toByte())
                        else -> null
                    }
                    if (bytes != null) {
                        onInput(bytes)
                        true
                    } else {
                        false
                    }
                },
            textStyle = androidx.compose.ui.text.TextStyle(
                color = Color.Transparent,
                fontSize = 1.sp,
            ),
            cursorBrush = SolidColor(Color.Transparent),
        )
    }
}

private data class Snapshot(
    val back: List<Array<Cell>>,
    /** Unified line index of back[0]; rows[r] is sbCount + r. */
    val backFrom: Int,
    val sbCount: Int,
    val rows: List<Array<Cell>>,
    val cursorRow: Int,
    val cursorCol: Int,
)

/**
 * One terminal row as colored text; the cursor cell renders reversed.
 * Find matches tint the background ([highlights], with [current] brightest).
 * Char offsets address the rendered text (continuation cells skipped), the
 * same addressing TerminalSearch uses.
 */
@Composable
private fun TerminalLine(
    cells: Array<Cell>,
    cursorCol: Int,
    showCursor: Boolean,
    fontSizeSp: Float,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    palette: TerminalPalette,
    highlights: List<IntRange> = emptyList(),
    current: IntRange? = null,
) {
    val annotated = remember(cells, cursorCol, showCursor, palette, highlights, current) {
        // Rendered char index -> cell index (continuation cells skipped).
        val charToCell = IntArray(cells.size)
        var charCount = 0
        for (col in cells.indices) {
            if (cells[col].isContinuation()) {
                charToCell[col] = -1
            } else {
                charToCell[col] = charCount++
            }
        }
        fun matchAt(charIdx: Int): Boolean = highlights.any { charIdx in it }
        buildAnnotatedString {
            var col = 0
            var rendered = 0
            while (col < cells.size) {
                val cell = cells[col]
                if (cell.isContinuation()) {
                    col++
                    continue
                }
                val charIdx = charToCell[col]
                val isCursor = showCursor && col == cursorCol
                val fg = if (isCursor) palette.cursorFg else palette.fg(cell.fg)
                val bg = if (isCursor) {
                    palette.cursorBg
                } else if (current != null && charIdx in current) {
                    palette.searchCurrentBg
                } else if (matchAt(charIdx)) {
                    palette.searchBg
                } else {
                    palette.bg(cell.bg)
                }
                withStyle(
                    SpanStyle(
                        color = fg,
                        background = bg,
                        fontWeight = if (cell.bold) FontWeight.Bold else FontWeight.Normal,
                    ),
                ) {
                    append(if (cell.ch == '\u0000') ' ' else cell.ch)
                }
                rendered++
                col++
            }
            // Cursor past end of line.
            if (showCursor && cursorCol >= rendered) {
                withStyle(SpanStyle(color = palette.cursorFg, background = palette.cursorBg)) {
                    append(' ')
                }
            }
            // Keep the line height stable for empty rows.
            if (rendered == 0 && !(showCursor && cursorCol >= 0)) {
                append(' ')
            }
        }
    }
    Text(
        text = annotated,
        fontSize = fontSizeSp.sp,
        lineHeight = lineHeight,
        fontFamily = FontFamily.Monospace,
        softWrap = false,
        maxLines = 1,
    )
}

/**
 * Pure scrollbar math functions for testability and reuse.
 * All calculations in pixels.
 * Visible for testing (same module).
 */
internal object TerminalScrollbarMath {
    /**
     * True while the viewport is at (or within [stickPx] of) the bottom, so new output should auto-follow.
     */
    fun isPinnedToBottom(value: Int, maxValue: Int, stickPx: Int): Boolean = value >= maxValue - stickPx

    /**
     * Computes thumb size in pixels.
     * @param viewportSize Viewport size in pixels
     * @param contentSize Total content size in pixels
     * @param trackHeight Track height in pixels
     * @param minThumbSizePx Minimum thumb size in pixels (touch target)
     * @return Thumb size in pixels, clamped to [0, trackHeight]; returns 0 for non-finite/negative track
     */
    fun computeThumbSizePx(
        viewportSize: Float,
        contentSize: Float,
        trackHeight: Float,
        minThumbSizePx: Float
    ): Float {
        // Handle non-finite or invalid inputs
        if (!trackHeight.isFinite() || trackHeight <= 0f ||
            !contentSize.isFinite() || contentSize <= 0f ||
            !viewportSize.isFinite() || viewportSize <= 0f ||
            !minThumbSizePx.isFinite() || minThumbSizePx <= 0f) {
            return 0f
        }
        if (viewportSize >= contentSize) {
            return trackHeight
        }
        val raw = (viewportSize / contentSize) * trackHeight
        if (!raw.isFinite()) return 0f
        // Clamp min thumb size to track height first, then clamp result to [0, trackHeight]
        val effectiveMin = minThumbSizePx.coerceAtMost(trackHeight)
        return raw.coerceIn(effectiveMin, trackHeight)
    }

    /**
     * Computes thumb offset from track top in pixels.
     * @param value Current scroll value
     * @param maxValue Maximum scroll value
     * @param trackHeight Track height in pixels
     * @param thumbSizePx Thumb size in pixels
     * @return Thumb offset in pixels, clamped to [0, trackHeight - thumbSizePx]
     */
    fun computeThumbOffsetPx(
        value: Float,
        maxValue: Float,
        trackHeight: Float,
        thumbSizePx: Float
    ): Float {
        if (!value.isFinite() || !maxValue.isFinite() || !trackHeight.isFinite() || !thumbSizePx.isFinite()) {
            return 0f
        }
        if (maxValue <= 0f || trackHeight <= thumbSizePx || thumbSizePx <= 0f) {
            return 0f
        }
        val ratio = value / maxValue
        if (!ratio.isFinite()) return 0f
        val maxOffset = trackHeight - thumbSizePx
        val offset = (ratio * maxOffset)
        if (!offset.isFinite()) return 0f
        return offset.coerceIn(0f, maxOffset)
    }

    /**
     * Computes scroll value from thumb drag position.
     * @param dragOffsetPx New thumb offset from track top in pixels
     * @param maxValue Maximum scroll value
     * @param trackHeight Track height in pixels
     * @param thumbSizePx Thumb size in pixels
     * @return New scroll value, clamped to [0, maxValue]
     */
    fun computeValueFromDragPx(
        dragOffsetPx: Float,
        maxValue: Float,
        trackHeight: Float,
        thumbSizePx: Float
    ): Float {
        if (!dragOffsetPx.isFinite() || !maxValue.isFinite() || !trackHeight.isFinite() || !thumbSizePx.isFinite()) {
            return 0f
        }
        if (maxValue <= 0f || trackHeight <= thumbSizePx || thumbSizePx <= 0f) {
            return 0f
        }
        val maxOffset = trackHeight - thumbSizePx
        if (maxOffset <= 0f) return 0f
        val ratio = (dragOffsetPx / maxOffset).coerceIn(0f, 1f)
        if (!ratio.isFinite()) return 0f
        val newValue = ratio * maxValue
        if (!newValue.isFinite()) return 0f
        return newValue.coerceIn(0f, maxValue)
    }

    /**
     * Computes scroll value from track tap position.
     * @param tapY Tap Y position relative to track top in pixels
     * @param maxValue Maximum scroll value
     * @param trackHeight Track height in pixels
     * @param thumbSizePx Thumb size in pixels
     * @return New scroll value, clamped to [0, maxValue]
     */
    fun computeValueFromTapPx(
        tapY: Float,
        maxValue: Float,
        trackHeight: Float,
        thumbSizePx: Float
    ): Float {
        if (!tapY.isFinite() || !maxValue.isFinite() || !trackHeight.isFinite() || !thumbSizePx.isFinite()) {
            return 0f
        }
        if (maxValue <= 0f || trackHeight <= thumbSizePx || thumbSizePx <= 0f) {
            return 0f
        }
        // Center thumb on tap position
        val targetOffsetPx = (tapY - thumbSizePx / 2).coerceIn(0f, trackHeight - thumbSizePx)
        return computeValueFromDragPx(targetOffsetPx, maxValue, trackHeight, thumbSizePx)
    }
}

/**
 * Always-visible scrollbar track with draggable thumb.
 * Pure internal math: thumb size = viewportSize / contentSize * trackHeight (min 48dp touch target).
 * Offset = value / maxValue * (trackHeight - thumbSize). Clamped. Track visible even when maxValue == 0.
 */
@Composable
private fun ScrollbarTrack(
    scrollState: androidx.compose.foundation.ScrollState,
    palette: TerminalPalette,
    modifier: Modifier = Modifier,
) {
    val trackColor = palette.background.copy(alpha = 0.5f)
    val thumbColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val minThumbSizePx = with(density) { MIN_THUMB_SIZE_DP.dp.toPx() }
    val scrollbarDesc = stringResource(R.string.scrollbar_vertical)

    // Scrollbar math using pure functions
    val maxValue = scrollState.maxValue.toFloat()
    val value = scrollState.value.toFloat()
    val viewportSize = scrollState.viewportSize.toFloat()
    val trackHeightPx = scrollState.viewportSize.toFloat()

    // Content size = maxValue + viewportSize (when maxValue > 0)
    // When maxValue == 0, content fits in viewport, thumb fills track
    val contentSize = if (maxValue > 0f) (maxValue + viewportSize) else viewportSize

    // Thumb size proportional to viewport/content ratio, minimum MIN_THUMB_SIZE_PX
    val thumbSizePx = TerminalScrollbarMath.computeThumbSizePx(
        viewportSize, contentSize, trackHeightPx, minThumbSizePx
    )

    // Thumb offset from top
    val thumbOffsetPx = TerminalScrollbarMath.computeThumbOffsetPx(
        value, maxValue, trackHeightPx, thumbSizePx
    )

    // Track background + tap-to-jump (separate pointerInput from thumb drag)
    // Keys include maxValue, thumbSizePx, trackHeightPx so the suspend block restarts
    // when layout provides real sizes (first composition has 0s). The tap handler
    // reads scrollState.value directly to avoid stale 'value' capture.
    Box(
        modifier = modifier
            .width(SCROLLBAR_TRACK_WIDTH_DP.dp)
            .fillMaxHeight()
            .background(trackColor)
            .pointerInput(maxValue, thumbSizePx, trackHeightPx) {
                // Tap on track to jump
                detectTapGestures(
                    onTap = { offset ->
                        val tapY = offset.y
                        val newValue = TerminalScrollbarMath.computeValueFromTapPx(
                            tapY, maxValue, trackHeightPx, thumbSizePx
                        )
                        val currentValue = scrollState.value.toFloat()
                        if (newValue != currentValue) {
                            scope.launch { scrollState.animateScrollTo(newValue.roundToInt()) }
                        }
                    },
                )
            }
            .semantics {
                contentDescription = scrollbarDesc
            },
    ) {
        // Thumb - use Column with Spacer for vertical positioning
        Column {
            Spacer(Modifier.height(with(density) { thumbOffsetPx.toDp() }))
            Box(
                modifier = Modifier
                    .width(SCROLLBAR_TRACK_WIDTH_DP.dp)
                    .height(with(density) { thumbSizePx.toDp() })
                    .background(thumbColor)
                    // Keys include maxValue, thumbSizePx, trackHeightPx so the suspend block restarts
                    // when layout provides real sizes (first composition has 0s). The drag handler
                    // reads scrollState.value directly to avoid stale 'value' capture.
                    .pointerInput(maxValue, thumbSizePx, trackHeightPx) {
                        // Drag thumb
                        detectDragGestures(
                            onDragStart = { },
                            onDrag = { change, dragAmount ->
                                change.consumeAllChanges()
                                val dragDeltaPx = dragAmount.y
                                // Recompute current thumb offset from latest scrollState.value to avoid stale jumps
                                val currentValue = scrollState.value.toFloat()
                                val currentThumbOffsetPx = TerminalScrollbarMath.computeThumbOffsetPx(
                                    currentValue, maxValue, trackHeightPx, thumbSizePx
                                )
                                val newOffsetPx = (currentThumbOffsetPx + dragDeltaPx).coerceIn(0f, trackHeightPx - thumbSizePx)
                                val newValue = TerminalScrollbarMath.computeValueFromDragPx(
                                    newOffsetPx, maxValue, trackHeightPx, thumbSizePx
                                )
                                if (newValue != currentValue) {
                                    scope.launch { scrollState.scrollTo(newValue.roundToInt()) }
                                }
                            },
                            onDragEnd = { },
                            onDragCancel = { },
                        )
                    }
                    .semantics {
                        contentDescription = scrollbarDesc
                    }
            )
        }
    }
}

/**
 * Extracts the committed delta between old committed text and new text.
 * Returns the string to send to PTY (DEL per removed Unicode code point + UTF-8 suffix),
 * or null if no change.
 * This is a pure function for unit testing.
 * Visible for testing (same module).
 */
internal fun extractCommittedDelta(oldCommitted: String, newText: String): String? {
    val common = oldCommitted.commonPrefixWith(newText).length
    // Count Unicode code points removed, not code units
    val removedCodePoints = oldCommitted.substring(common).codePointCount(0, oldCommitted.length - common)
    val added = newText.substring(common)
    if (removedCodePoints == 0 && added.isEmpty()) {
        return null
    }
    val builder = StringBuilder()
    repeat(removedCodePoints) { builder.append('\u007F') } // DEL per removed Unicode code point
    builder.append(added)
    return builder.toString()
}

private const val LINE_HEIGHT_FACTOR = 1.25f
private const val CELL_ADVANCE_FACTOR = 0.6f
private const val RESIZE_DEBOUNCE_MS = 150L
internal const val SCROLL_STICK_PX = 48
private const val SCROLLBAR_WIDTH_DP = 6
private const val SCROLLBAR_TRACK_WIDTH_DP = 20 // Touch-friendly track width (16-24dp)
private const val MIN_THUMB_SIZE_DP = 48 // Minimum touch target in dp

/**
 * Rendered scrollback cap (frame budget). Search covers the full buffer;
 * matches older than this are counted but not rendered — callers show a
 * notice via [renderedFrom].
 */
const val MAX_RENDER_SCROLLBACK = 300

/** Unified line index of the oldest rendered line (sbCount - cap, floored). */
fun renderedFrom(sbCount: Int): Int = (sbCount - MAX_RENDER_SCROLLBACK).coerceAtLeast(0)
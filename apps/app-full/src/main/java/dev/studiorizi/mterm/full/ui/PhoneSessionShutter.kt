package dev.studiorizi.mterm.full.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
// import androidx.compose.foundation.layout.weight - removed due to internal access issue with Kotlin 2.2
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.studiorizi.mterm.core.session_core.SessionRuntime
import dev.studiorizi.mterm.core.session_core.SessionState
import dev.studiorizi.mterm.full.R
import dev.studiorizi.mterm.full.SessionDetailPane
import dev.studiorizi.mterm.full.SshDialog
import dev.studiorizi.mterm.full.SshTrustDialog
import dev.studiorizi.mterm.full.ui.TButton
import dev.studiorizi.mterm.full.ui.TFilterChip
import dev.studiorizi.mterm.full.ui.TerminalPalette
import dev.studiorizi.mterm.full.ui.TerminalViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Phone-specific top pull-down shutter layout.
 *
 * Used when [isPhoneFormFactor] (smallestScreenWidthDp < 600) regardless of orientation.
 * Tablets (>= 600dp) use the existing sideBySide/Column layout.
 *
 * States:
 * - Closed: horizontally scrollable session chips + fixed "+" button in ONE row
 * - Open: scrollable wrapping action buttons (close selected, new Android, new Debian,
 *   stop all, root chroot with gate, Linux setup, Storage, New SSH)
 *
 * Terminal detail (SessionDetailPane) stays below in both states.
 * Selecting a chip does NOT force the shutter open.
 * Open/closed state survives rotation via [rememberSaveable].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneShutterLayout(
    vm: TerminalViewModel,
    palette: TerminalPalette,
    termHeight: Dp,
    gutter: Dp,
    onNavigate: (String) -> Unit, // "settings" | "storage" | "diagnostics" | "linux" | "ssh"
) {
    val context = LocalContext.current
    val sessions by vm.sessions.collectAsState()

    // Shutter open/closed state persists across rotation
    var shutterOpen by rememberSaveable { mutableStateOf(false) }

    // Selected session ID - cleared when session stops via effects
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var splitId by rememberSaveable { mutableStateOf<String?>(null) }

    // UI state
    var sshOpen by remember { mutableStateOf(false) }
    var newSessionMenuOpen by remember { mutableStateOf(false) }

    // Auto-select first session if none selected and sessions exist
    LaunchedEffect(sessions.keys.toList()) {
        if (selectedId == null && sessions.isNotEmpty()) {
            selectedId = sessions.keys.first()
        } else if (selectedId != null && selectedId !in sessions.keys) {
            selectedId = sessions.keys.firstOrNull()
            splitId = if (splitId != null && splitId !in sessions.keys) null else splitId
        }
    }

    // Clear stale selected/split IDs when sessions are stopped/closed
    LaunchedEffect(sessions.keys.toList()) {
        if (selectedId != null && selectedId !in sessions.keys) {
            selectedId = null
        }
        if (splitId != null && splitId !in sessions.keys) {
            splitId = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Shutter handle - always visible, 48dp touch target
        ShutterHandle(
            open = shutterOpen,
            onToggle = { shutterOpen = !shutterOpen },
        )

        // Shutter content area - scrollable so it never covers terminal permanently
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (shutterOpen) ShutterHeight.open.dp else ShutterHeight.closed.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            if (shutterOpen) {
                ShutterActions(
                    context = context,
                    vm = vm,
                    selectedId = selectedId,
                    onCloseSelected = { selectedId?.let { vm.stopSession(it) }; shutterOpen = false },
                    onNewAndroid = { vm.newAndroidShell(context); shutterOpen = false },
                    onNewDebian = { vm.newDebianProot(context); shutterOpen = false },
                    onStopAll = { vm.stopAll(context); shutterOpen = false },
                    onLinuxSetup = { onNavigate("linux"); shutterOpen = false },
                    onStorage = { onNavigate("storage"); shutterOpen = false },
                    onSsh = { sshOpen = true },
                    onShutterClose = { shutterOpen = false },
                    rootChrootSupported = vm.rootChrootSupported.collectAsState().value == true,
                )
            } else {
                ShutterChips(
                    sessions = sessions,
                    selectedId = selectedId,
                    onSelect = { id ->
                        selectedId = id
                        // Does NOT open shutter - selection only
                    },
                    onNewSessionMenu = { newSessionMenuOpen = true },
                )
            }
        }

        // Terminal detail pane - ALWAYS visible below shutter
        SessionDetailPane(
            vm = vm,
            termHeight = termHeight,
            palette = palette,
            gutter = gutter,
            sessionId = selectedId,
            splitId = splitId,
            onSplitChange = { splitId = it },
        )

        // SSH dialog overlay
        if (sshOpen) {
            SshDialog(
                vm = vm,
                onDismiss = { sshOpen = false },
                onConnected = { id ->
                    selectedId = id
                    shutterOpen = false // Collapse shutter on new SSH session
                    sshOpen = false
                },
            )
        }

        // Trust dialog
        val trustReqs by vm.sshTrustRequests.collectAsState()
        trustReqs.firstOrNull()?.let { req ->
            SshTrustDialog(vm = vm, req = req)
        }
    }

    // New session dropdown menu (for both open and closed states)
    DropdownMenu(
        expanded = newSessionMenuOpen,
        onDismissRequest = { newSessionMenuOpen = false },
    ) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.new_android_shell)) },
            onClick = {
                vm.newAndroidShell(context)
                newSessionMenuOpen = false
                shutterOpen = false
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.new_debian_proot)) },
            onClick = {
                vm.newDebianProot(context)
                newSessionMenuOpen = false
                shutterOpen = false
            },
        )
    }
}

/** Shutter height constants for closed/open states. */
private object ShutterHeight {
    const val closed = 48 // dp - single row height (chip row + plus button inline)
    const val open = 280  // dp - action buttons grid, scrollable if needed
}

/**
 * Always-visible shutter handle (48dp height, full width).
 * Tap to toggle, drag vertically to open/close.
 * Accessibility: role=Button, expandable, stateDescription.
 */
@Composable
private fun ShutterHandle(
    open: Boolean,
    onToggle: () -> Unit,
) {
    val dragThresholdPx = with(LocalDensity.current) { 16.dp.toPx() }
    var accumulatedDrag by remember { mutableStateOf(0f) }
    var hasToggledThisDrag by remember { mutableStateOf(false) }
    // Read latest 'open' and 'onToggle' at gesture time without restarting
    // the pointerInput (which would cancel an in-progress drag).
    val currentOpen by rememberUpdatedState(open)
    val currentOnToggle by rememberUpdatedState(onToggle)
    val contentDesc = stringResource(if (open) R.string.shutter_close else R.string.shutter_open)
    val stateDesc = stringResource(if (open) R.string.shutter_state_open else R.string.shutter_state_closed)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .semantics {
                role = Role.Button
                contentDescription = contentDesc
                stateDescription = stateDesc
            }
            // Separate pointerInput for tap
            .pointerInput(Unit) {
                detectTapGestures(onTap = { _ -> currentOnToggle() })
            }
            // Separate pointerInput for vertical drag
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onVerticalDrag = { _, delta ->
                        accumulatedDrag += delta
                        // Use test helper for consistent behavior; read latest 'open' via rememberUpdatedState
                        if (!hasToggledThisDrag && shouldToggleShutterFromDrag(accumulatedDrag, currentOpen, dragThresholdPx)) {
                            hasToggledThisDrag = true
                            currentOnToggle()
                        }
                    },
                    onDragEnd = {
                        accumulatedDrag = 0f
                        hasToggledThisDrag = false
                    },
                )
            }
            .clip(RoundedCornerShape(0.dp))
    ) {
        // Center drag indicator
        Box(
            modifier = Modifier
                .width(32.dp)
                .height(4.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                .align(Alignment.Center)
        )
    }
}

/**
 * Closed shutter: ONE row with horizontally scrollable session chips (weight 1f)
 * + fixed 48dp "+" button alongside (not in scroll area, not clipped).
 */
@Composable
private fun ShutterChips(
    sessions: Map<String, SessionRuntime>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onNewSessionMenu: () -> Unit,
) {
    val gutter = 16.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = gutter)
            .height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Scrollable session chips area - takes remaining space
        Box(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
        ) {
            Row(
                modifier = Modifier.padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (sessions.isEmpty()) {
                    Text(
                        stringResource(R.string.session_empty),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    sessions.values.forEach { runtime ->
                        val state = runtime.state.collectAsState().value
                        TFilterChip(
                            selected = selectedId == runtime.spec.id,
                            onClick = { onSelect(runtime.spec.id) },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.session_chip,
                                        runtime.spec.title,
                                        sessionStateText(state),
                                    ),
                                    maxLines = 1,
                                )
                            },
                        )
                    }
                }
            }
        }

        // Fixed "+" button - always visible, not scrollable, 48dp height
        TFilterChip(
            selected = false,
            onClick = onNewSessionMenu,
            label = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.new_session_menu))
                }
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
        )
    }
}

/**
 * Open shutter: wrapping action buttons using FlowRow for narrow phones.
 * All actions close shutter after execution (via callbacks).
 * Root action also closes shutter.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShutterActions(
    context: Context,
    vm: TerminalViewModel,
    selectedId: String?,
    onCloseSelected: () -> Unit,
    onNewAndroid: () -> Unit,
    onNewDebian: () -> Unit,
    onStopAll: () -> Unit,
    onLinuxSetup: () -> Unit,
    onStorage: () -> Unit,
    onSsh: () -> Unit,
    onShutterClose: () -> Unit,
    rootChrootSupported: Boolean,
) {
    val canCloseSelected = selectedId != null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Session actions - FlowRow wraps on narrow phones
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TButton(onClick = onCloseSelected, enabled = canCloseSelected) {
                Text(stringResource(R.string.close_selected))
            }
            TButton(onClick = onNewAndroid) {
                Text(stringResource(R.string.new_android_shell))
            }
            TButton(onClick = onNewDebian) {
                Text(stringResource(R.string.new_debian_proot))
            }
            TButton(onClick = onStopAll) {
                Text(stringResource(R.string.stop_all))
            }
            TButton(onClick = { vm.newRootChroot(context); onShutterClose() }, enabled = rootChrootSupported) {
                Text(stringResource(R.string.new_root_chroot))
            }
        }

        // System actions - FlowRow wraps on narrow phones
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TButton(onClick = onLinuxSetup) {
                Text(stringResource(R.string.linux_setup))
            }
            TButton(onClick = onStorage) {
                Text(stringResource(R.string.storage))
            }
            TButton(onClick = onSsh) {
                Text(stringResource(R.string.new_ssh))
            }
        }

        // Error/exit banners (mirrored from SessionListPane)
        vm.lastError.collectAsState().value?.let { error ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TFilterChip(
                    selected = false,
                    onClick = { vm.clearError() },
                    label = { Text(stringResource(R.string.dismiss)) },
                )
            }
        }
        vm.lastExit.collectAsState().value?.let { exit ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    exit,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                TFilterChip(
                    selected = false,
                    onClick = { vm.clearExit() },
                    label = { Text(stringResource(R.string.dismiss)) },
                )
            }
        }
    }
}

/**
 * Phone classification helper: true if smallestScreenWidthDp < 600 (phone form factor).
 * Pure function for testability.
 */
fun isPhoneFormFactor(smallestScreenWidthDp: Int): Boolean = smallestScreenWidthDp < 600

/**
 * Drag decision helper: true if vertical drag delta exceeds threshold (open on drag down, close on drag up).
 * Pure function for testability.
 */
internal fun shouldToggleShutterFromDrag(dragDeltaY: Float, open: Boolean, thresholdPx: Float): Boolean {
    // Drag down (positive) opens when closed; drag up (negative) closes when open
    return if (open) {
        dragDeltaY < -thresholdPx // Drag up to close
    } else {
        dragDeltaY > thresholdPx  // Drag down to open
    }
}

/** Localized session lifecycle state (never a raw enum name). */
@Composable
private fun sessionStateText(state: SessionState): String =
    stringResource(
        when (state) {
            SessionState.CREATED -> R.string.session_created
            SessionState.STARTING -> R.string.session_starting
            SessionState.RUNNING -> R.string.session_running
            SessionState.EXITED -> R.string.session_exited
            SessionState.FAILED -> R.string.session_failed
        },
    )
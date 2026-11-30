package ai.anya.companion.feature.sessions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.anya.companion.core.designsystem.component.AnyaEmptyState
import ai.anya.companion.core.designsystem.component.GroupedDivider
import ai.anya.companion.core.designsystem.component.GroupedListRow
import ai.anya.companion.core.designsystem.component.GroupedPageScaffold
import ai.anya.companion.core.designsystem.component.GroupedPageTitle
import ai.anya.companion.core.designsystem.component.groupedPageColor
import ai.anya.companion.core.designsystem.component.AnyaSegmentedControl
import ai.anya.companion.core.designsystem.component.AnyaPullToRefreshBox
import ai.anya.companion.core.designsystem.component.AnyaSheetActionRow
import ai.anya.companion.core.designsystem.component.AnyaSheetCard
import ai.anya.companion.core.designsystem.component.AnyaSheetHeader
import ai.anya.companion.core.designsystem.haptic.rememberAnyaHaptics
import ai.anya.companion.core.designsystem.theme.AnyaSpace
import ai.anya.companion.core.designsystem.theme.LocalDarkTheme
import ai.anya.companion.core.model.session.ChatSessionSummary
import ai.anya.companion.core.model.session.AgentRunState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun ArchivedSessionsRoute(
    onBack: () -> Unit,
    onOpenSession: (sessionId: String, messageId: String?) -> Unit = { _, _ -> },
    viewModel: ArchivedSessionsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    var segment by rememberSaveable { mutableIntStateOf(0) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        viewModel.refresh()
    }
    GroupedPageScaffold(
        onBack = onBack,
        title = stringResource(R.string.sessions_archived_title),
        actions = {
            IconButton(onClick = { showSearch = true }) {
                Icon(Icons.Rounded.Search, stringResource(R.string.sessions_search))
            }
        },
    ) {
        ArchivedSessionsContent(
            state = state,
            segmentIndex = segment,
            onSegmentSelect = { segment = it },
            onRefresh = viewModel::refresh,
            onToggleWorkspace = viewModel::toggleWorkspace,
            onRestoreSession = viewModel::restore,
            onRestoreWorkspace = viewModel::restoreWorkspace,
            onOpenSession = { id -> onOpenSession(id, null) },
        )
    }
    if (showSearch) {
        val searchSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = {
                showSearch = false
                viewModel.clearSearch()
            },
            sheetState = searchSheetState,
            containerColor = groupedPageColor(),
            tonalElevation = 0.dp,
        ) {
            SessionSearchPanel(
                state = searchState,
                onQueryChange = viewModel::onSearchQueryChange,
                onOpenSession = { sessionId, messageId ->
                    onOpenSession(sessionId, messageId)
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ArchivedSessionsContent(
    state: ArchivedSessionsUiState,
    segmentIndex: Int,
    onSegmentSelect: (Int) -> Unit,
    onRefresh: () -> Unit,
    onToggleWorkspace: (String) -> Unit,
    onRestoreSession: (String) -> Unit,
    onRestoreWorkspace: (String) -> Unit,
    onOpenSession: (String) -> Unit,
) {
    var pendingSession by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingWorkspaceId by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingSessionObj = pendingSession?.let { id ->
        state.quickAskSessions.firstOrNull { it.id == id }
            ?: state.workspaceGroups.asSequence().flatMap { it.sessions.asSequence() }
                .firstOrNull { it.id == id }
    }
    val pendingWorkspace = pendingWorkspaceId?.let { id ->
        state.workspaceGroups.firstOrNull { it.workspace.id == id }
    }
    val chatsScroll = rememberLazyListState()
    val workspacesScroll = rememberLazyListState()
    val isChats = segmentIndex == 0
    val empty = if (isChats) state.quickAskSessions.isEmpty() else state.workspaceGroups.isEmpty()
    AnyaPullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            state = if (isChats) chatsScroll else workspacesScroll,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "heading") {
                GroupedPageTitle(stringResource(R.string.sessions_archived_title))
            }
            stickyHeader(key = "segments") {
                val colors = MaterialTheme.colorScheme
                val dark = LocalDarkTheme.current
                AnyaSegmentedControl(
                    options = listOf(stringResource(R.string.sessions_ask), stringResource(R.string.sessions_workspace)),
                    selectedIndex = segmentIndex,
                    onSelect = onSegmentSelect,
                    selectedContainerColor = if (dark) colors.onSurface else colors.surface,
                    selectedTextColor = if (dark) colors.background else colors.onBackground,
                    modifier = Modifier.fillMaxWidth().background(groupedPageColor()).padding(top = 10.dp, bottom = 12.dp),
                )
            }
            if (empty && !state.isRefreshing) {
                item(key = "empty") {
                    AnyaEmptyState(
                        icon = Icons.Outlined.Inventory2,
                        title = stringResource(if (isChats) R.string.sessions_archived_empty_title else R.string.sessions_archived_workspaces_empty),
                        subtitle = if (isChats) stringResource(R.string.sessions_archived_empty_subtitle) else null,
                        modifier = Modifier.fillParentMaxHeight(0.6f),
                    )
                }
            } else if (isChats) {
                itemsIndexed(state.quickAskSessions, key = { _, chat -> "chat-${chat.id}" }) { i, chat ->
                    ArchivedChatRow(
                        chat, first = i == 0, last = i == state.quickAskSessions.lastIndex,
                        onOpen = { onOpenSession(chat.id) }, onRestore = { pendingSession = chat.id },
                    )
                }
            } else {
                state.workspaceGroups.forEach { group ->
                    val id = group.workspace.id
                    val expanded = id in state.expandedWorkspaceIds
                    item(key = "workspace-$id") {
                        Spacer(Modifier.height(8.dp))
                        GroupedListRow(first = true, last = !expanded) {
                            ArchivedRow(
                                title = group.workspace.name,
                                subtitle = pluralStringResource(R.plurals.sessions_archived_workspace_chats, group.sessions.size, group.sessions.size),
                                restoreLabel = stringResource(R.string.sessions_restore_named_workspace, group.workspace.name),
                                onOpen = { onToggleWorkspace(id) },
                                onOpenLabel = stringResource(if (expanded) R.string.sessions_collapse_workspace else R.string.sessions_expand_workspace),
                                onRestore = { pendingWorkspaceId = id },
                                leading = { Icon(if (expanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight, null) },
                            )
                        }
                    }
                    if (expanded && group.sessions.isEmpty()) {
                        item(key = "empty-$id") {
                            GroupedListRow(first = false, last = true) {
                                Column {
                                    GroupedDivider()
                                    Text(
                                        stringResource(R.string.sessions_workspace_empty),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    )
                                }
                            }
                        }
                    } else if (expanded) {
                        itemsIndexed(group.sessions, key = { _, chat -> "chat-${chat.id}" }) { i, chat ->
                            ArchivedChatRow(
                                chat, first = false, last = i == group.sessions.lastIndex, nested = true,
                                onOpen = { onOpenSession(chat.id) }, onRestore = { pendingSession = chat.id },
                            )
                        }
                    }
                }
            }
        }
    }
    pendingSessionObj?.let { session ->
        RestoreSessionSheet(
            session = session,
            onRestore = {
                pendingSession = null
                onRestoreSession(session.id)
            },
            onDismiss = { pendingSession = null },
        )
    }
    pendingWorkspace?.let { group ->
        RestoreWorkspaceSheet(
            workspaceName = group.workspace.name,
            sessionCount = group.sessions.size,
            onRestore = {
                pendingWorkspaceId = null
                onRestoreWorkspace(group.workspace.id)
            },
            onDismiss = { pendingWorkspaceId = null },
        )
    }
}

@Composable
private fun ArchivedChatRow(
    chat: ChatSessionSummary,
    first: Boolean,
    last: Boolean,
    nested: Boolean = false,
    onOpen: () -> Unit,
    onRestore: () -> Unit,
) {
    val title = chat.title.ifBlank { stringResource(R.string.sessions_delete_untitled) }
    GroupedListRow(first, last) {
        Column {
            val indent = if (nested) 48.dp else 16.dp
            if (!first) GroupedDivider(startIndent = indent)
            val updated = formatSessionTime(chat.updatedAtEpochMs)
            ArchivedRow(
                title = title,
                subtitle = if (chat.runState == AgentRunState.Idle) updated else "$updated · ${statusLabel(chat.runState)}",
                restoreLabel = stringResource(R.string.sessions_restore_named_chat, title),
                onOpen = onOpen,
                onRestore = onRestore,
                startPadding = indent,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArchivedRow(
    title: String,
    subtitle: String,
    restoreLabel: String,
    onOpen: () -> Unit,
    onRestore: () -> Unit,
    onOpenLabel: String? = null,
    startPadding: androidx.compose.ui.unit.Dp = 16.dp,
    leading: (@Composable () -> Unit)? = null,
) {
    val haptics = rememberAnyaHaptics()
    Row(
        modifier = Modifier.fillMaxWidth()
            .combinedClickable(
                role = Role.Button,
                onClickLabel = onOpenLabel,
                onClick = onOpen,
                onLongClickLabel = restoreLabel,
                onLongClick = {
                    haptics.longPress()
                    onRestore()
                },
            )
            .heightIn(min = 64.dp)
            .padding(start = startPadding, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Column(
            modifier = Modifier.weight(1f).padding(start = if (leading == null) 0.dp else 8.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface,
                fontWeight = if (leading != null) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onRestore) {
            Icon(Icons.Outlined.Unarchive, restoreLabel, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestoreSessionSheet(
    session: ChatSessionSummary,
    onRestore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val title = session.title.ifBlank { stringResource(R.string.sessions_delete_untitled) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
    ) {
        // Apple HIG action sheet: centered title block, opaque action card, cancel card.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnyaSpace.Lg)
                .padding(bottom = AnyaSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(AnyaSpace.Sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnyaSheetHeader(
                title = stringResource(R.string.sessions_actions_title),
                subtitle = title,
            )
            Spacer(modifier = Modifier.height(AnyaSpace.Xs))
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.sessions_restore),
                    color = MaterialTheme.colorScheme.primary,
                    onClick = onRestore,
                )
            }
            // Cancel lives on its own card, separated from the actions — the
            // action-sheet cancel pattern.
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.sessions_delete_cancel),
                    emphasized = true,
                    onClick = onDismiss,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestoreWorkspaceSheet(
    workspaceName: String,
    sessionCount: Int,
    onRestore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
    ) {
        // Apple HIG action sheet: centered title block with the body as the secondary
        // line, the emphasized restore on its own card, cancel last.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnyaSpace.Lg)
                .padding(bottom = AnyaSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(AnyaSpace.Sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnyaSheetHeader(
                title = stringResource(R.string.sessions_workspace_actions_title),
                subtitle = stringResource(
                    R.string.sessions_workspace_restore_body,
                    workspaceName,
                    sessionCount,
                ),
            )
            Spacer(modifier = Modifier.height(AnyaSpace.Xs))
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.sessions_workspace_restore),
                    color = MaterialTheme.colorScheme.primary,
                    onClick = onRestore,
                )
            }
            // Cancel lives on its own card, separated from the actions — the
            // action-sheet cancel pattern.
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.sessions_delete_cancel),
                    emphasized = true,
                    onClick = onDismiss,
                )
            }
        }
    }
}

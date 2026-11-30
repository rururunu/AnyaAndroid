package ai.anya.companion.feature.approval

import ai.anya.companion.core.designsystem.component.GroupedDivider
import ai.anya.companion.core.designsystem.component.GroupedListRow
import ai.anya.companion.core.designsystem.component.groupedPageColor
import ai.anya.companion.core.model.inbox.InboxResultRecord
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.anya.companion.core.designsystem.component.AnyaEmptyState
import ai.anya.companion.core.designsystem.component.AnyaGlassSegmentedControl
import ai.anya.companion.core.designsystem.component.AnyaSheetActionRow
import ai.anya.companion.core.designsystem.component.AnyaSheetCard
import ai.anya.companion.core.designsystem.component.AnyaSheetHeader
import ai.anya.companion.core.designsystem.haptic.rememberAnyaHaptics
import ai.anya.companion.core.designsystem.theme.AnyaColors
import ai.anya.companion.core.designsystem.theme.AnyaSpace
import ai.anya.companion.core.model.approval.ApprovalKind
import ai.anya.companion.core.model.inbox.InboxResultKind
import ai.anya.companion.core.model.session.SharedFileStatus
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.launch

@Composable
public fun ApprovalRoute(
    onOpenSession: (sessionId: String) -> Unit,
    viewModel: ApprovalViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ApprovalTabContent(
        state = state,
        onOpenSession = onOpenSession,
        onDeleteResult = viewModel::deleteResult,
        onClearResults = viewModel::clearResults,
    )
}

@Composable
public fun ApprovalTabContent(
    state: ApprovalUiState,
    onOpenSession: (sessionId: String) -> Unit,
    onDeleteResult: (String) -> Unit = {},
    onClearResults: () -> Unit,
    pagerState: PagerState = rememberPagerState(pageCount = { 2 }),
) {
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingClear by rememberSaveable { mutableStateOf(false) }
    val pendingDeleteItem = state.results.firstOrNull { it.record.id == pendingDelete }
    val scope = rememberCoroutineScope()
    val segmentProgress = pagerState.currentPage + pagerState.currentPageOffsetFraction

    val pageBackground = groupedPageColor()
    // Keep the segment and its backdrop on sibling layers to avoid a RenderNode cycle.
    val segmentBackdrop = rememberLayerBackdrop {
        drawRect(pageBackground)
        drawContent()
    }
    val segmentLabels = listOf(
        stringResource(R.string.inbox_tab_pending),
        stringResource(R.string.inbox_tab_results),
    )
    val segmentLayout = Modifier
        .fillMaxWidth()
        .padding(horizontal = AnyaSpace.Screen)
        .padding(top = AnyaSpace.Lg, bottom = AnyaSpace.Md)
    val selectSegment: (Int) -> Unit = { index ->
        scope.launch { pagerState.animateScrollToPage(index) }
    }

    Column(modifier = Modifier.fillMaxSize().background(pageBackground)) {
        AnyaGlassSegmentedControl(
            backdrop = segmentBackdrop,
            options = segmentLabels,
            selectedIndex = pagerState.currentPage.coerceIn(0, 1),
            selectedProgress = segmentProgress,
            onSelect = selectSegment,
            modifier = segmentLayout,
        )
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                // Recorded into the local layer the segment above reads from. This node
                // is a sibling of the segment, never an ancestor of it.
                .layerBackdrop(segmentBackdrop),
            beyondViewportPageCount = 1,
            key = { page -> if (page == 0) "pending" else "results" },
        ) { page ->
            when (page) {
                0 -> PendingInboxList(items = state.items, onOpenSession = onOpenSession)
                else -> ResultInboxList(
                    groups = state.resultGroups,
                    onOpenSession = onOpenSession,
                    onDelete = { pendingDelete = it },
                    onClear = { pendingClear = true },
                )
            }
        }
    }

    pendingDeleteItem?.let { item ->
        InboxResultDeleteSheet(
            title = item.record.displayTitle(),
            onConfirm = {
                onDeleteResult(item.record.id)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }
    if (pendingClear) {
        InboxResultDeleteSheet(
            title = stringResource(R.string.inbox_clear_body),
            onConfirm = {
                onClearResults()
                pendingClear = false
            },
            onDismiss = { pendingClear = false },
            clearAll = true,
        )
    }
}

private val inboxListPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 96.dp)

@Composable
private fun PendingInboxList(
    items: List<ApprovalListItem>,
    onOpenSession: (sessionId: String) -> Unit,
) {
    if (items.isEmpty()) {
        AnyaEmptyState(
            icon = Icons.Outlined.Inbox,
            title = stringResource(R.string.inbox_pending_empty_title),
            subtitle = stringResource(R.string.inbox_pending_empty_subtitle),
            modifier = Modifier.fillMaxSize().padding(bottom = 72.dp),
        )
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = inboxListPadding) {
        itemsIndexed(items, key = { _, item -> item.approval.requestId }) { index, item ->
            val approval = item.approval
            val kind = approval.kind.label()
            val context = listOfNotNull(kind.takeIf { approval.title.isNotBlank() }, item.workspaceName, item.sessionTitle)
                .filter { it.isNotBlank() }.joinToString(" · ")
            val detail = listOfNotNull(context, approval.previewSummary?.takeIf { it.isNotBlank() } ?: approval.toolName)
                .filter { it.isNotBlank() && it != approval.title }.joinToString("\n")
            GroupedListRow(first = index == 0, last = index == items.lastIndex) {
                Column {
                    InboxRow(
                        icon = approval.kind.icon(),
                        title = approval.title.ifBlank { kind },
                        detail = detail,
                        actionLabel = approval.kind.actionHint(),
                        onOpen = if (approval.sessionId.isNotBlank()) ({ onOpenSession(approval.sessionId) }) else null,
                    )
                    if (index < items.lastIndex) GroupedDivider(startIndent = 58.dp)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultInboxList(
    groups: List<InboxResultGroup>,
    onOpenSession: (sessionId: String) -> Unit,
    onDelete: (String) -> Unit,
    onClear: () -> Unit,
) {
    var collapsedIds by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val haptics = rememberAnyaHaptics()
    if (groups.isEmpty()) {
        AnyaEmptyState(
            icon = Icons.Rounded.Description,
            title = stringResource(R.string.inbox_results_empty_title),
            subtitle = stringResource(R.string.inbox_results_empty_subtitle),
            modifier = Modifier.fillMaxSize().padding(bottom = 72.dp),
        )
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = inboxListPadding) {
        item(key = "summary") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val count = groups.sumOf { it.items.size }
                Text(
                    text = pluralStringResource(R.plurals.inbox_result_count, count, count),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    haptics.tick()
                    onClear()
                }) {
                    Text(stringResource(R.string.inbox_clear_results))
                }
            }
        }
        groups.forEach { group ->
            val expanded = group.sessionId !in collapsedIds
            stickyHeader(key = "group-${group.sessionId}") {
                Column(Modifier.background(groupedPageColor())) {
                    Spacer(Modifier.height(8.dp))
                    GroupedListRow(first = true, last = !expanded) {
                        ResultGroupHeader(group = group, expanded = expanded, onToggle = {
                            haptics.tick()
                            collapsedIds = ArrayList(
                                if (expanded) collapsedIds + group.sessionId else collapsedIds - group.sessionId,
                            )
                        })
                    }
                }
            }
            if (expanded) {
                itemsIndexed(group.items, key = { _, item -> "result-${item.record.id}" }) { index, item ->
                    val record = item.record
                    val title = record.displayTitle()
                    val removeLabel = stringResource(R.string.inbox_remove_named_result, title)
                    val remove = {
                        haptics.tick()
                        onDelete(record.id)
                    }
                    GroupedListRow(first = false, last = index == group.items.lastIndex) {
                        Column {
                            GroupedDivider(startIndent = if (index == 0) 16.dp else 58.dp)
                            InboxRow(
                                icon = if (record.kind == InboxResultKind.File) Icons.Rounded.Description else Icons.Rounded.Language,
                                title = title,
                                detail = resultStatusLabel(record),
                                actionLabel = stringResource(R.string.inbox_open_chat),
                                onOpen = if (record.sessionId.isNotBlank()) ({ onOpenSession(record.sessionId) }) else null,
                                onLongClick = remove,
                                longClickLabel = removeLabel,
                                trailing = {
                                    IconButton(
                                        onClick = remove,
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = removeLabel,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultGroupHeader(group: InboxResultGroup, expanded: Boolean, onToggle: () -> Unit) {
    val count = group.items.size
    val items = pluralStringResource(R.plurals.inbox_result_count, count, count)
    val detail = listOfNotNull(group.workspaceName?.takeIf { it.isNotBlank() }, items).joinToString(" · ")
    val stateLabel = stringResource(if (expanded) R.string.inbox_expanded else R.string.inbox_collapsed)
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .semantics { stateDescription = stateLabel }
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = group.sessionTitle?.takeIf { it.isNotBlank() } ?: stringResource(R.string.inbox_session_untitled),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            imageVector = if (expanded) Icons.Rounded.ExpandMore else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InboxRow(
    icon: ImageVector,
    title: String,
    detail: String,
    actionLabel: String,
    onOpen: (() -> Unit)?,
    onLongClick: (() -> Unit)? = null,
    longClickLabel: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val openModifier = if (onOpen == null) Modifier else Modifier.combinedClickable(
        role = Role.Button,
        onClickLabel = actionLabel,
        onClick = onOpen,
        onLongClickLabel = longClickLabel,
        onLongClick = onLongClick,
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 56.dp)
                .then(openModifier)
                .padding(start = 16.dp, top = 12.dp, end = if (trailing == null) 16.dp else 4.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(groupedPageColor()),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                if (detail.isNotBlank()) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trailing == null && onOpen != null) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing?.invoke()
    }
}

@Composable
private fun InboxResultRecord.displayTitle(): String = name.ifBlank {
    if (kind == InboxResultKind.Url) publicUrl.ifBlank { originUrl }.ifBlank { stringResource(R.string.inbox_kind_url) }
    else path.ifBlank { stringResource(R.string.inbox_kind_file) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InboxResultDeleteSheet(
    title: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    clearAll: Boolean = false,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
    ) {
        // Apple HIG action sheet: centered title block, destructive action card, cancel card.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnyaSpace.Lg)
                .padding(bottom = AnyaSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(AnyaSpace.Sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnyaSheetHeader(
                title = stringResource(if (clearAll) R.string.inbox_clear_results else R.string.inbox_delete_title),
                subtitle = if (clearAll) title else stringResource(R.string.inbox_delete_body, title.ifBlank { "—" }),
            )
            Spacer(modifier = Modifier.height(AnyaSpace.Xs))
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(if (clearAll) R.string.inbox_clear_confirm else R.string.inbox_delete_confirm),
                    color = AnyaColors.Danger,
                    onClick = onConfirm,
                )
            }
            // Cancel lives on its own card, separated from the actions — the
            // action-sheet cancel pattern.
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.inbox_delete_cancel),
                    emphasized = true,
                    onClick = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun ApprovalKind.label(): String = when (this) {
    ApprovalKind.Tool -> stringResource(R.string.inbox_kind_tool)
    ApprovalKind.AskUser -> stringResource(R.string.inbox_kind_ask)
    ApprovalKind.PathPermission -> stringResource(R.string.inbox_kind_path)
}

private fun ApprovalKind.icon(): ImageVector = when (this) {
    ApprovalKind.Tool, ApprovalKind.PathPermission -> Icons.Rounded.Shield
    ApprovalKind.AskUser -> Icons.AutoMirrored.Rounded.HelpOutline
}

@Composable
private fun ApprovalKind.actionHint(): String = when (this) {
    ApprovalKind.Tool, ApprovalKind.PathPermission -> stringResource(R.string.inbox_hint_tool)
    ApprovalKind.AskUser -> stringResource(R.string.inbox_hint_ask)
}

@Composable
private fun resultStatusLabel(record: InboxResultRecord): String =
    when (record.kind) {
        InboxResultKind.File -> when (record.fileStatus) {
            SharedFileStatus.Ready -> stringResource(R.string.inbox_status_file_ready)
            SharedFileStatus.Failed -> stringResource(R.string.inbox_status_file_failed)
            SharedFileStatus.Pending, SharedFileStatus.Offered ->
                stringResource(R.string.inbox_status_file_pending)
        }
        InboxResultKind.Url -> if (record.urlViewed) {
            stringResource(R.string.inbox_status_url_viewed)
        } else {
            stringResource(R.string.inbox_status_url_pending)
        }
    }

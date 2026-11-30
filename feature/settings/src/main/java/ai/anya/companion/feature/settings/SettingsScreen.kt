package ai.anya.companion.feature.settings

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.ui.semantics.Role
import ai.anya.companion.core.designsystem.component.GroupedPageTitle
import ai.anya.companion.core.designsystem.component.GroupedPageScaffold
import ai.anya.companion.core.designsystem.component.GroupedSectionLabel
import ai.anya.companion.core.designsystem.component.GroupedCard
import ai.anya.companion.core.designsystem.component.GroupedDivider
import ai.anya.companion.core.designsystem.component.groupedPageColor
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import ai.anya.companion.core.designsystem.component.AnyaBrandMark
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.anya.companion.core.designsystem.component.AnyaOverlayScaffold
import ai.anya.companion.core.designsystem.component.AnyaSheetActionRow
import ai.anya.companion.core.designsystem.component.AnyaSheetCard
import ai.anya.companion.core.designsystem.component.AnyaSheetHeader
import ai.anya.companion.core.designsystem.component.AnyaSheetInfoRow
import ai.anya.companion.core.designsystem.haptic.rememberAnyaHaptics
import ai.anya.companion.core.designsystem.theme.AnyaColors
import ai.anya.companion.core.designsystem.theme.AnyaSpace
import ai.anya.companion.core.domain.repository.ConnectionState
import ai.anya.companion.core.model.protocol.DeviceCredential
import ai.anya.companion.core.model.protocol.HostDisplayName
import ai.anya.companion.core.model.settings.AppLanguage
import ai.anya.companion.core.model.settings.AppTheme

@Composable
public fun SettingsTabContent(
    state: SettingsUiState,
    onOpenConnection: () -> Unit,
    onOpenGeneral: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    SettingsHub(
        connectionState = state.connectionState,
        availableUpdateVersion = state.availableUpdateVersion,
        onOpenConnection = onOpenConnection,
        onOpenGeneral = onOpenGeneral,
        onOpenArchived = onOpenArchived,
        onOpenAbout = onOpenAbout,
    )
}

@Composable
public fun ConnectionSettingsRoute(
    onBack: () -> Unit,
    onAddDevice: () -> Unit,
    onRepairDevice: (deviceId: String) -> Unit,
    onUnpairLast: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    GroupedPageScaffold(
        onBack = onBack,
        title = stringResource(R.string.settings_connection),
    ) {
        ConnectionSettingsPage(
            state = state,
            onDisconnect = viewModel::disconnect,
            onConnect = viewModel::connect,
            onSwitchDevice = viewModel::switchDevice,
            onRenameDevice = viewModel::renameDevice,
            onRepairDevice = onRepairDevice,
            onRemoveDevice = { deviceId ->
                val last = state.pairedDevices.size <= 1
                viewModel.removeDevice(deviceId)
                if (last) onUnpairLast()
            },
            onAddDevice = onAddDevice,
        )
    }
}

@Composable
public fun GeneralSettingsRoute(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    GroupedPageScaffold(
        onBack = onBack,
        title = stringResource(R.string.settings_general),
    ) {
        GeneralSettingsPage(
            language = state.language,
            theme = state.theme,
            onLanguageChange = { language ->
                viewModel.setLanguage(language)
                (context as? Activity)?.recreate()
            },
            onThemeChange = viewModel::setTheme,
        )
    }
}

@Composable
public fun AboutSettingsRoute(
    onBack: () -> Unit,
    viewModel: AboutViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        viewModel.onInstallPermissionReturned()
    }
    LaunchedEffect(state.needsInstallPermission) {
        if (state.needsInstallPermission) {
            permissionLauncher.launch(viewModel.installPermissionIntent())
        }
    }
    AnyaOverlayScaffold(
        onBack = onBack,
        title = stringResource(R.string.settings_about),
    ) { padding ->
        AboutSettingsPage(
            state = state,
            onCheck = viewModel::check,
            onInstall = viewModel::install,
            onSnooze = viewModel::snooze,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
private fun SettingsHub(
    connectionState: ConnectionState,
    availableUpdateVersion: String?,
    onOpenConnection: () -> Unit,
    onOpenGeneral: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize()
            .background(groupedPageColor())
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AnyaSpace.Lg)
            .padding(top = AnyaSpace.Lg, bottom = 96.dp),
    ) {
        GroupedCard {
            GeneralSettingsLink(
                title = stringResource(R.string.settings_connection),
                subtitle = stringResource(connectionState.label),
                icon = Icons.Rounded.Link,
                onClick = onOpenConnection,
            )
            GroupedDivider(startIndent = 56.dp)
            GeneralSettingsLink(
                title = stringResource(R.string.settings_general),
                subtitle = stringResource(R.string.settings_general_subtitle),
                icon = Icons.Rounded.Language,
                onClick = onOpenGeneral,
            )
        }
        Spacer(Modifier.height(AnyaSpace.Lg))
        GroupedCard {
            GeneralSettingsLink(
                title = stringResource(R.string.settings_archived),
                icon = Icons.Outlined.Inventory2,
                onClick = onOpenArchived,
            )
            GroupedDivider(startIndent = 56.dp)
            GeneralSettingsLink(
                title = stringResource(R.string.settings_about),
                subtitle = availableUpdateVersion?.let { stringResource(R.string.settings_about_update_available, it) },
                icon = Icons.Rounded.Info,
                onClick = onOpenAbout,
            )
        }
    }
}

private val ConnectionState.label: Int
    get() = when (this) {
        ConnectionState.Connected -> R.string.settings_status_connected
        ConnectionState.Connecting -> R.string.settings_status_connecting
        ConnectionState.Reconnecting -> R.string.settings_status_reconnecting
        ConnectionState.Error -> R.string.settings_status_error
        ConnectionState.Disconnected -> R.string.settings_status_disconnected
    }

@Composable
private fun ConnectionSettingsPage(
    state: SettingsUiState,
    onDisconnect: () -> Unit,
    onConnect: () -> Unit,
    onSwitchDevice: (String) -> Unit,
    onRenameDevice: (String, String) -> Unit,
    onRepairDevice: (String) -> Unit,
    onRemoveDevice: (String) -> Unit,
    onAddDevice: () -> Unit,
) {
    val haptic = rememberAnyaHaptics()
    var actionsFor by remember { mutableStateOf<DeviceCredential?>(null) }
    var renameFor by remember { mutableStateOf<DeviceCredential?>(null) }
    var unpairFor by remember { mutableStateOf<DeviceCredential?>(null) }
    val current = state.credential
    val otherDevices = state.pairedDevices.filter { it.rosterKey() != current?.rosterKey() }
    val addHost = {
        haptic.buttonPress()
        onAddDevice()
    }

    Column(
        modifier = Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AnyaSpace.Lg),
    ) {
        GroupedPageTitle(stringResource(R.string.settings_connection))
        if (current != null) {
            GroupedSectionLabel(stringResource(R.string.settings_current_host))
            GroupedCard {
                SettingsDeviceRow(
                    device = current,
                    connection = state.connectionState,
                    onMore = {
                        haptic.tick()
                        actionsFor = current
                    },
                )
                GroupedDivider()
                val canConnect = state.connectionState == ConnectionState.Disconnected ||
                    state.connectionState == ConnectionState.Error
                AnyaSheetActionRow(
                    label = stringResource(if (canConnect) R.string.settings_reconnect else R.string.settings_disconnect),
                    color = MaterialTheme.colorScheme.primary,
                    onClick = if (canConnect) onConnect else onDisconnect,
                )
            }
        }

        if (current == null && otherDevices.isEmpty()) {
            GroupedSectionLabel(stringResource(R.string.settings_not_paired))
            GroupedCard {
                GeneralSettingsLink(
                    title = stringResource(R.string.settings_go_pair),
                    subtitle = stringResource(R.string.settings_not_paired_hint),
                    onClick = addHost,
                )
            }
        } else {
            GroupedSectionLabel(stringResource(if (current == null) R.string.settings_devices else R.string.settings_other_hosts))
            GroupedCard {
                otherDevices.forEach { device ->
                    SettingsDeviceRow(
                        device = device,
                        onSwitch = {
                            haptic.linearTick()
                            onSwitchDevice(device.rosterKey())
                        },
                        onMore = {
                            haptic.tick()
                            actionsFor = device
                        },
                    )
                    GroupedDivider()
                }
                GeneralSettingsLink(
                    title = stringResource(R.string.settings_add_device),
                    icon = Icons.Rounded.Add,
                    onClick = addHost,
                )
            }
        }
        Spacer(Modifier.height(AnyaSpace.Xl))
    }

    actionsFor?.let { device ->
        DeviceActionsSheet(
            device = device,
            onRename = {
                actionsFor = null
                renameFor = device
            },
            onRepair = {
                actionsFor = null
                onRepairDevice(device.rosterKey())
            },
            onUnpair = {
                actionsFor = null
                unpairFor = device
            },
            onDismiss = { actionsFor = null },
        )
    }
    renameFor?.let { device ->
        RenameDeviceSheet(
            device = device,
            onConfirm = { name ->
                onRenameDevice(device.rosterKey(), name)
                renameFor = null
            },
            onDismiss = { renameFor = null },
        )
    }
    unpairFor?.let { device ->
        UnpairConfirmSheet(
            hostName = device.resolvedDisplayName(),
            onConfirm = {
                unpairFor = null
                onRemoveDevice(device.rosterKey())
            },
            onDismiss = { unpairFor = null },
        )
    }
}

@Composable
private fun SettingsDeviceRow(
    device: DeviceCredential,
    connection: ConnectionState? = null,
    onSwitch: (() -> Unit)? = null,
    onMore: () -> Unit,
) {
    val name = device.resolvedDisplayName()
    val endpoint = if (connection == ConnectionState.Connected) device.transportEndpoint() else device
    val address = if (':' in endpoint.host && !endpoint.host.startsWith('[')) "[${endpoint.host}]" else endpoint.host
    val switchLabel = stringResource(R.string.settings_switch_host)
    Row(
        modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f)
                .then(if (onSwitch != null) Modifier.clickable(role = Role.Button, onClickLabel = switchLabel, onClick = onSwitch) else Modifier)
                .padding(start = AnyaSpace.Lg, top = AnyaSpace.Md, bottom = AnyaSpace.Md, end = AnyaSpace.Sm),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text("$address:${endpoint.port}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (connection != null) {
                Row(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val color = when (connection) {
                        ConnectionState.Connected -> AnyaColors.Success
                        ConnectionState.Error -> AnyaColors.Danger
                        ConnectionState.Connecting, ConnectionState.Reconnecting -> AnyaColors.Info
                        ConnectionState.Disconnected -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                    Text(stringResource(connection.label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                }
                if (connection == ConnectionState.Error) {
                    Text(stringResource(R.string.settings_hint_error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        IconButton(onClick = onMore, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = stringResource(R.string.settings_named_device_actions, name),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceActionsSheet(
    device: DeviceCredential,
    onRename: () -> Unit,
    onRepair: () -> Unit,
    onUnpair: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
    ) {
        // Apple HIG action sheet: centered title block, an opaque action card, then the
        // emphasized cancel on its own card.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnyaSpace.Lg)
                .padding(bottom = AnyaSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(AnyaSpace.Sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnyaSheetHeader(
                title = device.resolvedDisplayName(),
                subtitle = device.host,
            )
            Spacer(modifier = Modifier.height(AnyaSpace.Xs))
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.settings_rename_device),
                    color = MaterialTheme.colorScheme.primary,
                    showDivider = true,
                    onClick = onRename,
                )
                AnyaSheetActionRow(
                    label = stringResource(R.string.settings_repair_device),
                    color = MaterialTheme.colorScheme.primary,
                    showDivider = true,
                    onClick = onRepair,
                )
                AnyaSheetActionRow(
                    label = stringResource(R.string.settings_unpair),
                    color = AnyaColors.Danger,
                    onClick = onUnpair,
                )
            }
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.settings_cancel),
                    emphasized = true,
                    onClick = onDismiss,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RenameDeviceSheet(
    device: DeviceCredential,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf(device.resolvedDisplayName()) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
    ) {
        // Apple HIG action sheet: centered title, an input card, then save/cancel rows.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnyaSpace.Lg)
                .padding(bottom = AnyaSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(AnyaSpace.Sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnyaSheetHeader(title = stringResource(R.string.settings_rename_device))
            Spacer(modifier = Modifier.height(AnyaSpace.Xs))
            AnyaSheetCard {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = HostDisplayName.sanitize(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AnyaSpace.Md),
                    label = { Text(stringResource(R.string.settings_device_name)) },
                    supportingText = {
                        Text(
                            stringResource(
                                R.string.settings_device_name_hint,
                                name.length,
                                HostDisplayName.MAX_LENGTH,
                            ),
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(AnyaSpace.ControlRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    ),
                )
            }
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.settings_save_name),
                    color = MaterialTheme.colorScheme.primary,
                    onClick = { onConfirm(name) },
                )
            }
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.settings_cancel),
                    emphasized = true,
                    onClick = onDismiss,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun HostSwitcherSheet(
    devices: List<DeviceCredential>,
    activeDeviceId: String?,
    connectionState: ConnectionState,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
    ) {
        // Apple HIG action-sheet layout: centered title block, an opaque grouped list
        // of hosts, then separate cards for the add action and the emphasized cancel.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnyaSpace.Lg)
                .padding(bottom = AnyaSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(AnyaSpace.Sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnyaSheetHeader(
                title = stringResource(R.string.settings_switch_host),
                subtitle = stringResource(R.string.settings_switch_host_hint),
            )
            Spacer(modifier = Modifier.height(AnyaSpace.Xs))
            AnyaSheetCard {
                devices.forEachIndexed { index, device ->
                    val active = device.rosterKey() == activeDeviceId
                    val connected = active && connectionState == ConnectionState.Connected
                    AnyaSheetInfoRow(
                        label = device.resolvedDisplayName(),
                        subtitle = if (connected) {
                            stringResource(R.string.settings_device_connected)
                        } else {
                            device.host
                        },
                        emphasized = active,
                        showDivider = index < devices.lastIndex,
                        onClick = {
                            if (!active) onSelect(device.rosterKey())
                            onDismiss()
                        },
                        trailing = {
                            if (active) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        },
                    )
                }
            }
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.settings_add_device),
                    color = MaterialTheme.colorScheme.primary,
                    onClick = onAdd,
                )
            }
            // Cancel lives on its own card, separated from the actions — the
            // action-sheet cancel pattern.
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.settings_cancel),
                    color = MaterialTheme.colorScheme.onSurface,
                    emphasized = true,
                    onClick = onDismiss,
                )
            }
        }
    }
}

private enum class GeneralChooser { Theme, Language }

private val AppTheme.optionLabel: Int get() = when (this) {
    AppTheme.System -> R.string.settings_theme_system
    AppTheme.Light -> R.string.settings_theme_light
    AppTheme.Dark -> R.string.settings_theme_dark
}

private val AppLanguage.optionLabel: Int get() = when (this) {
    AppLanguage.System -> R.string.settings_language_system
    AppLanguage.Chinese -> R.string.settings_language_chinese
    AppLanguage.English -> R.string.settings_language_english
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GeneralSettingsPage(
    language: AppLanguage,
    theme: AppTheme,
    onLanguageChange: (AppLanguage) -> Unit,
    onThemeChange: (AppTheme) -> Unit,
) {
    val haptic = rememberAnyaHaptics()
    var chooser by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<GeneralChooser?>(null) }
    Column(
        modifier = Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        GroupedPageTitle(stringResource(R.string.settings_general))
        GroupedSectionLabel(stringResource(R.string.settings_display_language))
        GroupedCard {
            GeneralSettingsLink(
                title = stringResource(R.string.settings_theme),
                value = stringResource(theme.optionLabel),
                onClick = { chooser = GeneralChooser.Theme },
            )
            GroupedDivider()
            GeneralSettingsLink(
                title = stringResource(R.string.settings_language),
                value = stringResource(language.optionLabel),
                onClick = { chooser = GeneralChooser.Language },
            )
        }
        GroupedSectionLabel(stringResource(R.string.task_notification_preferences))
        GroupedCard { TaskNotificationSettings() }
        GroupedSectionLabel(stringResource(R.string.settings_background))
        GroupedCard { BackgroundConnectionSetting() }
        Spacer(Modifier.height(24.dp))
    }
    chooser?.let { selection ->
        ModalBottomSheet(
            onDismissRequest = { chooser = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = groupedPageColor(),
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AnyaSheetHeader(stringResource(if (selection == GeneralChooser.Theme) R.string.settings_theme else R.string.settings_language))
                GroupedCard {
                    Column(Modifier.selectableGroup()) {
                        when (selection) {
                            GeneralChooser.Theme -> AppTheme.entries.forEachIndexed { index, option ->
                                if (index > 0) GroupedDivider()
                                SettingsSelectRow(
                                    title = stringResource(option.optionLabel),
                                    selected = theme == option,
                                    onSelect = {
                                        haptic.tick()
                                        chooser = null
                                        if (theme != option) onThemeChange(option)
                                    },
                                )
                            }
                            GeneralChooser.Language -> AppLanguage.entries.forEachIndexed { index, option ->
                                if (index > 0) GroupedDivider()
                                SettingsSelectRow(
                                    title = stringResource(option.optionLabel),
                                    subtitle = if (option == AppLanguage.System) stringResource(R.string.settings_language_system_hint) else null,
                                    selected = language == option,
                                    onSelect = {
                                        haptic.tick()
                                        chooser = null
                                        if (language != option) onLanguageChange(option)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutSettingsPage(
    state: AboutUiState,
    onCheck: () -> Unit,
    onInstall: () -> Unit,
    onSnooze: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = rememberAnyaHaptics()
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1400)
            copied = false
        }
    }
    val busy = state.status == AboutUpdateStatus.Checking ||
        state.status == AboutUpdateStatus.Downloading
    val showUpdateDetails = state.latestVersion.isNotEmpty() &&
        state.status != AboutUpdateStatus.Idle &&
        state.status != AboutUpdateStatus.Checking &&
        state.status != AboutUpdateStatus.UpToDate
    val updateLabel = when (state.status) {
        AboutUpdateStatus.Error -> if (showUpdateDetails) {
            stringResource(R.string.about_update_retry)
        } else {
            stringResource(R.string.about_update_check)
        }
        AboutUpdateStatus.Ready -> stringResource(R.string.about_update_now)
        AboutUpdateStatus.Available, AboutUpdateStatus.Downloading ->
            stringResource(R.string.about_update_now)
        else -> stringResource(R.string.about_update_check)
    }
    val updateValue = when (state.status) {
        AboutUpdateStatus.Idle -> ""
        AboutUpdateStatus.Checking -> stringResource(R.string.about_update_checking)
        AboutUpdateStatus.Downloading -> {
            val percent = if (state.totalBytes > 0) {
                "${((state.downloadedBytes * 100) / state.totalBytes).coerceIn(0, 100)}%"
            } else {
                stringResource(R.string.about_update_downloading)
            }
            if (state.metered) {
                "$percent · ${stringResource(R.string.about_update_metered)}"
            } else {
                percent
            }
        }
        AboutUpdateStatus.Ready -> stringResource(R.string.about_update_tap_install)
        AboutUpdateStatus.Available -> stringResource(R.string.about_update_tap_install)
        AboutUpdateStatus.UpToDate -> stringResource(R.string.about_update_up_to_date)
        AboutUpdateStatus.Error -> aboutUpdateErrorText(state.errorMessage)
    }
    val latestValue = buildString {
        append(state.latestVersion)
        if (state.latestSizeBytes > 0) {
            append(" · ")
            append(formatFileSize(state.latestSizeBytes))
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(modifier = Modifier.height(AnyaSpace.Md))
        AnyaBrandMark(size = 120.dp, clipped = false, interactive = true)
        Spacer(modifier = Modifier.height(AnyaSpace.Lg))
        Text(
            text = state.appName,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.about_tagline),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = AnyaSpace.Sm),
        )
        Text(
            text = stringResource(R.string.about_version_label, state.version),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            modifier = Modifier.padding(top = AnyaSpace.Sm),
        )

        Spacer(modifier = Modifier.height(AnyaSpace.Xxl))
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsSectionLabel(stringResource(R.string.about_application))
            SettingsInfoRow(
                label = stringResource(R.string.about_app_name),
                value = state.appName,
            )
            SettingsInfoRow(
                label = stringResource(R.string.about_version),
                value = state.version,
            )
            SettingsInfoRow(
                label = stringResource(R.string.about_identifier),
                value = if (copied) stringResource(R.string.about_copied) else state.identifier,
                onClick = {
                    clipboard.setText(AnnotatedString(state.identifier))
                    copied = true
                },
            )
            SettingsInfoRow(
                label = stringResource(R.string.about_runtime),
                value = stringResource(R.string.about_runtime_value),
            )
            if (showUpdateDetails) {
                SettingsInfoRow(
                    label = stringResource(R.string.about_update_latest),
                    value = latestValue,
                    emphasize = true,
                )
                if (state.latestNotes.isNotBlank()) {
                    Text(
                        text = state.latestNotes.trim(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = AnyaSpace.Sm),
                    )
                }
                SettingsInfoRow(
                    label = updateLabel,
                    value = updateValue,
                    emphasize = true,
                    maxLines = 1,
                    onClick = if (busy) {
                        null
                    } else {
                        {
                            haptic.confirm()
                            onInstall()
                        }
                    },
                )
                if (state.status != AboutUpdateStatus.Downloading) {
                    SettingsInfoRow(
                        label = stringResource(R.string.about_update_snooze),
                        value = "",
                        maxLines = 1,
                        onClick = {
                            haptic.buttonPress()
                            onSnooze()
                        },
                    )
                }
            } else {
                SettingsInfoRow(
                    label = updateLabel,
                    value = updateValue,
                    maxLines = 1,
                    onClick = if (busy) {
                        null
                    } else {
                        {
                            haptic.buttonPress()
                            onCheck()
                        }
                    },
                )
            }
        }

        Spacer(modifier = Modifier.height(AnyaSpace.Lg))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = AnyaSpace.Md),
            horizontalArrangement = Arrangement.spacedBy(AnyaSpace.Md),
        ) {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Column {
                Text(
                    text = stringResource(R.string.about_privacy),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.about_privacy_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(AnyaSpace.Xxl))
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = AnyaSpace.Xs, bottom = AnyaSpace.Xs),
    )
}

@Composable
private fun BackgroundConnectionSetting() {
    val context = LocalContext.current
    val power = context.getSystemService(android.os.PowerManager::class.java)
    var allowed by remember(context) { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(context) {
        allowed = power.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        allowed = power.isIgnoringBatteryOptimizations(context.packageName)
    }
    GeneralSettingsLink(
        title = stringResource(R.string.settings_battery_optimization),
        subtitle = stringResource(if (allowed) R.string.settings_battery_allowed else R.string.settings_battery_subtitle),
        onClick = {
            val appUri = android.net.Uri.fromParts("package", context.packageName, null)
            val intent = if (allowed) {
                android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            } else {
                android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, appUri)
            }
            try {
                launcher.launch(intent)
            } catch (_: android.content.ActivityNotFoundException) {
                launcher.launch(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri))
            } catch (_: SecurityException) {
                launcher.launch(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri))
            }
        },
    )
}

@Composable
private fun SettingsInfoRow(
    label: String,
    value: String,
    onClick: (() -> Unit)? = null,
    maxLines: Int = 2,
    emphasize: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AnyaSpace.Lg),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (emphasize) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = if (emphasize) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onBackground
            },
            textAlign = TextAlign.End,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SettingsSelectRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    subtitle: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AnyaSpace.Md),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onBackground,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
internal fun GeneralSettingsLink(
    title: String,
    subtitle: String? = null,
    value: String? = null,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)).background(groupedPageColor()),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurface)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (value != null) {
            Text(value, modifier = Modifier.weight(1f), textAlign = TextAlign.End,
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AnyaSpace.Md),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onBackground,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
        )
    }
}

@Composable
internal fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val tint = if (destructive) AnyaColors.Danger else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AnyaSpace.Lg),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (destructive) AnyaColors.Danger.copy(alpha = 0.12f)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = tint,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UnpairConfirmSheet(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    hostName: String? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
    ) {
        // Apple HIG action sheet: centered title block, destructive row, cancel card.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnyaSpace.Lg)
                .padding(bottom = AnyaSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(AnyaSpace.Sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnyaSheetHeader(
                title = stringResource(R.string.settings_unpair_title),
                subtitle = if (hostName.isNullOrBlank()) {
                    stringResource(R.string.settings_unpair_body)
                } else {
                    stringResource(R.string.settings_unpair_body_named, hostName)
                },
            )
            Spacer(modifier = Modifier.height(AnyaSpace.Xs))
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.settings_unpair_confirm),
                    color = AnyaColors.Danger,
                    onClick = onConfirm,
                )
            }
            AnyaSheetCard {
                AnyaSheetActionRow(
                    label = stringResource(R.string.settings_cancel),
                    emphasized = true,
                    onClick = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun aboutUpdateErrorText(code: String?): String = when (code) {
    "no-release" -> stringResource(R.string.about_update_no_release)
    "size-mismatch" -> stringResource(R.string.about_update_size_mismatch)
    "package-mismatch" -> stringResource(R.string.about_update_package_mismatch)
    "signature-mismatch" -> stringResource(R.string.about_update_signature_mismatch)
    "empty-apk" -> stringResource(R.string.about_update_empty_apk)
    "checksum-mismatch" -> stringResource(R.string.about_update_checksum_mismatch)
    else -> stringResource(R.string.about_update_error, code.orEmpty())
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(java.util.Locale.US, "%.1f KB", kb)
    return String.format(java.util.Locale.US, "%.1f MB", kb / 1024.0)
}

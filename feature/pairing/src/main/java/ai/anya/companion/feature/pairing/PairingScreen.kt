package ai.anya.companion.feature.pairing

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import ai.anya.companion.core.designsystem.component.AnyaPrimaryButton
import ai.anya.companion.core.designsystem.component.GroupedCard
import ai.anya.companion.core.designsystem.component.GroupedDivider
import ai.anya.companion.core.designsystem.component.GroupedNavigationRow
import ai.anya.companion.core.designsystem.component.GroupedPageScaffold
import ai.anya.companion.core.designsystem.component.GroupedPageTitle
import ai.anya.companion.core.designsystem.haptic.rememberAnyaHaptics
import ai.anya.companion.core.designsystem.theme.AnyaSpace
import ai.anya.companion.core.model.protocol.HostDisplayName

private enum class PairingPage { Start, Manual, Link, Confirm }

@Composable
public fun PairingRoute(
    onPaired: () -> Unit,
    onBack: (() -> Unit)? = null,
    initialPairUri: String? = null,
    viewModel: PairingViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(initialPairUri) {
        if (!initialPairUri.isNullOrBlank()) {
            viewModel.applyPairLink(initialPairUri, autoSubmit = true)
        }
    }
    LaunchedEffect(state.paired, state.error) {
        if (state.paired && state.error == null) onPaired()
    }
    PairingScreen(
        state = state,
        onBack = onBack,
        onHostChange = viewModel::onHostChange,
        onPortChange = viewModel::onPortChange,
        onTokenChange = viewModel::onTokenChange,
        onDisplayNameChange = viewModel::onDisplayNameChange,
        onSchemeChange = viewModel::onSchemeChange,
        onScanResult = { viewModel.applyPairLink(it, autoSubmit = false) },
        onSubmit = viewModel::submit,
    )
}

@Composable
public fun PairingScreen(
    state: PairingUiState,
    onHostChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onSchemeChange: (String) -> Unit,
    onScanResult: (String) -> Unit,
    onSubmit: () -> Unit,
    onCameraDenied: () -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val haptic = rememberAnyaHaptics()
    var scanning by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(PairingPage.Start) }
    var manualParent by rememberSaveable { mutableStateOf(PairingPage.Start) }
    var pairLink by remember { mutableStateOf("") }
    var invalidLink by remember { mutableStateOf(false) }
    var cameraDenied by rememberSaveable { mutableStateOf(false) }

    fun openManual(parent: PairingPage = PairingPage.Start) {
        cameraDenied = false
        manualParent = parent
        page = PairingPage.Manual
    }
    fun back() {
        cameraDenied = false
        focus.clearFocus()
        page = if (page == PairingPage.Manual) manualParent else PairingPage.Start
    }
    fun submit() {
        cameraDenied = false
        focus.clearFocus()
        onSubmit()
    }
    fun receiveCode(raw: String) {
        focus.clearFocus()
        onScanResult(raw)
        if (parsePairLink(raw) != null) {
            page = PairingPage.Confirm
        } else if (bareScannedToken(raw) != null) {
            openManual()
        }
    }

    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            cameraDenied = false
            scanning = true
        } else {
            onCameraDenied()
            openManual()
            cameraDenied = true
            haptic.error()
        }
    }
    if (cameraDenied) {
        LifecycleResumeEffect(Unit) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                cameraDenied = false
            }
            onPauseOrDispose { }
        }
    }
    LaunchedEffect(state.error, state.info) {
        when {
            state.error != null -> haptic.error()
            !state.info.isNullOrBlank() -> haptic.tick()
            else -> Unit
        }
    }
    // An incoming system pairing link can submit directly before a page has been chosen.
    LaunchedEffect(state.isSubmitting) {
        if (state.isSubmitting && page == PairingPage.Start) page = PairingPage.Confirm
    }

    if (scanning) {
        QrScanScreen(
            onResult = { raw ->
                scanning = false
                receiveCode(raw)
            },
            onCancel = { scanning = false },
            onManualEntry = { scanning = false; openManual() },
        )
        return
    }
    BackHandler(enabled = page != PairingPage.Start && !state.isSubmitting, onBack = ::back)

    val title = stringResource(when (page) {
        PairingPage.Manual -> R.string.pairing_manual
        PairingPage.Link -> R.string.pairing_link
        PairingPage.Confirm -> R.string.pairing_confirm
        PairingPage.Start -> when {
            state.replaceDeviceId != null -> R.string.pairing_title_repair
            onBack != null -> R.string.pairing_title_add
            else -> R.string.pairing_title
        }
    })
    GroupedPageScaffold(title = title, onBack = when {
        state.isSubmitting -> onBack
        page != PairingPage.Start -> ::back
        else -> onBack
    }) {
        if (state.isSubmitting) {
            Column(
                Modifier.fillMaxSize().padding(AnyaSpace.Screen).semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(AnyaSpace.Lg, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                Text(if (state.host.isBlank()) stringResource(R.string.pairing_connecting)
                    else stringResource(R.string.pairing_connecting_host, state.host))
            }
        } else key(page) {
            val scroll = rememberScrollState()
            LaunchedEffect(state.error) { if (state.error != null) scroll.scrollTo(0) }
            Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(scroll)
                        .padding(horizontal = AnyaSpace.Lg).padding(top = AnyaSpace.Lg, bottom = AnyaSpace.Xxxl),
                ) {
                    GroupedPageTitle(title)
                    Spacer(Modifier.height(AnyaSpace.Lg))
                    if (page == PairingPage.Manual && cameraDenied) {
                        Text(
                            stringResource(R.string.pairing_camera_denied),
                            Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null)))
                        }) { Text(stringResource(R.string.pairing_permission_settings)) }
                    }
                    val feedback = state.error ?: state.info
                    if (!feedback.isNullOrBlank() && (state.error != null || page != PairingPage.Start)) {
                        Text(
                            feedback, Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(AnyaSpace.Lg))
                    }
                    when (page) {
                        PairingPage.Start -> {
                            Text(
                                stringResource(R.string.pairing_subtitle), Modifier.padding(horizontal = 4.dp),
                                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(AnyaSpace.Xl))
                            Button(
                                onClick = {
                                    haptic.tick()
                                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                        scanning = true
                                    } else {
                                        cameraPermission.launch(Manifest.permission.CAMERA)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                shape = RoundedCornerShape(AnyaSpace.ControlRadius),
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.QrCodeScanner, null)
                                    Text(stringResource(R.string.pairing_scan), style = MaterialTheme.typography.titleMedium)
                                }
                            }
                            Spacer(Modifier.height(AnyaSpace.Xl))
                            GroupedCard {
                                GroupedNavigationRow(stringResource(R.string.pairing_link), { page = PairingPage.Link }, icon = Icons.Rounded.Link)
                                GroupedDivider()
                                GroupedNavigationRow(stringResource(R.string.pairing_manual), { openManual() }, icon = Icons.Rounded.Keyboard)
                            }
                        }
                        PairingPage.Link -> {
                            fun parse() {
                                if (parsePairLink(pairLink) == null) {
                                    invalidLink = true
                                } else {
                                    receiveCode(pairLink)
                                    pairLink = ""
                                    invalidLink = false
                                }
                            }
                            GroupedCard {
                                PairingField(pairLink, {
                                    pairLink = it
                                    invalidLink = false
                                }, stringResource(R.string.pairing_link_input), keyboardType = KeyboardType.Uri,
                                    onDone = ::parse, isError = invalidLink)
                            }
                            if (invalidLink) {
                                Text(stringResource(R.string.pairing_link_invalid),
                                    Modifier.padding(start = 4.dp, top = AnyaSpace.Sm).semantics { liveRegion = LiveRegionMode.Polite },
                                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            Spacer(Modifier.height(AnyaSpace.Xl))
                            AnyaPrimaryButton(stringResource(R.string.pairing_link_parse), ::parse, enabled = pairLink.isNotBlank())
                        }
                        PairingPage.Manual, PairingPage.Confirm -> {
                            val manual = page == PairingPage.Manual
                            val canSubmit = state.host.isNotBlank() && normalizePairingToken(state.token).isNotBlank()
                            GroupedCard {
                                if (manual) {
                                    PairingField(state.host, onHostChange, stringResource(R.string.pairing_host), KeyboardType.Uri)
                                    GroupedDivider()
                                    PairingField(state.port, onPortChange, stringResource(R.string.pairing_port), KeyboardType.Number)
                                    GroupedDivider()
                                    SchemePicker(state.scheme, onSchemeChange)
                                    GroupedDivider()
                                    PairingField(state.token, onTokenChange, stringResource(R.string.pairing_token), KeyboardType.Ascii)
                                    GroupedDivider()
                                } else {
                                    GroupedNavigationRow(
                                        title = stringResource(R.string.pairing_host), detail = state.host,
                                        onClick = { openManual(PairingPage.Confirm) },
                                    )
                                    GroupedDivider()
                                }
                                PairingField(
                                    state.displayName, onDisplayNameChange, stringResource(R.string.pairing_display_name),
                                    supportingText = stringResource(R.string.pairing_display_name_hint, state.displayName.length, HostDisplayName.MAX_LENGTH),
                                    onDone = { if (canSubmit) submit() else focus.clearFocus() },
                                )
                            }
                            Spacer(Modifier.height(AnyaSpace.Xl))
                            AnyaPrimaryButton(
                                stringResource(if (state.replaceDeviceId == null) R.string.pairing_submit else R.string.pairing_submit_repair),
                                ::submit, enabled = canSubmit,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SchemePicker(scheme: String, onSchemeChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = AnyaSpace.Lg, vertical = AnyaSpace.Sm)) {
        Text(stringResource(R.string.pairing_scheme), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(AnyaSpace.Sm)) {
            listOf("ws" to R.string.pairing_scheme_lan, "wss" to R.string.pairing_scheme_wan).forEach { (value, label) ->
                FilterChip(
                    selected = scheme.equals(value, ignoreCase = true), onClick = { onSchemeChange(value) },
                    label = { Text(stringResource(label)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                )
            }
        }
    }
}

@Composable
private fun PairingField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    supportingText: String? = null,
    onDone: (() -> Unit)? = null,
    isError: Boolean = false,
) {
    val focus = LocalFocusManager.current
    TextField(
        value = value, onValueChange = onValueChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth(),
        singleLine = true, isError = isError, supportingText = supportingText?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done),
        keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Next) }, onDone = { onDone?.invoke() }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, errorContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, errorIndicatorColor = Color.Transparent,
        ),
    )
}

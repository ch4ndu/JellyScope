// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.jellyscope.core.domain.model.ServerInfo
import com.jellyscope.ui.component.launch.JellyScopeBrandMark
import com.jellyscope.ui.component.launch.LaunchIcons
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.demo_try
import com.jellyscope.ui.generated.resources.server_entry_discovered_none
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.screen.serverentry.DiscoveredServerUi
import com.jellyscope.ui.screen.serverentry.ServerEntryError
import com.jellyscope.ui.screen.serverentry.ServerEntryEvent
import com.jellyscope.ui.screen.serverentry.ServerEntryIntent
import com.jellyscope.ui.screen.serverentry.ServerEntryUiState
import com.jellyscope.ui.screen.serverentry.ServerEntryViewModel
import com.jellyscope.ui.theme.AmbientLaunchTokens
import org.koin.compose.viewmodel.koinViewModel
import com.jellyscope.ui.component.AdaptiveSpinner as TvSpinner
import org.jetbrains.compose.resources.stringResource as sharedStringResource

@Composable
fun TvServerEntryScreen(
    initialServerUrl: String?,
    onServerValidated: (ServerInfo) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ServerEntryViewModel = koinViewModel(),
    onTryDemo: (() -> Unit)? = null,
    focusDemoOnEntry: Boolean = false,
    showEmptyDiscovery: Boolean = false,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentOnServerValidated by rememberUpdatedState(onServerValidated)

    LaunchedEffect(viewModel, initialServerUrl) {
        val input = viewModel.state.value.input
        if (!initialServerUrl.isNullOrBlank() && input.isBlank()) {
            viewModel.accept(ServerEntryIntent.UpdateInput(initialServerUrl))
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.eventFlow.collect { event ->
            when (event) {
                is ServerEntryEvent.Validated -> currentOnServerValidated(event.serverInfo)
            }
        }
    }

    TvServerEntryContent(
        state = state,
        onServerUrlChange = { value -> viewModel.accept(ServerEntryIntent.UpdateInput(value)) },
        onSubmit = { viewModel.accept(ServerEntryIntent.Submit) },
        onScanAgain = { viewModel.accept(ServerEntryIntent.ScanAgain) },
        onDiscoveredServerClick = { value -> viewModel.accept(ServerEntryIntent.SelectDiscoveredServer(value)) },
        onTryDemo = onTryDemo,
        focusDemoOnEntry = focusDemoOnEntry,
        showEmptyDiscovery = showEmptyDiscovery,
        modifier = modifier,
    )
}

@Composable
internal fun TvServerEntryContent(
    state: ServerEntryUiState,
    onServerUrlChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onScanAgain: () -> Unit,
    onDiscoveredServerClick: (DiscoveredServerUi) -> Unit,
    modifier: Modifier = Modifier,
    onTryDemo: (() -> Unit)? = null,
    focusDemoOnEntry: Boolean = false,
    showEmptyDiscovery: Boolean = false,
) {
    val firstServerRequester = remember { FocusRequester() }
    val validateRequester = remember { FocusRequester() }
    val demoRequester = remember { FocusRequester() }
    var demoFocused by remember { mutableStateOf(false) }
    var addressFocused by remember { mutableStateOf(false) }
    val hasDiscoveryContent = state.discoveredServers.isNotEmpty() || state.isScanning

    LaunchedEffect(if (focusDemoOnEntry) null else state.discoveredServers.firstOrNull()?.id) {
        if (focusDemoOnEntry && onTryDemo != null) {
            demoRequester.requestFocusSafely()
        } else {
            val initial = if (state.discoveredServers.isEmpty()) validateRequester else firstServerRequester
            requestTvFocusWithRetry {
                // A discovery reply can arrive while the user is already entering a URL.
                demoFocused || addressFocused || initial.requestFocusSafely()
            }
        }
    }
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(TvDimens.launchScreenPadding),
    ) {
        JellyScopeBrandMark(landscape = true)
        Spacer(modifier = Modifier.height(TvDimens.launchSectionGap.times(2)))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvAmbientLaunchTitle(text = stringResource(R.string.tv_connect_title))
            onTryDemo?.let {
                TvAmbientSecondaryButton(
                    text = sharedStringResource(Res.string.demo_try),
                    onClick = it,
                    modifier = Modifier.focusRequester(demoRequester).onFocusChanged { demoFocused = it.hasFocus },
                )
            }
        }
        Spacer(modifier = Modifier.height(TvDimens.launchSectionGap))

        if (hasDiscoveryContent || (showEmptyDiscovery && state.isDiscoveryAvailable)) {
            TvDiscoveredServers(
                servers = state.discoveredServers,
                isScanning = state.isScanning,
                scanFailed = state.scanFailed,
                enabled = !state.isValidating,
                firstServerRequester = firstServerRequester,
                onDiscoveredServerClick = onDiscoveredServerClick,
            )
        }
        Spacer(modifier = Modifier.height(TvDimens.launchSectionGap.plus(20.dp)))

        TvAmbientSectionTitle(
            text = stringResource(R.string.tv_or_manual),
            leadingIcon = LaunchIcons.Globe,
        )
        state.error?.let { error ->
            Text(
                text = stringResource(error.messageResource),
                color = AmbientLaunchTokens.error,
                style = AmbientTvBodyTextStyle,
                maxLines = 2,
            )
        }
        Spacer(modifier = Modifier.height(TvDimens.launchSectionGap))
        Row(
            modifier = Modifier.fillMaxWidth(1f),
            horizontalArrangement = Arrangement.spacedBy(TvDimens.formGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvInputField(
                value = state.input,
                onValueChange = onServerUrlChange,
                label = stringResource(R.string.tv_server_url_label),
                enabled = !state.isValidating,
                imeAction = ImeAction.Go,
                keyboardType = KeyboardType.Uri,
                onImeAction = {
                    validateRequester.requestFocusSafely()
                    onSubmit()
                },
                modifier =
                    Modifier
                        .onFocusChanged { addressFocused = it.hasFocus }
                        .requiredWidthIn(max = 320.dp)
                        .align(Alignment.CenterVertically),
                colors = AmbientTvInputFieldColors,
                textStyle = AmbientTvBodyTextStyle,
                glowColor = AmbientTvFocusGlowColor,
                glowElevation = TvDimens.launchFocusGlowElevation,
            )
            TvAmbientPrimaryButton(
                text =
                    stringResource(
                        if (state.isValidating) {
                            R.string.tv_validating_server
                        } else {
                            R.string.tv_validate_server
                        },
                    ),
                onClick = onSubmit,
                enabled = !state.isValidating,
                loading = state.isValidating,
                modifier =
                    Modifier
                        .focusRequester(validateRequester)
                        .padding(bottom = 12.dp),
            )
            if (state.isDiscoveryAvailable) {
                TvAmbientSecondaryButton(
                    text = stringResource(R.string.tv_scan_again),
                    onClick = {
                        validateRequester.requestFocusSafely()
                        onScanAgain()
                    },
                    enabled = !state.isScanning,
                    modifier =
                        Modifier
                            .padding(bottom = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun TvDiscoveredServers(
    servers: List<DiscoveredServerUi>,
    isScanning: Boolean,
    scanFailed: Boolean,
    enabled: Boolean,
    firstServerRequester: FocusRequester,
    onDiscoveredServerClick: (DiscoveredServerUi) -> Unit,
) {
    TvAmbientSectionTitle(
        text = stringResource(R.string.tv_discovered_title),
        leadingIcon = LaunchIcons.Lan,
    )
    LazyRow(
        // Reserve both list edges so focus scaling cannot clip the first or last card.
        contentPadding =
            PaddingValues(
                horizontal = TvDimens.launchListHorizontalReserve,
                vertical = TvDimens.gridContentTopPadding,
            ),
        horizontalArrangement = Arrangement.spacedBy(TvDimens.formGap),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (servers.isEmpty() && !isScanning) {
            item(key = "none") {
                Text(
                    text =
                        if (scanFailed) {
                            stringResource(R.string.tv_discovery_failed)
                        } else {
                            sharedStringResource(Res.string.server_entry_discovered_none)
                        },
                    color = AmbientLaunchTokens.textSecondary,
                    style = AmbientTvBodyTextStyle,
                )
            }
        }
        if (isScanning) {
            item(key = "scanning") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(TvDimens.settingsValueGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvSpinner(
                        size = TvDimens.launchSpinnerSize,
                        color = AmbientLaunchTokens.accent,
                    )
                    Text(
                        text = stringResource(R.string.tv_discovered_scanning),
                        color = AmbientLaunchTokens.textSecondary,
                        style = AmbientTvBodyTextStyle,
                        maxLines = 1,
                    )
                }
            }
        }
        itemsIndexed(
            items = servers,
            key = { _, server -> server.id },
        ) { index, server ->
            TvAmbientDiscoveredServerCard(
                server = server,
                onClick = { onDiscoveredServerClick(server) },
                enabled = enabled,
                modifier =
                    Modifier
                        .wrapContentWidth()
                        .then(
                            if (index == 0) {
                                Modifier.focusRequester(firstServerRequester)
                            } else {
                                Modifier
                            },
                        ),
            )
        }
    }
}

private val ServerEntryError.messageResource: Int
    get() =
        when (this) {
            ServerEntryError.InvalidUrl -> R.string.tv_error_invalid_url
            ServerEntryError.NotReachable -> R.string.tv_error_not_reachable
            ServerEntryError.ServerError -> R.string.tv_error_server
        }

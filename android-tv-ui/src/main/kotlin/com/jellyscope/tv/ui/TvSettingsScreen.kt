// SPDX-License-Identifier: MPL-2.0
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.jellyscope.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jellyscope.core.domain.model.AppColorThemeId
import com.jellyscope.core.domain.model.DOWNLOAD_BYTES_PER_GB
import com.jellyscope.core.domain.model.DownloadRemovalPreview
import com.jellyscope.core.domain.model.ImageQuality
import com.jellyscope.core.domain.model.SegmentSkipPolicy
import com.jellyscope.core.domain.model.SendClientLogsResult
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.TileSizeId
import com.jellyscope.core.domain.playback.AndroidTvMpvVideoOutput
import com.jellyscope.core.domain.playback.MediaSegmentType
import com.jellyscope.core.domain.playback.PlaybackQualityPolicy
import com.jellyscope.core.domain.playback.PlayerAudioMode
import com.jellyscope.core.domain.playback.PlayerBackend
import com.jellyscope.core.domain.playback.PlayerHdrMode
import com.jellyscope.core.domain.playback.playbackQualityChoices
import com.jellyscope.core.domain.playback.vlcTranscodeBudgetOptions
import com.jellyscope.core.util.LogBufferSize
import com.jellyscope.tv.TvSettingsPreferencesIntent
import com.jellyscope.tv.TvSettingsPreferencesViewModel
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.app_name
import com.jellyscope.ui.screen.account.AccountIntent
import com.jellyscope.ui.screen.account.AccountUiError
import com.jellyscope.ui.screen.account.AccountUiState
import com.jellyscope.ui.screen.account.AccountViewModel
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.screen.settings.PlaybackTimelineActivity
import com.jellyscope.ui.screen.settings.PlaybackTimelineDelivery
import com.jellyscope.ui.screen.settings.PlaybackTimelineFeedback
import com.jellyscope.ui.screen.settings.SettingsIcons
import com.jellyscope.ui.screen.settings.SettingsIntent
import com.jellyscope.ui.screen.settings.SettingsUiState
import com.jellyscope.ui.screen.settings.SettingsViewModel
import com.jellyscope.ui.screen.settings.autoplayDelayOptions
import com.jellyscope.ui.screen.settings.rememberPlaybackTimelineExporter
import com.jellyscope.ui.theme.themeSwatchColors
import kotlinx.coroutines.flow.collect
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import com.jellyscope.ui.component.AdaptiveSpinner as TvSpinner
import com.jellyscope.ui.component.DetailText as TvText
import org.jetbrains.compose.resources.stringResource as sharedStringResource

@Composable
internal fun TvSettingsScreen(
    session: Session,
    onLogoutComplete: () -> Unit,
    modifier: Modifier = Modifier,
    launcherSettings: List<TvLauncherSetting> = emptyList(),
    returnToSignIn: Boolean = false,
    viewModel: SettingsViewModel = koinViewModel(parameters = { parametersOf(session) }),
    accountViewModel: AccountViewModel = koinViewModel(),
    onlineAvailable: (() -> Boolean)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val accountState by accountViewModel.state.collectAsStateWithLifecycle()
    val preferenceViewModel: TvSettingsPreferencesViewModel = koinViewModel()
    val focusedCardZoomEnabled by preferenceViewModel.focusedCardZoomEnabled.collectAsStateWithLifecycle()
    val showLibraryGridHero by preferenceViewModel.showLibraryGridHero.collectAsStateWithLifecycle()
    var logFeedback by remember { mutableStateOf<SendClientLogsResult?>(null) }
    var timelineSaveFeedback by remember { mutableStateOf<PlaybackTimelineFeedback?>(null) }
    var timelineSendFeedback by remember { mutableStateOf<PlaybackTimelineFeedback?>(null) }
    var logoutFailed by remember { mutableStateOf(false) }
    var accountLogoutId by remember(accountViewModel) { mutableStateOf<String?>(null) }
    // Same shared Storage Access Framework bridge as Android mobile; registered at screen level so
    // a restored picker result still arrives.
    val playbackTimelineExporter = rememberPlaybackTimelineExporter(viewModel)
    val hostedRail = LocalTvHostedRailController.current
    val serverRequester = remember { FocusRequester() }
    val contentEntryRequests = remember { mutableIntStateOf(0) }
    val registrationKey = remember { hostedRail.contentRegistrationKey }
    val requestContentFocus =
        remember {
            {
                contentEntryRequests.intValue += 1
                true
            }
        }

    LaunchedEffect(hostedRail.visible, registrationKey, serverRequester) {
        if (hostedRail.visible) {
            hostedRail.setContentRightFocusRequester(registrationKey, serverRequester)
            hostedRail.setContentRightFocusAction(registrationKey, requestContentFocus)
        }
    }

    fun requestRailFocus(): Boolean = if (hostedRail.enabled) hostedRail.requestRailFocus() else false

    BackHandler(enabled = !hostedRail.railHasFocus) { hostedRail.requestRailFocus() }

    if (launcherSettings.isNotEmpty()) {
        DisposableEffect(viewModel, accountViewModel) {
            onDispose {
                accountViewModel.accept(AccountIntent.DismissPendingRemoval)
                if (viewModel.state.value.logoutRemovalPreview != null) viewModel.accept(SettingsIntent.DismissLogoutRemoval)
            }
        }
    }
    LaunchedEffect(viewModel, playbackTimelineExporter) {
        viewModel.events.collect { event ->
            when (event) {
                is com.jellyscope.ui.screen.settings.SettingsEvent.ClientLogsSent -> logFeedback = event.result
                com.jellyscope.ui.screen.settings.SettingsEvent.LogoutFailed -> logoutFailed = true
                is com.jellyscope.ui.screen.settings.SettingsEvent.SavePlaybackTimeline ->
                    playbackTimelineExporter.launch(event.operationId)
                is com.jellyscope.ui.screen.settings.SettingsEvent.PlaybackTimelineDelivered ->
                    when (event.delivery) {
                        PlaybackTimelineDelivery.Save -> timelineSaveFeedback = event.feedback
                        PlaybackTimelineDelivery.Send -> timelineSendFeedback = event.feedback
                    }
            }
        }
    }

    fun logout() {
        if (accountViewModel.state.value.signingOutAccountId != null || viewModel.state.value.isLoggingOut) return
        logoutFailed = false
        accountLogoutId = null
        if (launcherSettings.isEmpty()) {
            viewModel.accept(SettingsIntent.Logout(onLogoutComplete))
            return
        }
        when (val target = accountViewModel.state.value.launcherLogout(session)) {
            null -> logoutFailed = true
            LauncherLogout.LastAccount -> viewModel.accept(SettingsIntent.Logout(onLogoutComplete))
            is LauncherLogout.ActiveAccount -> {
                accountLogoutId = target.id
                accountViewModel.accept(AccountIntent.SignOut(target.id))
            }
        }
    }

    LaunchedEffect(accountLogoutId, accountState.signingOutAccountId) {
        if (accountLogoutId != null && accountViewModel.state.value.signingOutAccountId == null) {
            logoutFailed = accountViewModel.state.value.error != null
            accountLogoutId = null
        }
    }

    // Keep the preview and its confirmation with the operation that acquired it.
    val removingAccount = accountLogoutId != null && accountState.signingOutAccountId == accountLogoutId
    TvSettingsContent(
        session = session,
        state =
            if (removingAccount) {
                state.copy(
                    isLoggingOut = true,
                    logoutRemovalPreview = accountState.removalPreview?.takeIf { accountState.removalPreviewAccountId == accountLogoutId },
                )
            } else {
                state
            },
        accountState = accountState,
        serverFocusRequester = serverRequester,
        requestInitialFocus = !hostedRail.contentAutofocusSuppressed,
        entryFocusRequests = contentEntryRequests.intValue,
        contentStartPadding = if (hostedRail.visible) TvDimens.drawerContentStartPadding else TvDimens.overscanHorizontal,
        onRequestRailFocus = ::requestRailFocus,
        launcherSettings = launcherSettings,
        returnToSignIn = returnToSignIn,
        onLogout = ::logout,
        onConfirmLogoutRemoval = {
            if (accountLogoutId != null) {
                accountViewModel.accept(AccountIntent.ConfirmPendingRemoval)
            } else {
                viewModel.accept(SettingsIntent.ConfirmLogoutRemoval(onLogoutComplete))
            }
        },
        onDismissLogoutRemoval = {
            if (accountLogoutId != null) {
                accountViewModel.accept(AccountIntent.DismissPendingRemoval)
            } else {
                viewModel.accept(SettingsIntent.DismissLogoutRemoval)
            }
        },
        onSwitchAccount = { accountId -> accountViewModel.accept(AccountIntent.SwitchTo(accountId)) },
        onAddAccount = {
            serverUrl,
            username,
            password,
            ->
            accountViewModel.accept(AccountIntent.AddAccount(serverUrl, username, password))
        },
        onDefaultQualityPolicySelected = { policy -> viewModel.accept(SettingsIntent.SetDefaultQualityPolicy(policy)) },
        onVlcTranscodeMaxBitrateSelected = { maxBitrateBps ->
            viewModel.accept(SettingsIntent.SetVlcTranscodeMaxBitrateBps(maxBitrateBps))
        },
        onDefaultPlayerBackendSelected = { backend -> viewModel.accept(SettingsIntent.SetDefaultPlayerBackend(backend)) },
        onMpvVideoOutputSelected = { output -> viewModel.accept(SettingsIntent.SetAndroidTvMpvVideoOutput(output)) },
        onRetryPlaybackPreferences = { viewModel.accept(SettingsIntent.ReloadPlaybackPreferences) },
        onPreferredAudioLanguageChange = { language -> viewModel.accept(SettingsIntent.SetPreferredAudioLanguage(language)) },
        onPreferredSubtitleLanguageChange = { language -> viewModel.accept(SettingsIntent.SetPreferredSubtitleLanguage(language)) },
        onAutoPlayNextChange = { enabled -> viewModel.accept(SettingsIntent.SetAutoPlayNext(enabled)) },
        onAutoPlayNextDelaySelected = { delaySeconds -> viewModel.accept(SettingsIntent.SetAutoPlayNextDelaySeconds(delaySeconds)) },
        onStillWatchingPromptChange = { enabled -> viewModel.accept(SettingsIntent.SetStillWatchingPrompt(enabled)) },
        onPlaybackWarningsEnabledChange = { enabled -> viewModel.accept(SettingsIntent.SetPlaybackWarningsEnabled(enabled)) },
        onPlayerAudioModeSelected = { audioMode -> viewModel.accept(SettingsIntent.SetPlayerAudioMode(audioMode)) },
        onPlayerHdrModeSelected = { hdrMode -> viewModel.accept(SettingsIntent.SetPlayerHdrMode(hdrMode)) },
        onMatchDisplayRefreshRateChange = { enabled -> viewModel.accept(SettingsIntent.SetMatchDisplayRefreshRate(enabled)) },
        onSegmentSkipPolicySelected = { type, policy -> viewModel.accept(SettingsIntent.SetSegmentSkipPolicy(type, policy)) },
        onRefreshPlayerDevicePolicy = { viewModel.accept(SettingsIntent.RefreshPlayerDevicePolicy) },
        onThemeSelected = { theme -> viewModel.accept(SettingsIntent.SetAppTheme(theme)) },
        onTileSizeSelected = { tileSize -> viewModel.accept(SettingsIntent.SetTileSize(tileSize)) },
        onImageQualitySelected = { imageQuality -> viewModel.accept(SettingsIntent.SetImageQuality(imageQuality)) },
        focusedCardZoomEnabled = focusedCardZoomEnabled,
        showLibraryGridHero = showLibraryGridHero,
        onFocusedCardZoomEnabledChange = { enabled ->
            preferenceViewModel.accept(TvSettingsPreferencesIntent.SetFocusedCardZoomEnabled(enabled))
        },
        onShowLibraryGridHeroChange = { enabled ->
            preferenceViewModel.accept(TvSettingsPreferencesIntent.SetShowLibraryGridHero(enabled))
        },
        onRememberLastLibraryViewChange = { enabled -> viewModel.accept(SettingsIntent.SetRememberLastLibraryView(enabled)) },
        onOpenSubtitlesApiKeyChange = { value, onSuccess -> viewModel.accept(SettingsIntent.SetOpenSubtitlesApiKey(value, onSuccess)) },
        onRetryOpenSubtitlesApiKeyLoad = { viewModel.accept(SettingsIntent.RetryOpenSubtitlesApiKeyLoad) },
        onClearLocalSubtitles = { viewModel.accept(SettingsIntent.ClearLocalSubtitles) },
        logFeedback = logFeedback,
        logoutFailed = logoutFailed,
        onCollectLogsChange = { enabled -> viewModel.accept(SettingsIntent.SetLogCollectionEnabled(enabled)) },
        onVerboseLogcatChange = { enabled -> viewModel.accept(SettingsIntent.SetVerboseLogcatEnabled(enabled)) },
        onPlaybackInfoAtStartChange = { enabled -> viewModel.accept(SettingsIntent.SetPlaybackInfoAtStartEnabled(enabled)) },
        onPlayerClockChange = { enabled -> viewModel.accept(SettingsIntent.SetPlayerClockEnabled(enabled)) },
        onSendClientLogs = {
            if (onlineAvailable?.invoke() == false) {
                logFeedback = SendClientLogsResult.UploadDisallowed
            } else {
                viewModel.accept(SettingsIntent.SendClientLogs)
            }
        },
        timelineSaveFeedback = timelineSaveFeedback,
        timelineSendFeedback = timelineSendFeedback,
        onSavePlaybackTimeline = {
            timelineSaveFeedback = null
            viewModel.accept(SettingsIntent.SavePlaybackTimeline)
        },
        onSendPlaybackTimeline = {
            if (onlineAvailable?.invoke() == false) {
                timelineSendFeedback = PlaybackTimelineFeedback.UploadDisallowed
            } else {
                timelineSendFeedback = null
                viewModel.accept(SettingsIntent.SendPlaybackTimeline)
            }
        },
        modifier = modifier.fillMaxSize(),
    )
}

@Composable
internal fun TvSettingsContent(
    session: Session,
    state: SettingsUiState,
    accountState: AccountUiState,
    serverFocusRequester: FocusRequester = remember { FocusRequester() },
    requestInitialFocus: Boolean,
    entryFocusRequests: Int = 0,
    initialScrollFraction: Float = 0f,
    initialDialogTile: TvSettingsTileId? = null,
    contentStartPadding: Dp = TvDimens.overscanHorizontal,
    onRequestRailFocus: () -> Boolean = { false },
    launcherSettings: List<TvLauncherSetting> = emptyList(),
    returnToSignIn: Boolean = false,
    onLogout: () -> Unit,
    onConfirmLogoutRemoval: () -> Unit = {},
    onDismissLogoutRemoval: () -> Unit = {},
    onSwitchAccount: (String) -> Unit,
    onAddAccount: (String, String, String) -> Unit,
    onDefaultQualityPolicySelected: (PlaybackQualityPolicy) -> Unit,
    onVlcTranscodeMaxBitrateSelected: (Long?) -> Unit = {},
    onDefaultPlayerBackendSelected: (PlayerBackend) -> Unit = {},
    onMpvVideoOutputSelected: (AndroidTvMpvVideoOutput) -> Unit = {},
    onRetryPlaybackPreferences: () -> Unit = {},
    onPreferredAudioLanguageChange: (String?) -> Unit,
    onPreferredSubtitleLanguageChange: (String?) -> Unit,
    onAutoPlayNextChange: (Boolean) -> Unit = {},
    onAutoPlayNextDelaySelected: (Int) -> Unit = {},
    onStillWatchingPromptChange: (Boolean) -> Unit,
    onPlaybackWarningsEnabledChange: (Boolean) -> Unit = {},
    onPlayerAudioModeSelected: (PlayerAudioMode) -> Unit,
    onPlayerHdrModeSelected: (PlayerHdrMode) -> Unit,
    onMatchDisplayRefreshRateChange: (Boolean) -> Unit,
    onSegmentSkipPolicySelected: (MediaSegmentType, SegmentSkipPolicy) -> Unit,
    onRefreshPlayerDevicePolicy: () -> Unit,
    onThemeSelected: (AppColorThemeId) -> Unit,
    onTileSizeSelected: (TileSizeId) -> Unit,
    onImageQualitySelected: (ImageQuality) -> Unit = {},
    focusedCardZoomEnabled: Boolean,
    showLibraryGridHero: Boolean,
    onFocusedCardZoomEnabledChange: (Boolean) -> Unit,
    onShowLibraryGridHeroChange: (Boolean) -> Unit,
    onRememberLastLibraryViewChange: (Boolean) -> Unit,
    onOpenSubtitlesApiKeyChange: (String, () -> Unit) -> Unit = { _, _ -> },
    onRetryOpenSubtitlesApiKeyLoad: () -> Unit = {},
    onClearLocalSubtitles: () -> Unit = {},
    logFeedback: SendClientLogsResult? = null,
    logoutFailed: Boolean = false,
    onCollectLogsChange: (Boolean) -> Unit = {},
    onVerboseLogcatChange: (Boolean) -> Unit = {},
    onPlaybackInfoAtStartChange: (Boolean) -> Unit = {},
    onPlayerClockChange: (Boolean) -> Unit = {},
    onSendClientLogs: () -> Unit = {},
    timelineSaveFeedback: PlaybackTimelineFeedback? = null,
    timelineSendFeedback: PlaybackTimelineFeedback? = null,
    onSavePlaybackTimeline: () -> Unit = {},
    onSendPlaybackTimeline: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val isInspectionMode = LocalInspectionMode.current
    val rowAwareMarioSpec = rememberRowAwareMarioBringIntoViewSpec()
    val tileRequesters = remember { List(TvSettingsTileId.entries.size) { FocusRequester() } }
    var focusedTile by remember { mutableStateOf(tvSettingsEntryTile) }
    val focusedTileByRow = remember { mutableMapOf<Int, TvSettingsTileId>() }
    var openTile by rememberSaveable { mutableStateOf(initialDialogTile) }
    var restoreTile by remember { mutableStateOf<TvSettingsTileId?>(null) }
    var restoreRequests by remember { mutableIntStateOf(0) }
    var logoutRemovalDismissRequested by remember { mutableStateOf(false) }

    fun requesterFor(tile: TvSettingsTileId): FocusRequester =
        if (tile == tvSettingsEntryTile) serverFocusRequester else tileRequesters[tile.ordinal]

    fun dismissDialog() {
        openTile = null
        restoreRequests++
    }

    fun openDialog(tile: TvSettingsTileId) {
        restoreTile = tvSettingsDialogRestoreTarget(tile)
        openTile = tile
    }

    fun dispatchLogoutRemoval(action: TvLogoutRemovalDialogAction) {
        logoutRemovalDismissRequested =
            dispatchTvLogoutRemovalDialogAction(
                action = action,
                dismissalRequested = logoutRemovalDismissRequested,
                onConfirm = onConfirmLogoutRemoval,
                onDismiss = onDismissLogoutRemoval,
            )
    }

    val launcherRequesters = remember(launcherSettings.size) { List(launcherSettings.size) { FocusRequester() } }
    // The launcher extends Account after Logout. Keep the last column for vertical re-entry.
    var launcherColumn by remember { mutableIntStateOf(-1) }

    fun entryRequester(tile: TvSettingsTileId): FocusRequester =
        if (tile.row == TvSettingsSectionId.Account.row) {
            launcherRequesters.getOrNull(launcherColumn) ?: requesterFor(tile)
        } else {
            requesterFor(tile)
        }

    fun move(direction: FocusDirection): Boolean {
        if (focusedTile == TvSettingsTileId.Logout && launcherRequesters.isNotEmpty()) {
            if (direction == FocusDirection.Right) {
                launcherRequesters.getOrNull(launcherColumn + 1)?.requestFocusSafely()
                return true
            }
            if (direction == FocusDirection.Left && launcherColumn >= 0) {
                (launcherRequesters.getOrNull(launcherColumn - 1) ?: requesterFor(TvSettingsTileId.Logout)).requestFocusSafely()
                return true
            }
        }
        when (val destination = tvSettingsGridDestination(focusedTile, direction, focusedTileByRow)) {
            TvSettingsGridDestination.Rail -> onRequestRailFocus()
            TvSettingsGridDestination.Consume -> Unit
            is TvSettingsGridDestination.Tile -> {
                // Every horizontal row stays composed even when some tiles are
                // outside its viewport. Requesting synchronously therefore
                // keeps logical and actual focus aligned under held-key repeats;
                // the row's bring-into-view policy owns horizontal scrolling.
                entryRequester(destination.id).requestFocusSafely()
            }
        }
        return true
    }

    LaunchedEffect(requestInitialFocus) {
        if (requestInitialFocus) {
            val signInIndex = launcherSettings.indexOfFirst { it.icon == TvLauncherSetting.Icon.SignIn }
            val signIn = if (returnToSignIn) launcherRequesters.getOrNull(signInIndex) else null
            requestTvFocusWithRetry { (signIn ?: requesterFor(focusedTile)).requestFocusSafely() }
        }
    }
    LaunchedEffect(entryFocusRequests) {
        if (entryFocusRequests > 0) {
            requestTvFocusWithRetry {
                entryRequester(focusedTile).requestFocusSafely()
            }
        }
    }
    LaunchedEffect(restoreRequests) {
        val tile = restoreTile ?: return@LaunchedEffect
        if (restoreRequests > 0) requestTvFocusWithRetry { requesterFor(tile).requestFocusSafely() }
    }
    LaunchedEffect(state.logoutRemovalPreview, logoutRemovalDismissRequested) {
        val completed =
            completeTvLogoutRemovalDismissalIfReady(
                dismissalRequested = logoutRemovalDismissRequested,
                previewPresent = state.logoutRemovalPreview != null,
                onComplete = {
                    restoreTile = tvSettingsDialogRestoreTarget(TvSettingsTileId.Logout)
                    dismissDialog()
                },
            )
        if (completed) logoutRemovalDismissRequested = false
    }
    if (isInspectionMode) {
        LaunchedEffect(initialScrollFraction, scrollState.maxValue) {
            scrollState.scrollTo((scrollState.maxValue * initialScrollFraction.coerceIn(0f, 1f)).toInt())
        }
    }

    CompositionLocalProvider(LocalBringIntoViewSpec provides rowAwareMarioSpec) {
        Box(
            modifier =
                modifier
                    .onPreviewKeyEvent { event ->
                        if (openTile != null || event.type != KeyEventType.KeyDown) {
                            false
                        } else {
                            when (event.key) {
                                Key.DirectionLeft -> move(FocusDirection.Left)
                                Key.DirectionRight -> move(FocusDirection.Right)
                                Key.DirectionUp -> move(FocusDirection.Up)
                                Key.DirectionDown -> move(FocusDirection.Down)
                                else -> false
                            }
                        }
                    },
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(
                            top = TvDimens.overscanVertical + TvDimens.settingsContentTopPadding,
                            bottom = TvDimens.overscanVertical,
                        ),
                verticalArrangement = Arrangement.spacedBy(TvDimens.settingsGridRowGap),
            ) {
                tvSettingsGridSections.forEach { section ->
                    TvSettingsSectionRow(section, contentStartPadding) {
                        tvSettingsGridRows[section.row].forEach { tile ->
                            val presentation =
                                tvSettingsTilePresentation(tile, state, focusedCardZoomEnabled, showLibraryGridHero)
                            TvSettingsGridTile(
                                icon = settingsTileIcon(tile),
                                coral = tile.usesCoralIcon(),
                                title = presentation.title,
                                value = presentation.value,
                                focusRequester = requesterFor(tile),
                                onFocused = {
                                    if (tile.row == TvSettingsSectionId.Account.row) launcherColumn = -1
                                    focusedTile = tile
                                    focusedTileByRow[tile.row] = tile
                                },
                                onClick = { openDialog(tile) },
                                modifier = Modifier.width(TvDimens.settingsGridCircleDiameter),
                            )
                        }
                        if (section == TvSettingsSectionId.Account) {
                            LauncherAccountTiles(launcherSettings, launcherRequesters) { column ->
                                launcherColumn = column
                                focusedTile = TvSettingsTileId.Logout
                                focusedTileByRow[section.row] = focusedTile
                            }
                        }
                    }
                }
            }
            TvSettingsScrollIndicator(
                progress = {
                    if (scrollState.maxValue == 0) 0f else scrollState.value.toFloat() / scrollState.maxValue
                },
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = TvDimens.settingsGridIndicatorEndPadding),
            )
        }
    }

    val logoutRemovalPreview = state.logoutRemovalPreview
    if (logoutRemovalPreview != null) {
        TvLogoutRemovalDialog(
            preview = logoutRemovalPreview,
            dismissalRequested = logoutRemovalDismissRequested,
            onConfirm = { dispatchLogoutRemoval(TvLogoutRemovalDialogAction.Confirm) },
            onDismiss = { dispatchLogoutRemoval(TvLogoutRemovalDialogAction.Dismiss) },
        )
    } else if (!logoutRemovalDismissRequested) {
        openTile?.let { tile ->
            TvSettingsTileDialog(
                tile = tile,
                launcher = launcherSettings.isNotEmpty(),
                session = session,
                state = state,
                accountState = accountState,
                focusedCardZoomEnabled = focusedCardZoomEnabled,
                showLibraryGridHero = showLibraryGridHero,
                onDismiss = ::dismissDialog,
                onLogout = onLogout,
                onSwitchAccount = onSwitchAccount,
                onAddAccount = onAddAccount,
                onDefaultQualityPolicySelected = onDefaultQualityPolicySelected,
                onVlcTranscodeMaxBitrateSelected = onVlcTranscodeMaxBitrateSelected,
                onDefaultPlayerBackendSelected = onDefaultPlayerBackendSelected,
                onMpvVideoOutputSelected = onMpvVideoOutputSelected,
                onRetryPlaybackPreferences = onRetryPlaybackPreferences,
                onPreferredAudioLanguageChange = onPreferredAudioLanguageChange,
                onPreferredSubtitleLanguageChange = onPreferredSubtitleLanguageChange,
                onAutoPlayNextChange = onAutoPlayNextChange,
                onAutoPlayNextDelaySelected = onAutoPlayNextDelaySelected,
                onStillWatchingPromptChange = onStillWatchingPromptChange,
                onPlaybackWarningsEnabledChange = onPlaybackWarningsEnabledChange,
                onPlayerAudioModeSelected = onPlayerAudioModeSelected,
                onPlayerHdrModeSelected = onPlayerHdrModeSelected,
                onMatchDisplayRefreshRateChange = onMatchDisplayRefreshRateChange,
                onSegmentSkipPolicySelected = onSegmentSkipPolicySelected,
                onRefreshPlayerDevicePolicy = onRefreshPlayerDevicePolicy,
                onThemeSelected = onThemeSelected,
                onTileSizeSelected = onTileSizeSelected,
                onImageQualitySelected = onImageQualitySelected,
                onFocusedCardZoomEnabledChange = onFocusedCardZoomEnabledChange,
                onShowLibraryGridHeroChange = onShowLibraryGridHeroChange,
                onRememberLastLibraryViewChange = onRememberLastLibraryViewChange,
                onOpenSubtitlesApiKeyChange = onOpenSubtitlesApiKeyChange,
                onRetryOpenSubtitlesApiKeyLoad = onRetryOpenSubtitlesApiKeyLoad,
                onClearLocalSubtitles = onClearLocalSubtitles,
                logFeedback = logFeedback,
                logoutFailed = logoutFailed,
                onCollectLogsChange = onCollectLogsChange,
                onVerboseLogcatChange = onVerboseLogcatChange,
                onPlaybackInfoAtStartChange = onPlaybackInfoAtStartChange,
                onPlayerClockChange = onPlayerClockChange,
                onSendClientLogs = onSendClientLogs,
                timelineSaveFeedback = timelineSaveFeedback,
                timelineSendFeedback = timelineSendFeedback,
                onSavePlaybackTimeline = onSavePlaybackTimeline,
                onSendPlaybackTimeline = onSendPlaybackTimeline,
            )
        }
    }
}

internal enum class TvLogoutRemovalDialogAction {
    Confirm,
    Dismiss,
}

internal data class TvLogoutRemovalSummary(
    val recordCount: Long,
    val displayedBytes: Long,
)

internal fun tvLogoutRemovalSummary(preview: DownloadRemovalPreview): TvLogoutRemovalSummary =
    preview.confirmations.fold(TvLogoutRemovalSummary(recordCount = 0L, displayedBytes = 0L)) { summary, confirmation ->
        TvLogoutRemovalSummary(
            recordCount = tvLogoutRemovalSaturatingAdd(summary.recordCount, confirmation.recordCount),
            displayedBytes = tvLogoutRemovalSaturatingAdd(summary.displayedBytes, confirmation.displayedBytes),
        )
    }

internal fun dispatchTvLogoutRemovalDialogAction(
    action: TvLogoutRemovalDialogAction,
    dismissalRequested: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
): Boolean {
    if (dismissalRequested) return true
    return when (action) {
        TvLogoutRemovalDialogAction.Confirm -> {
            onConfirm()
            false
        }
        TvLogoutRemovalDialogAction.Dismiss -> {
            onDismiss()
            true
        }
    }
}

internal fun completeTvLogoutRemovalDismissalIfReady(
    dismissalRequested: Boolean,
    previewPresent: Boolean,
    onComplete: () -> Unit,
): Boolean {
    if (!dismissalRequested || previewPresent) return false
    onComplete()
    return true
}

private fun tvLogoutRemovalSaturatingAdd(
    left: Long,
    right: Long,
): Long = if (right > Long.MAX_VALUE - left) Long.MAX_VALUE else left + right

private data class TvSettingsTilePresentation(
    val title: String,
    val value: String,
)

@Composable
private fun TvSettingsSectionRow(
    section: TvSettingsSectionId,
    contentStartPadding: Dp,
    content: @Composable () -> Unit,
) {
    val contentEndPadding = TvDimens.overscanHorizontal + TvDimens.settingsGridIndicatorWidth + TvDimens.settingsGridIndicatorEndPadding
    Column(verticalArrangement = Arrangement.spacedBy(TvDimens.settingsGridSectionLabelGap)) {
        TvText(
            text = tvSettingsSectionTitle(section),
            modifier = Modifier.padding(start = contentStartPadding, end = contentEndPadding),
            color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
            maxLines = 1,
        )
        CompositionLocalProvider(LocalBringIntoViewSpec provides rememberMarioBringIntoViewSpec()) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(
                            start = contentStartPadding + TvDimens.settingsGridTileFocusReserve,
                            end = contentEndPadding + TvDimens.settingsGridTileFocusReserve,
                            top = TvDimens.settingsGridTileFocusReserve,
                            bottom = TvDimens.settingsGridTileFocusReserve,
                        ),
                horizontalArrangement = Arrangement.spacedBy(TvDimens.settingsGridTileGap),
            ) {
                content()
            }
        }
    }
}

@Composable
fun tvLauncherServerDetail(url: String): String {
    val notice =
        stringResource(if (url.startsWith("http://", true)) R.string.tv_launcher_http_notice else R.string.tv_launcher_https_notice)
    return "$url\n\n$notice"
}

class TvLauncherSetting(
    val icon: Icon,
    val title: String,
    val value: String,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
) {
    enum class Icon { SignIn, RetryLogout, Server, Refresh, Demo, Home }
}

@Composable
private fun LauncherAccountTiles(
    settings: List<TvLauncherSetting>,
    requesters: List<FocusRequester>,
    onFocused: (Int) -> Unit,
) {
    settings.forEachIndexed { index, action ->
        TvSettingsGridTile(
            icon =
                when (action.icon) {
                    TvLauncherSetting.Icon.SignIn -> SettingsIcons.SignedInUser
                    TvLauncherSetting.Icon.RetryLogout -> SettingsIcons.SignOut
                    TvLauncherSetting.Icon.Server -> SettingsIcons.ServerUrl
                    TvLauncherSetting.Icon.Refresh -> SettingsIcons.RefreshCapabilities
                    TvLauncherSetting.Icon.Demo -> TvIcons.Play
                    TvLauncherSetting.Icon.Home -> TvIcons.Home
                },
            coral = action.icon == TvLauncherSetting.Icon.RetryLogout,
            title = action.title,
            value = action.value,
            enabled = action.enabled,
            focusRequester = requesters[index],
            onFocused = { onFocused(index) },
            onClick = action.onClick,
            modifier = Modifier.width(TvDimens.settingsGridCircleDiameter),
        )
    }
}

// Signed-out Home has no Session. Reuse the Account row without starting account ViewModels.
@Composable
fun TvLauncherAccountSettings(
    settings: List<TvLauncherSetting>,
    railFocused: Boolean,
    returnToRail: () -> Unit,
) {
    val requesters = remember(settings.size) { List(settings.size) { FocusRequester() } }
    var column by remember { mutableIntStateOf(0) }
    BackHandler(enabled = !railFocused, onBack = returnToRail)
    Box(
        Modifier
            .fillMaxSize()
            .padding(top = TvDimens.overscanVertical + TvDimens.settingsContentTopPadding)
            .focusRestorer()
            .focusGroup()
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (it.key) {
                    Key.DirectionLeft -> if (column == 0) returnToRail() else requesters[column - 1].requestFocusSafely()
                    Key.DirectionRight -> requesters.getOrNull(column + 1)?.requestFocusSafely()
                    Key.DirectionUp, Key.DirectionDown -> Unit
                    else -> return@onPreviewKeyEvent false
                }
                true
            },
    ) {
        TvSettingsSectionRow(TvSettingsSectionId.Account, TvDimens.drawerContentStartPadding) {
            LauncherAccountTiles(settings, requesters) { column = it }
        }
    }
}

@Composable
private fun tvSettingsSectionTitle(section: TvSettingsSectionId): String =
    when (section) {
        TvSettingsSectionId.Account -> stringResource(R.string.tv_settings_account)
        TvSettingsSectionId.Appearance -> stringResource(R.string.tv_settings_appearance)
        TvSettingsSectionId.Playback -> stringResource(R.string.tv_settings_playback)
        TvSettingsSectionId.SkipSegments -> stringResource(R.string.tv_settings_skip_segments)
        TvSettingsSectionId.DevicePlayback -> stringResource(R.string.tv_settings_device_playback)
        TvSettingsSectionId.ServicesAndAbout -> stringResource(R.string.tv_settings_services_about)
        TvSettingsSectionId.Diagnostics -> stringResource(R.string.tv_settings_diagnostics)
    }

@Composable
private fun tvSettingsTilePresentation(
    tile: TvSettingsTileId,
    state: SettingsUiState,
    focusedCardZoomEnabled: Boolean,
    showLibraryGridHero: Boolean,
): TvSettingsTilePresentation {
    val presentation =
        when (tile) {
            TvSettingsTileId.Server -> TvSettingsTilePresentation(stringResource(R.string.tv_settings_server_name), state.serverName)
            TvSettingsTileId.SignedInUser ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_signed_in_user),
                    state.userName,
                )
            TvSettingsTileId.ActiveAccount ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_active_account),
                    state.userName,
                )
            TvSettingsTileId.AddAccount -> TvSettingsTilePresentation(stringResource(R.string.tv_settings_add_account), state.serverName)
            TvSettingsTileId.Logout -> TvSettingsTilePresentation(stringResource(R.string.tv_settings_logout), state.userName)
            TvSettingsTileId.Theme -> TvSettingsTilePresentation(stringResource(R.string.tv_settings_theme), tvThemeLabel(state.appTheme))
            TvSettingsTileId.TileSize ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_tile_size),
                    tvTileSizeLabel(state.tileSize),
                )
            TvSettingsTileId.ImageQuality ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_image_quality),
                    tvImageQualityLabel(state.imageQuality),
                )
            TvSettingsTileId.FocusedCardZoom ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_focused_card_zoom),
                    tvSettingsToggleValue(focusedCardZoomEnabled),
                )
            TvSettingsTileId.RememberLastLibrary ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_remember_library_view),
                    tvSettingsToggleValue(state.rememberLastLibraryView),
                )
            TvSettingsTileId.LibraryGridHero ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_library_grid_hero),
                    tvSettingsToggleValue(showLibraryGridHero),
                )
            TvSettingsTileId.AudioLanguage ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_audio_language),
                    state.playbackPreferences.preferredAudioLanguage ?: stringResource(R.string.tv_settings_language_auto),
                )
            TvSettingsTileId.SubtitleLanguage ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_subtitle_language),
                    state.playbackPreferences.preferredSubtitleLanguage ?: stringResource(R.string.tv_settings_language_auto),
                )
            TvSettingsTileId.MaxBitrate ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_max_bitrate),
                    settingsQualityLabel(
                        settingsQualityChoice(state.playbackPreferences.effectiveDefaultQualityPolicy()),
                    ),
                )
            TvSettingsTileId.VlcTranscodeLimit ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_vlc_transcode_limit),
                    vlcBudgetLabel(state.playbackPreferences.vlcTranscodeMaxBitrateBps),
                )
            TvSettingsTileId.StillWatching ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_still_watching),
                    tvSettingsToggleValue(state.playbackPreferences.stillWatchingPrompt),
                )
            TvSettingsTileId.PlaybackWarnings ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_playback_warnings),
                    tvSettingsToggleValue(state.playbackPreferences.playbackWarningsEnabled),
                )
            TvSettingsTileId.AudioOutput ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_audio_output),
                    tvPlayerAudioModeLabel(state.playerDeviceSettings.audioMode),
                )
            TvSettingsTileId.PlayerBackend ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_player_backend),
                    tvPlayerBackendLabel(state.selectedPlayerBackend),
                )
            TvSettingsTileId.MpvVideoOutput ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_mpv_video_output),
                    if (state.playerBackendChoices.any { it.backend == PlayerBackend.Mpv && it.available }) {
                        tvMpvVideoOutputLabel(state.playerDeviceSettings.androidTvMpvVideoOutput)
                    } else {
                        stringResource(R.string.tv_settings_player_backend_unavailable)
                    },
                )
            TvSettingsTileId.AutoPlayNext ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_autoplay_next),
                    tvSettingsToggleValue(state.playbackPreferences.autoPlayNext),
                )
            TvSettingsTileId.AutoPlayNextDelay ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_autoplay_delay),
                    tvAutoplayDelayLabel(state.playbackPreferences.autoPlayNextDelaySeconds),
                )
            TvSettingsTileId.Intros -> tvSegmentPresentation(MediaSegmentType.Intro, state)
            TvSettingsTileId.Credits -> tvSegmentPresentation(MediaSegmentType.Outro, state)
            TvSettingsTileId.Recaps -> tvSegmentPresentation(MediaSegmentType.Recap, state)
            TvSettingsTileId.Previews -> tvSegmentPresentation(MediaSegmentType.Preview, state)
            TvSettingsTileId.Commercials -> tvSegmentPresentation(MediaSegmentType.Commercial, state)
            TvSettingsTileId.VideoFormats ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_video_formats),
                    state.playerDevicePolicy
                        ?.capabilities
                        ?.videoCodecs
                        .formatCapabilityValue(),
                )
            TvSettingsTileId.AudioFormats ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_audio_formats),
                    state.playerDevicePolicy?.audioCodecs.formatCapabilityValue(),
                )
            TvSettingsTileId.HdrHandling ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_hdr_output),
                    tvPlayerHdrModeLabel(state.playerDeviceSettings.hdrMode),
                )
            TvSettingsTileId.MatchRefreshRate ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_match_display_refresh_rate),
                    tvSettingsToggleValue(state.playerDeviceSettings.matchDisplayRefreshRate),
                )
            TvSettingsTileId.RefreshCapabilities ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_refresh_capabilities),
                    if (state.playerDevicePolicy == null) {
                        stringResource(R.string.tv_settings_player_unknown)
                    } else {
                        stringResource(R.string.tv_settings_capabilities_available)
                    },
                )
            TvSettingsTileId.OpenSubtitlesKey ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_opensubtitles_api_key),
                    when {
                        state.openSubtitlesApiKeyLoadError -> stringResource(R.string.tv_retry)
                        !state.isOpenSubtitlesApiKeyLoaded -> stringResource(R.string.tv_settings_opensubtitles_key_loading)
                        else -> state.openSubtitlesApiKey.maskedSettingValue()
                    },
                )
            TvSettingsTileId.ClearSubtitles ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_local_subtitles_clear),
                    if (state.isClearingLocalSubtitles) {
                        stringResource(
                            R.string.tv_settings_local_subtitles_clearing,
                        )
                    } else {
                        stringResource(R.string.tv_settings_dialog_ready)
                    },
                )
            TvSettingsTileId.AppVersion -> TvSettingsTilePresentation(stringResource(R.string.tv_settings_app_version), state.versionName)
            TvSettingsTileId.AboutJellyScope ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_about),
                    if (LocalInspectionMode.current) {
                        sharedStringResource(Res.string.app_name)
                    } else {
                        stringResource(LocalContext.current.applicationInfo.labelRes)
                    },
                )
            TvSettingsTileId.ServerUrl ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_server_url_label),
                    state.serverUrl,
                )
            TvSettingsTileId.CollectLogs ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_collect_logs),
                    if (state.logCollectionPreferenceError) {
                        stringResource(R.string.tv_settings_collect_logs_error)
                    } else {
                        tvSettingsToggleValue(state.collectLogs)
                    },
                )
            TvSettingsTileId.SendClientLogs ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_send_logs),
                    if (state.isSendingClientLogs) {
                        stringResource(R.string.tv_settings_log_sending)
                    } else if (!state.collectLogs) {
                        stringResource(R.string.tv_settings_device_capabilities_only)
                    } else {
                        stringResource(
                            R.string.tv_settings_log_buffer,
                            state.logBufferSize.entryCount,
                            state.logBufferSize.byteCount / 1_024,
                        )
                    },
                )
            TvSettingsTileId.VerboseLogcat ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_verbose_logcat),
                    tvSettingsToggleValue(state.verboseLogcatEnabled),
                )
            TvSettingsTileId.PlaybackInfoAtStart ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_playback_info_at_start),
                    tvSettingsToggleValue(state.playbackInfoAtStartEnabled),
                )
            TvSettingsTileId.PlayerClock ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_player_clock),
                    tvSettingsToggleValue(state.playerClockEnabled),
                )
            TvSettingsTileId.SavePlaybackTimeline ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_save_timeline),
                    tvPlaybackTimelineTileValue(state, PlaybackTimelineDelivery.Save),
                )
            TvSettingsTileId.SendPlaybackTimeline ->
                TvSettingsTilePresentation(
                    stringResource(R.string.tv_settings_send_timeline),
                    tvPlaybackTimelineTileValue(state, PlaybackTimelineDelivery.Send),
                )
        }
    if (!tile.usesPlaybackPreferences()) return presentation
    return when {
        !state.isPlaybackPreferencesLoaded ->
            presentation.copy(
                value = stringResource(if (state.playbackPreferencesError) R.string.tv_settings_unavailable else R.string.tv_loading),
            )
        state.playbackPreferencesError ->
            presentation.copy(value = stringResource(R.string.tv_settings_playback_unsaved_value, presentation.value))
        else -> presentation
    }
}

@Composable
private fun tvSegmentPresentation(
    type: MediaSegmentType,
    state: SettingsUiState,
): TvSettingsTilePresentation =
    TvSettingsTilePresentation(
        title = segmentTypeLabel(type),
        value = segmentSkipPolicyLabel(state.playbackPreferences.policyFor(type)),
    )

@Composable
private fun tvMpvVideoOutputLabel(output: AndroidTvMpvVideoOutput): String =
    stringResource(
        when (output) {
            AndroidTvMpvVideoOutput.Gpu -> R.string.tv_settings_mpv_output_gpu
            AndroidTvMpvVideoOutput.DirectMediaCodec -> R.string.tv_settings_mpv_output_direct
        },
    )

@Composable
private fun tvPlayerBackendLabel(backend: PlayerBackend): String =
    when (backend) {
        PlayerBackend.Auto,
        PlayerBackend.AVPlayer,
        PlayerBackend.VlcKit,
        PlayerBackend.ExoPlayer,
        -> stringResource(R.string.tv_settings_player_backend_exoplayer)
        PlayerBackend.Mpv -> stringResource(R.string.tv_settings_player_backend_mpv)
        PlayerBackend.LibVlc -> stringResource(R.string.tv_settings_player_backend_libvlc)
    }

@Composable
private fun tvAutoplayDelayLabel(delaySeconds: Int): String =
    if (delaySeconds == 0) {
        stringResource(R.string.tv_settings_autoplay_delay_immediate)
    } else {
        stringResource(R.string.tv_settings_autoplay_delay_seconds, delaySeconds)
    }

@Composable
private fun String.maskedSettingValue(): String =
    if (isBlank()) {
        stringResource(R.string.tv_settings_not_set)
    } else {
        stringResource(R.string.tv_settings_concealed_value)
    }

@Composable
private fun List<String>?.formatCapabilityValue(): String =
    if (isNullOrEmpty()) stringResource(R.string.tv_settings_player_unknown) else joinToString()

@Composable
private fun TvSettingsScrollIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val palette = com.jellyscope.ui.theme.LocalJellyfinPalette.current
    androidx.compose.foundation.Canvas(
        modifier =
            modifier.size(
                width = TvDimens.settingsGridIndicatorWidth,
                height = TvDimens.settingsGridIndicatorHeight,
            ),
    ) {
        val thumbHeight = TvDimens.settingsGridIndicatorMinThumbHeight.toPx().coerceAtMost(size.height)
        val thumbTop = (size.height - thumbHeight) * progress().coerceIn(0f, 1f)
        drawRoundRect(
            color = palette.outline.copy(alpha = 0.48f),
            cornerRadius =
                androidx.compose.ui.geometry
                    .CornerRadius(size.width / 2f),
        )
        drawRoundRect(
            color = palette.cyan,
            topLeft =
                androidx.compose.ui.geometry
                    .Offset(0f, thumbTop),
            size =
                androidx.compose.ui.geometry
                    .Size(size.width, thumbHeight),
            cornerRadius =
                androidx.compose.ui.geometry
                    .CornerRadius(size.width / 2f),
        )
    }
}

@Composable
private fun TvSettingsTileDialog(
    tile: TvSettingsTileId,
    launcher: Boolean,
    session: Session,
    state: SettingsUiState,
    accountState: AccountUiState,
    focusedCardZoomEnabled: Boolean,
    showLibraryGridHero: Boolean,
    onDismiss: () -> Unit,
    onLogout: () -> Unit,
    onSwitchAccount: (String) -> Unit,
    onAddAccount: (String, String, String) -> Unit,
    onDefaultQualityPolicySelected: (PlaybackQualityPolicy) -> Unit,
    onVlcTranscodeMaxBitrateSelected: (Long?) -> Unit,
    onDefaultPlayerBackendSelected: (PlayerBackend) -> Unit,
    onMpvVideoOutputSelected: (AndroidTvMpvVideoOutput) -> Unit,
    onRetryPlaybackPreferences: () -> Unit,
    onPreferredAudioLanguageChange: (String?) -> Unit,
    onPreferredSubtitleLanguageChange: (String?) -> Unit,
    onAutoPlayNextChange: (Boolean) -> Unit,
    onAutoPlayNextDelaySelected: (Int) -> Unit,
    onStillWatchingPromptChange: (Boolean) -> Unit,
    onPlaybackWarningsEnabledChange: (Boolean) -> Unit,
    onPlayerAudioModeSelected: (PlayerAudioMode) -> Unit,
    onPlayerHdrModeSelected: (PlayerHdrMode) -> Unit,
    onMatchDisplayRefreshRateChange: (Boolean) -> Unit,
    onSegmentSkipPolicySelected: (MediaSegmentType, SegmentSkipPolicy) -> Unit,
    onRefreshPlayerDevicePolicy: () -> Unit,
    onThemeSelected: (AppColorThemeId) -> Unit,
    onTileSizeSelected: (TileSizeId) -> Unit,
    onImageQualitySelected: (ImageQuality) -> Unit = {},
    onFocusedCardZoomEnabledChange: (Boolean) -> Unit,
    onShowLibraryGridHeroChange: (Boolean) -> Unit,
    onRememberLastLibraryViewChange: (Boolean) -> Unit,
    onOpenSubtitlesApiKeyChange: (String, () -> Unit) -> Unit,
    onRetryOpenSubtitlesApiKeyLoad: () -> Unit,
    onClearLocalSubtitles: () -> Unit,
    logFeedback: SendClientLogsResult?,
    onCollectLogsChange: (Boolean) -> Unit,
    onVerboseLogcatChange: (Boolean) -> Unit,
    onPlaybackInfoAtStartChange: (Boolean) -> Unit,
    onPlayerClockChange: (Boolean) -> Unit,
    onSendClientLogs: () -> Unit,
    logoutFailed: Boolean,
    timelineSaveFeedback: PlaybackTimelineFeedback?,
    timelineSendFeedback: PlaybackTimelineFeedback?,
    onSavePlaybackTimeline: () -> Unit,
    onSendPlaybackTimeline: () -> Unit,
) {
    val usesPlaybackPreferences = tile.usesPlaybackPreferences()
    if (usesPlaybackPreferences && !state.isPlaybackPreferencesLoaded) {
        TvPlaybackPreferencesStatusDialog(
            loading = !state.playbackPreferencesError,
            onRetry = onRetryPlaybackPreferences,
            onDismiss = onDismiss,
        )
        return
    }
    val retrySave = onRetryPlaybackPreferences.takeIf { usesPlaybackPreferences && state.playbackPreferencesError }
    when (tile.action()) {
        TvSettingsTileAction.Detail -> {
            val presentation = tvSettingsTilePresentation(tile, state, focusedCardZoomEnabled, showLibraryGridHero)
            val detail =
                if (tile == TvSettingsTileId.AboutJellyScope) {
                    stringResource(
                        R.string.tv_settings_about_detail,
                        state.versionName,
                        state.sourceRevision,
                        state.sourceRevision,
                    )
                } else if (launcher && tile == TvSettingsTileId.ServerUrl && presentation.value.isNotBlank()) {
                    tvLauncherServerDetail(presentation.value)
                } else {
                    presentation.value
                }
            TvSettingsDetailDialog(
                title = presentation.title,
                detail = detail,
                onDismiss = onDismiss,
                maxLines = if (tile == TvSettingsTileId.AboutJellyScope) 16 else 8,
            )
        }
        TvSettingsTileAction.SwitchAccount -> TvSwitchAccountDialog(accountState, onSwitchAccount, onDismiss)
        TvSettingsTileAction.AddAccount -> TvAddAccountDialog(session, accountState, onAddAccount, onDismiss)
        TvSettingsTileAction.Logout -> TvLogoutDialog(state.isLoggingOut, logoutFailed, onLogout, onDismiss)
        TvSettingsTileAction.Theme ->
            TvSettingsChoiceDialog(
                title = stringResource(R.string.tv_settings_theme),
                description = stringResource(R.string.tv_settings_theme_description),
                selected = state.appTheme,
                options =
                    AppColorThemeId.entries.map { theme ->
                        TvSettingsDialogOption(
                            value = theme,
                            label = tvThemeLabel(theme),
                            swatchColors = themeSwatchColors(theme),
                        )
                    },
                onSelected = { theme ->
                    onThemeSelected(theme)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.TileSize ->
            TvSettingsChoiceDialog(
                title = stringResource(R.string.tv_settings_tile_size),
                description = stringResource(R.string.tv_settings_tile_size_description),
                selected = state.tileSize,
                options = TileSizeId.entries.map { TvSettingsDialogOption(it, tvTileSizeLabel(it)) },
                onSelected = { size ->
                    onTileSizeSelected(size)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.ImageQuality ->
            TvSettingsChoiceDialog(
                title = stringResource(R.string.tv_settings_image_quality),
                description = stringResource(R.string.tv_settings_image_quality_description),
                selected = state.imageQuality,
                options = ImageQuality.entries.map { TvSettingsDialogOption(it, tvImageQualityLabel(it)) },
                onSelected = { size ->
                    onImageQualitySelected(size)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.FocusedCardZoom ->
            TvBooleanDialog(
                title = stringResource(R.string.tv_settings_focused_card_zoom),
                description = stringResource(R.string.tv_settings_focused_card_zoom_description),
                value = focusedCardZoomEnabled,
                onSelected = { enabled ->
                    onFocusedCardZoomEnabledChange(enabled)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.RememberLastLibrary ->
            TvBooleanDialog(
                title = stringResource(R.string.tv_settings_remember_library_view),
                description = stringResource(R.string.tv_settings_remember_library_description),
                value = state.rememberLastLibraryView,
                onSelected = { enabled ->
                    onRememberLastLibraryViewChange(enabled)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.LibraryGridHero ->
            TvBooleanDialog(
                title = stringResource(R.string.tv_settings_library_grid_hero),
                description = stringResource(R.string.tv_settings_library_grid_hero_description),
                value = showLibraryGridHero,
                onSelected = { enabled ->
                    onShowLibraryGridHeroChange(enabled)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.AudioLanguage ->
            TvSettingsTextDialog(
                title = stringResource(R.string.tv_settings_audio_language),
                onRetrySave = retrySave,
                label = stringResource(R.string.tv_settings_audio_language),
                initialValue = state.playbackPreferences.preferredAudioLanguage.orEmpty(),
                onApply = { value, dismiss ->
                    onPreferredAudioLanguageChange(value)
                    dismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.SubtitleLanguage ->
            TvSettingsTextDialog(
                title = stringResource(R.string.tv_settings_subtitle_language),
                onRetrySave = retrySave,
                label = stringResource(R.string.tv_settings_subtitle_language),
                initialValue = state.playbackPreferences.preferredSubtitleLanguage.orEmpty(),
                onApply = { value, dismiss ->
                    onPreferredSubtitleLanguageChange(value)
                    dismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.MaxBitrate ->
            TvSettingsChoiceDialogWithRetry(
                title = stringResource(R.string.tv_settings_max_bitrate),
                onRetrySave = retrySave,
                description = stringResource(R.string.tv_settings_max_bitrate_description),
                selected = state.playbackPreferences.effectiveDefaultQualityPolicy(),
                options =
                    playbackQualityChoices(state.playbackPreferences.effectiveDefaultQualityPolicy()).map { option ->
                        TvSettingsDialogOption(
                            value = option.toPlaybackQualityPolicy(),
                            label = settingsQualityLabel(option),
                        )
                    },
                onSelected = { policy ->
                    onDefaultQualityPolicySelected(policy)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.VlcTranscodeLimit ->
            TvSettingsChoiceDialogWithRetry(
                title = stringResource(R.string.tv_settings_vlc_transcode_limit),
                onRetrySave = retrySave,
                description = stringResource(R.string.tv_settings_vlc_transcode_limit_description),
                selected = state.playbackPreferences.vlcTranscodeMaxBitrateBps,
                options =
                    vlcTranscodeBudgetOptions.map { bitrate ->
                        TvSettingsDialogOption(
                            value = bitrate,
                            label = vlcBudgetLabel(bitrate),
                        )
                    },
                onSelected = { bitrate ->
                    onVlcTranscodeMaxBitrateSelected(bitrate)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.PlayerBackend ->
            TvSettingsChoiceDialogWithRetry(
                title = stringResource(R.string.tv_settings_player_backend),
                onRetrySave = retrySave,
                description = stringResource(R.string.tv_settings_player_backend_description),
                selected = state.selectedPlayerBackend,
                options =
                    run {
                        val unavailable = stringResource(R.string.tv_settings_player_backend_unavailable)
                        state.playerBackendChoices.map { choice ->
                            TvSettingsDialogOption(
                                value = choice.backend,
                                label = tvPlayerBackendLabel(choice.backend),
                                enabled = choice.available,
                                unavailableReason = unavailable.takeIf { !choice.available },
                            )
                        }
                    },
                onSelected = { backend ->
                    onDefaultPlayerBackendSelected(backend)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.MpvVideoOutput -> {
            if (state.playerBackendChoices.none { it.backend == PlayerBackend.Mpv && it.available }) {
                TvSettingsDetailDialog(
                    title = stringResource(R.string.tv_settings_mpv_video_output),
                    detail = stringResource(R.string.tv_settings_player_backend_unavailable),
                    onDismiss = onDismiss,
                )
            } else {
                TvSettingsChoiceDialog(
                    title = stringResource(R.string.tv_settings_mpv_video_output),
                    description = stringResource(R.string.tv_settings_mpv_output_description),
                    selected = state.playerDeviceSettings.androidTvMpvVideoOutput,
                    options =
                        AndroidTvMpvVideoOutput.entries.map { output ->
                            TvSettingsDialogOption(
                                value = output,
                                label = tvMpvVideoOutputLabel(output),
                                description =
                                    stringResource(
                                        when (output) {
                                            AndroidTvMpvVideoOutput.Gpu -> R.string.tv_settings_mpv_output_gpu_description
                                            AndroidTvMpvVideoOutput.DirectMediaCodec -> R.string.tv_settings_mpv_output_direct_description
                                        },
                                    ),
                            )
                        },
                    onSelected = { output ->
                        onMpvVideoOutputSelected(output)
                        onDismiss()
                    },
                    onDismiss = onDismiss,
                )
            }
        }
        TvSettingsTileAction.AutoPlayNext ->
            TvBooleanDialog(
                title = stringResource(R.string.tv_settings_autoplay_next),
                onRetrySave = retrySave,
                description = stringResource(R.string.tv_settings_autoplay_next_description),
                value = state.playbackPreferences.autoPlayNext,
                onSelected = { enabled ->
                    onAutoPlayNextChange(enabled)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.AutoPlayNextDelay ->
            TvSettingsChoiceDialogWithRetry(
                title = stringResource(R.string.tv_settings_autoplay_delay),
                onRetrySave = retrySave,
                description = stringResource(R.string.tv_settings_autoplay_delay_description),
                selected = state.playbackPreferences.autoPlayNextDelaySeconds,
                options =
                    autoplayDelayOptions.map { delaySeconds ->
                        TvSettingsDialogOption(delaySeconds, tvAutoplayDelayLabel(delaySeconds))
                    },
                onSelected = { delaySeconds ->
                    onAutoPlayNextDelaySelected(delaySeconds)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.StillWatching ->
            TvBooleanDialog(
                title = stringResource(R.string.tv_settings_still_watching),
                onRetrySave = retrySave,
                description = stringResource(R.string.tv_settings_still_watching_description),
                value = state.playbackPreferences.stillWatchingPrompt,
                onSelected = { enabled ->
                    onStillWatchingPromptChange(enabled)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.PlaybackWarnings ->
            TvBooleanDialog(
                title = stringResource(R.string.tv_settings_playback_warnings),
                onRetrySave = retrySave,
                description = stringResource(R.string.tv_settings_playback_warnings_description),
                value = state.playbackPreferences.playbackWarningsEnabled,
                onSelected = { enabled ->
                    onPlaybackWarningsEnabledChange(enabled)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.AudioOutput -> TvAudioOutputDialog(state, onPlayerAudioModeSelected, onDismiss)
        TvSettingsTileAction.SegmentPolicy ->
            TvSegmentPolicyDialog(tile.segmentType(), state, onSegmentSkipPolicySelected, onDismiss, retrySave)
        TvSettingsTileAction.HdrHandling -> TvHdrDialog(state, onPlayerHdrModeSelected, onDismiss)
        TvSettingsTileAction.MatchRefreshRate ->
            TvBooleanDialog(
                title = stringResource(R.string.tv_settings_match_display_refresh_rate),
                description = stringResource(R.string.tv_settings_refresh_rate_description),
                value = state.playerDeviceSettings.matchDisplayRefreshRate,
                onSelected = { enabled ->
                    onMatchDisplayRefreshRateChange(enabled)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.RefreshCapabilities ->
            TvRefreshCapabilitiesDialog(
                available = state.playerDevicePolicy != null,
                refreshing = state.isRefreshingPlayerDevicePolicy,
                completion = state.playerDevicePolicyRefreshCompletion,
                hasError = state.playerDevicePolicyError,
                onRefresh = onRefreshPlayerDevicePolicy,
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.OpenSubtitlesKey ->
            if (!state.isOpenSubtitlesApiKeyLoaded) {
                TvOpenSubtitlesKeyStatusDialog(
                    loading = state.isLoadingOpenSubtitlesApiKey,
                    loadError = state.openSubtitlesApiKeyLoadError,
                    onRetry = onRetryOpenSubtitlesApiKeyLoad,
                    onDismiss = onDismiss,
                )
            } else {
                TvSettingsTextDialog(
                    title = stringResource(R.string.tv_settings_opensubtitles_api_key),
                    label = stringResource(R.string.tv_settings_opensubtitles_api_key),
                    initialValue = state.openSubtitlesApiKey,
                    concealed = true,
                    onApply = { value, dismiss -> onOpenSubtitlesApiKeyChange(value, dismiss) },
                    onDismiss = onDismiss,
                )
            }
        TvSettingsTileAction.ClearSubtitles ->
            TvClearSubtitlesDialog(
                isClearing = state.isClearingLocalSubtitles,
                completion = state.localSubtitlesClearCompletion,
                hasError = state.localSubtitlesClearError,
                onClear = onClearLocalSubtitles,
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.CollectLogs ->
            TvBooleanDialog(
                title = stringResource(R.string.tv_settings_collect_logs),
                description = stringResource(R.string.tv_settings_collect_logs_guidance),
                value = state.collectLogs,
                onSelected = { enabled ->
                    onCollectLogsChange(enabled)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.SendClientLogs ->
            TvClientLogsDialog(
                bufferSize = state.logBufferSize,
                isSending = state.isSendingClientLogs,
                feedback = logFeedback,
                onSend = onSendClientLogs,
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.VerboseLogcat ->
            TvBooleanDialog(
                title = stringResource(R.string.tv_settings_verbose_logcat),
                description = stringResource(R.string.tv_settings_verbose_logcat_description),
                value = state.verboseLogcatEnabled,
                onSelected = { enabled ->
                    onVerboseLogcatChange(enabled)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.PlaybackInfoAtStart ->
            TvBooleanDialog(
                title = stringResource(R.string.tv_settings_playback_info_at_start),
                description = stringResource(R.string.tv_settings_playback_info_at_start_description),
                value = state.playbackInfoAtStartEnabled,
                onSelected = { enabled ->
                    onPlaybackInfoAtStartChange(enabled)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.PlayerClock ->
            TvBooleanDialog(
                title = stringResource(R.string.tv_settings_player_clock),
                description = stringResource(R.string.tv_settings_player_clock_description),
                value = state.playerClockEnabled,
                onSelected = { enabled ->
                    onPlayerClockChange(enabled)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.SavePlaybackTimeline ->
            TvPlaybackTimelineDialog(
                delivery = PlaybackTimelineDelivery.Save,
                activity = state.playbackTimelineActivity,
                collectLogs = state.collectLogs,
                feedback = timelineSaveFeedback,
                onAction = onSavePlaybackTimeline,
                onDismiss = onDismiss,
            )
        TvSettingsTileAction.SendPlaybackTimeline ->
            TvPlaybackTimelineDialog(
                delivery = PlaybackTimelineDelivery.Send,
                activity = state.playbackTimelineActivity,
                collectLogs = state.collectLogs,
                feedback = timelineSendFeedback,
                onAction = onSendPlaybackTimeline,
                onDismiss = onDismiss,
            )
    }
}

@Composable
private fun TvPlaybackTimelineDialog(
    delivery: PlaybackTimelineDelivery,
    activity: PlaybackTimelineActivity?,
    collectLogs: Boolean,
    feedback: PlaybackTimelineFeedback?,
    onAction: () -> Unit,
    onDismiss: () -> Unit,
) {
    val actionRequester = remember { FocusRequester() }
    val busy = activity != null
    val title =
        stringResource(
            when (delivery) {
                PlaybackTimelineDelivery.Save -> R.string.tv_settings_save_timeline
                PlaybackTimelineDelivery.Send -> R.string.tv_settings_send_timeline
            },
        )
    // Focus the initiating action on entry and again when the native picker or upload returns.
    LaunchedEffect(actionRequester, busy) {
        requestTvFocusWithRetry { actionRequester.requestFocusSafely() }
    }
    TvSettingsDialogFrame(title = title, onDismiss = onDismiss) {
        TvText(
            text = stringResource(R.string.tv_settings_timeline_guidance),
            color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
        )
        TvText(
            text =
                stringResource(
                    when (delivery) {
                        PlaybackTimelineDelivery.Save -> R.string.tv_settings_save_timeline_guidance
                        PlaybackTimelineDelivery.Send -> R.string.tv_settings_send_timeline_guidance
                    },
                ),
            color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
        )
        if (!collectLogs) {
            TvText(
                text = stringResource(R.string.tv_settings_timeline_requires_collection),
                color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.error,
                maxLines = 2,
            )
        }
        if (busy) TvSpinner(size = TvDimens.spinnerSize)
        feedback?.let { result ->
            TvText(
                text = tvPlaybackTimelineFeedback(result),
                color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
                maxLines = 5,
            )
        }
        TvSettingsDialogAction(
            text = tvPlaybackTimelineProgress(activity, delivery) ?: title,
            focusRequester = actionRequester,
            onClick = onAction,
            // The prepare and send actions re-check collection; this mirrors the switch and blocks re-entry.
            enabled = collectLogs && !busy,
        )
    }
}

@Composable
private fun tvPlaybackTimelineTileValue(
    state: SettingsUiState,
    delivery: PlaybackTimelineDelivery,
): String =
    tvPlaybackTimelineProgress(state.playbackTimelineActivity, delivery)
        ?: if (!state.collectLogs) {
            stringResource(R.string.tv_settings_timeline_collection_off)
        } else {
            stringResource(
                R.string.tv_settings_log_buffer,
                state.logBufferSize.entryCount,
                state.logBufferSize.byteCount / 1_024,
            )
        }

@Composable
private fun tvPlaybackTimelineProgress(
    activity: PlaybackTimelineActivity?,
    delivery: PlaybackTimelineDelivery,
): String? =
    when (activity) {
        PlaybackTimelineActivity.Preparing -> stringResource(R.string.tv_settings_timeline_preparing)
        PlaybackTimelineActivity.Saving ->
            stringResource(R.string.tv_settings_timeline_saving).takeIf { delivery == PlaybackTimelineDelivery.Save }
        PlaybackTimelineActivity.Sending ->
            stringResource(R.string.tv_settings_timeline_sending).takeIf { delivery == PlaybackTimelineDelivery.Send }
        null -> null
    }

@Composable
private fun tvPlaybackTimelineFeedback(feedback: PlaybackTimelineFeedback): String =
    when (feedback) {
        PlaybackTimelineFeedback.CollectionDisabled -> stringResource(R.string.tv_settings_timeline_collection_disabled)
        PlaybackTimelineFeedback.NoTimedEvents -> stringResource(R.string.tv_settings_timeline_no_events)
        PlaybackTimelineFeedback.PrepareFailed -> stringResource(R.string.tv_settings_timeline_prepare_failed)
        PlaybackTimelineFeedback.Saved -> stringResource(R.string.tv_settings_timeline_saved)
        PlaybackTimelineFeedback.SaveCancelled -> stringResource(R.string.tv_settings_timeline_save_cancelled)
        PlaybackTimelineFeedback.SaveUnavailable -> stringResource(R.string.tv_settings_timeline_save_unavailable)
        PlaybackTimelineFeedback.Interrupted -> stringResource(R.string.tv_settings_timeline_interrupted)
        PlaybackTimelineFeedback.Expired -> stringResource(R.string.tv_settings_timeline_expired)
        PlaybackTimelineFeedback.SaveFailed -> stringResource(R.string.tv_settings_timeline_save_failed)
        is PlaybackTimelineFeedback.Sent -> stringResource(R.string.tv_settings_timeline_sent, feedback.filename)
        PlaybackTimelineFeedback.UploadDisallowed -> stringResource(R.string.tv_settings_log_upload_disallowed)
        PlaybackTimelineFeedback.SendFailed -> stringResource(R.string.tv_settings_timeline_send_failed)
    }

@Composable
private fun TvClientLogsDialog(
    bufferSize: LogBufferSize,
    isSending: Boolean,
    feedback: SendClientLogsResult?,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sendRequester = remember { FocusRequester() }
    LaunchedEffect(sendRequester) {
        requestTvFocusWithRetry { sendRequester.requestFocusSafely() }
    }
    TvSettingsDialogFrame(title = stringResource(R.string.tv_settings_send_logs), onDismiss = onDismiss) {
        TvText(
            text = stringResource(R.string.tv_settings_device_capabilities_guidance),
            color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
        )
        TvText(
            text =
                stringResource(
                    R.string.tv_settings_log_buffer,
                    bufferSize.entryCount,
                    bufferSize.byteCount / 1_024,
                ),
            color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
            maxLines = 1,
        )
        feedback?.let { result ->
            TvText(
                text =
                    when (result) {
                        is SendClientLogsResult.Success -> stringResource(R.string.tv_settings_log_uploaded, result.filename)
                        SendClientLogsResult.UploadDisallowed -> stringResource(R.string.tv_settings_log_upload_disallowed)
                        SendClientLogsResult.Failure -> stringResource(R.string.tv_settings_log_upload_failure)
                    },
                color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
                maxLines = 5,
            )
        }
        TvSettingsDialogAction(
            text = stringResource(if (isSending) R.string.tv_settings_log_sending else R.string.tv_settings_send_logs),
            focusRequester = sendRequester,
            onClick = onSend,
            enabled = tvClientLogsSendEnabled(isSending),
        )
    }
}

internal fun tvClientLogsSendEnabled(isSending: Boolean): Boolean = !isSending

@Composable
private fun TvPlaybackPreferencesStatusDialog(
    loading: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val primaryRequester = remember { FocusRequester() }
    val dismissFocusRequester = remember { FocusRequester() }
    LaunchedEffect(primaryRequester, dismissFocusRequester, loading) {
        requestTvFocusWithRetry {
            if (loading) {
                dismissFocusRequester.requestFocusSafely()
            } else {
                primaryRequester.requestFocusSafely()
            }
        }
    }
    TvSettingsDialogFrame(
        title = stringResource(R.string.tv_settings_playback),
        onDismiss = onDismiss,
        dismissFocusRequester = dismissFocusRequester.takeIf { loading },
    ) {
        TvText(
            text =
                stringResource(
                    if (loading) {
                        R.string.tv_loading
                    } else {
                        R.string.tv_settings_playback_error
                    },
                ),
            color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
            maxLines = 3,
        )
        if (loading) {
            TvSpinner(size = TvDimens.spinnerSize)
        } else {
            TvSettingsDialogAction(
                text = stringResource(R.string.tv_retry),
                focusRequester = primaryRequester,
                onClick = onRetry,
            )
        }
    }
}

@Composable
private fun TvOpenSubtitlesKeyStatusDialog(
    loading: Boolean,
    loadError: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val primaryRequester = remember { FocusRequester() }
    val dismissFocusRequester = remember { FocusRequester() }
    LaunchedEffect(primaryRequester, dismissFocusRequester, loading, loadError) {
        requestTvFocusWithRetry {
            if (loadError) {
                primaryRequester.requestFocusSafely()
            } else {
                dismissFocusRequester.requestFocusSafely()
            }
        }
    }
    TvSettingsDialogFrame(
        title = stringResource(R.string.tv_settings_opensubtitles_api_key),
        onDismiss = onDismiss,
        dismissFocusRequester = dismissFocusRequester.takeUnless { loadError },
    ) {
        TvText(
            text =
                stringResource(
                    if (loadError) {
                        R.string.tv_settings_opensubtitles_key_load_error
                    } else {
                        R.string.tv_settings_opensubtitles_key_loading
                    },
                ),
            color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
            maxLines = 3,
        )
        if (loading) {
            TvSpinner(size = TvDimens.spinnerSize)
        } else if (loadError) {
            TvSettingsDialogAction(
                text = stringResource(R.string.tv_retry),
                focusRequester = primaryRequester,
                onClick = onRetry,
            )
        }
    }
}

private fun TvSettingsTileId.segmentType(): MediaSegmentType =
    when (this) {
        TvSettingsTileId.Intros -> MediaSegmentType.Intro
        TvSettingsTileId.Credits -> MediaSegmentType.Outro
        TvSettingsTileId.Recaps -> MediaSegmentType.Recap
        TvSettingsTileId.Previews -> MediaSegmentType.Preview
        TvSettingsTileId.Commercials -> MediaSegmentType.Commercial
        else -> MediaSegmentType.Unknown
    }

@Composable
private fun <T> TvSettingsChoiceDialogWithRetry(
    title: String,
    description: String,
    selected: T,
    options: List<TvSettingsDialogOption<T>>,
    onSelected: (T) -> Unit,
    onDismiss: () -> Unit,
    onRetrySave: (() -> Unit)?,
) {
    if (onRetrySave == null) {
        TvSettingsChoiceDialog(title, selected, options, onSelected, onDismiss, description)
        return
    }

    // Reuse Current in the fixed-height picker. A custom value or unavailable backend may lack an enabled row.
    val current = options.indexOfFirst { it.value == selected }
    val retryIndex = if (options.getOrNull(current)?.enabled == true) current else options.size
    val choices =
        options.mapIndexed { index, option ->
            TvSettingsDialogOption(
                value = index,
                label =
                    if (index == retryIndex) {
                        stringResource(R.string.tv_settings_playback_retry_value, option.label)
                    } else {
                        option.label
                    },
                enabled = option.enabled,
                unavailableReason = option.unavailableReason,
            )
        }
    TvSettingsChoiceDialog(
        title = title,
        description = description,
        selected = current,
        options =
            if (retryIndex == options.size) {
                listOf(TvSettingsDialogOption(retryIndex, stringResource(R.string.tv_settings_playback_retry_save))) + choices
            } else {
                choices
            },
        onSelected = { index ->
            if (index == retryIndex) {
                onRetrySave()
                onDismiss()
            } else {
                onSelected(options[index].value)
            }
        },
        onDismiss = onDismiss,
    )
}

@Composable
private fun TvBooleanDialog(
    title: String,
    description: String,
    value: Boolean,
    onSelected: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onRetrySave: (() -> Unit)? = null,
) = TvSettingsChoiceDialogWithRetry(
    title = title,
    description = description,
    onRetrySave = onRetrySave,
    selected = value,
    options =
        listOf(
            TvSettingsDialogOption(true, tvSettingsToggleValue(true)),
            TvSettingsDialogOption(false, tvSettingsToggleValue(false)),
        ),
    onSelected = onSelected,
    onDismiss = onDismiss,
)

@Composable
private fun TvSegmentPolicyDialog(
    type: MediaSegmentType,
    state: SettingsUiState,
    onSelected: (MediaSegmentType, SegmentSkipPolicy) -> Unit,
    onDismiss: () -> Unit,
    onRetrySave: (() -> Unit)?,
) = TvSettingsChoiceDialogWithRetry(
    title = segmentTypeLabel(type),
    description = stringResource(R.string.tv_settings_segment_policy_description),
    onRetrySave = onRetrySave,
    selected = state.playbackPreferences.policyFor(type),
    options = SegmentSkipPolicy.entries.map { TvSettingsDialogOption(it, segmentSkipPolicyLabel(it)) },
    onSelected = { policy ->
        onSelected(type, policy)
        onDismiss()
    },
    onDismiss = onDismiss,
)

@Composable
private fun TvAudioOutputDialog(
    state: SettingsUiState,
    onSelected: (PlayerAudioMode) -> Unit,
    onDismiss: () -> Unit,
) = TvSettingsChoiceDialog(
    title = stringResource(R.string.tv_settings_audio_output),
    description = stringResource(R.string.tv_settings_audio_output_description),
    selected = state.playerDeviceSettings.audioMode,
    options =
        PlayerAudioMode.entries.map { mode ->
            TvSettingsDialogOption(
                value = mode,
                label = tvPlayerAudioModeLabel(mode),
                enabled = tvPlayerAudioModeAvailable(mode, state.playerDevicePolicy?.capabilities),
                unavailableReason =
                    stringResource(R.string.tv_settings_audio_passthrough_unsupported).takeIf {
                        mode ==
                            PlayerAudioMode.PassthroughWhenSupported
                    },
            )
        },
    onSelected = { mode ->
        onSelected(mode)
        onDismiss()
    },
    onDismiss = onDismiss,
)

@Composable
private fun TvHdrDialog(
    state: SettingsUiState,
    onSelected: (PlayerHdrMode) -> Unit,
    onDismiss: () -> Unit,
) = TvSettingsChoiceDialog(
    title = stringResource(R.string.tv_settings_hdr_output),
    description = stringResource(R.string.tv_settings_hdr_description),
    selected = state.playerDeviceSettings.hdrMode,
    options =
        PlayerHdrMode.entries.map { mode ->
            TvSettingsDialogOption(
                value = mode,
                label = tvPlayerHdrModeLabel(mode),
                enabled = tvPlayerHdrModeAvailable(mode, state.playerDevicePolicy?.capabilities),
                unavailableReason = stringResource(R.string.tv_settings_hdr_unsupported).takeIf { mode == PlayerHdrMode.Auto },
            )
        },
    onSelected = { mode ->
        onSelected(mode)
        onDismiss()
    },
    onDismiss = onDismiss,
)

@Composable
private fun TvSettingsTextDialog(
    title: String,
    label: String,
    initialValue: String,
    onApply: (String, () -> Unit) -> Unit,
    onDismiss: () -> Unit,
    concealed: Boolean = false,
    onRetrySave: (() -> Unit)? = null,
) {
    var value by rememberSaveable(title) { mutableStateOf(initialValue) }
    var editing by remember { mutableStateOf(false) }
    var exitEditingRequests by remember { mutableIntStateOf(0) }
    val fieldRequester = remember { FocusRequester() }
    val applyRequester = remember { FocusRequester() }
    val visualTransformation =
        if (concealed) {
            PasswordVisualTransformation()
        } else {
            androidx.compose.ui.text.input.VisualTransformation.None
        }
    LaunchedEffect(fieldRequester) { requestTvFocusWithRetry { fieldRequester.requestFocusSafely() } }
    TvSettingsDialogFrame(
        title = title,
        onDismiss = {
            if (editing) {
                exitEditingRequests++
            } else {
                onDismiss()
            }
        },
    ) {
        TvInputField(
            value = value,
            onValueChange = { value = it },
            label = label,
            modifier = Modifier.focusRequester(fieldRequester),
            visualTransformation = visualTransformation,
            onEditingChange = { editing = it },
            exitEditingRequests = exitEditingRequests,
        )
        val retrySave = onRetrySave?.takeIf { value == initialValue }
        TvSettingsDialogAction(
            text =
                stringResource(
                    if (retrySave != null) R.string.tv_settings_playback_retry_save else R.string.tv_settings_dialog_apply,
                ),
            focusRequester = applyRequester,
            labelAlignment = TextAlign.Center,
            onClick = {
                if (retrySave != null) {
                    retrySave()
                    onDismiss()
                } else {
                    onApply(value, onDismiss)
                }
            },
        )
    }
}

@Composable
private fun TvLogoutRemovalDialog(
    preview: DownloadRemovalPreview,
    dismissalRequested: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val summary = remember(preview) { tvLogoutRemovalSummary(preview) }
    val confirmRequester = remember { FocusRequester() }
    val message =
        pluralStringResource(
            id = R.plurals.tv_settings_logout_download_removal_message,
            count = summary.recordCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            summary.recordCount,
            tvLogoutRemovalBytes(summary.displayedBytes),
        )
    LaunchedEffect(confirmRequester) { requestTvFocusWithRetry { confirmRequester.requestFocusSafely() } }
    TvSettingsDialogFrame(
        title = stringResource(R.string.tv_settings_logout_download_removal_title),
        onDismiss = onDismiss,
    ) {
        TvText(
            text = message,
            color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
            maxLines = 4,
        )
        if (dismissalRequested) TvSpinner(size = TvDimens.spinnerSize)
        TvSettingsDialogAction(
            text = stringResource(R.string.tv_settings_logout_download_removal_confirm),
            focusRequester = confirmRequester,
            enabled = !dismissalRequested,
            destructive = true,
            onClick = onConfirm,
        )
    }
}

@Composable
private fun tvLogoutRemovalBytes(bytes: Long): String =
    when {
        bytes >= DOWNLOAD_BYTES_PER_GB ->
            stringResource(R.string.tv_downloads_bytes_gb, bytes.toDouble() / DOWNLOAD_BYTES_PER_GB)
        bytes >= TV_LOGOUT_BYTES_PER_MB ->
            stringResource(R.string.tv_downloads_bytes_mb, bytes.toDouble() / TV_LOGOUT_BYTES_PER_MB)
        bytes >= TV_LOGOUT_BYTES_PER_KB ->
            stringResource(R.string.tv_downloads_bytes_kb, bytes.toDouble() / TV_LOGOUT_BYTES_PER_KB)
        else -> stringResource(R.string.tv_downloads_bytes_b, bytes)
    }

@Composable
private fun TvLogoutDialog(
    isLoggingOut: Boolean,
    logoutFailed: Boolean,
    onLogout: () -> Unit,
    onDismiss: () -> Unit,
) {
    val confirmRequester = remember { FocusRequester() }
    LaunchedEffect(confirmRequester) { requestTvFocusWithRetry { confirmRequester.requestFocusSafely() } }
    TvSettingsDialogFrame(title = stringResource(R.string.tv_settings_logout), onDismiss = { if (!isLoggingOut) onDismiss() }) {
        TvText(
            text = stringResource(R.string.tv_settings_logout_confirmation),
            color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
            maxLines = 3,
        )
        if (isLoggingOut) {
            TvSpinner(size = TvDimens.spinnerSize)
        }
        if (logoutFailed) {
            TvText(
                text = stringResource(R.string.tv_settings_logout_error),
                color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.error,
                maxLines = 2,
            )
        }
        TvSettingsDialogAction(
            text = stringResource(R.string.tv_settings_dialog_confirm),
            focusRequester = confirmRequester,
            enabled = !isLoggingOut,
            destructive = true,
            onClick = onLogout,
        )
    }
}

private const val TV_LOGOUT_BYTES_PER_KB = 1_000L
private const val TV_LOGOUT_BYTES_PER_MB = TV_LOGOUT_BYTES_PER_KB * TV_LOGOUT_BYTES_PER_KB

@Composable
private fun TvClearSubtitlesDialog(
    isClearing: Boolean,
    completion: Int,
    hasError: Boolean,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val confirmRequester = remember { FocusRequester() }
    var submitted by remember { mutableStateOf(false) }
    var completionAtSubmit by remember { mutableIntStateOf(completion) }
    LaunchedEffect(confirmRequester) { requestTvFocusWithRetry { confirmRequester.requestFocusSafely() } }
    LaunchedEffect(completion, hasError) {
        if (submitted && completion != completionAtSubmit) {
            if (hasError) {
                submitted = false
            } else {
                onDismiss()
            }
        }
    }
    TvSettingsDialogFrame(
        title = stringResource(R.string.tv_settings_local_subtitles_clear),
        onDismiss = {
            if (!submitted && !isClearing) onDismiss()
        },
    ) {
        TvText(
            text = stringResource(R.string.tv_settings_clear_subtitles_confirmation),
            color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
            maxLines = 3,
        )
        if (isClearing) TvSpinner(size = TvDimens.spinnerSize)
        if (hasError) {
            TvText(
                text = stringResource(R.string.tv_settings_clear_subtitles_error),
                color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.error,
                maxLines = 2,
            )
        }
        TvSettingsDialogAction(
            text =
                stringResource(
                    if (hasError) R.string.tv_retry else R.string.tv_settings_dialog_confirm,
                ),
            focusRequester = confirmRequester,
            enabled = !submitted && !isClearing,
            destructive = true,
            onClick = {
                completionAtSubmit = completion
                submitted = true
                onClear()
            },
        )
    }
}

@Composable
private fun TvRefreshCapabilitiesDialog(
    available: Boolean,
    refreshing: Boolean,
    completion: Int,
    hasError: Boolean,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val refreshRequester = remember { FocusRequester() }
    var submitted by remember { mutableStateOf(false) }
    var completionAtSubmit by remember { mutableIntStateOf(completion) }
    LaunchedEffect(refreshRequester) { requestTvFocusWithRetry { refreshRequester.requestFocusSafely() } }
    LaunchedEffect(completion, hasError) {
        if (submitted && completion != completionAtSubmit) {
            if (hasError) {
                submitted = false
            } else {
                onDismiss()
            }
        }
    }
    TvSettingsDialogFrame(
        title = stringResource(R.string.tv_settings_refresh_capabilities),
        onDismiss = {
            if (!submitted && !refreshing) onDismiss()
        },
    ) {
        TvText(
            text =
                if (!available) {
                    stringResource(R.string.tv_settings_capabilities_unknown)
                } else {
                    stringResource(R.string.tv_settings_capabilities_available)
                },
            color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
            maxLines = 3,
        )
        if (hasError) {
            TvText(
                text = stringResource(R.string.tv_settings_refresh_capabilities_error),
                color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.error,
                maxLines = 2,
            )
        }
        if (refreshing) TvSpinner(size = TvDimens.spinnerSize)
        TvSettingsDialogAction(
            text =
                stringResource(
                    if (hasError) R.string.tv_retry else R.string.tv_settings_refresh_capabilities,
                ),
            focusRequester = refreshRequester,
            enabled = !submitted && !refreshing,
            onClick = {
                completionAtSubmit = completion
                submitted = true
                onRefresh()
            },
        )
    }
}

@Composable
private fun TvSwitchAccountDialog(
    state: AccountUiState,
    onSwitch: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val accounts = state.accounts
    val hasOtherAccount = accounts.any { account -> !account.isActive }
    val requesters = remember(accounts.map { account -> account.accountId }) { List(accounts.size) { FocusRequester() } }
    val dismissFocusRequester = remember { FocusRequester() }
    var submittedAccountId by remember { mutableStateOf<String?>(null) }
    var observedRunning by remember { mutableStateOf(false) }
    LaunchedEffect(accounts, state.switchingAccountId, state.error) {
        val submittedId = submittedAccountId
        if (submittedId != null && state.switchingAccountId == submittedId) {
            observedRunning = true
        }
        if (submittedId != null && observedRunning && state.switchingAccountId == null) {
            if (state.error == null) {
                onDismiss()
                return@LaunchedEffect
            }
            submittedAccountId = null
            observedRunning = false
        }
        val activeIndex = accounts.indexOfFirst { account -> account.isActive }.takeIf { index -> index >= 0 }
        val primaryRequester =
            if (!hasOtherAccount) {
                dismissFocusRequester
            } else {
                activeIndex?.let(requesters::get) ?: requesters.firstOrNull() ?: dismissFocusRequester
            }
        requestTvFocusWithRetry { primaryRequester.requestFocusSafely() }
    }
    TvSettingsDialogFrame(
        title = stringResource(R.string.tv_settings_switch_account),
        onDismiss = { if (submittedAccountId == null) onDismiss() },
        dismissFocusRequester = dismissFocusRequester.takeIf { !hasOtherAccount },
    ) {
        if (!hasOtherAccount) {
            TvText(
                text = stringResource(R.string.tv_settings_add_account_before_switching),
                color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.textSecondary,
            )
        } else {
            accounts.forEachIndexed { index, account ->
                TvSettingsDialogAction(
                    text = stringResource(R.string.tv_settings_account_cd, account.userName, account.serverName),
                    focusRequester = requesters[index],
                    enabled = submittedAccountId == null && !account.isActive,
                    selected = account.isActive,
                    onClick = {
                        submittedAccountId = account.accountId
                        onSwitch(account.accountId)
                    },
                )
            }
        }
        if (submittedAccountId != null) TvSpinner(size = TvDimens.spinnerSize)
        state.error?.let { error ->
            TvText(
                text = stringResource(error.messageResource()),
                color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.error,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun TvAddAccountDialog(
    session: Session,
    state: AccountUiState,
    onAdd: (String, String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var serverUrl by rememberSaveable {
        mutableStateOf(state.accounts.firstOrNull()?.serverUrl ?: session.serverUrl)
    }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var exitEditingRequests by remember { mutableIntStateOf(0) }
    val serverRequester = remember { FocusRequester() }
    val usernameRequester = remember { FocusRequester() }
    val passwordRequester = remember { FocusRequester() }
    val addRequester = remember { FocusRequester() }
    var submitted by remember { mutableStateOf(false) }
    var observedRunning by remember { mutableStateOf(false) }
    val submitAddAccount = {
        if (!submitted) {
            submitted = true
            onAdd(serverUrl, username, password)
        }
    }
    LaunchedEffect(serverRequester) { requestTvFocusWithRetry { serverRequester.requestFocusSafely() } }
    LaunchedEffect(state.isAddingAccount, state.error) {
        if (submitted && state.isAddingAccount) observedRunning = true
        if (submitted && observedRunning && !state.isAddingAccount) {
            if (state.error == null) {
                onDismiss()
            } else {
                submitted = false
                observedRunning = false
            }
        }
    }
    TvSettingsDialogFrame(
        title = stringResource(R.string.tv_settings_add_account),
        onDismiss = {
            when {
                submitted -> Unit
                editing -> exitEditingRequests++
                else -> onDismiss()
            }
        },
    ) {
        TvInputField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = stringResource(R.string.tv_settings_server_url_label),
            modifier = Modifier.focusRequester(serverRequester),
            imeAction = ImeAction.Next,
            keyboardType = KeyboardType.Uri,
            onImeAction = { usernameRequester.requestFocusSafely() },
            onEditingChange = { editing = it },
            exitEditingRequests = exitEditingRequests,
        )
        TvInputField(
            value = username,
            onValueChange = { username = it },
            label = stringResource(R.string.tv_username_label),
            modifier = Modifier.focusRequester(usernameRequester),
            imeAction = ImeAction.Next,
            onImeAction = { passwordRequester.requestFocusSafely() },
            onEditingChange = { editing = it },
            exitEditingRequests = exitEditingRequests,
        )
        TvInputField(
            value = password,
            onValueChange = { password = it },
            label = stringResource(R.string.tv_password_label),
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.focusRequester(passwordRequester),
            imeAction = ImeAction.Go,
            keyboardType = KeyboardType.Password,
            onImeAction = {
                addRequester.requestFocusSafely()
                submitAddAccount()
            },
            onEditingChange = { editing = it },
            exitEditingRequests = exitEditingRequests,
        )
        state.error?.let { error ->
            TvText(
                text = stringResource(error.messageResource()),
                color = com.jellyscope.ui.theme.LocalJellyfinPalette.current.error,
                maxLines = 2,
            )
        }
        if (state.isAddingAccount) TvSpinner(size = TvDimens.spinnerSize)
        TvSettingsDialogAction(
            text = stringResource(if (submitted) R.string.tv_settings_adding_account else R.string.tv_settings_add_account),
            focusRequester = addRequester,
            enabled = !submitted,
            onClick = submitAddAccount,
        )
    }
}

@Composable
private fun AccountUiError.messageResource(): Int =
    when (this) {
        AccountUiError.InvalidCredentials -> R.string.tv_error_invalid_credentials
        AccountUiError.NotReachable -> R.string.tv_error_not_reachable
        AccountUiError.AccountNotFound -> R.string.tv_settings_account_not_found
        AccountUiError.ServerError -> R.string.tv_error_server
        AccountUiError.RemovalFailed -> R.string.tv_settings_account_removal_error
    }

@Composable
private fun tvImageQualityLabel(quality: ImageQuality): String =
    stringResource(
        when (quality) {
            ImageQuality.Low -> R.string.tv_image_quality_low
            ImageQuality.Medium -> R.string.tv_image_quality_medium
            ImageQuality.High -> R.string.tv_image_quality_high
        },
    )

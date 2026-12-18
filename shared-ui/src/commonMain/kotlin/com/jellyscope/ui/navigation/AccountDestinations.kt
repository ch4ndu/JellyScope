// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.savedstate.read
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.isKidsPlaybackEligible
import com.jellyscope.core.domain.playback.SubtitleSelectionIntent
import com.jellyscope.ui.platform.LocalPlatformCapabilities
import com.jellyscope.ui.screen.downloads.DownloadDetailScreen
import com.jellyscope.ui.screen.downloads.DownloadUsageScope
import com.jellyscope.ui.screen.downloads.DownloadsScreen
import com.jellyscope.ui.screen.player.KidsPlaybackLaunchRequest
import com.jellyscope.ui.screen.player.PlayerLaunchOptions
import com.jellyscope.ui.screen.player.PlayerLaunchPolicy
import com.jellyscope.ui.screen.player.PlayerScreen
import com.jellyscope.ui.screen.settings.SettingsScreen
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

internal class AccountPlaybackState {
    val kids = KidsPlaybackHostState()
    val queues = PlaybackQueueHandoffStore()

    fun close() {
        kids.close()
        queues.clear()
    }
}

/** Registered only by the authenticated shell that owns the player and its queue handoffs. */
internal fun NavGraphBuilder.accountDestinations(
    navController: NavHostController,
    session: Session,
    boundaryEpoch: Long,
    onLogoutComplete: () -> Unit,
    loggedInContentInsets: WindowInsets,
    startSafeDrawingConsumed: Boolean,
    bottomBarContentPadding: Dp,
    playback: AccountPlaybackState,
) {
    composable(Routes.Downloads) { entry ->
        LoggedInScreenFrame(
            contentWindowInsets = loggedInContentInsets,
            startSafeDrawingConsumed = startSafeDrawingConsumed,
        ) {
            DownloadsScreen(
                session = session,
                onBack = { if (navController.currentBackStackEntry === entry) navController.popBackStack() },
                bottomContentPadding = bottomBarContentPadding,
                onOpenDownloadDetail = { downloadId ->
                    if (navController.currentBackStackEntry === entry) {
                        navController.navigate(Routes.downloadDetail(downloadId))
                    }
                },
            )
        }
    }
    composable(Routes.DownloadDetail) { entry ->
        val downloadId =
            entry.arguments
                ?.read { getStringOrNull(Routes.DownloadIdArgument) }
                ?.let(Routes::offlineDownloadId)
        if (downloadId == null) {
            LaunchedEffect(entry) {
                if (navController.currentBackStackEntry === entry) navController.popBackStack()
            }
        } else {
            // Detail can also open directly from a title without a Downloads list on the stack.
            val downloadsOwner =
                remember(navController, entry) {
                    try {
                        navController.getBackStackEntry(Routes.Downloads)
                    } catch (_: IllegalArgumentException) {
                        entry
                    }
                }
            LoggedInScreenFrame(
                contentWindowInsets = loggedInContentInsets,
                startSafeDrawingConsumed = startSafeDrawingConsumed,
            ) {
                DownloadDetailScreen(
                    session = session,
                    downloadId = downloadId,
                    viewModel =
                        koinViewModel(
                            viewModelStoreOwner = downloadsOwner,
                            parameters = { parametersOf(session, DownloadUsageScope.ResumedList) },
                        ),
                    onBack = { if (navController.currentBackStackEntry === entry) navController.popBackStack() },
                    bottomContentPadding = bottomBarContentPadding,
                    onPlayOffline = play@{ record, restart ->
                        if (navController.currentBackStackEntry !== entry) return@play
                        navController.navigate(
                            Routes.player(
                                itemId = record.businessKey.itemId,
                                startTicks = 0L,
                                mediaSourceId = record.businessKey.mediaSourceId,
                                offlineDownloadId = record.downloadId,
                                offlineRestartFromBeginning = restart,
                            ),
                        )
                    },
                )
            }
        }
    }
    composable(Routes.Settings) {
        LoggedInScreenFrame(contentWindowInsets = loggedInContentInsets) {
            SettingsScreen(
                session = session,
                onBack = { navController.popBackStack() },
                onLogoutComplete = onLogoutComplete,
                onOpenDownloads = { navController.navigate(Routes.Downloads) },
                modifier = Modifier,
            )
        }
    }
    composable(
        Routes.Player,
        enterTransition = drillDownEnter,
        exitTransition = drillDownExit,
        popEnterTransition = { EnterTransition.None },
        popExitTransition = drillDownPopExit,
    ) { entry ->
        val supportsKidsPlayback = LocalPlatformCapabilities.current.supportsKidsPlayback
        val launchPolicy =
            remember(entry) {
                if (session.isKidsPlaybackEligible && supportsKidsPlayback) {
                    PlayerLaunchPolicy.KidsSingleAsset
                } else {
                    PlayerLaunchPolicy.Normal
                }
            }
        val itemId =
            entry.arguments
                ?.read { getStringOrNull(Routes.ItemIdArgument) }
                .orEmpty()
        val startTicks =
            entry.arguments
                ?.read { getStringOrNull(Routes.StartTicksArgument) }
                ?.toLongOrNull()
                ?: 0L
        val mediaSourceId =
            entry.arguments
                ?.read { getStringOrNull(Routes.MediaSourceIdArgument) }
                ?.takeIf { id -> id.isNotBlank() }
        val initialAudioStreamIndex =
            entry.arguments
                ?.read { getStringOrNull(Routes.AudioStreamIndexArgument) }
                ?.toIntOrNull()
        val initialSubtitleSelection =
            entry.arguments
                ?.read { getStringOrNull(Routes.SubtitleAssetIdArgument) }
                ?.let(Routes::decodeRouteValue)
                ?.takeIf(String::isNotBlank)
                ?.let(SubtitleSelectionIntent::LocalAsset)
                ?: entry.arguments
                    ?.read { getStringOrNull(Routes.SubtitleStreamIndexArgument) }
                    ?.toIntOrNull()
                    .let(SubtitleSelectionIntent::fromWireIndex)
        val queue =
            entry.arguments
                ?.read { getStringOrNull(Routes.QueueArgument) }
                ?.takeIf { value -> value.isNotBlank() }
                ?.split(",")
                ?.map(Routes::decodeRouteValue)
                .orEmpty()
        val queueKey =
            entry.arguments
                ?.read { getStringOrNull(Routes.QueueKeyArgument) }
                ?.let(Routes::decodeRouteValue)
                ?.takeIf { value -> value.isNotBlank() }
        val offlineDownloadId =
            entry.arguments
                ?.read { getStringOrNull(Routes.OfflineDownloadIdArgument) }
                ?.let(Routes::offlineDownloadId)
        val offlineRestartFromBeginning =
            entry.arguments
                ?.read { getStringOrNull(Routes.OfflineRestartArgument) }
                ?.toBooleanStrictOrNull() == true
        val handoffQueue =
            if (launchPolicy == PlayerLaunchPolicy.KidsSingleAsset) {
                emptyList()
            } else {
                remember(entry, queueKey) { playback.queues.take(queueKey) }
            }
        val playbackQueue =
            if (launchPolicy == PlayerLaunchPolicy.KidsSingleAsset) {
                emptyList()
            } else if (queueKey != null) {
                handoffQueue.ifEmpty { listOf(itemId) }
            } else {
                queue
            }
        if (launchPolicy == PlayerLaunchPolicy.KidsSingleAsset) {
            LaunchedEffect(entry) {
                if (navController.currentBackStackEntry === entry) {
                    playback.kids.launch(
                        KidsPlaybackLaunchRequest(
                            requestId = entry.id,
                            itemId = itemId,
                            options =
                                PlayerLaunchOptions(
                                    startPositionTicks = startTicks,
                                    mediaSourceId = mediaSourceId,
                                    initialAudioStreamIndex = initialAudioStreamIndex,
                                    initialSubtitleSelection = initialSubtitleSelection,
                                    offlineDownloadId = offlineDownloadId,
                                    offlineRestartFromBeginning = offlineRestartFromBeginning,
                                    launchPolicy = launchPolicy,
                                ),
                        ),
                    )
                    navController.popBackStack()
                }
            }
        } else if (playback.kids.activeSession != null) {
            // Clear the old owner before a normal PlayerScreen can construct its controller.
            LaunchedEffect(entry) {
                if (navController.currentBackStackEntry === entry) playback.kids.close()
            }
        } else {
            PlayerScreen(
                session = session,
                boundaryEpoch = boundaryEpoch,
                itemId = itemId,
                startPositionTicks = startTicks,
                mediaSourceId = mediaSourceId,
                initialAudioStreamIndex = initialAudioStreamIndex,
                initialSubtitleSelection = initialSubtitleSelection,
                queue = playbackQueue,
                offlineDownloadId = offlineDownloadId,
                offlineRestartFromBeginning = offlineRestartFromBeginning,
                launchPolicy = launchPolicy,
                onBack = { navController.popBackStack() },
                onOpenPlaybackSettings = {
                    navController.popBackStack()
                    navController.navigate(Routes.Settings)
                },
                onOpenDownloads = {
                    if (!navController.popBackStack(Routes.Downloads, inclusive = false)) {
                        navController.popBackStack()
                        navController.navigate(Routes.Downloads) {
                            launchSingleTop = true
                        }
                    }
                },
            )
        }
    }
}

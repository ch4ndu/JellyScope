// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.demo

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.demo_done
import com.jellyscope.ui.generated.resources.demo_exit
import com.jellyscope.ui.generated.resources.demo_server_action_unavailable
import com.jellyscope.ui.image.ProvideDemoPresentation
import org.jetbrains.compose.resources.stringResource

/** Installs the visit's screen bindings around the platform's own navigation. */
@Composable
fun DemoPresentationHost(
    visit: DemoSession,
    onOpenEpisode: (String) -> Unit,
    dpad: Boolean = false,
    onExitDemo: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    var showUnavailable by remember(visit) { mutableStateOf(false) }
    ProvideDemoPresentation(
        visit = visit,
        onOpenEpisode = onOpenEpisode,
        onUnavailable = { showUnavailable = true },
        content = content,
    )
    if (showUnavailable) {
        val dismiss = { showUnavailable = false }
        AlertDialog(
            onDismissRequest = dismiss,
            text = { Text(stringResource(Res.string.demo_server_action_unavailable)) },
            confirmButton = {
                TextButton(onClick = dismiss, modifier = Modifier.demoInitialFocus(dpad)) {
                    Text(stringResource(Res.string.demo_done))
                }
            },
            dismissButton =
                if (onExitDemo != null) {
                    {
                        TextButton(onClick = onExitDemo, modifier = Modifier.demoFocusBorder()) {
                            Text(stringResource(Res.string.demo_exit))
                        }
                    }
                } else {
                    null
                },
        )
    }
}

// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.image

import io.ktor.client.HttpClient

internal actual fun createDemoArtworkTransport(): DemoArtworkTransport {
    val client = HttpClient { identifyDemoArtworkRequests() }
    return DemoArtworkTransport(client)
}

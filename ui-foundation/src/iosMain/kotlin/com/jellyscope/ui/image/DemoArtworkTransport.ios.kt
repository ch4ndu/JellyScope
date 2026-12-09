// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.image

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.engine.darwin.KtorNSURLSessionDelegate
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration

@OptIn(ExperimentalForeignApi::class)
internal actual fun createDemoArtworkTransport(): DemoArtworkTransport {
    val configuration =
        NSURLSessionConfiguration.ephemeralSessionConfiguration().apply {
            setURLCache(null)
            setURLCredentialStorage(null)
            setHTTPCookieStorage(null)
            setHTTPShouldSetCookies(false)
            setRequestCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
        }
    val delegate = KtorNSURLSessionDelegate()
    val session = NSURLSession.sessionWithConfiguration(configuration, delegate, delegateQueue = null)
    val client =
        HttpClient(Darwin) {
            identifyDemoArtworkRequests()
            engine { usePreconfiguredSession(session, delegate) }
        }
    return DemoArtworkTransport(client) { session.invalidateAndCancel() }
}

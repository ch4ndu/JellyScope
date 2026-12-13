// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaybackTrackDiagnosticsTest {
    @Test
    fun eachTrackEmitsOnlyWhenItsSafeStateOrCorrelationChanges() {
        val tracker = PlaybackTrackDiagnostics()

        fun audio(
            session: Long,
            prepare: Long?,
        ) = tracker.audioIfChanged(session, prepare, 1, 1, AudioActivationState.None)

        fun subtitle(
            session: Long,
            prepare: Long?,
            confirmed: Int? = 3,
        ): PlaybackTrackDiagnosticSnapshot? =
            tracker.subtitleIfChanged(
                sessionSequence = session,
                prepareSequence = prepare,
                subtitleRequested = true,
                requestedStreamIndex = 2,
                confirmedStreamIndex = confirmed,
                activation = SubtitleActivationState.None,
                renderMode = SubtitleRenderMode.ServerBurnedIn,
                renderStatus = SubtitleRenderStatus.Active,
                styleable = false,
            )

        val firstAudio = assertNotNull(audio(1, null))
        val mismatch = assertNotNull(subtitle(1, null))
        assertFalse(mismatch.matchesRequest)
        assertNull(audio(1, null))
        assertNull(subtitle(1, null))
        assertNull(subtitle(1, null, confirmed = 4))

        assertEquals(firstAudio.copy(prepareSequence = 1), audio(1, 1))
        assertEquals(mismatch.copy(prepareSequence = 1), subtitle(1, 1))
        assertEquals(firstAudio.copy(sessionSequence = 2, prepareSequence = 1), audio(2, 1))
        assertEquals(mismatch.copy(sessionSequence = 2, prepareSequence = 1), subtitle(2, 1))

        val fallback = assertNotNull(subtitle(2, 1, confirmed = null))
        assertEquals(PlaybackDiagnosticTrackState.Selected, fallback.confirmedState)
        assertTrue(fallback.matchesRequest)
        assertNull(audio(2, 1))

        val off =
            tracker.subtitleIfChanged(
                sessionSequence = 2,
                prepareSequence = 1,
                subtitleRequested = false,
                requestedStreamIndex = null,
                confirmedStreamIndex = null,
                activation = SubtitleActivationState.None,
                renderMode = SubtitleRenderMode.None,
                renderStatus = SubtitleRenderStatus.Off,
                styleable = false,
            )
        assertNotNull(off)
        assertEquals(PlaybackDiagnosticTrackState.Off, off.requestedState)
        assertEquals(PlaybackDiagnosticTrackState.Off, off.confirmedState)
        assertTrue(off.matchesRequest)
    }
}

package com.nuvio.tv.ui.screens.livetv

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveAttemptsTest {
    @Test
    fun `an unknown format is tried as is and then as HLS`() {
        assertEquals(
            listOf(
                LiveAttempt(0, MimeTypes.APPLICATION_MPD),
                LiveAttempt(1, null),
                LiveAttempt(1, MimeTypes.APPLICATION_M3U8)
            ),
            liveAttempts(listOf(MimeTypes.APPLICATION_MPD, null))
        )
    }

    @Test
    fun `no streams means nothing to try`() = assertEquals(emptyList<LiveAttempt>(), liveAttempts(emptyList()))
}

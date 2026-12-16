package com.aqlam.reader

import org.junit.Assert.*
import org.junit.Test

class DownloadNotificationTest {
    @Test fun usesUnknownProgressAndClampsByteUpdates() {
        assertNull(downloadNotificationPercent(120, -1))
        assertNull(downloadNotificationPercent(0, 0))
        assertEquals(0, downloadNotificationPercent(-50, 100))
        assertEquals(25, downloadNotificationPercent(50, 200))
        assertEquals(100, downloadNotificationPercent(Long.MAX_VALUE, 250))
    }

    @Test fun acceptsOnlyKnownActionsAndCanonicalPositiveTaskIds() {
        assertEquals(DOWNLOAD_ACTION_PAUSE to 7L, downloadNotificationAction(DOWNLOAD_ACTION_PAUSE, "7"))
        assertEquals(DOWNLOAD_ACTION_CANCEL to Long.MAX_VALUE, downloadNotificationAction(DOWNLOAD_ACTION_CANCEL, Long.MAX_VALUE.toString()))
        for (id in listOf(null, "", "-3", "0", "+7", "007", "../7", "9223372036854775808")) {
            assertNull(downloadNotificationAction(DOWNLOAD_ACTION_PAUSE, id))
        }
        assertNull(downloadNotificationAction("unrelated", "7"))
    }
}

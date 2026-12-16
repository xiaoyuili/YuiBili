package com.yuilittle.bili

import org.junit.Assert.*
import org.junit.Test

class PlaybackSpeedsTest {
    @Test fun supportedRates() {
        for (s in listOf("0.1", ".25", "0.75", "1", "1.25", "1,75", "7.99", "8.00")) assertNull(s, PlaybackSpeeds.error(s))
    }
    @Test fun zeroMessage() {
        for (s in listOf("0", "0.0", "0.00")) assertEquals("倍数不能为 0", PlaybackSpeeds.error(s))
    }
    @Test fun rejectsInvalidRates() {
        for (s in listOf("", ".", "-1", "0.09", "8.01", "1.234", "NaN", "1e0")) assertNotNull(s, PlaybackSpeeds.error(s))
    }
}

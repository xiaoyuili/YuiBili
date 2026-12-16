package com.yuilittle.bili

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRecoveryPolicyTest {
    @Test fun retriesAreBoundedUntilPlaybackHasBeenStable() {
        val policy = PlaybackRecoveryPolicy(stablePlaybackMs = 15_000L, windowMs = 120_000L, maximumRetries = 3)
        assertTrue(policy.allowRetry(0L))
        assertTrue(policy.allowRetry(20_000L))
        assertTrue(policy.allowRetry(40_000L))
        assertFalse(policy.allowRetry(60_000L))
        policy.onPlaying(61_000L)
        policy.onPlaying(76_000L)
        assertTrue(policy.allowRetry(77_000L))
    }

    @Test fun pausesAndBriefReadyTransitionsDoNotRestoreRetries() {
        val policy = PlaybackRecoveryPolicy(maximumRetries = 1)
        assertTrue(policy.allowRetry(0))
        assertFalse(policy.onPlaying(1))
        policy.onBuffering()
        assertFalse(policy.onPlaying(30_000))
        assertFalse(policy.allowRetry(30_100))
        assertTrue(policy.onPlaying(45_000))
        assertTrue(policy.allowRetry(45_001))
        policy.reset()
        assertTrue(policy.allowRetry(45_002))
    }

    @Test fun retriesBecomeAvailableAfterTheWindowExpires() {
        val policy = PlaybackRecoveryPolicy(stablePlaybackMs = 15_000L, windowMs = 120_000L, maximumRetries = 2)
        assertTrue(policy.allowRetry(0L))
        assertTrue(policy.allowRetry(1_000L))
        assertFalse(policy.allowRetry(2_000L))
        assertTrue(policy.allowRetry(120_000L))
    }
}

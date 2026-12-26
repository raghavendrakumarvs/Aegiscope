package com.aegiscope.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class LocalIocMatcherTest {
    @Test
    fun expiredDuplicateDomainDoesNotHideActiveFeedCopy() {
        val now = 1_800_000_000L
        val matcher = LocalIocMatcher(
            listOf(
                ThreatIndicator(
                    type = IndicatorType.DOMAIN,
                    value = "malicious.example",
                    source = "expired-feed",
                    expiresAtEpochSeconds = now - 1
                ),
                ThreatIndicator(
                    type = IndicatorType.DOMAIN,
                    value = "malicious.example",
                    source = "active-feed",
                    expiresAtEpochSeconds = now + 600
                )
            )
        )

        val match = matcher.matchDomain("malicious.example", now)

        assertNotNull(match)
        assertEquals("active-feed", match?.indicator?.source)
    }

    @Test
    fun expiredDuplicateCidrDoesNotHideActiveFeedCopy() {
        val now = 1_800_000_000L
        val matcher = LocalIocMatcher(
            listOf(
                ThreatIndicator(
                    type = IndicatorType.IPV4,
                    value = "192.0.2.0/24",
                    source = "expired-feed",
                    expiresAtEpochSeconds = now - 1
                ),
                ThreatIndicator(
                    type = IndicatorType.IPV4,
                    value = "192.0.2.0/24",
                    source = "active-feed",
                    expiresAtEpochSeconds = now + 600
                )
            )
        )

        val match = matcher.matchIp("192.0.2.25", now)

        assertNotNull(match)
        assertEquals("active-feed", match?.indicator?.source)
    }
}

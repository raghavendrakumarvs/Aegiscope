package com.aegiscope.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

class OfflineCountryLookupTest {
    private fun database(csv: String) =
        OfflineCountryLookup.fromCsv(ByteArrayInputStream(csv.toByteArray(Charsets.UTF_8)))

    @Test fun resolvesInclusiveRangeBoundaries() {
        val lookup = database("16777216,16777471,AU\n16777472,16777727,CN\n")
        assertEquals("AU", lookup.lookup("1.0.0.0")?.code)
        assertEquals("AU", lookup.lookup("1.0.0.255")?.code)
        assertEquals("CN", lookup.lookup("1.0.1.0")?.code)
    }

    @Test fun resolvesCountryDisplayName() {
        val lookup = database("134744072,134744072,US\n")
        assertEquals("United States", lookup.lookup("8.8.8.8")?.name)
    }

    @Test fun rejectsPrivateReservedAndMalformedAddresses() {
        val lookup = database("0,4294967295,US\n")
        listOf("10.0.0.1", "127.0.0.1", "172.16.0.1", "192.168.1.1",
            "169.254.1.1", "100.64.0.1", "224.0.0.1", "not-an-ip", "2001:4860:4860::8888")
            .forEach { assertNull("Expected no country for $it", lookup.lookup(it)) }
    }

    @Test fun returnsNullForUnlistedAddress() {
        val lookup = database("16777216,16777471,AU\n")
        assertNull(lookup.lookup("8.8.8.8"))
    }

    @Test fun ignoresInvalidRows() {
        val lookup = database("bad,row,US\n10,9,IN\n4294967296,4294967296,US\n16777216,16777471,AU\n")
        assertEquals("AU", lookup.lookup("1.0.0.1")?.code)
    }
}

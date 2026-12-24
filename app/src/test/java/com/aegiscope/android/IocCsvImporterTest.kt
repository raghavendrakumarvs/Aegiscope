package com.aegiscope.android

import org.junit.Assert.*
import org.junit.Test

class IocCsvImporterTest {
    @Test fun importsNormalizedDomainAndIpIndicatorsWithMetadata() {
        val csv = """type,value,category,severity,confidence,source,expires_at_epoch
domain,BAD.Example.com.,command-and-control,high,high,test-feed,4102444800
ipv4,192.0.2.8,malware,critical,medium,test-feed,
ip,2001:db8::8,scanner,low,low,test-feed,4102444800
"""
        val result = IocCsvImporter.parse(csv)
        assertEquals(3, result.indicators.size)
        assertEquals("bad.example.com", result.indicators[0].value)
        assertEquals("command-and-control", result.indicators[0].category)
        assertEquals("192.0.2.8", result.indicators[1].value)
        assertEquals(IndicatorType.IPV6, result.indicators[2].type)
    }

    @Test fun supportsQuotedCsvFieldsAndEscapedQuotes() {
        val csv = "type,value,category,severity\ndomain,bad.example,\"c2, phishing\",\"high \"\"confidence\"\"\""
        val result = IocCsvImporter.parse(csv)
        assertEquals("c2, phishing", result.indicators.single().category)
        assertEquals("high \"confidence", result.indicators.single().severity)
    }

    @Test fun acceptsUtf8BomBeforeTypeHeader() {
        val result = IocCsvImporter.parse("\uFEFFtype,value\ndomain,bad.example")
        assertEquals("bad.example", result.indicators.single().value)
    }

    @Test fun deduplicatesByIndicatorIdentity() {
        val csv = """type,value,source
domain,BAD.example,feed-a
domain,bad.example.,feed-b"""
        val result = IocCsvImporter.parse(csv)
        assertEquals(1, result.indicators.size)
    }

    @Test fun rejectsMissingHeadersUnsupportedTypesAndInvalidValues() {
        assertThrows(IllegalArgumentException::class.java) {
            IocCsvImporter.parse("domain,value\nbad.example,bad.example")
        }
        assertThrows(IllegalArgumentException::class.java) {
            IocCsvImporter.parse("type,value\nurl,https://bad.example")
        }
        assertThrows(IllegalArgumentException::class.java) {
            IocCsvImporter.parse("type,value\nipv4,999.1.1.1")
        }
    }

    @Test fun rejectsMalformedQuotedFieldsAndInvalidExpiry() {
        assertThrows(IllegalArgumentException::class.java) {
            IocCsvImporter.parse("type,value\ndomain,\"bad.example")
        }
        assertThrows(IllegalArgumentException::class.java) {
            IocCsvImporter.parse("type,value,expires_at_epoch\ndomain,bad.example,tomorrow")
        }
    }
}

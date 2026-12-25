package ir.jklqw.vaultsync

import ir.jklqw.vaultsync.core.model.CalendarVaultEntry
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.firewall.IpPacketParser
import ir.jklqw.vaultsync.modules.ai.ModelDirectory
import ir.jklqw.vaultsync.modules.calendar.ICalCodec
import ir.jklqw.vaultsync.modules.calls.T9Matcher
import ir.jklqw.vaultsync.modules.contacts.VCardCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class CoreCodecsTest {

    @Test
    fun vCardRoundTripPreservesEscapedCharacters() {
        val contacts = listOf(
            ContactVaultEntry(
                id = "c_1",
                displayName = "Ali, Reza; Test",
                phones = listOf("+989121234567"),
                emails = listOf("ali@example.com"),
                updatedAt = "2026-12-24T12:00:00Z"
            )
        )
        val vcf = VCardCodec.exportToVCard(contacts)
        assertTrue(vcf.contains("BEGIN:VCARD\r\n"))
        val parsed = VCardCodec.parseVCard(vcf)
        assertEquals(1, parsed.size)
        assertEquals("Ali, Reza; Test", parsed[0].first)
        assertEquals(listOf("+989121234567"), parsed[0].second)
        assertEquals(listOf("ali@example.com"), parsed[0].third)
    }

    @Test
    fun iCalRoundTripPreservesEventFields() {
        val events = listOf(
            CalendarVaultEntry(
                id = "ev_42",
                title = "Standup, Team; Daily",
                description = "Line 1\nLine 2",
                dayKey = "2026-12-24",
                allDay = false,
                startTime = "09:30",
                endTime = "10:00",
                updatedAt = "2026-12-24T09:00:00Z"
            )
        )
        val ics = ICalCodec.exportToIcs(events)
        assertTrue(ics.contains("BEGIN:VCALENDAR\r\n"))
        val parsed = ICalCodec.parseIcs(ics)
        assertEquals(1, parsed.size)
        assertEquals("ev_42", parsed[0].id)
        assertEquals("Standup, Team; Daily", parsed[0].title)
        assertEquals("Line 1\nLine 2", parsed[0].description)
        assertEquals("2026-12-24", parsed[0].dayKey)
        assertEquals("09:30", parsed[0].startTime)
        assertEquals("10:00", parsed[0].endTime)
    }

    @Test
    fun t9MatcherSupportsEnglishAndPersian() {
        val contacts = listOf(
            ContactVaultEntry(
                id = "1",
                displayName = "Alice",
                phones = listOf("+15551234"),
                emails = emptyList(),
                updatedAt = "2026-12-24T00:00:00Z"
            ),
            ContactVaultEntry(
                id = "2",
                displayName = "سارا",
                phones = listOf("+989120001122"),
                emails = emptyList(),
                updatedAt = "2026-12-24T00:00:00Z"
            )
        )
        assertEquals(listOf("1"), T9Matcher.filterContacts(contacts, "25423").map { it.id })
        assertEquals(listOf("2"), T9Matcher.filterContacts(contacts, "00011").map { it.id })
        assertEquals(listOf("2"), T9Matcher.filterContacts(contacts, "5242").map { it.id })
    }

    @Test
    fun ipPacketParserExtractsIpv4DnsQueryDomain() {
        val packet = ByteArrayOutputStream().apply {
            // IPv4 header (20 bytes)
            write(0x45) // version 4, IHL 5
            write(0x00)
            write(0x00); write(0x3D) // total length (placeholder)
            write(byteArrayOf(0, 0, 0, 0, 64, 17, 0, 0)) // proto UDP (17)
            write(byteArrayOf(10, 0, 0, 2)) // src IP
            write(byteArrayOf(8, 8, 8, 8)) // dst IP
            // UDP header (8 bytes)
            write(byteArrayOf(0xC0.toByte(), 0x01, 0x00, 53, 0x00, 0x29, 0x00, 0x00))
            // DNS header (12 bytes)
            write(ByteArray(12))
            // QNAME: tracker.example.com
            val labels = listOf("tracker", "example", "com")
            for (l in labels) {
                write(l.length)
                write(l.toByteArray(Charsets.US_ASCII))
            }
            write(0)
        }.toByteArray()

        val parsed = IpPacketParser.parse(packet, packet.size)
        assertNotNull(parsed)
        assertEquals(4, parsed!!.version)
        assertEquals("DNS", parsed.protocolName)
        assertEquals("8.8.8.8", parsed.destIp)
        assertEquals(53, parsed.destPort)
        assertEquals("tracker.example.com", parsed.dnsQueryDomain)
    }

    @Test
    fun modelDirectoryMatchesPrefixAndCustomModels() {
        val gemini = ModelDirectory.search("gemini")
        assertTrue(gemini.isNotEmpty())
        assertTrue(gemini.all { it.id.startsWith("gemini") })

        val custom = ModelDirectory.search("my-local", configuredDefaultModel = "my-local-llm")
        assertEquals("my-local-llm", custom.first().id)

        assertTrue(ModelDirectory.isLikelyPhoneNumber("+989121234567"))
        assertTrue(!ModelDirectory.isLikelyPhoneNumber("gemini"))
    }
}

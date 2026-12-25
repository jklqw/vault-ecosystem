package ir.jklqw.vaultsync

import ir.jklqw.vaultsync.core.model.CalendarVaultEntry
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.core.model.GadgetSize
import ir.jklqw.vaultsync.core.model.GadgetType
import ir.jklqw.vaultsync.core.model.OverviewDashboardConfig
import ir.jklqw.vaultsync.core.network.AccountProfileLogic
import ir.jklqw.vaultsync.core.network.AllowedServerConfig
import ir.jklqw.vaultsync.ui.navigation.DriveSubTab
import ir.jklqw.vaultsync.ui.navigation.PhoneSubTab
import ir.jklqw.vaultsync.ui.navigation.PrimarySection
import ir.jklqw.vaultsync.ui.navigation.VaultNavState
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

    @Test
    fun morphingNavigationPreservesSubTabsAndHandlesBack() {
        var nav = VaultNavState()
        assertTrue(nav.isOverview)

        nav = nav.openSection(PrimarySection.PHONE)
        assertEquals(PrimarySection.PHONE, nav.activeSection)
        assertEquals(PhoneSubTab.RECENTS, nav.phoneTab)

        nav = nav.selectPhoneTab(PhoneSubTab.KEYPAD)
        assertEquals(PhoneSubTab.KEYPAD, nav.phoneTab)

        val (afterBack, consumed) = nav.handleBack()
        assertTrue(consumed)
        assertTrue(afterBack.isOverview)
        assertEquals(PhoneSubTab.KEYPAD, afterBack.phoneTab)

        val (_, secondConsumed) = afterBack.handleBack()
        assertTrue(!secondConsumed)

        val driveNav = afterBack.selectDriveTab(DriveSubTab.GALLERY)
        assertEquals(PrimarySection.DRIVE, driveNav.activeSection)
        assertEquals(DriveSubTab.GALLERY, driveNav.driveTab)
    }

    @Test
    fun accountProfileLogicSupportsSwitchingAddingAndFormatting() {
        assertEquals("PV", AccountProfileLogic.extractInitials("Personal Vault"))
        assertEquals("Local Offline Vault", AccountProfileLogic.formatEndpointLabel("https://x.io", true))
        assertEquals("drive.jklqw.ir", AccountProfileLogic.formatEndpointLabel("https://drive.jklqw.ir/api", false))

        val initial = listOf(AccountProfileLogic.defaultProfile(AllowedServerConfig()))
        val withSecond = AccountProfileLogic.addProfile(
            existing = initial,
            displayName = "Home Node",
            driveBaseUrl = "https://home.example.com",
            aiBaseUrl = "https://ai.example.com",
            useLocalMockDrive = false,
            useLocalMockAi = false
        )
        assertEquals(2, withSecond.size)
        assertEquals("Home Node", withSecond.first { it.isActive }.displayName)

        val switchedBack = AccountProfileLogic.switchActive(withSecond, initial.first().id)
        assertEquals(initial.first().id, switchedBack.first { it.isActive }.id)

        val afterRemove = AccountProfileLogic.removeProfile(switchedBack, withSecond.last().id)
        assertEquals(1, afterRemove.size)
    }

    @Test
    fun overviewDashboardConfigSupportsEditingAndBentoRowPacking() {
        var cfg = OverviewDashboardConfig.defaultConfig()
        assertTrue(cfg.gadgets.isNotEmpty())
        assertTrue(cfg.availableToAdd().contains(GadgetType.QUICK_NOTE))

        cfg = cfg.addGadget(GadgetType.QUICK_NOTE)
        assertTrue(cfg.gadgets.any { it.type == GadgetType.QUICK_NOTE })

        cfg = cfg.cycleSize(GadgetType.VAULT_STORAGE)
        assertEquals(GadgetSize.WIDE, cfg.gadgets.first { it.type == GadgetType.VAULT_STORAGE }.size)

        cfg = cfg.removeGadget(GadgetType.SYNC_STATUS)
        assertTrue(cfg.gadgets.none { it.type == GadgetType.SYNC_STATUS })

        cfg = cfg.togglePrivacyBlur()
        assertTrue(cfg.privacyBlurEnabled)

        val rows = OverviewDashboardConfig.packIntoRows(cfg.gadgets)
        assertTrue(rows.isNotEmpty())
        assertTrue(rows.all { row -> row.sumOf { it.size.span } <= 2 })
    }
}

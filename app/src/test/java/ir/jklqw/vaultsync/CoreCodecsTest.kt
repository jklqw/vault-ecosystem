package ir.jklqw.vaultsync

import ir.jklqw.vaultsync.core.model.CalendarVaultEntry
import ir.jklqw.vaultsync.core.model.CallFilterType
import ir.jklqw.vaultsync.core.model.CallVaultEntry
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.core.model.DriveFileFilter
import ir.jklqw.vaultsync.core.model.DriveFileManagerLogic
import ir.jklqw.vaultsync.core.model.DriveSortField
import ir.jklqw.vaultsync.core.model.MessagesFossifyLogic
import ir.jklqw.vaultsync.core.model.MessagesMetaState
import ir.jklqw.vaultsync.core.model.MessengerThreadItem
import ir.jklqw.vaultsync.core.model.PhoneFossifyLogic
import ir.jklqw.vaultsync.core.model.SmsVaultEntry
import ir.jklqw.vaultsync.core.crypto.VaultCryptoRegistry
import ir.jklqw.vaultsync.core.integration.DefaultMemoirPayloadMapper
import ir.jklqw.vaultsync.core.integration.DefaultSyncBoardPayloadMapper
import ir.jklqw.vaultsync.core.integration.EcosystemEndpointDefaults
import ir.jklqw.vaultsync.core.integration.EcosystemIntegrationRegistry
import ir.jklqw.vaultsync.core.model.EncryptedEnvelope
import ir.jklqw.vaultsync.core.model.SyncBoardDocType
import ir.jklqw.vaultsync.core.model.SyncBoardDocument
import ir.jklqw.vaultsync.core.model.BookmarkItem
import ir.jklqw.vaultsync.core.model.VaultDriveFolder
import ir.jklqw.vaultsync.core.model.WorkspaceLogic
import ir.jklqw.vaultsync.core.launcher.HomeItem
import ir.jklqw.vaultsync.core.launcher.HomeWorkspaceLogic
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherAppsLogic
import ir.jklqw.vaultsync.core.launcher.LauncherBackupBundle
import ir.jklqw.vaultsync.core.launcher.LauncherBackupCodec
import ir.jklqw.vaultsync.core.launcher.LauncherDoubleTapAction
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyConfig
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyLogic
import ir.jklqw.vaultsync.core.launcher.LauncherSwipeDownAction
import ir.jklqw.vaultsync.core.launcher.LauncherWorkspaceConfig
import ir.jklqw.vaultsync.core.launcher.SpotlightResult
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.core.launcher.LauncherStyleLogic
import ir.jklqw.vaultsync.core.launcher.UniversalSearchEngine
import ir.jklqw.vaultsync.core.drive.LocalFileKind
import ir.jklqw.vaultsync.core.drive.LocalStorageLogic
import ir.jklqw.vaultsync.ui.components.D2IconGlyph
import ir.jklqw.vaultsync.core.launcher.AppPromotionAlgorithm
import ir.jklqw.vaultsync.core.launcher.AppVisualScale
import ir.jklqw.vaultsync.core.launcher.HuffmanSubtreeEngine
import ir.jklqw.vaultsync.core.launcher.HuffmanTreeNode
import ir.jklqw.vaultsync.core.launcher.StableTreeMemory
import ir.jklqw.vaultsync.core.launcher.AdaptiveFolderMode
import ir.jklqw.vaultsync.core.launcher.SmartAppOrganizer
import ir.jklqw.vaultsync.core.launcher.VaultDockMode
import ir.jklqw.vaultsync.core.launcher.AppCategory
import ir.jklqw.vaultsync.core.launcher.AppCategoryEngine
import ir.jklqw.vaultsync.core.launcher.FocusTimerLogic
import ir.jklqw.vaultsync.core.launcher.FocusTimerState
import ir.jklqw.vaultsync.core.launcher.LiveMediaState
import ir.jklqw.vaultsync.core.launcher.NowBarActivity
import ir.jklqw.vaultsync.core.launcher.NowBarPriorityLogic
import ir.jklqw.vaultsync.ui.theme.VaultAccentPreset
import ir.jklqw.vaultsync.ui.theme.VaultThemeMode
import java.time.LocalDate
import java.time.YearMonth
import ir.jklqw.vaultsync.ui.navigation.MessagesSubTab
import ir.jklqw.vaultsync.core.model.GadgetSize
import ir.jklqw.vaultsync.core.model.BentoPlacementEngine
import ir.jklqw.vaultsync.core.model.DashboardGadgetConfig
import ir.jklqw.vaultsync.core.model.GadgetType
import ir.jklqw.vaultsync.core.sensors.SensorMathLogic
import ir.jklqw.vaultsync.core.sensors.SystemTelemetryLogic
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
import org.junit.Assert.assertFalse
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

        cfg = cfg.removeGadget(GadgetType.SENSOR_SUITE)
        assertTrue(cfg.gadgets.none { it.type == GadgetType.SENSOR_SUITE })

        cfg = cfg.togglePrivacyBlur()
        assertTrue(cfg.privacyBlurEnabled)

        val rows = OverviewDashboardConfig.packIntoRows(cfg.gadgets)
        assertTrue(rows.isNotEmpty())
        assertTrue(rows.all { row -> row.sumOf { it.size.span } <= 2 })
    }

    @Test
    fun driveFileManagerLogicNormalizesPathsBuildsBreadcrumbsAndSorts() {
        assertEquals("/", DriveFileManagerLogic.normalizePath("  /// "))
        assertEquals("/Work/Specs", DriveFileManagerLogic.normalizePath("Work//Specs/"))
        assertEquals("/Work", DriveFileManagerLogic.parentOf("/Work/Specs"))

        val crumbs = DriveFileManagerLogic.buildBreadcrumbs("/Work/Specs")
        assertEquals(listOf("Drive", "Work", "Specs"), crumbs.map { it.label })

        val folders = listOf(
            VaultDriveFolder("f1", "Work", "/", "2026-12-25T00:00:00Z"),
            VaultDriveFolder("f2", "Specs", "/Work", "2026-12-25T00:00:00Z")
        )
        assertEquals(listOf("f1"), DriveFileManagerLogic.foldersInPath(folders, "/", "").map { it.id })
        assertEquals(listOf("f2"), DriveFileManagerLogic.foldersInPath(folders, "/Work", "").map { it.id })

        val docs = listOf(
            SyncBoardDocument("d1", "Zebra.md", SyncBoardDocType.MARKDOWN, "hi", "text/markdown", "Vault", "2026-12-24", 1, "/Work", 100),
            SyncBoardDocument("d2", "Alpha.csv", SyncBoardDocType.SHEET, "a,b", "text/csv", "Vault", "2026-12-25", 1, "/Work", 500)
        )
        val byName = DriveFileManagerLogic.filesInPath(docs, "/Work", "", DriveFileFilter.ALL, DriveSortField.NAME, true)
        assertEquals(listOf("d2", "d1"), byName.map { it.id })
        val sheetsOnly = DriveFileManagerLogic.filesInPath(docs, "/Work", "", DriveFileFilter.SHEETS, DriveSortField.SIZE, false)
        assertEquals(listOf("d2"), sheetsOnly.map { it.id })
    }

    @Test
    fun messagesFossifyLogicExtractsEnglishAndPersianOtpAndSortsPinned() {
        assertEquals("482910", MessagesFossifyLogic.extractOtpCode("Your verification code is 482910. Do not share."))
        assertEquals("998120", MessagesFossifyLogic.extractOtpCode("رمز پویا شما: ۹۹۸۱۲۰"))
        assertEquals("773104", MessagesFossifyLogic.extractOtpCode("G-773104 is your Google code"))
        assertEquals(null, MessagesFossifyLogic.extractOtpCode("Meet me at 1830 near the cafe"))

        val t1 = MessengerThreadItem.SmsThread(
            address = "+989120001",
            displayTitle = "Ali",
            messages = listOf(SmsVaultEntry("s1", "+989120001", "Hello", false, false, 1000L, "")),
            hasWireEncrypted = false,
            lastTimestampMs = 1000L
        )
        val t2 = MessengerThreadItem.SmsThread(
            address = "+989120002",
            displayTitle = "Sara",
            messages = listOf(SmsVaultEntry("s2", "+989120002", "Latest", false, false, 2000L, "")),
            hasWireEncrypted = false,
            lastTimestampMs = 2000L
        )
        var meta = MessagesMetaState().togglePin(t1.threadKey)
        val active = MessagesFossifyLogic.filterAndSortThreads(listOf(t1, t2), meta, MessagesSubTab.ALL, "")
        assertEquals(listOf(t1.threadKey, t2.threadKey), active.map { it.threadKey })

        meta = meta.toggleArchive(t2.threadKey)
        val archived = MessagesFossifyLogic.filterAndSortThreads(listOf(t1, t2), meta, MessagesSubTab.ARCHIVED, "")
        assertEquals(listOf(t2.threadKey), archived.map { it.threadKey })
    }

    @Test
    fun phoneFossifyLogicCollapsesConsecutiveCallsAndFormatsDuration() {
        val calls = listOf(
            CallVaultEntry("c1", "+989121112233", "Ali", "MISSED", 0L, "", 3000L, ""),
            CallVaultEntry("c2", "09121112233", "Ali", "MISSED", 0L, "", 2000L, ""),
            CallVaultEntry("c3", "09121112233", "Ali", "OUTGOING", 135L, "", 1000L, "")
        )
        val grouped = PhoneFossifyLogic.groupConsecutiveCalls(calls)
        assertEquals(2, grouped.size)
        assertEquals(2, grouped[0].count)
        assertEquals(1, grouped[1].count)
        assertEquals("2m 15s", PhoneFossifyLogic.formatCallDuration(135L))

        val missedOnly = PhoneFossifyLogic.filterCalls(calls, CallFilterType.MISSED, "")
        assertEquals(2, missedOnly.size)
    }

    @Test
    fun workspaceLogicBuildsMonthGridFiltersBookmarksAndRendersMarkdown() {
        val ym = YearMonth.of(2026, 12)
        val events = listOf(
            CalendarVaultEntry("e1", "Release", "", "2026-12-25", false, "10:00", "11:00", "")
        )
        val grid = WorkspaceLogic.buildMonthGrid(ym, events, today = LocalDate.of(2026, 12, 25))
        assertEquals(0, grid.size % 7)
        val dec25 = grid.first { it.dayKey == "2026-12-25" }
        assertTrue(dec25.isToday)
        assertEquals(1, dec25.eventCount)

        val dayEvents = WorkspaceLogic.eventsForDayOrMonth(events, "2026-12-25", ym)
        assertEquals(1, dayEvents.size)

        val bmks = listOf(
            BookmarkItem("b1", "Fossify", "https://github.com/FossifyOrg", listOf("oss", "android"), "", 1),
            BookmarkItem("b2", "Drive", "https://drive.local", listOf("selfhost"), "", 1)
        )
        assertEquals(listOf("android", "oss", "selfhost"), WorkspaceLogic.collectBookmarkTags(bmks))
        assertEquals(listOf("b1"), WorkspaceLogic.filterBookmarks(bmks, "oss", "").map { it.id })

        val md = WorkspaceLogic.renderMarkdownPreviewLines("# Title\n- item 1\n**bold**")
        assertEquals(3, md.size)
        assertTrue(md[0].second)
        assertEquals("• item 1", md[1].first)
    }

    @Test
    fun themeModeParsesStoredValueSafely() {
        assertEquals(VaultThemeMode.AMOLED, VaultThemeMode.fromStored(null))
        assertEquals(VaultThemeMode.AMOLED, VaultThemeMode.fromStored("UNKNOWN"))
        assertEquals(VaultThemeMode.DARK, VaultThemeMode.fromStored("DARK"))
        assertEquals(VaultThemeMode.LIGHT, VaultThemeMode.fromStored("LIGHT"))
    }

    @Test
    fun systemTelemetryAndSensorMathProduceValidRanges() {
        val corePct = SystemTelemetryLogic.computeCoreUsagePercent(curKhz = 1_800_000L, minKhz = 600_000L, maxKhz = 2_400_000L)
        assertTrue(corePct in 50f..80f)
        assertEquals("512 B/s", SystemTelemetryLogic.formatSpeedBytesPerSec(512L))
        assertTrue(SystemTelemetryLogic.formatSpeedBytesPerSec(2_048L).contains("KB/s"))

        // Circular azimuth wrap-around smoothing (355 deg -> 5 deg should move across 0, not backward through 180)
        val smoothed = SensorMathLogic.lowPassAzimuth(355f, 5f, alpha = 0.5f)
        assertTrue(smoothed <= 2f || smoothed >= 358f)
        assertEquals("N", SensorMathLogic.azimuthToCardinal(355f))
        assertEquals("E", SensorMathLogic.azimuthToCardinal(90f))
        assertEquals("SW", SensorMathLogic.azimuthToCardinal(225f))

        val (pitch, roll) = SensorMathLogic.computeTiltAngles(0f, 0f, 9.81f)
        assertTrue(kotlin.math.abs(pitch) < 1f && kotlin.math.abs(roll) < 1f)
        assertTrue(SensorMathLogic.estimateAltitudeMeters(1013.25f) in -5f..5f)
    }

    @Test
    fun bentoPlacementEngineHandlesAllFourSizesAndSnapResizeDrag() {
        val list = listOf(
            DashboardGadgetConfig(GadgetType.COMPASS, GadgetSize.TALL),
            DashboardGadgetConfig(GadgetType.CPU_MONITOR, GadgetSize.COMPACT),
            DashboardGadgetConfig(GadgetType.GPU_RENDER_MONITOR, GadgetSize.COMPACT),
            DashboardGadgetConfig(GadgetType.CLOCK_CALENDAR, GadgetSize.WIDE),
            DashboardGadgetConfig(GadgetType.GALLERY_SPOTLIGHT, GadgetSize.LARGE)
        )
        val placements = BentoPlacementEngine.computePlacements(list)
        assertEquals(5, placements.size)
        // COMPASS (1x2) at (0,0), CPU (1x1) at (1,0), GPU (1x1) at (1,1) -> fills rows 0..1 completely!
        assertEquals(0, placements[0].col)
        assertEquals(0, placements[0].row)
        assertEquals(1, placements[1].col)
        assertEquals(0, placements[1].row)
        assertEquals(1, placements[2].col)
        assertEquals(1, placements[2].row)
        assertEquals(2, placements[3].row)
        assertEquals(3, placements[4].row)
        assertEquals(5, BentoPlacementEngine.totalRows(placements))

        // Dragging bottom-right corner of 1x1 widget right by +120px & down by +120px snaps to 2x2
        val snapped = BentoPlacementEngine.snapResizeDrag(
            startSize = GadgetSize.COMPACT,
            dragDxPx = 120f,
            dragDyPx = 120f,
            cellWidthPx = 180f,
            cellHeightPx = 180f
        )
        assertEquals(GadgetSize.LARGE, snapped)

        // Reorder by type
        val reordered = OverviewDashboardConfig(list).reorderByType(GadgetType.CLOCK_CALENDAR, GadgetType.COMPASS)
        assertEquals(GadgetType.CLOCK_CALENDAR, reordered.gadgets.first().type)
    }

    @Test
    fun samsungPhoneLogicFormatsNumbersAndResolvesSpeedDial() {
        assertEquals(listOf(PhoneSubTab.KEYPAD, PhoneSubTab.RECENTS, PhoneSubTab.CONTACTS), PhoneSubTab.entries)
        assertEquals("0912 345 6789", PhoneFossifyLogic.formatDialNumberDisplay("09123456789"))
        assertEquals("555-123-4567", PhoneFossifyLogic.formatDialNumberDisplay("5551234567"))
        val speedDials = mapOf("2" to "+989121112233", "3" to "   ")
        assertEquals("+989121112233", PhoneFossifyLogic.resolveSpeedDial("2", speedDials))
        assertEquals(null, PhoneFossifyLogic.resolveSpeedDial("3", speedDials))
    }

    @Test
    fun unifiedMessagesTabsHaveNoSeparateAiPartAndFilterUnreadCleanly() {
        assertEquals(listOf(MessagesSubTab.ALL, MessagesSubTab.UNREAD, MessagesSubTab.ARCHIVED), MessagesSubTab.entries)
        val sms = MessengerThreadItem.SmsThread(
            address = "+989120001",
            displayTitle = "Ali",
            messages = listOf(SmsVaultEntry("s1", "+989120001", "Hello", false, false, 1000L, "")),
            hasWireEncrypted = false,
            lastTimestampMs = 1000L
        )
        val model = MessengerThreadItem.AiThread(
            ir.jklqw.vaultsync.core.model.AiChatThread(
                id = "ai_1",
                title = "gemini-2.5-flash",
                model = "gemini-2.5-flash",
                systemPrompt = "",
                messages = emptyList(),
                lastMessageAtMs = 2000L,
                createdAt = "",
                updatedAt = "",
                rev = 1
            )
        )
        val meta = MessagesMetaState().toggleUnread(model.threadKey)
        val all = MessagesFossifyLogic.filterAndSortThreads(listOf(sms, model), meta, MessagesSubTab.ALL, "")
        assertEquals(2, all.size)
        val unread = MessagesFossifyLogic.filterAndSortThreads(listOf(sms, model), meta, MessagesSubTab.UNREAD, "")
        assertEquals(listOf(model.threadKey), unread.map { it.threadKey })
    }

    @Test
    fun launcherAppsLogicFiltersRanksAndGroupsAlphabetically() {
        val apps = listOf(
            LauncherAppEntry("org.mozilla.firefox", ".App", "Firefox", launchCount = 5, lastLaunchedMs = 2000L),
            LauncherAppEntry("com.android.camera", ".Cam", "Camera", launchCount = 12, lastLaunchedMs = 1500L),
            LauncherAppEntry("com.secret.bank", ".Bank", "Bank", launchCount = 1, lastLaunchedMs = 1000L)
        )
        assertEquals(listOf("Camera", "Firefox"), LauncherAppsLogic.frequentApps(apps, hiddenPackages = setOf("com.secret.bank"), limit = 2).map { it.label })
        assertEquals(listOf("Firefox"), LauncherAppsLogic.filterApps(apps, "fir").map { it.label })
        assertTrue(LauncherAppsLogic.filterApps(apps, "", hiddenPackages = setOf("com.secret.bank")).none { it.packageName == "com.secret.bank" })
        val grouped = LauncherAppsLogic.groupAlphabetically(apps)
        assertEquals(listOf("B", "C", "F"), grouped.keys.toList())
    }

    @Test
    fun homeWorkspaceLogicSupportsMultiPagePinningAndFolders() {
        var ws = LauncherWorkspaceConfig.defaultConfig()
        assertEquals(1, ws.pages.size)

        val cam = LauncherAppEntry("com.android.camera", ".Cam", "Camera")
        val maps = LauncherAppEntry("org.osmand", ".Maps", "OsmAnd")

        ws = HomeWorkspaceLogic.pinApp(ws, 0, cam)
        assertTrue(cam.componentKey in HomeWorkspaceLogic.allPinnedKeys(ws))

        ws = HomeWorkspaceLogic.createFolder(ws, 0, "Travel", initialApp = maps)
        val folder = ws.pages[0].items.filterIsInstance<HomeItem.AppFolder>().first()
        assertEquals("Travel", folder.title)
        assertEquals(1, folder.apps.size)

        val camPin = ws.pages[0].items.filterIsInstance<HomeItem.AppPin>().first()
        ws = HomeWorkspaceLogic.movePinIntoFolder(ws, 0, camPin.id, folder.id)
        val updatedFolder = ws.pages[0].items.filterIsInstance<HomeItem.AppFolder>().first()
        assertEquals(2, updatedFolder.apps.size)

        ws = HomeWorkspaceLogic.addPage(ws, "Work")
        assertEquals(2, ws.pages.size)
        ws = HomeWorkspaceLogic.removePage(ws, 1)
        assertEquals(1, ws.pages.size)

        assertEquals(VaultThemeMode.WALLPAPER, VaultThemeMode.fromStored("WALLPAPER"))
    }

    @Test
    fun universalSearchEngineEvaluatesMathDetectsUrlsAndRespectsVaultLock() {
        assertEquals("360", UniversalSearchEngine.evaluateMathExpression("24 * 15"))
        assertEquals("5", UniversalSearchEngine.evaluateMathExpression("(10 + 5) / 3"))
        assertEquals("3.5", UniversalSearchEngine.evaluateMathExpression("7 / 2"))
        assertEquals(null, UniversalSearchEngine.evaluateMathExpression("hello world"))
        assertEquals(null, UniversalSearchEngine.evaluateMathExpression("10 / 0"))

        assertEquals("https://jklqw.ir", UniversalSearchEngine.detectUrl("jklqw.ir"))
        assertEquals("https://example.com/a", UniversalSearchEngine.detectUrl("https://example.com/a"))
        assertEquals(null, UniversalSearchEngine.detectUrl("not a url"))

        val apps = listOf(
            LauncherAppEntry("com.secret.app", ".Main", "SecretApp"),
            LauncherAppEntry("org.browser", ".Main", "Browser")
        )
        val contacts = listOf(ContactVaultEntry("c1", "Secret Contact", listOf("+98912"), emptyList(), ""))

        // While locked: hidden app and encrypted contacts MUST NOT appear!
        val lockedRes = UniversalSearchEngine.search(
            rawQuery = "secret",
            isVaultLocked = true,
            apps = apps,
            hiddenPackages = setOf("com.secret.app"),
            contacts = contacts,
            files = emptyList(),
            memoirs = emptyList(),
            bookmarks = emptyList()
        )
        assertTrue(lockedRes.none { it is SpotlightResult.AppResult && it.app.packageName == "com.secret.app" })
        assertTrue(lockedRes.none { it is SpotlightResult.ContactResult })

        // While unlocked: both appear
        val unlockedRes = UniversalSearchEngine.search(
            rawQuery = "secret",
            isVaultLocked = false,
            apps = apps,
            hiddenPackages = setOf("com.secret.app"),
            contacts = contacts,
            files = emptyList(),
            memoirs = emptyList(),
            bookmarks = emptyList()
        )
        assertTrue(unlockedRes.any { it is SpotlightResult.AppResult && it.app.packageName == "com.secret.app" })
        assertTrue(unlockedRes.any { it is SpotlightResult.ContactResult })
    }

    @Test
    fun launcherPrivacyLogicAndBackupCodecRoundTripCleanly() {
        var priv = LauncherPrivacyConfig()
        priv = LauncherPrivacyLogic.toggleHidden(priv, "com.stealth.app")
        priv = LauncherPrivacyLogic.toggleLocked(priv, "com.bank.app")

        assertTrue(LauncherPrivacyLogic.requiresVaultUnlockToLaunch("com.bank.app", isVaultLocked = true, config = priv))
        assertTrue(LauncherPrivacyLogic.requiresVaultUnlockToLaunch("com.stealth.app", isVaultLocked = true, config = priv))
        assertTrue(!LauncherPrivacyLogic.requiresVaultUnlockToLaunch("com.bank.app", isVaultLocked = false, config = priv))
        assertTrue(!LauncherPrivacyLogic.requiresVaultUnlockToLaunch("com.normal.app", isVaultLocked = true, config = priv))

        val bundle = LauncherBackupBundle(
            dashboard = OverviewDashboardConfig.defaultConfig(),
            workspace = LauncherWorkspaceConfig.defaultConfig(),
            privacy = priv,
            speedDials = mapOf("2" to "+989121112233", "3" to "  "),
            iconShape = "LEAF",
            dockMode = "HYBRID_DOCK",
            wallpaperScrimAlpha = 0.99f,
            accentPreset = "EMERALD_VAULT",
            nowBarEnabled = true,
            edgePanelEnabled = false
        )
        val encoded = LauncherBackupCodec.encodePortableMap(bundle)
        val decoded = LauncherBackupCodec.decodePortableMap(encoded)
        assertNotNull(decoded)
        assertEquals(setOf("com.stealth.app"), decoded!!.privacy.hiddenPackages)
        assertEquals(setOf("com.bank.app"), decoded.privacy.lockedPackages)
        assertEquals("+989121112233", decoded.speedDials["2"])
        assertEquals(null, decoded.speedDials["3"])
        assertEquals("LEAF", decoded.iconShape)
        assertEquals("HYBRID_DOCK", decoded.dockMode)
        assertEquals(LauncherStyleLogic.MAX_SCRIM_ALPHA, decoded.wallpaperScrimAlpha, 0.001f)
        assertEquals("EMERALD_VAULT", decoded.accentPreset)
        assertTrue(decoded.nowBarEnabled)
        assertTrue(!decoded.edgePanelEnabled)

        assertEquals(LauncherSwipeDownAction.SEARCH, LauncherSwipeDownAction.fromStored("UNKNOWN"))
        assertEquals(LauncherDoubleTapAction.LOCK_VAULT, LauncherDoubleTapAction.fromStored(null))
    }

    @Test
    fun homeWorkspaceSupportsDragReorderAutoFolderMergeAndPageManagement() {
        var ws = LauncherWorkspaceConfig.defaultConfig()
        val cam = LauncherAppEntry("com.android.camera", ".Cam", "Camera")
        val calc = LauncherAppEntry("com.android.calc", ".Calc", "Calculator")
        val maps = LauncherAppEntry("org.osmand", ".Maps", "OsmAnd")

        ws = HomeWorkspaceLogic.pinApp(ws, 0, cam)
        ws = HomeWorkspaceLogic.pinApp(ws, 0, calc)
        ws = HomeWorkspaceLogic.pinApp(ws, 0, maps)
        assertEquals(3, ws.pages[0].items.size)

        val camId = ws.pages[0].items[0].id
        val mapsId = ws.pages[0].items[2].id
        ws = HomeWorkspaceLogic.reorderItems(ws, 0, mapsId, camId)
        assertEquals(mapsId, ws.pages[0].items[0].id)

        val draggedPinId = ws.pages[0].items[1].id
        val targetPinId = ws.pages[0].items[2].id
        ws = HomeWorkspaceLogic.mergePinsIntoNewFolder(ws, 0, draggedPinId, targetPinId, "Utilities")
        assertEquals(2, ws.pages[0].items.size)
        val mergedFolder = ws.pages[0].items.filterIsInstance<HomeItem.AppFolder>().first()
        assertEquals("Utilities", mergedFolder.title)
        assertEquals(2, mergedFolder.apps.size)

        ws = HomeWorkspaceLogic.addPage(ws, "Work")
        ws = HomeWorkspaceLogic.renamePage(ws, 1, "Office")
        assertEquals("Office", ws.pages[1].title)
        ws = HomeWorkspaceLogic.movePage(ws, 1, 0)
        assertEquals("Office", ws.pages[0].title)
    }

    @Test
    fun launcherStyleLogicResolvesHybridDockClampsScrimAndParsesEnums() {
        assertEquals(LauncherIconShape.SQUIRCLE, LauncherIconShape.fromStored("INVALID"))
        assertEquals(LauncherIconShape.LEAF, LauncherIconShape.fromStored("LEAF"))
        assertEquals(VaultDockMode.HYBRID_DOCK, VaultDockMode.fromStored("HYBRID_DOCK"))
        assertEquals(LauncherStyleLogic.MIN_SCRIM_ALPHA, LauncherStyleLogic.clampScrimAlpha(0.01f))
        assertEquals(LauncherStyleLogic.MAX_SCRIM_ALPHA, LauncherStyleLogic.clampScrimAlpha(0.99f))

        val apps = listOf(
            LauncherAppEntry("org.browser", ".Main", "Browser", launchCount = 10, lastLaunchedMs = 3000L),
            LauncherAppEntry("com.secret", ".Main", "Secret", launchCount = 99, lastLaunchedMs = 9000L),
            LauncherAppEntry("com.cam", ".Main", "Camera", launchCount = 3, lastLaunchedMs = 2000L),
            LauncherAppEntry("com.music", ".Main", "Music", launchCount = 1, lastLaunchedMs = 1000L)
        )
        val dock = LauncherStyleLogic.resolveHybridDockApps(
            allApps = apps,
            dockPackages = listOf("com.music"),
            workspace = LauncherWorkspaceConfig.defaultConfig(),
            hiddenPackages = setOf("com.secret"),
            maxApps = 4
        )
        assertEquals(listOf("com.music", "org.browser", "com.cam"), dock.map { it.packageName })
    }

    @Test
    fun appCategoryEngineFocusTimerNowBarPriorityAndAccentPresetWorkCleanly() {
        assertEquals(AppCategory.SOCIAL, AppCategoryEngine.classify("org.telegram.messenger", "Telegram"))
        assertEquals(AppCategory.MEDIA, AppCategoryEngine.classify("com.spotify.music", "Spotify"))
        assertEquals(AppCategory.WORK, AppCategoryEngine.classify("com.github.android", "GitHub"))
        assertEquals(AppCategory.GAMES, AppCategoryEngine.classify("com.custom.app", "Chess", AppCategoryEngine.ANDROID_CAT_GAME))

        var timer = FocusTimerLogic.startPreset(FocusTimerState(), minutes = 1, label = "Sprint")
        assertTrue(timer.isActive && timer.isRunning)
        assertEquals("01:00", timer.formattedRemaining)
        timer = FocusTimerLogic.tickOneSecond(timer)
        assertEquals("00:59", timer.formattedRemaining)
        timer = FocusTimerLogic.togglePause(timer)
        assertTrue(!timer.isRunning)

        // Now Bar priority: Call > Focus > Media > Sync
        val media = LiveMediaState(hasActiveSession = true, isPlaying = true, title = "Nocturne", artist = "Chopin")
        val callAct = NowBarPriorityLogic.resolveTopActivity("+98912", "ACTIVE", true, "Focus", "20:00", 0.2f, true, media, true)
        assertTrue(callAct is NowBarActivity.ActiveCall)
        val focusAct = NowBarPriorityLogic.resolveTopActivity(null, null, true, "Focus", "20:00", 0.2f, true, media, true)
        assertTrue(focusAct is NowBarActivity.FocusSession)
        val mediaAct = NowBarPriorityLogic.resolveTopActivity(null, null, false, "Focus", "25:00", 0f, false, media, true)
        assertTrue(mediaAct is NowBarActivity.PlayingMedia)
        val syncAct = NowBarPriorityLogic.resolveTopActivity(null, null, false, "Focus", "25:00", 0f, false, LiveMediaState(), true)
        assertTrue(syncAct is NowBarActivity.SyncingVault)

        assertEquals(VaultAccentPreset.INDIGO_NEBULA, VaultAccentPreset.fromStored("UNKNOWN"))
        assertEquals(VaultAccentPreset.DYNAMIC_WALLPAPER, VaultAccentPreset.fromStored("DYNAMIC_WALLPAPER"))
    }

    @Test
    fun probabilisticPromotionAlgorithmsScoreRankAndPromoteAppsAcrossAllFourEngines() {
        val nowMs = 1_798_220_000_000L
        val oneHourAgo = nowMs - 3_600_000L
        val tenDaysAgo = nowMs - 240L * 3_600_000L

        val apps = listOf(
            LauncherAppEntry(
                "org.telegram.messenger", ".Tg", "Telegram",
                launchCount = 35, lastLaunchedMs = oneHourAgo,
                slotCounts = listOf(2, 8, 10, 15) // night-heavy
            ),
            LauncherAppEntry(
                "com.google.android.gm", ".Gm", "Gmail",
                launchCount = 24, lastLaunchedMs = oneHourAgo,
                slotCounts = listOf(18, 4, 2, 0) // morning-heavy
            ),
            LauncherAppEntry(
                "com.google.android.apps.maps", ".Maps", "Maps",
                launchCount = 14, lastLaunchedMs = tenDaysAgo, // stale app
                slotCounts = listOf(3, 5, 4, 2)
            ),
            LauncherAppEntry("com.samsung.android.calendar", ".Cal", "Samsung Cal", launchCount = 3, lastLaunchedMs = oneHourAgo),
            LauncherAppEntry("com.whatsapp", ".Wa", "WhatsApp", launchCount = 1, lastLaunchedMs = oneHourAgo),
            LauncherAppEntry("org.mozilla.firefox", ".Fx", "Firefox", launchCount = 0, lastLaunchedMs = 0L),
            LauncherAppEntry("com.example.tool1", ".T1", "Tool1", launchCount = 0, lastLaunchedMs = 0L),
            LauncherAppEntry("com.example.tool2", ".T2", "Tool2", launchCount = 0, lastLaunchedMs = 0L)
        )

        // 1. Bayesian Decay: probabilities sum to ~1.0, Telegram leads, active hero promotion works
        val bayesPlan = SmartAppOrganizer.buildUnifiedDrawerPlan(apps, AppPromotionAlgorithm.BAYESIAN_DECAY, nowMs, currentHourOfDay = 23)
        val sumProb = bayesPlan.scoresByKey.values.sumOf { it.probability.toDouble() }
        assertTrue(sumProb in 0.99..1.01)
        assertEquals("Telegram", bayesPlan.heroPromoted.first().app.label)
        assertTrue(bayesPlan.folders.any { it.title == "Google" && it.apps.size == 2 })

        // 2. Circadian Bayes: in the morning (8 AM), Gmail overtakes Telegram because slot 0 = 18 vs 2!
        val morningPlan = SmartAppOrganizer.buildUnifiedDrawerPlan(apps, AppPromotionAlgorithm.TIME_CONTEXT_BAYES, nowMs, currentHourOfDay = 8)
        assertEquals("Gmail", morningPlan.heroPromoted.first().app.label)

        // 3. Huffman Entropy: assigns shortest bit code to highest-frequency app & badge ends with 'b'
        val huffPlan = SmartAppOrganizer.buildUnifiedDrawerPlan(apps, AppPromotionAlgorithm.HUFFMAN_ENTROPY, nowMs, currentHourOfDay = 12)
        assertEquals("Telegram", huffPlan.heroPromoted.first().app.label)
        assertTrue(huffPlan.heroPromoted.first().badgeText.endsWith("b"))

        // 4. Frecency + UCB1: recently used Samsung Cal (1h ago) beats stale Maps (10 days ago)
        val ucbScores = SmartAppOrganizer.scoreApps(apps, AppPromotionAlgorithm.FRECENCY_UCB, nowMs, currentHourOfDay = 12)
        val calRank = ucbScores.indexOfFirst { it.app.label == "Samsung Cal" }
        val mapsRank = ucbScores.indexOfFirst { it.app.label == "Maps" }
        assertTrue(calRank < mapsRank)

        assertEquals(AppPromotionAlgorithm.BAYESIAN_DECAY, AppPromotionAlgorithm.fromStored("UNKNOWN"))
        assertEquals(AppPromotionAlgorithm.TIME_CONTEXT_BAYES, AppPromotionAlgorithm.fromStored("TIME_CONTEXT_BAYES"))
    }

    @Test
    fun samsungMyFilesLocalStorageLogicAndCalendarNavDefaultsWorkCleanly() {
        assertEquals(LocalFileKind.FOLDER, LocalStorageLogic.classifyExtension("DCIM", isDirectory = true))
        assertEquals(LocalFileKind.IMAGE, LocalStorageLogic.classifyExtension("photo.JPG", isDirectory = false))
        assertEquals(LocalFileKind.DOCUMENT, LocalStorageLogic.classifyExtension("report.pdf", isDirectory = false))
        assertEquals(LocalFileKind.APK, LocalStorageLogic.classifyExtension("vaultsync.apk", isDirectory = false))
        assertTrue(LocalStorageLogic.formatBytes(2_147_483_648L).contains("GB"))

        val crumbs = LocalStorageLogic.buildBreadcrumbs("/storage/emulated/0", "/storage/emulated/0/Download/Vault")
        assertEquals(listOf("Internal Storage", "Download", "Vault"), crumbs.map { it.label })

        // Calendar is now primary bottom tab with Notes as sub-tab; Clock removed from default dashboard!
        assertEquals("Calendar", PrimarySection.NOTES.label)
        assertEquals(ir.jklqw.vaultsync.ui.navigation.NotesSubTab.CALENDAR, VaultNavState().notesTab)
        assertTrue(OverviewDashboardConfig.defaultConfig().gadgets.none { it.type == GadgetType.CLOCK_CALENDAR })
        assertTrue(OverviewDashboardConfig.defaultConfig().gadgets.any { it.type == GadgetType.SENSOR_SUITE })
    }

    @Test
    fun adaptiveSquareFolderPromotesFrequentAppsFrom3x3ToHeroDirectLaunch() {
        // Case 1: Fresh/unused folder (11 apps, 0 launches) -> UNIFORM_3X3 with 8 icons + overflow 3 (9 slots total)
        val unused = (1..11).map { i -> LauncherAppEntry("com.app.$i", ".Main", "App $i", launchCount = 0) }
        val uniform = SmartAppOrganizer.computeAdaptiveFolderLayout(unused)
        assertEquals(AdaptiveFolderMode.UNIFORM_3X3, uniform.mode)
        assertEquals(0, uniform.promotedHeroes.size)
        assertEquals(8, uniform.secondaryApps.size)
        assertEquals(3, uniform.overflowCount)

        // Case 2: 1 heavily used app -> ONE_HERO_2X2 (1 enlarged hero + 4 mini + overflow)
        val oneUsed = unused.mapIndexed { idx, a -> if (idx == 4) a.copy(launchCount = 5) else a }
        val singleHero = SmartAppOrganizer.computeAdaptiveFolderLayout(oneUsed)
        assertEquals(AdaptiveFolderMode.ONE_HERO_2X2, singleHero.mode)
        assertEquals(listOf("App 5"), singleHero.promotedHeroes.map { it.label })
        assertEquals(4, singleHero.secondaryApps.size)
        assertEquals(6, singleHero.overflowCount)

        // Case 3: 3 heavily used apps -> MULTI_HERO_SPLIT (3 enlarged direct-launch tiles + mini preview cluster)
        val threeUsed = unused.mapIndexed { idx, a ->
            when (idx) {
                1 -> a.copy(launchCount = 12)
                6 -> a.copy(launchCount = 7)
                9 -> a.copy(launchCount = 3)
                else -> a
            }
        }
        val multiHero = SmartAppOrganizer.computeAdaptiveFolderLayout(threeUsed)
        assertEquals(AdaptiveFolderMode.MULTI_HERO_SPLIT, multiHero.mode)
        assertEquals(listOf("App 2", "App 7", "App 10"), multiHero.promotedHeroes.map { it.label })
        assertEquals(3, multiHero.secondaryApps.size)
        assertEquals(5, multiHero.overflowCount)
    }

    @Test
    fun unifiedGraphicalDashboardAndD2IconMappingWorkCleanly() {
        val def = OverviewDashboardConfig.defaultConfig()
        val types = def.gadgets.map { it.type }
        // Default Home uses unified graphical System Monitor & unified graphical Sensors Cockpit (no cluttered duplicates)
        assertTrue(GadgetType.RESOURCE_FIREWALL in types)
        assertTrue(GadgetType.SENSOR_SUITE in types)
        assertEquals(GadgetSize.WIDE, def.gadgets.first { it.type == GadgetType.RESOURCE_FIREWALL }.size)
        assertEquals(GadgetSize.WIDE, def.gadgets.first { it.type == GadgetType.SENSOR_SUITE }.size)
        assertTrue(GadgetType.CLOCK_CALENDAR !in types)
        assertTrue(GadgetType.CPU_MONITOR !in types)
        assertTrue(GadgetType.COMPASS !in types)

        // D2Studio minimalist vector glyph mapping covers all file kinds cleanly
        assertEquals(D2IconGlyph.FOLDER, D2IconGlyph.forLocalKind(LocalFileKind.FOLDER))
        assertEquals(D2IconGlyph.IMAGE, D2IconGlyph.forLocalKind(LocalFileKind.IMAGE))
        assertEquals(D2IconGlyph.VIDEO, D2IconGlyph.forLocalKind(LocalFileKind.VIDEO))
        assertEquals(D2IconGlyph.AUDIO, D2IconGlyph.forLocalKind(LocalFileKind.AUDIO))
        assertEquals(D2IconGlyph.DOCUMENT, D2IconGlyph.forLocalKind(LocalFileKind.DOCUMENT))
        assertEquals(D2IconGlyph.ARCHIVE, D2IconGlyph.forLocalKind(LocalFileKind.ARCHIVE))
        assertEquals(D2IconGlyph.APK_PACKAGE, D2IconGlyph.forLocalKind(LocalFileKind.APK))
        assertEquals(D2IconGlyph.MARKDOWN, D2IconGlyph.forSyncBoardType(SyncBoardDocType.MARKDOWN))
        assertEquals(D2IconGlyph.FILE_GENERIC, D2IconGlyph.forSyncBoardType(SyncBoardDocType.IMPORTED_FILE))
    }

    @Test
    fun stabilizedKaryHuffmanSubtreeNestsLongTailAndPreventsJitterViaHysteresis() {
        val nowMs = 1_798_220_000_000L
        val recent = nowMs - 1_800_000L

        // Create 15 Google apps (forces 9-ary Huffman Level-2 subtree nesting!) + 2 frequent root apps
        val googleApps = (1..15).map { i ->
            LauncherAppEntry(
                packageName = "com.google.app$i",
                activityName = ".Main",
                label = "GoogleApp $i",
                launchCount = if (i == 1) 18 else 0,
                lastLaunchedMs = if (i == 1) recent else 0L
            )
        }
        val telegram = LauncherAppEntry("org.telegram.messenger", ".Tg", "Telegram", launchCount = 45, lastLaunchedMs = recent)
        val allApps = listOf(telegram) + googleApps

        val plan1 = HuffmanSubtreeEngine.buildPlan(allApps, AppPromotionAlgorithm.BAYESIAN_DECAY, StableTreeMemory(), nowMs, 14)
        // Telegram is promoted to Depth-0 Root (1-tap outside all folders)
        assertTrue(plan1.rootDirectApps.any { it.app.label == "Telegram" && it.tapCost == 1 })
        // Google folder has > 9 apps, so 9-ary Huffman creates at least one nested Level-2 SubtreeFolder!
        val googleFolder = plan1.rootSubtrees.first { it.title == "Google" }
        assertTrue(googleFolder.children.any { it is HuffmanTreeNode.SubtreeFolder && it.depth == 2 })
        // Expected tap cost should be well below 2.0 because high-prob apps are 1-tap
        assertTrue(plan1.expectedTapCost < 1.65f)
        assertTrue(plan1.shannonEntropyBits > 0f)

        // Sticky Slot Stability Test: a challenger with only 1.10x probability (below 1.28x SWAP_MARGIN) must NOT steal slot 0!
        val stickyCheck = HuffmanSubtreeEngine.stabilizeOrder(
            items = listOf("A" to 0.30f, "B" to 0.33f),
            previousOrder = listOf("A", "B"),
            keyOf = { it.first },
            probOf = { it.second }
        )
        assertEquals(listOf("A", "B"), stickyCheck.map { it.first })

        // Decisive challenger (1.40x > 1.28x) DOES take slot 0!
        val decisiveCheck = HuffmanSubtreeEngine.stabilizeOrder(
            items = listOf("A" to 0.30f, "B" to 0.42f),
            previousOrder = listOf("A", "B"),
            keyOf = { it.first },
            probOf = { it.second }
        )
        assertEquals(listOf("B", "A"), decisiveCheck.map { it.first })
    }

    @Test
    fun variableScaleInsideFoldersScalesFrequentAppsLargeAndRareAppsCompact() {
        val nowMs = 1_798_220_000_000L
        val recent = nowMs - 1_200_000L
        val apps = listOf(
            LauncherAppEntry("com.google.gm", ".Gm", "Gmail", launchCount = 22, lastLaunchedMs = recent),
            LauncherAppEntry("com.google.maps", ".Maps", "Maps", launchCount = 3, lastLaunchedMs = recent),
            LauncherAppEntry("com.google.docs", ".Docs", "Docs", launchCount = 0, lastLaunchedMs = 0L),
            LauncherAppEntry("com.google.sheets", ".Sheets", "Sheets", launchCount = 0, lastLaunchedMs = 0L),
            LauncherAppEntry("com.google.slides", ".Slides", "Slides", launchCount = 0, lastLaunchedMs = 0L)
        )
        val plan = HuffmanSubtreeEngine.buildPlan(apps, AppPromotionAlgorithm.BAYESIAN_DECAY, StableTreeMemory(), nowMs, 14)
        // Gmail is mirrored in Root AND still remains inside Google folder as a LARGE hero!
        assertTrue(plan.rootDirectApps.any { it.app.label == "Gmail" && it.visualScale == AppVisualScale.LARGE })
        val google = plan.rootSubtrees.first { it.title == "Google" }
        assertTrue(google.directLaunchHeroes.any { it.app.label == "Gmail" && it.visualScale == AppVisualScale.LARGE })
        val mapsLeaf = google.children.filterIsInstance<HuffmanTreeNode.LeafApp>().first { it.app.label == "Maps" }
        assertEquals(AppVisualScale.MEDIUM, mapsLeaf.visualScale)
        val docsLeaf = google.children.filterIsInstance<HuffmanTreeNode.LeafApp>().first { it.app.label == "Docs" }
        assertEquals(AppVisualScale.COMPACT, docsLeaf.visualScale)

        // Home Folder usage scale helper
        assertEquals(AppVisualScale.LARGE, HuffmanSubtreeEngine.resolveScaleForUsage(10, 12))
        assertEquals(AppVisualScale.MEDIUM, HuffmanSubtreeEngine.resolveScaleForUsage(2, 12))
        assertEquals(AppVisualScale.COMPACT, HuffmanSubtreeEngine.resolveScaleForUsage(0, 12))
    }

    @Test
    fun ecosystemIntegrationRegistriesAndEnvelopeMetadataSupportPluggableSwap() {
        val defaultEngine = VaultCryptoRegistry.createEngine()
        assertEquals("PBKDF2-SHA256", defaultEngine.kdf.algorithm)
        assertEquals(600_000, defaultEngine.kdf.iterations)
        assertFalse(defaultEngine.isUnlocked)
        assertFalse(defaultEngine.createNewInstance().isUnlocked)

        // Forward-compatible EncryptedEnvelope defaults preserve v1 compatibility while carrying optional PQC metadata
        val v1Env = EncryptedEnvelope(
            v = 1,
            id = "rec_1",
            namespace = "memoir",
            iv = "AAAA",
            ciphertext = "BBBB",
            updatedAt = "2026-12-31T00:00:00Z"
        )
        assertEquals("AES-256-GCM", v1Env.alg)
        assertEquals("", v1Env.kemCiphertext)
        assertEquals("", v1Env.keyId)

        val pqEnv = v1Env.copy(
            v = 2,
            alg = "ML-KEM-768+X25519+AES-256-GCM",
            kemCiphertext = "KEM_B64",
            keyId = "epoch_1"
        )
        assertEquals("ML-KEM-768+X25519+AES-256-GCM", pqEnv.alg)
        assertEquals("KEM_B64", pqEnv.kemCiphertext)
        assertEquals("epoch_1", pqEnv.keyId)

        assertEquals("/api/v1/blobs", EcosystemEndpointDefaults.DRIVE_BLOBS_PATH)
        assertEquals(DefaultMemoirPayloadMapper, EcosystemIntegrationRegistry.memoirPayloadMapper)
        assertEquals(DefaultSyncBoardPayloadMapper, EcosystemIntegrationRegistry.syncBoardPayloadMapper)
        VaultCryptoRegistry.resetToDefault()
        EcosystemIntegrationRegistry.resetToDefaults()
    }
}

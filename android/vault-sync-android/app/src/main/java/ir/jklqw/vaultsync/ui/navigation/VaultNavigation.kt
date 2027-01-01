package ir.jklqw.vaultsync.ui.navigation

/**
 * 3-Level Navigation State for VaultSync:
 * Level 0: Overview Launcher Home (`activeSection == null`)
 * Level 1: Primary Section (`PHONE`, `MESSAGES`, `NOTES` [Calendar], `DRIVE`)
 * Level 2: Per-Section Sub-Tab displayed inside the Bottom Morphing Island
 */
enum class PrimarySection(val label: String) {
    PHONE("Phone"),
    MESSAGES("Messages"),
    NOTES("Calendar"),
    DRIVE("Drive")
}

enum class PhoneSubTab(val label: String) {
    KEYPAD("Keypad"),
    RECENTS("Recents"),
    CONTACTS("Contacts")
}

enum class MessagesSubTab(val label: String) {
    ALL("All"),
    UNREAD("Unread"),
    ARCHIVED("Archive")
}

enum class NotesSubTab(val label: String) {
    CALENDAR("Calendar"),
    MEMOIR("Notes"),
    BOARD("Board"),
    LINKS("Links")
}

enum class DriveSubTab(val label: String) {
    FILES("My Files"),
    GALLERY("Gallery"),
    SYNC("Sync"),
    STORAGE("Storage")
}

data class VaultNavState(
    val activeSection: PrimarySection? = null,
    val phoneTab: PhoneSubTab = PhoneSubTab.RECENTS,
    val messagesTab: MessagesSubTab = MessagesSubTab.ALL,
    val notesTab: NotesSubTab = NotesSubTab.CALENDAR,
    val driveTab: DriveSubTab = DriveSubTab.FILES
) {
    val isOverview: Boolean
        get() = activeSection == null

    fun openSection(section: PrimarySection): VaultNavState =
        copy(activeSection = section)

    fun selectPhoneTab(tab: PhoneSubTab): VaultNavState =
        copy(activeSection = PrimarySection.PHONE, phoneTab = tab)

    fun selectMessagesTab(tab: MessagesSubTab): VaultNavState =
        copy(activeSection = PrimarySection.MESSAGES, messagesTab = tab)

    fun selectNotesTab(tab: NotesSubTab): VaultNavState =
        copy(activeSection = PrimarySection.NOTES, notesTab = tab)

    fun selectDriveTab(tab: DriveSubTab): VaultNavState =
        copy(activeSection = PrimarySection.DRIVE, driveTab = tab)

    fun returnToOverview(): VaultNavState =
        copy(activeSection = null)

    fun handleBack(): Pair<VaultNavState, Boolean> {
        return if (activeSection != null) {
            returnToOverview() to true
        } else {
            this to false
        }
    }
}

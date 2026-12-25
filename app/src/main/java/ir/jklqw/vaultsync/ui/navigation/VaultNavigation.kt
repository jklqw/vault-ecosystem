package ir.jklqw.vaultsync.ui.navigation

/**
 * 3-Level Navigation State for VaultSync:
 * Level 0: Overview Dashboard (`activeSection == null`)
 * Level 1: Primary Section (`PHONE`, `MESSAGES`, `NOTES`, `DRIVE`)
 * Level 2: Per-Section Sub-Tab displayed inside the Bottom Morphing Island
 */
enum class PrimarySection(val label: String) {
    PHONE("Phone"),
    MESSAGES("Messages"),
    NOTES("Notes"),
    DRIVE("Drive")
}

enum class PhoneSubTab(val label: String) {
    RECENTS("Recents"),
    CONTACTS("Contacts"),
    FAVORITES("Favs"),
    KEYPAD("Keypad")
}

enum class MessagesSubTab(val label: String) {
    ALL("All"),
    SMS("SMS"),
    AI_CHAT("AI"),
    ARCHIVED("Archive")
}

enum class NotesSubTab(val label: String) {
    MEMOIR("Memoir"),
    BOARD("Board"),
    CALENDAR("Calendar"),
    LINKS("Links")
}

enum class DriveSubTab(val label: String) {
    FILES("Files"),
    GALLERY("Gallery"),
    SYNC("Sync"),
    STORAGE("Storage")
}

data class VaultNavState(
    val activeSection: PrimarySection? = null,
    val phoneTab: PhoneSubTab = PhoneSubTab.RECENTS,
    val messagesTab: MessagesSubTab = MessagesSubTab.ALL,
    val notesTab: NotesSubTab = NotesSubTab.MEMOIR,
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

    /**
     * Handles Android system Back navigation.
     * Returns (nextState, consumed).
     */
    fun handleBack(): Pair<VaultNavState, Boolean> {
        return if (activeSection != null) {
            returnToOverview() to true
        } else {
            this to false
        }
    }
}

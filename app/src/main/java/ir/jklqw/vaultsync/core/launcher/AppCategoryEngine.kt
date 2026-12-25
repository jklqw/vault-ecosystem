package ir.jklqw.vaultsync.core.launcher

enum class AppCategory(val label: String) {
    ALL("All"),
    SOCIAL("Social"),
    MEDIA("Media"),
    WORK("Work"),
    TOOLS("Tools"),
    GAMES("Games"),
    SYSTEM("System")
}

/**
 * 100% on-device Smart App Categorizer (0 network, 0 telemetry, JUnit testable).
 * Maps Android's `ApplicationInfo.CATEGORY_*` integer constants + package/label heuristics
 * into clean App Drawer tabs.
 */
object AppCategoryEngine {

    // Mirrors android.content.pm.ApplicationInfo.CATEGORY_* values for pure-Kotlin JUnit tests
    const val ANDROID_CAT_UNDEFINED = -1
    const val ANDROID_CAT_GAME = 0
    const val ANDROID_CAT_AUDIO = 1
    const val ANDROID_CAT_VIDEO = 2
    const val ANDROID_CAT_IMAGE = 3
    const val ANDROID_CAT_SOCIAL = 4
    const val ANDROID_CAT_NEWS = 5
    const val ANDROID_CAT_MAPS = 6
    const val ANDROID_CAT_PRODUCTIVITY = 7

    fun classify(
        packageName: String,
        label: String,
        androidCategory: Int = ANDROID_CAT_UNDEFINED
    ): AppCategory {
        val pkg = packageName.lowercase()
        val lbl = label.lowercase()

        when (androidCategory) {
            ANDROID_CAT_GAME -> return AppCategory.GAMES
            ANDROID_CAT_AUDIO, ANDROID_CAT_VIDEO, ANDROID_CAT_IMAGE -> return AppCategory.MEDIA
            ANDROID_CAT_SOCIAL -> return AppCategory.SOCIAL
            ANDROID_CAT_PRODUCTIVITY -> return AppCategory.WORK
            ANDROID_CAT_MAPS -> return AppCategory.TOOLS
        }

        if (pkg.contains("game") || pkg.contains("supercell") || pkg.contains("chess") || lbl.contains("game")) {
            return AppCategory.GAMES
        }
        if (pkg.contains("whatsapp") || pkg.contains("telegram") || pkg.contains("messenger") ||
            pkg.contains("signal") || pkg.contains("instagram") || pkg.contains("discord") ||
            pkg.contains("twitter") || pkg.contains("reddit") || pkg.contains("social") ||
            pkg.contains("sms") || pkg.contains("mms") || pkg.contains("dialer")
        ) {
            return AppCategory.SOCIAL
        }
        if (pkg.contains("spotify") || pkg.contains("music") || pkg.contains("youtube") ||
            pkg.contains("vlc") || pkg.contains("gallery") || pkg.contains("camera") ||
            pkg.contains("photo") || pkg.contains("podcast") || pkg.contains("media") ||
            pkg.contains("netflix") || pkg.contains("sound")
        ) {
            return AppCategory.MEDIA
        }
        if (pkg.contains("mail") || pkg.contains("gmail") || pkg.contains("docs") ||
            pkg.contains("sheets") || pkg.contains("office") || pkg.contains("calendar") ||
            pkg.contains("notes") || pkg.contains("notion") || pkg.contains("obsidian") ||
            pkg.contains("github") || pkg.contains("slack") || pkg.contains("teams") ||
            pkg.contains("drive") || pkg.contains("pdf") || pkg.contains("termux")
        ) {
            return AppCategory.WORK
        }
        if (pkg.contains("settings") || pkg.contains("systemui") || pkg.contains("vending") ||
            pkg.contains("packageinstaller") || pkg.contains("providers") || lbl == "settings"
        ) {
            return AppCategory.SYSTEM
        }
        return AppCategory.TOOLS
    }

    fun filterByCategory(apps: List<LauncherAppEntry>, category: AppCategory): List<LauncherAppEntry> {
        if (category == AppCategory.ALL) return apps
        return apps.filter { it.category == category }
    }
}

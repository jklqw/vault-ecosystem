package ir.jklqw.vaultsync.core.model

import java.time.LocalDate
import java.time.YearMonth

data class CalendarDayCell(
    val dayKey: String?,
    val dayOfMonth: Int?,
    val isToday: Boolean,
    val eventCount: Int
)

/**
 * Pure Kotlin Workspace helpers (JUnit testable):
 * - Builds 7-column month grids (Monday-start) with event counts per day
 * - Filters bookmarks by tag & query
 * - Extracts lightweight Markdown summary lines for inline preview
 */
object WorkspaceLogic {

    fun buildMonthGrid(
        yearMonth: YearMonth,
        events: List<CalendarVaultEntry>,
        today: LocalDate = LocalDate.now()
    ): List<CalendarDayCell> {
        val countsByDay = events.groupingBy { it.dayKey }.eachCount()
        val firstDay = yearMonth.atDay(1)
        val leadingBlanks = (firstDay.dayOfWeek.value - 1).coerceIn(0, 6) // Mon=0..Sun=6
        val daysInMonth = yearMonth.lengthOfMonth()

        val cells = ArrayList<CalendarDayCell>(leadingBlanks + daysInMonth + 6)
        repeat(leadingBlanks) {
            cells.add(CalendarDayCell(dayKey = null, dayOfMonth = null, isToday = false, eventCount = 0))
        }
        for (d in 1..daysInMonth) {
            val date = yearMonth.atDay(d)
            val key = date.toString()
            cells.add(
                CalendarDayCell(
                    dayKey = key,
                    dayOfMonth = d,
                    isToday = date == today,
                    eventCount = countsByDay[key] ?: 0
                )
            )
        }
        while (cells.size % 7 != 0) {
            cells.add(CalendarDayCell(dayKey = null, dayOfMonth = null, isToday = false, eventCount = 0))
        }
        return cells
    }

    fun eventsForDayOrMonth(
        events: List<CalendarVaultEntry>,
        selectedDayKey: String?,
        yearMonth: YearMonth
    ): List<CalendarVaultEntry> {
        val monthPrefix = "${yearMonth.year}-${yearMonth.monthValue.toString().padStart(2, '0')}"
        return if (!selectedDayKey.isNullOrBlank()) {
            events.filter { it.dayKey == selectedDayKey }.sortedBy { it.startTime }
        } else {
            events.filter { it.dayKey.startsWith(monthPrefix) }.sortedBy { "${it.dayKey} ${it.startTime}" }
        }
    }

    fun collectBookmarkTags(bookmarks: List<BookmarkItem>): List<String> =
        bookmarks.flatMap { it.tags }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedBy { it.lowercase() }

    fun filterBookmarks(
        bookmarks: List<BookmarkItem>,
        selectedTag: String?,
        query: String
    ): List<BookmarkItem> {
        val q = query.trim()
        return bookmarks.filter { b ->
            val tagOk = selectedTag.isNullOrBlank() || b.tags.any { it.equals(selectedTag, ignoreCase = true) }
            val qOk = q.isEmpty() ||
                b.title.contains(q, ignoreCase = true) ||
                b.url.contains(q, ignoreCase = true) ||
                b.tags.any { it.contains(q, ignoreCase = true) }
            tagOk && qOk
        }
    }

    fun renderMarkdownPreviewLines(markdown: String): List<Pair<String, Boolean>> {
        return markdown.lines()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .map { line ->
                when {
                    line.startsWith("### ") -> line.removePrefix("### ") to true
                    line.startsWith("## ") -> line.removePrefix("## ") to true
                    line.startsWith("# ") -> line.removePrefix("# ") to true
                    line.startsWith("- ") || line.startsWith("* ") -> "• ${line.drop(2)}" to false
                    else -> line.replace("**", "") to false
                }
            }
    }
}

package ir.jklqw.vaultsync.modules.calendar

import android.content.Context
import android.provider.CalendarContract
import ir.jklqw.vaultsync.core.crypto.VaultCryptoEngine
import ir.jklqw.vaultsync.core.model.CalendarVaultEntry
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.storage.EncryptedVaultDb
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Syncs Android CalendarContract events into the EXACT JSON schema used by `calendar-vault` (Web):
 * - namespace = "calendar"
 * - drivePrefix = "cal"
 * - domain = "ecosystem:calendar:data:v1"
 * - fields: kind="event", title, description, dayKey ("YYYY-MM-DD"), startTime ("HH:MM"),
 *   endTime ("HH:MM"), allDay, color, tags, memoirLinks
 */
class CalendarSyncCollector(
    private val context: Context,
    private val crypto: VaultCryptoEngine,
    private val db: EncryptedVaultDb
) {
    private val dayFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

    fun collectAndEncrypt(deviceId: String, maxItems: Int = 200): Int {
        var count = 0
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY
        )

        context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            projection,
            "${CalendarContract.Events.DELETED} != 1",
            null,
            "${CalendarContract.Events.DTSTART} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(CalendarContract.Events._ID)
            val titleCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.TITLE)
            val descCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.DESCRIPTION)
            val startCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.DTSTART)
            val endCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.DTEND)
            val allDayCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.ALL_DAY)

            val zone = ZoneId.systemDefault()
            while (cursor.moveToNext() && count < maxItems) {
                val calId = cursor.getLong(idCol)
                val title = cursor.getString(titleCol)?.trim().orEmpty()
                if (title.isEmpty()) continue
                val desc = cursor.getString(descCol).orEmpty()
                val dtStart = cursor.getLong(startCol)
                val dtEnd = cursor.getLong(endCol).let { if (it <= 0L) dtStart + 3600_000L else it }
                val allDay = cursor.getInt(allDayCol) == 1

                val startZdt = Instant.ofEpochMilli(dtStart).atZone(zone)
                val endZdt = Instant.ofEpochMilli(dtEnd).atZone(zone)
                val dayKey = dayFmt.format(startZdt)
                val recordId = "android_cal_$calId"
                val now = Instant.now().toString()

                val payload = JSONObject()
                    .put("id", recordId)
                    .put("kind", "event")
                    .put("title", title)
                    .put("description", desc)
                    .put("dayKey", dayKey)
                    .put("allDay", allDay)
                    .put("startTime", if (allDay) "" else timeFmt.format(startZdt))
                    .put("endTime", if (allDay) "" else timeFmt.format(endZdt))
                    .put("color", "#6366f1")
                    .put("tags", JSONArray().put("android-sync"))
                    .put("memoirLinks", JSONArray())
                    .put("createdAt", now)
                    .put("updatedAt", now)
                    .put("deletedAt", JSONObject.NULL)
                    .put("rev", 1)
                    .put("deviceId", deviceId)

                val env = crypto.encryptJsonEnvelope(
                    domain = SyncModule.CALENDAR.domain,
                    namespace = SyncModule.CALENDAR.namespace,
                    id = recordId,
                    payload = payload,
                    updatedAt = now
                )
                db.putEnvelope(env)
                count += 1
            }
        }
        return count
    }

    fun listEncryptedEvents(): List<CalendarVaultEntry> {
        if (!crypto.isUnlocked) return emptyList()
        return db.getEnvelopesByNamespace(SyncModule.CALENDAR.namespace).mapNotNull { env ->
            try {
                val o = crypto.decryptJsonEnvelope(SyncModule.CALENDAR.domain, env)
                if (!o.isNull("deletedAt") && o.optString("deletedAt").isNotEmpty()) return@mapNotNull null
                if (o.optString("kind", "event") != "event") return@mapNotNull null
                CalendarVaultEntry(
                    id = o.getString("id"),
                    title = o.optString("title"),
                    description = o.optString("description"),
                    dayKey = o.optString("dayKey"),
                    allDay = o.optBoolean("allDay", false),
                    startTime = o.optString("startTime"),
                    endTime = o.optString("endTime"),
                    updatedAt = o.optString("updatedAt"),
                    kind = "event",
                    recurrenceJson = o.optJSONObject("recurrence")?.toString(),
                    memoirLinksJson = o.optJSONArray("memoirLinks")?.toString()
                )
            } catch (_: Exception) {
                null
            }
        }.sortedByDescending { it.dayKey }
    }

    fun listEncryptedTasks(): List<CalendarVaultEntry> {
        if (!crypto.isUnlocked) return emptyList()
        return db.getEnvelopesByNamespace(SyncModule.CALENDAR.namespace).mapNotNull { env ->
            try {
                val o = crypto.decryptJsonEnvelope(SyncModule.CALENDAR.domain, env)
                if (!o.isNull("deletedAt") && o.optString("deletedAt").isNotEmpty()) return@mapNotNull null
                if (o.optString("kind") != "task") return@mapNotNull null
                CalendarVaultEntry(
                    id = o.getString("id"),
                    title = o.optString("title"),
                    description = o.optString("notes", o.optString("description")),
                    dayKey = if (o.isNull("dayKey")) "" else o.optString("dayKey"),
                    allDay = true,
                    startTime = "",
                    endTime = "",
                    updatedAt = o.optString("updatedAt"),
                    kind = "task",
                    completed = o.optBoolean("completed", false),
                    priority = o.optInt("priority", 2),
                    memoirLinksJson = o.optJSONArray("memoirLinks")?.toString()
                )
            } catch (_: Exception) {
                null
            }
        }.sortedByDescending { it.updatedAt }
    }
}

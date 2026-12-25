package ir.jklqw.vaultsync.core.model

import ir.jklqw.vaultsync.ui.navigation.MessagesSubTab
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ScheduledSmsEntry(
    val id: String,
    val address: String,
    val body: String,
    val scheduledAtMs: Long,
    val simSlotLabel: String = "SIM 1",
    val subscriptionId: Int? = null,
    val encryptOnWire: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("address", address)
        .put("body", body)
        .put("scheduledAtMs", scheduledAtMs)
        .put("simSlotLabel", simSlotLabel)
        .put("subscriptionId", subscriptionId ?: JSONObject.NULL)
        .put("encryptOnWire", encryptOnWire)

    companion object {
        fun fromJson(o: JSONObject): ScheduledSmsEntry = ScheduledSmsEntry(
            id = o.optString("id").ifBlank { "sched_${UUID.randomUUID().toString().take(8)}" },
            address = o.optString("address"),
            body = o.optString("body"),
            scheduledAtMs = o.optLong("scheduledAtMs", 0L),
            simSlotLabel = o.optString("simSlotLabel", "SIM 1"),
            subscriptionId = if (o.isNull("subscriptionId")) null else o.optInt("subscriptionId"),
            encryptOnWire = o.optBoolean("encryptOnWire", false)
        )
    }
}

data class MessagesMetaState(
    val pinnedKeys: Set<String> = emptySet(),
    val archivedKeys: Set<String> = emptySet(),
    val unreadKeys: Set<String> = emptySet(),
    val scheduledSms: List<ScheduledSmsEntry> = emptyList()
) {
    fun togglePin(threadKey: String): MessagesMetaState =
        copy(pinnedKeys = if (threadKey in pinnedKeys) pinnedKeys - threadKey else pinnedKeys + threadKey)

    fun toggleArchive(threadKey: String): MessagesMetaState =
        copy(
            archivedKeys = if (threadKey in archivedKeys) archivedKeys - threadKey else archivedKeys + threadKey,
            pinnedKeys = if (threadKey !in archivedKeys) pinnedKeys - threadKey else pinnedKeys
        )

    fun toggleUnread(threadKey: String): MessagesMetaState =
        copy(unreadKeys = if (threadKey in unreadKeys) unreadKeys - threadKey else unreadKeys + threadKey)

    fun markRead(threadKey: String): MessagesMetaState =
        if (threadKey in unreadKeys) copy(unreadKeys = unreadKeys - threadKey) else this

    fun addScheduled(entry: ScheduledSmsEntry): MessagesMetaState =
        copy(scheduledSms = (scheduledSms + entry).sortedBy { it.scheduledAtMs })

    fun removeScheduled(id: String): MessagesMetaState =
        copy(scheduledSms = scheduledSms.filterNot { it.id == id })

    fun toJsonString(): String {
        val schedArr = JSONArray()
        scheduledSms.forEach { schedArr.put(it.toJson()) }
        return JSONObject()
            .put("pinnedKeys", JSONArray(pinnedKeys.toList()))
            .put("archivedKeys", JSONArray(archivedKeys.toList()))
            .put("unreadKeys", JSONArray(unreadKeys.toList()))
            .put("scheduledSms", schedArr)
            .toString()
    }

    companion object {
        fun fromJsonString(raw: String?): MessagesMetaState {
            if (raw.isNullOrBlank()) return MessagesMetaState()
            return try {
                val root = JSONObject(raw)
                val schedArr = root.optJSONArray("scheduledSms") ?: JSONArray()
                val schedList = ArrayList<ScheduledSmsEntry>(schedArr.length())
                for (i in 0 until schedArr.length()) {
                    schedList.add(ScheduledSmsEntry.fromJson(schedArr.getJSONObject(i)))
                }
                MessagesMetaState(
                    pinnedKeys = root.optJSONArray("pinnedKeys")?.toStringList()?.toSet() ?: emptySet(),
                    archivedKeys = root.optJSONArray("archivedKeys")?.toStringList()?.toSet() ?: emptySet(),
                    unreadKeys = root.optJSONArray("unreadKeys")?.toStringList()?.toSet() ?: emptySet(),
                    scheduledSms = schedList
                )
            } catch (_: Exception) {
                MessagesMetaState()
            }
        }
    }
}

/**
 * Pure Kotlin FossifyOrg/Messages-inspired logic (JUnit testable):
 * - English & Persian OTP / Dynamic Password extractor for one-tap copy
 * - Pinned-first sorting + Archived isolation + SMS / AI Chat filtering
 */
object MessagesFossifyLogic {

    private val otpKeywordRegex = Regex(
        "(?i)(?:otp|code|verify|verification|passcode|pin|login|auth|کد|رمز|تایید|تأیید|ورود|پویا|یکبار\\s*مصرف)"
    )
    private val prefixedOtpRegex = Regex("\\b[A-Z]{1,3}-(\\d{4,8})\\b")
    private val digitRunRegex = Regex("(?<!\\d)(\\d{4,8})(?!\\d)")

    fun normalizePersianDigits(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val mapped = when (ch) {
                in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    /**
     * Extracts a 4-8 digit OTP code from English or Persian verification SMS text.
     * Returns null when the message does not look like an OTP/verification code.
     */
    fun extractOtpCode(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        val normalized = normalizePersianDigits(rawBody)

        prefixedOtpRegex.find(normalized)?.let { m ->
            return m.groupValues[1]
        }

        if (!otpKeywordRegex.containsMatchIn(normalized)) return null

        val candidates = digitRunRegex.findAll(normalized).map { it.groupValues[1] }.toList()
        // Prefer 5-6 digit codes typical of banking/login OTPs, otherwise first 4-8 digit match
        return candidates.firstOrNull { it.length in 5..6 } ?: candidates.firstOrNull()
    }

    fun filterAndSortThreads(
        threads: List<MessengerThreadItem>,
        meta: MessagesMetaState,
        subTab: MessagesSubTab,
        query: String
    ): List<MessengerThreadItem> {
        val scoped = when (subTab) {
            MessagesSubTab.ARCHIVED -> threads.filter { it.threadKey in meta.archivedKeys }
            MessagesSubTab.ALL -> threads.filter { it.threadKey !in meta.archivedKeys }
            MessagesSubTab.SMS -> threads.filter {
                it is MessengerThreadItem.SmsThread && it.threadKey !in meta.archivedKeys
            }
            MessagesSubTab.AI_CHAT -> threads.filter {
                it is MessengerThreadItem.AiThread && it.threadKey !in meta.archivedKeys
            }
        }

        val q = query.trim()
        val matched = if (q.isEmpty()) scoped else scoped.filter {
            it.title.contains(q, ignoreCase = true) || it.preview.contains(q, ignoreCase = true)
        }

        return matched.sortedWith(
            compareByDescending<MessengerThreadItem> { it.threadKey in meta.pinnedKeys }
                .thenByDescending { it.lastTimestampMs }
        )
    }
}

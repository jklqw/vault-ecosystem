package ir.jklqw.vaultsync.ui.screens.phone

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.CallFilterType
import ir.jklqw.vaultsync.core.model.CallVaultEntry
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.core.model.GroupedCallEntry
import ir.jklqw.vaultsync.core.model.PhoneFossifyLogic
import ir.jklqw.vaultsync.modules.calls.T9Matcher
import ir.jklqw.vaultsync.ui.screens.EmptyOneUiCard
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun LazyListScope.phoneRecentsContent(
    calls: List<CallVaultEntry>,
    contacts: List<ContactVaultEntry>,
    filter: CallFilterType,
    query: String,
    onSelectFilter: (CallFilterType) -> Unit,
    onPlaceCall: (String) -> Unit,
    onOpenDetail: (PhoneDetailTarget) -> Unit
) {
    val dateGroupFmt = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
    val timeFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

    item {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CallFilterType.entries.forEach { f ->
                val active = f == filter
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardSurface)
                        .border(1.dp, if (active) OneUiColors.IslandBorder else OneUiColors.Hairline, RoundedCornerShape(14.dp))
                        .clickable { onSelectFilter(f) }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = f.label,
                        color = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }

    val filtered = PhoneFossifyLogic.filterCalls(calls, filter, query)
    if (filtered.isEmpty()) {
        item {
            EmptyOneUiCard(
                title = "No matching calls",
                subtitle = "Calls are encrypted and synced automatically when call log permission is granted."
            )
        }
        return
    }

    val today = LocalDate.now()
    val byDay = filtered.groupBy { entry ->
        if (entry.timestampMs > 0L) {
            val d = Instant.ofEpochMilli(entry.timestampMs).atZone(ZoneId.systemDefault()).toLocalDate()
            when (d) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> dateGroupFmt.format(d)
            }
        } else "Recent"
    }

    byDay.forEach { (dateLabel, entries) ->
        val collapsed = PhoneFossifyLogic.groupConsecutiveCalls(entries)
        item {
            Text(
                text = dateLabel,
                color = OneUiColors.TextSecondary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 2.dp)
            )
        }
        item {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = OneUiColors.CardSurface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    collapsed.forEachIndexed { idx, group ->
                        val call = group.representative
                        val timeLabel = if (call.timestampMs > 0L) {
                            timeFmt.format(Instant.ofEpochMilli(call.timestampMs).atZone(ZoneId.systemDefault()))
                        } else ""
                        GroupedCallRow(
                            group = group,
                            timeLabel = timeLabel,
                            onCallClick = { onPlaceCall(call.number) },
                            onInfoClick = {
                                val key = PhoneFossifyLogic.normalizePhoneKey(call.number)
                                val matched = contacts.firstOrNull { c ->
                                    c.phones.any { PhoneFossifyLogic.normalizePhoneKey(it) == key }
                                }
                                onOpenDetail(
                                    PhoneDetailTarget(
                                        contactId = matched?.id,
                                        displayName = matched?.displayName ?: call.displayName.ifBlank { call.number },
                                        phones = matched?.phones ?: listOf(call.number),
                                        emails = matched?.emails ?: emptyList()
                                    )
                                )
                            }
                        )
                        if (idx < collapsed.lastIndex) {
                            HorizontalDivider(
                                color = OneUiColors.Hairline,
                                modifier = Modifier.padding(start = 66.dp, end = 16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupedCallRow(
    group: GroupedCallEntry,
    timeLabel: String,
    onCallClick: () -> Unit,
    onInfoClick: () -> Unit
) {
    val call = group.representative
    val label = call.displayName.ifBlank { call.number }
    val avatarColor = remember(label) { phoneAvatarColor(label) }
    val initial = remember(label) { label.trim().firstOrNull()?.uppercase() ?: "#" }
    val (arrow, arrowColor, isMissed) = when (call.callType) {
        "OUTGOING" -> Triple("↗", OneUiColors.CallOutgoingGreen, false)
        "MISSED", "REJECTED" -> Triple("↙", OneUiColors.CallMissedRed, true)
        else -> Triple("↙", OneUiColors.CallIncomingGray, false)
    }
    val durStr = remember(call.durationSec) { PhoneFossifyLogic.formatCallDuration(call.durationSec) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCallClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(avatarColor.copy(alpha = 0.22f))
                .clickable(onClick = onInfoClick),
            contentAlignment = Alignment.Center
        ) {
            Text(initial, color = avatarColor, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = label,
                    color = if (isMissed) OneUiColors.CallMissedRed else OneUiColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (group.count > 1) {
                    Text(
                        text = "(${group.count})",
                        color = if (isMissed) OneUiColors.CallMissedRed else OneUiColors.TextSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(arrow, color = arrowColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = buildString {
                        if (call.displayName.isNotBlank()) append(call.number)
                        else append(call.callType.lowercase().replaceFirstChar { it.uppercase() })
                        if (durStr.isNotBlank()) append(" • $durStr")
                    },
                    color = OneUiColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(timeLabel, color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
            Text(
                text = "Info",
                color = OneUiColors.SimBlue,
                fontSize = 11.sp,
                modifier = Modifier
                    .clickable(onClick = onInfoClick)
                    .padding(top = 2.dp)
            )
        }
    }
}

internal fun LazyListScope.phoneContactsContent(
    contacts: List<ContactVaultEntry>,
    favoriteIds: Set<String>,
    query: String,
    onExportVCard: () -> Unit,
    onPlaceCall: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenDetail: (PhoneDetailTarget) -> Unit
) {
    val filtered = contacts.filter {
        query.isBlank() ||
            it.displayName.contains(query, ignoreCase = true) ||
            it.phones.any { p -> p.contains(query, ignoreCase = true) }
    }

    item {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("${filtered.size} encrypted contacts", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
            TextButton(onClick = onExportVCard) {
                Text("Export .vcf", color = OneUiColors.SimBlue, fontSize = 12.5.sp)
            }
        }
    }

    if (filtered.isEmpty()) {
        item {
            EmptyOneUiCard(
                title = "No contacts found",
                subtitle = "Contacts are encrypted and synced automatically once contact permission is granted."
            )
        }
        return
    }

    val grouped = PhoneFossifyLogic.groupContactsAlphabetically(filtered)
    grouped.forEach { (letter, list) ->
        item {
            Text(
                text = letter,
                color = OneUiColors.SimBlue,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 12.dp, top = 2.dp)
            )
        }
        item {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = OneUiColors.CardSurface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    list.forEachIndexed { idx, c ->
                        val color = phoneAvatarColor(c.displayName)
                        val initial = c.displayName.trim().firstOrNull()?.uppercase() ?: "?"
                        val isFav = c.id in favoriteIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onOpenDetail(PhoneDetailTarget(c.id, c.displayName, c.phones, c.emails))
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(color.copy(alpha = 0.22f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(initial, color = color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    c.displayName,
                                    color = OneUiColors.TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    c.phones.firstOrNull() ?: c.emails.firstOrNull().orEmpty(),
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable { onToggleFavorite(c.id) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isFav) "★" else "☆",
                                    color = if (isFav) Color(0xFFF59E0B) else OneUiColors.TextSecondary,
                                    fontSize = 16.sp
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable { c.phones.firstOrNull()?.let(onPlaceCall) },
                                contentAlignment = Alignment.Center
                            ) {
                                PhoneCallSmallIcon(color = OneUiColors.CallOutgoingGreen, size = 18.dp)
                            }
                        }
                        if (idx < list.lastIndex) {
                            HorizontalDivider(
                                color = OneUiColors.Hairline,
                                modifier = Modifier.padding(start = 66.dp, end = 16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun LazyListScope.phoneFavoritesContent(
    contacts: List<ContactVaultEntry>,
    favoriteIds: Set<String>,
    onPlaceCall: (String) -> Unit,
    onMessageNumber: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenDetail: (PhoneDetailTarget) -> Unit
) {
    val favorites = contacts.filter { it.id in favoriteIds }.sortedBy { it.displayName.lowercase() }

    if (favorites.isEmpty()) {
        item {
            EmptyOneUiCard(
                title = "No speed-dial favorites yet",
                subtitle = "Star any contact in the Contacts tab to pin them here for 1-tap calling and messaging."
            )
        }
        if (contacts.isNotEmpty()) {
            item {
                Text(
                    "Quick Pin Contacts",
                    color = OneUiColors.TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = OneUiColors.CardSurface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        contacts.take(6).forEachIndexed { idx, c ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onToggleFavorite(c.id) }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(c.displayName, color = OneUiColors.TextPrimary, fontSize = 14.sp)
                                Text("☆ Pin", color = Color(0xFFF59E0B), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (idx < minOf(contacts.size, 6) - 1) {
                                HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val rows = favorites.chunked(2)
    rows.forEach { pair ->
        item(key = "fav_${pair.joinToString { it.id }}") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                pair.forEach { c ->
                    val color = phoneAvatarColor(c.displayName)
                    val initial = c.displayName.trim().firstOrNull()?.uppercase() ?: "?"
                    val phone = c.phones.firstOrNull().orEmpty()
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(24.dp))
                            .background(OneUiColors.CardSurface)
                            .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(24.dp))
                            .clickable { onOpenDetail(PhoneDetailTarget(c.id, c.displayName, c.phones, c.emails)) }
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(color.copy(alpha = 0.24f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(initial, color = color, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            c.displayName,
                            color = OneUiColors.TextPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(OneUiColors.CallOutgoingGreen.copy(alpha = 0.20f))
                                    .clickable(enabled = phone.isNotBlank()) { onPlaceCall(phone) }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Call", color = OneUiColors.CallOutgoingGreen, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(OneUiColors.SimBlue.copy(alpha = 0.20f))
                                    .clickable(enabled = phone.isNotBlank()) { onMessageNumber(phone) }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("SMS", color = OneUiColors.SimBlue, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PhoneKeypadView(
    dialInput: String,
    contacts: List<ContactVaultEntry>,
    onDialInputChange: (String) -> Unit,
    onPlaceCall: (String) -> Unit,
    onMessageNumber: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val t9Matches = remember(dialInput, contacts) {
            T9Matcher.filterContacts(contacts, dialInput)
        }
        if (t9Matches.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = OneUiColors.CardSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                Column {
                    t9Matches.take(3).forEachIndexed { idx, matched ->
                        val num = matched.phones.firstOrNull().orEmpty()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { if (num.isNotBlank()) onPlaceCall(num) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(matched.displayName, color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(num, color = OneUiColors.CallOutgoingGreen, fontSize = 13.sp)
                        }
                        if (idx < minOf(t9Matches.size, 3) - 1) {
                            HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = dialInput,
                fontSize = 32.sp,
                color = OneUiColors.TextPrimary,
                maxLines = 1,
                textAlign = TextAlign.Center
            )
        }

        Spacer(Modifier.height(10.dp))

        val keypadRows = listOf(
            listOf("1" to "", "2" to "ABC", "3" to "DEF"),
            listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
            listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
            listOf("*" to "", "0" to "+", "#" to "")
        )

        keypadRows.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                row.forEach { (digit, letters) ->
                    Box(
                        modifier = Modifier
                            .size(width = 88.dp, height = 64.dp)
                            .clip(RoundedCornerShape(32.dp))
                            .combinedClickable(
                                onClick = { onDialInputChange(dialInput + digit) },
                                onLongClick = { if (digit == "0") onDialInputChange("$dialInput+") }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(digit, fontSize = 29.sp, color = OneUiColors.TextPrimary, lineHeight = 31.sp)
                            if (letters.isNotEmpty()) {
                                Text(letters, fontSize = 10.sp, color = OneUiColors.TextSecondary, letterSpacing = 1.sp)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp)
        ) {
            if (dialInput.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(RoundedCornerShape(16.dp))
                        .background(OneUiColors.SimBlue.copy(alpha = 0.20f))
                        .clickable { onMessageNumber(dialInput) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("SMS", color = OneUiColors.SimBlue, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(66.dp)
                    .clip(CircleShape)
                    .background(OneUiColors.CallOutgoingGreen)
                    .clickable { if (dialInput.isNotBlank()) onPlaceCall(dialInput) },
                contentAlignment = Alignment.Center
            ) {
                PhoneCallSmallIcon(color = Color.White, size = 26.dp)
            }

            if (dialInput.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(52.dp)
                        .clip(CircleShape)
                        .combinedClickable(
                            onClick = { onDialInputChange(dialInput.dropLast(1)) },
                            onLongClick = { onDialInputChange("") }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text("⌫", fontSize = 22.sp, color = OneUiColors.TextSecondary)
                }
            }
        }
    }
}

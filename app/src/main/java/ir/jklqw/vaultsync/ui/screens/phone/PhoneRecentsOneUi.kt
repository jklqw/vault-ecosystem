package ir.jklqw.vaultsync.ui.screens.phone

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.CallFilterType
import ir.jklqw.vaultsync.core.model.CallVaultEntry
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.core.model.GroupedCallEntry
import ir.jklqw.vaultsync.core.model.PhoneFossifyLogic
import ir.jklqw.vaultsync.ui.screens.EmptyOneUiCard
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Samsung One UI 7 Recents List:
 * - Date-grouped rounded cards ("Today", "Yesterday", "Friday, 25 December")
 * - Consecutive call collapsing with count badge ("Ali (3)")
 * - Signature One UI inline expandable drawer on tap: Call | Message | Copy | Info
 * - Samsung swipe gestures: Swipe right -> instant Call (green); Swipe left -> Message (blue)
 */
internal fun LazyListScope.phoneRecentsOneUiContent(
    calls: List<CallVaultEntry>,
    contacts: List<ContactVaultEntry>,
    filter: CallFilterType,
    query: String,
    expandedCallId: String?,
    onToggleExpand: (String) -> Unit,
    onSelectFilter: (CallFilterType) -> Unit,
    onPlaceCall: (String) -> Unit,
    onMessageNumber: (String) -> Unit,
    onOpenDetail: (PhoneDetailTarget) -> Unit,
    onCopied: (String) -> Unit
) {
    val dateGroupFmt = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
    val timeFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

    // Filter chips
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
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardSurface)
                        .border(1.dp, if (active) OneUiColors.IslandBorder else OneUiColors.Hairline, RoundedCornerShape(16.dp))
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
                title = "No recent calls",
                subtitle = "Swipe right to call or left to message once call logs are synced."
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
                modifier = Modifier.padding(start = 14.dp, top = 4.dp, bottom = 2.dp)
            )
        }
        item {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = OneUiColors.CardSurface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    collapsed.forEachIndexed { idx, group ->
                        val call = group.representative
                        val timeLabel = if (call.timestampMs > 0L) {
                            timeFmt.format(Instant.ofEpochMilli(call.timestampMs).atZone(ZoneId.systemDefault()))
                        } else ""
                        OneUiExpandableCallRow(
                            group = group,
                            timeLabel = timeLabel,
                            expanded = expandedCallId == call.id,
                            onTapRow = { onToggleExpand(call.id) },
                            onPlaceCall = { onPlaceCall(call.number) },
                            onMessage = { onMessageNumber(call.number) },
                            onOpenInfo = {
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
                            },
                            onCopied = onCopied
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
private fun OneUiExpandableCallRow(
    group: GroupedCallEntry,
    timeLabel: String,
    expanded: Boolean,
    onTapRow: () -> Unit,
    onPlaceCall: () -> Unit,
    onMessage: () -> Unit,
    onOpenInfo: () -> Unit,
    onCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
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

    var swipeOffset by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                when {
                    swipeOffset > 28f -> OneUiColors.CallOutgoingGreen.copy(alpha = 0.22f)
                    swipeOffset < -28f -> OneUiColors.SimBlue.copy(alpha = 0.22f)
                    else -> Color.Transparent
                }
            )
    ) {
        if (swipeOffset > 28f) {
            Text(
                text = "Call →",
                color = OneUiColors.CallOutgoingGreen,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 18.dp)
            )
        } else if (swipeOffset < -28f) {
            Text(
                text = "← Message",
                color = OneUiColors.SimBlue,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 18.dp)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(swipeOffset.roundToInt(), 0) }
                .background(if (expanded) OneUiColors.CardElevated.copy(alpha = 0.65f) else OneUiColors.CardSurface)
                .pointerInput(call.id) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (swipeOffset > 105f) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onPlaceCall()
                            } else if (swipeOffset < -105f) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onMessage()
                            }
                            swipeOffset = 0f
                        },
                        onDragCancel = { swipeOffset = 0f },
                        onHorizontalDrag = { _, dragAmount ->
                            swipeOffset = (swipeOffset + dragAmount).coerceIn(-160f, 160f)
                        }
                    )
                }
                .clickable(onClick = onTapRow)
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(avatarColor.copy(alpha = 0.22f)),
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
                            fontSize = 15.5.sp,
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
                                append("Mobile")
                                if (durStr.isNotBlank()) append(" • $durStr")
                            },
                            color = OneUiColors.TextSecondary,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }
                Text(timeLabel, color = OneUiColors.TextSecondary, fontSize = 12.sp)
            }

            // Signature Samsung One UI inline expandable drawer
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    Text(
                        text = "${call.number}${if (durStr.isNotBlank()) "  •  Duration $durStr" else ""}",
                        color = OneUiColors.TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(start = 52.dp, bottom = 10.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        OneUiCircleAction("Call", OneUiColors.CallOutgoingGreen, Color.White, onClick = onPlaceCall) {
                            PhoneCallSmallIcon(it, 18.dp)
                        }
                        OneUiCircleAction("Message", OneUiColors.SimBlue, Color.White, onClick = onMessage) {
                            PhoneMsgTinyIcon(it, 18.dp)
                        }
                        OneUiCircleAction("Copy", OneUiColors.CardElevated, OneUiColors.TextPrimary, onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Phone", call.number))
                            onCopied("Copied ${call.number}")
                        }) {
                            Text("⧉", color = it, fontSize = 16.sp)
                        }
                        OneUiCircleAction("Info", OneUiColors.CardElevated, OneUiColors.TextPrimary, onClick = onOpenInfo) {
                            PhoneInfoCircleIcon(it, 18.dp)
                        }
                    }
                }
            }
        }
    }
}

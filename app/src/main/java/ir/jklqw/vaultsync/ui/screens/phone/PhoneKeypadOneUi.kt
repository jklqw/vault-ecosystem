package ir.jklqw.vaultsync.ui.screens.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.CallVaultEntry
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.core.model.PhoneFossifyLogic
import ir.jklqw.vaultsync.modules.calls.T9Matcher
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Samsung One UI 7 Keypad Screen with Live Recent Calls Above Dialpad:
 * - Upper scrollable pane shows Recent Calls (grouped, 1-tap to call, quick SMS/fill) when dial input is empty
 * - As soon as digits are typed, upper pane switches to Live T9 contact matches (English + Persian)
 * - "+ Add to contacts" pill for unknown numbers
 * - Long-press 0 for "+", long-press 2..9 for Speed Dial, long-press backspace to clear
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhoneKeypadOneUi(
    dialInput: String,
    contacts: List<ContactVaultEntry>,
    recentCalls: List<CallVaultEntry> = emptyList(),
    speedDials: Map<String, String>,
    onDialInputChange: (String) -> Unit,
    onPlaceCall: (String) -> Unit,
    onMessageNumber: (String) -> Unit,
    onOpenAddContact: (String) -> Unit,
    onOpenSpeedDialAssign: (digit: String) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var showAllMatches by remember { mutableStateOf(false) }

    val timeFmt = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH) }
    val groupedRecents = remember(recentCalls) {
        PhoneFossifyLogic.groupConsecutiveCalls(recentCalls).take(12)
    }

    val t9Matches = remember(dialInput, contacts) {
        T9Matcher.filterContacts(contacts, dialInput)
    }

    val formattedDial = remember(dialInput) {
        PhoneFossifyLogic.formatDialNumberDisplay(dialInput)
    }
    val dialFontSize = when {
        dialInput.length >= 15 -> 22.sp
        dialInput.length >= 11 -> 28.sp
        else -> 34.sp
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(bottom = 92.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Upper Pane: Recent Calls (when idle) OR Live T9 Matches (when dialing)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 6.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            if (dialInput.isEmpty()) {
                if (groupedRecents.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Recent calls", color = OneUiColors.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(2.dp))
                        Text("Dial a number or sync call history to see recents here.", color = OneUiColors.TextSecondary.copy(alpha = 0.7f), fontSize = 11.5.sp)
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = OneUiColors.CardSurface,
                        modifier = Modifier
                            .fillMaxSize()
                            .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(24.dp))
                    ) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 6.dp)
                        ) {
                            item(key = "kp_recents_hdr") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Recent Calls",
                                        color = OneUiColors.TextSecondary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Tap to call • Long-press to edit",
                                        color = OneUiColors.TextSecondary.copy(alpha = 0.75f),
                                        fontSize = 10.sp
                                    )
                                }
                            }

                            itemsIndexed(groupedRecents, key = { _, g -> g.representative.id }) { idx, group ->
                                val call = group.representative
                                val label = call.displayName.ifBlank { call.number }
                                val avatarColor = remember(label) { phoneAvatarColor(label) }
                                val initial = remember(label) { label.trim().firstOrNull()?.uppercase() ?: "#" }
                                val (arrow, arrowColor, isMissed) = when (call.callType) {
                                    "OUTGOING" -> Triple("↗", OneUiColors.CallOutgoingGreen, false)
                                    "MISSED", "REJECTED" -> Triple("↙", OneUiColors.CallMissedRed, true)
                                    else -> Triple("↙", OneUiColors.CallIncomingGray, false)
                                }
                                val timeStr = if (call.timestampMs > 0L) {
                                    timeFmt.format(Instant.ofEpochMilli(call.timestampMs).atZone(ZoneId.systemDefault()))
                                } else ""

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .combinedClickable(
                                            onClick = { onPlaceCall(call.number) },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onDialInputChange(call.number)
                                            }
                                        )
                                        .padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(avatarColor.copy(alpha = 0.22f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(initial, color = avatarColor, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                text = label,
                                                color = if (isMissed) OneUiColors.CallMissedRed else OneUiColors.TextPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (group.count > 1) {
                                                Text(
                                                    text = "(${group.count})",
                                                    color = if (isMissed) OneUiColors.CallMissedRed else OneUiColors.TextSecondary,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            Text(arrow, color = arrowColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            Text(
                                                text = if (call.displayName.isNotBlank()) call.number else "Mobile",
                                                color = OneUiColors.TextSecondary,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Text(timeStr, color = OneUiColors.TextSecondary, fontSize = 11.sp)
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(OneUiColors.SimBlue.copy(alpha = 0.16f))
                                            .clickable { onMessageNumber(call.number) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        PhoneMsgTinyIcon(OneUiColors.SimBlue, 14.dp)
                                    }
                                }

                                if (idx < groupedRecents.lastIndex) {
                                    HorizontalDivider(
                                        color = OneUiColors.Hairline,
                                        modifier = Modifier.padding(start = 58.dp, end = 14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // Active Dialing Mode: Live T9 matches + "+ Add to contacts" + large dialed number
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    AnimatedVisibility(visible = t9Matches.isNotEmpty()) {
                        val top = t9Matches.first()
                        val topNum = top.phones.firstOrNull().orEmpty()
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp)
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { if (topNum.isNotBlank()) onPlaceCall(topNum) }
                                        .padding(horizontal = 16.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            top.displayName,
                                            color = OneUiColors.TextPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(topNum, color = OneUiColors.CallOutgoingGreen, fontSize = 12.sp)
                                    }
                                    if (t9Matches.size > 1) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(OneUiColors.CardElevated)
                                                .clickable { showAllMatches = !showAllMatches }
                                                .padding(horizontal = 9.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = if (showAllMatches) "Hide" else "+${t9Matches.size - 1}",
                                                color = OneUiColors.SimBlue,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }

                                if (showAllMatches && t9Matches.size > 1) {
                                    t9Matches.drop(1).take(3).forEach { m ->
                                        val num = m.phones.firstOrNull().orEmpty()
                                        HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { if (num.isNotBlank()) onPlaceCall(num) }
                                                .padding(horizontal = 16.dp, vertical = 9.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(m.displayName, color = OneUiColors.TextPrimary, fontSize = 13.5.sp)
                                            Text(num, color = OneUiColors.TextSecondary, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = dialInput.length >= 3 && t9Matches.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .padding(bottom = 6.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(OneUiColors.CardSurface)
                                .clickable { onOpenAddContact(dialInput) }
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text("+ Add to contacts", color = OneUiColors.CallOutgoingGreen, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = formattedDial,
                            fontSize = dialFontSize,
                            fontWeight = FontWeight.Normal,
                            color = OneUiColors.TextPrimary,
                            maxLines = 1,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Clean borderless Samsung One UI 3×4 Keypad
        val keypadRows = listOf(
            listOf("1" to "∞", "2" to "ABC", "3" to "DEF"),
            listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
            listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
            listOf("*" to "", "0" to "+", "#" to "")
        )

        keypadRows.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                row.forEach { (digit, letters) ->
                    val hasSpeedDial = digit in speedDials
                    Box(
                        modifier = Modifier
                            .size(width = 88.dp, height = 58.dp)
                            .clip(RoundedCornerShape(30.dp))
                            .combinedClickable(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDialInputChange(dialInput + digit)
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    when {
                                        digit == "0" -> onDialInputChange("$dialInput+")
                                        digit.length == 1 && digit[0] in '2'..'9' -> {
                                            val target = PhoneFossifyLogic.resolveSpeedDial(digit, speedDials)
                                            if (target != null) onPlaceCall(target)
                                            else onOpenSpeedDialAssign(digit)
                                        }
                                    }
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = digit,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Normal,
                                color = OneUiColors.TextPrimary,
                                lineHeight = 30.sp
                            )
                            if (letters.isNotEmpty()) {
                                Text(
                                    text = letters,
                                    fontSize = 9.5.sp,
                                    color = if (hasSpeedDial) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                                    letterSpacing = 1.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Samsung One UI bottom dial bar: Left = Message, Center = Green Call FAB, Right = Backspace
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp)
        ) {
            if (dialInput.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(OneUiColors.CardSurface)
                        .clickable { onMessageNumber(dialInput) },
                    contentAlignment = Alignment.Center
                ) {
                    PhoneMsgTinyIcon(color = OneUiColors.SimBlue, size = 19.dp)
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(OneUiColors.CallOutgoingGreen)
                    .clickable {
                        if (dialInput.isNotBlank()) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onPlaceCall(dialInput)
                        } else {
                            // Pressing Call with empty input redials the most recent call!
                            groupedRecents.firstOrNull()?.representative?.number?.let { lastNum ->
                                onDialInputChange(lastNum)
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                PhoneCallSmallIcon(color = Color.White, size = 26.dp)
            }

            if (dialInput.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(48.dp)
                        .clip(CircleShape)
                        .combinedClickable(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDialInputChange(dialInput.dropLast(1))
                            },
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onDialInputChange("")
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text("⌫", fontSize = 22.sp, color = OneUiColors.TextSecondary)
                }
            }
        }
    }
}

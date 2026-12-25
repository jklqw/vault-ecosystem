package ir.jklqw.vaultsync.ui.screens.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.core.model.PhoneFossifyLogic
import ir.jklqw.vaultsync.modules.calls.T9Matcher
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * Samsung One UI 7 Keypad Screen:
 * - Spacious upper display pushing the 3x4 keypad into thumb reach
 * - Live T9 suggestion bar (English + Persian) with expandable results count
 * - "+ Add to contacts" & "Message" quick action pills when dialing
 * - Long-press 0 for "+", long-press 2..9 for Speed Dial, long-press backspace to clear
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhoneKeypadOneUi(
    dialInput: String,
    contacts: List<ContactVaultEntry>,
    speedDials: Map<String, String>,
    onDialInputChange: (String) -> Unit,
    onPlaceCall: (String) -> Unit,
    onMessageNumber: (String) -> Unit,
    onOpenAddContact: (String) -> Unit,
    onOpenSpeedDialAssign: (digit: String) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var showAllMatches by remember { mutableStateOf(false) }

    val t9Matches = remember(dialInput, contacts) {
        T9Matcher.filterContacts(contacts, dialInput)
    }

    val formattedDial = remember(dialInput) {
        PhoneFossifyLogic.formatDialNumberDisplay(dialInput)
    }
    val dialFontSize = when {
        dialInput.length >= 15 -> 24.sp
        dialInput.length >= 11 -> 30.sp
        else -> 36.sp
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(bottom = 96.dp),
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Live T9 match card above dialed number (Samsung One UI pattern)
        AnimatedVisibility(visible = t9Matches.isNotEmpty()) {
            val top = t9Matches.first()
            val topNum = top.phones.firstOrNull().orEmpty()
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = OneUiColors.CardSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { if (topNum.isNotBlank()) onPlaceCall(topNum) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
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
                            Text(topNum, color = OneUiColors.CallOutgoingGreen, fontSize = 12.5.sp)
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
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(m.displayName, color = OneUiColors.TextPrimary, fontSize = 14.sp)
                                Text(num, color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                            }
                        }
                    }
                }
            }
        }

        // "+ Add to contacts" pill when dialing a new number (Samsung One UI signature)
        AnimatedVisibility(visible = dialInput.length >= 3 && t9Matches.isEmpty()) {
            Row(
                modifier = Modifier.padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(OneUiColors.CardSurface)
                        .clickable { onOpenAddContact(dialInput) }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text("+ Add to contacts", color = OneUiColors.CallOutgoingGreen, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // Big clean One UI number display
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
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

        Spacer(Modifier.height(10.dp))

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
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                row.forEach { (digit, letters) ->
                    val hasSpeedDial = digit in speedDials
                    Box(
                        modifier = Modifier
                            .size(width = 92.dp, height = 66.dp)
                            .clip(RoundedCornerShape(34.dp))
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
                                fontSize = 31.sp,
                                fontWeight = FontWeight.Normal,
                                color = OneUiColors.TextPrimary,
                                lineHeight = 33.sp
                            )
                            if (letters.isNotEmpty()) {
                                Text(
                                    text = letters,
                                    fontSize = 10.sp,
                                    color = if (hasSpeedDial) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                                    letterSpacing = 1.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Samsung One UI bottom dial bar: Left = Message shortcut, Center = Green Call FAB, Right = Backspace
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp)
        ) {
            if (dialInput.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(50.dp)
                        .clip(CircleShape)
                        .background(OneUiColors.CardSurface)
                        .clickable { onMessageNumber(dialInput) },
                    contentAlignment = Alignment.Center
                ) {
                    PhoneMsgTinyIcon(color = OneUiColors.SimBlue, size = 20.dp)
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(OneUiColors.CallOutgoingGreen)
                    .clickable {
                        if (dialInput.isNotBlank()) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onPlaceCall(dialInput)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                PhoneCallSmallIcon(color = Color.White, size = 28.dp)
            }

            if (dialInput.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(52.dp)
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
                    Text("⌫", fontSize = 23.sp, color = OneUiColors.TextSecondary)
                }
            }
        }
    }
}

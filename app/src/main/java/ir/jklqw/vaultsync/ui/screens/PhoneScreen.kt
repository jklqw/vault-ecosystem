package ir.jklqw.vaultsync.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.CallVaultEntry
import ir.jklqw.vaultsync.modules.calls.T9Matcher
import ir.jklqw.vaultsync.modules.calls.VaultInCallService
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val PhoneAvatarPalette = listOf(
    Color(0xFF4F8CFF),
    Color(0xFF34C759),
    Color(0xFFE37400),
    Color(0xFFA855F7),
    Color(0xFF00ACC1),
    Color(0xFFEC407A),
    Color(0xFF5C6BC0)
)

private fun phoneAvatarColor(name: String): Color =
    PhoneAvatarPalette[abs(name.hashCode()) % PhoneAvatarPalette.size]

/**
 * Samsung One UI Phone App style screen:
 * - Centered top floating island pill: Recents | Contacts | Keypad
 * - Circular Search button on the right
 * - Automatic encrypted call log & contacts sync (zero manual sync buttons)
 */
@Composable
fun PhoneScreen(
    state: VaultUiState,
    onPlaceCall: (String) -> Unit,
    onRequestDialerRole: () -> Unit,
    onExportVCard: () -> Unit
) {
    // 0 = Recents, 1 = Contacts, 2 = Keypad
    var subTab by remember { mutableIntStateOf(0) }
    var showRoleBanner by remember { mutableStateOf(true) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var dialInput by remember { mutableStateOf("") }

    val activeCall by VaultInCallService.activeCall.collectAsState()
    val dateGroupFmt = remember { DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH) }
    val timeFmt = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack)
    ) {
        // Spacious Samsung One UI Title
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Phone",
                fontSize = 26.sp,
                fontWeight = FontWeight.SemiBold,
                color = OneUiColors.TextPrimary
            )
        }

        // Top Floating Island Menu (Recents | Contacts | Keypad centered, Search button on right)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .shadow(elevation = 10.dp, shape = RoundedCornerShape(26.dp))
                    .clip(RoundedCornerShape(26.dp))
                    .background(OneUiColors.IslandSurface.copy(alpha = 0.96f))
                    .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(26.dp))
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("Recents", "Contacts", "Keypad").forEachIndexed { idx, label ->
                    val active = subTab == idx
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (active) OneUiColors.IslandActivePill else Color.Transparent)
                            .clickable { subTab = idx }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.5.sp,
                            color = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }

            // Circular Search button on the right
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (searchOpen) OneUiColors.IslandActivePill else OneUiColors.IslandSurface)
                    .border(1.dp, OneUiColors.IslandBorder, CircleShape)
                    .clickable {
                        searchOpen = !searchOpen
                        if (!searchOpen) query = ""
                    },
                contentAlignment = Alignment.Center
            ) {
                PhoneSearchIcon(
                    color = if (searchOpen) OneUiColors.TextPrimary else OneUiColors.TextSecondary
                )
            }
        }

        // Expandable pill search input
        AnimatedVisibility(
            visible = searchOpen,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF1C1D20))
                    .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(22.dp))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PhoneSearchIcon(color = OneUiColors.TextSecondary, size = 16.dp)
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search calls or contacts",
                            color = OneUiColors.TextSecondary,
                            fontSize = 14.sp
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 14.sp),
                        cursorBrush = SolidColor(OneUiColors.SimBlue),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    Text(
                        text = "✕",
                        color = OneUiColors.TextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { query = "" }
                            .padding(4.dp)
                    )
                }
            }
        }

        // Main content area
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Live active call banner
            activeCall?.let { call ->
                item {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = Color(0xFF162B1E),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(call.number, color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text(call.stateLabel, color = OneUiColors.CallOutgoingGreen, fontSize = 12.sp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { VaultInCallService.answerActiveCall() },
                                    colors = ButtonDefaults.buttonColors(containerColor = OneUiColors.CallOutgoingGreen)
                                ) { Text("Answer") }
                                Button(
                                    onClick = { VaultInCallService.hangupActiveCall() },
                                    colors = ButtonDefaults.buttonColors(containerColor = OneUiColors.CallMissedRed)
                                ) { Text("End") }
                            }
                        }
                    }
                }
            }

            // Default dialer prompt — hidden automatically once ROLE_DIALER is granted
            if (showRoleBanner && subTab == 0 && !state.setupReadiness.isDefaultDialer) {
                item {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = OneUiColors.CardSurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                            Text(
                                text = "Set VaultSync as your default Phone app to automatically encrypt and back up your call history.",
                                color = OneUiColors.TextPrimary,
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(onClick = { showRoleBanner = false }) {
                                    Text("Not now", color = OneUiColors.TextSecondary, fontWeight = FontWeight.Medium)
                                }
                                Spacer(Modifier.width(6.dp))
                                TextButton(onClick = onRequestDialerRole) {
                                    Text("Turn on", color = OneUiColors.SimBlue, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }

            when (subTab) {
                // RECENTS
                0 -> {
                    val filtered = state.callList.filter {
                        query.isBlank() ||
                            it.number.contains(query, ignoreCase = true) ||
                            it.displayName.contains(query, ignoreCase = true)
                    }
                    if (filtered.isEmpty()) {
                        item {
                            EmptyOneUiCard(
                                title = "No recent calls",
                                subtitle = "Calls are encrypted and synced automatically when call log permission is granted."
                            )
                        }
                    } else {
                        val today = LocalDate.now()
                        val grouped = filtered.groupBy { entry ->
                            if (entry.timestampMs > 0L) {
                                val d = Instant.ofEpochMilli(entry.timestampMs).atZone(ZoneId.systemDefault()).toLocalDate()
                                when (d) {
                                    today -> "Today"
                                    today.minusDays(1) -> "Yesterday"
                                    else -> dateGroupFmt.format(d)
                                }
                            } else "Recent"
                        }

                        grouped.forEach { (dateLabel, entries) ->
                            item {
                                Text(
                                    text = dateLabel,
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 2.dp)
                                )
                            }
                            item {
                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = OneUiColors.CardSurface,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column {
                                        entries.forEachIndexed { idx, call ->
                                            CallLogOneUiRow(
                                                call = call,
                                                timeLabel = if (call.timestampMs > 0L) {
                                                    timeFmt.format(
                                                        Instant.ofEpochMilli(call.timestampMs)
                                                            .atZone(ZoneId.systemDefault())
                                                    )
                                                } else "",
                                                onCallClick = { onPlaceCall(call.number) }
                                            )
                                            if (idx < entries.lastIndex) {
                                                HorizontalDivider(
                                                    color = OneUiColors.Hairline,
                                                    modifier = Modifier.padding(start = 66.dp, end = 18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // CONTACTS
                1 -> {
                    val filteredContacts = state.contacts.filter {
                        query.isBlank() ||
                            it.displayName.contains(query, ignoreCase = true) ||
                            it.phones.any { p -> p.contains(query, ignoreCase = true) }
                    }.sortedBy { it.displayName.lowercase() }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${filteredContacts.size} contacts",
                                color = OneUiColors.TextSecondary,
                                fontSize = 12.5.sp
                            )
                            TextButton(onClick = onExportVCard) {
                                Text("Export .vcf", color = OneUiColors.SimBlue, fontSize = 12.5.sp)
                            }
                        }
                    }

                    if (filteredContacts.isEmpty()) {
                        item {
                            EmptyOneUiCard(
                                title = "No contacts yet",
                                subtitle = "Contacts are encrypted and synced automatically once contact permission is granted."
                            )
                        }
                    } else {
                        item {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = OneUiColors.CardSurface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column {
                                    filteredContacts.forEachIndexed { idx, c ->
                                        val color = remember(c.displayName) { phoneAvatarColor(c.displayName) }
                                        val initial = c.displayName.trim().firstOrNull()?.uppercase() ?: "?"
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { c.phones.firstOrNull()?.let(onPlaceCall) }
                                                .padding(horizontal = 16.dp, vertical = 12.dp),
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
                                            PhoneCallSmallIcon(color = OneUiColors.CallOutgoingGreen)
                                        }
                                        if (idx < filteredContacts.lastIndex) {
                                            HorizontalDivider(
                                                color = OneUiColors.Hairline,
                                                modifier = Modifier.padding(start = 68.dp, end = 16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // SAMSUNG ONE UI KEYPAD
                2 -> {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Live T9 matches right above the dialed number
                            val t9Matches = remember(dialInput, state.contacts) {
                                T9Matcher.filterContacts(state.contacts, dialInput)
                            }
                            if (t9Matches.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = OneUiColors.CardSurface,
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)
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

                            // Big clean Samsung-style number display
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(58.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = dialInput,
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = OneUiColors.TextPrimary,
                                    maxLines = 1,
                                    textAlign = TextAlign.Center
                                )
                            }

                            Spacer(Modifier.height(14.dp))

                            // Clean 3x4 keypad with T9 letters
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
                                        .padding(horizontal = 18.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    row.forEach { (digit, letters) ->
                                        Box(
                                            modifier = Modifier
                                                .size(width = 88.dp, height = 66.dp)
                                                .clip(RoundedCornerShape(34.dp))
                                                .clickable { dialInput += digit },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text(
                                                    text = digit,
                                                    fontSize = 30.sp,
                                                    fontWeight = FontWeight.Normal,
                                                    color = OneUiColors.TextPrimary,
                                                    lineHeight = 32.sp
                                                )
                                                if (letters.isNotEmpty()) {
                                                    Text(
                                                        text = letters,
                                                        fontSize = 10.sp,
                                                        color = OneUiColors.TextSecondary,
                                                        letterSpacing = 1.sp
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(18.dp))

                            // Centered green circular Call button + backspace button on right (Samsung One UI layout)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 34.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(68.dp)
                                        .clip(CircleShape)
                                        .background(OneUiColors.CallOutgoingGreen)
                                        .clickable {
                                            if (dialInput.isNotBlank()) onPlaceCall(dialInput)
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
                                            .clickable { dialInput = dialInput.dropLast(1) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("⌫", fontSize = 22.sp, color = OneUiColors.TextSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CallLogOneUiRow(
    call: CallVaultEntry,
    timeLabel: String,
    onCallClick: () -> Unit
) {
    val label = call.displayName.ifBlank { call.number }
    val avatarColor = remember(label) { phoneAvatarColor(label) }
    val initial = remember(label) { label.trim().firstOrNull()?.uppercase() ?: "#" }
    val (arrow, arrowColor, isMissed) = when (call.callType) {
        "OUTGOING" -> Triple("↗", OneUiColors.CallOutgoingGreen, false)
        "MISSED", "REJECTED" -> Triple("↙", OneUiColors.CallMissedRed, true)
        else -> Triple("↙", OneUiColors.CallIncomingGray, false)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCallClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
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
            Text(
                text = label,
                color = if (isMissed) OneUiColors.CallMissedRed else OneUiColors.TextPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(text = arrow, color = arrowColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = buildString {
                        if (call.displayName.isNotBlank()) append(call.number)
                        else append(call.callType.lowercase().replaceFirstChar { it.uppercase() })
                        if (call.durationSec > 0) append(" • ${call.durationSec}s")
                    },
                    color = OneUiColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Text(
            text = timeLabel,
            color = OneUiColors.TextSecondary,
            fontSize = 12.sp
        )
    }
}

@Composable
fun EmptyOneUiCard(title: String, subtitle: String) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = OneUiColors.CardSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(title, color = OneUiColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, color = OneUiColors.TextSecondary, fontSize = 12.5.sp, lineHeight = 19.sp)
        }
    }
}

@Composable
private fun PhoneSearchIcon(color: Color, size: androidx.compose.ui.unit.Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val s = this.size.minDimension
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(color, radius = s * 0.31f, center = Offset(s * 0.42f, s * 0.42f), style = stroke)
        drawLine(color, Offset(s * 0.65f, s * 0.65f), Offset(s * 0.88f, s * 0.88f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    }
}

@Composable
private fun PhoneCallSmallIcon(color: Color, size: androidx.compose.ui.unit.Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.24f, h * 0.18f)
            lineTo(w * 0.42f, h * 0.18f)
            lineTo(w * 0.47f, h * 0.38f)
            lineTo(w * 0.36f, h * 0.47f)
            cubicTo(w * 0.42f, h * 0.60f, w * 0.50f, h * 0.66f, w * 0.60f, h * 0.70f)
            lineTo(w * 0.69f, h * 0.59f)
            lineTo(w * 0.85f, h * 0.65f)
            lineTo(w * 0.85f, h * 0.82f)
            cubicTo(w * 0.85f, h * 0.88f, w * 0.72f, h * 0.90f, w * 0.55f, h * 0.83f)
            cubicTo(w * 0.34f, h * 0.73f, w * 0.18f, h * 0.45f, w * 0.18f, h * 0.26f)
            close()
        }
        drawPath(p, color = color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

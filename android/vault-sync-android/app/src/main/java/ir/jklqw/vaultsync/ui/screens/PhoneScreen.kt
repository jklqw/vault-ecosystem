package ir.jklqw.vaultsync.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.CallFilterType
import ir.jklqw.vaultsync.modules.calls.VaultInCallService
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.navigation.PhoneSubTab
import ir.jklqw.vaultsync.ui.screens.phone.AddEncryptedContactDialog
import ir.jklqw.vaultsync.ui.screens.phone.PhoneContactDetailDialog
import ir.jklqw.vaultsync.ui.screens.phone.PhoneContactsOneUi
import ir.jklqw.vaultsync.ui.screens.phone.PhoneDetailTarget
import ir.jklqw.vaultsync.ui.screens.phone.PhoneKeypadOneUi
import ir.jklqw.vaultsync.ui.screens.phone.PhoneSearchIcon
import ir.jklqw.vaultsync.ui.screens.phone.SpeedDialAssignDialog
import ir.jklqw.vaultsync.ui.screens.phone.phoneRecentsOneUiContent
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * Full Samsung One UI Phone App screen:
 * Driven by Bottom Morphing Island (`Keypad | Recents | Contacts`).
 */
@Composable
fun PhoneScreen(
    state: VaultUiState,
    selectedSubTab: PhoneSubTab,
    onPlaceCall: (String) -> Unit,
    onMessageNumber: (String) -> Unit,
    onToggleFavoriteContact: (String) -> Unit,
    onAddContact: (name: String, phone: String, email: String) -> Unit,
    onSetSpeedDial: (digit: String, number: String) -> Unit,
    onRequestDialerRole: () -> Unit,
    onExportVCard: () -> Unit,
    onNotify: (String) -> Unit,
    topBarTrailing: @Composable (() -> Unit)? = null
) {
    var showRoleBanner by remember { mutableStateOf(true) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var dialInput by remember { mutableStateOf("") }
    var callFilter by remember { mutableStateOf(CallFilterType.ALL) }
    var expandedCallId by remember { mutableStateOf<String?>(null) }
    var detailTarget by remember { mutableStateOf<PhoneDetailTarget?>(null) }
    var addContactInitialPhone by remember { mutableStateOf<String?>(null) }
    var speedDialEditDigit by remember { mutableStateOf<String?>(null) }

    val activeCall by VaultInCallService.activeCall.collectAsState()
    val activeProfile = state.accountProfiles.firstOrNull { it.isActive } ?: state.accountProfiles.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack)
    ) {
        // Samsung One UI Top Header (Phone title + Search icon + Account Avatar)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Phone", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = OneUiColors.TextPrimary)
                Text(selectedSubTab.label, fontSize = 12.sp, color = OneUiColors.TextSecondary)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectedSubTab != PhoneSubTab.KEYPAD) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(if (searchOpen) OneUiColors.IslandActivePill else OneUiColors.IslandSurface)
                            .border(1.dp, OneUiColors.IslandBorder, CircleShape)
                            .clickable {
                                searchOpen = !searchOpen
                                if (!searchOpen) query = ""
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        PhoneSearchIcon(color = if (searchOpen) OneUiColors.TextPrimary else OneUiColors.TextSecondary)
                    }
                }
                topBarTrailing?.invoke()
            }
        }

        // Expandable One UI Pill Search Bar
        AnimatedVisibility(
            visible = searchOpen && selectedSubTab != PhoneSubTab.KEYPAD,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(OneUiColors.CardElevated)
                    .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(22.dp))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PhoneSearchIcon(color = OneUiColors.TextSecondary, size = 16.dp)
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("Search calls or contacts", color = OneUiColors.TextSecondary, fontSize = 14.sp)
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
                        "✕",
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

        // Live active call banner (always visible across all 3 Phone tabs)
        activeCall?.let { call ->
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF162B1E),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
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

        when (selectedSubTab) {
            PhoneSubTab.KEYPAD -> PhoneKeypadOneUi(
                dialInput = dialInput,
                contacts = state.contacts,
                recentCalls = state.callList,
                speedDials = state.speedDials,
                onDialInputChange = { dialInput = it },
                onPlaceCall = onPlaceCall,
                onMessageNumber = onMessageNumber,
                onOpenAddContact = { phone -> addContactInitialPhone = phone },
                onOpenSpeedDialAssign = { digit -> speedDialEditDigit = digit }
            )

            PhoneSubTab.RECENTS -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (showRoleBanner && !state.setupReadiness.isDefaultDialer) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = OneUiColors.CardSurface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                                    Text(
                                        text = "Set VaultSync as your default Phone app to automatically encrypt and back up your call history.",
                                        color = OneUiColors.TextPrimary,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        TextButton(onClick = { showRoleBanner = false }) {
                                            Text("Not now", color = OneUiColors.TextSecondary)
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

                    phoneRecentsOneUiContent(
                        calls = state.callList,
                        contacts = state.contacts,
                        filter = callFilter,
                        query = query,
                        expandedCallId = expandedCallId,
                        onToggleExpand = { id ->
                            expandedCallId = if (expandedCallId == id) null else id
                        },
                        onSelectFilter = { callFilter = it },
                        onPlaceCall = onPlaceCall,
                        onMessageNumber = onMessageNumber,
                        onOpenDetail = { detailTarget = it },
                        onCopied = onNotify
                    )
                }
            }

            PhoneSubTab.CONTACTS -> PhoneContactsOneUi(
                profile = activeProfile,
                contacts = state.contacts,
                favoriteIds = state.favoriteContactIds,
                query = query,
                onExportVCard = onExportVCard,
                onOpenAddContact = { addContactInitialPhone = "" },
                onPlaceCall = onPlaceCall,
                onMessageNumber = onMessageNumber,
                onToggleFavorite = onToggleFavoriteContact,
                onOpenDetail = { detailTarget = it }
            )
        }
    }

    detailTarget?.let { target ->
        PhoneContactDetailDialog(
            target = target,
            isFavorite = target.contactId != null && target.contactId in state.favoriteContactIds,
            recentCalls = state.callList,
            onDismiss = { detailTarget = null },
            onPlaceCall = onPlaceCall,
            onMessageNumber = onMessageNumber,
            onToggleFavorite = onToggleFavoriteContact,
            onCopied = onNotify
        )
    }

    addContactInitialPhone?.let { initialPhone ->
        AddEncryptedContactDialog(
            initialPhone = initialPhone,
            onDismiss = { addContactInitialPhone = null },
            onSave = onAddContact
        )
    }

    speedDialEditDigit?.let { digit ->
        SpeedDialAssignDialog(
            digit = digit,
            currentNumber = state.speedDials[digit],
            onDismiss = { speedDialEditDigit = null },
            onSave = onSetSpeedDial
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

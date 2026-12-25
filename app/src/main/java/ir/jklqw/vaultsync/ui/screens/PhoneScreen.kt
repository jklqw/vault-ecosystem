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
import ir.jklqw.vaultsync.ui.screens.phone.PhoneContactDetailDialog
import ir.jklqw.vaultsync.ui.screens.phone.PhoneDetailTarget
import ir.jklqw.vaultsync.ui.screens.phone.PhoneKeypadView
import ir.jklqw.vaultsync.ui.screens.phone.PhoneSearchIcon
import ir.jklqw.vaultsync.ui.screens.phone.phoneContactsContent
import ir.jklqw.vaultsync.ui.screens.phone.phoneFavoritesContent
import ir.jklqw.vaultsync.ui.screens.phone.phoneRecentsContent
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * Modular Phone & Contacts Coordinator (FossifyOrg/Phone UX):
 * Driven by Bottom Morphing Island (`Recents | Contacts | Favs | Keypad`).
 */
@Composable
fun PhoneScreen(
    state: VaultUiState,
    selectedSubTab: PhoneSubTab,
    onPlaceCall: (String) -> Unit,
    onMessageNumber: (String) -> Unit,
    onToggleFavoriteContact: (String) -> Unit,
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
    var detailTarget by remember { mutableStateOf<PhoneDetailTarget?>(null) }

    val activeCall by VaultInCallService.activeCall.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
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
                topBarTrailing?.invoke()
            }
        }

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

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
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

            if (showRoleBanner && selectedSubTab == PhoneSubTab.RECENTS && !state.setupReadiness.isDefaultDialer) {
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

            when (selectedSubTab) {
                PhoneSubTab.RECENTS -> phoneRecentsContent(
                    calls = state.callList,
                    contacts = state.contacts,
                    filter = callFilter,
                    query = query,
                    onSelectFilter = { callFilter = it },
                    onPlaceCall = onPlaceCall,
                    onOpenDetail = { detailTarget = it }
                )
                PhoneSubTab.CONTACTS -> phoneContactsContent(
                    contacts = state.contacts,
                    favoriteIds = state.favoriteContactIds,
                    query = query,
                    onExportVCard = onExportVCard,
                    onPlaceCall = onPlaceCall,
                    onToggleFavorite = onToggleFavoriteContact,
                    onOpenDetail = { detailTarget = it }
                )
                PhoneSubTab.FAVORITES -> phoneFavoritesContent(
                    contacts = state.contacts,
                    favoriteIds = state.favoriteContactIds,
                    onPlaceCall = onPlaceCall,
                    onMessageNumber = onMessageNumber,
                    onToggleFavorite = onToggleFavoriteContact,
                    onOpenDetail = { detailTarget = it }
                )
                PhoneSubTab.KEYPAD -> item {
                    PhoneKeypadView(
                        dialInput = dialInput,
                        contacts = state.contacts,
                        onDialInputChange = { dialInput = it },
                        onPlaceCall = onPlaceCall,
                        onMessageNumber = onMessageNumber
                    )
                }
            }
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

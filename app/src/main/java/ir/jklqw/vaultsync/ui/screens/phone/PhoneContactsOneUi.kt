package ir.jklqw.vaultsync.ui.screens.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.core.model.PhoneFossifyLogic
import ir.jklqw.vaultsync.core.network.VaultAccountProfile
import ir.jklqw.vaultsync.ui.screens.EmptyOneUiCard
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.launch

/**
 * Samsung One UI 7 Contacts Screen:
 * - "My profile" rounded card at top
 * - "Favorites" rounded card directly underneath (exact Samsung Contacts layout)
 * - Alphabetical One UI cards with inline expandable quick actions (Call | Message | Star | Info)
 * - Interactive right-edge A–Z quick scrubber with floating letter overlay
 */
@Composable
fun PhoneContactsOneUi(
    profile: VaultAccountProfile?,
    contacts: List<ContactVaultEntry>,
    favoriteIds: Set<String>,
    query: String,
    onExportVCard: () -> Unit,
    onOpenAddContact: () -> Unit,
    onPlaceCall: (String) -> Unit,
    onMessageNumber: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenDetail: (PhoneDetailTarget) -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    var expandedContactId by remember { mutableStateOf<String?>(null) }
    var scrubbingLetter by remember { mutableStateOf<String?>(null) }

    val filtered = remember(contacts, query) {
        contacts.filter {
            query.isBlank() ||
                it.displayName.contains(query, ignoreCase = true) ||
                it.phones.any { p -> p.contains(query, ignoreCase = true) }
        }
    }
    val favorites = remember(filtered, favoriteIds) {
        filtered.filter { it.id in favoriteIds }.sortedBy { it.displayName.lowercase() }
    }
    val grouped = remember(filtered) {
        PhoneFossifyLogic.groupContactsAlphabetically(filtered)
    }
    val letters = remember(grouped) { grouped.keys.toList() }

    // Precompute LazyColumn item index for each letter header
    val letterIndexMap = remember(letters, favorites.isNotEmpty(), query.isBlank()) {
        val map = LinkedHashMap<String, Int>()
        var idx = 0
        if (query.isBlank()) {
            idx += 1 // My profile card
            if (favorites.isNotEmpty()) idx += 2 // Favorites label + card
        }
        idx += 1 // Contact count + Add/Export row
        letters.forEach { l ->
            map[l] = idx
            idx += 2 // letter header + card
        }
        map
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = if (letters.size > 3) 34.dp else 16.dp, top = 6.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (query.isBlank()) {
                // Samsung One UI "My profile" card
                item {
                    Surface(
                        shape = RoundedCornerShape(26.dp),
                        color = OneUiColors.CardSurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Color(profile?.avatarColorHex ?: 0xFF6366F1L).copy(alpha = 0.26f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    profile?.initials ?: "VS",
                                    color = OneUiColors.TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    profile?.displayName ?: "My Profile",
                                    color = OneUiColors.TextPrimary,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "Encrypted Vault • ${contacts.size} contacts",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }

                // Samsung One UI "Favorites" card directly under My Profile
                if (favorites.isNotEmpty()) {
                    item {
                        Text(
                            text = "★  Favorites (${favorites.size})",
                            color = Color(0xFFF59E0B),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 12.dp, top = 2.dp)
                        )
                    }
                    item {
                        Surface(
                            shape = RoundedCornerShape(26.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                favorites.forEachIndexed { idx, c ->
                                    OneUiContactRow(
                                        contact = c,
                                        isFavorite = true,
                                        expanded = expandedContactId == "fav_${c.id}",
                                        onTap = {
                                            val key = "fav_${c.id}"
                                            expandedContactId = if (expandedContactId == key) null else key
                                        },
                                        onPlaceCall = { c.phones.firstOrNull()?.let(onPlaceCall) },
                                        onMessage = { c.phones.firstOrNull()?.let(onMessageNumber) },
                                        onToggleFavorite = { onToggleFavorite(c.id) },
                                        onOpenDetail = { onOpenDetail(PhoneDetailTarget(c.id, c.displayName, c.phones, c.emails)) }
                                    )
                                    if (idx < favorites.lastIndex) {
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

            // Action strip: Count + Add Contact + Export .vcf
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${filtered.size} contacts", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(onClick = onOpenAddContact) {
                            Text("+ New", color = OneUiColors.CallOutgoingGreen, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = onExportVCard) {
                            Text("Export .vcf", color = OneUiColors.SimBlue, fontSize = 12.5.sp)
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyOneUiCard(
                        title = "No contacts yet",
                        subtitle = "Tap + New above to add an encrypted contact or grant contact permission."
                    )
                }
            } else {
                grouped.forEach { (letter, list) ->
                    item(key = "hdr_$letter") {
                        Text(
                            text = letter,
                            color = OneUiColors.SimBlue,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 14.dp, top = 2.dp)
                        )
                    }
                    item(key = "grp_$letter") {
                        Surface(
                            shape = RoundedCornerShape(26.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                list.forEachIndexed { idx, c ->
                                    OneUiContactRow(
                                        contact = c,
                                        isFavorite = c.id in favoriteIds,
                                        expanded = expandedContactId == c.id,
                                        onTap = {
                                            expandedContactId = if (expandedContactId == c.id) null else c.id
                                        },
                                        onPlaceCall = { c.phones.firstOrNull()?.let(onPlaceCall) },
                                        onMessage = { c.phones.firstOrNull()?.let(onMessageNumber) },
                                        onToggleFavorite = { onToggleFavorite(c.id) },
                                        onOpenDetail = { onOpenDetail(PhoneDetailTarget(c.id, c.displayName, c.phones, c.emails)) }
                                    )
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
        }

        // Samsung One UI Right-Edge A–Z Quick Scrubber
        if (letters.size > 3) {
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 4.dp, bottom = 72.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(OneUiColors.CardSurface.copy(alpha = 0.72f))
                    .padding(vertical = 6.dp, horizontal = 3.dp)
                    .pointerInput(letters) {
                        detectVerticalDragGestures(
                            onDragEnd = { scrubbingLetter = null },
                            onDragCancel = { scrubbingLetter = null },
                            onVerticalDrag = { change, _ ->
                                val h = size.height.coerceAtLeast(1)
                                val frac = (change.position.y / h.toFloat()).coerceIn(0f, 0.999f)
                                val letter = letters[(frac * letters.size).toInt().coerceIn(0, letters.lastIndex)]
                                if (letter != scrubbingLetter) {
                                    scrubbingLetter = letter
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    letterIndexMap[letter]?.let { idx ->
                                        scope.launch { listState.scrollToItem(idx) }
                                    }
                                }
                            }
                        )
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                letters.forEach { l ->
                    val active = l == scrubbingLetter
                    Text(
                        text = l,
                        color = if (active) OneUiColors.SimBlue else OneUiColors.TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier
                            .clickable {
                                letterIndexMap[l]?.let { idx ->
                                    scope.launch { listState.scrollToItem(idx) }
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }

        // Floating letter indicator pill while scrubbing
        scrubbingLetter?.let { letter ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(OneUiColors.SimBlue.copy(alpha = 0.92f)),
                contentAlignment = Alignment.Center
            ) {
                Text(letter, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun OneUiContactRow(
    contact: ContactVaultEntry,
    isFavorite: Boolean,
    expanded: Boolean,
    onTap: () -> Unit,
    onPlaceCall: () -> Unit,
    onMessage: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenDetail: () -> Unit
) {
    val color = remember(contact.displayName) { phoneAvatarColor(contact.displayName) }
    val initial = remember(contact.displayName) { contact.displayName.trim().firstOrNull()?.uppercase() ?: "?" }
    val primaryPhone = contact.phones.firstOrNull().orEmpty()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (expanded) OneUiColors.CardElevated.copy(alpha = 0.65f) else Color.Transparent)
            .clickable(onClick = onTap)
            .padding(horizontal = 14.dp, vertical = 11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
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
                    contact.displayName,
                    color = OneUiColors.TextPrimary,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    primaryPhone.ifBlank { contact.emails.firstOrNull().orEmpty() },
                    color = OneUiColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
            if (isFavorite) {
                Text("★", color = Color(0xFFF59E0B), fontSize = 14.sp, modifier = Modifier.padding(end = 4.dp))
            }
        }

        // Signature Samsung One UI expandable drawer for Contacts
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                if (primaryPhone.isNotBlank()) {
                    OneUiCircleAction("Call", OneUiColors.CallOutgoingGreen, Color.White, onClick = onPlaceCall) {
                        PhoneCallSmallIcon(it, 18.dp)
                    }
                    OneUiCircleAction("Message", OneUiColors.SimBlue, Color.White, onClick = onMessage) {
                        PhoneMsgTinyIcon(it, 18.dp)
                    }
                }
                OneUiCircleAction(
                    label = if (isFavorite) "Unstar" else "Favorite",
                    bgColor = if (isFavorite) Color(0xFFF59E0B).copy(alpha = 0.22f) else OneUiColors.CardElevated,
                    contentColor = if (isFavorite) Color(0xFFF59E0B) else OneUiColors.TextPrimary,
                    onClick = onToggleFavorite
                ) { Text(if (isFavorite) "★" else "☆", color = it, fontSize = 17.sp) }
                OneUiCircleAction("Details", OneUiColors.CardElevated, OneUiColors.TextPrimary, onClick = onOpenDetail) {
                    PhoneInfoCircleIcon(it, 18.dp)
                }
            }
        }
    }
}

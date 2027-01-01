package ir.jklqw.vaultsync.ui.screens.messages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.modules.ai.ModelDirectory
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * Unified "New conversation" screen:
 * Single `To:` search bar where phone numbers, contacts, and model handles appear seamlessly together
 * with zero separate AI tabs or sections.
 */
@Composable
fun MessagesNewChatScreen(
    contacts: List<ContactVaultEntry>,
    defaultModel: String,
    onBack: () -> Unit,
    onPickContact: (phone: String) -> Unit,
    onPickModel: (modelId: String) -> Unit
) {
    var toQuery by remember { mutableStateOf("") }

    val matchingContacts = remember(contacts, toQuery) {
        if (toQuery.isBlank()) contacts.take(20)
        else contacts.filter {
            it.displayName.contains(toQuery, ignoreCase = true) ||
                it.phones.any { p -> p.contains(toQuery, ignoreCase = true) }
        }
    }

    val matchingModels = remember(toQuery, defaultModel) {
        if (toQuery.isBlank()) ModelDirectory.search("", defaultModel).take(4)
        else ModelDirectory.search(toQuery, defaultModel)
    }

    val isPhone = remember(toQuery) { ModelDirectory.isLikelyPhoneNumber(toQuery) }
    val showCustomHandle = remember(toQuery, matchingModels, isPhone) {
        val t = toQuery.trim()
        t.length >= 2 && !isPhone && matchingModels.none { it.id.equals(t, ignoreCase = true) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack)
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                MsgBackArrowIcon(color = OneUiColors.TextPrimary)
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = "New conversation",
                color = OneUiColors.TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MsgSearchBarBg)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("To", color = OneUiColors.TextSecondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (toQuery.isEmpty()) {
                    Text(
                        text = "Type a name, phone number, or handle",
                        color = OneUiColors.TextSecondary,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = toQuery,
                    onValueChange = { toQuery = it },
                    singleLine = true,
                    textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 15.sp),
                    cursorBrush = SolidColor(Color(0xFF8AB4F8)),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (toQuery.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable { toQuery = "" },
                    contentAlignment = Alignment.Center
                ) {
                    Text("✕", color = OneUiColors.TextSecondary, fontSize = 13.sp)
                }
            }
        }

        HorizontalDivider(color = OneUiColors.Hairline)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        ) {
            if (isPhone) {
                item {
                    MsgRecipientRow(
                        title = "Send to ${toQuery.trim()}",
                        subtitle = "Start a new conversation",
                        avatarLabel = "#",
                        avatarColor = MsgOutgoingBlue,
                        onClick = { onPickContact(toQuery.trim()) }
                    )
                }
            }

            if (toQuery.isNotBlank()) {
                items(matchingModels, key = { "m_${it.id}" }) { model ->
                    MsgRecipientRow(
                        title = model.displayName,
                        subtitle = model.description,
                        avatarLabel = model.displayName.take(1).uppercase(),
                        avatarColor = msgAvatarColorFor(model.displayName),
                        onClick = { onPickModel(model.id) }
                    )
                }
                items(matchingContacts, key = { "c_${it.id}" }) { contact ->
                    val phone = contact.phones.firstOrNull().orEmpty()
                    if (phone.isNotBlank()) {
                        MsgRecipientRow(
                            title = contact.displayName,
                            subtitle = phone,
                            avatarLabel = contact.displayName.take(1).uppercase(),
                            avatarColor = msgAvatarColorFor(contact.displayName),
                            onClick = { onPickContact(phone) }
                        )
                    }
                }
                if (showCustomHandle) {
                    item {
                        MsgRecipientRow(
                            title = toQuery.trim(),
                            subtitle = "Start chat with \"${toQuery.trim()}\"",
                            avatarLabel = toQuery.trim().take(1).uppercase(),
                            avatarColor = msgAvatarColorFor(toQuery.trim()),
                            onClick = { onPickModel(toQuery.trim()) }
                        )
                    }
                }
            } else {
                items(matchingContacts, key = { "c_${it.id}" }) { contact ->
                    val phone = contact.phones.firstOrNull().orEmpty()
                    if (phone.isNotBlank()) {
                        MsgRecipientRow(
                            title = contact.displayName,
                            subtitle = phone,
                            avatarLabel = contact.displayName.take(1).uppercase(),
                            avatarColor = msgAvatarColorFor(contact.displayName),
                            onClick = { onPickContact(phone) }
                        )
                    }
                }
                items(matchingModels, key = { "m_${it.id}" }) { model ->
                    MsgRecipientRow(
                        title = model.displayName,
                        subtitle = model.description,
                        avatarLabel = model.displayName.take(1).uppercase(),
                        avatarColor = msgAvatarColorFor(model.displayName),
                        onClick = { onPickModel(model.id) }
                    )
                }
            }
        }
    }
}

@Composable
internal fun MsgRecipientRow(
    title: String,
    subtitle: String,
    avatarLabel: String,
    avatarColor: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(avatarColor.copy(alpha = 0.24f)),
            contentAlignment = Alignment.Center
        ) {
            Text(avatarLabel, color = avatarColor, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = OneUiColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle,
                color = OneUiColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

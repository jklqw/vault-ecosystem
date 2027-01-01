package ir.jklqw.vaultsync.ui.screens.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.jklqw.vaultsync.core.launcher.HomeAppPage
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * One UI Pinch-In Home Page Manager:
 * Overview of Page 0 (Bento Dashboard) + all App Pages with jump, rename, reorder, add, and delete.
 */
@Composable
fun HomePageManagerDialog(
    currentPagerIndex: Int,
    widgetCount: Int,
    appPages: List<HomeAppPage>,
    onDismiss: () -> Unit,
    onJumpToPagerIndex: (Int) -> Unit,
    onEditWidgets: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onAddPage: () -> Unit,
    onRenameAppPage: (appPageIndex: Int, newTitle: String) -> Unit,
    onMoveAppPage: (fromAppIndex: Int, toAppIndex: Int) -> Unit,
    onRemoveAppPage: (appPageIndex: Int) -> Unit
) {
    var renamingIdx by remember { mutableStateOf<Int?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF14151B),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 28.dp)
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(28.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Home Pages", color = OneUiColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("Pinch-in anytime to manage pages & widgets", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(OneUiColors.CardElevated)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✕", color = OneUiColors.TextSecondary, fontSize = 13.sp)
                    }
                }

                // Page 0: Bento Dashboard
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (currentPagerIndex == 0) Color(0xFF1B233D) else OneUiColors.CardSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (currentPagerIndex == 0) OneUiColors.SimBlue else OneUiColors.Hairline,
                            RoundedCornerShape(20.dp)
                        )
                        .clickable {
                            onJumpToPagerIndex(0)
                            onDismiss()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Page 1 • Overview Bento", color = OneUiColors.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                            Text("$widgetCount live widgets (CPU, GPU, Sensors, Vault)", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                        }
                        TextButton(onClick = {
                            onDismiss()
                            onEditWidgets()
                        }) {
                            Text("Edit Widgets", color = OneUiColors.SimBlue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // App Pages (Pager indices 1..N)
                appPages.forEachIndexed { idx, page ->
                    val pagerIdx = idx + 1
                    val isCurrent = currentPagerIndex == pagerIdx
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (isCurrent) Color(0xFF1B233D) else OneUiColors.CardSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                if (isCurrent) OneUiColors.SimBlue else OneUiColors.Hairline,
                                RoundedCornerShape(20.dp)
                            )
                            .clickable {
                                onJumpToPagerIndex(pagerIdx)
                                onDismiss()
                            }
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Page ${pagerIdx + 1} • ${page.title}", color = OneUiColors.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${page.items.size} pinned apps & folders", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (idx > 0) {
                                        MiniPageAction("↑", OneUiColors.TextPrimary) { onMoveAppPage(idx, idx - 1) }
                                    }
                                    if (idx < appPages.lastIndex) {
                                        MiniPageAction("↓", OneUiColors.TextPrimary) { onMoveAppPage(idx, idx + 1) }
                                    }
                                    MiniPageAction("Rename", OneUiColors.SimBlue) { renamingIdx = idx }
                                    if (appPages.size > 1) {
                                        MiniPageAction("Del", OneUiColors.CallMissedRed) { onRemoveAppPage(idx) }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = OneUiColors.Hairline)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onAddPage,
                        enabled = appPages.size < 6,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("+ Add App Page")
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onOpenSettings()
                        },
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text("Settings")
                    }
                }
            }
        }
    }

    renamingIdx?.let { idx ->
        val page = appPages.getOrNull(idx)
        if (page != null) {
            var draft by remember(page.id) { mutableStateOf(page.title) }
            AlertDialog(
                onDismissRequest = { renamingIdx = null },
                containerColor = OneUiColors.CardSurface,
                title = { Text("Rename Page", color = OneUiColors.TextPrimary) },
                text = {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        label = { Text("Page title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (draft.isNotBlank()) onRenameAppPage(idx, draft)
                        renamingIdx = null
                    }) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { renamingIdx = null }) { Text("Cancel") }
                }
            )
        }
    }
}

@Composable
private fun MiniPageAction(label: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(label, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

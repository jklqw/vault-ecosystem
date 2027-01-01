package ir.jklqw.vaultsync.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.VaultLockState
import ir.jklqw.vaultsync.ui.theme.OneUiColors

@Composable
fun UnlockVaultScreen(
    lockState: VaultLockState,
    busy: Boolean,
    errorMessage: String?,
    onInitialize: (passphrase: String, autoLockMinutes: Int) -> Unit,
    onUnlock: (String) -> Unit,
    onBiometricUnlock: (() -> Unit)? = null,
    onWipe: () -> Unit
) {
    val isSetup = lockState == VaultLockState.UNINITIALIZED
    var passphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }
    var autoLockMinutes by remember { mutableIntStateOf(5) }
    var localError by remember { mutableStateOf<String?>(null) }

    val strength = remember(passphrase) { computePassphraseStrength(passphrase) }
    val strengthProgress by animateFloatAsState(
        targetValue = strength.score,
        animationSpec = tween(250),
        label = "strengthProgress"
    )
    val strengthColor by animateColorAsState(
        targetValue = strength.color,
        animationSpec = tween(250),
        label = "strengthColor"
    )

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = OneUiColors.IslandBorder,
        focusedContainerColor = Color(0xFF101013),
        unfocusedContainerColor = Color(0xFF101013),
        focusedTextColor = OneUiColors.TextPrimary,
        unfocusedTextColor = OneUiColors.TextPrimary,
        focusedLabelColor = MaterialTheme.colorScheme.primary,
        unfocusedLabelColor = OneUiColors.TextSecondary,
        cursorColor = MaterialTheme.colorScheme.primary
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF0A0D1C),
                        OneUiColors.OledBlack,
                        OneUiColors.OledBlack
                    )
                )
            )
    ) {
        // Subtle radial ambient glow behind hero emblem
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .size(340.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            Color(0x386366F1),
                            Color(0x14A855F7),
                            Color.Transparent
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Brand Hero Emblem
            VaultShieldEmblem(modifier = Modifier.size(72.dp))

            Spacer(Modifier.height(14.dp))

            // Privacy Pill Badge
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF14182B))
                    .border(1.dp, Color(0xFF283056), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(OneUiColors.CallOutgoingGreen)
                )
                Text(
                    text = "ZERO-KNOWLEDGE  •  0 TRACKERS",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp,
                    color = Color(0xFFB6C2FF)
                )
            }

            Spacer(Modifier.height(14.dp))

            Text(
                text = if (isSetup) "Welcome to VaultSync" else "VaultSync",
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = OneUiColors.TextPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (isSetup) {
                    "رمز اصلی خزانه را بسازید. پس از این مرحله، پیامک‌ها، تماس‌ها، کیفیت گالری و فایروال را با هم تنظیم می‌کنیم."
                } else {
                    "رمز عبور اصلی را برای باز کردن کلیدهای AES-256-GCM در حافظه RAM وارد کنید."
                },
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = OneUiColors.TextSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            Spacer(Modifier.height(22.dp))

            // Modern Elevated Card
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = OneUiColors.CardSurface.copy(alpha = 0.96f),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(28.dp))
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isSetup) "ساخت رمز اصلی" else "بازگشایی خزانه",
                            color = OneUiColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "AES-256-GCM",
                            color = Color(0xFF8B93FF),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x1F6366F1))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }

                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it; localError = null },
                        label = { Text("رمز عبور اصلی (حداقل ۶ کاراکتر)") },
                        visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            EyeToggleButton(
                                visible = showPassphrase,
                                onClick = { showPassphrase = !showPassphrase }
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (isSetup) {
                        // Passphrase strength meter
                        AnimatedVisibility(visible = passphrase.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(Color(0xFF26262C))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(strengthProgress)
                                            .height(5.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(strengthColor)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "قدرت رمز: ${strength.label}",
                                        fontSize = 11.sp,
                                        color = strengthColor,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "PBKDF2 600k",
                                        fontSize = 10.5.sp,
                                        color = OneUiColors.TextSecondary
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = confirm,
                            onValueChange = { confirm = it; localError = null },
                            label = { Text("تکرار رمز عبور اصلی") },
                            visualTransformation = if (showConfirm) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                EyeToggleButton(
                                    visible = showConfirm,
                                    onClick = { showConfirm = !showConfirm }
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Match indicator
                        if (confirm.isNotEmpty()) {
                            val matches = passphrase == confirm
                            Text(
                                text = if (matches) "✓ رمز عبور مطابقت دارد" else "✕ رمز عبور و تکرار آن یکسان نیستند",
                                fontSize = 11.sp,
                                color = if (matches) OneUiColors.CallOutgoingGreen else OneUiColors.CallMissedRed
                            )
                        }

                        Spacer(Modifier.height(2.dp))

                        // Quick Auto-Lock selector
                        Text(
                            text = "قفل خودکار پس از عدم فعالیت",
                            fontSize = 12.sp,
                            color = OneUiColors.TextSecondary,
                            fontWeight = FontWeight.Medium
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(1 to "1m", 5 to "5m", 15 to "15m", 30 to "30m", 0 to "Off").forEach { (mins, label) ->
                                val selected = autoLockMinutes == mins
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (selected) MaterialTheme.colorScheme.primary else Color(0xFF101013))
                                        .border(
                                            1.dp,
                                            if (selected) MaterialTheme.colorScheme.primary else OneUiColors.IslandBorder,
                                            RoundedCornerShape(12.dp)
                                        )
                                        .clickable { autoLockMinutes = mins }
                                        .padding(vertical = 7.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) Color.White else OneUiColors.TextSecondary
                                    )
                                }
                            }
                        }
                    }

                    val err = localError ?: errorMessage
                    if (!err.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = OneUiColors.CallMissedRed.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = err,
                                color = Color(0xFFFF8A82),
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    Button(
                        onClick = {
                            if (isSetup && passphrase != confirm) {
                                localError = "رمز عبور و تکرار آن یکسان نیستند."
                            } else if (isSetup) {
                                onInitialize(passphrase, autoLockMinutes)
                            } else {
                                onUnlock(passphrase)
                            }
                        },
                        enabled = !busy && passphrase.length >= 6 && (!isSetup || confirm.isNotEmpty()),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            disabledContainerColor = Color(0xFF282A36)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        if (busy) {
                            CircularProgressIndicator(
                                strokeWidth = 2.2.dp,
                                color = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "در حال مشتق‌سازی کلید (600k)...",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        } else {
                            Text(
                                text = if (isSetup) "ساخت خزانه و ادامه راه‌اندازی" else "باز کردن قفل خزانه",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Feature highlights strip in setup mode
            if (isSetup) {
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SecurityMiniPill("رمزنگاری محلی", "کلید در RAM", Modifier.weight(1f))
                    SecurityMiniPill("بدون ترکر", "0 SDK خارجی", Modifier.weight(1f))
                    SecurityMiniPill("فایروال DNS", "کنترل کامل", Modifier.weight(1f))
                }
            } else {
                if (onBiometricUnlock != null) {
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onBiometricUnlock,
                        enabled = !busy,
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = OneUiColors.CallOutgoingGreen.copy(alpha = 0.2f),
                            contentColor = OneUiColors.CallOutgoingGreen
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .border(1.dp, OneUiColors.CallOutgoingGreen.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                    ) {
                        Text("بازگشایی با اثرانگشت / Passkey", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = onWipe) {
                    Text(
                        "پاکسازی کامل خزانه محلی",
                        color = OneUiColors.CallMissedRed.copy(alpha = 0.85f),
                        fontSize = 12.5.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun SecurityMiniPill(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF121216))
            .border(1.dp, Color(0xFF23232A), RoundedCornerShape(16.dp))
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = OneUiColors.TextPrimary, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(subtitle, fontSize = 10.sp, color = OneUiColors.TextSecondary, maxLines = 1)
    }
}

@Composable
private fun EyeToggleButton(visible: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(18.dp)) {
            val w = size.width
            val h = size.height
            val color = if (visible) Color(0xFF8B93FF) else Color(0xFF8E8E95)
            val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val eyePath = Path().apply {
                moveTo(w * 0.08f, h * 0.50f)
                cubicTo(w * 0.25f, h * 0.16f, w * 0.75f, h * 0.16f, w * 0.92f, h * 0.50f)
                cubicTo(w * 0.75f, h * 0.84f, w * 0.25f, h * 0.84f, w * 0.08f, h * 0.50f)
                close()
            }
            drawPath(eyePath, color = color, style = stroke)
            drawCircle(color = color, radius = w * 0.14f, center = Offset(w * 0.5f, h * 0.5f))
            if (!visible) {
                drawLine(
                    color = color,
                    start = Offset(w * 0.16f, h * 0.84f),
                    end = Offset(w * 0.84f, h * 0.16f),
                    strokeWidth = 1.7.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

@Composable
fun VaultShieldEmblem(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF1E2547), Color(0xFF141522))
                )
            )
            .border(
                1.dp,
                Brush.linearGradient(
                    colors = listOf(Color(0x998B93FF), Color(0x44A855F7))
                ),
                RoundedCornerShape(22.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(38.dp)) {
            val w = size.width
            val h = size.height
            val shield = Path().apply {
                moveTo(w * 0.50f, h * 0.08f)
                lineTo(w * 0.88f, h * 0.23f)
                lineTo(w * 0.88f, h * 0.54f)
                cubicTo(w * 0.88f, h * 0.74f, w * 0.70f, h * 0.88f, w * 0.50f, h * 0.94f)
                cubicTo(w * 0.30f, h * 0.88f, w * 0.12f, h * 0.74f, w * 0.12f, h * 0.54f)
                lineTo(w * 0.12f, h * 0.23f)
                close()
            }
            drawPath(
                shield,
                brush = Brush.linearGradient(listOf(Color(0xFF6366F1), Color(0xFFA855F7))),
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            // Lock shackle
            val shackle = Path().apply {
                moveTo(w * 0.38f, h * 0.49f)
                lineTo(w * 0.38f, h * 0.40f)
                cubicTo(w * 0.38f, h * 0.30f, w * 0.62f, h * 0.30f, w * 0.62f, h * 0.40f)
                lineTo(w * 0.62f, h * 0.49f)
            }
            drawPath(
                shackle,
                color = Color.White,
                style = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round)
            )
            // Lock body
            drawRoundRect(
                color = Color(0xFF818CF8),
                topLeft = Offset(w * 0.33f, h * 0.48f),
                size = Size(w * 0.34f, h * 0.24f),
                cornerRadius = CornerRadius(4.dp.toPx())
            )
            drawCircle(
                color = Color(0xFF0E101C),
                radius = w * 0.045f,
                center = Offset(w * 0.50f, h * 0.58f)
            )
        }
    }
}

private data class PassphraseStrength(val score: Float, val label: String, val color: Color)

private fun computePassphraseStrength(p: String): PassphraseStrength {
    if (p.isEmpty()) return PassphraseStrength(0f, "", OneUiColors.TextSecondary)
    var points = 0
    if (p.length >= 6) points++
    if (p.length >= 10) points++
    if (p.length >= 14) points++
    if (p.any { it.isDigit() }) points++
    if (p.any { it.isUpperCase() } && p.any { it.isLowerCase() }) points++
    if (p.any { !it.isLetterOrDigit() }) points++
    return when {
        points <= 2 -> PassphraseStrength(0.28f, "ضعیف", OneUiColors.CallMissedRed)
        points <= 3 -> PassphraseStrength(0.55f, "متوسط", Color(0xFFF59E0B))
        points <= 4 -> PassphraseStrength(0.78f, "خوب", OneUiColors.SimBlue)
        else -> PassphraseStrength(1.0f, "بسیار قوی", OneUiColors.CallOutgoingGreen)
    }
}

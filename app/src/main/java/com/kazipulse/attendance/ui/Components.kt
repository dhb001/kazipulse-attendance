package com.kazipulse.attendance.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kazipulse.attendance.core.MessageKind
import com.kazipulse.attendance.core.Role
import com.kazipulse.attendance.core.SyncState
import com.kazipulse.attendance.core.UiMessage
import com.kazipulse.attendance.ui.theme.BarlowCondensed
import com.kazipulse.attendance.ui.theme.Kp

fun initialsOf(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(1).uppercase()
        else -> (parts[0].take(1) + parts[1].take(1)).uppercase()
    }
}

@Composable
fun HazardStrip(modifier: Modifier = Modifier, height: Dp = 10.dp) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        drawRect(Kp.HiVis)
        val h = size.height
        val step = h * 1.8f
        var x = -h * 1.7f
        while (x < size.width + step) {
            val path = Path().apply {
                moveTo(x, h)
                lineTo(x + h, 0f)
                lineTo(x + h + step * 0.42f, 0f)
                lineTo(x + step * 0.42f, h)
                close()
            }
            drawPath(path, Kp.Ink)
            x += step
        }
    }
}

@Composable
fun KpCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    color: Color = Kp.Card,
    borderColor: Color = Kp.Border,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    val border = BorderStroke(1.dp, borderColor)
    if (onClick != null) {
        Surface(onClick = onClick, modifier = modifier, shape = shape, color = color, border = border) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    } else {
        Surface(modifier = modifier, shape = shape, color = color, border = border) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    }
}

@Composable
fun KpPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null,
    container: Color = Kp.HiVis,
    contentColor: Color = Kp.Ink
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 54.dp),
        enabled = enabled && !loading,
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = contentColor,
            disabledContainerColor = Kp.ConcreteDeep,
            disabledContentColor = Kp.Muted
        )
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = contentColor, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun KpSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    contentColor: Color = Kp.Ink,
    borderColor: Color = Kp.Ink
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.5.dp, if (enabled) borderColor else Kp.Border),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = contentColor, disabledContentColor = Kp.Muted)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun KpSmallButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    container: Color = Kp.Ink,
    contentColor: Color = Kp.White,
    outlined: Boolean = false
) {
    if (outlined) {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier.heightIn(min = 42.dp),
            enabled = enabled,
            shape = RoundedCornerShape(13.dp),
            border = BorderStroke(1.2.dp, if (enabled) Kp.Ink else Kp.Border),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Kp.Ink, disabledContentColor = Kp.Muted)
        ) {
            ButtonIconText(text, icon, Kp.Ink)
        }
    } else {
        Button(
            onClick = onClick,
            modifier = modifier.heightIn(min = 42.dp),
            enabled = enabled,
            shape = RoundedCornerShape(13.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = contentColor, disabledContainerColor = Kp.ConcreteDeep, disabledContentColor = Kp.Muted)
        ) {
            ButtonIconText(text, icon, contentColor)
        }
    }
}

@Composable
private fun ButtonIconText(text: String, icon: ImageVector?, color: Color) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
    }
    Text(text, style = MaterialTheme.typography.labelMedium, color = LocalContentColorOr(color), maxLines = 1)
}

@Composable
private fun LocalContentColorOr(color: Color): Color = color

@Composable
fun Avatar(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    background: Color = Kp.Ink,
    foreground: Color = Kp.HiVis
) {
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(background),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initialsOf(name),
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = BarlowCondensed,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.38f).sp
            ),
            color = foreground,
            maxLines = 1
        )
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, color: Color = Kp.Muted) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.3.sp),
        color = color
    )
}

@Composable
fun Tag(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Box(modifier = modifier.clip(RoundedCornerShape(9.dp)).background(container).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = content, maxLines = 1)
    }
}

@Composable
fun ActionChip(type: String, modifier: Modifier = Modifier, onDark: Boolean = false) {
    val isIn = type == "IN"
    val container = when {
        isIn -> Kp.HiVis
        onDark -> Kp.White
        else -> Kp.Ink
    }
    val content = if (isIn) Kp.Ink else if (onDark) Kp.Ink else Kp.White
    Box(modifier = modifier.clip(RoundedCornerShape(10.dp)).background(container).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(
            text = if (isIn) "IN" else "OUT",
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = BarlowCondensed,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.sp,
                letterSpacing = 0.6.sp
            ),
            color = content
        )
    }
}

@Composable
fun RoleChip(role: Role, modifier: Modifier = Modifier, onDark: Boolean = false) {
    val container = when (role) {
        Role.OWNER -> Kp.HiVis
        Role.ADMIN -> if (onDark) Kp.Blueprint else Kp.BlueprintSoft
        Role.OPERATOR -> if (onDark) Kp.InkLine else Kp.ConcreteDeep
    }
    val content = when (role) {
        Role.OWNER -> Kp.Ink
        Role.ADMIN -> if (onDark) Kp.White else Kp.Blueprint
        Role.OPERATOR -> if (onDark) Kp.White else Kp.Ink
    }
    Tag(role.label, container, content, modifier)
}

@Composable
fun SyncPill(state: SyncState, modifier: Modifier = Modifier, onDark: Boolean = false, onClick: (() -> Unit)? = null) {
    val label = when (state) {
        SyncState.IDLE -> "Not synced"
        SyncState.SYNCING -> "Syncing…"
        SyncState.SYNCED -> "Synced"
        SyncState.OFFLINE -> "Offline"
        SyncState.ERROR -> "Needs attention"
    }
    val dot = when (state) {
        SyncState.SYNCED -> Kp.HiVis
        SyncState.SYNCING -> Kp.Blueprint
        SyncState.OFFLINE -> Kp.MutedLight
        SyncState.ERROR -> Kp.Flare
        SyncState.IDLE -> Kp.MutedLight
    }
    val shape = RoundedCornerShape(50)
    val base = modifier.clip(shape).background(if (onDark) Kp.InkSoft else Kp.Card)
        .then(if (onDark) Modifier else Modifier.border(1.dp, Kp.Border, shape))
        .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
    Row(base.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (onDark) Kp.White else Kp.Ink)
    }
}

@Composable
fun KpTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    errorText: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    leadingIcon: ImageVector? = null,
    trailingIcon: (@Composable () -> Unit)? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = singleLine,
        minLines = if (singleLine) 1 else minLines,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        isError = errorText != null,
        supportingText = errorText?.let { { Text(it, color = Kp.FlareDeep) } },
        leadingIcon = leadingIcon?.let { { Icon(it, contentDescription = null, tint = Kp.Muted) } },
        trailingIcon = trailingIcon,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Kp.Ink,
            unfocusedTextColor = Kp.Ink,
            disabledTextColor = Kp.Muted,
            focusedContainerColor = Kp.Card,
            unfocusedContainerColor = Kp.Card,
            disabledContainerColor = Kp.ConcreteDeep,
            errorContainerColor = Kp.Card,
            cursorColor = Kp.Ink,
            focusedBorderColor = Kp.Ink,
            unfocusedBorderColor = Kp.Border,
            disabledBorderColor = Kp.Border,
            errorBorderColor = Kp.FlareDeep,
            focusedLabelColor = Kp.Ink,
            unfocusedLabelColor = Kp.Muted,
            disabledLabelColor = Kp.Muted,
            errorLabelColor = Kp.FlareDeep,
            focusedPlaceholderColor = Kp.MutedLight,
            unfocusedPlaceholderColor = Kp.MutedLight,
            errorPlaceholderColor = Kp.MutedLight
        )
    )
}

@Composable
fun KpDialog(
    onDismiss: () -> Unit,
    title: String,
    confirmText: String? = null,
    onConfirm: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
    dismissText: String = "Cancel",
    destructive: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Kp.Card,
        shape = RoundedCornerShape(24.dp),
        title = { Text(title, style = MaterialTheme.typography.headlineSmall, color = Kp.Ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        },
        confirmButton = {
            if (confirmText != null && onConfirm != null) {
                Button(
                    onClick = onConfirm,
                    enabled = confirmEnabled,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (destructive) Kp.FlareDeep else Kp.Ink,
                        contentColor = Kp.White,
                        disabledContainerColor = Kp.ConcreteDeep,
                        disabledContentColor = Kp.Muted
                    )
                ) {
                    Text(confirmText, style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        dismissButton = {
            if (dismissText.isNotEmpty()) {
                TextButton(onClick = onDismiss) {
                    Text(dismissText, style = MaterialTheme.typography.labelLarge, color = Kp.Muted)
                }
            }
        }
    )
}

@Composable
fun KpTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = if (onBack != null) 6.dp else 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Kp.Ink)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = Kp.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Kp.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        actions()
    }
}

@Composable
fun MessageBar(message: UiMessage, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val bg = when (message.kind) {
        MessageKind.SUCCESS -> Kp.HiVis
        MessageKind.ERROR -> Kp.FlareDeep
        MessageKind.INFO -> Kp.Ink
    }
    val fg = if (message.kind == MessageKind.SUCCESS) Kp.Ink else Kp.White
    val icon = when (message.kind) {
        MessageKind.SUCCESS -> Icons.Rounded.CheckCircle
        MessageKind.ERROR -> Icons.Rounded.ErrorOutline
        MessageKind.INFO -> Icons.Rounded.Info
    }
    Row(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(bg).clickable { onDismiss() }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(message.text, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = fg, modifier = Modifier.weight(1f))
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(modifier = modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(Kp.ConcreteDeep), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Kp.Ink, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = Kp.Ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = Kp.Muted, textAlign = TextAlign.Center)
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            KpSmallButton(text = actionText, onClick = onAction)
        }
    }
}

@Composable
fun KpLoader(modifier: Modifier = Modifier, color: Color = Kp.Ink) {
    CircularProgressIndicator(modifier = modifier.size(24.dp), color = color, strokeWidth = 2.5.dp)
}

@Composable
fun CheckRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    Row(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled) { onCheckedChange(!checked) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = if (enabled) onCheckedChange else null,
            colors = CheckboxDefaults.colors(checkedColor = Kp.Ink, checkmarkColor = Kp.HiVis, uncheckedColor = Kp.Muted)
        )
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f).padding(top = 12.dp)) { content() }
    }
}

@Composable
fun KpSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, enabled: Boolean = true) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Kp.Ink,
            checkedTrackColor = Kp.HiVis,
            checkedBorderColor = Kp.HiVis,
            uncheckedThumbColor = Kp.White,
            uncheckedTrackColor = Kp.ConcreteDeep,
            uncheckedBorderColor = Kp.Border,
            disabledCheckedTrackColor = Kp.ConcreteDeep,
            disabledUncheckedTrackColor = Kp.ConcreteDeep
        )
    )
}

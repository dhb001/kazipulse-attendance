package com.kazipulse.attendance.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Backspace
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kazipulse.attendance.core.AppUi
import com.kazipulse.attendance.core.CachedAccount
import com.kazipulse.attendance.data.AppRepository
import com.kazipulse.attendance.ui.theme.BarlowCondensed
import com.kazipulse.attendance.ui.theme.Kp
import kotlinx.coroutines.launch

@Composable
fun BrandMark(onDark: Boolean = true, compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(if (compact) 34.dp else 42.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(Kp.HiVis),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "K",
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontFamily = BarlowCondensed,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = if (compact) 22.sp else 27.sp
                ),
                color = Kp.Ink
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            "KAZIPULSE",
            style = MaterialTheme.typography.headlineSmall.copy(
                fontFamily = BarlowCondensed,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.2.sp,
                fontSize = if (compact) 21.sp else 25.sp
            ),
            color = if (onDark) Kp.White else Kp.Ink
        )
    }
}

@Composable
private fun PinDots(count: Int, onDark: Boolean, error: Boolean = false, total: Int = 6) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(total) { index ->
            val filled = index < count
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            error -> Kp.Flare
                            filled -> if (onDark) Kp.HiVis else Kp.Ink
                            else -> if (onDark) Kp.InkLine else Kp.Border
                        }
                    )
                    .then(
                        if (!filled && !error) Modifier.border(1.5.dp, if (onDark) Kp.Muted else Kp.MutedLight, CircleShape) else Modifier
                    )
            )
        }
    }
}

@Composable
private fun PinPad(
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    enabled: Boolean,
    onDark: Boolean = true
) {
    val haptics = LocalHapticFeedback.current
    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "del")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        keys.chunked(3).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                row.forEach { key ->
                    when (key) {
                        "" -> Spacer(Modifier.weight(1f).height(62.dp))
                        "del" -> Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(62.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable(enabled = enabled) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onBackspace()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Backspace,
                                contentDescription = "Delete",
                                tint = if (onDark) Kp.White else Kp.Ink
                            )
                        }
                        else -> Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(62.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (onDark) Kp.InkSoft else Kp.Card)
                                .border(1.dp, if (onDark) Kp.InkLine else Kp.Border, RoundedCornerShape(18.dp))
                                .clickable(enabled = enabled) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDigit(key[0])
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                key,
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontFamily = BarlowCondensed,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 28.sp
                                ),
                                color = if (onDark) Kp.White else Kp.Ink
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SplashScreen() {
    Box(
        modifier = Modifier.fillMaxSize().background(Kp.Ink),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BrandMark()
            Spacer(Modifier.height(20.dp))
            KpLoader(color = Kp.HiVis)
        }
    }
}

/** First-run entry: welcome, workspace setup, or sign-in to an existing workspace. */
@Composable
fun AuthFlow(repo: AppRepository, ui: AppUi) {
    var screen by rememberSaveable { mutableStateOf("welcome") }
    var prefillUrl by rememberSaveable { mutableStateOf(ui.workspaceUrl) }
    when (screen) {
        "setup" -> SetupScreen(repo, onBack = { screen = "welcome" })
        "signin" -> SignInScreen(repo, defaultUrl = prefillUrl, onBack = { screen = "welcome" })
        else -> WelcomeScreen(
            onSetup = { screen = "setup" },
            onSignIn = { screen = "signin" }
        )
    }
}

@Composable
private fun WelcomeScreen(onSetup: () -> Unit, onSignIn: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Kp.Ink)
            .windowInsetsPadding(WindowInsets.statusBars)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 26.dp)
                .padding(top = 22.dp)
        ) {
            BrandMark()
            Spacer(Modifier.weight(1f))
            Text(
                "CLOCK IN.\nGET PAID\nRIGHT.",
                style = MaterialTheme.typography.displayLarge.copy(fontSize = 62.sp, lineHeight = 58.sp),
                color = Kp.White
            )
            Spacer(Modifier.height(14.dp))
            Text(
                "Face clock-in for busy sites. Works offline, logs to your Google Sheet, and turns the week into payroll for the owner only.",
                style = MaterialTheme.typography.bodyLarge,
                color = Kp.MutedLight
            )
            Spacer(Modifier.weight(1f))
        }
        HazardStrip(height = 12.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Kp.Concrete)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            KpPrimaryButton(
                text = "Set up a new workspace",
                onClick = onSetup,
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Bolt
            )
            KpSecondaryButton(
                text = "Sign in to your workspace",
                onClick = onSignIn,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "One shared phone per site. Your data stays on this phone and in your own Google account.",
                style = MaterialTheme.typography.bodySmall,
                color = Kp.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
            )
        }
    }
}

@Composable
private fun AuthHeader(title: String, subtitle: String, onBack: () -> Unit) {
    Box(Modifier.fillMaxWidth().background(Kp.Ink)) {
        Column(Modifier.windowInsetsPadding(WindowInsets.statusBars)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 20.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Kp.White)
                }
                Spacer(Modifier.weight(1f))
                BrandMark(compact = true)
            }
            Column(Modifier.padding(horizontal = 24.dp).padding(top = 10.dp, bottom = 26.dp)) {
                Text(title, style = MaterialTheme.typography.displaySmall, color = Kp.White)
                Spacer(Modifier.height(6.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Kp.MutedLight)
            }
            HazardStrip(height = 6.dp)
        }
    }
}

@Composable
private fun SetupScreen(repo: AppRepository, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf("") }
    var setupCode by rememberSaveable { mutableStateOf("") }
    var company by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var pin by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Kp.Concrete).imePadding()) {
        AuthHeader(
            title = "New workspace",
            subtitle = "Create the company workspace and the owner account. Make the PIN easy for you to remember and hard for anyone else to guess.",
            onBack = onBack
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            KpTextField(
                value = url,
                onValueChange = { url = it; error = null },
                label = "Web app URL",
                placeholder = "https://script.google.com/macros/s/…/exec",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Next)
            )
            KpTextField(
                value = setupCode,
                onValueChange = { setupCode = it; error = null },
                label = "Setup code",
                placeholder = "Shown in the Apps Script log after setup()",
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next)
            )
            KpTextField(
                value = company,
                onValueChange = { company = it; error = null },
                label = "Company name",
                placeholder = "e.g. Wema Plumbing & Electrical",
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next)
            )
            KpTextField(
                value = name,
                onValueChange = { name = it; error = null },
                label = "Your name (owner)",
                placeholder = "e.g. Grace Wanjiku",
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next)
            )
            KpTextField(
                value = username,
                onValueChange = { username = it.lowercase(); error = null },
                label = "Username",
                placeholder = "e.g. grace",
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KpTextField(
                    value = pin,
                    onValueChange = { v -> pin = v.filter { it.isDigit() }.take(6); error = null },
                    label = "6-digit PIN",
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Next),
                    visualTransformation = PasswordVisualTransformation()
                )
                KpTextField(
                    value = confirm,
                    onValueChange = { v -> confirm = v.filter { it.isDigit() }.take(6); error = null },
                    label = "Confirm PIN",
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                    visualTransformation = PasswordVisualTransformation()
                )
            }
            if (error != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Kp.FlareSoft).padding(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = Kp.FlareDeep, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(error!!, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF6B1E07))
                }
            }
            Spacer(Modifier.height(2.dp))
            KpPrimaryButton(
                text = "Create workspace",
                onClick = {
                    if (pin != confirm) {
                        error = "The two PINs don't match."
                    } else {
                        error = null
                        loading = true
                        scope.launch {
                            val msg = repo.bootstrap(url, setupCode, company, name, username, pin)
                            loading = false
                            if (msg != null) error = msg
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                loading = loading
            )
            Text(
                "Setup only works once. After this, staff sign in with a username and PIN created by the owner.",
                style = MaterialTheme.typography.bodySmall,
                color = Kp.Muted,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }
    }
}

@Composable
fun SignInScreen(
    repo: AppRepository,
    defaultUrl: String,
    onBack: (() -> Unit)?,
    onLockTitle: String? = null
) {
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf(defaultUrl) }
    var username by rememberSaveable { mutableStateOf("") }
    var pin by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Kp.Concrete).imePadding()) {
        if (onBack != null) {
            AuthHeader(
                title = onLockTitle ?: "Sign in",
                subtitle = "Use the username and 6-digit PIN the owner gave you.",
                onBack = onBack
            )
        } else {
            Column(Modifier.fillMaxWidth().background(Kp.Ink).windowInsetsPadding(WindowInsets.statusBars)) {
                Column(Modifier.padding(horizontal = 24.dp).padding(top = 24.dp, bottom = 24.dp)) {
                    Text(onLockTitle ?: "Sign in", style = MaterialTheme.typography.displaySmall, color = Kp.White)
                    Spacer(Modifier.height(6.dp))
                    Text("Use the username and 6-digit PIN the owner gave you.", style = MaterialTheme.typography.bodyMedium, color = Kp.MutedLight)
                }
                HazardStrip(height = 6.dp)
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            KpTextField(
                value = url,
                onValueChange = { url = it; error = null },
                label = "Web app URL",
                placeholder = "https://script.google.com/macros/s/…/exec",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Next)
            )
            KpTextField(
                value = username,
                onValueChange = { username = it.lowercase(); error = null },
                label = "Username",
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next)
            )
            KpTextField(
                value = pin,
                onValueChange = { v -> pin = v.filter { it.isDigit() }.take(6); error = null },
                label = "6-digit PIN",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                visualTransformation = PasswordVisualTransformation()
            )
            if (error != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Kp.FlareSoft).padding(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = Kp.FlareDeep, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(error!!, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF6B1E07))
                }
            }
            Spacer(Modifier.height(2.dp))
            KpPrimaryButton(
                text = "Sign in",
                onClick = {
                    loading = true
                    error = null
                    scope.launch {
                        val msg = repo.signIn(url, username, pin)
                        loading = false
                        if (msg != null) error = msg
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                loading = loading,
                icon = Icons.Rounded.Badge
            )
            Text(
                "First time on this phone? You need internet for the first sign-in. After that you can unlock offline with your PIN.",
                style = MaterialTheme.typography.bodySmall,
                color = Kp.Muted,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }
    }
}

/**
 * App lock: pick a saved profile (or the current one) and enter its 6-digit PIN.
 * PINs are verified locally against a salted hash; the session token lives in Keystore-encrypted storage.
 */
@Composable
fun LockScreen(repo: AppRepository, ui: AppUi) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var pin by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var showForget by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    if (showAdd) {
        SignInScreen(
            repo = repo,
            defaultUrl = ui.workspaceUrl,
            onBack = { showAdd = false },
            onLockTitle = "Add a profile"
        )
        return
    }

    val accounts = ui.accounts
    val selectedAccount: CachedAccount? = accounts.firstOrNull { it.userId == selected }
        ?: if (selected == null) accounts.firstOrNull { it.userId == ui.currentUser?.userId } ?: accounts.singleOrNull() else null

    // When only one profile exists, select it automatically so the PIN pad is immediately usable.
    LaunchedEffect(accounts.size, ui.currentUser?.userId) {
        if (accounts.size == 1) selected = accounts.first().userId
    }

    Box(Modifier.fillMaxSize().background(Kp.Ink)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BrandMark(compact = true)
                Spacer(Modifier.weight(1f))
                if (accounts.isNotEmpty() || ui.workspaceUrl.isNotBlank()) {
                    TextButton(onClick = { showAdd = true }) {
                        Text("Add profile", style = MaterialTheme.typography.labelMedium, color = Kp.HiVis)
                    }
                }
            }

            if (accounts.isEmpty()) {
                Spacer(Modifier.weight(1f))
                Icon(Icons.Rounded.Lock, contentDescription = null, tint = Kp.Muted, modifier = Modifier.size(40.dp))
                Spacer(Modifier.height(12.dp))
                Text("No saved profiles", style = MaterialTheme.typography.headlineSmall, color = Kp.White)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Sign in online once to set up this phone for your workspace.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Kp.MutedLight,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(18.dp))
                KpPrimaryButton(text = "Sign in", onClick = { showAdd = true }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = { showForget = true }) {
                    Text("Reset this phone", style = MaterialTheme.typography.labelMedium, color = Kp.Muted)
                }
                Spacer(Modifier.weight(1f))
            } else if (selectedAccount == null) {
                Spacer(Modifier.height(20.dp))
                Text(
                    "WHO'S CLOCKING IN?",
                    style = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 1.2.sp),
                    color = Kp.White
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    ui.org?.name?.takeIf { it.isNotBlank() } ?: accounts.firstOrNull()?.orgName.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Kp.MutedLight
                )
                Spacer(Modifier.height(18.dp))
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    accounts.forEach { acc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(Kp.InkSoft)
                                .border(1.dp, Kp.InkLine, RoundedCornerShape(18.dp))
                                .clickable {
                                    selected = acc.userId
                                    pin = ""
                                    error = null
                                }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Avatar(acc.name, size = 46.dp, background = Kp.HiVis, foreground = Kp.Ink)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(acc.name, style = MaterialTheme.typography.titleMedium, color = Kp.White, maxLines = 1)
                                Text("@${acc.username}", style = MaterialTheme.typography.bodySmall, color = Kp.MutedLight, maxLines = 1)
                            }
                            RoleChip(acc.role, onDark = true)
                        }
                    }
                }
                TextButton(onClick = { showForget = true }) {
                    Text("Use a different workspace", style = MaterialTheme.typography.labelMedium, color = Kp.Muted)
                }
            } else {
                val acc = selectedAccount
                Spacer(Modifier.height(10.dp))
                if (accounts.size > 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        accounts.forEach { a ->
                            val active = a.userId == acc.userId
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (active) Kp.InkSoft else Color.Transparent)
                                    .border(1.dp, if (active) Kp.HiVis else Kp.InkLine, RoundedCornerShape(50))
                                    .clickable { selected = a.userId; pin = ""; error = null }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(initialsOf(a.name), style = MaterialTheme.typography.labelMedium, color = if (active) Kp.HiVis else Kp.MutedLight)
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                } else {
                    Spacer(Modifier.height(18.dp))
                }
                Avatar(acc.name, size = 74.dp, background = Kp.HiVis, foreground = Kp.Ink)
                Spacer(Modifier.height(12.dp))
                Text(acc.name, style = MaterialTheme.typography.headlineMedium, color = Kp.White, textAlign = TextAlign.Center)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "@${acc.username} · ${acc.orgName.ifBlank { "Workspace" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Kp.MutedLight
                    )
                    RoleChip(acc.role, onDark = true)
                }
                Spacer(Modifier.height(16.dp))

                if (ui.sessionExpired) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF3A2118))
                            .border(1.dp, Kp.Flare, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = Kp.Flare, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            ui.syncMessage ?: "Your session ended. Enter your PIN to sign in again.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Kp.White
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }

                Text(
                    error ?: if (loading) "Checking your PIN…" else "Enter your 6-digit PIN",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (error != null) Kp.Flare else Kp.MutedLight,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.height(22.dp)
                )
                Spacer(Modifier.height(12.dp))
                PinDots(count = pin.length, onDark = true, error = error != null)

                Spacer(Modifier.weight(1f))
                PinPad(
                    enabled = !loading,
                    onDigit = { digit ->
                        if (loading) return@PinPad
                        error = null
                        if (pin.length < 6) pin += digit
                        if (pin.length == 6) {
                            val submitted = pin
                            loading = true
                            scope.launch {
                                val msg = repo.unlockWithPin(acc.userId, submitted)
                                loading = false
                                if (msg != null) {
                                    error = msg
                                    pin = ""
                                }
                            }
                        }
                    },
                    onBackspace = {
                        error = null
                        pin = pin.dropLast(1)
                    }
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { selected = null; pin = ""; error = null }) {
                        Text("Other profile", style = MaterialTheme.typography.labelMedium, color = Kp.MutedLight)
                    }
                    TextButton(onClick = { showForget = true }) {
                        Text("Use a different workspace", style = MaterialTheme.typography.labelMedium, color = Kp.MutedLight)
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }

    if (showForget) {
        KpDialog(
            onDismiss = { showForget = false },
            title = "Use a different workspace?",
            confirmText = "Remove from this phone",
            destructive = true,
            onConfirm = {
                showForget = false
                repo.forgetWorkspace()
            }
        ) {
            Text(
                "This deletes the saved profiles, queued attendance and face templates from this phone. Anything not yet synced will be lost. The Google Sheets are not affected.",
                style = MaterialTheme.typography.bodyMedium,
                color = Kp.Muted
            )
        }
    }
}

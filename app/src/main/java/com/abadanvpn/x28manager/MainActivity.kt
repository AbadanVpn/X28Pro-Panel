package com.abadanvpn.x28manager

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Shapes
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal val Vazir = FontFamily(
    Font(R.font.vazirmatn_regular, FontWeight.Normal),
    Font(R.font.vazirmatn_medium, FontWeight.Medium),
    Font(R.font.vazirmatn_bold, FontWeight.Bold)
)

internal val Bg = Color(0xFF04060F)
internal val CardBg = Color(0xFF0C1428)
internal val Accent = Color(0xFF38BDF8)
internal val Accent2 = Color(0xFF818CF8)
internal val Accent3 = Color(0xFFFB923C)
internal val Muted = Color(0xFF94A3B8)

/**
 * Every dialog in the app goes through here so secondary windows match
 * the main glass-navy theme (same navy surface, 24dp corners and
 * gradient border as [SectionCard]) instead of Material's default grey.
 */
@Composable
internal fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = title,
        text = text,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
        modifier = Modifier.border(
            1.dp,
            Brush.linearGradient(
                listOf(Color(0x665EA8FF), Color(0x22818CF8), Color(0x33FB923C))
            ),
            RoundedCornerShape(24.dp)
        ),
        shape = RoundedCornerShape(24.dp),
        containerColor = Color(0xFF0D1730),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFCBD5E1),
        tonalElevation = 0.dp
    )
}

/** Muted cancel/dismiss button used inside dialogs. */
@Composable
internal fun DialogCancelButton(onClick: () -> Unit, label: String = tr("انصراف")) {
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = Muted)
    ) { Text(label) }
}

/** Eye toggle shown inside every password field. */
@Composable
internal fun PasswordEyeToggle(visible: Boolean, onToggle: () -> Unit) {
    TextButton(
        onClick = onToggle,
        modifier = Modifier
            .size(48.dp)
            .semantics {
                contentDescription =
                    tr(if (visible) "پنهان‌کردن رمز" else "نمایش رمز")
            }
    ) {
        Canvas(modifier = Modifier.size(24.dp)) {
            val stroke = 1.8.dp.toPx()
            drawOval(
                color = Muted,
                topLeft = androidx.compose.ui.geometry.Offset(1.dp.toPx(), 5.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(size.width - 2.dp.toPx(), size.height - 10.dp.toPx()),
                style = Stroke(width = stroke)
            )
            drawCircle(color = Muted, radius = 3.2.dp.toPx(), center = center)
            if (!visible) {
                drawLine(
                    color = Muted,
                    start = androidx.compose.ui.geometry.Offset(3.dp.toPx(), size.height - 3.dp.toPx()),
                    end = androidx.compose.ui.geometry.Offset(size.width - 3.dp.toPx(), 3.dp.toPx()),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}


/** Password text field with an eye toggle to show/hide the value. */
@Composable
internal fun EyePasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (visible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        trailingIcon = {
            PasswordEyeToggle(visible) { visible = !visible }
        },
        modifier = modifier
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF2563EB),
                    onPrimary = Color.White,
                    secondary = Accent2,
                    onSecondary = Color.White,
                    surfaceVariant = Color(0xFF16213A),
                    onSurfaceVariant = Color(0xFFCBD5E1),
                    outline = Color(0xFF475569),
                    outlineVariant = Color(0xFF2A3A5C),
                    background = Bg,
                    surface = CardBg,
                    onBackground = Color.White,
                    onSurface = Color.White,
                    // Dialogs/menus/text-fields use the surface-container
                    // roles; keep them navy glass, not Material grey.
                    surfaceDim = Color(0xFF070D1F),
                    surfaceBright = Color(0xFF1B2A4A),
                    surfaceContainerLowest = Color(0xFF050A18),
                    surfaceContainerLow = Color(0xFF0A1128),
                    surfaceContainer = Color(0xFF0D1730),
                    surfaceContainerHigh = Color(0xFF111E3C),
                    surfaceContainerHighest = Color(0xFF16264A),
                    primaryContainer = Color(0xFF1E3A8A),
                    onPrimaryContainer = Color(0xFFDBEAFE),
                    secondaryContainer = Color(0xFF1E2A4A),
                    onSecondaryContainer = Color(0xFFE0E7FF),
                    tertiary = Accent3,
                    onTertiary = Color.White,
                    error = Color(0xFFFCA5A5),
                    onError = Color(0xFF450A0A),
                    errorContainer = Color(0xFF3B1420),
                    onErrorContainer = Color(0xFFFECACA),
                    scrim = Color(0xCC02040A)
                ),
                shapes = Shapes(
                    extraSmall = RoundedCornerShape(8.dp),
                    small = RoundedCornerShape(12.dp),
                    medium = RoundedCornerShape(16.dp),
                    large = RoundedCornerShape(24.dp),
                    extraLarge = RoundedCornerShape(24.dp)
                ),
                typography = MaterialTheme.typography.copy(
                    bodyLarge = MaterialTheme.typography.bodyLarge.copy(fontFamily = Vazir),
                    bodyMedium = MaterialTheme.typography.bodyMedium.copy(fontFamily = Vazir),
                    titleLarge = MaterialTheme.typography.titleLarge.copy(fontFamily = Vazir),
                    titleMedium = MaterialTheme.typography.titleMedium.copy(fontFamily = Vazir),
                    labelLarge = MaterialTheme.typography.labelLarge.copy(fontFamily = Vazir)
                )
            ) {
                App()
            }
        }
    }
}

@Composable
private fun App() {
    val context = LocalContext.current
    val store = remember { SecureStore(context).also { Lang.en = it.english } }
    CompositionLocalProvider(
        LocalLayoutDirection provides
            if (Lang.en) LayoutDirection.Ltr else LayoutDirection.Rtl,
        LocalContentColor provides Color.White
    ) {
        AppBackground {
            AppContent(store)
        }
    }
}

@Composable
internal fun AppBackground(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF070B1D), Color(0xFF04060F), Color(0xFF0A0618))
                )
            )
    ) {
        Box(
            Modifier
                .size(420.dp)
                .align(Alignment.TopEnd)
                .background(
                    Brush.radialGradient(
                        listOf(Color(0x553B82F6), Color.Transparent)
                    )
                )
        )
        Box(
            Modifier
                .size(380.dp)
                .align(Alignment.CenterEnd)
                .background(
                    Brush.radialGradient(
                        listOf(Color(0x44F97316), Color.Transparent)
                    )
                )
        )
        Box(
            Modifier
                .size(420.dp)
                .align(Alignment.BottomStart)
                .background(
                    Brush.radialGradient(
                        listOf(Color(0x447C3AED), Color.Transparent)
                    )
                )
        )
        content()
    }
}

@Composable
internal fun SocialIconButton(telegram: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.Icon(
        painter = androidx.compose.ui.res.painterResource(
            if (telegram) R.drawable.ic_telegram else R.drawable.ic_github
        ),
        contentDescription = if (telegram) "Telegram" else "GitHub",
        tint = Muted,
        modifier = Modifier.size(24.dp).clickable { onClick() }
    )
}

@Composable
internal fun LanguageToggle(store: SecureStore) {
    val scope = rememberCoroutineScope()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            "FA",
            color = if (!Lang.en) Accent else Muted,
            fontWeight = if (!Lang.en) FontWeight.Bold else FontWeight.Normal,
            fontSize = 15.sp,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable {
                    Lang.en = false
                    scope.launch(Dispatchers.IO) { store.english = false }
                }
                .padding(horizontal = 14.dp, vertical = 12.dp)
        )
        Text("|", color = Muted, fontSize = 13.sp)
        Text(
            "EN",
            color = if (Lang.en) Accent else Muted,
            fontWeight = if (Lang.en) FontWeight.Bold else FontWeight.Normal,
            fontSize = 15.sp,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable {
                    Lang.en = true
                    scope.launch(Dispatchers.IO) { store.english = true }
                }
                .padding(horizontal = 14.dp, vertical = 12.dp)
        )
    }
}

@Composable
private fun AppContent(store: SecureStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var ip by remember { mutableStateOf(store.ip) }
    var username by remember { mutableStateOf(store.username) }
    var password by remember { mutableStateOf("") }
    // The pair the prefilled saved password belongs to; editing ip
    // or username away from it clears the prefill so the saved
    // password can never be sent to another panel/account.
    var savedPasswordFor by remember {
        mutableStateOf<Pair<String, String>?>(null)
    }
    var savedPasswordValue by remember { mutableStateOf("") }
    // Keystore decryption must not run on the main thread.
    LaunchedEffect(Unit) {
        if (store.rememberPassword) {
            val boundIp = store.ip
            val boundUsername = store.username
            val saved = withContext(Dispatchers.IO) {
                store.loadPassword(boundIp, boundUsername)
            }
            if (saved.isNotEmpty() && password.isEmpty() &&
                ip == boundIp && username == boundUsername
            ) {
                password = saved
                savedPasswordValue = saved
                savedPasswordFor = boundIp to boundUsername
            }
        }
    }
    fun clearPrefillIfPairChanged(newIp: String, newUsername: String) {
        val bound = savedPasswordFor ?: return
        if ((newIp != bound.first || newUsername != bound.second) &&
            password == savedPasswordValue
        ) {
            password = ""
        }
    }
    var rememberPassword by remember { mutableStateOf(store.rememberPassword) }
    var showPassword by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var client by remember { mutableStateOf<ModemClient?>(null) }
    var tab by remember { mutableStateOf(0) }
    var subTab by remember { mutableStateOf(0) }
    var drawerOpen by remember { mutableStateOf(false) }
    var expandedGroup by remember { mutableStateOf(0) }
    var autoRefresh by remember { mutableStateOf(true) }
    var lastRefresh by remember { mutableStateOf("") }
    var lastRefreshDashboardOnly by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    // Bumped after every Wi-Fi save so the QR card remounts and
    // re-reads SSID/key instead of showing the pre-save QR.
    var wifiQrRefresh by remember { mutableIntStateOf(0) }
    // Bumped on every fetch/login/logout so a stale in-flight fetch can
    // never overwrite fresher results or resurrect a logged-out session.
    var fetchGeneration by remember { mutableIntStateOf(0) }
    // True while any fetch runs; auto-refresh skips instead of cancelling
    // an in-flight manual fetch.
    var fetchInFlight by remember { mutableStateOf(false) }
    val results = remember { mutableStateMapOf<Int, CmdResult>() }
    // Fetch/refresh work lives here so logout can cancel it in flight;
    // cancelling children leaves the scope usable for the next login.
    val sessionScope = rememberCoroutineScope()
    // Pending best-effort modem logout of the previous session. It is
    // delayed briefly and cancelled if a new login starts, so a slow
    // old logout can never kill the freshly created session.
    var pendingLogoutJob by remember { mutableStateOf<Job?>(null) }

    fun clearSession(message: String?, forgetPassword: Boolean = false) {
        fetchGeneration++
        fetchInFlight = false
        sessionScope.coroutineContext.cancelChildren()
        val oldClient = client
        client = null
        results.clear()
        lastRefresh = ""
        notice = null
        loading = false
        drawerOpen = false
        tab = 0
        subTab = 0
        expandedGroup = 0
        if (!rememberPassword || forgetPassword) password = ""
        if (forgetPassword) {
            scope.launch { withContext(Dispatchers.IO) { store.clearPassword() } }
        }
        if (message != null) error = message
        // Best-effort modem logout on expiry / password change / reset /
        // reboot / manual logout alike; never blocks the UI. The short
        // delay gives a quick re-login the chance to cancel it (the
        // login path cancels pendingLogoutJob before signing in).
        if (oldClient != null) {
            pendingLogoutJob?.cancel()
            pendingLogoutJob = scope.launch {
                delay(3_000)
                withContext(Dispatchers.IO) { oldClient.logout() }
            }
        }
    }

    suspend fun fetchAllInternal(
        activeClient: ModemClient,
        onlyDashboard: Boolean,
        generation: Int
    ) {
        val commands = if (onlyDashboard) {
            ModemClient.READ_COMMANDS.filter { it.first in listOf(401, 113) }
        } else {
            ModemClient.READ_COMMANDS
        }
        var expired = false
        var anySuccess = false
        for ((cmd, title) in commands) {
            if (generation != fetchGeneration) return
            val result = withContext(Dispatchers.IO) {
                activeClient.getCmd(cmd, title)
            }
            // Generation check and result write happen together on the
            // main thread, so a stale fetch can never slip a write in
            // after logout / a newer fetch has taken over, and the
            // snapshot map is only ever written from the main thread.
            val accepted = withContext(Dispatchers.Main) {
                if (generation != fetchGeneration) {
                    false
                } else {
                    if (result.ok) anySuccess = true
                    results[cmd] = result
                    if (result.sessionExpired) expired = true
                    true
                }
            }
            if (!accepted || expired) break
        }
        if (generation != fetchGeneration) return
        if (expired) {
            if (client === activeClient) {
                clearSession(tr("نشست منقضی شده؛ دوباره وارد شو"))
            }
            return
        }
        // Only stamp "updated" when at least one dashboard command
        // actually succeeded; an all-failed fetch is not an update.
        if (anySuccess) {
            lastRefreshDashboardOnly = onlyDashboard
            lastRefresh = java.text.SimpleDateFormat(
                "HH:mm:ss", java.util.Locale.US
            ).format(java.util.Date())
        }
    }

    suspend fun fetchAll(activeClient: ModemClient, onlyDashboard: Boolean = false) {
        // Auto-refresh must never cancel a manual fetch in flight.
        if (onlyDashboard && fetchInFlight) return
        fetchInFlight = true
        val generation = ++fetchGeneration
        try {
            fetchAllInternal(activeClient, onlyDashboard, generation)
        } finally {
            // Always clear our own flag; a stale fetch may also clear
            // it when the session is gone (nobody else owns it then),
            // but never when a newer fetch/session has taken over.
            if (generation == fetchGeneration || client == null) {
                fetchInFlight = false
            }
        }
    }

    LaunchedEffect(client, autoRefresh) {
        val active = client ?: return@LaunchedEffect
        while (autoRefresh) {
            delay(10_000)
            if (client === active) fetchAll(active, onlyDashboard = true)
        }
    }

    if (client == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            LanguageToggle(store)
            Spacer(Modifier.height(24.dp))
            Text("X28Pro Panel", fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Box(
                Modifier
                    .padding(top = 10.dp)
                    .width(72.dp)
                    .height(4.dp)
                    .background(
                        Brush.horizontalGradient(listOf(Accent, Accent2, Accent3)),
                        RoundedCornerShape(2.dp)
                    )
            )
            Spacer(Modifier.height(6.dp))
            Text(
                tr("کنترل مودم ZLT X28 Pro از روی شبکه‌ی خانه"),
                color = Muted, fontSize = 15.sp
            )
            Spacer(Modifier.height(28.dp))

            OutlinedTextField(
                value = ip,
                onValueChange = {
                    ip = it.trim()
                    clearPrefillIfPairChanged(ip, username)
                },
                label = { Text(tr("آدرس پنل مودم")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = username,
                onValueChange = {
                    username = it.trim()
                    clearPrefillIfPairChanged(ip, username)
                },
                label = { Text(tr("نام کاربری")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = password, onValueChange = { password = it },
                label = { Text(tr("رمز پنل")) },
                singleLine = true,
                visualTransformation = if (showPassword) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    PasswordEyeToggle(showPassword) { showPassword = !showPassword }
                },
                modifier = Modifier.fillMaxWidth()
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = rememberPassword,
                    onCheckedChange = { rememberPassword = it }
                )
                Text(tr("رمز را روی همین گوشی ذخیره کن (رمزنگاری‌شده)"), fontSize = 14.sp)
            }

            error?.let {
                // Stored login error re-localizes on a FA/EN switch.
                Text(trStatus(it), color = Color(0xFFFCA5A5), fontSize = 14.sp)
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    if (ip.isEmpty() || username.isEmpty() || password.isEmpty()) {
                        error = tr("آدرس، نام کاربری و رمز را کامل کن")
                        return@Button
                    }
                    // The panel is plain HTTP: only a private LAN address
                    // may ever receive the panel password.
                    val panelIp = Validators.normalizeDigits(
                        ip.trim()
                            .removePrefix("http://")
                            .removePrefix("https://")
                            .substringBefore("/")
                            .trim()
                    )
                    if (!ModemClient.isPrivateIp(panelIp)) {
                        error = tr(
                            "آدرس پنل باید یک IP خصوصی داخل شبکه‌ی خانه باشد، مثل 192.168.70.1"
                        )
                        return@Button
                    }
                    ip = panelIp
                    loading = true
                    error = null
                    scope.launch {
                        var loginClient: ModemClient? = null
                        try {
                            // A new login supersedes the previous
                            // session's delayed logout.
                            pendingLogoutJob?.cancel()
                            pendingLogoutJob = null
                            val newClient = ModemClient(context, panelIp)
                            loginClient = newClient
                            newClient.onSessionExpired = {
                                scope.launch {
                                    if (client === newClient) {
                                        clearSession(
                                            tr("نشست منقضی شده؛ دوباره وارد شو")
                                        )
                                    }
                                }
                            }
                            withContext(Dispatchers.IO) {
                                newClient.login(username, password)
                            }
                            // All SecureStore work off the main thread;
                            // rememberPassword turns true only after the
                            // password is actually saved.
                            val passwordSaved = withContext(Dispatchers.IO) {
                                store.ip = panelIp
                                store.username = username
                                if (rememberPassword) {
                                    val saved = store.savePassword(
                                        password, panelIp, username
                                    )
                                    store.rememberPassword = saved
                                    saved
                                } else {
                                    val cleared = store.clearPassword()
                                    store.rememberPassword = false
                                    cleared
                                }
                            }
                            // Capture the intent first: flipping
                            // rememberPassword off on a failed save must
                            // not turn the notice into the "delete
                            // failed" message below.
                            val wantedRemember = rememberPassword
                            if (!passwordSaved && wantedRemember) {
                                rememberPassword = false
                            }
                            notice = when {
                                passwordSaved -> null
                                wantedRemember -> tr(
                                    "رمز روی گوشی ذخیره نشد؛ دفعه‌ی بعد باید دوباره واردش کنی."
                                )
                                else -> tr("حذف رمز ذخیره‌شده ناموفق بود.")
                            }
                            results.clear()
                            tab = 0
                            subTab = 0
                            expandedGroup = 0
                            client = newClient
                            fetchAll(newClient)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = loginClient?.friendlyError(e)
                                ?: tr("ورود ناموفق بود")
                        } finally {
                            loading = false
                        }
                    }
                },
                enabled = !loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp), color = Color.Black
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Text(tr("ورود به مودم"), fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))
            Text(
                tr("گوشی باید روی وای‌فای همین مودم باشد و VPN خاموش باشد. ") +
                    tr("رمز فقط به خود مودم فرستاده می‌شود و از گوشی خارج نمی‌شود."),
                color = Muted, fontSize = 13.sp
            )
            Text(
                tr("نسخه %s — بیشتر بخش‌های پنل؛ آپلود فریمور، Restore و دانلود فایل لاگ/تشخیص فقط در پنل وب").format(
                    if (Lang.en) BuildConfig.VERSION_NAME
                    else faDigits(BuildConfig.VERSION_NAME)
                ),
                color = Muted, fontSize = 12.sp
            )
            Spacer(Modifier.height(34.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SocialIconButton(telegram = true) {
                    try {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/Abadanvpn"))
                        )
                    } catch (e: Exception) {
                        error = tr("باز کردن لینک ممکن نشد.")
                    }
                }
                Spacer(Modifier.width(28.dp))
                SocialIconButton(telegram = false) {
                    try {
                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://github.com/AbadanVpn/X28Pro-Panel")
                            )
                        )
                    } catch (e: Exception) {
                        error = tr("باز کردن لینک ممکن نشد.")
                    }
                }
            }
        }
        return
    }

    val activeClient = client!!
    // Back closes the drawer first instead of leaving the app.
    BackHandler(enabled = drawerOpen) { drawerOpen = false }
    val groups = listOf(
        tr("داشبورد") to listOf(tr("داشبورد")),
        tr("وضعیت سیستم") to listOf(tr("اطلاعات WAN"), tr("اطلاعات DHCP"), tr("اطلاعات وای‌فای ۲٫۴"), tr("اطلاعات وای‌فای ۵"), tr("اطلاعات دستگاه"), tr("اطلاعات تشخیص")),
        tr("اینترنت") to listOf(tr("تنظیمات شبکه"), tr("تنظیمات APN"), tr("عملکرد سیم‌کارت"), tr("نحوه‌ی نمایش 4G/5G"), tr("پیکربندی UE"), tr("تنظیمات ترافیک")),
        tr("وای‌فای") to listOf(tr("تنظیمات ۲٫۴ گیگاهرتز"), tr("پیشرفته ۲٫۴ گیگاهرتز"), tr("تنظیمات ۵ گیگاهرتز"), tr("پیشرفته ۵ گیگاهرتز"), "WPS", tr("لیست سیاه/سفید"), tr("پوشش و NFC")),
        tr("دستگاه") to listOf("DHCP", "VLAN", tr("مسیریابی"), tr("دمای هوشمند"), "VPN", tr("صدا"), "TR069", "TR369", tr("پورتال اختصاصی"), tr("خواب خودکار"), "SNMP", tr("تبادل"), "IP Passthrough", tr("پیشرفته"), tr("آنلاک سیم"), "MESH", tr("آنتن هوشمند")),
        "USSD" to listOf("USSD"),
        tr("پیامک") to listOf(tr("پیامک")),
        tr("دفترچه تلفن") to listOf(tr("دفترچه تلفن")),
        tr("فایروال") to listOf(tr("کلید فایروال"), "DMZ", tr("فوروارد پورت"), tr("قانون‌های فیلتر"), tr("فیلتر URL"), tr("اتصال IP و مک"), "DDOS", tr("محدودیت سرعت"), tr("شتاب‌دهنده‌ی بازی"), "UPNP", tr("وب از راه دور"), tr("کنترل دسترسی")),
        tr("والدین") to listOf(tr("کنترل والدین")),
        tr("مدیریت") to listOf(tr("تنظیمات سیستم"), tr("زمان‌بندی"), tr("لاگ سیستم"), tr("خروجی لاگ"), tr("اطلاعات لاگ"), tr("به‌روزرسانی سیستم"), "FOTA", tr("به‌روزرسانی خودکار سیستم"), tr("دستور AT"), tr("تشخیص"), tr("خودآزمایی دستگاه"), tr("ری‌استارت"))
    )
    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr("مودم X28 Pro"),
                    fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    color = Color.White, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                LanguageToggle(store)
                TextButton(
                    onClick = {
                        sessionScope.launch {
                            loading = true
                            try {
                                fetchAll(activeClient)
                            } finally {
                                loading = false
                            }
                        }
                    },
                    enabled = !loading,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("↻", fontSize = 22.sp, color = Accent) }
                TextButton(
                    onClick = {
                        // Leave to the login screen at once and cancel
                        // in-flight fetches; clearSession also does the
                        // best-effort modem logout in the background.
                        clearSession(null)
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text(tr("خروج")) }
            }
            Text(
                tr("%s • سطح دسترسی: %s").format(ip, tr(levelName(activeClient.level))) +
                    if (lastRefresh.isNotEmpty()) {
                        // Auto-refresh only re-reads the dashboard commands
                        // (401/113); say so instead of implying a full read.
                        val shownTime =
                            if (Lang.en) lastRefresh else faDigits(lastRefresh)
                        if (lastRefreshDashboardOnly) {
                            tr(" • داشبورد به‌روزرسانی %s").format(shownTime)
                        } else {
                            tr(" • به‌روزرسانی %s").format(shownTime)
                        }
                    } else {
                        ""
                    },
                color = Muted, fontSize = 12.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            notice?.let {
                Text(
                    // Stored notice re-localizes on a FA/EN switch.
                    trStatus(it), color = Color(0xFFFDBA74), fontSize = 12.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .background(Color(0x99131E3A), RoundedCornerShape(16.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            TextButton(
                onClick = { expandedGroup = tab; drawerOpen = true },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("☰", fontSize = 22.sp, color = Accent)
            }
            Column(modifier = Modifier.weight(1f)) {
                if (groups[tab].second.size > 1) {
                    Text(
                        groups[tab].first, color = Muted, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    groups[tab].second[subTab],
                    color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Switch(checked = autoRefresh, onCheckedChange = { autoRefresh = it })
                Text(tr("به‌روزرسانی خودکار"), color = Muted, fontSize = 10.sp)
            }
        }

        if (loading && results.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Accent)
            }
            return@Column
        }

        // Keyed by tab/subtab so the scroll position resets to the
        // top on every section change instead of carrying over.
        val contentScrollState = remember(tab, subTab) { ScrollState(0) }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(contentScrollState)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when (tab to subTab) {
                0 to 0 -> { DashboardTab(results); StatusExtrasCard(activeClient, results) }
                1 to 0 -> { InfoTab(results, listOf(133, 205)); NeighborCard(activeClient) }
                1 to 1 -> {
                    DevicesTab(results, 223)
                    InfoCard(activeClient, 208, tr("اطلاعات LAN"))
                    InfoCard(activeClient, 291, tr("اطلاعات WAN چندگانه"))
                }
                1 to 2 -> DevicesTab(results, 224)
                1 to 3 -> DevicesTab(results, 225)
                1 to 4 -> InfoTab(results, listOf(207, 43))
                1 to 5 -> { CalibrationCard(activeClient); DiagnosticsTab(context, ip, activeClient.level, results) }
                2 to 0 -> { NetworkModeCard(activeClient); NetworkExtrasCard(activeClient); PlmnCard(activeClient); NetworkSystemTab(activeClient, results, showReboot = false) {} }
                2 to 1 -> { ApnTab(activeClient); MultiApnCard(activeClient) }
                2 to 2 -> { SimPinCard(activeClient); SimSwitchCard(activeClient); EsimCard(activeClient) }
                2 to 3 -> DisplaySolutionCard(activeClient)
                2 to 4 -> { UeConfigCard(activeClient); NrThresholdCard(activeClient) }
                2 to 5 -> TrafficCard(activeClient)
                3 to 0 -> {
                    WifiSettingsTab(activeClient, cmd = 2, onSaved = { wifiQrRefresh++ })
                    key(wifiQrRefresh) { WifiQrCard(activeClient, cmd = 2) }
                    AuxSsidCard(activeClient, 2, 1, tr("SSID اضافی ۱ — ۲٫۴ گیگاهرتز"))
                    AuxSsidCard(activeClient, 2, 2, tr("SSID اضافی ۲ — ۲٫۴ گیگاهرتز"))
                    AuxSsidCard(activeClient, 2, 3, tr("SSID اضافی ۳ — ۲٫۴ گیگاهرتز"))
                }
                3 to 1 -> WifiAdvancedCard(activeClient, 230, tr("وای‌فای پیشرفته ۲٫۴ گیگاهرتز"), false)
                3 to 2 -> {
                    WifiSettingsTab(activeClient, cmd = 211, onSaved = { wifiQrRefresh++ })
                    key(wifiQrRefresh) { WifiQrCard(activeClient, cmd = 211) }
                    AuxSsidCard(activeClient, 211, 1, tr("SSID اضافی ۱ — ۵ گیگاهرتز"))
                    AuxSsidCard(activeClient, 211, 2, tr("SSID اضافی ۲ — ۵ گیگاهرتز"))
                    AuxSsidCard(activeClient, 211, 3, tr("SSID اضافی ۳ — ۵ گیگاهرتز"))
                }
                3 to 3 -> { WifiAdvancedCard(activeClient, 231, tr("وای‌فای پیشرفته ۵ گیگاهرتز"), true); TpcCard(activeClient) }
                3 to 4 -> { WpsCard(activeClient, 0, tr("WPS — ۲٫۴ گیگاهرتز")); WpsCard(activeClient, 1, tr("WPS — ۵ گیگاهرتز")) }
                3 to 5 -> { WifiMacListCard(activeClient, "1", tr("لیست سیاه/سفید مک — ۲٫۴ گیگاهرتز")); WifiMacListCard(activeClient, "0", tr("لیست سیاه/سفید مک — ۵ گیگاهرتز")) }
                3 to 6 -> { WifiPowerCard(activeClient); NfcCard(activeClient) }
                4 to 0 -> { DhcpCard(activeClient); ReservationCard(activeClient); MultiDhcpCard(activeClient) }
                4 to 1 -> VlanCard(activeClient)
                4 to 2 -> { RouteCard(activeClient); ArpAgingCard(activeClient) }
                4 to 3 -> TemperatureCard(activeClient)
                4 to 4 -> { VpnCard(activeClient); GreCard(activeClient); L2tpv3Card(activeClient); VxlanCard(activeClient); IpsecCard(activeClient); SliceCard(activeClient) }
                4 to 5 -> VoiceCard(activeClient)
                4 to 6 -> Tr069Card(activeClient)
                4 to 7 -> Tr369Card(activeClient)
                4 to 8 -> PortalCard(activeClient)
                4 to 9 -> AutoSleepCard(activeClient)
                4 to 10 -> SnmpCard(activeClient)
                4 to 11 -> ExchangeCard(activeClient)
                4 to 12 -> IpPassthroughCard(activeClient)
                4 to 13 -> { DdnsCard(activeClient); BandLockCard(activeClient); PciLockCard(activeClient); PhyCellLockCard(activeClient); AlgCard(activeClient); MultiWanCard(activeClient); NetChangeCard(activeClient); WanLinkDetectCard(activeClient) }
                4 to 14 -> SimUnlockCard(activeClient)
                4 to 15 -> MeshCard(activeClient)
                4 to 16 -> AntennaCard(activeClient)
                5 to 0 -> UssdCard(activeClient)
                6 to 0 -> SmsUssdTab(activeClient, showUssd = false)
                7 to 0 -> PhonebookTab(activeClient)
                8 to 0 -> FirewallSwitchCard(activeClient)
                8 to 1 -> DmzCard(activeClient)
                8 to 2 -> PortForwardCard(activeClient)
                8 to 3 -> FiltersTab(activeClient, urlOnly = false)
                8 to 4 -> FiltersTab(activeClient, urlOnly = true)
                8 to 5 -> IpMacBindingCard(activeClient)
                8 to 6 -> DdosCard(activeClient)
                8 to 7 -> SpeedLimitCard(activeClient)
                8 to 8 -> GameAccelCard(activeClient)
                8 to 9 -> UpnpCard(activeClient)
                8 to 10 -> RemoteWebCard(activeClient)
                8 to 11 -> { AccessControlCard(activeClient); AclCard(activeClient); StaticArpCard(activeClient); DefaultFilterCard(activeClient) }
                9 to 0 -> ParentalTab(activeClient)
                10 to 0 -> {
                    ChangePasswordCard(activeClient) { clearSession(tr("نشست بسته شد؛ دوباره وارد شو."), forgetPassword = true) }
                    UsernameCard(activeClient) { message -> clearSession(message) }
                    TimeCard(activeClient); DstCard(activeClient)
                    FactoryResetCard(activeClient) { clearSession(tr("نشست بسته شد؛ دوباره وارد شو."), forgetPassword = true) }
                    SystemSwitchesCard(activeClient); SfpCard(activeClient)
                }
                10 to 1 -> { ScheduleRebootCard(activeClient); WifiScheduleCard(activeClient) }
                10 to 2 -> LogsCard(activeClient, section = 0)
                10 to 3 -> LogsCard(activeClient, section = 1)
                10 to 4 -> LogsCard(activeClient, section = 2)
                10 to 5 -> FirmwareNoteCard()
                10 to 6 -> FotaCard(activeClient)
                10 to 7 -> AutoUpgradeCard(activeClient)
                10 to 8 -> AtCommandCard(activeClient)
                10 to 9 -> DiagnosisCard(activeClient)
                10 to 10 -> SelfCheckCard(activeClient)
                10 to 11 -> NetworkSystemTab(activeClient, results, showData = false) {
                    clearSession(tr("مودم در حال ری‌استارت است؛ حدود دو دقیقه صبر کن و دوباره وارد شو."))
                }
                else -> DashboardTab(results)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (drawerOpen) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable { drawerOpen = false }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.82f)
                    .background(Color(0xFF0A1128))
                    .clickable(enabled = false) {}
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                Text(
                    "X28Pro Panel", color = Color.White,
                    fontSize = 20.sp, fontWeight = FontWeight.Bold
                )
                Text(ip, color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                groups.forEachIndexed { groupIndex, (groupTitle, subs) ->
                    val expanded = expandedGroup == groupIndex
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (tab == groupIndex) Color(0x332563EB)
                                else Color.Transparent,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable {
                                if (subs.size == 1) {
                                    tab = groupIndex
                                    subTab = 0
                                    drawerOpen = false
                                } else {
                                    expandedGroup = if (expanded) -1 else groupIndex
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        Text(
                            groupTitle, modifier = Modifier.weight(1f),
                            color = Color.White, fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (subs.size > 1) {
                            Text(if (expanded) "▾" else "◂", color = Accent, fontSize = 16.sp)
                        }
                    }
                    if (expanded && subs.size > 1) {
                        subs.forEachIndexed { subIndex, subTitle ->
                            val selected = tab == groupIndex && subTab == subIndex
                            Text(
                                subTitle,
                                color = if (selected) Color.White else Muted,
                                fontSize = 15.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp)
                                    .background(
                                        if (selected) Color(0xFF2563EB)
                                        else Color.Transparent,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable {
                                        tab = groupIndex
                                        subTab = subIndex
                                        drawerOpen = false
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
    }
}
    }

private fun faDigits(value: String): String = value.map { ch ->
    when {
        ch.isDigit() -> "۰۱۲۳۴۵۶۷۸۹"[ch - '0']
        ch == '.' -> '٫'
        else -> ch
    }
}.joinToString("")

private fun levelName(level: String): String = when (level) {
    "1" -> "سوپرادمین"
    "2" -> "ادمین"
    "3" -> "کاربر"
    "" -> "نامشخص"
    else -> level
}

/** Merge fields from several command responses; earlier commands win. */
private fun mergedFields(
    results: Map<Int, CmdResult>,
    commands: List<Int>
): LinkedHashMap<String, String> {
    val out = LinkedHashMap<String, String>()
    for (cmd in commands) {
        val result = results[cmd] ?: continue
        // Failed answers must not contribute dashboard fields.
        if (!result.ok) continue
        val json = result.json ?: continue
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = json.opt(key)
            if (value is JSONObject || value is JSONArray) continue
            val text = value?.toString()?.trim().orEmpty()
            if (text.isEmpty() || text == "NULL" || text == "null") continue
            if (!out.containsKey(key)) out[key] = text
        }
    }
    return out
}

@Composable
private fun DashboardTab(results: Map<Int, CmdResult>) {
    val fields = mergedFields(results, listOf(401, 113, 205, 133, 207))
    val failed = results.values.filter { !it.ok }
    if (fields.isEmpty()) {
        Text(tr("هنوز داده‌ای از مودم نیامده است."), color = Muted)
    }

    SectionCard(tr("شبکه موبایل")) {
        val networkType = fields["network_type_str"] ?: fields["network_type"]
        val operator = fields["network_operator"] ?: fields["operator"]
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    networkType ?: tr("نامشخص"),
                    fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color.White
                )
                if (!operator.isNullOrEmpty()) Text(operator, color = Muted)
            }
            SignalRing(fields["signal_lvl"]?.toIntOrNull() ?: -1)
        }
        KeyValues(
            fields,
            listOf(
                "sim_status" to "وضعیت سیم‌کارت",
                "current_card_type" to "نوع سیم‌کارت",
                "band" to "باند",
                "FREQ" to "فرکانس (EARFCN/ARFCN)",
                "FREQ_5G" to "فرکانس 5G",
                "PCI" to "PCI",
                "PCI_5G" to "PCI شبکه 5G"
            )
        )
    }

    SectionCard(tr("کیفیت سیگنال")) {
        KeyValues(
            fields,
            listOf(
                "RSRP" to "RSRP (dBm)",
                "RSRP_5G" to "RSRP شبکه 5G (dBm)",
                "RSSI" to "RSSI (dBm)",
                "RSSI_5G" to "RSSI شبکه 5G (dBm)",
                "RSRQ" to "RSRQ (dB)",
                "RSRQ_5G" to "RSRQ شبکه 5G (dB)",
                "SINR" to "SINR (dB)",
                "SINR_5G" to "SINR شبکه 5G (dB)"
            )
        )
    }

    SectionCard(tr("وضعیت دستگاه")) {
        KeyValues(
            fields,
            listOf(
                "uptime" to "مدت روشن بودن (ثانیه)",
                "fake_version" to "نسخه فریمور",
                "real_fwversion" to "نسخه واقعی فریمور",
                "fwversion" to "نسخه فریمور",
                "version" to "نسخه",
                "model" to "مدل",
                "device_name" to "نام دستگاه"
            )
        )
        val ipFields = fields.filterKeys {
            it.lowercase().contains("ip") && !it.lowercase().contains("skip")
        }
        if (ipFields.isNotEmpty()) {
            ipFields.forEach { (key, value) -> KeyValueRow(labelFor(key), value) }
        }
    }

    if (failed.isNotEmpty()) {
        SectionCard(tr("بخش‌هایی که پاسخ ندادند")) {
            failed.forEach {
                KeyValueRow(it.title, it.error ?: tr("خطا"))
            }
            Text(
                tr("اگر داشبورد خالی است، از تب «تشخیص» گزارش را بفرست تا دقیق درستش کنم."),
                color = Muted, fontSize = 13.sp
            )
        }
    }
}

internal data class ConnectedDevice(
    val mac: String,
    val name: String = "",
    val ip: String = "",
    val ssid: String = "",
    val band: String = ""
)

/**
 * Merge DHCP (223) + Wi-Fi 2.4 (224) + Wi-Fi 5 (225) lists, deduped
 * by normalized MAC: on this firmware the same device appears in
 * several lists (and band lists can mismatch), so one row per MAC,
 * preferring Wi-Fi fields and filling gaps from DHCP.
 */
internal fun dedupeDevices(
    dhcp: org.json.JSONArray?,
    wifi24: org.json.JSONArray?,
    wifi5: org.json.JSONArray?
): List<ConnectedDevice> {
    fun normMac(raw: String): String =
        raw.trim().uppercase().replace('-', ':')
    val byMac = linkedMapOf<String, ConnectedDevice>()
    fun add(row: org.json.JSONObject, band: String) {
        val mac = normMac(row.optString("mac"))
        if (mac.isEmpty()) return
        val prev = byMac[mac]
        val name = row.optString("hostname").ifEmpty { row.optString("user") }
        byMac[mac] = ConnectedDevice(
            mac = mac,
            name = name.ifEmpty { prev?.name.orEmpty() },
            ip = row.optString("ip").ifEmpty { prev?.ip.orEmpty() },
            ssid = row.optString("ssid").ifEmpty { prev?.ssid.orEmpty() },
            band = band.ifEmpty { prev?.band.orEmpty() }
        )
    }
    fun addAll(array: org.json.JSONArray?, band: String) {
        if (array == null) return
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.let { add(it, band) }
        }
    }
    addAll(dhcp, "")
    addAll(wifi24, "2.4 GHz")
    addAll(wifi5, "5 GHz")
    return byMac.values.toList()
}

@Composable
internal fun DevicesTab(results: Map<Int, CmdResult>, focusCmd: Int? = null) {
    val cmds = if (focusCmd == null) listOf(223, 224, 225) else listOf(focusCmd)
    SectionCard(tr("دستگاه‌های متصل")) {
        if (cmds.any { results[it] == null }) {
            Text(tr("در حال دریافت…"), color = Muted)
            return@SectionCard
        }
        cmds.forEach { cmd ->
            val result = results[cmd]
            if (result != null && !result.ok) {
                Text(
                    tr(result.title) + ": " + (result.error ?: tr("خطا")),
                    color = Color(0xFFFCA5A5), fontSize = 13.sp
                )
            }
        }
        val devices = dedupeDevices(
            if (focusCmd == null || focusCmd == 223) {
                results[223]?.json?.optJSONArray("dhcp_list_info")
            } else null,
            if (focusCmd == null || focusCmd == 224) {
                results[224]?.json?.optJSONArray("wlan24g_wifi_info")
            } else null,
            if (focusCmd == null || focusCmd == 225) {
                results[225]?.json?.optJSONArray("wlan5g_wifi_info")
            } else null
        )
        if (devices.isEmpty()) {
            Text(tr("دستگاهی گزارش نشد."), color = Muted)
        }
        devices.forEach { device ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(
                    device.name.ifEmpty { device.mac },
                    fontWeight = FontWeight.Bold, fontSize = 15.sp
                )
                Text(
                    listOf(device.mac, device.ip, device.ssid, device.band)
                        .filter { it.isNotEmpty() }.joinToString(" • "),
                    color = Muted, fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun InfoTab(
    results: Map<Int, CmdResult>,
    cmds: List<Int> = listOf(207, 43, 205, 133)
) {
    // WAN subtab: 133 WAN + 205 network; Device subtab: 207 + 43.
    cmds.forEach { cmd ->
        val result = results[cmd]
        SectionCard(result?.title ?: tr("اطلاعات")) {
            when {
                result == null -> Text(tr("در حال دریافت…"), color = Muted)
                !result.ok -> Text(result.error ?: tr("خطا"), color = Color(0xFFFCA5A5))
                else -> GenericJson(result.json, hideSensitive = true)
            }
        }
    }
}

@Composable
private fun DiagnosticsTab(
    context: Context,
    ip: String,
    level: String,
    results: Map<Int, CmdResult>
) {
    val report = remember(results.values.toList()) {
        val root = JSONObject()
            .put("app", "X28Manager ${BuildConfig.VERSION_NAME}")
            .put("modem_ip", ModemClient.maskedCopy(ip))
            .put("level", level)
        val commands = JSONObject()
        for ((cmd, result) in results.toSortedMap()) {
            commands.put(
                cmd.toString(),
                JSONObject()
                    .put("title", result.title)
                    .put("ok", result.ok)
                    .put(
                        "error",
                        result.error?.let { ModemClient.maskedCopy(it) }
                            ?: JSONObject.NULL
                    )
                    .put(
                        "data",
                        result.json?.let { ModemClient.maskedCopy(it) } ?: JSONObject.NULL
                    )
            )
        }
        root.put("commands", commands)
        root.toString(2)
    }
    SectionCard(tr("گزارش تشخیصی")) {
        Text(
            tr("این گزارش برای درست‌کردن فازهای بعدی اپ است. IMEI، مک‌آدرس، ") +
                tr("رمز و شناسه نشست داخلش پنهان شده‌اند."),
            color = Muted, fontSize = 13.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val clipboard = context.getSystemService(
                    Context.CLIPBOARD_SERVICE
                ) as ClipboardManager
                // Masked, but still modem data: mark the clip sensitive
                // so Android hides its preview, like the Wi-Fi QR copy.
                val clip = ClipData.newPlainText("X28 report", report)
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    clip.description.extras =
                        android.os.PersistableBundle().apply {
                            putBoolean(
                                "android.content.extra.IS_SENSITIVE", true
                            )
                        }
                }
                clipboard.setPrimaryClip(clip)
            }) { Text(tr("کپی گزارش")) }
            OutlinedButton(onClick = {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, report)
                }
                try {
                    context.startActivity(
                        Intent.createChooser(intent, tr("ارسال گزارش"))
                    )
                } catch (e: Exception) {
                    // No app to share with; the copy button still works.
                }
            }) { Text(tr("اشتراک‌گذاری")) }
        }
        SelectionContainer {
            Text(report, fontSize = 11.sp, color = Muted)
        }
    }
}

@Composable
internal fun SectionCard(title: String, content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xE6131E3A), Color(0xD90A1128))
                ),
                RoundedCornerShape(24.dp)
            )
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        Color(0x665EA8FF), Color(0x22818CF8),
                        Color(0x33FB923C)
                    )
                ),
                RoundedCornerShape(24.dp)
            )
            .padding(18.dp)
    ) {
        // Consistent 6dp gap between every field/row in the card;
        // manual spacers made dropdowns and password fields touch.
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .background(
                            Brush.linearGradient(listOf(Accent, Accent2)),
                            RoundedCornerShape(4.dp)
                        )
                )
                Spacer(Modifier.width(8.dp))
                Text(tr(title), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
            content()
        }
    }
}

@Composable
internal fun SignalRing(level: Int) {
    val fraction = if (level in 0..5) level / 5f else 0f
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(104.dp)) {
        Canvas(Modifier.size(104.dp)) {
            val stroke = 10.dp.toPx()
            drawArc(
                color = Color(0xFF1E293B),
                startAngle = -90f, sweepAngle = 360f, useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            drawArc(
                brush = Brush.sweepGradient(
                    listOf(Accent, Accent2, Accent3, Accent)
                ),
                startAngle = -90f, sweepAngle = 360f * fraction,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (level in 0..5) {
                    if (Lang.en) "${level * 20}%"
                    else faDigits("${level * 20}") + "٪"
                } else "-",
                fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White
            )
            Text(tr("سطح سیگنال"), color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable
internal fun KeyValues(fields: Map<String, String>, wanted: List<Pair<String, String>>) {
    var shown = 0
    wanted.forEach { (key, label) ->
        val value = fields[key]
        if (!value.isNullOrEmpty()) {
            KeyValueRow(label, value)
            shown++
        }
    }
    if (shown == 0) Text(tr("در پاسخ مودم این مقادیر نبود."), color = Muted, fontSize = 13.sp)
}

@Composable
internal fun KeyValueRow(label: String, value: String) {
    // Long values (git_sha, module_swversion, ...) stacked full-width:
    // side-by-side squeezed the label into vertical single letters.
    if (value.length > 28) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp)
        ) {
            Text(tr(label), color = Muted, fontSize = 14.sp)
            Text(
                value, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                color = Color.White
            )
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp)
        ) {
            Text(
                tr(label), color = Muted, fontSize = 14.sp,
                modifier = Modifier.weight(1f)
            )
            Text(
                value, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                color = Color.White, modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.End
            )
        }
    }
}

@Composable
internal fun GenericJson(json: JSONObject?, hideSensitive: Boolean = false) {
    if (json == null) {
        Text(tr("پاسخی نیست."), color = Muted)
        return
    }
    val keys = json.keys().asSequence().toList()
    if (keys.isEmpty() || !hasVisibleJsonValue(json)) {
        // e.g. cmd 291 on this firmware: success with every WAN field
        // empty. Say so instead of rendering a blank card.
        Text(tr("اطلاعاتی نیست."), color = Muted)
        return
    }
    keys.forEach { key ->
        if (key in listOf("cmd", "success", "language", "sessionId", "token")) {
            return@forEach
        }
        val lower = key.lowercase()
        if (hideSensitive && listOf(
                "imei", "imsi", "iccid", "serial",
                "device_sn", "module_sn", "device_msisdn", "msisdn"
            ).any { lower.contains(it) }
        ) {
            KeyValueRow(labelFor(key), "***")
            return@forEach
        }
        when (val value = json.opt(key)) {
            is JSONArray -> {
                Text(
                    "${labelFor(key)} (${value.length()})",
                    fontWeight = FontWeight.Bold, fontSize = 14.sp
                )
                for (i in 0 until value.length()) {
                    val item = value.opt(i)
                    if (item is JSONObject) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .background(Color(0xFF0F1B30), RoundedCornerShape(12.dp))
                                .padding(10.dp)
                        ) {
                            GenericJson(item, hideSensitive)
                        }
                    } else {
                        Text(item?.toString().orEmpty(), fontSize = 13.sp)
                    }
                }
            }
            is JSONObject -> {
                Text(labelFor(key), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                GenericJson(value, hideSensitive)
            }
            else -> {
                val text = value?.toString()?.trim().orEmpty()
                if (text.isNotEmpty() && text != "NULL" && text != "null") {
                    KeyValueRow(labelFor(key), formatInfoValue(key, text))
                }
            }
        }
    }
}

private val LABELS = mapOf(
    "network_type_str" to "نوع شبکه",
    "network_operator" to "اپراتور",
    "signal_lvl" to "سطح سیگنال",
    "sim_status" to "وضعیت سیم‌کارت",
    "uptime" to "مدت روشن بودن",
    "fake_version" to "نسخه فریمور",
    "real_fwversion" to "نسخه واقعی فریمور",
    "hostname" to "نام دستگاه",
    "host_name" to "نام دستگاه",
    "name" to "نام",
    "mac" to "مک‌آدرس",
    "mac_addr" to "مک‌آدرس",
    "ip" to "آدرس IP",
    "ip_addr" to "آدرس IP",
    "wan_ip" to "IP اینترنت (WAN)",
    "ipv4" to "IPv4",
    "ipv6" to "IPv6",
    "ssid" to "نام وای‌فای",
    "connect_time" to "مدت اتصال",
    "lease_time" to "مدت اجاره IP",
    "interface" to "رابط اتصال",
    "model" to "مدل",
    "module" to "ماژول",
    "modversion" to "نسخه ماژول",
    "imei" to "IMEI",
    "message" to "پیام مودم",
    "rsrp" to "قدرت سیگنال (RSRP)", "rsrq" to "کیفیت سیگنال (RSRQ)",
    "sinr" to "نسبت سیگنال به نویز (SINR)", "rssi" to "قدرت دریافتی (RSSI)",
    "pci" to "PCI", "earfcn" to "EARFCN", "arfcn" to "ARFCN",
    "band" to "باند", "cell_id" to "شناسه‌ی سلول", "eci" to "ECI",
    "nci" to "NCI", "plmn" to "PLMN", "lac" to "LAC", "tac" to "TAC",
    "wan_status" to "وضعیت اینترنت", "connectStatus" to "وضعیت اتصال",
    "wanIP" to "IP اینترنت (WAN)", "wanGateway" to "دروازه‌ی اینترنت",
    "wanDNS" to "DNS اینترنت", "lanIP" to "IP شبکه‌ی خانه",
    "lanMaskIp" to "ماسک شبکه‌ی خانه", "dhcpServer" to "سرور DHCP",
    "gateway" to "دروازه", "dns" to "DNS", "netmask" to "ماسک شبکه",
    "channel" to "کانال", "txPower" to "قدرت ارسال",
    "wifiOpen" to "وای‌فای روشن", "broadcast" to "دیده‌شدن نام شبکه",
    "authenticationType" to "نوع امنیت وای‌فای",
    "cipherSuite" to "رمزنگاری وای‌فای", "maxNum" to "حداکثر دستگاه",
    "connectNum" to "تعداد متصل", "rssi_dbm" to "قدرت سیگنال دستگاه",
    "txrate" to "سرعت ارسال دستگاه", "rxrate" to "سرعت دریافت دستگاه",
    "expires" to "پایان اجاره‌ی IP", "flow" to "حجم مصرف",
    "version" to "نسخه", "fwversion" to "نسخه فریمور",
    "hardware_version" to "نسخه‌ی سخت‌افزار",
    "software_version" to "نسخه‌ی نرم‌افزار",
    "serial_number" to "شماره سریال", "imsi" to "IMSI", "iccid" to "ICCID",
    "msisdn" to "شماره‌ی سیم‌کارت", "temperature" to "دما",
    "cpu_usage" to "مصرف پردازنده", "memory_usage" to "مصرف حافظه",
    "total" to "مجموع", "used" to "استفاده‌شده", "free" to "آزاد",
    "status" to "وضعیت", "state" to "وضعیت", "type" to "نوع",
    "enable" to "فعال", "switch" to "کلید", "mode" to "حالت",
    "apn" to "APN", "username" to "نام کاربری", "mtu" to "MTU",
    "upnpStatus" to "نگاشت‌های UPnP", "mount_info" to "حافظه‌ی متصل",
    "device_name" to "نام دستگاه", "vendor" to "سازنده",
    "esim_status" to "وضعیت eSIM", "battery" to "باتری",
    "signal" to "سیگنال", "operator" to "اپراتور",
    "network_mode" to "حالت شبکه", "dialMode" to "حالت اتصال",
    "roaming" to "رومینگ", "volte" to "VoLTE",
    "lan_mac" to "مک‌آدرس شبکه‌ی خانه", "lan_ip" to "IP شبکه‌ی خانه",
    "lan_netmask" to "ماسک شبکه‌ی خانه",
    "lan_real_iface" to "رابط واقعی شبکه‌ی خانه",
    "lan_dhcp_enable" to "DHCP شبکه‌ی خانه فعال",
    "dhcp_start_ip" to "IP شروع DHCP", "dhcp_end_ip" to "IP پایان DHCP",
    "lanRxBytes" to "داده‌ی دریافتی LAN", "lanTxBytes" to "داده‌ی ارسالی LAN",
    "lanRxRate" to "سرعت دریافت LAN", "lanTxRate" to "سرعت ارسال LAN"
)

internal fun labelFor(key: String): String {
    LABELS[key]?.let { return tr(it) }
    // Numbered multi-WAN keys (cmd 291): wanIp1, apnName2, ...
    val m = Regex("^([A-Za-z]+)([1-9])$").matchEntire(key)
    if (m != null) {
        val base = mapOf(
            "interfaceName" to "نام رابط WAN %s", "wanMac" to "مک‌آدرس WAN %s",
            "wanIp" to "IP اینترنت WAN %s", "wanNetmask" to "ماسک WAN %s",
            "wanGateway" to "دروازه‌ی WAN %s", "wanDns" to "DNS اصلی WAN %s",
            "wanDnsSecond" to "DNS دوم WAN %s", "wanIpv6" to "IPv6 WAN %s",
            "wanIpv6Gateway" to "دروازه‌ی IPv6 WAN %s",
            "wanIpv6Dns" to "DNS IPv6 WAN %s",
            "wanIpv6DnsSecond" to "DNS دوم IPv6 WAN %s",
            "wanRxPackets" to "بسته‌های دریافتی WAN %s",
            "wanTxPackets" to "بسته‌های ارسالی WAN %s",
            "wanRxBytes" to "داده‌ی دریافتی WAN %s",
            "wanTxBytes" to "داده‌ی ارسالی WAN %s",
            "wanType" to "نوع WAN %s", "apnName" to "نام APN WAN %s"
        )[m.groupValues[1]]
        if (base != null) return tr(base).format(m.groupValues[2])
    }
    return key
}

internal fun formatInfoValue(key: String, text: String): String =
    if (key == "lan_dhcp_enable") {
        when (text) { "1" -> tr("بله"); "0" -> tr("خیر"); else -> text }
    } else text

internal fun hasVisibleJsonValue(json: JSONObject): Boolean {
    val keys = json.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        if (key in listOf("cmd", "success", "language", "sessionId", "token")) continue
        when (val v = json.opt(key)) {
            is JSONObject -> if (hasVisibleJsonValue(v)) return true
            is JSONArray -> if (v.length() > 0) return true
            else -> {
                val s = v?.toString()?.trim().orEmpty()
                if (s.isNotEmpty() && s != "NULL" && s != "null") return true
            }
        }
    }
    return false
}

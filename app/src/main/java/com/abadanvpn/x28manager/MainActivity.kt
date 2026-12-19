package com.abadanvpn.x28manager

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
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
                    background = Bg,
                    surface = CardBg,
                    onBackground = Color.White,
                    onSurface = Color.White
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
internal fun LanguageToggle(store: SecureStore) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(
            selected = !Lang.en,
            onClick = { Lang.en = false; store.english = false },
            label = { Text("فارسی") },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = Color(0xFF2563EB),
                selectedLabelColor = Color.White
            )
        )
        FilterChip(
            selected = Lang.en,
            onClick = { Lang.en = true; store.english = true },
            label = { Text("English") },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = Color(0xFF2563EB),
                selectedLabelColor = Color.White
            )
        )
    }
}

@Composable
private fun AppContent(store: SecureStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var ip by remember { mutableStateOf(store.ip) }
    var username by remember { mutableStateOf(store.username) }
    var password by remember {
        mutableStateOf(if (store.rememberPassword) store.loadPassword() else "")
    }
    var rememberPassword by remember { mutableStateOf(store.rememberPassword) }
    var showPassword by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var client by remember { mutableStateOf<ModemClient?>(null) }
    var tab by remember { mutableStateOf(0) }
    var autoRefresh by remember { mutableStateOf(true) }
    var lastRefresh by remember { mutableStateOf("") }
    val results = remember { mutableStateMapOf<Int, CmdResult>() }

    suspend fun fetchAll(activeClient: ModemClient, onlyDashboard: Boolean = false) {
        val commands = if (onlyDashboard) {
            ModemClient.READ_COMMANDS.filter { it.first in listOf(401, 113) }
        } else {
            ModemClient.READ_COMMANDS
        }
        withContext(Dispatchers.IO) {
            for ((cmd, title) in commands) {
                results[cmd] = activeClient.getCmd(cmd, title)
            }
        }
        lastRefresh = java.text.SimpleDateFormat(
            "HH:mm:ss", java.util.Locale.US
        ).format(java.util.Date())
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
                value = ip, onValueChange = { ip = it.trim() },
                label = { Text(tr("آدرس پنل مودم")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = username, onValueChange = { username = it.trim() },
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
                    TextButton(onClick = { showPassword = !showPassword }) {
                        Text(if (showPassword) tr("پنهان") else tr("نمایش"))
                    }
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
                Spacer(Modifier.height(8.dp))
                Text(it, color = Color(0xFFFCA5A5), fontSize = 14.sp)
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    if (ip.isEmpty() || username.isEmpty() || password.isEmpty()) {
                        error = tr("آدرس، نام کاربری و رمز را کامل کن")
                        return@Button
                    }
                    loading = true
                    error = null
                    scope.launch {
                        try {
                            val newClient = ModemClient(context, ip)
                            withContext(Dispatchers.IO) {
                                newClient.login(username, password)
                            }
                            store.ip = ip
                            store.username = username
                            store.rememberPassword = rememberPassword
                            if (rememberPassword) {
                                store.savePassword(password)
                            } else {
                                store.clearPassword()
                            }
                            results.clear()
                            client = newClient
                            fetchAll(newClient)
                        } catch (e: Exception) {
                            error = e.message ?: tr("ورود ناموفق بود")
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
            Spacer(Modifier.height(8.dp))
            Text(tr("نسخه ۰٫۶٫۲ — پوشش کامل پنل"), color = Muted, fontSize = 12.sp)
        }
        return
    }

    val activeClient = client!!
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
                    color = Color.White, modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { activeClient.logout() }
                        client = null
                        results.clear()
                    }
                }) { Text(tr("خروج")) }
            }
            Text(
                tr("%s • سطح دسترسی: %s").format(ip, tr(levelName(activeClient.level))) +
                    if (lastRefresh.isNotEmpty()) {
                        tr(" • به‌روزرسانی %s").format(lastRefresh)
                    } else {
                        ""
                    },
                color = Muted, fontSize = 12.sp, maxLines = 1
            )
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LanguageToggle(store)
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            loading = true
                            fetchAll(activeClient)
                            loading = false
                        }
                    },
                    enabled = !loading
                ) { Text(tr("تازه‌سازی")) }
            }
        }

        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                tr("داشبورد"), tr("وای‌فای"), "APN", tr("پیامک و USSD"),
                tr("خانه و DHCP"), tr("پیشرفته"), tr("فیلترها"), tr("والدین"),
                tr("VPN و سیستم"), tr("شبکه و سیستم"), tr("اطلاعات"), tr("تشخیص")
            ).forEachIndexed { index, title ->
                FilterChip(
                    selected = tab == index,
                    onClick = { tab = index },
                    label = { Text(tr(title)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF2563EB),
                        selectedLabelColor = Color.White,
                        containerColor = Color(0x99131E3A)
                    )
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = autoRefresh, onCheckedChange = { autoRefresh = it })
                Text(tr("به‌روزرسانی خودکار"), fontSize = 13.sp)
            }
        }

        if (loading && results.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Accent)
            }
            return@Column
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (tab) {
                0 -> DashboardTab(results)
                1 -> WifiSettingsTab(activeClient)
                2 -> ApnTab(activeClient)
                3 -> SmsUssdTab(activeClient)
                4 -> DhcpFirewallTab(activeClient)
                5 -> AdvancedTab(activeClient)
                6 -> FiltersTab(activeClient)
                7 -> ParentalTab(activeClient)
                8 -> VpnSystemTab(activeClient) {
                    client = null
                    results.clear()
                    error = tr("نشست بسته شد؛ دوباره وارد شو.")
                }
                9 -> NetworkSystemTab(activeClient, results) {
                    client = null
                    results.clear()
                    error = tr("مودم در حال ری‌استارت است؛ حدود دو دقیقه صبر کن و دوباره وارد شو.")
                }
                10 -> InfoTab(results)
                else -> DiagnosticsTab(context, ip, activeClient.level, results)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun levelName(level: String): String = when (level) {
    "1" -> "سوپرادمین"
    "2" -> "admin"
    "3" -> "user"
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
        val json = results[cmd]?.json ?: continue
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
            Spacer(Modifier.height(6.dp))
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

@Composable
internal fun DevicesTab(results: Map<Int, CmdResult>) {
    listOf(223, 224, 225).forEach { cmd ->
        val result = results[cmd]
        SectionCard(result?.title ?: tr("دستگاه‌ها")) {
            when {
                result == null -> Text(tr("در حال دریافت…"), color = Muted)
                !result.ok -> Text(result.error ?: tr("خطا"), color = Color(0xFFFCA5A5))
                else -> GenericJson(result.json)
            }
        }
    }
}

@Composable
private fun InfoTab(results: Map<Int, CmdResult>) {
    listOf(207, 43, 205, 133).forEach { cmd ->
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
            .put("app", "X28Manager 0.5.0")
            .put("modem_ip", ip)
            .put("level", level)
        val commands = JSONObject()
        for ((cmd, result) in results.toSortedMap()) {
            commands.put(
                cmd.toString(),
                JSONObject()
                    .put("title", result.title)
                    .put("ok", result.ok)
                    .put("error", result.error ?: JSONObject.NULL)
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
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val clipboard = context.getSystemService(
                    Context.CLIPBOARD_SERVICE
                ) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("X28 report", report))
            }) { Text(tr("کپی گزارش")) }
            OutlinedButton(onClick = {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, report)
                }
                context.startActivity(Intent.createChooser(intent, tr("ارسال گزارش")))
            }) { Text(tr("اشتراک‌گذاری")) }
        }
        Spacer(Modifier.height(10.dp))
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
        Column {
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
            Spacer(Modifier.height(12.dp))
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
                if (level in 0..5) "${level * 20}%" else "-",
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
    ) {
        Text(tr(label), color = Muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
    }
}

@Composable
internal fun SignalBars(level: Int) {
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (i in 1..5) {
            Box(
                modifier = Modifier
                    .width(8.dp)
                    .height((8 + i * 5).dp)
                    .background(
                        if (level >= i) Accent else Color(0xFF334155),
                        RoundedCornerShape(3.dp)
                    )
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
    if (keys.isEmpty()) {
        Text(tr("پاسخ خالی است."), color = Muted)
        return
    }
    keys.forEach { key ->
        if (key in listOf("cmd", "success", "language", "sessionId", "token")) {
            return@forEach
        }
        val lower = key.lowercase()
        if (hideSensitive && listOf("imei", "imsi", "iccid", "serial").any {
                lower.contains(it)
            }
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
                    KeyValueRow(labelFor(key), text)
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
    "message" to "پیام مودم"
)

internal fun labelFor(key: String): String = LABELS[key]?.let { tr(it) } ?: key

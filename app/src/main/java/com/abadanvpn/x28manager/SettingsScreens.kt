package com.abadanvpn.x28manager

import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun b64Encode(text: String): String = try {
    Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
} catch (e: Exception) {
    java.util.Base64.getEncoder()
        .encodeToString(text.toByteArray(Charsets.UTF_8))
}

internal fun b64Decode(text: String): String = try {
    String(Base64.decode(text, Base64.DEFAULT), Charsets.UTF_8)
} catch (e: Exception) {
    try {
        String(java.util.Base64.getDecoder().decode(text), Charsets.UTF_8)
    } catch (e2: Exception) {
        text
    }
}

@Composable
internal fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String = tr("اعمال کن"),
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(title)) },
        text = { Text(text) },
        confirmButton = {
            Button(onClick = onConfirm) { Text(confirmLabel) }
        },
        dismissButton = {
            DialogCancelButton(onDismiss)
        }
    )
}

@Composable
internal fun StatusLine(message: String?, isError: Boolean = false) {
    if (!message.isNullOrEmpty()) {
        Text(
            // Stored statuses re-localize on a FA/EN switch where the
            // exact string is in the dictionary (see trStatus).
            trStatus(message),
            color = if (isError) Color(0xFFFCA5A5) else Color(0xFF6EE7B7),
            fontSize = 14.sp
        )
    }
}

// ---------------------------------------------------------------- Wi-Fi

/**
 * Panel unified-SSID (wifiSames / 5G-preferred) rules, PANEL-API-MAP §B3:
 * `wlan5g_preferred` (cmd 80) decides which band carries the switch —
 * "1" puts it on the 2.4 GHz page, anything else on the 5 GHz page —
 * and while unified, the non-preferred band's page is read-only.
 * [preferred] is null when cmd 80 could not be read at all.
 */
internal fun wifiPreferredBandCmd(preferred: String?): Int? = when (preferred) {
    null -> null
    "1" -> 2
    else -> 211
}

internal fun wifiBandReadOnly(
    cmd: Int,
    wifiSames: Boolean,
    preferred: String?
): Boolean {
    val preferredCmd = wifiPreferredBandCmd(preferred) ?: return true
    return wifiSames && cmd != preferredCmd
}

/**
 * The wifiSames value a save must send, or null to omit the field:
 * the 5 GHz save (cmd 211) always sends it, the 2.4 GHz save only
 * when `wlan5g_preferred == "1"` (panel send rules). The preferred
 * band sends its own toggle value; the other band sends the shared
 * known value so a stale card can never flip unified mode back.
 */
internal fun wifiSaveSames(
    cmd: Int,
    preferred: String?,
    localSames: Boolean,
    sharedSames: Boolean?
): Boolean? = when {
    // 5 GHz is the preferred band unless wlan5g_preferred == "1":
    // as preferred band it sends its toggle value, as the
    // non-preferred band the shared known value.
    cmd == 211 && preferred == "1" -> sharedSames ?: localSames
    cmd == 211 -> localSames
    cmd == 2 && preferred == "1" -> localSames
    else -> null
}

@Composable
internal fun WifiSettingsTab(
    client: ModemClient,
    cmd: Int,
    onSaved: () -> Unit = {}
) {
    // One band per panel page (2.4G page = cmd 2, 5G page = cmd 211);
    // wifiSames state is read from this band's own response.
    var sharedSames by remember(cmd) { mutableStateOf<Boolean?>(null) }
    WifiBandCard(
        client, cmd = cmd,
        title = tr(if (cmd == 2) "وای‌فای ۲٫۴ گیگاهرتز" else "وای‌فای ۵ گیگاهرتز"),
        sharedSames = sharedSames,
        onSamesKnown = { sharedSames = it },
        onSaved = onSaved
    )
}

@Composable
private fun WifiBandCard(
    client: ModemClient,
    cmd: Int,
    title: String,
    sharedSames: Boolean?,
    onSamesKnown: (Boolean) -> Unit,
    onSaved: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var loaded by remember(cmd) { mutableStateOf(false) }
    var wifiOpen by remember(cmd) { mutableStateOf(false) }
    var broadcast by remember(cmd) { mutableStateOf(true) }
    var ssid by remember(cmd) { mutableStateOf("") }
    var key by remember(cmd) { mutableStateOf("") }
    var authType by remember(cmd) { mutableStateOf("") }
    var cipher by remember(cmd) { mutableStateOf("") }
    var loadedCipher by remember(cmd) { mutableStateOf("") }
    var wifiSames by remember(cmd) { mutableStateOf(false) }
    // wifiSames as last read from the modem (wifiSames itself is the
    // toggle value on the preferred band and may be edited unsaved).
    var loadedSames by remember(cmd) { mutableStateOf(false) }
    // wlan5g_preferred from cmd 80; null = could not be read, which
    // blocks saving (the panel send rules depend on it).
    var wlan5gPreferred by remember(cmd) { mutableStateOf<String?>(null) }
    var status by remember(cmd) { mutableStateOf<String?>(null) }
    var statusError by remember(cmd) { mutableStateOf(false) }
    var confirmSave by remember(cmd) { mutableStateOf(false) }
    var busy by remember(cmd) { mutableStateOf(false) }
    var loadFailed by remember(cmd) { mutableStateOf(false) }
    var ssidList by remember(cmd) { mutableStateOf<List<String>>(emptyList()) }
    var loadedSsid by remember(cmd) { mutableStateOf("") }
    // Loaded values, resent unchanged when turning Wi-Fi off so a
    // half-edited form is never persisted by the turn-off save.
    var loadedKey by remember(cmd) { mutableStateOf("") }
    var loadedAuthType by remember(cmd) { mutableStateOf("") }
    var loadedBroadcast by remember(cmd) { mutableStateOf(true) }

    suspend fun load(keepFormOnFailure: Boolean = false): Boolean {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(cmd, title, JSONObject().put("subcmd", 0))
        }
        val initResult = withContext(Dispatchers.IO) {
            client.getCmd(80, tr("وضعیت وای‌فای"))
        }
        // cmd 80 read OK but field absent = panel default "0"; a
        // failed read leaves it unknown (null) and blocks saving.
        val newPreferred: String? = if (initResult.ok) {
            initResult.json?.optString("wlan5g_preferred")
                ?.takeIf { it == "0" || it == "1" } ?: "0"
        } else {
            null
        }
        val json = result.json
        // Gate on every field the save payload writes back: a missing
        // authenticationType/wifiSames/key must never be saved as a
        // default/empty value over the modem's real setting.
        val gateOk = result.ok && json != null &&
            json.optString("wifiOpen") in listOf("0", "1") &&
            json.optString("broadcast") in listOf("0", "1") &&
            json.has("ssid") && json.has("key") &&
            json.optString("authenticationType").isNotEmpty() &&
            json.optString("wifiSames") in listOf("0", "1")
        if (gateOk && json != null) {
            loadFailed = false
            wifiOpen = json.optString("wifiOpen") == "1"
            broadcast = json.optString("broadcast") == "1"
            ssid = b64Decode(json.optString("ssid"))
            loadedSsid = ssid
            key = json.optString("key")
            loadedKey = key
            authType = json.optString("authenticationType")
            loadedAuthType = authType
            cipher = json.optString("cipherSuite")
            loadedCipher = cipher
            loadedBroadcast = broadcast
            wifiSames = json.optString("wifiSames") == "1"
            loadedSames = wifiSames
            wlan5gPreferred = newPreferred
            onSamesKnown(wifiSames)
            // ssidList is an object (values) on the panel, array on some
            // firmware; accept both for the duplicate-SSID check.
            ssidList = parseSsidList(json.opt("ssidList"))
            loaded = true
            status = null
            statusError = false
            return true
        } else {
            if (keepFormOnFailure && loaded) {
                // Reload-after-save failed: keep the form and the user's
                // values visible instead of hiding everything.
                if (newPreferred != null) wlan5gPreferred = newPreferred
                status = tr("ذخیره انجام شد ولی خواندن دوباره برای تأیید ناموفق بود؛ فرم با مقادیر فعلی نگه داشته شد.")
                statusError = true
                return false
            }
            // Never enable saving from defaults after a failed load.
            loaded = false
            loadFailed = true
            status = result.error ?: tr("خواندن تنظیمات وای‌فای ناموفق بود")
            statusError = true
            return false
        }
    }

    LaunchedEffect(cmd) { load() }

    LaunchedEffect(sharedSames, busy) {
        if (loaded && !busy && sharedSames != null &&
            sharedSames != loadedSames
        ) {
            load()
        }
    }

    val effectiveSames = sharedSames ?: wifiSames
    val isPreferredBand = wifiPreferredBandCmd(wlan5gPreferred) == cmd
    val readOnly = wifiBandReadOnly(cmd, effectiveSames, wlan5gPreferred)

    SectionCard(title) {
        StatusLine(status, statusError)
        if (!loaded) {
            if (loadFailed) {
                OutlinedButton(onClick = { scope.launch { load() } }) {
                    Text(tr("تلاش دوباره"))
                }
            } else {
                Text(tr("در حال خواندن از مودم…"), color = Muted)
            }
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("وای‌فای روشن باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = wifiOpen, onCheckedChange = { wifiOpen = it },
                enabled = !busy && !readOnly
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("نام شبکه دیده شود (Broadcast)"), modifier = Modifier.weight(1f))
            Switch(
                checked = broadcast, onCheckedChange = { broadcast = it },
                enabled = !busy && !readOnly
            )
        }
        if (isPreferredBand) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr("حالت یکپارچه‌ی دو باند (5G ترجیحی)"),
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = wifiSames,
                    onCheckedChange = { wifiSames = it },
                    enabled = !busy
                )
            }
        }
        when {
            wlan5gPreferred == null -> {
                Text(
                    tr("وضعیت حالت یکپارچه از مودم خوانده نشد؛ ذخیره‌ی این باند غیرفعال است."),
                    color = Color(0xFFFCA5A5), fontSize = 13.sp
                )
                OutlinedButton(
                    onClick = { scope.launch { load() } },
                    enabled = !busy
                ) { Text(tr("تلاش دوباره")) }
            }
            readOnly -> Text(
                tr("حالت یکپارچه روشن است: نام و رمز هر دو باند یکی است و این باند قفل است؛ تنظیم از باند ترجیحی انجام می‌شود."),
                color = Muted, fontSize = 13.sp
            )
            effectiveSames && cmd == 211 -> Text(
                tr("حالت یکپارچه (wifiSames) روشن است: ذخیره‌ی این باند، روشن/خاموش و دیده‌شدن نام را روی باند دیگر هم آینه می‌کند."),
                color = Muted, fontSize = 13.sp
            )
            effectiveSames -> Text(
                tr("حالت یکپارچه روشن است؛ تغییر این باند روی باند دیگر هم اثر می‌گذارد."),
                color = Muted, fontSize = 13.sp
            )
        }
        OutlinedTextField(
            value = ssid, onValueChange = { ssid = it },
            label = { Text(tr("نام شبکه (SSID)")) },
            singleLine = true, enabled = !busy && !readOnly,
            modifier = Modifier.fillMaxWidth()
        )
        EyePasswordField(
            value = key, onValueChange = { key = it },
            label = tr("رمز وای‌فای"), enabled = !busy && !readOnly
        )
        AppDropdown(
            label = "نوع امنیت",
            value = authType,
            options = listOf(
                "0" to "بدون رمز (Open)",
                "2" to "WPA2-PSK", "3" to "WPA/WPA2-PSK", "4" to "WPA3-PSK",
                "5" to "WPA2/WPA3-PSK"
            ),
            enabled = !busy && !readOnly,
            onChange = { authType = it }
        )
        if (cipher.isNotEmpty()) {
            AppDropdown(
                label = "رمزنگاری (Cipher)",
                value = cipher,
                options = listOf(
                    "0" to "TKIP", "1" to "AES", "2" to "TKIP+AES"
                ).let { base ->
                    if (base.any { it.first == cipher }) base
                    else base + (cipher to cipher)
                },
                enabled = !busy && !readOnly,
                onChange = { cipher = it }
            )
        }
        Button(
            onClick = {
                when {
                    // Turning off (or saving while off) must not be
                    // blocked by a blank/invalid stored or edited SSID:
                    // the loaded values are resent unchanged instead.
                    wifiOpen && (ssid.isBlank() ||
                        !Validators.isValidSsid(ssid)) -> {
                        status = tr("نام شبکه نباید خالی باشد، نباید ; داشته باشد و حداکثر ۳۲ بایت است")
                        statusError = true
                    }
                    wifiOpen && ssid != loadedSsid && ssidList.contains(ssid) -> {
                        status = tr("این نام شبکه روی مودم از قبل هست؛ نام دیگری انتخاب کن")
                        statusError = true
                    }
                    // Turning Wi-Fi off (or saving while off) must not be
                    // blocked by the existing key's validity.
                    wifiOpen &&
                        !Validators.isValidWifiKey(key, openNetwork = authType == "0") -> {
                        status = tr("رمز وای‌فای باید بین ۸ تا ۶۳ نویسه باشد")
                        statusError = true
                    }
                    else -> confirmSave = true
                }
            },
            enabled = !busy && !readOnly,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("ذخیره‌ی %s").format(title)) }
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال تنظیمات وای‌فای؟"),
            text = (if (wifiOpen && authType == "0") {
                tr("هشدار جدی: این شبکه بدون رمز است و هر کسی در نزدیکی می‌تواند به آن وصل شود. مطمئنی؟") + " "
            } else {
                ""
            }) + if (wifiSames || effectiveSames) {
                tr("حالت یکپارچه روشن است؛ روشن/خاموش و دیده‌شدن نام روی هر دو باند اعمال می‌شود و دستگاه‌های وصل ممکن است قطع شوند. ادامه می‌دهی؟")
            } else {
                tr("با ذخیره، دستگاه‌های وصل به این باند ممکن است قطع شوند و باید با نام/رمز جدید دوباره وصل شوند. گوشی خودت هم اگر روی همین باند است قطع می‌شود.")
            },
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val init = withContext(Dispatchers.IO) {
                        client.getCmd(417, tr("وضعیت وای‌فای"))
                    }
                    if (init.json?.optString("wifiStatus") != "1") {
                        status = tr("مودم می‌گوید وای‌فای آماده‌ی تغییر نیست؛ کمی صبر کن.")
                        statusError = true
                        busy = false
                        return@launch
                    }
                    // Turning off must not persist half-edited fields
                    // (validation is skipped while off): send the
                    // loaded ssid/key/auth/broadcast back unchanged,
                    // like the extra-SSID save does.
                    val extra = JSONObject()
                        .put("subcmd", 0)
                        .put("wifiOpen", if (wifiOpen) "1" else "0")
                        .put(
                            "broadcast",
                            if (if (wifiOpen) broadcast else loadedBroadcast) {
                                "1"
                            } else {
                                "0"
                            }
                        )
                        .put(
                            "ssid",
                            b64Encode(if (wifiOpen) ssid else loadedSsid)
                        )
                        .put("key", if (wifiOpen) key else loadedKey)
                        .put(
                            "authenticationType",
                            if (wifiOpen) authType else loadedAuthType
                        )
                    if (loadedCipher.isNotEmpty()) {
                        extra.put(
                            "cipherSuite",
                            if (wifiOpen) cipher else loadedCipher
                        )
                    }
                    // Panel send rules (map B3): cmd 211 always sends
                    // wifiSames, cmd 2 only when wlan5g_preferred=="1";
                    // otherwise the field is omitted entirely.
                    val sendSames = wifiSaveSames(
                        cmd, wlan5gPreferred, wifiSames, sharedSames
                    )
                    if (sendSames != null) {
                        extra.put("wifiSames", if (sendSames) "1" else "0")
                    }
                    // On the 5 GHz save with wifiSames on, mirror
                    // open/broadcast to the 2.4 GHz band via
                    // wifiOpen_24/broadcast_24. The 2.4 GHz save has
                    // no mirror fields in the panel protocol.
                    if (cmd == 211 && sendSames == true) {
                        extra.put("wifiOpen_24", if (wifiOpen) "1" else "0")
                            .put(
                                "broadcast_24",
                                if (if (wifiOpen) broadcast
                                    else loadedBroadcast
                                ) {
                                    "1"
                                } else {
                                    "0"
                                }
                            )
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(cmd, title, extra)
                    }
                    // busy held through the reload delay so the form
                    // cannot be edited/re-saved while the modem applies.
                    if (result.ok) {
                        status = tr("ذخیره شد؛ در حال خواندن دوباره از مودم…")
                        statusError = false
                        delay(3000)
                        if (load(keepFormOnFailure = true)) {
                            status = tr("تنظیمات %s اعمال و تأیید شد.").format(title)
                            statusError = false
                        } else {
                            // Reload failed: the saved unified value is
                            // still the best known state for the
                            // sibling band's lock.
                            onSamesKnown(sendSames ?: effectiveSames)
                        }
                        // SSID/key may have changed: refresh the QR.
                        onSaved()
                    } else {
                        status = result.error ?: tr("ذخیره ناموفق بود")
                        statusError = true
                    }
                    busy = false
                }
            }
        )
    }
}

// ---------------------------------------------------------------- APN

private data class ApnItem(
    var name: String,
    var apnName: String,
    var auth: String,
    var user: String,
    var password: String,
    var editable: Boolean,
    var isDefault: Boolean,
    /** Original modem object, so unknown fields survive the round-trip. */
    var raw: JSONObject? = null,
    /** Auth/default as loaded, so untouched missing fields stay absent. */
    var loadedAuth: String = auth,
    var loadedIsDefault: Boolean = isDefault,
    var ipVersion: String = "",
    var loadedIpVersion: String = ipVersion
)

/**
 * APN list item as posted. Fields the modem did not send are
 * preserved by omission, never overwritten with invented defaults:
 * auth/user/password/edit_flag are only written when they were
 * present in the loaded object (or the item is new / auth was
 * actually changed), and default_flag only when present, new, or
 * the default selection actually changed.
 */
internal fun apnItemPayload(
    name: String,
    apnName: String,
    auth: String,
    loadedAuth: String,
    user: String,
    password: String,
    editable: Boolean,
    isDefault: Boolean,
    loadedIsDefault: Boolean,
    raw: JSONObject?,
    ipVersion: String = "",
    loadedIpVersion: String = ipVersion
): JSONObject {
    val edits = JSONObject()
        .put("name", name.trim())
        .put("apnName", apnName.trim())
    fun present(key: String): Boolean =
        raw != null && ModemClient.present(raw, key)
    if (raw == null || present("selectAuthtication") || auth != loadedAuth) {
        edits.put("selectAuthtication", auth)
    }
    if (raw == null || present("apnUserName")) {
        edits.put("apnUserName", user)
    }
    if (raw == null || present("apnUserPassword")) {
        edits.put("apnUserPassword", password)
    }
    if (raw == null || present("edit_flag")) {
        edits.put("edit_flag", if (editable) "1" else "0")
    }
    if (ipVersion.isNotEmpty() &&
        (raw == null || present("ipVersion") || ipVersion != loadedIpVersion)
    ) {
        edits.put("ipVersion", ipVersion)
    }
    if (raw == null || present("default_flag") ||
        isDefault != loadedIsDefault
    ) {
        edits.put("default_flag", if (isDefault) "1" else "0")
    }
    return Validators.mergedJson(raw, edits)
}

/**
 * APN list save gate. A non-editable row the modem itself sent
 * blank (real capture 2026-12-28: the "Auto" profile with
 * edit_flag "0" and empty apnName) is preserved as-is and must
 * not block saving the rest of the list; editable/new rows must
 * be complete. Returns a Persian problem or null.
 */
internal fun apnListProblem(
    rows: List<Triple<String, String, Boolean>>,
    defaultCount: Int,
    cap: Int
): String? = when {
    rows.any { (name, apnName, editable) ->
        editable && (name.isBlank() || apnName.isBlank())
    } -> tr("نام و APN همه‌ی ردیف‌ها باید کامل باشد")
    defaultCount != 1 -> tr("دقیقاً یک APN باید پیش‌فرض باشد")
    rows.size > cap -> tr("تعداد APNها از سقف مودم (%s) بیشتر است")
        .format(cap.toString())
    // Only the display name must be unique; the same APN value
    // may repeat (different auth/user). Blank names of preserved
    // non-editable rows do not count as duplicates.
    rows.map { it.first.trim().lowercase() }.filter { it.isNotEmpty() }
        .let { it.distinct().size != it.size } ->
        tr("نام نمایشی تکراری در لیست هست")
    else -> null
}

@Composable
internal fun ApnTab(client: ModemClient) {
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<ApnItem>() }
    // List and settings load/save independently: reloading one must
    // never clobber unsaved edits (or the status) of the other.
    var listReady by remember { mutableStateOf(false) }
    var settingsReady by remember { mutableStateOf(false) }
    var mtu by remember { mutableStateOf("") }
    var ipType by remember { mutableStateOf("IP") }
    var nat by remember { mutableStateOf(false) }
    var statusList by remember { mutableStateOf<String?>(null) }
    var statusListError by remember { mutableStateOf(false) }
    var statusSettings by remember { mutableStateOf<String?>(null) }
    var statusSettingsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSaveList by remember { mutableStateOf(false) }
    var confirmSaveSettings by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var addingNew by remember { mutableStateOf(false) }
    // Saving is blocked until the matching load has actually succeeded.
    var listLoadedOk by remember { mutableStateOf(false) }
    var apnCap by remember { mutableStateOf(32) }
    var settingsLoadedOk by remember { mutableStateOf(false) }

    /** Reloads only the APN list; settings edits are untouched. */
    suspend fun loadList(keepFormOnFailure: Boolean = false): Boolean {
        val listResult = withContext(Dispatchers.IO) {
            client.getCmd(248, tr("لیست APN"))
        }
        val array = listResult.json?.optJSONArray("apn_list")
        // A non-object entry must block saving, never be silently
        // dropped from the list that gets written back. Known fields
        // must be scalar, and edit/default flags (when present) must
        // carry a known value instead of being read as "0".
        val hasNonObject = array != null &&
            (0 until array.length()).any { array.optJSONObject(it) == null }
        val fieldsOk = array != null && (0 until array.length()).all { i ->
            val obj = array.optJSONObject(i) ?: return@all false
            listOf(
                "name", "apnName", "selectAuthtication", "apnUserName",
                "apnUserPassword", "edit_flag", "default_flag"
            ).all { key ->
                !ModemClient.present(obj, key) ||
                    isScalarFieldValue(obj.opt(key))
            } && listOf("edit_flag", "default_flag").all { key ->
                !ModemClient.present(obj, key) ||
                    isKnownSwitchValue(obj.opt(key))
            }
        }
        val newListOk = listResult.ok && array != null &&
            !hasNonObject && fieldsOk
        if (array != null && newListOk) {
            apnCap = listResult.json?.optString("apnNumber")
                ?.let { Validators.normalizeDigits(it).trim().toIntOrNull() }
                ?.takeIf { it in 1..64 } ?: 32
            items.clear()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                items.add(
                    ApnItem(
                        name = obj.optString("name"),
                        apnName = obj.optString("apnName"),
                        auth = obj.optString("selectAuthtication", "0"),
                        user = obj.optString("apnUserName"),
                        password = obj.optString("apnUserPassword"),
                        ipVersion = obj.optString("ipVersion"),
                        editable = knownSwitchOn(obj.opt("edit_flag")) == true,
                        isDefault = knownSwitchOn(obj.opt("default_flag")) == true,
                        raw = JSONObject(obj.toString())
                    )
                )
            }
        }
        // A failed reload leaves a stale form: it stays visible for
        // reference, but saving is blocked until a reload succeeds
        // (the modem state may have moved on since the save).
        listLoadedOk = newListOk
        listReady = true
        when {
            hasNonObject -> {
                statusList = tr("لیست APN مودم مورد نامعتبر دارد؛ برای جلوگیری از حذف اشتباهی، ذخیره‌ی لیست غیرفعال است")
                statusListError = true
            }
            !newListOk && keepFormOnFailure -> {
                statusList = tr("ذخیره انجام شد ولی خواندن دوباره ناموفق بود؛ فرم فعلی ممکن است قدیمی باشد و ذخیره تا خواندن موفق غیرفعال است.")
                statusListError = true
            }
            !listLoadedOk -> {
                statusList = listResult.error ?: tr("خواندن APN ناموفق بود")
                statusListError = true
            }
            else -> {
                statusList = null
                statusListError = false
            }
        }
        return newListOk
    }

    /** Reloads only MTU/IP-type/NAT; list edits are untouched. */
    suspend fun loadSettings(
        keepFormOnFailure: Boolean = false
    ): Boolean {
        val settingsResult = withContext(Dispatchers.IO) {
            client.getCmd(213, tr("تنظیمات APN"), JSONObject().put("subcmd", 3))
        }
        // cmd 213 failure must block saving MTU/IP-type/NAT defaults:
        // gate on every payload field, with a known IP type.
        val settingsJson = settingsResult.json
        val newSettingsOk = settingsResult.ok && settingsJson != null &&
            settingsJson.optString("apnMTU").isNotEmpty() &&
            settingsJson.optString("selectType").uppercase() in
                listOf("IP", "IPV4", "IPV6", "IPV4V6") &&
            settingsJson.optString("apnNatName") in listOf("0", "1")
        if (newSettingsOk && settingsJson != null) {
            mtu = settingsJson.optString("apnMTU")
            ipType = settingsJson.optString("selectType").uppercase()
                .let { if (it == "IPV4") "IP" else it }
            nat = settingsJson.optString("apnNatName") == "1"
        }
        // Stale form after a failed reload: visible, not saveable.
        settingsLoadedOk = newSettingsOk
        settingsReady = true
        when {
            !newSettingsOk && keepFormOnFailure -> {
                statusSettings = tr("ذخیره انجام شد ولی خواندن دوباره ناموفق بود؛ فرم فعلی ممکن است قدیمی باشد و ذخیره تا خواندن موفق غیرفعال است.")
                statusSettingsError = true
            }
            !settingsLoadedOk -> {
                statusSettings = settingsResult.error
                    ?: tr("خواندن تنظیمات APN (MTU) ناموفق بود؛ ذخیره‌ی آن بخش غیرفعال است")
                statusSettingsError = true
            }
            else -> {
                statusSettings = null
                statusSettingsError = false
            }
        }
        return newSettingsOk
    }

    LaunchedEffect(Unit) {
        loadList()
        loadSettings()
    }

    SectionCard(tr("APN اینترنت سیم‌کارت")) {
        StatusLine(statusList, statusListError)
        if (!listReady) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (!listLoadedOk) {
            OutlinedButton(
                onClick = { scope.launch { loadList() } },
                enabled = !busy
            ) {
                Text(tr("تلاش دوباره"))
            }
        } else if (items.isEmpty()) {
            Text(tr("لیست APN خالی برگشت."), color = Muted)
        }
        items.forEachIndexed { index, item ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                RadioButton(
                    selected = item.isDefault,
                    enabled = listLoadedOk && !busy,
                    onClick = {
                        items.forEachIndexed { i, other ->
                            items[i] = other.copy(isDefault = i == index)
                        }
                    }
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        item.name.ifEmpty { item.apnName },
                        fontWeight = FontWeight.Bold, fontSize = 15.sp
                    )
                    Text(
                        tr("APN: %s • احراز هویت: %s").format(item.apnName, apnAuthName(item.auth)) +
                            if (item.isDefault) tr(" • پیش‌فرض") else "",
                        color = Muted, fontSize = 13.sp
                    )
                }
                if (item.editable) {
                    TextButton(
                        onClick = { editingIndex = index },
                        enabled = listLoadedOk && !busy
                    ) { Text(tr("ویرایش")) }
                    TextButton(
                        onClick = {
                            if (item.isDefault) {
                                statusList = tr("APN پیش‌فرض را نمی‌شود حذف کرد؛ اول یک APN دیگر را پیش‌فرض کن")
                                statusListError = true
                            } else {
                                items.removeAt(index)
                            }
                        },
                        enabled = listLoadedOk && !busy
                    ) {
                        Text(tr("حذف"), color = Color(0xFFFCA5A5))
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { addingNew = true },
                enabled = listLoadedOk && !busy && items.size < apnCap
            ) { Text(tr("افزودن APN")) }
            Button(
                onClick = {
                    val problem = apnListProblem(
                        items.map {
                            Triple(it.name, it.apnName, it.editable)
                        },
                        items.count { it.isDefault },
                        apnCap
                    )
                    if (problem != null) {
                        statusList = problem
                        statusListError = true
                    } else {
                        confirmSaveList = true
                    }
                },
                enabled = !busy && listLoadedOk && items.isNotEmpty()
            ) { Text(tr("ذخیره‌ی لیست APN")) }
        }
        Text(
            tr("APN اشتباه یعنی قطع اینترنت؛ APN فعلی ایرانسل تو mtnirancell است. ") +
                tr("قبل از تغییر، مقدار فعلی را یادداشت کن."),
            color = Muted, fontSize = 13.sp
        )
    }

    SectionCard(tr("تنظیمات APN (MTU و نوع IP)")) {
        StatusLine(statusSettings, statusSettingsError)
        if (!settingsReady) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
        } else if (!settingsLoadedOk) {
            Text(
                tr("تنظیمات فعلی خوانده نشد؛ برای جلوگیری از بازنویسی اشتباه، ذخیره‌ی این بخش غیرفعال است."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
            OutlinedButton(
                onClick = { scope.launch { loadSettings() } },
                enabled = !busy
            ) {
                Text(tr("تلاش دوباره"))
            }
        } else {
            OutlinedTextField(
                value = mtu,
                onValueChange = {
                    mtu = it.filter { c -> c.isDigit() }.take(4)
                },
                label = { Text(tr("MTU (۵۷۶ تا ۱۵۰۰)")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            AppDropdown(
                label = "نوع IP",
                value = ipType,
                options = listOf("IP" to "IPv4", "IPV6" to "IPv6", "IPV4V6" to "IPv4+IPv6"),
                enabled = !busy,
                onChange = { ipType = it }
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("NAT روی APN"), modifier = Modifier.weight(1f))
                Switch(
                    checked = nat, onCheckedChange = { nat = it },
                    enabled = !busy
                )
            }
            Button(
                onClick = {
                    if (!Validators.isValidMtu(mtu, ipType)) {
                        val range = Validators.mtuRange(ipType)
                        statusSettings = tr("MTU برای این نوع IP باید بین %s تا %s باشد")
                            .format(range.first, range.last)
                        statusSettingsError = true
                    } else {
                        confirmSaveSettings = true
                    }
                },
                enabled = !busy && settingsLoadedOk,
                modifier = Modifier.fillMaxWidth()
            ) { Text(tr("ذخیره‌ی تنظیمات APN")) }
        }
    }

    editingIndex?.let { index ->
        if (index in items.indices) {
            ApnEditDialog(
                item = items[index],
                others = items.filterIndexed { i, _ -> i != index },
                onDismiss = { editingIndex = null },
                onSave = { edited ->
                    items[index] = edited
                    editingIndex = null
                }
            )
        }
    }

    if (addingNew) {
        // Draft only joins the list on confirm; cancel leaves no empty APN.
        ApnEditDialog(
            item = ApnItem("", "", "0", "", "", editable = true, isDefault = false),
            others = items.toList(),
            onDismiss = { addingNew = false },
            onSave = { edited ->
                items.add(edited)
                addingNew = false
            }
        )
    }

    if (confirmSaveList) {
        ConfirmDialog(
            title = tr("ذخیره‌ی لیست APN؟"),
            text = tr("APN پیش‌فرض و ویرایش‌ها روی مودم اعمال می‌شود و اتصال ") +
                tr("اینترنت ممکن است چند لحظه قطع و وصل شود."),
            onDismiss = { confirmSaveList = false },
            onConfirm = {
                confirmSaveList = false
                busy = true
                scope.launch {
                    val array = JSONArray()
                    items.forEach { item ->
                        array.put(
                            apnItemPayload(
                                item.name, item.apnName, item.auth,
                                item.loadedAuth, item.user, item.password,
                                item.editable, item.isDefault,
                                item.loadedIsDefault, item.raw,
                                item.ipVersion, item.loadedIpVersion
                            )
                        )
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            248, tr("لیست APN"),
                            JSONObject().put("apn_list", array)
                        )
                    }
                    // busy held through the reload delay; only the
                    // list reloads, settings edits stay untouched.
                    if (result.ok) {
                        delay(2000)
                        if (loadList(keepFormOnFailure = true)) {
                            statusList = tr("لیست APN ذخیره شد.")
                            statusListError = false
                        }
                    } else {
                        statusList = result.error ?: tr("ذخیره‌ی APN ناموفق بود")
                        statusListError = true
                    }
                    busy = false
                }
            }
        )
    }

    if (confirmSaveSettings) {
        ConfirmDialog(
            title = tr("ذخیره‌ی تنظیمات APN؟"),
            text = tr("هشدار: تغییر MTU و نوع IP و NAT ممکن است اینترنت را قطع و وصل کند. ادامه می‌دهی؟"),
            onDismiss = { confirmSaveSettings = false },
            onConfirm = {
                confirmSaveSettings = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            213, tr("تنظیمات APN"),
                            JSONObject()
                                .put("subcmd", 3)
                                .put("selectType", ipType)
                                .put(
                                    "apnMTU",
                                    Validators.normalizeDigits(mtu).trim()
                                )
                                .put("apnNatName", if (nat) "1" else "0")
                        )
                    }
                    // busy held through the reload; only the settings
                    // reload, list edits stay untouched.
                    if (result.ok) {
                        if (loadSettings(keepFormOnFailure = true)) {
                            statusSettings = tr("تنظیمات APN ذخیره شد.")
                            statusSettingsError = false
                        }
                    } else {
                        statusSettings = result.error ?: tr("ذخیره ناموفق بود")
                        statusSettingsError = true
                    }
                    busy = false
                }
            }
        )
    }
}

private fun apnAuthName(code: String): String = when (code) {
    "0" -> tr("بدون احراز هویت")
    "1" -> "PAP"
    "2" -> "CHAP"
    "3" -> "PAP/CHAP"
    else -> code
}

@Composable
private fun ApnEditDialog(
    item: ApnItem,
    others: List<ApnItem> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (ApnItem) -> Unit
) {
    var name by remember { mutableStateOf(item.name) }
    var apnName by remember { mutableStateOf(item.apnName) }
    var auth by remember { mutableStateOf(item.auth) }
    var ipVersion by remember { mutableStateOf(item.ipVersion) }
    // Panel APN dialog has only Name/APN/Auth; existing credential
    // values returned by the modem are preserved untouched on save.
    var error by remember { mutableStateOf<String?>(null) }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("ویرایش APN")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text(tr("نام نمایشی")) }, singleLine = true
                )
                OutlinedTextField(
                    value = apnName, onValueChange = { apnName = it.trim() },
                    label = { Text("APN") }, singleLine = true
                )
                AppDropdown(
                    label = "نسخه‌ی IP",
                    value = ipVersion,
                    options = listOf(
                        "" to "پیش‌فرض مودم", "IPV4" to "IPv4",
                        "IPV6" to "IPv6", "IPV4V6" to "IPv4+IPv6"
                    ).let { base ->
                        if (base.any { it.first == ipVersion }) base
                        else base + (ipVersion to ipVersion)
                    },
                    onChange = { ipVersion = it }
                )
                AppDropdown(
                    label = "احراز هویت",
                    value = auth,
                    options = listOf("0", "1", "2", "3").map { it to apnAuthName(it) },
                    onChange = { auth = it }
                )
                error?.let {
                    Text(trStatus(it), color = Color(0xFFFCA5A5), fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (name.isBlank() || apnName.isBlank()) {
                    error = tr("نام نمایشی و APN نباید خالی باشد")
                } else if (others.any {
                        it.name.trim().equals(name.trim(), true)
                    }
                ) {
                    error = tr("نام نمایشی تکراری در لیست هست")
                } else {
                    onSave(
                        item.copy(
                            name = name.trim(), apnName = apnName, auth = auth,
                            ipVersion = ipVersion
                        )
                    )
                }
            }) { Text(tr("ثبت در لیست")) }
        },
        dismissButton = {
            DialogCancelButton(onDismiss)
        }
    )
}

// ---------------------------------------------------------------- SMS / USSD

private data class SmsItem(
    val index: String,
    val flag: String,
    val phone: String,
    val date: String,
    val text: String
)

private fun parseSmsList(json: JSONObject?): List<SmsItem> {
    val raw = json?.optString("sms_list").orEmpty()
    if (raw.isEmpty()) return emptyList()
    return raw.split(",").mapNotNull { entry ->
        val parts = b64Decode(entry).split(" ")
        if (parts.size < 5) return@mapNotNull null
        SmsItem(
            index = parts[0],
            flag = parts[1],
            phone = parts[2].replace("$", " "),
            date = parts[3] + " " + parts[4],
            text = parts.drop(5).joinToString(" ")
        )
    }
}

@Composable
internal fun SmsUssdTab(client: ModemClient, showUssd: Boolean = true) {
    val scope = rememberCoroutineScope()
    var box by remember { mutableStateOf(0) } // 0 inbox, 1 outbox
    val messages = remember { mutableStateListOf<SmsItem>() }
    var total by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf("") }
    var smsText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<SmsItem?>(null) }
    var deleteBox by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var confirmSend by remember { mutableStateOf(false) }
    // Generation guard: a stale load/delete for a previous box is dropped.
    var generation by remember { mutableStateOf(0) }
    var messagesBox by remember { mutableStateOf(-1) }
    var smsMeta by remember { mutableStateOf("") }

    suspend fun load() {
        val myGeneration = ++generation
        val myBox = box
        loading = true
        try {
            val collected = mutableListOf<SmsItem>()
            val seenPages = mutableSetOf<String>()
            var page = 1
            var totalCount = -1
            var pageSize = 0
            var failure: String? = null
            var incomplete = false
            var newTotal = ""
            // Read every page (page_num loop driven by sms_total), but
            // stop on a repeated page / no new items and cap the loop:
            // a modem ignoring page_num must not loop forever.
            while (page <= 50) {
                val result = withContext(Dispatchers.IO) {
                    client.getCmd(
                        12, tr("پیامک‌ها"),
                        JSONObject().put("page_num", page).put("subcmd", myBox)
                    )
                }
                if (!result.ok || result.json == null) {
                    failure = result.error
                    break
                }
                val items = parseSmsList(result.json)
                val signature = items.joinToString(",") { it.index }
                if (items.isNotEmpty() && !seenPages.add(signature)) {
                    incomplete = true
                    break
                }
                if (page == 1) {
                    pageSize = items.size
                    totalCount = result.json?.optString("sms_total")
                        ?.toIntOrNull() ?: items.size
                    newTotal = result.json?.optString("sms_total").orEmpty()
                    val unread = result.json?.optString("sms_unread").orEmpty()
                    val full = listOf(
                        "receive_full" to "ورودی پر است",
                        "send_full" to "خروجی پر است",
                        "draft_full" to "پیش‌نویس پر است"
                    ).filter {
                        result.json?.optString(it.first) == "1"
                    }.map { tr(it.second) }
                    smsMeta = listOfNotNull(
                        unread.takeIf { it.isNotBlank() && it != "0" }
                            ?.let { tr("خوانده‌نشده: %s").format(it) },
                        full.takeIf { it.isNotEmpty() }
                            ?.joinToString("، ")
                    ).joinToString(" • ")
                }
                val known = collected.map { it.index }.toSet()
                val fresh = items.filter { it.index !in known }
                collected.addAll(fresh)
                if (items.isEmpty() || pageSize == 0 ||
                    collected.size >= totalCount
                ) break
                if (fresh.isEmpty()) {
                    incomplete = true
                    break
                }
                page++
                if (page > 50 && collected.size < totalCount) {
                    incomplete = true
                }
            }
            if (myGeneration != generation || myBox != box) return
            val failed = failure != null || incomplete
            if (failed && messagesBox == myBox && messages.isNotEmpty()) {
                // Keep the previous complete list instead of silently
                // replacing it with a partial one.
                status = failure
                    ?: tr("خواندن همه‌ی پیامک‌ها کامل نشد؛ فهرست قبلی نگه داشته شد.")
                statusError = true
                return
            }
            messages.clear()
            messages.addAll(collected)
            messagesBox = myBox
            // A failed load must not keep showing the previous total.
            total = if (failed && collected.isEmpty()) "" else newTotal
            when {
                !failed -> {
                    status = null
                    statusError = false
                }
                failure != null && collected.isNotEmpty() -> {
                    status = tr("فقط بخشی از پیامک‌ها خوانده شد؛ فهرست کامل نیست.")
                    statusError = true
                }
                failure != null -> {
                    status = failure ?: tr("خواندن پیامک‌ها ناموفق بود")
                    statusError = true
                }
                incomplete -> {
                    status = tr("فقط بخشی از پیامک‌ها خوانده شد؛ فهرست کامل نیست.")
                    statusError = true
                }
            }
        } finally {
            if (myGeneration == generation) loading = false
        }
    }

    LaunchedEffect(box) { load() }

    SectionCard(tr("پیامک‌های سیم‌کارت مودم")) {
        StatusLine(status, statusError)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = box == 0,
                onClick = {
                    if (box != 0) {
                        total = ""
                        messages.clear()
                        messagesBox = -1
                        status = null
                        box = 0
                    }
                },
                enabled = !busy && !loading,
                label = { Text(tr("صندوق ورودی")) }
            )
            FilterChip(
                selected = box == 1,
                onClick = {
                    if (box != 1) {
                        total = ""
                        messages.clear()
                        messagesBox = -1
                        status = null
                        box = 1
                    }
                },
                enabled = !busy && !loading,
                label = { Text(tr("ارسال‌شده‌ها")) }
            )
            OutlinedButton(
                onClick = { scope.launch { load() } },
                enabled = !busy && !loading
            ) {
                Text(tr("تازه‌سازی"))
            }
        }
        if (total.isNotEmpty()) {
            Text(tr("تعداد کل: %s").format(total), color = Muted, fontSize = 13.sp)
            if (smsMeta.isNotEmpty()) {
                Text(smsMeta, color = Color(0xFFFCA5A5), fontSize = 13.sp)
            }
        }
        if (messages.isEmpty()) {
            Text(tr("پیامکی نیست."), color = Muted)
        }
        messages.forEach { sms ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        sms.phone,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(sms.date, color = Muted, fontSize = 12.sp)
                }
                Text(sms.text, fontSize = 14.sp)
                Row {
                    if (box == 0 && sms.flag != "1") {
                        TextButton(
                            onClick = {
                                val myBox = box
                                busy = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        client.postCmd(
                                            12, tr("خوانده‌شده"),
                                            JSONObject().put("index", sms.index)
                                        )
                                    }
                                    busy = false
                                    if (!result.ok) {
                                        status = result.error
                                            ?: tr("ثبت خوانده‌شده ناموفق بود")
                                        statusError = true
                                    } else if (myBox == box) {
                                        load()
                                    }
                                }
                            },
                            enabled = !busy && !loading
                        ) { Text(tr("خوانده شد")) }
                    }
                    TextButton(
                        onClick = {
                            val sender = Validators.normalizeDigits(sms.phone)
                                .replace(" ", "").replace("-", "")
                            if (sender.matches(Regex("\\+?\\d{5,15}"))) {
                                phone = sender
                            } else {
                                status = tr("فرستنده‌ی این پیامک شماره نیست (نام خدماتی است) و نمی‌شود به آن پاسخ داد")
                                statusError = true
                            }
                        },
                        enabled = !busy && !loading
                    ) { Text(tr("پاسخ")) }
                    TextButton(
                        onClick = {
                            deleteTarget = sms
                            deleteBox = box
                        },
                        enabled = !busy && !loading
                    ) {
                        Text(tr("حذف"), color = Color(0xFFFCA5A5))
                    }
                }
            }
        }
    }

    SectionCard(tr("ارسال پیامک")) {
        OutlinedTextField(
            value = phone, onValueChange = { phone = it.trim() },
            label = { Text(tr("شماره گیرنده")) },
            singleLine = true, enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = smsText, onValueChange = { smsText = it },
            label = { Text(tr("متن پیامک")) },
            enabled = !busy, modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                val normalizedPhone = Validators.normalizeDigits(phone)
                    .replace(" ", "").replace("-", "")
                when {
                    !normalizedPhone.matches(Regex("\\+?\\d{5,15}")) -> {
                        status = tr("شماره گیرنده معتبر نیست؛ فقط رقم و در صورت نیاز + در ابتدا")
                        statusError = true
                    }
                    smsText.isBlank() -> {
                        status = tr("متن پیامک نباید خالی باشد")
                        statusError = true
                    }
                    smsText.length > 1000 -> {
                        status = tr("متن پیامک بیش از حد طولانی است (حداکثر ۱۰۰۰ نویسه)")
                        statusError = true
                    }
                    else -> confirmSend = true
                }
            },
            enabled = !busy && !loading,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("ارسال پیامک")) }
    }

    if (confirmSend) {
        val normalizedPhone = Validators.normalizeDigits(phone)
            .replace(" ", "").replace("-", "")
        ConfirmDialog(
            title = tr("ارسال پیامک؟"),
            text = tr("پیامک به شماره‌ی %s ارسال شود؟").format(normalizedPhone),
            confirmLabel = tr("ارسال پیامک"),
            onDismiss = { confirmSend = false },
            onConfirm = {
                confirmSend = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            13, tr("ارسال پیامک"),
                            JSONObject()
                                .put("phoneNo", normalizedPhone)
                                .put("content", b64Encode(smsText))
                        )
                    }
                    busy = false
                    status = if (result.ok) {
                        smsText = ""
                        tr("پیامک ارسال شد.")
                    } else {
                        result.error ?: tr("ارسال پیامک ناموفق بود")
                    }
                    statusError = !result.ok
                    if (result.ok && box == 1) load()
                }
            }
        )
    }

    // SMS settings (panel SMS > SMS Setting, cmd 16; capture JS:
    // smsSw/dmCsca/maxSize 50..1000, success = truthy success).
    GenericFormCard(
        client,
        FormSpec(
            title = "تنظیمات پیامک",
            cmd = 16,
            fields = listOf(
                FField("smsSw", "قابلیت پیامک فعال باشد", FType.SWITCH),
                FField("dmCsca", "شماره‌ی مرکز پیامک (SMSC)"),
                FField("maxSize", "حداکثر تعداد پیامک ذخیره‌شده (۵۰ تا ۱۰۰۰)", FType.NUMBER),
                FField("maxLen", "حداکثر طول پیامک", FType.READONLY),
                FField("redirect_sw", "هدایت پیامک فعال باشد", FType.SWITCH),
                FField("redirect_phone", "شماره‌ی هدایت پیامک"),
                FField("smscSw", "وضعیت مرکز پیامک (خواندنی)", FType.READONLY)
            ),
            validator = { values ->
                val size = Validators.normalizeDigits(values["maxSize"].orEmpty())
                    .trim().toIntOrNull()
                when {
                    size == null || size !in 50..1000 ->
                        tr("حداکثر تعداد پیامک باید بین ۵۰ تا ۱۰۰۰ باشد.")
                    values["dmCsca"].orEmpty().isNotBlank() &&
                        !Validators.normalizeDigits(values["dmCsca"].orEmpty())
                            .replace(" ", "").replace("-", "")
                            .matches(Regex("\\+?\\d{5,15}")) ->
                        tr("شماره‌ی مرکز پیامک معتبر نیست.")
                    values["redirect_sw"] == "1" &&
                        !Validators.normalizeDigits(
                            values["redirect_phone"].orEmpty()
                        ).replace(" ", "").replace("-", "")
                            .matches(Regex("\\+?\\d{5,15}")) ->
                        tr("شماره‌ی هدایت پیامک معتبر نیست.")
                    else -> null
                }
            },
            // Panel: dmCsca sent only when smscSw=="1" (editable);
            // otherwise the modem keeps its automatic SMSC.
            payloadTransform = { payload, loaded ->
                if (loaded?.optString("smscSw") != "1") {
                    payload.remove("dmCsca")
                }
                payload
            }
        )
    )

    if (showUssd) UssdCard(client)

    deleteTarget?.let { sms ->
        ConfirmDialog(
            title = tr("حذف پیامک؟"),
            text = tr("پیامک %s از روی سیم‌کارت مودم حذف می‌شود.").format(sms.phone),
            confirmLabel = tr("حذف کن"),
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                // Re-check the target still belongs to the shown box/list.
                if (deleteBox != box ||
                    messages.none { it.index == sms.index }
                ) {
                    status = tr("فهرست پیامک‌ها عوض شده؛ دوباره تازه‌سازی کن")
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            14, tr("حذف پیامک"),
                            JSONObject()
                                .put("index", sms.index)
                                .put("subcmd", deleteBox)
                        )
                    }
                    busy = false
                    status = if (result.ok) tr("پیامک حذف شد.")
                    else result.error ?: tr("حذف ناموفق بود")
                    statusError = !result.ok
                    if (result.ok && deleteBox == box) load()
                }
            }
        )
    }
}

internal fun decodeUssdMessage(raw: String): String {
    if (raw.isEmpty()) return ""
    // Plain numeric / short ASCII replies are NOT UCS-2 hex: a balance
    // like "1234" must stay "1234", not become a random Unicode char.
    // Short numeric replies stay numeric; long all-digit strings can
    // still be UCS-2 (Persian text encodes to digits only).
    if (raw.all { it.isDigit() } && raw.length < 16) return raw
    if (raw.length < 4 || raw.length % 2 != 0 ||
        !raw.matches(Regex("[0-9A-Fa-f]+"))
    ) return raw
    // UCS-2 is 4 hex digits per char; anything else is plain text.
    if (raw.length % 4 != 0) return raw
    // Short hex-looking words (ABCD, CAFE, DEADBEEF…) are plain text,
    // not UCS-2: only decode longer strings that carry the typical
    // 00xx / xx00 high-byte pattern of UCS-2 text.
    if (raw.length < 16) return raw
    // Persian/Arabic UCS-2 has high byte 06, Latin 00; accept either
    // pattern, or a long string decoding to mostly letters.
    val hasUcs2Pattern = (0 until raw.length step 4).any { i ->
        raw.substring(i, i + 2) in setOf("00", "06") ||
            raw.substring(i + 2, i + 4) == "00"
    }
    if (!hasUcs2Pattern) return raw
    val builder = StringBuilder()
    var i = 0
    while (i + 4 <= raw.length) {
        val code = raw.substring(i, i + 4).toInt(16)
        val ch = code.toChar()
        // Only accept a decode that is fully printable text.
        if (code != 0 && code != 9 && code != 10 &&
            (ch.isISOControl() || code == 0xFFFD)
        ) return raw
        if (code != 0) builder.append(if (code == 9) ' ' else ch)
        i += 4
    }
    val decoded = builder.toString().trim()
    return decoded.ifEmpty { raw }
}

/** USSD poll status from cmd 350's message field. */
internal enum class UssdPoll { WAITING, TIMEOUT, OPERATOR_ERROR, REPLY }

internal fun ussdPollOutcome(message: String?): UssdPoll =
    when (message?.trim().orEmpty()) {
        "" -> UssdPoll.WAITING
        "507" -> UssdPoll.TIMEOUT
        "506" -> UssdPoll.OPERATOR_ERROR
        else -> UssdPoll.REPLY
    }

@Composable
internal fun UssdCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("") }
    var response by remember { mutableStateOf("") }
    var needReply by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmUssd by remember { mutableStateOf<String?>(null) }
    var cancelling by remember { mutableStateOf(false) }
    // Generation guard so Cancel during polling invalidates the poll.
    var sessionGen by remember { mutableStateOf(0) }

    suspend fun pollResponse(myGen: Int) {
        // Poll for up to ~15 s; operators are often slower than one check.
        repeat(8) { attempt ->
            delay(if (attempt == 0) 2500 else 1800)
            if (myGen != sessionGen) return
            val result = withContext(Dispatchers.IO) {
                client.getCmd(350, tr("پاسخ USSD"))
            }
            val message = result.json?.optString("message").orEmpty()
            // 506/507 are specific operator statuses, reachable
            // even if the transport layer judged the reply an
            // error; check them before the generic failure.
            when (ussdPollOutcome(message)) {
                UssdPoll.WAITING -> {
                    if (!result.ok) {
                        response = ""
                        needReply = false
                        status = result.error
                            ?: tr("خواندن پاسخ USSD ناموفق بود")
                        statusError = true
                        return
                    }
                    Unit // not ready yet, keep polling
                }
                UssdPoll.TIMEOUT -> {
                    response = ""
                    needReply = false
                    status = tr("مهلت پاسخ USSD تمام شد.")
                    statusError = true
                    return
                }
                UssdPoll.OPERATOR_ERROR -> {
                    response = ""
                    needReply = false
                    status = tr("خطای USSD از طرف اپراتور.")
                    statusError = true
                    return
                }
                UssdPoll.REPLY -> {
                    if (!result.ok) {
                        response = ""
                        needReply = false
                        status = result.error
                            ?: tr("خواندن پاسخ USSD ناموفق بود")
                        statusError = true
                        return
                    }
                    response = decodeUssdMessage(message)
                    needReply = result.json?.optString("need_reply") == "1"
                    status = null
                    return
                }
            }
        }
        response = ""
        needReply = false
        status = tr("پاسخی از اپراتور نیامد.")
        statusError = true
    }

    suspend fun send(ussdCode: String) {
        val myGen = ++sessionGen
        busy = true
        // A new send invalidates any previous response/reply prompt.
        response = ""
        needReply = false
        val result = withContext(Dispatchers.IO) {
            client.postCmd(
                350, "USSD",
                JSONObject().put("subcmd", "0")
                    .put("ussd_code", Validators.normalizeDigits(ussdCode))
            )
        }
        if (myGen != sessionGen) return
        if (result.ok) {
            status = tr("ارسال شد؛ منتظر پاسخ اپراتور…")
            statusError = false
            pollResponse(myGen)
        } else {
            response = ""
            needReply = false
            status = result.error ?: tr("ارسال USSD ناموفق بود")
            statusError = true
        }
        if (myGen == sessionGen) busy = false
    }

    SectionCard(tr("کد USSD")) {
        StatusLine(status, statusError)
        OutlinedTextField(
            value = code, onValueChange = { code = it.trim() },
            label = { Text(tr("کد USSD، مثل *555#")) },
            singleLine = true, enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val normalized = Validators.normalizeDigits(code)
                    if (normalized.matches(Regex("[*#0-9+]+"))) {
                        confirmUssd = normalized
                    } else {
                        status = tr("کد USSD معتبر نیست؛ فقط رقم و * و #")
                        statusError = true
                    }
                },
                enabled = !busy && code.isNotEmpty()
            ) { Text(tr("اجرا")) }
            OutlinedButton(
                onClick = {
                    // Invalidate any in-flight poll first, so its late
                    // result cannot resurrect a cancelled session.
                    sessionGen++
                    cancelling = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            client.postCmd(
                                350, tr("لغو USSD"),
                                JSONObject().put("subcmd", "1")
                            )
                        }
                        cancelling = false
                        busy = false
                        if (result.ok) {
                            response = ""
                            needReply = false
                            status = tr("جلسه USSD بسته شد.")
                            statusError = false
                        } else {
                            status = result.error ?: tr("لغو جلسه USSD ناموفق بود")
                            statusError = true
                        }
                    }
                },
                // Cancel stays usable while a poll is running.
                enabled = !cancelling
            ) { Text(tr("لغو جلسه")) }
        }
        if (response.isNotEmpty()) {
            Text(tr("پاسخ اپراتور:"), fontWeight = FontWeight.Bold)
            Text(response, fontSize = 15.sp)
        }
        if (needReply) {
            OutlinedTextField(
                value = reply, onValueChange = { reply = it.trim() },
                label = { Text(tr("پاسخ تو")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { confirmUssd = reply },
                enabled = !busy && reply.isNotEmpty()
            ) { Text(tr("ارسال پاسخ")) }
        }
    }

    confirmUssd?.let { ussdCode ->
        ConfirmDialog(
            title = tr("اجرای USSD؟"),
            text = tr("این کد یا پاسخ به اپراتور ارسال شود؟ %s").format(ussdCode),
            confirmLabel = tr("اجرا کن"),
            onDismiss = { confirmUssd = null },
            onConfirm = {
                confirmUssd = null
                scope.launch {
                    send(ussdCode)
                    if (reply == ussdCode) reply = ""
                }
            }
        )
    }
}

// ---------------------------------------------------------------- Network / system

@Composable
internal fun NetworkSystemTab(
    client: ModemClient,
    results: Map<Int, CmdResult>,
    showReboot: Boolean = true,
    showData: Boolean = true,
    onRebooted: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var dataOn by remember { mutableStateOf<Boolean?>(null) }
    var networkMode by remember { mutableStateOf("") }
    var flightMode by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var confirmData by remember { mutableStateOf<Boolean?>(null) }
    var confirmReboot by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }

    /**
     * [preserveStatus] is set for the reload after a data toggle: the
     * toggle's own success/error must not be erased by that reload.
     * A failed reload only replaces a success status (the state is
     * then unknown); an existing toggle error stays visible.
     */
    suspend fun load(preserveStatus: Boolean = false) {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(218, tr("حالت شبکه"))
        }
        val dialMode = result.json?.optString("dialMode").orEmpty()
        if (result.ok && (dialMode == "0" || dialMode == "1")) {
            dataOn = dialMode == "1"
            loadFailed = false
            networkMode = result.json?.optString("networkMode").orEmpty()
            flightMode = result.json?.optString("flightMode").orEmpty()
            if (!preserveStatus) {
                status = null
                statusError = false
            }
        } else {
            // Missing/unknown dialMode is NOT "data off".
            dataOn = null
            loadFailed = true
            if (!preserveStatus || !statusError || status == null) {
                status = result.error
                    ?: tr("وضعیت دیتا از مودم خوانده نشد؛ نامشخص است")
                statusError = true
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    if (showData) SectionCard(tr("اینترنت سیم‌کارت")) {
        StatusLine(status, statusError)
        KeyValueRow(tr("کد حالت شبکه فعلی"), networkMode.ifEmpty { "-" })
        KeyValueRow(
            tr("حالت پرواز"),
            when (flightMode) {
                "1" -> tr("روشن")
                "0" -> tr("خاموش")
                else -> "-"
            }
        )
        KeyValueRow(
            tr("وضعیت دیتا"),
            when (dataOn) {
                true -> tr("روشن")
                false -> tr("خاموش")
                null -> tr("نامشخص")
            }
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("دیتای موبایل روشن باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = dataOn == true,
                onCheckedChange = { confirmData = it },
                enabled = dataOn != null && !busy
            )
        }
        if (dataOn == null) {
            if (loadFailed) {
                OutlinedButton(
                    onClick = { scope.launch { load() } },
                    enabled = !busy
                ) { Text(tr("تلاش دوباره")) }
            } else {
                Text(tr("در حال خواندن از مودم…"), color = Muted)
            }
        }
        Text(
            tr("خاموش‌کردن دیتا اینترنت همه‌ی دستگاه‌های خانه را قطع می‌کند؛ ") +
                tr("دسترسی به خود مودم از وای‌فای سر جایش می‌ماند."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (showReboot) SectionCard(tr("سیستم")) {
        if (!showData) StatusLine(status, statusError)
        Text(
            tr("ری‌استارت مودم حدود دو دقیقه طول می‌کشد و اینترنت خانه در این مدت قطع است."),
            color = Muted, fontSize = 13.sp
        )
        Button(
            onClick = { confirmReboot = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("ری‌استارت مودم")) }
    }

    confirmData?.let { target ->
        ConfirmDialog(
            title = if (target) tr("روشن‌کردن دیتا؟") else tr("خاموش‌کردن دیتا؟"),
            text = if (target) {
                tr("اتصال اینترنت سیم‌کارت برقرار می‌شود.")
            } else {
                tr("اینترنت همه‌ی دستگاه‌های خانه قطع می‌شود.")
            },
            onDismiss = { confirmData = null },
            onConfirm = {
                confirmData = null
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            222, tr("دیتای موبایل"),
                            JSONObject().put("dialMode", if (target) "1" else "0")
                        )
                    }
                    status = if (result.ok) {
                        if (target) tr("دیتا روشن شد.") else tr("دیتا خاموش شد.")
                    } else {
                        result.error ?: tr("تغییر دیتا ناموفق بود")
                    }
                    statusError = !result.ok
                    // busy held through the reload delay; the reload
                    // must not erase the toggle result above.
                    delay(3000)
                    load(preserveStatus = true)
                    busy = false
                }
            }
        )
    }

    if (confirmReboot) {
        ConfirmDialog(
            title = tr("ری‌استارت مودم؟"),
            text = tr("مودم خاموش و روشن می‌شود و حدود دو دقیقه اینترنت قطع است. ") +
                tr("بعد از بالا آمدن، دوباره در اپ وارد شو."),
            confirmLabel = tr("ری‌استارت کن"),
            onDismiss = { confirmReboot = false },
            onConfirm = {
                confirmReboot = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            6, tr("ری‌استارت"),
                            JSONObject().put("rebootType", 1)
                        )
                    }
                    busy = false
                    if (result.ok || result.uncertain) {
                        // Reboot drops the connection; a lost answer most
                        // likely means it is already restarting.
                        onRebooted()
                    } else {
                        status = result.error ?: tr("ری‌استارت ناموفق بود")
                        statusError = true
                    }
                }
            }
        )
    }
}

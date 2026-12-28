package com.abadanvpn.x28manager

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Extra Wi-Fi + Device Settings pages (see PANEL-API-MAP.md Sections B and C).
// WifiFormCard translates labels/notes itself, so form strings stay raw Persian.

private fun sw(key: String, label: String, invert: Boolean = false) =
    FField(key, label, FType.SWITCH, invert = invert)

private fun tx(key: String, label: String, def: String = "") =
    FField(key, label, FType.TEXT, defaultValue = def)

private fun nm(key: String, label: String, def: String = "") =
    FField(key, label, FType.NUMBER, defaultValue = def)

private fun pw(key: String, label: String) = FField(key, label, FType.PASSWORD)

private fun ro(key: String, label: String) = FField(key, label, FType.READONLY)

private fun ch(key: String, label: String, vararg options: Pair<String, String>) =
    FField(key, label, FType.CHOICE, options = options.toList())

/** Choice seeded with its first option when the modem sends ""
 * (off-state forms: TR-369/SNMP/DDNS, capture 2026-12-28). */
private fun chd(key: String, label: String, vararg options: Pair<String, String>) =
    FField(
        key, label, FType.CHOICE, options = options.toList(),
        defaultValue = options.firstOrNull()?.first.orEmpty()
    )

// Selectable auth from tmp_wlan_para.json authentication[]
// (captured 2026-12-27): OPEN/WPA2/WPA-WPA2/WPA3/WPA2-WPA3 only.
private val authOptions = listOf(
    "0" to "بدون رمز (Open)",
    "2" to "WPA2-PSK", "3" to "WPA/WPA2-PSK", "4" to "WPA3-PSK",
    "5" to "WPA2/WPA3-PSK"
)

private val ipVersionOptions = arrayOf(
    "IPV4" to "IPv4", "IPV6" to "IPv6", "IPV4V6" to "IPv4+IPv6"
)

/** Persian/Arabic digits -> ASCII and trim; for every custom payload. */
private fun norm(value: String?): String =
    Validators.normalizeDigits(value.orEmpty()).trim()

private fun normInt(value: String?): Int? = norm(value).toIntOrNull()

/** Unsigned user-input number: "+80" is invalid, never parsed into range. */
private fun normUnsignedInt(value: String?): Int? =
    Validators.parseUnsignedInt(value.orEmpty())

/**
 * Text fields whose value is a credential, a name or a URL must never be
 * digit-normalized: Persian/Arabic digits inside them are part of the
 * stored value (TR-069 url/userName/linkUserName, SNMP communities and
 * authUsername, VXLAN tunnel name, 5G slice identifiers, ...). Only
 * NUMBER fields and IP/MAC/host/port/code-like text fields get their
 * digits normalized; everything else is merely trimmed.
 */
private val noNormalizeKeys = setOf(
    "url", "esimurl", "username", "linkusername", "authusername",
    "loginname", "authname", "phonename", "regaccount",
    "readcommunity", "writecommunity", "tunnelname", "name",
    "endpointid", "subscritopic", "publishtopic",
    "fragmentlogin", "fragmentportal", "fragmentping",
    "fragmentauth", "fragmentpath", "whitelist"
)

private fun shouldNormalizeDigits(key: String): Boolean {
    val k = key.lowercase()
    if (k in noNormalizeKeys) return false
    if (k.startsWith("slice_")) return false
    if ("url" in k || "username" in k || "community" in k ||
        "topic" in k || "password" in k || "passwd" in k
    ) return false
    return true
}

/** Normalize digits only for IP/MAC/host/port/code-like [key]s. */
private fun normForKey(key: String, value: String?): String =
    if (shouldNormalizeDigits(key)) norm(value) else value.orEmpty().trim()

/** Untouched switch value ("true"/""/"1"/"0") -> panel "1"/"0". */
private fun sw01(value: String?): String =
    if (norm(value) == "1" || norm(value).equals("true", true)) "1" else "0"

private fun isValidNetmask(value: String?): Boolean =
    Validators.isValidNetmask(norm(value))

/**
 * Strict IPv6 literal check: exactly 8 groups, or one "::" compression
 * standing for at least one zero group (so at most 7 explicit groups).
 * An embedded IPv4 tail counts as two groups and is only allowed as
 * the final component. Rejects ":::", "1:2:3", a lone leading or
 * trailing colon, and an IPv4 part anywhere but the end.
 */
internal fun isValidIpv6Loose(value: String?): Boolean {
    val text = norm(value)
    if (!text.contains(":") || text.length !in 2..45) return false
    if (!text.all {
            it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' ||
                it == ':' || it == '.'
        }
    ) {
        return false
    }
    if (text.contains(":::")) return false
    val compressed = text.contains("::")
    if (compressed && text.split("::").size > 2) return false
    if ((text.startsWith(":") && !text.startsWith("::")) ||
        (text.endsWith(":") && !text.endsWith("::"))
    ) {
        return false
    }
    val groups = text.split(":").filter { it.isNotEmpty() }
    // Embedded IPv4: only as the very last component.
    val hasIpv4Tail = text.contains(".")
    if (hasIpv4Tail) {
        val tail = text.substringAfterLast(":")
        if (!Validators.isValidIpv4(tail)) return false
        if (groups.lastOrNull() != tail) return false
        if (groups.dropLast(1).any { it.contains(".") }) return false
    }
    val hexGroups = if (hasIpv4Tail) groups.dropLast(1) else groups
    if (hexGroups.any { it.length !in 1..4 }) return false
    // IPv4 tail counts as two groups.
    val effective = hexGroups.size + if (hasIpv4Tail) 2 else 0
    return if (compressed) effective <= 7 else effective == 8
}

private fun isMulticastOrBroadcastMac(value: String?): Boolean =
    !Validators.isValidUnicastMac(norm(value))

/**
 * Strict panel success: transport ok, no error indicators, the exact
 * success field present. `success:"true"` (string) is NOT accepted, and a
 * numeric non-zero `message` is an error code, never a success.
 */
private fun wifiStrictBase(result: CmdResult): JSONObject? {
    if (!result.ok) return null
    val json = result.json ?: return null
    if (ModemClient.hasErrorIndicators(json)) return null
    if (json.has("message")) {
        val message = json.opt("message")?.toString()?.trim().orEmpty()
        val numeric = message.toIntOrNull()
        if (numeric != null && numeric != 0) return null
    }
    return json
}

/** Panel success `1==success` (int 1, bool true or string "1" only). */
private fun wifiSuccessOne(result: CmdResult): Boolean {
    val json = wifiStrictBase(result) ?: return false
    if (!json.has("success")) return false
    val v = json.opt("success")
    return v == 1 || v == true || v?.toString() == "1"
}

internal fun wifiSuccessTruthy(result: CmdResult): Boolean {
    val json = wifiStrictBase(result) ?: return false
    if (!json.has("success")) return false
    val v = json.opt("success")
    // Panel truthy `success`: bool true, any non-zero number, and
    // the string forms "1"/"true" (never "0"/"false").
    return v == true || (v is Number && v.toDouble() != 0.0) ||
        v?.toString()?.trim()?.lowercase() in setOf("1", "true")
}

private fun wifiMessageZero(result: CmdResult): Boolean {
    val json = wifiStrictBase(result) ?: return false
    return json.has("message") && json.opt("message")?.toString()?.trim() == "0"
}

/** Explicit flag field, e.g. GRE flag=="1", antenna/VLAN flag=="0". */
private fun wifiFlagIs(result: CmdResult, expected: String): Boolean {
    val json = wifiStrictBase(result) ?: return false
    return json.has("flag") && json.opt("flag")?.toString()?.trim() == expected
}

private fun wifiErrorCodeZero(result: CmdResult): Boolean {
    val json = wifiStrictBase(result) ?: return false
    return json.has("errorCode") &&
        json.opt("errorCode")?.toString()?.trim() == "0"
}

/**
 * Wi-Fi MAC-list load shape: only an absent `datas` (or absent
 * `maclist` inside it) means close + empty list, like the panel.
 * A present-but-wrong-typed `datas`/`maclist` (JSON null, array,
 * string, non-object entry) is malformed and blocks saving instead
 * of being read as an empty list that a save would write back.
 */
internal fun macListLoadOk(json: JSONObject?): Boolean {
    if (json == null) return false
    if (!json.has("datas")) return true
    val datas = json.optJSONObject("datas") ?: return false
    if (datas.optString("macfilter") !in listOf("close", "allow", "deny")) {
        return false
    }
    if (!datas.has("maclist")) return true
    val maclist = datas.optJSONArray("maclist") ?: return false
    return (0 until maclist.length()).all {
        maclist.optJSONObject(it) != null
    }
}

/**
 * VLAN success is mode-correct (panel): bridge mode (networkMode 7)
 * judges `success` truthy, every other mode judges `flag=="0"`;
 * both on the strict base. An unknown mode accepts neither.
 */
internal fun vlanSuccess(result: CmdResult, networkMode: String?): Boolean =
    when (networkMode) {
        "7" -> wifiSuccessTruthy(result)
        "1", "2", "3", "4", "5" -> wifiFlagIs(result, "0")
        else -> false
    }

/**
 * eSIM info: only an empty/unsupported answer (empty body, or a
 * clean reply with no eSIM status) is the neutral "not active"
 * notice. Network/session/error replies are real errors.
 */
internal fun esimNeutralNotice(result: CmdResult): Boolean {
    if (result.unsupported) return true
    if (!result.ok || result.sessionExpired) return false
    val json = result.json ?: return false
    if (ModemClient.hasErrorIndicators(json)) return false
    if (!ModemClient.present(json, "esim_status")) return true
    val status = json.optString("esim_status").trim()
    return status.isEmpty() || status == "null"
}

/**
 * Wi-Fi advanced validation. Changed values keep the panel ranges
 * (maxNum 1..panel cap, thresholds -99..0 with connect >= eliminate);
 * a value still exactly as loaded never blocks saving just for
 * sitting outside an assumed range (txPower/channel/work-mode
 * shapes included) — it is resent unchanged. Absent thresholds
 * (blank, not loaded) are optional.
 */
internal fun wifiAdvancedProblem(
    values: Map<String, String>,
    loaded: Map<String, String?>,
    is5g: Boolean,
    maxNumCap: Int?
): String? {
    fun unchanged(key: String): Boolean {
        // A field the panel did not send and the form left blank is
        // unchanged too (e.g. absent bandWidth in older payloads).
        val loadedValue = loaded[key] ?: return norm(values[key]).isEmpty()
        return norm(values[key]) == norm(loadedValue)
    }
    fun rangeProblem(
        key: String,
        label: String,
        range: IntRange,
        required: Boolean
    ): String? =
        if (unchanged(key)) null
        else wifiRangeError(values, key, label, range, required)

    if (values.values.any { it.startsWith("panel:") }) {
        return tr("کد این گزینه در فایل‌های پنل نیست؛ برای جلوگیری از ارسال کد حدسی، ذخیره با این گزینه انجام نمی‌شود. گزینه‌ی دیگری انتخاب کن.")
    }
    val channel = norm(values["channel"])
    val country = norm(values["countryCode"])
    // dfsSwitch is stored inverted: "1" = DFS UI off.
    val dfsAllowed = !is5g || norm(values["dfsSwitch"]) != "1"
    val bandWidth = norm(values["bandWidth"])
    val channelOptions = wifiChannelOptions(is5g, country, dfsAllowed, bandWidth)
    val channelTouched = !(unchanged("channel") && unchanged("countryCode") &&
        unchanged("dfsSwitch") && unchanged("bandWidth"))
    return rangeProblem(
        "maxNum", "حداکثر تعداد دستگاه متصل", 1..wifiMaxNumCap(maxNumCap), true
    )
        ?: rangeProblem("connectNum", "آستانه‌ی اتصال", -99..0, false)
        ?: rangeProblem(
            "eliminateNum", "آستانه‌ی حذف دستگاه ضعیف", -99..0, false
        )
        ?: if (!(unchanged("connectNum") && unchanged("eliminateNum")) &&
            (normInt(values["connectNum"]) ?: 0) <
            (normInt(values["eliminateNum"]) ?: 0)
        ) tr("آستانه‌ی اتصال باید بزرگ‌تر یا مساوی آستانه‌ی حذف باشد.")
        else if (!unchanged("txPower") &&
            (!norm(values["txPower"]).matches(Regex("[0-9]{1,4}")) ||
                (normInt(values["txPower"]) ?: 0) !in 1..1000)
        ) tr("قدرت ارسال باید عددی بین ۱ تا ۱۰۰۰ باشد؛ همان قالب مقدار فعلی پنل را نگه دار.")
        // Country code is optional when the panel omits it, and a
        // loaded value outside the assumed shape is kept.
        else if (values["countryCode"].orEmpty().trim().isNotEmpty() &&
            !values["countryCode"].orEmpty().trim()
                .matches(Regex("[A-Za-z]{2}|[A-Za-z0-9_/-]{1,16}"))
        ) tr("کد کشور معتبر نیست؛ همان مقدار فعلی پنل را نگه دار.")
        // Channel must come from the selected country's list
        // (tmp_wlan_para.json), with DFS/FR filtering applied.
        else if (channelTouched &&
            channelOptions.none { it.first == channel }
        ) if (is5g && !dfsAllowed && wifiChannelOptions(
                true, country, dfsAllowed = true, bandWidth = bandWidth
            ).any { it.first == channel && it.second.contains("DFS") }
        ) tr("کانال انتخابی DFS است ولی DFS خاموش است؛ کانال را auto یا غیر DFS کن.")
        else tr("کانال انتخابی در لیست کانال‌های کشور انتخاب‌شده نیست؛ کانال را auto یا یکی از کانال‌های همان کشور کن.")
        else if (!unchanged("wifiWorkMode") &&
            (normInt(values["wifiWorkMode"]) == null ||
                normInt(values["wifiWorkMode"])!! !in 0..99)
        ) tr("حالت کاری وای‌فای باید کد عددی فریمور باشد؛ همان مقدار فعلی را نگه دار.")
        // Bandwidth must be one the panel offers for this mode /
        // channel / DFS state (160MHz only kept when already loaded,
        // since tmp_wlan_para.json does not offer it on this firmware).
        else if (bandWidth.isNotEmpty() &&
            !(unchanged("bandWidth") && unchanged("wifiWorkMode") &&
                unchanged("channel") && unchanged("dfsSwitch")) &&
            wifiBandWidthOptions(
                is5g, norm(values["wifiWorkMode"]), channel, dfsAllowed,
                currentBandWidth = if (unchanged("bandWidth")) bandWidth else ""
            ).none { it.first == bandWidth }
        ) tr("پهنای باند انتخابی با حالت وای‌فای/کانال/DFS سازگار نیست؛ گزینه‌ی مجاز را انتخاب کن.")
        else null
}

/** Most Wi-Fi writes first check cmd 417 and abort unless wifiStatus=="1". */
private suspend fun wifiInitError(client: ModemClient): String? {
    val result = withContext(Dispatchers.IO) { client.getCmd(417, tr("وضعیت وای‌فای")) }
    return if (result.json?.optString("wifiStatus") == "1") null
    else tr("وای‌فای آماده‌ی ذخیره نیست؛ چند ثانیه صبر کن و دوباره تلاش کن.")
}

@Composable
private fun WifiFieldRow(
    field: FField,
    values: MutableMap<String, String>,
    enabled: Boolean = true,
    onChanged: (String, String) -> Unit = { _, _ -> }
) {
    val value = values[field.key].orEmpty()
    var showPassword by remember(field.key) { mutableStateOf(false) }
    when (field.type) {
        FType.SWITCH -> {
            val on = (value == "1" || value == "true") != field.invert
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(fieldLabel(field), modifier = Modifier.weight(1f))
                Switch(checked = on, enabled = enabled, onCheckedChange = { checked ->
                    val newValue = if (checked != field.invert) "1" else "0"
                    values[field.key] = newValue
                    onChanged(field.key, newValue)
                })
            }
        }
        FType.CHOICE -> AppDropdown(
                label = fieldLabel(field),
                value = value,
                options = field.options,
                enabled = enabled,
                onChange = {
                    values[field.key] = it
                    onChanged(field.key, it)
                }
            )
        FType.READONLY -> KeyValueRow(fieldLabel(field), value.ifEmpty { "-" })
        else -> OutlinedTextField(
            value = value,
            onValueChange = {
                values[field.key] = it
                onChanged(field.key, it)
            },
            label = { Text(fieldLabel(field)) },
            singleLine = true,
            enabled = enabled,
            visualTransformation = if (field.type == FType.PASSWORD && !showPassword)
                PasswordVisualTransformation() else
                androidx.compose.ui.text.input.VisualTransformation.None,
            trailingIcon = if (field.type == FType.PASSWORD) {
                { PasswordEyeToggle(showPassword) { showPassword = !showPassword } }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** Default payload: postExtra + fields; passwords untrimmed, numericKeys as numbers. */
private fun wifiDefaultPayload(
    spec: FormSpec,
    values: Map<String, String>,
    numericKeys: Set<String>
): JSONObject {
    val payload = JSONObject()
    spec.postExtra?.let { extra ->
        val keys = extra.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            payload.put(k, extra.get(k))
        }
    }
    val omitKey = spec.omitWhenSwitchOff
    spec.fields.forEach { field ->
        if (field.type == FType.READONLY) return@forEach
        if (omitKey != null && sw01(values[omitKey]) == "0" && field.key != omitKey) {
            return@forEach
        }
        val raw = values[field.key].orEmpty()
        when {
            field.key in numericKeys && shouldNormalizeDigits(field.key) -> {
                val trimmed = Validators.normalizeDigits(raw).trim()
                val asLong = trimmed.toLongOrNull()
                val asDouble = trimmed.toDoubleOrNull()?.takeIf { it.isFinite() }
                when {
                    trimmed.isEmpty() -> Unit // omit blank numeric
                    asLong != null -> payload.put(field.key, asLong)
                    asDouble != null -> payload.put(field.key, asDouble)
                    else -> payload.put(field.key, trimmed)
                }
            }
            field.type == FType.PASSWORD -> payload.put(field.key, raw)
            field.type == FType.SWITCH -> payload.put(field.key, sw01(raw))
            field.type == FType.CHOICE &&
                field.options.map { it.first }.toSet() == setOf("0", "1") ->
                payload.put(field.key, sw01(raw))
            field.type == FType.NUMBER ->
                payload.put(field.key, Validators.normalizeDigits(raw).trim())
            // IPs/MACs/hosts/codes get digit-normalized, but
            // credentials/names/URLs keep their digits untouched.
            else -> payload.put(field.key, normForKey(field.key, raw))
        }
    }
    return payload
}

/**
 * True when saving ON would overwrite dependent fields the modem did
 * not send. Saving OFF (only the switch is posted) is never blocked.
 */
internal fun switchOnMissingFields(
    values: Map<String, String>,
    loaded: JSONObject?,
    switchKey: String?,
    requiredKeys: Set<String>
): Boolean {
    if (switchKey == null || requiredKeys.isEmpty()) return false
    if (sw01(values[switchKey]) != "1") return false
    return requiredKeys.any { key ->
        // Absent from the GET and still blank here: saving ON
        // would write an invented blank/default over the stored
        // value. A value the user actually entered is fine.
        (loaded == null || !ModemClient.present(loaded, key) ||
            !isScalarFieldValue(loaded.opt(key))) &&
            values[key].orEmpty().isBlank()
    }
}

/**
 * Local form card: save disabled until a successful load carrying the key
 * fields, strict success check, validator, conditional payload via
 * [buildPayload], numeric fields, reload delay (Wi-Fi 6s, Mesh-disable 60s)
 * and optional pre-save gate (cmd 417 / VPN-conflict checks). Passwords are
 * never trimmed. Fields are disabled while not loaded-ok or saving; a
 * meshDisabled/editDisabled flag in the GET (when the firmware sends one)
 * locks the form. A stale error is cleared on a successful reload.
 */
@Composable
private fun WifiFormCard(
    client: ModemClient,
    spec: FormSpec,
    numericKeys: Set<String> = emptySet(),
    validator: ((Map<String, String>) -> String?)? = null,
    successCheck: (CmdResult) -> Boolean = { wifiSuccessOne(it) },
    reloadDelayMs: Long = 0,
    reloadDelayFor: ((Map<String, String>) -> Long)? = null,
    confirmText: String? = null,
    preSave: (suspend (Map<String, String>) -> String?)? = null,
    buildPayload: ((Map<String, String>, JSONObject?) -> JSONObject)? = null,
    /**
     * Key fields that must be present in the GET; default: every
     * non-readonly field (text/password included). Forms the panel
     * legitimately omits fields for while off pass an explicit list.
     */
    requiredKeys: Set<String>? = null,
    /** Adjust loaded values (e.g. DDNS noip->no-ip, forced switch). */
    postLoad: ((MutableMap<String, String>, JSONObject?) -> Unit)? = null,
    /** Custom success message (e.g. Mesh rebooting); null = generic. */
    successMessage: ((CmdResult, Map<String, String>) -> String?)? = null,
    /** Skip the post-save reload (e.g. modem is rebooting). */
    skipReload: ((CmdResult, Map<String, String>) -> Boolean)? = null,
    /** Validator that also sees the loaded GET (caps, stored formats). */
    validatorWithLoaded: ((Map<String, String>, JSONObject?) -> String?)? = null,
    /**
     * Extra keys that must be present (non-null, scalar) when the
     * loaded GET says their section is enabled (Voice proxy/alternate/
     * PDP, IPSec tunnel fields, digit rules). Without this a partial
     * load would save defaults/"" over the stored conditional fields.
     */
    conditionalRequiredKeys: ((JSONObject) -> Set<String>)? = null,
    /**
     * Rebuild the rendered fields from current values + loaded GET
     * (Wi-Fi advanced: channel list per country/DFS, bandwidth per
     * mode, maxNum label with the panel cap). Load/required/payload
     * still use [FormSpec.fields] keys.
     */
    dynamicFields: ((Map<String, String>, JSONObject?) -> List<FField>)? = null,
    /** Panel side effects after a user edit (reset channel, force bw). */
    onValueChange: ((String, String, MutableMap<String, String>) -> Unit)? = null,
    /**
     * Dependent keys that must have been loaded before the switch may
     * be saved ON. When the modem omits them, turning OFF stays
     * allowed (only the switch is posted), but saving ON is blocked
     * instead of overwriting the stored fields with blanks/defaults.
     */
    onRequiredKeys: Set<String> = emptySet()
) {
    val scope = rememberCoroutineScope()
    val formKey = listOf(
        spec.cmd, spec.loadCmd, spec.getExtra?.toString(), spec.fields.map { it.key }
    )
    val values = remember(formKey) { mutableStateMapOf<String, String>() }
    var loadedJson by remember(formKey) { mutableStateOf<JSONObject?>(null) }
    var loaded by remember(formKey) { mutableStateOf(false) }
    var loadedOk by remember(formKey) { mutableStateOf(false) }
    var locked by remember(formKey) { mutableStateOf(false) }
    var status by remember(formKey) { mutableStateOf<String?>(null) }
    var statusError by remember(formKey) { mutableStateOf(false) }
    var busy by remember(formKey) { mutableStateOf(false) }
    var confirm by remember(formKey) { mutableStateOf(false) }
    var loadGeneration by remember(formKey) { mutableStateOf(0) }

    suspend fun load(keepStatus: Boolean = false) {
        val generation = ++loadGeneration
        busy = true
        try {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(spec.loadCmd ?: spec.cmd, spec.title, spec.getExtra)
        }
        if (generation != loadGeneration) return // stale load, drop it
        loadedJson = result.json
        val json = result.json
        val required = requiredKeys ?: spec.fields
            .filter { it.type != FType.READONLY }
            .map { it.key }.toSet()
        // Off-state (switch absent/"0", dependents omitted by the
        // firmware) is a normal empty form, not a failed read;
        // while ON every required field must be present.
        val offState = formOffState(spec, json)
        loadedOk = result.ok && json != null &&
            !ModemClient.hasErrorIndicators(json) &&
            // JSON null counts as absent, not as a loaded value, and
            // a non-scalar (object/array) field value is malformed:
            // optString() would turn it into JSON text a save writes back.
            (offState || required.all {
                ModemClient.present(json, it) &&
                    isScalarFieldValue(json.opt(it))
            }) &&
            spec.fields.all { field ->
                !ModemClient.present(json, field.key) ||
                    isScalarFieldValue(json.opt(field.key))
            } &&
            formSwitchFieldsOk(spec, json) &&
            (offState || conditionalRequiredKeys?.invoke(json)?.all {
                ModemClient.present(json, it) &&
                    isScalarFieldValue(json.opt(it))
            } ?: true)
        locked = json != null && (
            sw01(json.optString("meshDisabled")) == "1" ||
                json.optString("meshDisabled") == "true" ||
                sw01(json.optString("editDisabled")) == "1"
            ) && (json.has("meshDisabled") || json.has("editDisabled"))
        if (loadedOk && json != null) {
            spec.fields.forEach { field ->
                var v = json.optString(field.key)
                if (v == "null") v = ""
                if (v.isEmpty()) v = field.defaultValue
                // Normalize untouched switch/binary-choice values at load.
                if (field.type == FType.SWITCH ||
                    (field.type == FType.CHOICE &&
                        field.options.map { it.first }.toSet() == setOf("0", "1"))
                ) {
                    v = sw01(v)
                }
                values[field.key] = v
            }
            postLoad?.invoke(values, json)
            if (statusError) {
                status = null
                statusError = false
            }
        }
        loaded = true
        if (!loadedOk) {
            // A failed reload after a successful save keeps the
            // success message visible instead of replacing it.
            status = if (keepStatus && !status.isNullOrBlank()) {
                tr("%s خواندن دوباره ناموفق بود؛ مقادیر نمایش‌داده‌شده ممکن است قدیمی باشند.")
                    .format(status)
            } else {
                result.error
                    ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
            }
            statusError = !result.unsupported
        }
        } finally {
            if (generation == loadGeneration) busy = false
        }
    }

    LaunchedEffect(formKey) { load() }

    SectionCard(spec.title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (locked) {
            Text(
                tr("این بخش الان قفل است (MESH روشن یا ویرایش توسط فریمور بسته است)؛ ذخیره غیرفعال است."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        }
        (dynamicFields?.invoke(values.toMap(), loadedJson) ?: spec.fields)
            .forEach { field ->
                WifiFieldRow(
                    field, values,
                    enabled = loadedOk && !busy && !locked,
                    onChanged = { key, newValue ->
                        onValueChange?.invoke(key, newValue, values)
                    }
                )
            }
        if (spec.note != null) {
            Text(tr(spec.note), color = Muted, fontSize = 13.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    // Validate first; only ask for confirmation when valid.
                    val snapshot = values.toMap()
                    val problem = validator?.invoke(snapshot)
                        ?: validatorWithLoaded?.invoke(snapshot, loadedJson)
                        ?: if (switchOnMissingFields(
                                snapshot, loadedJson,
                                spec.omitWhenSwitchOff, onRequiredKeys
                            )
                        ) {
                            tr("بعضی فیلدهای این بخش از مودم خوانده نشد؛ روشن ذخیره‌کردنش ممکن است تنظیمات ذخیره‌شده را پاک کند. فقط خاموش‌کردن مجاز است؛ اول «خواندن دوباره» را بزن.")
                        } else {
                            null
                        }
                    if (problem != null) {
                        status = problem
                        statusError = true
                    } else {
                        confirm = true
                    }
                },
                enabled = !busy && loadedOk && !locked
            ) {
                Text(tr("ذخیره"))
            }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی %s؟").format(tr(spec.title)),
            text = confirmText ?: if (spec.disconnectRisk) {
                tr("هشدار: ذخیره‌ی این بخش ممکن است اینترنت یا وای‌فای را قطع و وصل کند. ادامه می‌دهی؟")
            } else {
                tr("این تنظیمات روی مودم اعمال می‌شود.")
            },
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                val snapshot = values.toMap()
                val problem = validator?.invoke(snapshot)
                    ?: validatorWithLoaded?.invoke(snapshot, loadedJson)
                    ?: if (switchOnMissingFields(
                            snapshot, loadedJson,
                            spec.omitWhenSwitchOff, onRequiredKeys
                        )
                    ) {
                        tr("بعضی فیلدهای این بخش از مودم خوانده نشد؛ روشن ذخیره‌کردنش ممکن است تنظیمات ذخیره‌شده را پاک کند. فقط خاموش‌کردن مجاز است؛ اول «خواندن دوباره» را بزن.")
                    } else {
                        null
                    }
                if (problem != null) {
                    status = problem
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val gateError = preSave?.invoke(snapshot)
                    if (gateError != null) {
                        busy = false
                        status = gateError
                        statusError = true
                        return@launch
                    }
                    val payload = buildPayload?.invoke(snapshot, loadedJson)
                        ?: wifiDefaultPayload(spec, snapshot, numericKeys)
                    // Preserve scalar fields the modem sent that this
                    // form does not model (real capture 2026-12-28:
                    // wifiPMF, mppe, callWaitSw, mqtt topics, ...),
                    // unless turning the feature off (panel posts
                    // only the switch then).
                    val omitKey = spec.omitWhenSwitchOff
                    val turningOff = omitKey != null &&
                        sw01(snapshot[omitKey]) != "1"
                    if (!turningOff) {
                        preservedUnknownFields(spec, loadedJson)
                            .forEach { (k, v) ->
                                if (!payload.has(k)) payload.put(k, v)
                            }
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(spec.cmd, spec.title, payload)
                    }
                    val ok = successCheck(result)
                    val wait = reloadDelayFor?.invoke(snapshot) ?: reloadDelayMs
                    if (ok && wait > 0) delay(wait)
                    status = if (ok) {
                        successMessage?.invoke(result, snapshot) ?: tr("ذخیره شد.")
                    } else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    // busy stays on until the reload finishes.
                    if (ok && skipReload?.invoke(result, snapshot) != true) {
                        load(keepStatus = true)
                    } else {
                        busy = false
                    }
                }
            }
        )
    }
}

/** Range validator helper: returns a Persian error or null. */
private fun wifiRangeError(
    values: Map<String, String>,
    key: String,
    label: String,
    range: IntRange,
    required: Boolean = true
): String? {
    val raw = Validators.normalizeDigits(values[key].orEmpty()).trim()
    if (raw.isEmpty()) return if (required) tr("%s لازم است.").format(tr(label)) else null
    val n = Validators.parseUnsignedInt(raw)
    return if (n == null || n !in range)
        tr("%s باید عددی بین %s تا %s باشد.").format(tr(label), range.first, range.last)
    else null
}

/**
 * Form whose field list depends on an indexed count read from the modem.
 * Save is disabled until a successful load carrying the counter, the extra
 * key fields and every loaded index's fields; a counter above 16 blocks
 * saving instead of being silently truncated. Deleting then re-adding an
 * index starts from defaults, never resurrecting the deleted values.
 */
@Composable
private fun DynamicIndexedCard(
    client: ModemClient,
    cmd: Int,
    title: String,
    note: String?,
    indexBase: Int,
    allowAddRemove: Boolean,
    maxCount: Int = 16,
    getExtra: JSONObject? = null,
    detectCount: (JSONObject?) -> Int,
    fieldsFor: (Int) -> List<FField>,
    postExtraFor: (Int, JSONObject?) -> JSONObject? = { _, _ -> null },
    numericKeysFor: (Int) -> Set<String> = { emptySet() },
    validatorFor: ((Map<String, String>, Int, JSONObject?) -> String?)? = null,
    successCheck: (CmdResult) -> Boolean = { wifiSuccessOne(it) },
    buildPayloadFor: ((Map<String, String>, Int, JSONObject?) -> JSONObject)? = null,
    /** Multi-WAN / multi-passthrough: count 0 means nothing to save. */
    requireNonEmptyCount: Boolean = false,
    /** Counter field that must be present and numeric (e.g. multiWanNum). */
    counterKey: String? = null,
    /** Extra key fields that must be present (VLAN: lanMark, supprtList). */
    requiredExtraKeys: Set<String> = emptySet(),
    confirmText: String? = null,
    /** Non-null blocks saving with this message (e.g. cmd 277 not loaded). */
    extraSaveBlock: String? = null
) {
    val scope = rememberCoroutineScope()
    // Stable identity (cmd/index), never the translated title:
    // a FA/EN switch must not reset the form or reload it.
    val cardKey = listOf(cmd, indexBase, getExtra?.toString(), counterKey)
    val values = remember(cardKey) { mutableStateMapOf<String, String>() }
    var loadedJson by remember(cardKey) { mutableStateOf<JSONObject?>(null) }
    var loaded by remember(cardKey) { mutableStateOf(false) }
    var loadedOk by remember(cardKey) { mutableStateOf(false) }
    var count by remember(cardKey) { mutableStateOf(0) }
    var status by remember(cardKey) { mutableStateOf<String?>(null) }
    var statusError by remember(cardKey) { mutableStateOf(false) }
    var busy by remember(cardKey) { mutableStateOf(false) }
    var confirm by remember(cardKey) { mutableStateOf(false) }
    var loadGeneration by remember(cardKey) { mutableStateOf(0) }

    fun initIndex(i: Int, fromLoaded: Boolean) {
        fieldsFor(i).forEach { field ->
            var v = if (fromLoaded) loadedJson?.optString(field.key).orEmpty()
            else ""
            if (v == "null") v = ""
            if (v.isEmpty()) v = field.defaultValue
            if (field.type == FType.SWITCH ||
                (field.type == FType.CHOICE &&
                    field.options.map { it.first }.toSet() == setOf("0", "1"))
            ) {
                v = sw01(v)
            }
            values[field.key] = v
        }
    }

    suspend fun load() {
        val generation = ++loadGeneration
        busy = true
        try {
        val result = withContext(Dispatchers.IO) { client.getCmd(cmd, title, getExtra) }
        if (generation != loadGeneration) return // stale load, drop it
        loadedJson = result.json
        val json = result.json
        val rawCount = if (json == null) -1 else detectCount(json)
        val counterOk = counterKey == null || (
            json != null && ModemClient.present(json, counterKey) &&
                normInt(json.optString(counterKey)) != null
            )
        val fieldsOk = json != null && rawCount in 0..16 &&
            (indexBase until indexBase + rawCount).all { i ->
                fieldsFor(i).all { field ->
                    // Present, non-null and scalar: an object/array
                    // value would load as JSON text and save back.
                    // Switches must also carry a known value: an
                    // unknown one blocks saving, never reads as off.
                    val scalarOk = if (field.type == FType.READONLY) {
                        !ModemClient.present(json, field.key) ||
                            isScalarFieldValue(json.opt(field.key))
                    } else {
                        ModemClient.present(json, field.key) &&
                            isScalarFieldValue(json.opt(field.key))
                    }
                    val switchOk = field.type != FType.SWITCH ||
                        !ModemClient.present(json, field.key) ||
                        isKnownSwitchValue(json.opt(field.key)) ||
                        // Empty-string switch = off on this firmware
                        // (cmd 290 unconfigured slots, 2026-12-28).
                        (json.opt(field.key) as? String)?.isBlank() == true
                    scalarOk && switchOk
                }
            }
        // Empty list (count 0, no indexed fields) is a normal state:
        // firmware may omit the extra keys entirely (VLAN lanMark/
        // supprtList on a modem with no VLAN, 2026-12-27). Present
        // values must still be scalar; a non-empty list needs them all.
        val emptyState = json != null && rawCount == 0 &&
            requiredExtraKeys.all {
                !ModemClient.present(json, it) ||
                    isScalarFieldValue(json.opt(it))
            }
        loadedOk = result.ok && json != null &&
            !ModemClient.hasErrorIndicators(json) && counterOk &&
            (emptyState || requiredExtraKeys.all {
                ModemClient.present(json, it) &&
                    isScalarFieldValue(json.opt(it))
            }) &&
            fieldsOk &&
            !(requireNonEmptyCount && rawCount == 0)
        if (loadedOk) {
            count = rawCount
            values.clear()
            for (i in indexBase until indexBase + count) initIndex(i, true)
            if (statusError) {
                status = null
                statusError = false
            }
        }
        loaded = true
        if (!loadedOk) {
            status = when {
                rawCount > 16 ->
                    tr("مودم تعداد بیشتر از ۱۶ گزارش کرد؛ برای جلوگیری از حذف خاموش موارد اضافه، ذخیره غیرفعال است.")
                requireNonEmptyCount && rawCount == 0 ->
                    tr("مودم هیچ موردی گزارش نکرد؛ ذخیره غیرفعال است.")
                else -> result.error
                    ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
            }
            statusError = !result.unsupported
        }
        } finally {
            if (generation == loadGeneration) busy = false
        }
    }

    LaunchedEffect(cardKey) { load() }

    if (!loaded) {
        SectionCard(title) { Text(tr("در حال خواندن از مودم…"), color = Muted) }
        return
    }
    if (allowAddRemove) {
        SectionCard(tr(title) + tr(" — تعداد")) {
            StatusLine(status, statusError)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    tr("تعداد فعلی: %s").format(count.toString()),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = {
                        if (count > 0) {
                            // Forget the removed index completely.
                            fieldsFor(indexBase + count - 1)
                                .forEach { values.remove(it.key) }
                            count--
                        }
                    },
                    enabled = count > 0 && loadedOk && !busy
                ) { Text(tr("کم کردن")) }
                OutlinedButton(
                    onClick = {
                        if (count < maxCount) {
                            initIndex(indexBase + count, fromLoaded = false)
                            count++
                        }
                    },
                    enabled = count < maxCount && loadedOk && !busy
                ) { Text(tr("افزودن")) }
            }
            Text(
                tr("بعد از تغییر تعداد، فرم پایین را ذخیره کن تا روی مودم اعمال شود."),
                color = Muted, fontSize = 13.sp
            )
        }
    }
    SectionCard(title) {
        if (!allowAddRemove) StatusLine(status, statusError)
        if (extraSaveBlock != null) {
            Text(extraSaveBlock, color = Color(0xFFFCA5A5), fontSize = 13.sp)
        }
        (indexBase until indexBase + count).forEach { i ->
            val fields = fieldsFor(i)
            if (fields.any { !values.containsKey(it.key) }) {
                initIndex(i, fromLoaded = false)
            }
            fields.forEach { field ->
                WifiFieldRow(field, values, enabled = loadedOk && !busy)
            }
        }
        if (note != null) {
            Text(tr(note), color = Muted, fontSize = 13.sp)
        }
        if (count == 0 && loadedOk) {
            // Empty list is a normal state (e.g. no extra LAN yet),
            // not an error: neutral note, Add stays available.
            Text(
                tr("موردی ثبت نشده است؛ با دکمه‌ی افزودن می‌توانی اضافه کنی."),
                color = Muted, fontSize = 13.sp
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    // Validate first; only ask for confirmation when valid.
                    val problem = extraSaveBlock
                        ?: if (requireNonEmptyCount && count == 0) {
                            tr("مودم هیچ موردی گزارش نکرد؛ ذخیره غیرفعال است.")
                        } else {
                            validatorFor?.invoke(values.toMap(), count, loadedJson)
                        }
                    if (problem != null) {
                        status = problem
                        statusError = true
                    } else {
                        confirm = true
                    }
                },
                enabled = !busy && loadedOk && extraSaveBlock == null &&
                    !(requireNonEmptyCount && count == 0)
            ) {
                Text(tr("ذخیره"))
            }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی %s؟").format(tr(title)),
            text = confirmText ?: tr("این تنظیمات روی مودم اعمال می‌شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                if (extraSaveBlock != null) {
                    status = extraSaveBlock
                    statusError = true
                    return@ConfirmDialog
                }
                if (requireNonEmptyCount && count == 0) {
                    status = tr("مودم هیچ موردی گزارش نکرد؛ ذخیره غیرفعال است.")
                    statusError = true
                    return@ConfirmDialog
                }
                val snapshot = values.toMap()
                val problem = validatorFor?.invoke(snapshot, count, loadedJson)
                if (problem != null) {
                    status = problem
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val fields = (indexBase until indexBase + count)
                        .flatMap { fieldsFor(it) }
                    val spec = FormSpec(
                        title = title, cmd = cmd, fields = fields,
                        postExtra = postExtraFor(count, loadedJson)
                    )
                    val payload = buildPayloadFor?.invoke(snapshot, count, loadedJson)
                        ?: wifiDefaultPayload(spec, snapshot, numericKeysFor(count))
                    // Preserve captured fields the form does not model
                    // (e.g. multi-APN CLAT), except indexed keys beyond
                    // the current count (removed entries stay removed).
                    val preserved = preservedUnknownFields(
                        fields.map { it.key }.toSet(), loadedJson
                    )
                    preserved.forEach { (k, v) ->
                        val suffix = k.takeLastWhile { it.isDigit() }
                        val idx = suffix.toIntOrNull()
                        if (!payload.has(k) &&
                            (idx == null || idx < indexBase + count)
                        ) {
                            payload.put(k, v)
                        }
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(cmd, title, payload)
                    }
                    val ok = successCheck(result)
                    status = if (ok) tr("ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    // busy stays on until the reload finishes.
                    if (ok) load() else busy = false
                }
            }
        )
    }
}

/**
 * Rule-list card: whole `datas` list posted with success:true.
 * Add opens a draft dialog — cancelling adds nothing. Save is disabled
 * until a successful load; a failed save never runs applyFilter.
 * [checkboxKey] is "enableRule" normally, "valid" for static routes.
 */
@Composable
private fun WifiRulesCard(
    client: ModemClient,
    cmd: Int,
    title: String,
    fields: List<RuleField>,
    summary: (JSONObject) -> String,
    note: String? = null,
    newRuleExtra: JSONObject = JSONObject(),
    checkboxKey: String = "enableRule",
    applyAfter: Boolean = true,
    validateRule: ((JSONObject) -> String?)? = null,
    transformRule: ((JSONObject) -> JSONObject)? = null,
    confirmText: String? = null,
    validateAll: ((List<JSONObject>) -> String?)? = null
) {
    val scope = rememberCoroutineScope()
    val rules = remember(cmd, checkboxKey) { mutableStateListOf<JSONObject>() }
    var loaded by remember(cmd, checkboxKey) { mutableStateOf(false) }
    var loadedOk by remember(cmd, checkboxKey) { mutableStateOf(false) }
    var status by remember(cmd, checkboxKey) { mutableStateOf<String?>(null) }
    var statusError by remember(cmd, checkboxKey) { mutableStateOf(false) }
    var busy by remember(cmd, checkboxKey) { mutableStateOf(false) }
    var confirmSave by remember(cmd, checkboxKey) { mutableStateOf(false) }
    var editingIndex by remember(cmd, checkboxKey) { mutableStateOf<Int?>(null) }
    var adding by remember(cmd, checkboxKey) { mutableStateOf(false) }

    suspend fun load() {
        busy = true
        val result = withContext(Dispatchers.IO) {
            client.getCmd(cmd, title, JSONObject().put("getfun", true))
        }
        // Missing/null datas = empty list; malformed datas blocks saving.
        val datasArray = ModemClient.datasList(result.json)
        val hasNonObject = result.ok && datasArray == null
        loadedOk = result.ok && result.json != null &&
            !ModemClient.hasErrorIndicators(result.json) &&
            rulesCheckboxOk(datasArray, checkboxKey)
        if (loadedOk) {
            if (statusError) {
                status = null
                statusError = false
            }
            rules.clear()
            val datas = datasArray
            if (datas != null) {
                for (i in 0 until datas.length()) {
                    datas.optJSONObject(i)?.let { rules.add(it) }
                }
            }
        }
        busy = false
        loaded = true
        if (!loadedOk) {
            status = if (hasNonObject) {
                tr("فهرست قانون‌ها مورد نامعتبر دارد؛ ذخیره غیرفعال است")
            } else {
                result.error ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
            }
            statusError = !result.unsupported
        }
    }

    LaunchedEffect(cmd, checkboxKey) { load() }

    SectionCard(title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (rules.isEmpty()) Text(tr("قانونی ثبت نشده است."), color = Muted)
        rules.forEachIndexed { index, rule ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Checkbox(
                    checked = checkboxValueOrDefault(rule.opt(checkboxKey)),
                    onCheckedChange = { checked ->
                        rules[index] = JSONObject(rule.toString())
                            .put(checkboxKey, checked)
                    },
                    enabled = loadedOk && !busy
                )
                Text(summary(rule), modifier = Modifier.weight(1f), fontSize = 14.sp)
                TextButton(
                    onClick = { editingIndex = index },
                    enabled = loadedOk && !busy
                ) { Text(tr("ویرایش")) }
                TextButton(
                    onClick = { rules.removeAt(index) },
                    enabled = loadedOk && !busy
                ) { Text(tr("حذف"), color = Color(0xFFFCA5A5)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { adding = true },
                enabled = !busy && loadedOk
            ) { Text(tr("افزودن قانون")) }
            Button(
                onClick = { confirmSave = true },
                enabled = !busy && loadedOk
            ) { Text(tr("اعمال قانون‌ها")) }
            OutlinedButton(
                onClick = { scope.launch { load() } },
                enabled = !busy
            ) { Text(tr("خواندن دوباره")) }
        }
        if (note != null) Text(tr(note), color = Muted, fontSize = 13.sp)
    }

    val draft: JSONObject? = remember(adding, editingIndex) {
        when {
            adding -> JSONObject(newRuleExtra.toString()).apply {
                fields.forEach { put(it.key, it.defaultValue) }
                put(checkboxKey, true)
            }
            editingIndex != null && editingIndex!! in rules.indices ->
                rules[editingIndex!!]
            else -> null
        }
    }
    if (draft != null) {
        WifiRuleEditDialog(
            title = title,
            fields = fields,
            rule = draft,
            validateRule = validateRule,
            onDismiss = {
                // Cancel discards the draft; no empty rule is left behind.
                adding = false
                editingIndex = null
            },
            onSave = { edited ->
                if (adding) rules.add(edited)
                else editingIndex?.let { rules[it] = edited }
                adding = false
                editingIndex = null
            }
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال قانون‌های %s؟").format(tr(title)),
            text = confirmText
                ?: tr("قانون‌ها روی مودم ذخیره و فیلتر دوباره اعمال می‌شود."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                val allProblem = validateAll?.invoke(rules.toList())
                    ?: rules.firstNotNullOfOrNull { validateRule?.invoke(it) }
                if (allProblem != null) {
                    status = allProblem
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val datas = JSONArray()
                    rules.forEach { rule ->
                        val copy = JSONObject(rule.toString())
                        datas.put(transformRule?.invoke(copy) ?: copy)
                    }
                    val save = withContext(Dispatchers.IO) {
                        client.postCmd(
                            cmd, title,
                            JSONObject().put("success", true).put("datas", datas)
                        )
                    }
                    var ok = wifiSuccessOne(save)
                    var error = save.error
                    if (ok && applyAfter) {
                        val apply = withContext(Dispatchers.IO) {
                            client.postCmd(20, tr("اعمال فیلتر"), JSONObject())
                        }
                        ok = wifiSuccessOne(apply)
                        if (!ok) error = apply.error
                    }
                    busy = false
                    status = if (ok) tr("قانون‌ها اعمال شد.")
                    else error ?: tr("اعمال ناموفق بود")
                    statusError = !ok
                    if (ok) load()
                }
            }
        )
    }
}

@Composable
private fun WifiRuleEditDialog(
    title: String,
    fields: List<RuleField>,
    rule: JSONObject,
    validateRule: ((JSONObject) -> String?)?,
    onDismiss: () -> Unit,
    onSave: (JSONObject) -> Unit
) {
    val values = remember(rule) {
        mutableStateListOf<String>().apply {
            fields.forEach { add(rule.optString(it.key, it.defaultValue)) }
        }
    }
    var error by remember(rule) { mutableStateOf<String?>(null) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusLine(error, true)
                fields.forEachIndexed { index, field ->
                    if (field.options.isNotEmpty()) {
                        AppDropdown(
                            label = field.label,
                            value = values[index],
                            options = field.options,
                            onChange = { values[index] = it }
                        )
                    } else {
                        OutlinedTextField(
                            value = values[index],
                            onValueChange = { values[index] = it },
                            label = { Text(tr(field.label)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val edited = JSONObject(rule.toString())
                fields.forEachIndexed { index, field ->
                    edited.put(field.key, normForKey(field.key, values[index]))
                }
                val problem = validateRule?.invoke(edited)
                if (problem != null) error = problem else onSave(edited)
            }) { Text(tr("ثبت در لیست")) }
        },
        dismissButton = {
            DialogCancelButton(onDismiss)
        }
    )
}

// ------------------------------------------------------------------ Wi-Fi

/** Auxiliary SSID (subcmd 1..3 on cmd 2/211); SSID travels Base64 like the main one. */
@Composable
internal fun AuxSsidCard(client: ModemClient, cmd: Int, subcmd: Int, title: String) {
    val scope = rememberCoroutineScope()
    val cardKey = listOf("auxSsid", cmd, subcmd)
    var loaded by remember(cardKey) { mutableStateOf(false) }
    var loadedOk by remember(cardKey) { mutableStateOf(false) }
    var mainOpen by remember(cardKey) { mutableStateOf(false) }
    var meshLocked by remember(cardKey) { mutableStateOf(false) }
    var ssidList by remember(cardKey) { mutableStateOf<List<String>>(emptyList()) }
    var wifiOpen by remember(cardKey) { mutableStateOf(false) }
    var broadcast by remember(cardKey) { mutableStateOf(true) }
    var ssid by remember(cardKey) { mutableStateOf("") }
    var loadedSsid by remember(cardKey) { mutableStateOf("") }
    var key by remember(cardKey) { mutableStateOf("") }
    var loadedKey by remember(cardKey) { mutableStateOf("") }
    var auth by remember(cardKey) { mutableStateOf("5") }
    var loadedAuth by remember(cardKey) { mutableStateOf("5") }
    var cipher by remember(cardKey) { mutableStateOf("") }
    var loadedCipher by remember(cardKey) { mutableStateOf("") }
    var loadedBroadcast by remember(cardKey) { mutableStateOf(true) }
    var status by remember(cardKey) { mutableStateOf<String?>(null) }
    var statusError by remember(cardKey) { mutableStateOf(false) }
    var busy by remember(cardKey) { mutableStateOf(false) }
    var confirm by remember(cardKey) { mutableStateOf(false) }

    suspend fun load() {
        busy = true
        // Panel first reads the main SSID: aux is forced off while main is off.
        val main = withContext(Dispatchers.IO) {
            client.getCmd(cmd, title, JSONObject().put("subcmd", 0))
        }
        mainOpen = main.json?.optString("wifiOpen") == "1"
        val result = withContext(Dispatchers.IO) {
            client.getCmd(
                cmd, title,
                JSONObject().put("subcmd", subcmd).put("methods", "GET").put("wifi_advance", 1)
            )
        }
        val json = result.json
        meshLocked = listOf(main.json, json).any {
            it != null && ModemClient.present(it, "meshDisabled") &&
                sw01(it.optString("meshDisabled")) == "1"
        }
        // Present-and-non-null: a JSON null must not load as the
        // string "null" (SSID/key) and be saved back.
        loadedOk = result.ok && json != null && main.ok && main.json != null &&
            !ModemClient.hasErrorIndicators(json) &&
            !ModemClient.hasErrorIndicators(main.json) &&
            ModemClient.present(main.json, "wifiOpen") &&
            listOf("wifiOpen", "broadcast", "ssid", "key", "authenticationType")
                .all { ModemClient.present(json, it) }
        if (loadedOk && json != null) {
            wifiOpen = json.optString("wifiOpen") == "1"
            broadcast = json.optString("broadcast") != "0"
            loadedBroadcast = broadcast
            ssid = b64Decode(json.optString("ssid"))
            loadedSsid = ssid
            key = json.optString("key")
            loadedKey = key
            auth = json.optString("authenticationType")
            loadedAuth = auth
            cipher = json.optString("cipherSuite")
            loadedCipher = cipher
            if (statusError) {
                status = null
                statusError = false
            }
            ssidList = parseSsidList(json.opt("ssidList"))
        }
        busy = false
        loaded = true
        if (!loadedOk) {
            status = result.error ?: main.error
                ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
            statusError = when {
                result.error != null -> !result.unsupported
                main.error != null -> !main.unsupported
                else -> true
            }
        }
    }

    LaunchedEffect(cardKey) { load() }

    SectionCard(title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr("این شبکه روشن باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = wifiOpen, onCheckedChange = { wifiOpen = it },
                enabled = loadedOk && !busy && !meshLocked
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr("نام شبکه دیده شود (Broadcast)"), modifier = Modifier.weight(1f))
            Switch(
                checked = broadcast, onCheckedChange = { broadcast = it },
                enabled = loadedOk && !busy && !meshLocked
            )
        }
        OutlinedTextField(
            value = ssid, onValueChange = { ssid = it },
            label = { Text(tr("نام شبکه (SSID)")) }, singleLine = true,
            enabled = loadedOk && !busy && !meshLocked,
            modifier = Modifier.fillMaxWidth()
        )
        AppDropdown(
            label = "نوع امنیت",
            value = auth,
            options = authOptions,
            enabled = loadedOk && !busy && !meshLocked,
            onChange = { auth = it }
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
                enabled = loadedOk && !busy && !meshLocked,
                onChange = { cipher = it }
            )
        }
        if (auth != "0") {
            EyePasswordField(
                value = key, onValueChange = { key = it },
                label = tr("رمز وای‌فای (۸ تا ۶۳ حرف)"),
                enabled = loadedOk && !busy && !meshLocked
            )
        }
        Text(
            tr("شبکه‌ی دوم فقط وقتی کار می‌کند که رادیوی اصلی همان باند روشن باشد؛ ") + tr("ممکن است فریمور تو این SSID اضافه را فعال نکرده باشد."),
            color = Muted, fontSize = 13.sp
        )
        if (!mainOpen) {
            Text(
                tr("رادیوی اصلی این باند خاموش است؛ شبکه‌ی دوم تا روشن شدن آن کار نمی‌کند."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { confirm = true },
                // Turning off stays possible even if the main radio is off
                // or the stored key/SSID is invalid.
                enabled = !busy && loadedOk && !meshLocked &&
                    (mainOpen || !wifiOpen)
            ) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی %s؟").format(tr(title)),
            text = when {
                wifiOpen && auth == "0" ->
                    tr("هشدار: این شبکه بدون رمز می‌شود و هر کسی نزدیک مودم می‌تواند به آن وصل شود. دستگاه‌های متصل هم ممکن است قطع شوند.")
                wifiOpen && auth == "6" ->
                    tr("هشدار: رمزنگاری WEP بسیار ضعیف و به‌راحتی قابل شکستن است. دستگاه‌های متصل هم ممکن است قطع شوند.")
                else -> tr("دستگاه‌های متصل به این شبکه ممکن است قطع شوند.")
            },
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                // SSID is never trimmed (spaces are part of the name) and
                // is capped at 32 UTF-8 bytes. Turning off is always
                // allowed, even with an invalid stored SSID/key.
                val problem = when {
                    !wifiOpen -> null
                    !Validators.isValidSsid(ssid) ->
                        tr("نام شبکه لازم است، نباید ; داشته باشد و حداکثر ۳۲ بایت باشد.")
                    ssid != loadedSsid && ssidList.contains(ssid) ->
                        tr("این نام شبکه قبلاً استفاده شده است.")
                    authOptions.none { it.first == auth } ->
                        tr("نوع امنیت انتخاب‌شده معتبر نیست.")
                    auth != "0" && (key.length !in 8..63 || key.contains(";")) ->
                        tr("رمز وای‌فای باید ۸ تا ۶۳ حرف و بدون ; باشد.")
                    else -> null
                }
                if (problem != null) {
                    status = problem
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val gateError = wifiInitError(client)
                    if (gateError != null) {
                        busy = false
                        status = gateError
                        statusError = true
                        return@launch
                    }
                    // Turning off must not persist half-edited fields:
                    // validation is skipped while off, so send the loaded
                    // values back unchanged instead of the edited ones.
                    val payload = JSONObject()
                        .put("subcmd", subcmd)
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
                            if (wifiOpen) auth else loadedAuth
                        )
                    if (loadedCipher.isNotEmpty()) {
                        payload.put(
                            "cipherSuite",
                            if (wifiOpen) cipher else loadedCipher
                        )
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(cmd, title, payload)
                    }
                    val ok = wifiMessageZero(result)
                    if (ok) delay(6000)
                    status = if (ok) tr("ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    // busy stays held through the delay and the reload
                    // (load() clears it when done).
                    if (ok) load() else busy = false
                }
            }
        )
    }
}

/**
 * Exact WlanPara.countryCode list from tmp_wlan_para.json
 * captured from the user's modem 2026-12-27 (114 entries,
 * IRAN -> "IR"). Unknown current value stays via fallback.
 */
internal fun wifiCountryOptions(): List<Pair<String, String>> = listOf(
        "NONE" to "NONE", "CN" to "CHINA", "AL" to "ALBANIA", "AR" to "ARGENTINA",
        "AM" to "ARMENIAN", "AT" to "AUSTRIA", "AZ" to "AZERBAIJAN", "BD" to "BANGLADESH",
        "BH" to "BAHRAIN", "BY" to "BELARUS", "BE" to "BELGIUM", "BA" to "BOSNIA AND HERZEGOVINA",
        "BR" to "BRAZIL", "BN" to "BRUNEI DARUSSALAM", "BG" to "BULGARIA", "CL" to "CHILE",
        "CR" to "COSTA RICA", "HR" to "CROATIA", "CY" to "CYPRUS", "CZ" to "CZECH REPUBLIC",
        "DK" to "DENMARK", "EC" to "ECUADOR", "EG" to "EGYPT", "SV" to "EL SALVADOR",
        "EE" to "ESTONIA", "FI" to "FINLAND", "FR" to "FRANCE", "F2" to "FRENCH RESERVES",
        "GE" to "GEORGIA", "DE" to "GERMANY", "GR" to "HELLAS", "HN" to "HONDURAS",
        "HK" to "HONG KONG", "HU" to "HUNGARY", "IS" to "ICELAND", "IN" to "INDIA",
        "ID" to "INDONESIA", "IR" to "IRAN", "IE" to "IRELAND", "IL" to "ISRAEL",
        "IT" to "ITALY", "JM" to "JAMAICA", "JO" to "JORDAN", "KZ" to "KAZAKHSTAN",
        "KE" to "KENYA", "KP" to "NORTH KOREA", "KR" to "SOUTH KOREA ROK", "K3" to "SOUTH KOREA ROC3",
        "KW" to "KUWAIT", "LV" to "LATVIAN", "LB" to "LEBANON", "LI" to "LIECHTENSTEIN",
        "LT" to "LITHUANIA", "LU" to "LUXEMBOURG", "MO" to "MACAO", "MK" to "MACEDONIA",
        "MY" to "MALAYSIA", "MT" to "MALTA", "MC" to "MONACO", "MA" to "MOROCCO",
        "NL" to "NETHERLANDS", "AN" to "NETHERLANDS ANTILLES", "NO" to "NORWAY", "OM" to "SULTANATE",
        "PK" to "PAKISTAN", "PE" to "PERU", "PH" to "PHILIPPINES", "PL" to "POLAND",
        "PT" to "PORTUGAL", "QA" to "QATAR", "RO" to "ROMANIA", "RU" to "RUSSIA",
        "SA" to "SAUDI ARABIA", "CS" to "THE REPUBLIC OF MONTENEGRO", "SG" to "SINGAPORE", "SK" to "SLOVAKIA",
        "SI" to "SLOVENIA", "ZA" to "SOUTH AFRICA", "ES" to "SPAIN", "LK" to "SRI LANKA",
        "SE" to "SWEDEN", "CH" to "SWITZERLAND", "SY" to "SYRIA", "TH" to "THAILAND",
        "TT" to "TRINIDAD AND TOBAGO", "TN" to "TUNISIA", "TR" to "TURKEY", "UA" to "UKRAINE",
        "AE" to "THE UNITED ARAB EMIRATES", "A2" to "THE UNITED ARAB EMIRATES SPE", "GB" to "UNITED KINGDOM", "UY" to "URUGUAY",
        "VN" to "VIETNAM", "YE" to "YEMEN", "ZW" to "ZIMBABWE", "JP" to "JAPAN",
        "K2" to "SOUTH KOREA ROC2", "BZ" to "BELIZE", "BO" to "BOLIVIA", "NZ" to "NEW ZEALAND",
        "VE" to "VENEZUELA, BOLIVIA", "CA" to "CANADA", "CO" to "COLUMBIA", "DO" to "DOMINICA",
        "GT" to "GUATEMALA", "MX" to "MEXICO", "PA" to "PANAMA", "PR" to "PUERTO RICO",
        "TW" to "TAIWAN", "US" to "U.S.A", "UZ" to "UZBEKISTAN", "DZ" to "ALGERIA",
        "NG" to "NIGERIA", "AU" to "AUSTRALIA",
    )

/**
 * Wi-Fi Mode dropdown: exact tmp_wlan_para.json wifiWorkMode
 * tables captured 2026-12-27 (2.4G 11g/n/ax=16, 11b/g/n=6;
 * 5G 11n/ac/ax=17 plus panel-JS-pushed 14, 11a/n/ac=13).
 * No 11b/g/n/ax or 11ax option exists in the panel table.
 */
internal fun wifiWorkModeOptions(is5g: Boolean): List<Pair<String, String>> =
    if (is5g) listOf(
        "7" to "11a only", "8" to "11n only", "9" to "11ac only",
        "10" to "11a/n", "11" to "11n/ac", "12" to "11a/ac",
        "13" to "11a/n/ac", "17" to "11n/ac/ax",
        // Panel JS pushes this duplicate label with value 14.
        "14" to "11n/ac/ax"
    ) else listOf(
        "0" to "11b only", "1" to "11g only", "2" to "11n only",
        "3" to "11b/g", "4" to "11g/n", "5" to "11b/n",
        "6" to "11b/g/n", "16" to "11g/n/ax"
    )

/**
 * Exact channel lists from tmp_wlan_para.json captured from the
 * user's modem (2026-12-27): value to panel name; DFS channels
 * carry "(DFS)" in the name, which is how the panel JS decides
 * what to hide when DFS is off (name check, not number range —
 * e.g. the NCC list shows 56/60/64 without a DFS tag).
 */
private val wifiChannelLists: Map<String, List<Pair<String, String>>> = mapOf(
    "channel_2g_default" to listOf("auto" to "Auto", "1" to "1", "2" to "2", "3" to "3", "4" to "4", "5" to "5", "6" to "6", "7" to "7", "8" to "8", "9" to "9", "10" to "10", "11" to "11", "12" to "12", "13" to "13"),
    "channel_2g_FCC_IC" to listOf("auto" to "Auto", "1" to "1", "2" to "2", "3" to "3", "4" to "4", "5" to "5", "6" to "6", "7" to "7", "8" to "8", "9" to "9", "10" to "10", "11" to "11"),
    "channel_5g_default" to listOf("auto" to "Auto", "36" to "36", "40" to "40", "44" to "44", "48" to "48", "52" to "52(DFS)", "56" to "56(DFS)", "60" to "60(DFS)", "64" to "64(DFS)", "149" to "149", "153" to "153", "157" to "157", "161" to "161", "165" to "165"),
    "channel_5g_fcc_global_world-wide" to listOf("auto" to "Auto", "36" to "36", "40" to "40", "44" to "44", "48" to "48", "52" to "52(DFS)", "56" to "56(DFS)", "60" to "60(DFS)", "64" to "64(DFS)", "100" to "100(DFS)", "104" to "104(DFS)", "108" to "108(DFS)", "112" to "112(DFS)", "116" to "116(DFS)", "136" to "136(DFS)", "140" to "140(DFS)", "149" to "149", "153" to "153", "157" to "157", "161" to "161", "165" to "165"),
    "channel_5g_etsi_mkk_isreal" to listOf("auto" to "Auto", "36" to "36", "40" to "40", "44" to "44", "48" to "48", "52" to "52(DFS)", "56" to "56(DFS)", "60" to "60(DFS)", "64" to "64(DFS)", "100" to "100(DFS)", "104" to "104(DFS)", "108" to "108(DFS)", "112" to "112(DFS)", "116" to "116(DFS)", "120" to "120(DFS)", "124" to "124(DFS)", "128" to "128(DFS)", "132" to "132(DFS)", "136" to "136(DFS)", "140" to "140(DFS)"),
    "channel_5g_ic" to listOf("auto" to "Auto", "36" to "36", "40" to "40", "44" to "44", "48" to "48", "52" to "52(DFS)", "56" to "56(DFS)", "60" to "60(DFS)", "64" to "64(DFS)", "149" to "149", "153" to "153", "157" to "157", "161" to "161"),
    "channel_5g_ncc" to listOf("auto" to "Auto", "56" to "56", "60" to "60", "64" to "64", "100" to "100(DFS)", "104" to "104(DFS)", "108" to "108(DFS)", "112" to "112(DFS)", "116" to "116(DFS)", "136" to "136(DFS)", "140" to "140(DFS)", "149" to "149", "153" to "153", "157" to "157", "161" to "161", "165" to "165"),
    "channel_5g_ng" to listOf("auto" to "Auto", "149" to "149", "153" to "153", "157" to "157", "161" to "161", "165" to "165"),
    "channel_5g_russian" to listOf("auto" to "Auto", "36" to "36", "40" to "40", "44" to "44", "48" to "48", "52" to "52(DFS)", "56" to "56(DFS)", "60" to "60(DFS)", "64" to "64(DFS)", "132" to "132(DFS)", "136" to "136(DFS)", "140" to "140(DFS)", "149" to "149", "153" to "153", "157" to "157", "161" to "161", "165" to "165"),
    "channel_5g_sa0476" to listOf("auto" to "Auto", "36" to "36", "40" to "40", "44" to "44", "48" to "48", "52" to "52(DFS)", "56" to "56(DFS)", "60" to "60(DFS)", "64" to "64(DFS)"),
    "channel_5g_Malaysia" to listOf("auto" to "Auto", "36" to "36", "40" to "40", "44" to "44", "48" to "48", "52" to "52(DFS)", "56" to "56(DFS)", "60" to "60(DFS)", "64" to "64(DFS)", "100" to "100(DFS)", "104" to "104(DFS)", "108" to "108(DFS)", "112" to "112(DFS)", "116" to "116(DFS)", "120" to "120(DFS)", "124" to "124(DFS)", "128" to "128(DFS)", "149" to "149", "153" to "153", "157" to "157", "161" to "161"),
    "channel_5g_PHILIPPINES" to listOf("auto" to "Auto", "36" to "36", "40" to "40", "44" to "44", "48" to "48", "52" to "52(DFS)", "56" to "56(DFS)", "60" to "60(DFS)", "64" to "64(DFS)", "100" to "100(DFS)", "104" to "104(DFS)", "108" to "108(DFS)", "112" to "112(DFS)", "116" to "116(DFS)", "120" to "120(DFS)", "124" to "124(DFS)", "128" to "128(DFS)", "132" to "132(DFS)", "136" to "136(DFS)", "140" to "140(DFS)", "144" to "144(DFS)", "149" to "149", "153" to "153", "157" to "157", "161" to "161", "165" to "165"),
)

/** Country code -> (channel_2g list, channel_5g list), tmp_wlan_para.json. */
private val wifiCountryChannels: Map<String, Pair<String, String>> = mapOf(
    "NONE" to ("channel_2g_default" to "channel_5g_default"), "CN" to ("channel_2g_default" to "channel_5g_default"), "AL" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "AR" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "AM" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "AT" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "AZ" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "BD" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "BH" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "BY" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "BE" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "BA" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "BR" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "BN" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "BG" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "CL" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "CR" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "HR" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "CY" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "CZ" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "DK" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "EC" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "EG" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "SV" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "EE" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "FI" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "FR" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "F2" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "GE" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "DE" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "GR" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "HN" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "HK" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "HU" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "IS" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "IN" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "ID" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "IR" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "IE" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "IL" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "IT" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "JM" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "JO" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "KZ" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "KE" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "KP" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "KR" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "K3" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "KW" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "LV" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "LB" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "LI" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "LT" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "LU" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "MO" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "MK" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "MY" to ("channel_2g_FCC_IC" to "channel_5g_Malaysia"),
    "MT" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "MC" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "MA" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "NL" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "AN" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "NO" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "OM" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "PK" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "PE" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "PH" to ("channel_2g_default" to "channel_5g_PHILIPPINES"), "PL" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "PT" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "QA" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "RO" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "RU" to ("channel_2g_default" to "channel_5g_russian"),
    "SA" to ("channel_2g_default" to "channel_5g_default"), "CS" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "SG" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "SK" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "SI" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "ZA" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "ES" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "LK" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "SE" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "CH" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "SY" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "TH" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "TT" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "TN" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "TR" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "UA" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "AE" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "A2" to ("channel_2g_default" to "channel_5g_sa0476"),
    "GB" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "UY" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "VN" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "YE" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "ZW" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "JP" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "K2" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "BZ" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "BO" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
    "NZ" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "VE" to ("channel_2g_default" to "channel_5g_ng"), "CA" to ("channel_2g_default" to "channel_5g_fcc_global_world-wide"),
    "CO" to ("channel_2g_default" to "channel_5g_fcc_global_world-wide"), "DO" to ("channel_2g_default" to "channel_5g_fcc_global_world-wide"), "GT" to ("channel_2g_default" to "channel_5g_fcc_global_world-wide"),
    "MX" to ("channel_2g_FCC_IC" to "channel_5g_default"), "PA" to ("channel_2g_default" to "channel_5g_fcc_global_world-wide"), "PR" to ("channel_2g_default" to "channel_5g_fcc_global_world-wide"),
    "TW" to ("channel_2g_default" to "channel_5g_ncc"), "US" to ("channel_2g_FCC_IC" to "channel_5g_fcc_global_world-wide"), "UZ" to ("channel_2g_default" to "channel_5g_fcc_global_world-wide"),
    "DZ" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"), "NG" to ("channel_2g_default" to "channel_5g_ng"), "AU" to ("channel_2g_default" to "channel_5g_etsi_mkk_isreal"),
)

/**
 * Channel options for the selected country, mirroring the panel JS
 * (wlan24gAdvance/wlan5gAdvance channelChange + dfsChange):
 * country -> its tmp_wlan_para.json list, unknown/blank country ->
 * the band default list; FR additionally filters by bandwidth
 * (40MHz drops 140, 80MHz drops 132-140, 160MHz drops 100-140);
 * DFS off hides channels whose panel name contains "DFS".
 */
internal fun wifiChannelOptions(
    is5g: Boolean,
    countryCode: String,
    dfsAllowed: Boolean = true,
    bandWidth: String = ""
): List<Pair<String, String>> {
    val lists = wifiCountryChannels[countryCode.trim()]
    val key = if (is5g) lists?.second else lists?.first
    var options = wifiChannelLists[key]
        ?: wifiChannelLists.getValue(
            if (is5g) "channel_5g_default" else "channel_2g_default"
        )
    if (is5g && countryCode.trim() == "FR") {
        options = when (bandWidth) {
            "1" -> options.filter { it.first != "140" }
            "3" -> options.filter {
                it.first == "auto" ||
                    (it.first.toIntOrNull() ?: 0).let { n -> n > 140 || n < 132 }
            }
            "4" -> options.filter {
                it.first == "auto" ||
                    (it.first.toIntOrNull() ?: 0).let { n -> n > 140 || n < 100 }
            }
            else -> options
        }
    }
    if (is5g && !dfsAllowed) {
        options = options.filter { !it.second.contains("DFS") }
    }
    return options
}

/** IRAN lists (the modem's country): 2.4G default 1-13, 5G ETSI 36-140. */
internal fun wifiChannelOptions(is5g: Boolean): List<Pair<String, String>> =
    wifiChannelOptions(is5g, "IR")

/**
 * Bandwidth options mirroring the panel JS bandWidthOption:
 * 2.4G modes 11b/11g/11b-g (0/1/3) force 20MHz only, otherwise the
 * tmp_wlan_para.json list (20=0, 20/40=2, 40=1). 5G modes 2/7 or
 * channel 165 force 20MHz only; modes 11n/11a-n (8/10) allow
 * 20/40MHz; DFS off allows 20/40/80MHz; otherwise the tmp list
 * (20=0, 40=1, 80=3). tmp_wlan_para.json on this firmware has no
 * 160MHz (4), so it is never offered as a new choice — it only
 * stays listed when it is already the loaded value, so it displays
 * as 160MHz and can be kept instead of showing a bare "4".
 */
internal fun wifiBandWidthOptions(
    is5g: Boolean,
    wifiWorkMode: String,
    channel: String,
    dfsAllowed: Boolean,
    currentBandWidth: String = ""
): List<Pair<String, String>> {
    if (!is5g) {
        return if (wifiWorkMode in setOf("0", "1", "3")) {
            listOf("0" to "20MHz")
        } else {
            listOf("0" to "20MHz", "2" to "20/40MHz", "1" to "40MHz")
        }
    }
    val base = when {
        wifiWorkMode in setOf("2", "7") || channel == "165" ->
            listOf("0" to "20MHz")
        wifiWorkMode in setOf("8", "10") ->
            listOf("0" to "20MHz", "1" to "40MHz")
        else -> listOf("0" to "20MHz", "1" to "40MHz", "3" to "80MHz")
    }
    return if (currentBandWidth == "4" && base.size == 3) {
        base + ("4" to "160MHz")
    } else {
        base
    }
}

/** Panel maxNum cap: maxNumLimit/maxNum24Limit, else the JS default 32. */
internal fun wifiMaxNumCap(panelCap: Int?): Int =
    panelCap?.takeIf { it > 0 } ?: 32

/**
 * Panel side effects of a user edit on the Wi-Fi advanced form
 * (bandWidthOption computed + channelChange/dfsChange): forcing
 * bandwidth for the mode/channel/DFS state, and resetting a channel
 * that fell out of the selected country's (DFS/FR-filtered) list
 * back to auto. Loaded values are never adjusted here — this only
 * runs on an actual user change.
 */
internal fun wifiAdjustAdvanced(
    values: MutableMap<String, String>,
    is5g: Boolean,
    changedKey: String
) {
    if (changedKey !in setOf(
            "countryCode", "dfsSwitch", "bandWidth", "wifiWorkMode", "channel"
        )
    ) return
    val mode = norm(values["wifiWorkMode"])
    val dfsAllowed = !is5g || norm(values["dfsSwitch"]) != "1"
    if (!is5g) {
        if (mode in setOf("0", "1", "3")) values["bandWidth"] = "0"
    } else {
        when {
            mode in setOf("2", "7") || norm(values["channel"]) == "165" ->
                values["bandWidth"] = "0"
            mode in setOf("8", "10") &&
                norm(values["bandWidth"]) in setOf("3", "4") ->
                values["bandWidth"] = "0"
            !dfsAllowed && norm(values["bandWidth"]) == "4" ->
                values["bandWidth"] = "3"
        }
    }
    val options = wifiChannelOptions(
        is5g, norm(values["countryCode"]), dfsAllowed, norm(values["bandWidth"])
    )
    if (options.none { it.first == norm(values["channel"]) }) {
        values["channel"] = "auto"
    }
}

/** Wi-Fi advanced page: cmd 230 (2.4G) / 231 (5G). */
@Composable
internal fun WifiAdvancedCard(client: ModemClient, cmd: Int, title: String, is5g: Boolean) {
    // Fields depend on current values, like the panel page: channel
    // list per selected country (+DFS/FR filtering), bandwidth per
    // Wi-Fi mode/channel/DFS, maxNum label with the panel cap
    // (maxNumLimit/maxNum24Limit from the GET, else 32).
    fun fieldsFor(values: Map<String, String>, json: JSONObject?): List<FField> {
        val dfsAllowed = !is5g || norm(values["dfsSwitch"]) != "1"
        val cap = wifiMaxNumCap(
            normInt(json?.optString(if (is5g) "maxNumLimit" else "maxNum24Limit"))
        )
        val capLabel = if (Lang.en) cap.toString()
        else cap.toString().map { ch -> if (ch in '0'..'9') '۰' + (ch - '0') else ch }
            .joinToString("")
        val fields = mutableListOf(
            sw("performance", "حالت کارایی بالا (Performance)"),
            sw("wifiwmm", "WMM"),
            ch(
                "txPower", "قدرت ارسال (همان مقدار فعلی پنل)",
                "100" to "100%", "70" to "70%", "50" to "50%", "35" to "35%", "15" to "15%"
            ),
            FField(
                "countryCode", "کد کشور (همان مقدار فعلی پنل)",
                FType.CHOICE, options = wifiCountryOptions()
            )
        )
        if (is5g) {
            // Panel inverts dfsSwitch: UI on <=> stored "0".
            fields.add(sw("dfsSwitch", "کانال‌های DFS مجاز باشند", invert = true))
        }
        fields += listOf(
            FField(
                "channel", "کانال (auto یا شماره کانال)",
                FType.CHOICE,
                options = wifiChannelOptions(
                    is5g, norm(values["countryCode"]), dfsAllowed,
                    norm(values["bandWidth"])
                )
            ),
            FField(
                "wifiWorkMode", "حالت وای‌فای (Wi-Fi Mode)",
                FType.CHOICE, options = wifiWorkModeOptions(is5g)
            ),
            FField(
                "bandWidth", "پهنای باند کانال", FType.CHOICE,
                options = wifiBandWidthOptions(
                    is5g, norm(values["wifiWorkMode"]),
                    norm(values["channel"]), dfsAllowed,
                    currentBandWidth = norm(values["bandWidth"])
                )
            ),
            FField(
                "maxNum", "حداکثر تعداد دستگاه متصل (۱ تا %s)",
                FType.NUMBER, labelArg = capLabel
            ),
            nm("connectNum", "آستانه‌ی اتصال ( ‎-۹۹ تا ۰)"),
            nm("eliminateNum", "آستانه‌ی حذف دستگاه ضعیف ( ‎-۹۹ تا ۰)"),
            sw("wifiPMF", "PMF (حفاظت فریم مدیریتی)"),
            tx("apIsolateSw", "جداسازی دستگاه‌ها (AP Isolation)"),
            tx("domainEdit", "دامنه‌ی وای‌فای (domainEdit)")
        )
        return fields
    }
    val fields = fieldsFor(emptyMap(), null)
    // wifiOpen is resent on save but never edited here. It is a
    // required hidden switch field: a missing/unknown value blocks
    // saving instead of being sent as "0" (radio off). The dynamic
    // field list below does not render it.
    val specFields = fields + sw("wifiOpen", "وضعیت رادیو")
    WifiFormCard(
        client,
        FormSpec(
            title = title, cmd = cmd, fields = specFields,
            getExtra = JSONObject().put("methods", "GET"),
            note = tr("تغییر کانال یا پهنای باند دستگاه‌های متصل را لحظه‌ای قطع می‌کند. ") + tr("آستانه‌ی اتصال باید بزرگ‌تر یا مساوی آستانه‌ی حذف باشد.")
        ),
        validatorWithLoaded = { values, json ->
            val loadedValues = fields.associate { field ->
                field.key to if (json != null &&
                    ModemClient.present(json, field.key)
                ) json.optString(field.key) else null
            }
            wifiAdvancedProblem(
                values, loadedValues, is5g,
                normInt(
                    json?.optString(
                        if (is5g) "maxNumLimit" else "maxNum24Limit"
                    )
                )
            )
        },
        dynamicFields = { values, json -> fieldsFor(values, json) },
        onValueChange = { key, _, values ->
            wifiAdjustAdvanced(values, is5g, key)
        },
        // performance/wifiwmm/countryCode and the connect/eliminate
        // thresholds are optional: some firmware omits them, and
        // saving must not invent values for them.
        requiredKeys = specFields.map { it.key }.toSet() -
            setOf(
                "performance", "wifiwmm", "countryCode",
                "connectNum", "eliminateNum",
                "wifiPMF", "apIsolateSw", "domainEdit"
            ),
        successCheck = { wifiMessageZero(it) },
        reloadDelayMs = 6000,
        preSave = { wifiInitError(client) },
        buildPayload = { values, json ->
            val adjusted = values.toMutableMap()
            adjusted["connectNum"] = norm(values["connectNum"]).ifEmpty { "0" }
            adjusted["eliminateNum"] = norm(values["eliminateNum"]).ifEmpty { "0" }
            // DFS off: panel downgrades 160MHz (bandWidth 4) to 80MHz (3).
            if (is5g && values["dfsSwitch"] == "1" &&
                values["bandWidth"] == "4"
            ) {
                adjusted["bandWidth"] = "3"
            }
            val payload = wifiDefaultPayload(
                FormSpec(title = title, cmd = cmd, fields = fields),
                adjusted, emptySet()
            ).put(
                // Loaded, known value only (required gate above);
                // never an invented "0".
                "wifiOpen", sw01(values["wifiOpen"])
            )
            // Omit optional fields the panel did not send, unless the
            // user explicitly set them here.
            listOf("performance", "wifiwmm", "countryCode").forEach { key ->
                val untouched = values[key].orEmpty().trim() in
                    listOf("", "0")
                if (json?.has(key) != true && untouched) payload.remove(key)
            }
            // Thresholds the firmware did not send stay absent while
            // blank instead of being invented as 0.
            listOf("connectNum", "eliminateNum").forEach { key ->
                val sent = json != null && ModemClient.present(json, key)
                if (!sent && norm(values[key]).isEmpty()) {
                    payload.remove(key)
                }
            }
            payload
        }
    )
}

/** Wi-Fi coverage power: cmd 411; panel sends both bands with the same value. */
@Composable
internal fun WifiPowerCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var loadedOk by remember { mutableStateOf(false) }
    var power by remember { mutableStateOf("15") }
    var power5 by remember { mutableStateOf("15") }
    var meshLocked by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }

    suspend fun load() {
        busy = true
        val result = withContext(Dispatchers.IO) {
            client.getCmd(411, tr("پوشش وای‌فای (قدرت آنتن)"))
        }
        meshLocked = result.json?.let {
            it.has("meshDisabled") && sw01(it.optString("meshDisabled")) == "1"
        } == true
        loadedOk = result.ok && result.json != null &&
            !ModemClient.hasErrorIndicators(result.json) &&
            result.json.has("txPower") &&
            norm(result.json.optString("txPower")).isNotEmpty()
        if (loadedOk) {
            // Current value is loaded first, so txPower5g is never sent empty.
            power = norm(result.json?.optString("txPower"))
            power5 = norm(result.json?.optString("txPower5g")).ifEmpty { power }
            if (statusError) {
                status = null
                statusError = false
            }
        }
        busy = false
        loaded = true
        if (!loadedOk) {
            status = result.error ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
            statusError = !result.unsupported
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("پوشش وای‌فای (قدرت آنتن)")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        AppDropdown(
            label = "محدوده‌ی پوشش ۲٫۴ گیگاهرتز",
            value = power,
            options = listOf("15" to "کم", "50" to "متوسط", "100" to "زیاد")
                .let { base ->
                    if (base.any { it.first == power }) base
                    else base + (power to power)
                },
            enabled = loadedOk && !busy && !meshLocked,
            onChange = { power = it }
        )
        AppDropdown(
            label = "محدوده‌ی پوشش ۵ گیگاهرتز",
            value = power5,
            options = listOf("15" to "کم", "50" to "متوسط", "100" to "زیاد")
                .let { base ->
                    if (base.any { it.first == power5 }) base
                    else base + (power5 to power5)
                },
            enabled = loadedOk && !busy && !meshLocked,
            onChange = { power5 = it }
        )
        Text(
            tr("پنل هر دو باند را با یک مقدار تنظیم می‌کند؛ اینجا هر باند جدا قابل تنظیم است و مقدار فعلی هر دو از مودم خوانده می‌شود."),
            color = Muted, fontSize = 13.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { confirm = true },
                enabled = !busy && loadedOk && !meshLocked && power.isNotEmpty()
            ) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی پوشش وای‌فای؟"),
            text = tr("قدرت آنتن هر دو باند عوض می‌شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                busy = true
                scope.launch {
                    val gateError = wifiInitError(client)
                    if (gateError != null) {
                        busy = false
                        status = gateError
                        statusError = true
                        return@launch
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            411, tr("پوشش وای‌فای (قدرت آنتن)"),
                            JSONObject().put("txPower", power)
                                .put("txPower5g", power5)
                        )
                    }
                    busy = false
                    val ok = wifiSuccessOne(result)
                    status = if (ok) tr("ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) load()
                }
            }
        )
    }
}

/** 5G TPC switch: cmd 242 (superadmin page in the panel). */
@Composable
internal fun TpcCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "کنترل توان 5G (TPC)",
            cmd = 242,
            fields = listOf(sw("tpcSwitch", "TPC روشن باشد")),
            note = "این صفحه در پنل فقط برای سوپرادمین و فقط باند ۵ گیگاهرتز است و روی این فریمور ناپایدار است؛ ممکن است اثری نداشته باشد."
        ),
        preSave = { wifiInitError(client) }
    )
}

/** WPS: cmd 132 switch, cmd 243 client PIN / PBC, cmd 244 random PIN. */
@Composable
internal fun WpsCard(client: ModemClient, subcmd: Int, title: String) {
    val scope = rememberCoroutineScope()
    val cardKey = listOf("wps", subcmd)
    val switchKey = if (subcmd == 0) "wlan2g_wps_switch" else "wlan5g_wps_switch"
    var loaded by remember(cardKey) { mutableStateOf(false) }
    var loadedOk by remember(cardKey) { mutableStateOf(false) }
    var wifiOpen by remember(cardKey) { mutableStateOf(false) }
    var wpsBlocked by remember(cardKey) { mutableStateOf(false) }
    var wpsOn by remember(cardKey) { mutableStateOf(false) }
    var savedWpsOn by remember(cardKey) { mutableStateOf(false) }
    var meshLocked by remember(cardKey) { mutableStateOf(false) }
    var pollJob by remember(cardKey) { mutableStateOf<Job?>(null) }
    var pin by remember(cardKey) { mutableStateOf("") }
    var randomPin by remember(cardKey) { mutableStateOf("") }
    var status by remember(cardKey) { mutableStateOf<String?>(null) }
    var statusError by remember(cardKey) { mutableStateOf(false) }
    var busy by remember(cardKey) { mutableStateOf(false) }
    var pendingAction by remember(cardKey) { mutableStateOf<String?>(null) }

    suspend fun load() {
        busy = true
        val result = withContext(Dispatchers.IO) {
            client.getCmd(132, title, JSONObject().put("subcmd", subcmd))
        }
        // Panel also reads the main SSID: hidden SSID or WPA3-only blocks WPS.
        val mainCmd = if (subcmd == 0) 2 else 211
        val main = withContext(Dispatchers.IO) {
            client.getCmd(mainCmd, title, JSONObject().put("subcmd", 0))
        }
        meshLocked = listOf(result.json, main.json).any {
            it != null && ModemClient.present(it, "meshDisabled") &&
                sw01(it.optString("meshDisabled")) == "1"
        }
        // Present-and-non-null, never the string "null".
        loadedOk = result.ok && result.json != null && main.ok && main.json != null &&
            !ModemClient.hasErrorIndicators(result.json) &&
            !ModemClient.hasErrorIndicators(main.json) &&
            ModemClient.present(result.json, switchKey) &&
            ModemClient.present(result.json, "wifiOpen") &&
            ModemClient.present(main.json, "broadcast") &&
            ModemClient.present(main.json, "authenticationType")
        if (loadedOk) {
            wpsOn = result.json?.optString(switchKey) == "1"
            savedWpsOn = wpsOn
            wifiOpen = result.json?.optString("wifiOpen") == "1"
            wpsBlocked = main.json?.optString("broadcast") == "0" ||
                main.json?.optString("authenticationType") == "4"
            if (statusError) {
                status = null
                statusError = false
            }
        }
        busy = false
        loaded = true
        if (!loadedOk) {
            status = result.error ?: main.error
                ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
            statusError = when {
                result.error != null -> !result.unsupported
                main.error != null -> !main.unsupported
                else -> true
            }
        }
    }

    fun pollWpsCompletion() {
        pollJob?.cancel()
        pollJob = scope.launch {
            repeat(40) {
                delay(3000)
                val poll = withContext(Dispatchers.IO) {
                    client.getCmd(325, title)
                }
                if (poll.ok && poll.json != null &&
                    ModemClient.present(poll.json, "wps_is_success_state") &&
                    poll.json.optString("wps_is_success_state") == "1"
                ) {
                    val cleanup = withContext(Dispatchers.IO) {
                        client.postCmd(
                            325, title,
                            JSONObject().put("wps_is_success_state", "0")
                        )
                    }
                    if (wifiSuccessTruthy(cleanup)) {
                        status = tr("دستگاه با WPS وصل شد.")
                        statusError = false
                    } else {
                        status = tr("دستگاه با WPS وصل شد ولی پاک‌کردن وضعیت WPS روی مودم ناموفق بود.")
                        statusError = true
                    }
                    return@launch
                }
            }
        }
    }

    // Random PIN display expires after about two minutes, like the panel.
    LaunchedEffect(randomPin) {
        if (randomPin.isNotEmpty()) {
            val shown = randomPin
            delay(120000)
            if (randomPin == shown) randomPin = ""
        }
    }

    LaunchedEffect(cardKey) { load() }

    fun run(action: String) {
        busy = true
        scope.launch {
            // Turning WPS off must stay possible even when the radio
            // is off / SSID hidden / WPA3-only, so the wifi-init gate
            // only applies when turning it on (or keeping it on).
            if (action == "switch" && wpsOn) {
                val gateError = wifiInitError(client)
                if (gateError != null) {
                    busy = false
                    status = gateError
                    statusError = true
                    return@launch
                }
            }
            val result = withContext(Dispatchers.IO) {
                when (action) {
                    "switch" -> client.postCmd(
                        132, title,
                        JSONObject().put("subcmd", subcmd)
                            .put(switchKey, if (wpsOn) "1" else "0")
                    )
                    // Panel sends cmd 243 with no method field (= GET
                    // default); write-like, so serialized via actionCmd.
                    "pin" -> client.actionCmd(
                        243, title,
                        JSONObject().put("subcmd", subcmd).put("wpsPin", norm(pin))
                    )
                    "pbc" -> client.actionCmd(
                        243, title, JSONObject().put("subcmd", subcmd + 2)
                    )
                    else -> {
                        val extra = JSONObject()
                        if (subcmd == 1) extra.put("wpsType", 1)
                        client.postCmd(244, title, extra)
                    }
                }
            }
            if (action == "random") {
                // A JSON null must not display as the PIN "null".
                randomPin = if (result.ok && result.json != null &&
                    !ModemClient.hasErrorIndicators(result.json) &&
                    ModemClient.present(result.json, "random_ping")
                ) result.json.optString("random_ping")
                    .takeIf { it.trim() != "null" }.orEmpty() else ""
            }
            val ok = when (action) {
                "switch" -> wifiMessageZero(result)
                "random" -> result.ok && result.json != null &&
                    !ModemClient.hasErrorIndicators(result.json) &&
                    randomPin.isNotEmpty()
                else -> wifiSuccessOne(result)
            }
            if (action == "switch" && ok) {
                savedWpsOn = wpsOn
                if (!wpsOn) {
                    pollJob?.cancel()
                    randomPin = ""
                }
            }
            if (action == "switch" && ok) delay(6000)
            status = if (ok) tr("انجام شد؛ روی دستگاه مقصد هم WPS را فعال کن.")
            else result.error ?: tr("ناموفق بود")
            statusError = !ok
            // busy held through delay+reload; load() clears it.
            if (action == "switch" && ok) load() else busy = false
            if (ok && action != "switch") pollWpsCompletion()
        }
    }

    SectionCard(title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr("WPS روشن باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = wpsOn, onCheckedChange = { wpsOn = it },
                enabled = loadedOk && !busy && !meshLocked
            )
        }
        if (!wifiOpen || wpsBlocked) {
            Text(
                tr("WPS الان قابل استفاده نیست: رادیو خاموش، نام شبکه مخفی یا رمزنگاری WPA3 خالص است."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
            if (savedWpsOn) {
                Text(
                    tr("خاموش‌کردن WPS در این وضعیت هم ممکن است."),
                    color = Muted, fontSize = 13.sp
                )
            }
        }
        Button(
            onClick = { pendingAction = "switch" },
            // Turning off is always allowed; turning on needs the
            // radio up, a visible SSID and non-WPA3-only security.
            enabled = !busy && loadedOk && !meshLocked &&
                ((wifiOpen && !wpsBlocked) || (savedWpsOn && !wpsOn))
        ) {
            Text(tr("ذخیره‌ی وضعیت WPS"))
        }
        EyePasswordField(
            value = pin, onValueChange = { pin = it },
            label = tr("PIN هشت‌رقمی دستگاه"),
            enabled = loadedOk && !busy && savedWpsOn && wpsOn == savedWpsOn &&
                wifiOpen && !wpsBlocked && !meshLocked
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { pendingAction = "pin" },
                enabled = !busy && loadedOk && savedWpsOn &&
                    wpsOn == savedWpsOn && wifiOpen && !wpsBlocked &&
                    !meshLocked && norm(pin).length == 8
            ) { Text(tr("اتصال با PIN")) }
            OutlinedButton(
                onClick = { pendingAction = "pbc" },
                enabled = !busy && loadedOk && savedWpsOn &&
                    wpsOn == savedWpsOn && wifiOpen && !wpsBlocked && !meshLocked
            ) {
                Text(tr("اتصال دکمه‌ای (PBC)"))
            }
        }
        OutlinedButton(
            onClick = { pendingAction = "random" },
            enabled = !busy && loadedOk && savedWpsOn && wpsOn == savedWpsOn &&
                wifiOpen && !wpsBlocked && !meshLocked
        ) {
            Text(tr("ساخت PIN تصادفی مودم"))
        }
        if (randomPin.isNotEmpty()) {
            KeyValueRow(tr("PIN تصادفی (دو دقیقه معتبر)"), randomPin)
        }
        Text(
            tr("WPS وقتی نام شبکه مخفی یا رمزنگاری WPA3 خالص باشد کار نمی‌کند. ") + tr("برای امنیت، بعد از اتصال دستگاه WPS را خاموش کن."),
            color = Muted, fontSize = 13.sp
        )
    }

    pendingAction?.let { action ->
        ConfirmDialog(
            title = tr("WPS"),
            text = when (action) {
                "switch" -> if (wpsOn) {
                    tr("هشدار: WPS روشن می‌شود و دستگاه‌های نزدیک می‌توانند بدون رمز وای‌فای وصل شوند؛ بعد از اتصال دستگاه، WPS را خاموش کن. مطمئنی؟")
                } else {
                    tr("WPS خاموش می‌شود.")
                }
                "pin", "pbc" ->
                    tr("هشدار: در این بازه هر دستگاه نزدیکی که WPS را فعال کند ممکن است به شبکه وصل شود؛ فقط دستگاه خودت را وصل کن. مطمئنی؟")
                else ->
                    tr("هشدار: PIN تصادفی مودم نمایش داده می‌شود؛ آن را به کسی نده و بعد از اتصال WPS را خاموش کن. مطمئنی؟")
            },
            onDismiss = { pendingAction = null },
            onConfirm = {
                pendingAction = null
                if (action == "pin") {
                    val digits = norm(pin)
                    val weights = listOf(3, 1, 3, 1, 3, 1, 3, 1)
                    val checksumOk = digits.length == 8 &&
                        digits.all { it.isDigit() } &&
                        digits.any { it != '0' } &&
                        digits.mapIndexed { i, c -> (c - '0') * weights[i] }
                            .sum() % 10 == 0
                    if (!checksumOk) {
                        status = tr("PIN دستگاه باید هشت رقم معتبر با رقم کنترلی درست باشد.")
                        statusError = true
                        return@ConfirmDialog
                    }
                }
                run(action)
            }
        )
    }
}

/** Wi-Fi MAC black/white list: cmd 278, datas is an object (subcmd "1"=2.4G, "0"=5G). */
@Composable
internal fun WifiMacListCard(client: ModemClient, subcmd: String, title: String) {
    val scope = rememberCoroutineScope()
    val cardKey = listOf("wifiMacList", subcmd)
    // Triple(mac, remark, raw entry) so unknown fields survive.
    val entries = remember(cardKey) {
        mutableStateListOf<Triple<String, String, JSONObject?>>()
    }
    var loadedDatas by remember(cardKey) { mutableStateOf<JSONObject?>(null) }
    var loaded by remember(cardKey) { mutableStateOf(false) }
    var loadedOk by remember(cardKey) { mutableStateOf(false) }
    var mode by remember(cardKey) { mutableStateOf("close") }
    var meshLocked by remember(cardKey) { mutableStateOf(false) }
    var newMac by remember(cardKey) { mutableStateOf("") }
    var newRemark by remember(cardKey) { mutableStateOf("") }
    var status by remember(cardKey) { mutableStateOf<String?>(null) }
    var statusError by remember(cardKey) { mutableStateOf(false) }
    var busy by remember(cardKey) { mutableStateOf(false) }
    var confirm by remember(cardKey) { mutableStateOf(false) }

    suspend fun load() {
        busy = true
        val result = withContext(Dispatchers.IO) {
            client.getCmd(278, title, JSONObject().put("subcmd", subcmd))
        }
        meshLocked = result.json?.let {
            ModemClient.present(it, "meshDisabled") &&
                sw01(it.optString("meshDisabled")) == "1"
        } == true
        // Only absent datas/maclist means close + empty list; a
        // present-but-wrong-typed one blocks saving (see macListLoadOk).
        val datasWellFormed = macListLoadOk(result.json)
        val malformed = result.json != null && !datasWellFormed
        loadedOk = result.ok && result.json != null && datasWellFormed &&
            !ModemClient.hasErrorIndicators(result.json)
        if (loadedOk) {
            val datas = result.json?.optJSONObject("datas")
            loadedDatas = datas?.let { JSONObject(it.toString()) }
            mode = datas?.optString("macfilter").orEmpty()
                .ifEmpty { "close" }
            if (mode !in listOf("close", "allow", "deny")) mode = "close"
            entries.clear()
            val list = datas?.optJSONArray("maclist")
            if (list != null) {
                for (i in 0 until list.length()) {
                    val item = list.optJSONObject(i) ?: continue
                    val rawMac = item.optString("mac")
                    val mac = if (Validators.isValidMac(norm(rawMac))) {
                        Validators.normalizeMac(norm(rawMac))
                    } else rawMac
                    val remark = if (ModemClient.present(item, "remarks")) {
                        item.optString("remarks")
                    } else ""
                    entries.add(Triple(mac, remark, JSONObject(item.toString())))
                }
            }
            if (statusError) {
                status = null
                statusError = false
            }
        }
        busy = false
        loaded = true
        if (!loadedOk) {
            status = if (malformed && result.error == null) {
                tr("فهرست مک‌آدرس‌ها مورد نامعتبر دارد؛ ذخیره غیرفعال است")
            } else {
                result.error ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
            }
            statusError = !result.unsupported
        }
    }

    LaunchedEffect(cardKey) { load() }

    SectionCard(title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        AppDropdown(
            label = "حالت لیست",
            value = mode,
            options = listOf(
                "close" to "خاموش", "deny" to "لیست سیاه (به‌جز این‌ها)",
                "allow" to "لیست سفید (فقط این‌ها)"
            ),
            enabled = loadedOk && !busy && !meshLocked,
            onChange = { mode = it }
        )
        val invalidEntries = entries.any { (mac, remark, _) ->
            isMulticastOrBroadcastMac(mac) || remark.length > 50
        } || entries.map { it.first.uppercase() }.distinct().size != entries.size
        if (invalidEntries) {
            Text(
                tr("در لیست خوانده‌شده مک‌آدرس نامعتبر، چندپخشی/همگانی یا تکراری هست؛ اول آن را حذف کن تا ذخیره فعال شود."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        }
        if (entries.isEmpty()) Text(tr("مک‌آدرسی ثبت نشده است."), color = Muted)
        entries.forEachIndexed { index, (mac, remark, _) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (remark.isEmpty()) mac else "$mac • $remark",
                    modifier = Modifier.weight(1f), fontSize = 14.sp
                )
                TextButton(
                    onClick = { entries.removeAt(index) },
                    enabled = loadedOk && !busy && !meshLocked
                ) {
                    Text(tr("حذف"), color = Color(0xFFFCA5A5))
                }
            }
        }
        OutlinedTextField(
            value = newMac, onValueChange = { newMac = it },
            label = { Text(tr("مک‌آدرس، مثل AA:BB:CC:DD:EE:FF")) }, singleLine = true,
            enabled = loadedOk && !busy && !meshLocked,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = newRemark, onValueChange = { newRemark = it },
            label = { Text(tr("توضیح (اختیاری)")) }, singleLine = true,
            enabled = loadedOk && !busy && !meshLocked,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val mac = Validators.normalizeMac(norm(newMac))
                    val problem = when {
                        !Validators.isValidMac(norm(newMac)) ->
                            tr("مک‌آدرس درست نیست؛ مثل AA:BB:CC:DD:EE:FF وارد کن.")
                        isMulticastOrBroadcastMac(mac) ->
                            tr("مک‌آدرس چندپخشی یا همگانی (Broadcast) قابل ثبت نیست.")
                        entries.any { it.first.equals(mac, true) } ->
                            tr("این مک‌آدرس قبلاً در لیست هست.")
                        newRemark.trim().length > 50 ->
                            tr("توضیح حداکثر ۵۰ حرف باشد.")
                        entries.size >= 1024 ->
                            tr("لیست مک‌آدرس پر است (حداکثر ۱۰۲۴ مورد).")
                        else -> null
                    }
                    if (problem != null) {
                        status = problem
                        statusError = true
                    } else {
                        entries.add(Triple(mac, newRemark.trim(), null))
                        newMac = ""
                        newRemark = ""
                    }
                },
                enabled = newMac.isNotBlank() && loadedOk && !busy && !meshLocked
            ) { Text(tr("افزودن به لیست")) }
            Button(
                onClick = {
                    if (mode == "allow" && entries.isEmpty()) {
                        status = tr("در حالت لیست سفید دست‌کم یک مک‌آدرس لازم است؛ ذخیره انجام نشد.")
                        statusError = true
                    } else {
                        confirm = true
                    }
                },
                enabled = !busy && loadedOk && !meshLocked && !invalidEntries
            ) {
                Text(tr("ذخیره روی مودم"))
            }
        }
        Text(
            tr("هشدار: در حالت لیست سفید اگر مک گوشی خودت در لیست نباشد، ") + tr("اتصال وای‌فای خودت قطع می‌شود."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی %s؟").format(tr(title)),
            text = if (mode == "allow") {
                tr("هشدار: در حالت لیست سفید فقط دستگاه‌های این لیست وصل می‌شوند؛ اگر مک گوشی خودت در لیست نباشد اتصالت قطع می‌شود.")
            } else {
                tr("لیست مک‌آدرس روی مودم اعمال می‌شود و دستگاه‌های مسدود قطع می‌شوند.")
            },
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                if (mode == "allow" && entries.isEmpty()) {
                    status = tr("در حالت لیست سفید دست‌کم یک مک‌آدرس لازم است؛ ذخیره انجام نشد.")
                    statusError = true
                    return@ConfirmDialog
                }
                if (entries.any { isMulticastOrBroadcastMac(it.first) }) {
                    status = tr("در لیست مک‌آدرس نامعتبر یا چندپخشی/همگانی هست؛ ذخیره انجام نشد.")
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val gateError = wifiInitError(client)
                    if (gateError != null) {
                        busy = false
                        status = gateError
                        statusError = true
                        return@launch
                    }
                    val maclist = JSONArray()
                    entries.forEach { (mac, remark, raw) ->
                        maclist.put(
                            Validators.mergedJson(
                                raw,
                                JSONObject()
                                    .put(
                                        "mac",
                                        Validators.normalizeMac(norm(mac))
                                    )
                                    .put("remarks", remark.trim())
                            )
                        )
                    }
                    val payload = JSONObject()
                        .put("subcmd", subcmd)
                        .put("success", true)
                        .put(
                            "datas",
                            Validators.mergedJson(
                                loadedDatas,
                                JSONObject().put("macfilter", mode)
                                    .put("maclist", maclist)
                            )
                        )
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(278, title, payload)
                    }
                    busy = false
                    val ok = wifiSuccessOne(result)
                    status = if (ok) tr("ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) load()
                }
            }
        )
    }
}

/** Renders the QR code image (white background, quiet zone) for [payload]. */
@Composable
internal fun QrImage(payload: String) {
    val matrix = remember(payload) {
        runCatching { QrCode.encode(payload) }.getOrNull()
    }
    if (matrix == null) {
        Text(tr("ساخت تصویر QR ناموفق بود."), color = Muted, fontSize = 13.sp)
        return
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(220.dp)) {
            val quiet = 4
            val total = matrix.size + quiet * 2
            val cell = size.minDimension / total
            drawRect(Color.White, size = Size(cell * total, cell * total))
            for (y in matrix.indices) {
                for (x in matrix.indices) {
                    if (matrix[y][x]) {
                        drawRect(
                            Color.Black,
                            topLeft = Offset((x + quiet) * cell, (y + quiet) * cell),
                            size = Size(cell, cell)
                        )
                    }
                }
            }
        }
    }
}

/** Wi-Fi QR code image + copyable payload text for one band (cmd 2 or 211). */
@Composable
internal fun WifiQrCard(client: ModemClient, cmd: Int) {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var payloads by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun escapeQr(value: String): String =
        value.replace("\\", "\\\\").replace(";", "\\;")
            .replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"")

    suspend fun load() {
        busy = true
        val out = mutableListOf<Pair<String, String>>()
        for ((cmd, label) in listOf(cmd to if (cmd == 2) "وای‌فای ۲٫۴ گیگاهرتز" else "وای‌فای ۵ گیگاهرتز")) {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(cmd, label, JSONObject().put("subcmd", 0))
            }
            val json = result.json
            if (!result.ok || json == null ||
                ModemClient.hasErrorIndicators(json) ||
                !listOf("wifiOpen", "broadcast", "ssid", "authenticationType")
                    .all { json.has(it) }
            ) {
                out.add(label to "")
                continue
            }
            val ssid = b64Decode(json.optString("ssid"))
            val key = json.optString("key")
            val auth = json.optString("authenticationType")
            // Non-WIFI payloads are stored as the Persian source text
            // and translated at render time, so a FA/EN switch
            // re-renders them in the new language.
            val payload = when {
                json.optString("wifiOpen") != "1" ->
                    "این باند خاموش است؛ متن QR ساخته نمی‌شود."
                json.optString("broadcast") == "0" ->
                    "نام این شبکه مخفی است؛ متن QR ساخته نمی‌شود."
                auth == "0" ->
                    "این شبکه بدون رمز است؛ متن QR لازم نیست."
                auth !in listOf("1", "2", "3", "4", "5", "6") ->
                    "نوع رمزنگاری این باند مشخص نیست؛ متن QR ساخته نمی‌شود."
                key.isEmpty() ->
                    "رمز این شبکه روی مودم خالی است؛ متن QR ساخته نمی‌شود."
                auth == "4" ->
                    "WIFI:T:SAE;S:${escapeQr(ssid)};P:${escapeQr(key)};;"
                auth == "6" ->
                    "WIFI:T:WEP;S:${escapeQr(ssid)};P:${escapeQr(key)};;"
                else ->
                    "WIFI:T:WPA;S:${escapeQr(ssid)};P:${escapeQr(key)};;"
            }
            out.add(label to payload)
        }
        payloads = out
        loaded = true
        busy = false
    }

    LaunchedEffect(Unit) { load() }
    SectionCard(tr("کد QR وای‌فای")) {
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        payloads.forEach { (label, payload) ->
            Text(tr(label), color = Muted, fontSize = 13.sp)
            if (payload.startsWith("WIFI:")) {
                QrImage(payload)
                var showQrText by remember(payload) { mutableStateOf(false) }
                Text(
                    if (showQrText) payload else tr("متن QR (حاوی رمز) مخفی است."),
                    fontSize = 14.sp, color = Muted
                )
                TextButton(onClick = { showQrText = !showQrText }) {
                    Text(tr(if (showQrText) "مخفی کردن متن QR" else "نمایش متن QR"))
                }
                val ctx = LocalContext.current
                OutlinedButton(onClick = {
                    // QR payload contains the Wi-Fi password: mark the
                    // clip sensitive so Android hides its preview.
                    val clip = android.content.ClipData.newPlainText("wifi-qr", payload)
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        clip.description.extras = android.os.PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                    }
                    (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager).setPrimaryClip(clip)
                }) {
                    Text(tr("کپی متن QR"))
                }
            } else {
                Text(
                    if (payload.isEmpty()) {
                        tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                    } else {
                        tr(payload)
                    },
                    fontSize = 14.sp, color = Muted
                )
            }
        }
        OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
            Text(tr("خواندن دوباره"))
        }
        Text(
            tr("با دوربین گوشی این کد را اسکن کن تا به وای‌فای وصل شوی؛ رمز وای‌فای داخلش هست، مراقب اشتراک‌گذاری‌اش باش."),
            color = Muted, fontSize = 13.sp
        )
    }
}

/** Daily Wi-Fi on/off schedule: cmd 503. */
@Composable
internal fun WifiScheduleCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "زمان‌بندی خاموش/روشن وای‌فای",
            cmd = 503,
            disconnectRisk = true,
            fields = listOf(
                sw("wifiSwitch", "زمان‌بندی فعال باشد"),
                nm("wifi_on_start_hour", "ساعت روشن شدن (۰ تا ۲۳)", "0"),
                nm("wifi_on_start_min", "دقیقه‌ی روشن شدن", "0"),
                nm("wifi_off_start_hour", "ساعت خاموش شدن (۰ تا ۲۳)", "0"),
                nm("wifi_off_start_min", "دقیقه‌ی خاموش شدن", "0")
            ),
            note = tr("هر روز در ساعت خاموش شدن وای‌فای قطع و در ساعت روشن شدن وصل می‌شود؛ ") + tr("اتصال کابلی (مثل PS5) تحت تأثیر نیست.")
        ),
        // Panel may omit the hours while the schedule is off.
        requiredKeys = setOf("wifiSwitch"),
        validator = { values ->
            if (values["wifiSwitch"] != "1") null
            else wifiRangeError(values, "wifi_on_start_hour", "ساعت روشن شدن", 0..23)
                ?: wifiRangeError(values, "wifi_on_start_min", "دقیقه‌ی روشن شدن", 0..59)
                ?: wifiRangeError(values, "wifi_off_start_hour", "ساعت خاموش شدن", 0..23)
                ?: wifiRangeError(values, "wifi_off_start_min", "دقیقه‌ی خاموش شدن", 0..59)
        },
        successCheck = { wifiSuccessTruthy(it) },
        buildPayload = { values, _ ->
            val payload = JSONObject()
                .put("wifiSwitch", sw01(values["wifiSwitch"]))
            if (values["wifiSwitch"] == "1") {
                listOf(
                    "wifi_on_start_hour", "wifi_on_start_min",
                    "wifi_off_start_hour", "wifi_off_start_min"
                ).forEach { payload.put(it, norm(values[it])) }
            }
            payload
        }
    )
}

/** NFC band select: cmd 376. */
@Composable
internal fun NfcCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "NFC مودم",
            cmd = 376,
            fields = listOf(
                sw("nfcEnable", "NFC فعال باشد"),
                ch(
                    "nfcSelect", "باند NFC",
                    "0" to "وای‌فای ۲٫۴ گیگاهرتز", "1" to "وای‌فای ۵ گیگاهرتز"
                ),
                ro("wifiOpen_2G", "وضعیت رادیوی ۲٫۴ (۱=روشن)"),
                ro("wifiOpen_5G", "وضعیت رادیوی ۵ (۱=روشن)")
            ),
            getExtra = JSONObject().put("methods", "GET"),
            note = "باند انتخابی باید روشن باشد؛ اگر هر دو باند خاموش باشند NFC کار نمی‌کند."
        ),
        requiredKeys = setOf(
            "nfcEnable", "nfcSelect", "wifiOpen_2G", "wifiOpen_5G"
        ),
        validator = { values ->
            when {
                values["nfcEnable"] != "1" -> null
                values["nfcSelect"] !in listOf("0", "1") ->
                    tr("باند NFC را انتخاب کن.")
                values["wifiOpen_2G"] != "1" && values["wifiOpen_5G"] != "1" ->
                    tr("هر دو باند وای‌فای خاموش‌اند؛ NFC قابل روشن کردن نیست.")
                values["nfcSelect"] == "0" && values["wifiOpen_2G"] != "1" ->
                    tr("باند ۲٫۴ گیگاهرتز خاموش است؛ باند روشن را برای NFC انتخاب کن.")
                values["nfcSelect"] == "1" && values["wifiOpen_5G"] != "1" ->
                    tr("باند ۵ گیگاهرتز خاموش است؛ باند روشن را برای NFC انتخاب کن.")
                else -> null
            }
        }
    )
}

// ---------------------------------------------------------- Device settings

/**
 * Configured VLAN count from a cmd 290 answer. Real capture
 * 2026-12-28: the firmware always sends all 16 indexed slots;
 * unconfigured ones carry vlanId:"" (slots 0-3 with panel template
 * defaults, 4-15 fully empty) and lanMark:"1". Presence of the key
 * is therefore NOT a configured VLAN — a non-empty vlanId is.
 */
internal fun vlanCount(json: JSONObject?): Int {
    if (json == null) return 0
    var n = 0
    for (i in 0 until 16) {
        if (json.optString("vlanId$i").isNotBlank()) n = i + 1
    }
    val mark = norm(json.optString("lanMark"))
        .removePrefix("0x").removePrefix("0X")
        .toLongOrNull(16) ?: 0L
    val fromMark = if (mark ushr 16 == 0L) 0
    else 64 - java.lang.Long.numberOfLeadingZeros(mark ushr 16)
    return maxOf(n, fromMark)
}

/** Multi-VLAN: cmd 290, indexed fields vlanId0.. etc. */
@Composable
internal fun VlanCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    // Reboot flag depends on networkMode from cmd 277, not from cmd 290.
    var networkMode by remember { mutableStateOf<String?>(null) }
    var modeError by remember { mutableStateOf<String?>(null) }
    var modeUnsupported by remember { mutableStateOf(false) }

    suspend fun loadMode() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(277, tr("حالت شبکه"))
        }
        val mode = result.json?.optString("networkMode").orEmpty()
        if (result.ok && result.json != null &&
            !ModemClient.hasErrorIndicators(result.json) &&
            mode in listOf("1", "2", "3", "4", "5", "7")
        ) {
            networkMode = mode
            modeError = null
            modeUnsupported = false
        } else {
            networkMode = null
            modeError = result.error
                ?: tr("حالت شبکه از مودم خوانده نشد؛ ذخیره‌ی VLAN غیرفعال است.")
            modeUnsupported = result.unsupported
        }
    }

    LaunchedEffect(Unit) { loadMode() }
    if (modeError != null) {
        SectionCard(tr("VLAN — حالت شبکه")) {
            StatusLine(modeError, !modeUnsupported)
            OutlinedButton(onClick = { scope.launch { loadMode() } }) {
                Text(tr("خواندن دوباره"))
            }
        }
    }
    DynamicIndexedCard(
        client = client, cmd = 290, title = "VLAN",
        note = tr("هشدار: VLAN اشتباه می‌تواند دسترسی به پنل و اینترنت را قطع کند و برگرداندنش ممکن است فقط با ریست کارخانه‌ای ممکن باشد. نام VLAN خودکار است (VLAN1، VLAN2 و…) و قابل ویرایش نیست. شناسه‌ی VLAN بین ۱۰ تا ۴۰۹۵ و یکتا باشد؛ زمان اجاره با پسوند h مثل 24h."),
        indexBase = 0, allowAddRemove = true,
        maxCount = 16,
        getExtra = JSONObject().put("methods", "GET"),
        requiredExtraKeys = setOf("lanMark", "supprtList"),
        confirmText = if (networkMode == "7") {
            tr("هشدار جدی: VLAN روی مودم اعمال می‌شود و چون حالت شبکه پل (Bridge) است مودم ری‌استارت می‌شود؛ دسترسی به پنل ممکن است قطع شود.")
        } else {
            tr("هشدار جدی: VLAN اشتباه دسترسی به پنل و اینترنت را قطع می‌کند و برگرداندنش ممکن است فقط با ریست کارخانه‌ای ممکن باشد.")
        },
        extraSaveBlock = if (networkMode == null) {
            tr("حالت شبکه از مودم خوانده نشد؛ ذخیره‌ی VLAN غیرفعال است.")
        } else null,
        detectCount = { json -> vlanCount(json) },
        fieldsFor = { i ->
            listOf(
                nm("vlanId$i", tr("VLAN %s — شناسه (۱۰ تا ۴۰۹۵)").format(i + 1)),
                tx("vlanIp$i", tr("VLAN %s — IP").format(i + 1)),
                tx("vlanNetMask$i", tr("VLAN %s — ماسک شبکه").format(i + 1)),
                sw("vlanDhcpServer$i", tr("VLAN %s — سرور DHCP").format(i + 1)),
                tx("vlanMainDns$i", tr("VLAN %s — DNS اصلی").format(i + 1)),
                tx("vlanViceDns$i", tr("VLAN %s — DNS دوم").format(i + 1)),
                tx("vlanIpBegin$i", tr("VLAN %s — شروع بازه‌ی IP").format(i + 1)),
                tx("vlanIpEnd$i", tr("VLAN %s — پایان بازه‌ی IP").format(i + 1)),
                tx("vlanExpireTime$i", tr("VLAN %s — زمان اجاره (مثل 24h)").format(i + 1), "24h"),
                FField(
                    "ipv6_mode$i", tr("VLAN %s — حالت IPv6").format(i + 1),
                    FType.CHOICE,
                    options = listOf(
                        "0" to "Stateless", "1" to "Stateful", "2" to "SLAAC"
                    ),
                    defaultValue = "0"
                ),
                tx("ipv6_startIp$i", tr("VLAN %s — شروع IPv6").format(i + 1)),
                tx("ipv6_endIp$i", tr("VLAN %s — پایان IPv6").format(i + 1)),
                tx("ipv6_main_dns$i", tr("VLAN %s — DNS اصلی IPv6").format(i + 1)),
                tx("ipv6_vice_dns$i", tr("VLAN %s — DNS دوم IPv6").format(i + 1)),
                tx("vlanbindPort$i", tr("VLAN %s — پورت‌های متصل LAN1 تا LAN4 و USB (هگز: LAN1=1، LAN2=2، LAN3=4، LAN4=8، USB=1000000)").format(i + 1))
            )
        },
        validatorFor = { values, count, json ->
            val ids = (0 until count).map { normInt(values["vlanId$it"]) }
            val support = norm(json?.optString("supprtList"))
                .removePrefix("0x").removePrefix("0X").toLongOrNull(16)
            val lanMark = norm(json?.optString("lanMark"))
                .removePrefix("0x").removePrefix("0X").toLongOrNull(16)
            fun bindProblem(i: Int): Boolean {
                val bind = norm(values["vlanbindPort$i"])
                    .removePrefix("0x").removePrefix("0X")
                if (bind.isEmpty() || bind == "0") return false
                val value = bind.toLongOrNull(16) ?: return true
                val allowed = 0xFL or (1L shl 24)
                return value and allowed.inv() != 0L ||
                    (support != null && value and support.inv() != 0L)
            }
            fun dhcpProblem(i: Int): Boolean {
                if (values["vlanDhcpServer$i"] != "1") return false
                val begin = Validators.ipv4ToLong(norm(values["vlanIpBegin$i"]))
                val end = Validators.ipv4ToLong(norm(values["vlanIpEnd$i"]))
                val ip = Validators.ipv4ToLong(norm(values["vlanIp$i"]))
                val mask = Validators.ipv4ToLong(norm(values["vlanNetMask$i"]))
                if (begin == null || end == null || begin > end) return true
                if (ip != null && mask != null) {
                    val network = ip and mask
                    if (begin and mask != network || end and mask != network) {
                        return true
                    }
                }
                return false
            }
            when {
                // Absent lanMark/supprtList = no VLAN configured yet
                // (panel returns early on lanMark "0"); only a
                // present-but-unparseable value blocks saving, since
                // the payload would silently rewrite it from 0.
                (json != null && ModemClient.present(json, "lanMark") &&
                    lanMark == null) ||
                    (json != null && ModemClient.present(json, "supprtList") &&
                        support == null) ->
                    tr("اطلاعات VLAN از مودم کامل خوانده نشد؛ ذخیره غیرفعال است.")
                count > 16 ->
                    tr("حداکثر ۱۶ VLAN مجاز است.")
                ids.any { it == null || it !in 10..4095 } ->
                    tr("شناسه‌ی هر VLAN باید عددی بین ۱۰ تا ۴۰۹۵ باشد.")
                ids.distinct().size != ids.size ->
                    tr("شناسه‌ی VLANها باید یکتا باشد.")
                (0 until count).any { i ->
                    !Validators.isValidIpv4(norm(values["vlanIp$i"])) ||
                        !isValidNetmask(values["vlanNetMask$i"])
                } -> tr("IP یا ماسک شبکه‌ی یکی از VLANها درست نیست.")
                (0 until count).any { i ->
                    listOf("vlanMainDns", "vlanViceDns").any { key ->
                        val dns = norm(values["$key$i"])
                        dns.isNotEmpty() && !Validators.isValidIpv4(dns)
                    }
                } -> tr("DNS یکی از VLANها درست نیست.")
                (0 until count).any { dhcpProblem(it) } ->
                    tr("بازه‌ی DHCP یکی از VLANها درست نیست؛ شروع و پایان باید داخل همان شبکه و به ترتیب باشند.")
                (0 until count).any { i ->
                    val hours = norm(values["vlanExpireTime$i"])
                        .removeSuffix("h").removeSuffix("H").toIntOrNull()
                    hours == null || hours !in 1..168
                } -> tr("زمان اجاره‌ی هر VLAN باید بین ۱ تا ۱۶۸ ساعت باشد.")
                (0 until count).any { i ->
                    values["ipv6_mode$i"].orEmpty().ifEmpty { "0" } !in
                        listOf("0", "1", "2")
                } -> tr("حالت IPv6 یکی از VLANها معتبر نیست.")
                // Pool bounds are host suffixes on this firmware
                // (capture: "64"/"ffaa"), DNS must be full IPv6.
                (0 until count).any { i ->
                    val start = norm(values["ipv6_startIp$i"])
                    val end = norm(values["ipv6_endIp$i"])
                    (start.isNotEmpty() &&
                        !isIpv6SuffixOrAddress(start)) ||
                        (end.isNotEmpty() &&
                            !isIpv6SuffixOrAddress(end)) ||
                        (start.isNotEmpty() && end.isNotEmpty() &&
                            ipv6RangeReversed(start, end)) ||
                        listOf("ipv6_main_dns", "ipv6_vice_dns").any { key ->
                            val v = norm(values["$key$i"])
                            v.isNotEmpty() && !isValidIpv6Loose(v)
                        }
                } -> tr("یکی از آدرس‌های IPv6 VLAN درست نیست.")
                (0 until count).any { bindProblem(it) } ->
                    tr("پورت‌های متصل یکی از VLANها هگز معتبر نیست یا پورتی خارج از پورت‌های پشتیبانی‌شده دارد.")
                else -> null
            }
        },
        // Mode-correct: bridge judges success truthy, else flag 0.
        successCheck = { result -> vlanSuccess(result, networkMode) },
        buildPayloadFor = { values, count, json ->
            val payload = JSONObject()
            val stringKeys = listOf(
                "vlanIp", "vlanNetMask", "vlanMainDns", "vlanViceDns",
                "vlanIpBegin", "vlanIpEnd", "ipv6_startIp",
                "ipv6_endIp", "ipv6_main_dns", "ipv6_vice_dns"
            )
            for (i in 0 until count) {
                payload.put("vlanId$i", norm(values["vlanId$i"]))
                stringKeys.forEach { key ->
                    payload.put("$key$i", norm(values["$key$i"]))
                }
                payload.put(
                    "ipv6_mode$i",
                    values["ipv6_mode$i"].orEmpty().ifEmpty { "0" }
                )
                // Panel sends vlanDhcpServer as a Number, not "1"/"0".
                payload.put(
                    "vlanDhcpServer$i",
                    if (values["vlanDhcpServer$i"] == "1") 1 else 0
                )
                val hours = norm(values["vlanExpireTime$i"])
                    .removeSuffix("h").removeSuffix("H").toIntOrNull() ?: 24
                payload.put("vlanExpireTime$i", "${hours}h")
                val bind = norm(values["vlanbindPort$i"])
                    .removePrefix("0x").removePrefix("0X")
                if (bind.isEmpty() || bind == "0") payload.put("vlanbindPort$i", 0)
                else payload.put("vlanbindPort$i", bind)
            }
            val low = norm(json?.optString("lanMark"))
                .removePrefix("0x").removePrefix("0X")
                .toLongOrNull(16)?.and(0xFFFFL) ?: 0L
            val mark = if (count == 0) low
            else (((1L shl count) - 1L) shl 16) or low
            payload.put("lanMark", mark.toString(16))
            if (networkMode == "7") {
                payload.put("isRebootFlag", 1)
            }
            payload
        }
    )
}

/** Static routes: cmd 164; checkbox is `valid` (not enableRule). */
@Composable
internal fun RouteCard(client: ModemClient) {
    WifiRulesCard(
        client = client, cmd = 164, title = tr("مسیریابی دستی (Static Route)"),
        fields = listOf(
            RuleField(
                "ifName", tr("رابط"), "WAN",
                options = listOf("WAN" to "WAN", "LAN" to "LAN", "GRE" to "GRE", "PPP" to "PPP")
            ),
            RuleField("ip", tr("IP یا شبکه‌ی مقصد")),
            RuleField("netmask", tr("ماسک شبکه")),
            RuleField("gateway", tr("دروازه (Gateway)"))
        ),
        summary = { rule ->
            "${rule.optString("ifName")} ${rule.optString("ip")}/" +
                "${rule.optString("netmask")} ← ${rule.optString("gateway")}"
        },
        note = tr("هشدار: مسیر اشتباه می‌تواند اینترنت یا دسترسی به پنل را قطع کند."),
        checkboxKey = "valid",
        confirmText = tr("هشدار جدی: مسیرهای دستی روی مودم اعمال می‌شوند؛ مسیر اشتباه اینترنت یا دسترسی به پنل را قطع می‌کند."),
        validateRule = { rule ->
            when {
                norm(rule.optString("ifName")).uppercase() !in
                    listOf("WAN", "LAN", "GRE", "PPP", "APN1", "APN2", "APN3") ->
                    tr("رابط باید WAN یا LAN باشد.")
                !Validators.isValidIpv4(norm(rule.optString("ip"))) ->
                    tr("IP یا شبکه‌ی مقصد درست نیست.")
                !isValidNetmask(rule.optString("netmask")) ->
                    tr("ماسک شبکه درست نیست؛ مثل 255.255.255.0 وارد کن.")
                !Validators.isValidIpv4(norm(rule.optString("gateway"))) ->
                    tr("دروازه (Gateway) درست نیست.")
                else -> null
            }
        },
        validateAll = { rules ->
            val keys = rules.map {
                listOf(
                    norm(it.optString("ifName")).uppercase(),
                    norm(it.optString("ip")),
                    norm(it.optString("netmask")),
                    norm(it.optString("gateway"))
                ).joinToString("|")
            }
            if (keys.distinct().size != keys.size) {
                tr("مسیر تکراری در لیست هست؛ یکی را حذف کن.")
            } else null
        },
        transformRule = { rule ->
            // Recompute netmaskBits from the (possibly edited) netmask and
            // drop the generic enableRule the panel does not use here.
            val bits = norm(rule.optString("netmask")).split(".")
                .sumOf { part ->
                    Integer.bitCount(part.trim().toIntOrNull() ?: 0)
                }
            rule.put("ifName", norm(rule.optString("ifName")).uppercase())
            rule.put("ip", norm(rule.optString("ip")))
            rule.put("netmask", norm(rule.optString("netmask")))
            rule.put("gateway", norm(rule.optString("gateway")))
            rule.remove("enableRule")
            rule.put("valid", checkboxValueOrDefault(rule.opt("valid")))
            rule.put("netmaskBits", bits)
            rule
        }
    )
}

/** Smart temperature control: cmd 372. */
@Composable
internal fun TemperatureCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "کنترل هوشمند دما",
            cmd = 372,
            fields = listOf(
                ch(
                    "warmSwitch", "حالت کنترل دما",
                    "0" to "بسته (Close)", "1" to "همیشه باز (Always Open)", "2" to "کنترل هوشمند (Intelligent Control)"
                ),
                nm("warmValue", "دمای هدف (۵۰ تا ۹۰ درجه)", "60"),
                ro("windSpeed", "سرعت فن (خواندنی)"),
                ro("fanSpeedStatus", "وضعیت فن (خواندنی)")
            ),
            note = "دمای هدف فقط در حالت هوشمند اثر دارد؛ اگر مودم آن را نفرستد مقدار پیش‌فرض پنل (۶۰) نشان داده می‌شود. در حالت‌های دیگر پنل ۶۰ می‌فرستد."
        ),
        // Absent warmSwitch reads as Close (panel default), not error.
        requiredKeys = emptySet(),
        postLoad = { values, _ ->
            if (values["warmSwitch"].orEmpty().isEmpty()) {
                values["warmSwitch"] = "0"
            }
        },
        validator = { values ->
            if (values["warmSwitch"] == "2")
                wifiRangeError(values, "warmValue", "دمای هدف", 50..90)
            else null
        },
        successCheck = { result ->
            val json = wifiStrictBase(result)
            json != null && json.has("message") &&
                json.opt("message")?.toString()?.trim() in setOf("", "0")
        },
        buildPayload = { values, _ ->
            JSONObject()
                .put(
                    "warmSwitch",
                    values["warmSwitch"].orEmpty().ifEmpty { "0" }
                )
                .put(
                    "warmValue",
                    if (values["warmSwitch"] == "2")
                        norm(values["warmValue"]).ifEmpty { "60" }
                    else "60"
                )
        }
    )
}

/**
 * Voice basic (cmd 295) save gate vs omitted fields: only the
 * active section is sent. A dependent the modem did not send
 * and the user left blank is omitted from the payload (stored
 * value preserved), never written back as an invented blank/
 * default; enabling a sub-section (VoIP/proxy/alternate/VoLTE)
 * without its required dependents loaded or entered blocks.
 */
internal fun voiceBasicProblem(
    values: Map<String, String>,
    loaded: JSONObject?
): String? {
    fun absentBlank(key: String): Boolean =
        (loaded == null || !ModemClient.present(loaded, key)) &&
            values[key].orEmpty().isBlank()
    val auto = values["voiceAutoSw"] == "1"
    val sipActive = auto || values["voiceType"] == "1"
    val volteActive = (auto || values["voiceType"] == "0") &&
        values["volteSw"] == "1"
    return when {
        values["voiceType"] !in listOf("0", "1") ->
            tr("نوع صدا از مودم خوانده نشد؛ اول «خواندن دوباره» را بزن.")
        sipActive && values["voipSw"] == "1" &&
            listOf("regAccount", "regAddress", "regDomain")
                .any { absentBlank(it) } ->
            tr("برای VoIP حساب ثبت و آدرس/دامنه‌ی سرور معتبر لازم است.")
        sipActive && values["proxySw"] == "1" &&
            listOf("proxyAddress", "proxyPort").any { absentBlank(it) } ->
            tr("بعضی فیلدهای این بخش از مودم خوانده نشد؛ روشن ذخیره‌کردنش ممکن است تنظیمات ذخیره‌شده را پاک کند. فقط خاموش‌کردن مجاز است؛ اول «خواندن دوباره» را بزن.")
        sipActive && values["altServerSw"] == "1" &&
            listOf(
                "altRegAddress", "altRegPort", "altRegDomain",
                "altDomainPort", "altProxyAddress", "altProxyPort"
            ).any { absentBlank(it) } ->
            tr("بعضی فیلدهای این بخش از مودم خوانده نشد؛ روشن ذخیره‌کردنش ممکن است تنظیمات ذخیره‌شده را پاک کند. فقط خاموش‌کردن مجاز است؛ اول «خواندن دوباره» را بزن.")
        volteActive && listOf("pdpType", "ims").any { absentBlank(it) } ->
            tr("بعضی فیلدهای این بخش از مودم خوانده نشد؛ روشن ذخیره‌کردنش ممکن است تنظیمات ذخیره‌شده را پاک کند. فقط خاموش‌کردن مجاز است؛ اول «خواندن دوباره» را بزن.")
        else -> null
    }
}

/** Voice basic payload: active section only, omissions preserved. */
internal fun voiceBasicPayload(
    values: Map<String, String>,
    loaded: JSONObject?
): JSONObject {
    fun present(key: String): Boolean =
        loaded != null && ModemClient.present(loaded, key)
    fun include(key: String): Boolean =
        present(key) || values[key].orEmpty().isNotBlank()
    val auto = values["voiceAutoSw"] == "1"
    val payload = JSONObject()
        .put("voiceType", values["voiceType"].orEmpty())
        .put("voiceAutoSw", if (auto) "1" else "0")
    if (include("volteSw") || values["volteSw"] == "1") {
        payload.put("volteSw", sw01(values["volteSw"]))
    }
    if (present("callWaitSw") || values["callWaitSw"] == "1") {
        payload.put("callWaitSw", sw01(values["callWaitSw"]))
    }
    if (auto || values["voiceType"] == "1") {
        listOf(
            "voipSw", "authName", "phoneName", "regAccount",
            "regAddress", "regPort", "regDomain", "domainPort",
            "proxySw", "altServerSw"
        ).forEach { key ->
            if (include(key) ||
                (key in listOf("voipSw", "proxySw", "altServerSw") &&
                    values[key] == "1")
            ) {
                payload.put(
                    key,
                    if (key in listOf("voipSw", "proxySw", "altServerSw")) {
                        sw01(values[key])
                    } else {
                        normForKey(key, values[key])
                    }
                )
            }
        }
        if (present("regPassword") ||
            values["regPassword"].orEmpty().isNotEmpty()
        ) {
            payload.put("regPassword", values["regPassword"].orEmpty())
        }
        if (values["proxySw"] == "1") {
            if (include("proxyAddress")) {
                payload.put("proxyAddress", norm(values["proxyAddress"]))
            }
            if (include("proxyPort")) {
                payload.put("proxyPort", norm(values["proxyPort"]))
            }
        }
        if (values["altServerSw"] == "1") {
            listOf(
                "altRegAddress", "altRegPort", "altRegDomain",
                "altDomainPort", "altProxyAddress", "altProxyPort"
            ).forEach { key ->
                if (include(key)) {
                    payload.put(key, normForKey(key, values[key]))
                }
            }
        }
    }
    if ((auto || values["voiceType"] == "0") &&
        values["volteSw"] == "1"
    ) {
        if (include("pdpType")) {
            payload.put(
                "pdpType",
                values["pdpType"].orEmpty()
                    .let { if (it == "IPV4") "IP" else it }
            )
        }
        if (include("ims")) {
            payload.put("ims", norm(values["ims"]))
        }
    }
    return payload
}

/** Voice: cmd 295 basic, 294 advance, 297 VoIP advanced. */
@Composable
internal fun VoiceCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "صدا — پایه (VoLTE/SIP)",
            cmd = 295,
            fields = listOf(
                ch("voiceType", "نوع صدا", "0" to "VoLTE", "1" to "VoIP"),
                sw("voiceAutoSw", "انتخاب خودکار نوع صدا"),
                sw("volteSw", "VoLTE فعال باشد"),
                ch(
                    "pdpType", "نوع PDP برای VoLTE",
                    "IP" to "IPv4", "IPV6" to "IPv6", "IPV4V6" to "IPv4+IPv6"
                ),
                tx("ims", "IMS"),
                sw("voipSw", "VoIP فعال باشد"),
                tx("authName", "نام احراز هویت SIP"),
                tx("phoneName", "نام تلفن"),
                tx("regAccount", "حساب ثبت SIP"),
                pw("regPassword", "رمز ثبت SIP"),
                tx("regAddress", "آدرس سرور ثبت"),
                nm("regPort", "پورت ثبت"),
                tx("regDomain", "دامنه‌ی ثبت"),
                nm("domainPort", "پورت دامنه"),
                sw("proxySw", "پروکسی SIP"),
                tx("proxyAddress", "آدرس پروکسی"),
                nm("proxyPort", "پورت پروکسی"),
                sw("altServerSw", "سرور جایگزین"),
                tx("altRegAddress", "آدرس ثبت جایگزین"),
                nm("altRegPort", "پورت ثبت جایگزین"),
                tx("altRegDomain", "دامنه‌ی جایگزین"),
                nm("altDomainPort", "پورت دامنه‌ی جایگزین"),
                tx("altProxyAddress", "آدرس پروکسی جایگزین"),
                nm("altProxyPort", "پورت پروکسی جایگزین"),
                ro("voipRegStatus", "وضعیت ثبت VoIP"),
                ro("voipAuthStatus", "وضعیت احراز VoIP"),
                ro("volteRegStatus", "وضعیت ثبت VoLTE"),
                sw("callWaitSw", "انتظار تماس (Call Waiting)"),
                ro("voipVersion", "نسخه‌ی VoIP (خواندنی)")
            ),
            note = tr("اگر تلفن ثابت به مودم وصل نیست این بخش را دست نزن؛ ") + tr("تنظیم اشتباه تماس صوتی را قطع می‌کند.")
        ),
        confirmText = tr("هشدار: تنظیم صدا روی مودم اعمال می‌شود؛ تنظیم اشتباه تماس VoLTE/VoIP را قطع می‌کند."),
        // Only core switches must load; omitted dependents are
        // preserved by omission and enabling a sub-section
        // without them blocks (voiceBasicProblem).
        requiredKeys = setOf("voiceType", "voiceAutoSw"),
        validatorWithLoaded = { values, loaded ->
            voiceBasicProblem(values, loaded)
        },
        validator = { values ->
            val sipActive = values["voiceAutoSw"] == "1" ||
                values["voiceType"] == "1"
            when {
                !sipActive -> null
                else -> wifiRangeError(values, "regPort", "پورت ثبت", 1..65535, false)
                    ?: wifiRangeError(values, "domainPort", "پورت دامنه", 1..65535, false)
                    ?: if (values["proxySw"] == "1") {
                        wifiRangeError(values, "proxyPort", "پورت پروکسی", 1..65535, false)
                    } else null
                    ?: if (values["altServerSw"] == "1") {
                        wifiRangeError(values, "altRegPort", "پورت ثبت جایگزین", 1..65535, false)
                            ?: wifiRangeError(values, "altDomainPort", "پورت دامنه‌ی جایگزین", 1..65535, false)
                            ?: wifiRangeError(values, "altProxyPort", "پورت پروکسی جایگزین", 1..65535, false)
                    } else null
                    ?: if (values["voipSw"] == "1" &&
                        (values["regAccount"].orEmpty().isBlank() ||
                            !Validators.isValidHost(norm(values["regAddress"])) ||
                            !Validators.isValidHost(norm(values["regDomain"])))
                    ) tr("برای VoIP حساب ثبت و آدرس/دامنه‌ی سرور معتبر لازم است.")
                    else null
            }
        },
        successCheck = { wifiErrorCodeZero(it) },
        buildPayload = { values, loaded ->
            voiceBasicPayload(values, loaded)
        }
    )
    WifiFormCard(
        client,
        FormSpec(
            title = "صدا — پیشرفته",
            cmd = 294,
            fields = listOf(
                sw("digtiSw", "قانون شماره‌گیری فعال باشد"),
                tx("digitRules", "قانون‌های شماره‌گیری"),
                ch(
                    "slicTxGain", "بهره‌ی ارسال صدا",
                    "2" to "بیشترین", "1" to "زیاد", "0" to "معمولی",
                    "-1" to "کم", "-2" to "کمترین"
                ),
                ch(
                    "slicRxGain", "بهره‌ی دریافت صدا",
                    "2" to "بیشترین", "1" to "زیاد", "0" to "معمولی",
                    "-1" to "کم", "-2" to "کمترین"
                ),
                nm("dialDelay", "تأخیر شماره‌گیری (ثانیه، ۳ تا ۱۰)"),
                sw("polaritySw", "وارونگی قطبیت"),
                tx("hotLine", "شماره‌ی خط مستقیم (Hot Line)")
            ),
            getExtra = JSONObject().put("method", "GET")
        ),
        confirmText = tr("هشدار: تنظیم پیشرفته‌ی صدا اعمال می‌شود؛ قانون شماره‌گیری یا خط مستقیم اشتباه تماس را مختل می‌کند."),
        requiredKeys = setOf("digtiSw"),
        validatorWithLoaded = { values, loaded ->
            fun absentBlank(key: String): Boolean =
                (loaded == null || !ModemClient.present(loaded, key)) &&
                    values[key].orEmpty().isBlank()
            when {
                listOf("slicTxGain", "slicRxGain", "dialDelay")
                    .any { absentBlank(it) } ->
                    tr("بعضی فیلدهای این بخش از مودم خوانده نشد؛ روشن ذخیره‌کردنش ممکن است تنظیمات ذخیره‌شده را پاک کند. فقط خاموش‌کردن مجاز است؛ اول «خواندن دوباره» را بزن.")
                values["digtiSw"] == "1" && absentBlank("digitRules") ->
                    tr("بعضی فیلدهای این بخش از مودم خوانده نشد؛ روشن ذخیره‌کردنش ممکن است تنظیمات ذخیره‌شده را پاک کند. فقط خاموش‌کردن مجاز است؛ اول «خواندن دوباره» را بزن.")
                else -> null
            }
        },
        validator = { values ->
            wifiRangeError(values, "dialDelay", "تأخیر شماره‌گیری", 3..10, false)
                ?: if (norm(values["hotLine"]).isNotEmpty() &&
                    !norm(values["hotLine"]).matches(Regex("[+0-9*#]{1,32}"))
                ) tr("شماره‌ی خط مستقیم معتبر نیست.") else null
        },
        successCheck = { wifiErrorCodeZero(it) },
        buildPayload = { values, loaded ->
            val payload = JSONObject()
            listOf(
                "digtiSw", "slicTxGain", "slicRxGain", "dialDelay",
                "hotLine", "polaritySw"
            ).forEach { key ->
                val present = loaded != null &&
                    ModemClient.present(loaded, key)
                if (present || values[key].orEmpty().isNotBlank() ||
                    key in listOf("digtiSw", "polaritySw") &&
                    values[key] == "1"
                ) {
                    payload.put(
                        key,
                        if (key in listOf("digtiSw", "polaritySw")) {
                            sw01(values[key])
                        } else {
                            norm(values[key])
                        }
                    )
                }
            }
            if (values["digtiSw"] == "1" &&
                ((loaded != null &&
                    ModemClient.present(loaded, "digitRules")) ||
                    values["digitRules"].orEmpty().isNotBlank())
            ) {
                payload.put("digitRules", norm(values["digitRules"]))
            }
            payload
        }
    )
    WifiFormCard(
        client,
        FormSpec(
            title = "VoIP — پیشرفته",
            cmd = 297,
            fields = listOf(
                ch(
                    "parckLabel", "PRACK",
                    "0" to "خاموش", "1" to "پشتیبانی", "2" to "الزامی"
                ),
                sw("srvSw", "SRV"),
                sw("sessionTimerSw", "تایمر جلسه"),
                sw("hashSw", "Hash"),
                sw("udpInfoSw", "اطلاعات UDP"),
                sw("routeInfoSw", "اطلاعات مسیر"),
                sw("noReinviteSw", "بدون Re-INVITE"),
                sw("authHeaderSw", "هدر احراز هویت"),
                sw("removeHeaderSw", "حذف هدر"),
                sw("rtpSw", "RTP"),
                sw("sdpSw", "SDP"),
                nm("rtpPortStart", "شروع بازه‌ی پورت RTP"),
                nm("rtpPortEnd", "پایان بازه‌ی پورت RTP"),
                nm("altRtpPortStart", "شروع RTP جایگزین"),
                nm("altRtpPortEnd", "پایان RTP جایگزین"),
                ch(
                    "dtmfMode", "حالت DTMF",
                    "1" to "RFC2833", "0" to "PCM", "2" to "SIP Info", "9" to "هیچ‌کدام"
                ),
                nm("sipTos", "TOS سیگنالینگ SIP (۰ تا ۲۵۵)"),
                nm("rtpTos", "TOS صدا RTP (۰ تا ۲۵۵)"),
                nm("expireDuration", "مدت انقضا (۱۸۰ تا ۶۵۵۳۵)"),
                nm("sessionDuration", "مدت جلسه (۱۰۰ تا ۳۶۰۰)"),
                nm("minSe", "حداقل SE (۹۰ تا ۱۸۰۰)"),
                ch(
                    "firstCompression", "کدک اول",
                    "1" to "G.711ALaw", "0" to "G.711MuLaw", "2" to "G.729"
                ),
                ch(
                    "secondCompression", "کدک دوم",
                    "1" to "G.711ALaw", "0" to "G.711MuLaw", "2" to "G.729"
                ),
                ch(
                    "thridCompression", "کدک سوم",
                    "1" to "G.711ALaw", "0" to "G.711MuLaw", "2" to "G.729"
                ),
                sw("cancellationSw", "حذف پژواک"),
                sw("vadSw", "تشخیص سکوت (VAD)")
            ),
            note = "سه کدک باید با هم فرق داشته باشند."
        ),
        confirmText = tr("هشدار: تنظیم پیشرفته‌ی VoIP اعمال می‌شود؛ بازه‌ی پورت یا کدک اشتباه صدای تماس را قطع می‌کند."),
        validator = { values ->
            val codecs = listOf(
                values["firstCompression"], values["secondCompression"],
                values["thridCompression"]
            )
            fun rtpProblem(startKey: String, endKey: String): String? {
                val start = normInt(values[startKey])
                val end = normInt(values[endKey])
                if (start == null && end == null) return null
                return if (start == null || end == null ||
                    start !in 1025..65535 || end !in 1025..65535 || start > end
                ) tr("بازه‌ی پورت RTP باید بین ۱۰۲۵ تا ۶۵۵۳۵ و شروع کوچک‌تر از پایان باشد.")
                else null
            }
            when {
                codecs.any { it.isNullOrEmpty() } ||
                    codecs.distinct().size != 3 ->
                    tr("سه کدک باید با هم فرق داشته باشند.")
                else -> rtpProblem("rtpPortStart", "rtpPortEnd")
                    ?: rtpProblem("altRtpPortStart", "altRtpPortEnd")
                    ?: wifiRangeError(values, "sipTos", "TOS سیگنالینگ SIP", 0..255, false)
                    ?: wifiRangeError(values, "rtpTos", "TOS صدا RTP", 0..255, false)
                    ?: wifiRangeError(values, "expireDuration", "مدت انقضا", 180..65535, false)
                    ?: wifiRangeError(values, "sessionDuration", "مدت جلسه", 100..3600, false)
                    ?: wifiRangeError(values, "minSe", "حداقل SE", 90..1800, false)
            }
        },
        successCheck = { wifiErrorCodeZero(it) }
    )
}

/** TR-069 remote management: cmd 212. */
@Composable
internal fun Tr069Card(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "مدیریت از راه دور TR-069",
            cmd = 212,
            omitWhenSwitchOff = "enabled",
            fields = listOf(
                sw("enabled", "TR-069 فعال باشد"),
                tx("url", "آدرس سرور ACS"),
                sw("noticeEnabled", "اطلاع‌رسانی دوره‌ای"),
                nm("noticeInterval", "فاصله‌ی اطلاع‌رسانی (ثانیه)"),
                sw("acsAuthEnabled", "احراز هویت ACS"),
                tx("userName", "نام کاربری ACS"),
                pw("passwd", "رمز ACS"),
                sw("cpeAuthEnabled", "احراز هویت اتصال برگشتی"),
                tx("linkUserName", "نام کاربری اتصال"),
                pw("linkPasswd", "رمز اتصال"),
                nm("connectionRequestPort", "پورت درخواست اتصال"),
                ro("tr069_connect_status", "وضعیت اتصال (۱۰۰=متصل)"),
                ro("tr069_auth_type", "نوع احراز هویت"),
                tx("apn", "APN مدیریت از راه دور"),
                sw("autoUpdate", "به‌روزرسانی خودکار از ACS"),
                sw("needCa", "نیاز به گواهی CA"),
                tx("caFile", "فایل گواهی CA"),
                pw("caPwd", "رمز گواهی CA"),
                ro("tr069_version", "نسخه‌ی TR-069 (خواندنی)"),
                ro("editDisabled", "قفل ویرایش (خواندنی)")
            ),
            getExtra = JSONObject().put("methods", "GET"),
            note = tr("این بخش برای اپراتور است؛ فعال‌کردنش به سرور ناشناس یعنی ") + tr("دسترسی از راه دور به مودم تو.")
        ),
        confirmText = tr("هشدار جدی: TR-069 به سرور ACS دسترسی مدیریتی از راه دور به مودم می‌دهد؛ فقط سرور رسمی اپراتور را وارد کن."),
        // Only the switch must load: when the modem omits dependent
        // fields, turning TR-069 off stays allowed (only the switch
        // is posted), but saving it on is blocked so omitted
        // credentials are never written back as empty.
        requiredKeys = setOf("enabled"),
        onRequiredKeys = setOf(
            "url", "noticeEnabled", "noticeInterval",
            "acsAuthEnabled", "userName", "passwd",
            "cpeAuthEnabled", "linkUserName", "linkPasswd",
            "connectionRequestPort"
        ),
        validator = { values ->
            fun lenProblem(
                key: String, label: String, range: IntRange, active: Boolean
            ): String? {
                if (!active) return null
                val length = values[key].orEmpty().length
                return if (length !in range) {
                    tr("%s باید بین %s تا %s حرف باشد.")
                        .format(tr(label), range.first, range.last)
                } else null
            }
            val on = values["enabled"] == "1"
            if (!on) null
            else wifiRangeError(values, "noticeInterval", "فاصله‌ی اطلاع‌رسانی", 30..604800, on && values["noticeEnabled"] == "1")
                ?: wifiRangeError(values, "connectionRequestPort", "پورت درخواست اتصال", 1025..65535, false)
                ?: if (on && !values["url"].orEmpty().trim()
                        .matches(Regex("https?://[^\\s]+"))
                ) tr("آدرس سرور ACS باید با http:// یا https:// شروع شود.")
                else lenProblem("userName", "نام کاربری ACS", 2..63, on && values["acsAuthEnabled"] == "1")
                ?: lenProblem("passwd", "رمز ACS", 3..63, on && values["acsAuthEnabled"] == "1")
                ?: lenProblem("linkUserName", "نام کاربری اتصال", 2..63, on && values["cpeAuthEnabled"] == "1")
                ?: lenProblem("linkPasswd", "رمز اتصال", 3..63, on && values["cpeAuthEnabled"] == "1")
        }
    )
}

/** TR-369 (USP) remote management: cmd 482. */
@Composable
internal fun Tr369Card(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "مدیریت از راه دور TR-369",
            cmd = 482,
            omitWhenSwitchOff = "enabled",
            fields = listOf(
                sw("enabled", "TR-369 فعال باشد"),
                chd(
                    "mtp", "پروتکل انتقال",
                    "MQTT" to "MQTT", "CoAP" to "CoAP",
                    "STOMP" to "STOMP", "WebSocket" to "WebSocket"
                ),
                tx("url", "آدرس سرور"),
                nm("port", "پورت"),
                chd(
                    "version", "نسخه",
                    "3.1" to "3.1", "3.1.1" to "3.1.1", "5.0" to "5.0"
                ),
                tx("loginName", "نام کاربری"),
                pw("loginPsw", "رمز"),
                chd(
                    "transProto", "پروتکل اتصال",
                    "TCP/IP" to "TCP/IP", "TLS" to "TLS",
                    "WebSocket" to "WebSocket", "WebSocketTLS" to "WebSocket TLS"
                ),
                tx("endPointID", "شناسه‌ی نقطه‌ی پایانی"),
                tx("subscriTopic", "موضوع اشتراک (Subscribe)"),
                chd(
                    "subscriTopicFormat", "قالب موضوع اشتراک",
                    "TOPIC" to "TOPIC", "TOPIC-SN" to "TOPIC-SN"
                ),
                tx("publishTopic", "موضوع انتشار (Publish)"),
                chd(
                    "publishTopicFormat", "قالب موضوع انتشار",
                    "TOPIC" to "TOPIC", "TOPIC-SN" to "TOPIC-SN"
                )
            ),
            getExtra = JSONObject().put("methods", "GET"),
            note = "این بخش برای اپراتور است؛ به سرور ناشناس وصلش نکن."
        ),
        confirmText = tr("هشدار جدی: TR-369 به سرور USP دسترسی مدیریتی از راه دور به مودم می‌دهد؛ فقط سرور رسمی اپراتور را وارد کن."),
        // Dependent fields absent: turn-off allowed, save-on blocked.
        requiredKeys = setOf("enabled"),
        onRequiredKeys = setOf(
            "mtp", "url", "port", "version", "loginName", "loginPsw",
            "transProto", "endPointID", "subscriTopic",
            "subscriTopicFormat", "publishTopic", "publishTopicFormat"
        ),
        validator = { values ->
            val on = values["enabled"] == "1"
            if (!on) null
            else if (values["mtp"] !in setOf("MQTT", "CoAP", "STOMP", "WebSocket") ||
                values["version"] !in setOf("3.1", "3.1.1", "5.0") ||
                values["transProto"] !in
                setOf("TCP/IP", "TLS", "WebSocket", "WebSocketTLS") ||
                values["subscriTopicFormat"] !in setOf("TOPIC", "TOPIC-SN") ||
                values["publishTopicFormat"] !in setOf("TOPIC", "TOPIC-SN")
            ) tr("گزینه‌های TR-369 درست نیستند؛ فرم را دوباره بخوان.")
            else wifiRangeError(values, "port", "پورت", 1025..65535, on)
                ?: if (on && (values["url"].orEmpty().trim().isEmpty() ||
                        values["url"].orEmpty().trim().any { it.isWhitespace() } ||
                        values["endPointID"].orEmpty().isBlank() ||
                        values["loginName"].orEmpty().isBlank())
                ) tr("برای TR-369 آدرس سرور، نام کاربری و شناسه‌ی نقطه‌ی پایانی لازم است.")
                else if (on && (values["subscriTopic"].orEmpty().length > 256 ||
                        values["publishTopic"].orEmpty().length > 256)
                ) tr("موضوع‌های TR-369 بیش از حد طولانی‌اند.")
                else null
        }
    )
}

/** Exclusive/captive portal: cmd 468. */
@Composable
internal fun PortalCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "پورتال اختصاصی (Captive Portal)",
            cmd = 468,
            omitWhenSwitchOff = "protalSw",
            fields = listOf(
                sw("protalSw", "پورتال فعال باشد"),
                nm("heartTime", "فاصله‌ی ضربان (ثانیه، ۶۰ تا ۳۶۰۰)"),
                nm("portalPort", "پورت پورتال"),
                tx("serverHostname", "نام میزبان سرور"),
                nm("serverHttpPort", "پورت HTTP سرور"),
                nm("serverSslPort", "پورت SSL سرور"),
                tx("fragmentLogin", "بخش ورود (Login)"),
                tx("fragmentPortal", "بخش پورتال"),
                tx("fragmentPing", "بخش Ping"),
                tx("fragmentAuth", "بخش احراز هویت"),
                tx("fragmentPath", "مسیر"),
                tx("whiteList", "لیست سفید (با ; جدا کن)")
            ),
            note = tr("هشدار: پورتال اشتباه می‌تواند اینترنت همه‌ی دستگاه‌ها را ") + tr("پشت صفحه‌ی ورود گیر بیندازد.")
        ),
        confirmText = tr("هشدار جدی: پورتال اختصاصی اینترنت همه‌ی دستگاه‌ها را پشت صفحه‌ی ورود می‌برد؛ تنظیم اشتباه اتصال را برای همه قطع می‌کند."),
        // Panel may omit every portal field while it is off.
        requiredKeys = setOf("protalSw"),
        validator = { values ->
            if (values["protalSw"] != "1") null
            else wifiRangeError(values, "heartTime", "فاصله‌ی ضربان", 60..3600)
                ?: wifiRangeError(values, "portalPort", "پورت پورتال", 1..65535)
                ?: wifiRangeError(values, "serverHttpPort", "پورت HTTP سرور", 1..65535)
                ?: wifiRangeError(values, "serverSslPort", "پورت SSL سرور", 1..65535)
                ?: if (!Validators.isValidHost(norm(values["serverHostname"])))
                    tr("نام میزبان سرور پورتال معتبر نیست.")
                else if (listOf(
                        "fragmentLogin", "fragmentPortal",
                        "fragmentPing", "fragmentAuth"
                    ).any {
                        norm(values[it]).length !in 1..32
                    }
                ) tr("هر بخش پورتال باید بین ۱ تا ۳۲ حرف باشد.")
                else if (norm(values["fragmentPath"]).length !in 1..128)
                    tr("مسیر پورتال باید بین ۱ تا ۱۲۸ حرف باشد.")
                else if (norm(values["whiteList"]).length > 127)
                    tr("لیست سفید حداکثر ۱۲۷ حرف باشد.") else null
        },
        buildPayload = { values, _ ->
            val payload = JSONObject()
                .put("protalSw", if (values["protalSw"] == "1") "1" else "0")
            if (values["protalSw"] == "1") {
                listOf(
                    "heartTime", "portalPort", "serverHostname",
                    "serverHttpPort", "serverSslPort", "fragmentLogin",
                    "fragmentPortal", "fragmentPing", "fragmentAuth",
                    "fragmentPath", "whiteList"
                ).forEach { payload.put(it, normForKey(it, values[it])) }
            }
            payload
        }
    )
}

/** Auto sleep: cmd 371. */
@Composable
internal fun AutoSleepCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "خواب خودکار مودم",
            cmd = 371,
            disconnectRisk = true,
            fields = listOf(
                ch(
                    "sleepTime", "خواب بعد از بی‌کاری",
                    "5" to "۵ دقیقه", "10" to "۱۰ دقیقه", "30" to "۳۰ دقیقه",
                    "60" to "۱ ساعت", "120" to "۲ ساعت", "0" to "هرگز"
                )
            ),
            getExtra = JSONObject().put("method", "GET"),
            note = "خواب مودم ممکن است اتصال بازی و دانلود را قطع کند."
        ),
        successCheck = { wifiSuccessTruthy(it) }
    )
}

/** SNMP: cmd 344. */
@Composable
internal fun SnmpCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "SNMP",
            cmd = 344,
            omitWhenSwitchOff = "enable",
            fields = listOf(
                sw("enable", "SNMP فعال باشد"),
                nm("port", "پورت"),
                pw("readCommunity", "Community خواندن"),
                pw("writeCommunity", "Community نوشتن"),
                tx("trapIp", "IP مقصد Trap"),
                nm("trapPort", "پورت Trap"),
                tx("authUsername", "نام کاربری احراز هویت"),
                chd(
                    "authType", "نوع احراز هویت",
                    "None" to "هیچ‌کدام", "MD5" to "MD5", "SHA" to "SHA",
                    "SHA-224" to "SHA-224", "SHA-256" to "SHA-256",
                    "SHA-384" to "SHA-384", "SHA-512" to "SHA-512"
                ),
                pw("authPass", "رمز احراز هویت"),
                chd(
                    "privType", "نوع رمزنگاری",
                    "None" to "هیچ‌کدام", "DES" to "DES", "AES-128" to "AES-128",
                    "AES-192" to "AES-192", "AES-256" to "AES-256"
                ),
                pw("privPass", "رمز رمزنگاری")
            ),
            getExtra = JSONObject().put("methods", "GET"),
            postExtra = JSONObject().put("success", true),
            note = tr("SNMP بدون رمز قوی یعنی اطلاعات مودم برای شبکه‌ی محلی خواناست؛ ") + tr("اگر لازمش نداری خاموش بماند.")
        ),
        confirmText = tr("هشدار: SNMP اطلاعات و کنترل مودم را روی شبکه‌ی محلی عرضه می‌کند؛ Community و رمز قوی بگذار یا خاموشش نگه دار."),
        // Dependent fields absent: turn-off allowed, save-on blocked.
        requiredKeys = setOf("enable"),
        onRequiredKeys = setOf(
            "port", "readCommunity", "writeCommunity", "trapIp",
            "trapPort", "authUsername", "authType", "authPass",
            "privType", "privPass"
        ),
        validator = { values ->
            val on = values["enable"] == "1"
            val auth = values["authType"].orEmpty()
            val priv = values["privType"].orEmpty()
            when {
                // Turning SNMP off is never blocked by dependents.
                !on -> null
                auth !in setOf(
                    "None", "MD5", "SHA", "SHA-224", "SHA-256",
                    "SHA-384", "SHA-512"
                ) || priv !in setOf(
                    "None", "DES", "AES", "AES-128", "AES-192", "AES-256"
                ) -> tr("گزینه‌های SNMP درست نیستند؛ فرم را دوباره بخوان.")
                priv != "None" && auth == "None" ->
                    tr("رمزنگاری SNMP بدون احراز هویت ممکن نیست.")
                on && (values["readCommunity"].orEmpty().length < 5 ||
                    values["writeCommunity"].orEmpty().length < 5) ->
                    tr("Community خواندن و نوشتن SNMP دست‌کم ۵ حرف باشد.")
                on && norm(values["trapIp"]).isNotEmpty() &&
                    !Validators.isValidIpv4(norm(values["trapIp"])) ->
                    tr("IP مقصد Trap درست نیست.")
                on && auth != "None" &&
                    (values["authUsername"].orEmpty().length !in 5..32 ||
                        values["authPass"].orEmpty().length < 8) ->
                    tr("نام کاربری SNMP باید ۵ تا ۳۲ حرف و رمز احراز هویت دست‌کم ۸ حرف باشد.")
                on && priv != "None" &&
                    values["privPass"].orEmpty().length < 8 ->
                    tr("رمز رمزنگاری SNMP دست‌کم ۸ حرف باشد.")
                else -> wifiRangeError(values, "port", "پورت", 1..65535, on)
                    ?: wifiRangeError(values, "trapPort", "پورت Trap", 1..65535, false)
            }
        }
    )
}

/** Exchange/platform integrations: cmds 257/271/339/252/299. */
@Composable
internal fun ExchangeCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "پلتفرم DM",
            cmd = 257,
            getExtra = JSONObject().put("methods", "GET"),
            fields = listOf(sw("dm", "DM فعال باشد"))
        )
    )
    WifiFormCard(
        client,
        FormSpec(
            title = "پلتفرم Telecom DM",
            cmd = 271,
            getExtra = JSONObject().put("methods", "GET"),
            fields = listOf(
                tx("receiveAdd", "آدرس دریافت"),
                tx("simCenterAdd", "آدرس مرکز پیامک")
            )
        ),
        validator = { values ->
            fun phoneProblem(key: String, required: Boolean): String? {
                val value = norm(values[key])
                return if ((required && value.isEmpty()) ||
                    value.length > 64 ||
                    (value.isNotEmpty() &&
                        !value.matches(Regex("[+0-9*#]+")))
                ) tr("شماره/آدرس Telecom DM معتبر نیست؛ فقط رقم و + و * و # مجاز است.")
                else null
            }
            phoneProblem("simCenterAdd", true)
                ?: phoneProblem("receiveAdd", false)
        },
        buildPayload = { values, _ ->
            JSONObject()
                .put("receiveAdd", norm(values["receiveAdd"]))
                .put("simCenterAdd", norm(values["simCenterAdd"]))
        }
    )
    WifiFormCard(
        client,
        FormSpec(
            title = "پلتفرم LinkDM",
            cmd = 339,
            getExtra = JSONObject().put("methods", "GET"),
            fields = listOf(
                sw("dmp", "LinkDM فعال باشد"),
                nm("interval", "فاصله‌ی گزارش (ثانیه، ۳۰ تا ۸۶۴۰۰)")
            )
        ),
        requiredKeys = setOf("dmp"),
        validator = { values ->
            if (values["dmp"] == "1")
                wifiRangeError(values, "interval", "فاصله‌ی گزارش", 30..86400)
            else null
        },
        buildPayload = { values, _ ->
            val payload = JSONObject()
                .put("dmp", if (values["dmp"] == "1") "1" else "0")
            if (values["dmp"] == "1") {
                payload.put("interval", norm(values["interval"]))
            }
            payload
        }
    )
    WifiFormCard(
        client,
        FormSpec(
            title = "پلتفرم OneNET",
            cmd = 252,
            getExtra = JSONObject().put("methods", "GET"),
            fields = listOf(sw("onenet", "OneNET فعال باشد"))
        )
    )
    WifiFormCard(
        client,
        FormSpec(
            title = "MQTT",
            cmd = 299,
            omitWhenSwitchOff = "mqttSw",
            getExtra = JSONObject().put("methods", "GET"),
            fields = listOf(
                sw("mqttSw", "MQTT فعال باشد"),
                tx("mqttIp", "IP سرور MQTT"),
                nm("mqttPort", "پورت MQTT"),
                tx("mqttUsername", "نام کاربری MQTT"),
                pw("mqttPassword", "رمز MQTT"),
                sw("mqttSubscribeSw", "اشتراک MQTT (Subscribe)"),
                tx("mqttSubscribeTopic", "موضوع اشتراک MQTT"),
                sw("mqttPublishSw", "انتشار MQTT (Publish)"),
                tx("mqttPublishTopic", "موضوع انتشار MQTT"),
                nm("mqttPublishCount", "تعداد انتشار MQTT")
            ),
            note = tr("این پلتفرم‌ها برای مدیریت سازمانی/اپراتوری‌اند؛ ") + tr("به سرور ناشناس وصلشان نکن.")
        ),
        confirmText = tr("هشدار: MQTT مودم را به سرور بیرونی وصل می‌کند؛ فقط سرور سازمانی/اپراتوری مطمئن را وارد کن."),
        requiredKeys = setOf("mqttSw"),
        validator = { values ->
            if (values["mqttSw"] != "1") null
            else wifiRangeError(values, "mqttPort", "پورت MQTT", 1..65535)
                ?: if (!Validators.isValidIpv4(norm(values["mqttIp"])))
                    tr("IP سرور MQTT درست نیست.")
                else if (values["mqttUsername"].orEmpty().length > 32 ||
                    values["mqttPassword"].orEmpty().length > 32)
                    tr("نام کاربری و رمز MQTT حداکثر ۳۲ حرف باشد.")
                else null
        },
        buildPayload = { values, _ ->
            val payload = JSONObject()
                .put("mqttSw", if (values["mqttSw"] == "1") "1" else "0")
            if (values["mqttSw"] == "1") {
                payload.put("mqttIp", norm(values["mqttIp"]))
                payload.put("mqttPort", norm(values["mqttPort"]))
                payload.put("mqttUsername", values["mqttUsername"].orEmpty().trim())
                payload.put("mqttPassword", values["mqttPassword"].orEmpty())
                payload.put(
                    "mqttSubscribeSw",
                    if (values["mqttSubscribeSw"] == "1") "1" else "0"
                )
                payload.put(
                    "mqttSubscribeTopic",
                    values["mqttSubscribeTopic"].orEmpty().trim()
                )
                payload.put(
                    "mqttPublishSw",
                    if (values["mqttPublishSw"] == "1") "1" else "0"
                )
                payload.put(
                    "mqttPublishTopic",
                    values["mqttPublishTopic"].orEmpty().trim()
                )
                payload.put("mqttPublishCount", norm(values["mqttPublishCount"]))
            }
            payload
        }
    )
}

/**
 * IP-passthrough save gate for one path. Turning ON requires a
 * known mode; in standard mode (0) a valid unicast MAC is required
 * (panel checkMac/checkInvalidMac) — an empty/invalid MAC must not
 * silently enable passthrough to nowhere. Compatibility mode (1)
 * needs no MAC. Turning off is never blocked.
 */
internal fun ipPassthroughProblem(
    turningOn: Boolean,
    mode: String?,
    mac: String?
): String? {
    if (!turningOn) return null
    val m = norm(mode).ifEmpty { "0" }
    return when {
        m !in listOf("0", "1") ->
            tr("حالت IP Passthrough از مودم خوانده نشد؛ روشن‌کردنش ممکن نیست. اول «خواندن دوباره» را بزن.")
        m == "0" && !Validators.isValidUnicastMac(norm(mac)) ->
            tr("برای روشن‌کردن IP Passthrough مک‌آدرس معتبر و غیر چندپخشی دستگاه مقصد لازم است.")
        else -> null
    }
}

/** IP passthrough: cmd 251 single + cmd 458 multi (indexed). */
@Composable
internal fun IpPassthroughCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "IP Passthrough",
            cmd = 251,
            disconnectRisk = true,
            omitWhenSwitchOff = "ipPassSwitch",
            fields = listOf(
                sw("ipPassSwitch", "IP Passthrough فعال باشد"),
                ch(
                    "mode", "حالت IP Passthrough",
                    "0" to "استاندارد (با مک‌آدرس)", "1" to "حالت دوم پنل"
                ),
                tx("mac", "مک‌آدرس دستگاه مقصد"),
                ro("curMode", "حالت فعلی شبکه"),
                ro("networkMode", "حالت شبکه‌ی مودم")
            ),
            note = tr("هشدار: در این حالت IP عمومی مستقیم به یک دستگاه می‌رسد و بقیه‌ی دستگاه‌ها و پنل ممکن است از دسترس خارج شوند. فقط وقتی روشنش کن که روتر دومی پشت مودم داری.")
        ),
        confirmText = tr("هشدار جدی: IP Passthrough اینترنت را مستقیم به یک دستگاه می‌دهد و بقیه‌ی دستگاه‌ها و پنل ممکن است از دسترس خارج شوند."),
        requiredKeys = setOf("ipPassSwitch", "mac", "networkMode"),
        validatorWithLoaded = { values, loaded ->
            val on = values["ipPassSwitch"] == "1"
            when {
                // Turning on needs the mobile network mode actually
                // read as "1" — an empty/unknown mode is not a pass.
                on && norm(values["networkMode"]) != "1" ->
                    tr("IP Passthrough فقط در حالت شبکه‌ی سیم‌کارت (موبایل) قابل روشن کردن است.")
                else -> ipPassthroughProblem(
                    on,
                    values["mode"]?.takeIf { it.isNotEmpty() }
                        ?: loaded?.optString("mode"),
                    values["mac"]
                )
            }
        },
        successCheck = { result ->
            val json = wifiStrictBase(result)
            json != null && (
                if (json.has("flag")) {
                    json.opt("flag")?.toString()?.trim() == "0"
                } else {
                    json.has("message") &&
                        json.opt("message")?.toString()?.trim() == ""
                }
                )
        },
        buildPayload = { values, loaded ->
            val on = values["ipPassSwitch"] == "1"
            // Turning off preserves the loaded mode, never a
            // half-edited/invalid dependent value.
            // Panel shows switch+MAC only; loaded mode is preserved.
            val payload = JSONObject()
                .put("ipPassSwitch", if (on) "1" else "0")
            // mode only when the modem actually sent it (panel
            // pageHideCheck(149)); never invent it.
            if (loaded != null && ModemClient.present(loaded, "mode")) {
                payload.put(
                    "mode",
                    if (on) {
                        values["mode"].orEmpty()
                            .ifEmpty { loaded.optString("mode") }
                    } else {
                        loaded.optString("mode")
                    }
                )
            }
            when {
                !on -> payload.put("mac", "")
                norm(values["mac"]).isNotEmpty() -> payload.put(
                    "mac", Validators.normalizeMac(norm(values["mac"]))
                )
            }
            payload
        }
    )
    DynamicIndexedCard(
        client = client, cmd = 458, title = "IP Passthrough چندگانه", requireNonEmptyCount = true,
        note = "هشدار: مثل حالت تکی، اشتباه در این بخش دسترسی به پنل را قطع می‌کند.",
        indexBase = 1, allowAddRemove = false,
        getExtra = JSONObject().put("methods", "GET"),
        counterKey = "multiPassNum",
        confirmText = tr("هشدار جدی: IP Passthrough چندگانه اینترنت را مستقیم به دستگاه‌های انتخابی می‌دهد و پنل ممکن است از دسترس خارج شود."),
        detectCount = { normInt(it?.optString("multiPassNum")) ?: -1 },
        fieldsFor = { i ->
            // Panel multi page shows only the switch per path;
            // loaded mode/MAC are preserved in the payload below.
            listOf(
                sw("ipPassFlag$i", tr("مسیر %s فعال باشد").format(i)),
                ch(
                    "mode$i", tr("حالت مسیر %s").format(i),
                    "0" to "استاندارد (با مک‌آدرس)", "1" to "حالت دوم پنل"
                ),
                tx("ipPassMac$i", tr("مک‌آدرس دستگاه مسیر %s").format(i))
            )
        },
        validatorFor = { values, count, loaded ->
            // Each enabled path needs a known mode and, in standard
            // mode, the loaded MAC must be a valid unicast address;
            // duplicate enabled MACs are rejected too.
            val enabledMacs = mutableListOf<String>()
            var problem: String? = null
            for (i in 1..count) {
                val on = values["ipPassFlag$i"] == "1"
                val mode = values["mode$i"]
                val mac = values["ipPassMac$i"]
                problem = ipPassthroughProblem(on, mode, mac)
                if (problem != null) break
                if (on && norm(mode).ifEmpty { "0" } == "0") {
                    enabledMacs.add(Validators.normalizeMac(norm(mac)))
                }
            }
            problem ?: if (enabledMacs.distinct().size != enabledMacs.size) {
                tr("مک‌آدرس تکراری در مسیرهای IP Passthrough هست.")
            } else {
                null
            }
        },
        successCheck = { result ->
            val json = wifiStrictBase(result)
            json != null && (
                if (json.has("flag")) {
                    json.opt("flag")?.toString()?.trim() == "0"
                } else {
                    json.has("message") &&
                        json.opt("message")?.toString()?.trim() == ""
                }
                )
        },
        buildPayloadFor = { values, count, loaded ->
            val payload = JSONObject()
            for (i in 1..count) {
                val pathOn = values["ipPassFlag$i"] == "1"
                payload.put("ipPassFlag$i", sw01(values["ipPassFlag$i"]))
                payload.put("mode$i", values["mode$i"].orEmpty().ifEmpty { "0" })
                payload.put(
                    "ipPassMac$i",
                    if (pathOn) {
                        Validators.normalizeMac(norm(values["ipPassMac$i"]))
                    } else {
                        values["ipPassMac$i"].orEmpty()
                    }
                )
            }
            payload
        }
    )
}

/** DDNS: cmd 221. */
@Composable
internal fun DdnsCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "DDNS (دامنه‌ی پویا)",
            cmd = 221,
            omitWhenSwitchOff = "enable",
            fields = listOf(
                sw("enable", "DDNS فعال باشد"),
                chd(
                    "service", "سرویس DDNS",
                    "no-ip" to "No-IP", "changeip" to "ChangeIP",
                    "dyndns" to "DynDNS", "duckdns" to "DuckDNS"
                ),
                tx("username", "نام کاربری سرویس"),
                pw("password", "رمز یا توکن سرویس"),
                tx("hostname", "نام دامنه"),
                ro("status", "وضعیت اتصال")
            ),
            note = tr("با CGNAT اپراتور، DDNS به‌تنهایی دسترسی از اینترنت نمی‌سازد؛ ") + tr("IP ثبت‌شده همان IP پشت NAT است.")
        ),
        // Panel may omit service/credentials while DDNS is off.
        requiredKeys = setOf("enable"),
        postLoad = { values, _ ->
            if (values["service"] == "noip") values["service"] = "no-ip"
        },
        validator = { values ->
            when {
                values["enable"] != "1" -> null
                values["service"].orEmpty().ifEmpty { "no-ip" }
                    .replace("noip", "no-ip") !in
                    listOf("no-ip", "changeip", "dyndns", "duckdns") ->
                    tr("سرویس DDNS معتبر نیست.")
                !Validators.isValidHost(norm(values["hostname"])) ->
                    tr("نام دامنه‌ی DDNS معتبر نیست.")
                values["username"].orEmpty().trim().length !in 2..63 ->
                    tr("نام کاربری DDNS باید ۲ تا ۶۳ حرف باشد.")
                values["password"].orEmpty().length !in 3..63 ->
                    tr("رمز DDNS باید ۳ تا ۶۳ حرف باشد.")
                values["hostname"].orEmpty().trim().length !in 1..100 ->
                    tr("نام دامنه لازم است و حداکثر ۱۰۰ حرف باشد.")
                else -> null
            }
        },
        buildPayload = { values, _ ->
            val payload = JSONObject()
                .put("enable", if (values["enable"] == "1") "1" else "0")
            if (values["enable"] == "1") {
                payload.put(
                    "service",
                    values["service"].orEmpty().ifEmpty { "no-ip" }
                        .replace("noip", "no-ip")
                )
                payload.put("username", values["username"].orEmpty().trim())
                payload.put("password", values["password"].orEmpty())
                payload.put("hostname", norm(values["hostname"]))
            }
            payload
        }
    )
}

/** SIP ALG: cmd 426. */
@Composable
internal fun AlgCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "SIP ALG",
            cmd = 426,
            omitWhenSwitchOff = "sipSwich",
            fields = listOf(
                sw("sipSwich", "SIP ALG فعال باشد"),
                nm("sipPort", "پورت SIP"),
                nm("sipStartPort", "شروع بازه‌ی پورت"),
                nm("sipEndPort", "پایان بازه‌ی پورت"),
                sw("sipRedirectSwitch", "هدایت SIP (Redirect)")
            ),
            note = "اگر تماس اینترنتی (VoIP) مشکل دارد، خاموش‌کردن ALG گاهی کمک می‌کند."
        ),
        requiredKeys = setOf("sipSwich"),
        validator = { values ->
            if (values["sipSwich"] != "1") null
            else wifiRangeError(values, "sipPort", "پورت SIP", 1..65535, false)
                ?: wifiRangeError(values, "sipStartPort", "شروع بازه‌ی پورت", 1..65535, false)
                ?: wifiRangeError(values, "sipEndPort", "پایان بازه‌ی پورت", 1..65535, false)
                ?: if ((normInt(values["sipStartPort"]) ?: 0) >
                    (normInt(values["sipEndPort"]) ?: Int.MAX_VALUE)
                ) tr("شروع بازه‌ی پورت SIP باید کوچک‌تر از پایان آن باشد.")
                else null
        },
        successCheck = { wifiSuccessTruthy(it) },
        buildPayload = { values, _ ->
            val payload = JSONObject()
                .put("sipSwich", if (values["sipSwich"] == "1") "1" else "0")
            if (values["sipSwich"] == "1") {
                listOf("sipPort", "sipStartPort", "sipEndPort").forEach {
                    payload.put(it, norm(values[it]))
                }
                payload.put(
                    "sipRedirectSwitch",
                    if (values["sipRedirectSwitch"] == "1") "1" else "0"
                )
            }
            payload
        }
    )
}

/** ARP aging: GET cmd 258 field `buffer`, POST field `value`. */
@Composable
internal fun ArpAgingCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var loadedOk by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }

    suspend fun load() {
        busy = true
        val result = withContext(Dispatchers.IO) { client.getCmd(258, tr("زمان ماندگاری ARP")) }
        loadedOk = result.ok && result.json != null &&
            !ModemClient.hasErrorIndicators(result.json) &&
            ModemClient.present(result.json, "buffer")
        if (loadedOk) {
            value = norm(result.json?.optString("buffer"))
            if (statusError) {
                status = null
                statusError = false
            }
        }
        busy = false
        loaded = true
        if (!loadedOk) {
            status = result.error ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
            statusError = !result.unsupported
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("زمان ماندگاری ARP")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        OutlinedTextField(
            value = value, onValueChange = { value = it },
            label = { Text(tr("زمان (ثانیه، ۵ تا ۸۶۴۰۰)")) }, singleLine = true,
            enabled = loadedOk && !busy,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { confirm = true }, enabled = !busy && loadedOk) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی زمان ARP؟"),
            text = tr("این تنظیم روی مودم اعمال می‌شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                val seconds = normInt(value)
                if (seconds == null || seconds !in 5..86400) {
                    status = tr("زمان ماندگاری ARP باید بین ۵ تا ۸۶۴۰۰ ثانیه باشد.")
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            258, tr("زمان ماندگاری ARP"),
                            JSONObject().put("value", seconds.toString())
                        )
                    }
                    busy = false
                    val ok = wifiSuccessOne(result)
                    status = if (ok) tr("ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) load()
                }
            }
        )
    }
}

/** Multi-WAN: cmd 496, indexed fields with _{i} suffix. */
@Composable
internal fun MultiWanCard(client: ModemClient) {
    DynamicIndexedCard(
        client = client, cmd = 496, title = "چند WAN (Multi-WAN)", requireNonEmptyCount = true,
        note = tr("هشدار: تغییر WAN اشتباه اینترنت و دسترسی به پنل را قطع می‌کند. ") + tr("فقط وقتی دست بزن که اتصال دوم واقعی داری."),
        indexBase = 1, allowAddRemove = false,
        getExtra = JSONObject().put("methods", "GET"),
        counterKey = "multiWanNum",
        confirmText = tr("هشدار جدی: چند WAN روی مودم اعمال می‌شود؛ تنظیم اشتباه اینترنت و دسترسی به پنل را قطع می‌کند."),
        detectCount = { normInt(it?.optString("multiWanNum")) ?: -1 },
        fieldsFor = { i ->
            listOf(
                sw("wan_sw_$i", tr("WAN %s فعال باشد").format(i)),
                nm("vlan_id_$i", tr("WAN %s — شناسه‌ی VLAN").format(i)),
                ch("ipversion_$i", tr("WAN %s — نسخه‌ی IP").format(i), *ipVersionOptions),
                nm("mtu_$i", tr("WAN %s — MTU").format(i)),
                ch(
                    "ipmode_$i", tr("WAN %s — حالت IP").format(i),
                    "dhcp" to "خودکار (DHCP)", "static" to "ثابت", "linkPPP" to "PPPoE"
                ),
                sw("nat_sw_$i", tr("WAN %s — NAT").format(i)),
                tx("ipaddr4_$i", tr("WAN %s — IP ثابت").format(i)),
                tx("submask4_$i", tr("WAN %s — ماسک شبکه").format(i)),
                tx("gateway4_$i", tr("WAN %s — دروازه").format(i)),
                tx("first_dns_$i", tr("WAN %s — DNS اصلی").format(i)),
                tx("sec_dns_$i", tr("WAN %s — DNS دوم").format(i)),
                tx("ipmode_v6_$i", tr("WAN %s — حالت IPv6 (کد فریمور)").format(i)),
                tx("ipaddr6_$i", tr("WAN %s — IPv6 ثابت").format(i)),
                nm("ipv6_len_$i", tr("WAN %s — طول پیشوند IPv6").format(i)),
                tx("gateway6_$i", tr("WAN %s — دروازه‌ی IPv6").format(i)),
                tx("first_dns6_$i", tr("WAN %s — DNS اصلی IPv6").format(i)),
                tx("sec_dns6_$i", tr("WAN %s — DNS دوم IPv6").format(i)),
                tx("username_$i", tr("WAN %s — نام کاربری PPPoE").format(i)),
                pw("passwd_$i", tr("WAN %s — رمز PPPoE").format(i)),
                tx("mac_clone_$i", tr("WAN %s — مک‌آدرس کلون").format(i))
            )
        },
        validatorFor = { values, count, _ ->
            fun wanProblem(i: Int): String? {
                if (values["wan_sw_$i"] != "1") return null
                val ipVersion = values["ipversion_$i"].orEmpty()
                val ipMode = values["ipmode_$i"].orEmpty()
                val mtu = normInt(values["mtu_$i"])
                return when {
                    ipVersion !in listOf("IPV4", "IPV6", "IPV4V6") ->
                        tr("نسخه‌ی IP یکی از WANها معتبر نیست.")
                    ipMode !in listOf("dhcp", "static", "linkPPP") ->
                        tr("حالت IP یکی از WANها معتبر نیست.")
                    norm(values["vlan_id_$i"]).isNotEmpty() &&
                        (normInt(values["vlan_id_$i"]) == null ||
                            normInt(values["vlan_id_$i"])!! !in 0..4095) ->
                        tr("شناسه‌ی VLAN یکی از WANها باید بین ۰ تا ۴۰۹۵ باشد.")
                    mtu != null && mtu !in
                        if (ipVersion == "IPV4") 576..1500 else 1280..1500 ->
                        tr("MTU یکی از WANها برای نسخه‌ی IP آن در بازه‌ی مجاز نیست.")
                    ipMode == "static" && ipVersion != "IPV6" &&
                        (!Validators.isValidIpv4(norm(values["ipaddr4_$i"])) ||
                            !isValidNetmask(values["submask4_$i"]) ||
                            !Validators.isValidIpv4(norm(values["gateway4_$i"])) ||
                            listOf("first_dns_$i", "sec_dns_$i").any { key ->
                                val dns = norm(values[key])
                                dns.isNotEmpty() && !Validators.isValidIpv4(dns)
                            }) ->
                        tr("IP ثابت، ماسک، دروازه یا DNS یکی از WANها درست نیست.")
                    ipMode == "linkPPP" &&
                        (values["username_$i"].orEmpty().isBlank() ||
                            values["passwd_$i"].orEmpty().isEmpty()) ->
                        tr("برای PPPoE یکی از WANها نام کاربری و رمز لازم است.")
                    norm(values["mac_clone_$i"]).isNotEmpty() &&
                        isMulticastOrBroadcastMac(values["mac_clone_$i"]) ->
                        tr("مک‌آدرس کلون یکی از WANها درست نیست.")
                    norm(values["ipv6_len_$i"]).isNotEmpty() &&
                        (normInt(values["ipv6_len_$i"]) == null ||
                            normInt(values["ipv6_len_$i"])!! !in 0..128) ->
                        tr("طول پیشوند IPv6 یکی از WANها باید بین ۰ تا ۱۲۸ باشد.")
                    listOf(
                        "ipaddr6_$i", "gateway6_$i",
                        "first_dns6_$i", "sec_dns6_$i"
                    ).any { key ->
                        val v = norm(values[key])
                        v.isNotEmpty() && !isValidIpv6Loose(v)
                    } -> tr("یکی از آدرس‌های IPv6 WAN درست نیست.")
                    else -> null
                }
            }
            (1..count).firstNotNullOfOrNull { wanProblem(it) }
        },
        successCheck = { wifiSuccessTruthy(it) },
        buildPayloadFor = { values, count, _ ->
            val fields = (1..count).flatMap { i ->
                listOf(
                    "wan_sw_$i", "vlan_id_$i", "ipversion_$i", "mtu_$i",
                    "ipmode_$i", "nat_sw_$i", "ipaddr4_$i", "submask4_$i",
                    "gateway4_$i", "first_dns_$i", "sec_dns_$i",
                    "ipmode_v6_$i", "ipaddr6_$i", "ipv6_len_$i",
                    "gateway6_$i", "first_dns6_$i", "sec_dns6_$i",
                    "username_$i", "mac_clone_$i"
                )
            }
            val payload = JSONObject()
            fields.forEach { key ->
                payload.put(
                    key,
                    when {
                        key.startsWith("wan_sw_") || key.startsWith("nat_sw_") ->
                            sw01(values[key])
                        key.startsWith("mac_clone_") &&
                            norm(values[key]).isNotEmpty() ->
                            Validators.normalizeMac(norm(values[key]))
                        else -> normForKey(key, values[key])
                    }
                )
            }
            for (i in 1..count) {
                payload.put("passwd_$i", values["passwd_$i"].orEmpty())
            }
            payload
        }
    )
}

/** WAN route binding value: Bridge n is bit n of the hex mask. */
internal fun bridgeBindingValue(option: String): String = when (option) {
    "Bridge0" -> "1"
    "Bridge1" -> "2"
    "Bridge2" -> "4"
    else -> "0"
}

internal fun bridgeBindingOption(raw: String?): String =
    when (raw?.trim()?.removePrefix("0x")?.removePrefix("0X")
        ?.toLongOrNull(16)) {
        1L -> "Bridge0"
        2L -> "Bridge1"
        4L -> "Bridge2"
        else -> "none"
    }

/**
 * Network-mode / WAN switching: cmds 277 / 302 / 285 with the panel's full
 * payloads. Port bindings are rebuilt from the apnNum/wanNum counters
 * (missing apnRouter{i}/wanRouter{i} filled from the GET or empty),
 * cmd 302 and priorityStrategy are only required for the modes that
 * need them (mobile mode saves without either), the cmd 425 VPN
 * conflict check fails
 * closed, the cmd 255 side POST is reported separately, and after a save
 * the success/reboot notice stays instead of an immediate reload.
 * Double confirmation; an unchanged save is a warned no-op.
 */
@Composable
internal fun NetChangeCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var loadedOk by remember { mutableStateOf(false) }
    var loaded302Ok by remember { mutableStateOf(false) }
    var loaded285Ok by remember { mutableStateOf(false) }
    var currentMode by remember { mutableStateOf("1") }
    var targetMode by remember { mutableStateOf("1") }
    var priorityStrategy by remember { mutableStateOf("") }
    var bindings by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var apnNum by remember { mutableStateOf("") }
    var wanNum by remember { mutableStateOf("") }
    var showMobileBridge by remember { mutableStateOf<Boolean?>(null) }
    var loadedSnapshot by remember { mutableStateOf("") }
    val bb = remember { mutableStateMapOf<String, String>() }
    var vlanSw by remember { mutableStateOf(false) }
    var dhcpSw by remember { mutableStateOf(false) }
    var dhcpBackWs by remember { mutableStateOf(false) }
    var smsNoticeSw by remember { mutableStateOf(false) }
    var voiceNoticeSw by remember { mutableStateOf(false) }
    val wlanSsid = remember { mutableStateMapOf<String, String>() }
    val wlanEncry = remember { mutableStateMapOf<String, String>() }
    val wlanPassword = remember { mutableStateMapOf<String, String>() }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmStep by remember { mutableStateOf(0) }

    val bbKeys = listOf(
        "NatEnable", "IpVersion", "IpMode", "MTU", "MRU", "IpAddr4",
        "Submask4", "Gateway4", "FirstDns4", "SecDns4", "UserName",
        "PassWd", "MacClone", "vlanId", "Dhcpv6Mode", "IpAddr6",
        "IpAddr6Len", "Gateway6", "FirstDns6", "SecDns6", "uisMode",
        "noticePhoneNumber", "noticeInterval"
    )

    fun snapshot(): String = buildString {
        append(targetMode).append('|').append(priorityStrategy)
        bindings.toSortedMap().forEach { (k, v) ->
            append('|').append(k).append('=').append(v)
        }
        bbKeys.forEach { append('|').append(bb[it].orEmpty()) }
        append('|').append(vlanSw).append(dhcpSw).append(dhcpBackWs)
            .append(smsNoticeSw).append(voiceNoticeSw)
        listOf("0", "1").forEach { sub ->
            append('|').append(wlanSsid[sub].orEmpty())
                .append(wlanEncry[sub].orEmpty())
                .append(wlanPassword[sub].orEmpty())
        }
    }

    /** Bindings from counters; missing indices keep GET value or empty. */
    fun buildBindings(mobileMode: Boolean): Map<String, String> {
        val out = mutableMapOf<String, String>()
        // Mobile mode zeroes every WAN/Wi-Fi router binding, the
        // un-indexed ones included, exactly like the panel.
        out["wanRouter"] = if (mobileMode) "0"
        else bindings["wanRouter"] ?: "0"
        out["wifi2Router"] = if (mobileMode) "0"
        else bindings["wifi2Router"] ?: "0"
        out["wifi5Router"] = if (mobileMode) "0"
        else bindings["wifi5Router"] ?: "0"
        val apnCount = normInt(apnNum) ?: 0
        val wanCount = normInt(wanNum) ?: 0
        for (i in 0..apnCount) {
            out["apnRouter$i"] = bindings["apnRouter$i"] ?: ""
        }
        for (i in 1..wanCount) {
            out["wanRouter$i"] = if (mobileMode) "0"
            else bindings["wanRouter$i"] ?: ""
        }
        return out
    }

    suspend fun load() {
        busy = true
        val r277 = withContext(Dispatchers.IO) {
            client.getCmd(277, tr("حالت شبکه — وضعیت فعلی"))
        }
        val r302 = withContext(Dispatchers.IO) {
            client.getCmd(302, tr("اینترنت کابلی — وضعیت فعلی"))
        }
        var ok285 = true
        for (sub in listOf("0", "1")) {
            val r285 = withContext(Dispatchers.IO) {
                client.getCmd(
                    285, tr("وای‌فای به‌عنوان اینترنت — وضعیت"),
                    JSONObject().put("subcmd", sub)
                )
            }
            if (!r285.ok || r285.json == null ||
                ModemClient.hasErrorIndicators(r285.json) ||
                !listOf("wlanSsid", "wlanEncry", "wlanPassword")
                    .all { ModemClient.present(r285.json, it) }
            ) {
                ok285 = false
            } else {
                wlanSsid[sub] = r285.json.optString("wlanSsid")
                wlanEncry[sub] = r285.json.optString("wlanEncry")
                wlanPassword[sub] = r285.json.optString("wlanPassword")
            }
        }
        loaded285Ok = ok285
        val j277 = r277.json
        val j302 = r302.json
        // cmd 302 (broadband) is only needed for wired/combined/bridge
        // modes; a failed 302 read must not block switching back to
        // mobile mode, which only needs cmd 277.
        // Present-and-non-null for every broadband field, and for
        // the optional mode switches when the firmware sends them:
        // a JSON null must never load (or be resent) as "null".
        loaded302Ok = r302.ok && j302 != null &&
            !ModemClient.hasErrorIndicators(j302) &&
            bbKeys.all { ModemClient.present(j302, it) } &&
            listOf("dhcpSw", "dhcpBackWs", "smsNoticeSw", "voiceNoticeSw")
                .all { !j302.has(it) || ModemClient.present(j302, it) }
        loadedOk = r277.ok && j277 != null &&
            !ModemClient.hasErrorIndicators(j277) &&
            j277.optString("networkMode") in listOf("1", "2", "3", "4", "5", "7") &&
            ModemClient.present(j277, "apnNum") &&
            (normInt(j277.optString("apnNum")) ?: -1) in 0..16 &&
            ModemClient.present(j277, "wanNum") &&
            (normInt(j277.optString("wanNum")) ?: -1) in 0..16
        if (loadedOk && j277 != null) {
            currentMode = j277.optString("networkMode")
            targetMode = currentMode
            priorityStrategy = if (ModemClient.present(
                    j277, "priorityStrategy"
                )
            ) {
                j277.optString("priorityStrategy")
                    .takeIf { it.trim() != "null" }.orEmpty()
            } else "" 
            apnNum = norm(j277.optString("apnNum"))
            wanNum = norm(j277.optString("wanNum"))
            showMobileBridge = if (ModemClient.present(
                    j277, "showMobileBridge"
                )
            ) {
                sw01(j277.optString("showMobileBridge")) == "1"
            } else null
            val map = mutableMapOf<String, String>()
            val keys = j277.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if ((k == "wanRouter" || k == "wifi2Router" ||
                        k == "wifi5Router" ||
                        Regex("apnRouter\\d+").matches(k) ||
                        Regex("wanRouter\\d+").matches(k)) &&
                    ModemClient.present(j277, k)
                ) {
                    map[k] = j277.optString(k)
                }
            }
            bindings = map
            if (loaded302Ok && j302 != null) {
                bbKeys.forEach { bb[it] = j302.optString(it) }
                if (bb["IpVersion"].isNullOrEmpty()) bb["IpVersion"] = "IPV4"
                if (bb["IpMode"].isNullOrEmpty()) bb["IpMode"] = "dhcp"
                if (bb["uisMode"].isNullOrEmpty()) bb["uisMode"] = "0"
                bb["NatEnable"] = sw01(bb["NatEnable"])
                vlanSw = !bb["vlanId"].isNullOrEmpty()
                dhcpSw = j302.optString("dhcpSw") == "1"
                dhcpBackWs = j302.optString("dhcpBackWs") == "1"
                smsNoticeSw = j302.optString("smsNoticeSw") == "1"
                voiceNoticeSw = j302.optString("voiceNoticeSw") == "1"
            }
            loadedSnapshot = snapshot()
            if (loaded302Ok && statusError) {
                status = null
                statusError = false
            }
        }
        busy = false
        loaded = true
        when {
            !loadedOk -> {
                status = r277.error
                    ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                statusError = !r277.unsupported
            }
            !loaded302Ok -> {
                status = tr("تنظیمات اینترنت کابلی خوانده نشد؛ فقط حالت سیم‌کارت (موبایل) قابل ذخیره است.")
                statusError = !r302.unsupported
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    fun modeLabel(mode: String): String = when (mode) {
        "1" -> tr("سیم‌کارت (موبایل)")
        "2" -> tr("کابل (Wired WAN)")
        "3" -> tr("وای‌فای ۲٫۴ (دریافت‌کننده)")
        "4" -> tr("وای‌فای ۵ (دریافت‌کننده)")
        "5" -> tr("ترکیبی")
        "7" -> tr("پل موبایل (Bridge)")
        else -> mode
    }

    fun validate(): String? {
        // Mobile mode needs neither cmd 302 nor priorityStrategy.
        if (targetMode in listOf("2", "5", "7") && !loaded302Ok) {
            return tr("تنظیمات اینترنت کابلی خوانده نشد؛ این حالت فعلاً قابل ذخیره نیست.")
        }
        if (targetMode != "1" && priorityStrategy.isBlank()) {
            return tr("استراتژی اولویت (priorityStrategy) از مودم خوانده نشده؛ ذخیره انجام نشد.")
        }
        if (targetMode == "7" && showMobileBridge == false &&
            currentMode != "7"
        ) {
            return tr("حالت پل موبایل روی این فریمور نمایش داده نمی‌شود و قابل انتخاب نیست.")
        }
        if (targetMode in listOf("3", "4")) {
            val sub = if (targetMode == "3") "0" else "1"
            val ssid = wlanSsid[sub].orEmpty()
            if (!Validators.isValidSsid(ssid)) {
                return tr("نام شبکه‌ی مقصد لازم است، نباید ; داشته باشد و حداکثر ۳۲ بایت باشد.")
            }
            if (wlanEncry[sub].orEmpty().isBlank()) {
                return tr("نوع رمزنگاری شبکه‌ی مقصد لازم است.")
            }
            return null
        }
        if (targetMode !in listOf("2", "5", "7")) return null
        val ipVersion = bb["IpVersion"].orEmpty()
        val ipMode = bb["IpMode"].orEmpty()
        if (targetMode == "7" && ipVersion == "IPV6") {
            return tr("در حالت پل، IPv6 تنها مجاز نیست.")
        }
        if (ipVersion !in listOf("IPV4", "IPV6", "IPV4V6")) {
            return tr("نسخه‌ی IP معتبر نیست.")
        }
        if (ipMode !in listOf("dhcp", "static", "linkPPP")) {
            return tr("حالت IP معتبر نیست.")
        }
        val mtuRange = if (ipVersion == "IPV4") 576..1500 else 1280..1500
        val mtu = normInt(bb["MTU"])
        if (norm(bb["MTU"]).isNotEmpty() && (mtu == null || mtu !in mtuRange)) {
            return tr("MTU برای این نسخه‌ی IP در بازه‌ی مجاز نیست.")
        }
        val mru = normInt(bb["MRU"])
        if (norm(bb["MRU"]).isNotEmpty() && (mru == null || mru !in 576..1500)) {
            return tr("MRU باید بین ۵۷۶ تا ۱۵۰۰ باشد.")
        }
        if (ipMode == "static" && ipVersion != "IPV6") {
            if (!Validators.isValidIpv4(norm(bb["IpAddr4"])) ||
                !isValidNetmask(bb["Submask4"]) ||
                !Validators.isValidIpv4(norm(bb["Gateway4"]))
            ) {
                return tr("IP ثابت، ماسک شبکه یا دروازه درست نیست.")
            }
            val ip = Validators.ipv4ToLong(norm(bb["IpAddr4"]))!!
            val mask = Validators.ipv4ToLong(norm(bb["Submask4"]))!!
            val gateway = Validators.ipv4ToLong(norm(bb["Gateway4"]))!!
            if (ip and mask != gateway and mask) {
                return tr("دروازه باید داخل همان شبکه‌ی IP ثابت باشد.")
            }
        }
        for (key in listOf("FirstDns4", "SecDns4")) {
            val dns = norm(bb[key])
            if (dns.isNotEmpty() && !Validators.isValidIpv4(dns)) {
                return tr("DNS درست نیست.")
            }
        }
        if (ipMode == "linkPPP" &&
            (bb["UserName"].orEmpty().isBlank() ||
                bb["PassWd"].orEmpty().isEmpty())
        ) {
            return tr("برای PPPoE نام کاربری و رمز لازم است.")
        }
        if (norm(bb["MacClone"]).isNotEmpty() &&
            isMulticastOrBroadcastMac(bb["MacClone"])
        ) {
            return tr("مک‌آدرس کلون درست نیست.")
        }
        if (vlanSw) {
            val vlanId = normInt(bb["vlanId"])
            if (vlanId == null || vlanId !in 1..4095) {
                return tr("شناسه‌ی VLAN باید عددی بین ۱ تا ۴۰۹۵ باشد.")
            }
        }
        val dhcpv6 = norm(bb["Dhcpv6Mode"])
        if (ipVersion != "IPV4") {
            val allowed = when (ipMode) {
                "dhcp" -> listOf("1", "2")
                "static" -> listOf("4")
                else -> listOf("1", "2", "4")
            }
            if (dhcpv6.isNotEmpty() && dhcpv6 !in allowed) {
                return tr("حالت DHCPv6 با حالت IP انتخابی سازگار نیست.")
            }
            val len = normInt(bb["IpAddr6Len"])
            if (norm(bb["IpAddr6Len"]).isNotEmpty() &&
                (len == null || len !in 0..128)
            ) {
                return tr("طول پیشوند IPv6 باید بین ۰ تا ۱۲۸ باشد.")
            }
            for (key in listOf("IpAddr6", "Gateway6", "FirstDns6", "SecDns6")) {
                val value = norm(bb[key])
                if (value.isNotEmpty() && !isValidIpv6Loose(value)) {
                    return tr("یکی از آدرس‌های IPv6 درست نیست.")
                }
            }
            if (ipMode == "static" && norm(bb["IpAddr6"]).isNotEmpty() &&
                norm(bb["IpAddr6Len"]).isEmpty()
            ) {
                return tr("برای IPv6 ثابت طول پیشوند لازم است.")
            }
        }
        if (targetMode != "2" && (smsNoticeSw || voiceNoticeSw)) {
            val phone = norm(bb["noticePhoneNumber"])
            if (!phone.matches(Regex("[+0-9]{5,20}"))) {
                return tr("شماره‌ی اطلاع‌رسانی معتبر نیست.")
            }
            val interval = normInt(bb["noticeInterval"])
            if (interval == null || interval !in 1..10) {
                return tr("فاصله‌ی اطلاع‌رسانی باید بین ۱ تا ۱۰ دقیقه باشد.")
            }
        }
        return null
    }

    SectionCard(tr("حالت شبکه — انتخاب منبع اینترنت")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        KeyValueRow(tr("حالت فعلی"), modeLabel(currentMode))
        if (apnNum.isNotEmpty()) KeyValueRow(tr("تعداد APN"), apnNum)
        if (wanNum.isNotEmpty()) KeyValueRow(tr("تعداد WAN"), wanNum)
        Text(
            tr("هشدار: این بخش تعیین می‌کند اینترنت از سیم‌کارت، کابل، وای‌فای یا حالت پل (Bridge) بیاید. انتخاب اشتباه اینترنت و پنل را قطع می‌کند و ممکن است مودم ری‌استارت شود."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
        AppDropdown(
            label = "منبع اینترنت",
            value = targetMode,
            options = listOf("1", "2", "3", "4", "5", "7").filter { mode ->
                mode != "7" || showMobileBridge != false || currentMode == "7"
            }.map { it to modeLabel(it) },
            enabled = loadedOk && !busy &&
                (targetMode != "7" || showMobileBridge != false ||
                    currentMode == "7"),
            onChange = { targetMode = it }
        )
        // WAN route binding (panel): Primary APN + APN1..3 to bridges.
        Text(
            tr("اتصال مسیر WAN (Route Binding)"),
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            color = Color.White
        )
        val apnCount = (normInt(apnNum) ?: 0).coerceIn(0, 3)
        for (i in 0..apnCount) {
            val key = "apnRouter$i"
            AppDropdown(
                label = if (i == 0) "APN اصلی (Primary APN)" else "APN$i",
                value = bridgeBindingOption(bindings[key]),
                options = listOf(
                    "none" to tr("متصل نیست (Not bound)"),
                    "Bridge0" to "Bridge0",
                    "Bridge1" to "Bridge1",
                    "Bridge2" to "Bridge2"
                ),
                enabled = loadedOk && !busy,
                onChange = { option ->
                    bindings = bindings + (key to bridgeBindingValue(option))
                }
            )
        }
        if (targetMode in listOf("2", "5", "7")) {
            Text(
                tr("اینترنت کابلی (Broadband)"),
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                color = Color.White
            )
            val fields = listOf(
                sw("NatEnable", "NAT فعال باشد"),
                ch("IpVersion", "نسخه‌ی IP", *ipVersionOptions),
                ch(
                    "IpMode", "حالت IP",
                    "dhcp" to "خودکار (DHCP)", "static" to "ثابت",
                    "linkPPP" to "PPPoE"
                ),
                nm("MTU", "MTU"),
                nm("MRU", "MRU"),
                tx("IpAddr4", "IP ثابت"),
                tx("Submask4", "ماسک شبکه"),
                tx("Gateway4", "دروازه"),
                tx("FirstDns4", "DNS اصلی"),
                tx("SecDns4", "DNS دوم"),
                tx("UserName", "نام کاربری PPPoE"),
                pw("PassWd", "رمز PPPoE"),
                tx("MacClone", "مک‌آدرس کلون"),
                tx("Dhcpv6Mode", "حالت DHCPv6 (کد فریمور)"),
                tx("IpAddr6", "IPv6 ثابت"),
                nm("IpAddr6Len", "طول پیشوند IPv6"),
                tx("Gateway6", "دروازه‌ی IPv6"),
                tx("FirstDns6", "DNS اصلی IPv6"),
                tx("SecDns6", "DNS دوم IPv6"),
                ch(
                    "uisMode", "حالت UIS",
                    "0" to "معمولی", "1" to "زنده (Live)"
                )
            )
            fields.forEach {
                WifiFieldRow(it, bb, enabled = loadedOk && loaded302Ok && !busy)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(tr("VLAN روی WAN فعال باشد"), modifier = Modifier.weight(1f))
                Switch(
                    checked = vlanSw, onCheckedChange = { vlanSw = it },
                    enabled = loadedOk && loaded302Ok && !busy
                )
            }
            if (vlanSw) {
                WifiFieldRow(
                    nm("vlanId", "شناسه‌ی VLAN"), bb,
                    enabled = loadedOk && loaded302Ok && !busy
                )
            }
            if (targetMode == "7") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(tr("سرور DHCP در حالت پل"), modifier = Modifier.weight(1f))
                    Switch(
                        checked = dhcpSw, onCheckedChange = { dhcpSw = it },
                        enabled = loadedOk && loaded302Ok && !busy
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(tr("DHCP پشتیبان در حالت پل"), modifier = Modifier.weight(1f))
                    Switch(
                        checked = dhcpBackWs,
                        onCheckedChange = { dhcpBackWs = it },
                        enabled = loadedOk && loaded302Ok && !busy
                    )
                }
            }
            if (targetMode != "2") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        tr("اطلاع‌رسانی پیامکی قطع اینترنت"),
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = smsNoticeSw,
                        onCheckedChange = { smsNoticeSw = it },
                        enabled = loadedOk && loaded302Ok && !busy
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        tr("اطلاع‌رسانی صوتی قطع اینترنت"),
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = voiceNoticeSw,
                        onCheckedChange = { voiceNoticeSw = it },
                        enabled = loadedOk && loaded302Ok && !busy
                    )
                }
                if (smsNoticeSw || voiceNoticeSw) {
                    WifiFieldRow(
                        tx("noticePhoneNumber", "شماره‌ی اطلاع‌رسانی"), bb,
                        enabled = loadedOk && loaded302Ok && !busy
                    )
                    WifiFieldRow(
                        nm("noticeInterval", "فاصله‌ی اطلاع‌رسانی (دقیقه، ۱ تا ۱۰)"),
                        bb, enabled = loadedOk && loaded302Ok && !busy
                    )
                }
            }
        }
        if (targetMode in listOf("3", "4")) {
            val sub = if (targetMode == "3") "0" else "1"
            if (!loaded285Ok) {
                Text(
                    tr("تنظیمات وای‌فای به‌عنوان اینترنت خوانده نشد؛ این حالت‌ها فعلاً غیرفعال‌اند."),
                    color = Color(0xFFFCA5A5), fontSize = 13.sp
                )
            }
            OutlinedTextField(
                value = wlanSsid[sub].orEmpty(),
                onValueChange = { wlanSsid[sub] = it },
                label = { Text(tr("نام شبکه‌ای که مودم به آن وصل می‌شود")) },
                singleLine = true,
                enabled = loadedOk && loaded285Ok && !busy,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = wlanEncry[sub].orEmpty(),
                onValueChange = { wlanEncry[sub] = it },
                label = { Text(tr("نوع رمزنگاری شبکه‌ی مقصد (همان مقدار پنل)")) },
                singleLine = true,
                enabled = loadedOk && loaded285Ok && !busy,
                modifier = Modifier.fillMaxWidth()
            )
            EyePasswordField(
                value = wlanPassword[sub].orEmpty(),
                onValueChange = { wlanPassword[sub] = it },
                label = tr("رمز شبکه‌ی مقصد"),
                enabled = loadedOk && loaded285Ok && !busy
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { confirmStep = 1 },
                enabled = !busy && loadedOk &&
                    (targetMode !in listOf("3", "4") || loaded285Ok) &&
                    (targetMode !in listOf("2", "5", "7") || loaded302Ok)
            ) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirmStep > 0) {
        ConfirmDialog(
            title = if (confirmStep == 1) tr("تغییر منبع اینترنت؟")
            else tr("تأیید نهایی تغییر منبع اینترنت؟"),
            text = if (confirmStep == 1) {
                tr("منبع اینترنت به «%s» عوض می‌شود؛ اتصال و دسترسی به پنل ممکن است قطع شود و مودم ری‌استارت شود.")
                    .format(modeLabel(targetMode))
            } else {
                tr("هشدار جدی: فقط اگر دقیقاً می‌دانی چه می‌کنی ادامه بده؛ برگرداندن حالت اشتباه ممکن است نیاز به ریست کارخانه‌ای داشته باشد.")
            },
            onDismiss = { confirmStep = 0 },
            onConfirm = {
                if (confirmStep == 1) {
                    confirmStep = 2
                    return@ConfirmDialog
                }
                confirmStep = 0
                if (snapshot() == loadedSnapshot) {
                    status = tr("تغییری نسبت به تنظیم فعلی نیست؛ چیزی روی مودم ذخیره نشد.")
                    statusError = true
                    return@ConfirmDialog
                }
                val problem = validate()
                if (problem != null) {
                    status = problem
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    // VPN conflict check (cmd 425) fails closed.
                    val vpn = withContext(Dispatchers.IO) {
                        client.getCmd(425, tr("وضعیت VPNها"))
                    }
                    val vpnKeys = VPN_SWITCH_KEYS
                    val vpnJson = vpn.json
                    if (!vpn.ok || vpnJson == null ||
                        ModemClient.hasErrorIndicators(vpnJson) ||
                        !vpnSwitchesValid(vpnJson)
                    ) {
                        busy = false
                        status = tr("وضعیت VPNها خوانده نشد؛ تغییر حالت شبکه متوقف شد.")
                        statusError = true
                        return@launch
                    }
                    if (targetMode == "7" &&
                        vpnKeys.any { vpnSwitchValue(vpnJson, it) == "1" }
                    ) {
                        busy = false
                        status = tr("یک VPN یا تونل روشن است؛ در حالت پل اول آن را خاموش کن.")
                        statusError = true
                        return@launch
                    }
                    val leavingBridge = currentMode == "7" && targetMode != "7"
                    val bridgeChange = (currentMode == "7") != (targetMode == "7")
                    var sideMessage: String? = null
                    var sideOk = true
                    val result: CmdResult = when (targetMode) {
                        "1" -> {
                            val payload = JSONObject()
                                .put("networkMode", "1")
                                .put("wifiMode2", "0")
                                .put("wifiMode5", "0")
                            if (priorityStrategy.isNotBlank()) {
                                payload.put("priorityStrategy", priorityStrategy)
                            }
                            buildBindings(mobileMode = true)
                                .forEach { (k, v) -> payload.put(k, v) }
                            if (leavingBridge) payload.put("isRebootFlag", 1)
                            withContext(Dispatchers.IO) {
                                client.postCmd(277, tr("حالت شبکه"), payload)
                            }
                        }
                        "3", "4" -> {
                            val sub = if (targetMode == "3") "0" else "1"
                            val payload = JSONObject()
                                .put("subcmd", sub)
                                .put("wlanSsid", wlanSsid[sub].orEmpty())
                                .put("wlanEncry", norm(wlanEncry[sub]))
                                .put("wlanPassword", wlanPassword[sub].orEmpty())
                                .put("wifiMode2", if (targetMode == "3") "1" else "0")
                                .put("wifiMode5", if (targetMode == "4") "1" else "0")
                                .put("priorityStrategy", priorityStrategy)
                                .put("networkMode", targetMode)
                            buildBindings(mobileMode = false)
                                .forEach { (k, v) -> payload.put(k, v) }
                            if (leavingBridge) payload.put("isRebootFlag", 1)
                            withContext(Dispatchers.IO) {
                                client.postCmd(285, tr("حالت شبکه"), payload)
                            }
                        }
                        else -> {
                            val payload = JSONObject()
                                .put("LinkMode", "linkIP")
                                .put("priorityStrategy", priorityStrategy)
                                .put("networkMode", targetMode)
                                .put("wifiMode2", "0")
                                .put("wifiMode5", "0")
                                .put(
                                    "vlanId",
                                    if (vlanSw) norm(bb["vlanId"]) else ""
                                )
                            listOf(
                                "IpVersion", "IpMode", "MTU", "MRU",
                                "IpAddr4", "Submask4", "Gateway4", "FirstDns4",
                                "SecDns4", "UserName", "Dhcpv6Mode",
                                "IpAddr6", "IpAddr6Len", "Gateway6", "FirstDns6",
                                "SecDns6", "uisMode"
                            ).forEach { payload.put(it, normForKey(it, bb[it])) }
                            payload.put("NatEnable", sw01(bb["NatEnable"]))
                            payload.put(
                                "MacClone",
                                if (norm(bb["MacClone"]).isEmpty()) ""
                                else Validators.normalizeMac(norm(bb["MacClone"]))
                            )
                            payload.put("PassWd", bb["PassWd"].orEmpty())
                            buildBindings(mobileMode = false)
                                .forEach { (k, v) -> payload.put(k, v) }
                            if (targetMode == "7") {
                                payload.put("dhcpSw", if (dhcpSw) "1" else "0")
                                payload.put(
                                    "dhcpBackWs",
                                    if (dhcpBackWs) "1" else "0"
                                )
                            }
                            if (targetMode != "2") {
                                payload.put(
                                    "smsNoticeSw",
                                    if (smsNoticeSw) "1" else "0"
                                )
                                payload.put(
                                    "voiceNoticeSw",
                                    if (voiceNoticeSw) "1" else "0"
                                )
                                if (smsNoticeSw || voiceNoticeSw) {
                                    payload.put(
                                        "noticePhoneNumber",
                                        norm(bb["noticePhoneNumber"])
                                    )
                                    payload.put(
                                        "noticeInterval",
                                        norm(bb["noticeInterval"])
                                    )
                                }
                            }
                            if (bridgeChange) payload.put("isRebootFlag", 1)
                            val mainResult = withContext(Dispatchers.IO) {
                                client.postCmd(302, tr("حالت شبکه"), payload)
                            }
                            if (wifiSuccessTruthy(mainResult) &&
                                bb["uisMode"] == "1"
                            ) {
                                val side = withContext(Dispatchers.IO) {
                                    client.postCmd(
                                        255, tr("حالت شبکه"),
                                        JSONObject().put("sfpIpaSwitch", "0")
                                    )
                                }
                                sideOk = if (side.json?.has("flag") == true) {
                                    wifiFlagIs(side, "0")
                                } else {
                                    wifiSuccessTruthy(side)
                                }
                                sideMessage = if (sideOk) {
                                    tr("تنظیم جانبی SFP/IPA هم اعمال شد.")
                                } else {
                                    tr("تنظیم اصلی ذخیره شد ولی تنظیم جانبی SFP/IPA ناموفق بود؛ همان انتخاب را دوباره ذخیره کن تا تنظیم جانبی دوباره تلاش شود.")
                                }
                            }
                            mainResult
                        }
                    }
                    busy = false
                    val ok = wifiSuccessTruthy(result)
                    status = when {
                        !ok -> result.error ?: tr("ذخیره ناموفق بود")
                        sideMessage != null -> sideMessage
                        bridgeChange || targetMode != currentMode ->
                            tr("ذخیره شد؛ مودم ممکن است ری‌استارت شود و اتصال چند دقیقه قطع باشد. بعد از برگشت اتصال «خواندن دوباره» را بزن.")
                        else ->
                            tr("ذخیره شد؛ برای دیدن وضعیت تازه «خواندن دوباره» را بزن.")
                    }
                    statusError = !ok || !sideOk
                    if (ok && sideOk) {
                        // Do not reload immediately: it would overwrite the
                        // success/reboot notice (and fail while rebooting).
                        loadedSnapshot = snapshot()
                        currentMode = targetMode
                    }
                    // Main step ok but the SFP/IPA side-step failed:
                    // loadedSnapshot/currentMode deliberately stay at
                    // the old values, so saving the same selection
                    // again is not swallowed as "no change" and the
                    // whole chain (side-step included) is retried.
                }
            }
        )
    }
}

/** cmd 425 switch keys (VPN_ONLY_ONE). */
internal val VPN_SWITCH_KEYS = listOf(
    "l2tpv3Switch", "vxlanSwitch", "ipsecSwitch", "greSwitch", "vpn_switch"
)

/**
 * Normalized cmd 425 switch value: "1"/"0" for 1/0/"1"/"0"/true/false,
 * null for missing, JSON null or non-numeric junk. A null/non-numeric
 * switch must fail closed, never read as "off".
 */
internal fun vpnSwitchValue(json: JSONObject, key: String): String? {
    if (!ModemClient.present(json, key)) return null
    return when (val raw = json.opt(key)) {
        is Boolean -> if (raw) "1" else "0"
        is Number -> when (raw.toString()) {
            "1", "1.0" -> "1"
            "0", "0.0" -> "0"
            else -> null
        }
        is String -> when (raw.trim().lowercase()) {
            "1", "true" -> "1"
            // cmd 425 real capture 2026-12-28: vxlanSwitch:"" = off.
            "0", "false", "" -> "0"
            else -> null
        }
        else -> null
    }
}

/** Every cmd 425 switch present with a real 0/1 value. */
internal fun vpnSwitchesValid(json: JSONObject?): Boolean =
    json != null && VPN_SWITCH_KEYS.all { vpnSwitchValue(json, it) != null }

/**
 * Conflicting switches for [selfKey] from a cmd 425 answer, panel
 * rules (vpn.js / ipSec.js / gre.js): GRE, VXLAN and L2TPv3 conflict
 * with everything; IPSec conflicts with PPTP only, L2TP+IPSec is
 * allowed. [vpnMode] is the L2TP/PPTP mode ("0"/"1") relevant to the
 * check: the selected mode for the VPN card, the modem's current
 * mode for the IPSec card. Null when the answer is malformed or the
 * mode needed for the IPSec/PPTP decision is unknown (fail closed).
 */
internal fun vpnConflictOthers(
    json: JSONObject?,
    selfKey: String,
    vpnMode: String? = null
): List<String>? {
    if (!vpnSwitchesValid(json) || json == null) return null
    fun on(key: String) = vpnSwitchValue(json, key) == "1"
    val tunnels = listOf("greSwitch", "vxlanSwitch", "l2tpv3Switch")
    return when (selfKey) {
        "vpn_switch" -> {
            val others = tunnels.filter { on(it) }.toMutableList()
            if (on("ipsecSwitch")) {
                when (vpnMode) {
                    "1" -> others.add("ipsecSwitch")
                    "0" -> Unit // L2TP+IPSec is allowed by the panel.
                    else -> return null
                }
            }
            others
        }
        "ipsecSwitch" -> {
            val others = tunnels.filter { on(it) }.toMutableList()
            if (on("vpn_switch")) {
                when (vpnMode) {
                    "1" -> others.add("vpn_switch")
                    "0" -> Unit
                    else -> return null
                }
            }
            others
        }
        else -> VPN_SWITCH_KEYS.filter { it != selfKey && on(it) }
    }
}

/**
 * Panel blocks these tunnels in bridge mode (networkMode 7) or while
 * a conflicting VPN (cmd 425 switches) is on. Returns a Persian
 * error or null. [vpnMode] is only needed for the VPN/IPSec cards
 * (IPSec+PPTP forbidden, L2TP+IPSec ok); for IPSec it is read from
 * the modem (cmd 425 vpnMode, else cmd 272) when not supplied.
 */
internal suspend fun vpnConflictError(
    client: ModemClient,
    selfKey: String,
    vpnMode: String? = null
): String? {
    val mode = withContext(Dispatchers.IO) { client.getCmd(277, tr("حالت شبکه")) }
    val modeJson = mode.json
    if (!mode.ok || modeJson == null ||
        ModemClient.hasErrorIndicators(modeJson) ||
        modeJson.optString("networkMode") !in listOf("1", "2", "3", "4", "5", "7")
    ) {
        return tr("حالت شبکه خوانده نشد؛ روشن کردن تونل متوقف شد.")
    }
    if (modeJson.optString("networkMode") == "7") {
        return tr("در حالت پل (Bridge) این تونل قابل روشن کردن نیست.")
    }
    val vpn = withContext(Dispatchers.IO) { client.getCmd(425, tr("وضعیت VPNها")) }
    val json = vpn.json
    if (!vpn.ok || json == null || ModemClient.hasErrorIndicators(json) ||
        !vpnSwitchesValid(json)
    ) {
        return tr("وضعیت VPNهای دیگر خوانده نشد؛ روشن کردن متوقف شد.")
    }
    var effectiveMode = vpnMode
    if (selfKey == "ipsecSwitch" && effectiveMode == null &&
        vpnSwitchValue(json, "vpn_switch") == "1"
    ) {
        // PPTP+IPSec is forbidden, L2TP+IPSec is not: the current
        // VPN mode decides. cmd 425 may carry it; else cmd 272 does.
        effectiveMode = json.optString("vpnMode").takeIf { it in listOf("0", "1") }
        if (effectiveMode == null) {
            val vpnConfig = withContext(Dispatchers.IO) {
                client.getCmd(272, tr("VPN مودم"))
            }
            effectiveMode = vpnConfig.json?.optString("vpn_mode")
                ?.takeIf { vpnConfig.ok && it in listOf("0", "1") }
        }
        if (effectiveMode == null) {
            return tr("وضعیت VPNهای دیگر خوانده نشد؛ روشن کردن متوقف شد.")
        }
    }
    val others = vpnConflictOthers(json, selfKey, effectiveMode)
        ?: return tr("وضعیت VPNهای دیگر خوانده نشد؛ روشن کردن متوقف شد.")
    return if (others.isEmpty()) null
    else tr("یک VPN یا تونل دیگر روشن است؛ اول آن را خاموش کن.")
}

/** GRE tunnel: cmd 260. */
@Composable
internal fun GreCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "تونل GRE",
            cmd = 260,
            disconnectRisk = true,
            omitWhenSwitchOff = "greSwitch",
            fields = listOf(
                sw("greSwitch", "تونل GRE فعال باشد"),
                tx("url", "آدرس سرور GRE"),
                tx("peerIpValue", "IP طرف مقابل"),
                tx("greIpValue", "IP داخل تونل"),
                sw("greDefaultGW", "دروازه‌ی پیش‌فرض GRE"),
                tx("greNatSwitch", "NAT تونل GRE"),
                tx("workLevel", "سطح کاری GRE"),
                ro("greStatus", "وضعیت GRE (خواندنی)")
            ),
            note = tr("هشدار: تونل اشتباه ترافیک را به مقصد نامعلوم می‌فرستد یا ") + tr("اینترنت را قطع می‌کند؛ هم‌زمان با VPNهای دیگر روشنش نکن.")
        ),
        confirmText = tr("هشدار جدی: تونل GRE ترافیک را به مقصد دیگری می‌فرستد؛ آدرس اشتباه اینترنت را قطع یا ترافیک را افشا می‌کند."),
        requiredKeys = setOf("greSwitch"),
        validator = { values ->
            if (values["greSwitch"] != "1") null
            else if (!Validators.isValidHost(
                    Validators.normalizeHost(values["url"].orEmpty())
                ))
                tr("آدرس سرور GRE معتبر نیست.")
            else if (!Validators.isValidIpv4(norm(values["peerIpValue"])) ||
                !Validators.isValidIpv4(norm(values["greIpValue"])))
                tr("هر دو IP تونل GRE باید معتبر باشند.")
            else null
        },
        successCheck = { wifiFlagIs(it, "1") },
        preSave = { values ->
            if (values["greSwitch"] == "1") vpnConflictError(client, "greSwitch")
            else null
        },
        buildPayload = { values, _ ->
            val payload = JSONObject()
                .put("greSwitch", if (values["greSwitch"] == "1") "1" else "0")
            if (values["greSwitch"] == "1") {
                // IP-like host with Persian digits -> ASCII before sending.
                payload.put("url", Validators.normalizeHost(values["url"].orEmpty()))
                payload.put("tunnel", "tunnel_gre")
                payload.put("peerIpValue", norm(values["peerIpValue"]))
                payload.put("greIpValue", norm(values["greIpValue"]))
                payload.put(
                    "greDefaultGW",
                    if (values["greDefaultGW"] == "1") "1" else "0"
                )
                payload.put("greNatSwitch", norm(values["greNatSwitch"]))
                payload.put("workLevel", norm(values["workLevel"]))
            }
            payload
        }
    )
}

/**
 * One L2TPv3 tunnel against the panel rules (l2tpv3.js): name
 * required with no whitespace, both IPs real host addresses
 * (ipFormat), IDs unsigned 1..65536, and no duplicate
 * local+peer pair, name, or tunnel ID (either direction) against
 * [others].
 */
internal fun l2tpv3TunnelProblem(
    rule: JSONObject,
    others: List<JSONObject>
): String? {
    val name = rule.optString("name").trim()
    val localIp = norm(rule.optString("localIP"))
    val peerIp = norm(rule.optString("peerIP"))
    val idKeys = listOf(
        "tunnelID", "peertunnelID", "sessionID", "peersessionID"
    )
    fun idOf(obj: JSONObject, key: String): Int? =
        Validators.parseUnsignedInt(obj.optString(key))
    return when {
        name.isEmpty() || name.any { it.isWhitespace() } ->
            tr("نام تونل لازم است و نباید فاصله داشته باشد.")
        !Validators.isValidHostIpv4(localIp) ||
            !Validators.isValidHostIpv4(peerIp) ->
            tr("IP محلی یا IP طرف مقابل تونل درست نیست.")
        localIp == peerIp ->
            tr("IP محلی و IP طرف مقابل تونل نباید یکی باشد.")
        idKeys.any { key ->
            val n = idOf(rule, key)
            n == null || n !in 1..65536
        } -> tr("شناسه‌های تونل و جلسه باید بین ۱ تا ۶۵۵۳۶ باشند.")
        others.any { other ->
            norm(other.optString("localIP")) == localIp &&
                norm(other.optString("peerIP")) == peerIp
        } -> tr("تونلی با همین IP محلی و طرف مقابل قبلاً ثبت شده است.")
        others.any { it.optString("name").trim() == name } ->
            tr("نام تونل تکراری است.")
        others.any { other ->
            val otherIds = listOf(
                idOf(other, "tunnelID"), idOf(other, "peertunnelID")
            )
            idOf(rule, "tunnelID") in otherIds ||
                idOf(rule, "peertunnelID") in otherIds
        } -> tr("شناسه‌ی تونل تکراری است.")
        else -> null
    }
}

/**
 * L2TPv3: cmd 279. Switch and tunnels are saved in ONE POST
 * {l2tpv3Switch, success:true, datas:[...]} exactly like the panel.
 */
@Composable
internal fun L2tpv3Card(client: ModemClient) {
    val scope = rememberCoroutineScope()
    val tunnels = remember { mutableStateListOf<JSONObject>() }
    var loaded by remember { mutableStateOf(false) }
    var loadedOk by remember { mutableStateOf(false) }
    var switchOn by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }

    val fields = listOf(
        RuleField("name", tr("نام تونل")),
        RuleField("localIP", tr("IP محلی")),
        RuleField("peerIP", tr("IP طرف مقابل")),
        RuleField("tunnelID", tr("شناسه‌ی تونل")),
        RuleField("peertunnelID", tr("شناسه‌ی تونل طرف مقابل")),
        RuleField("sessionID", tr("شناسه‌ی جلسه")),
        RuleField("peersessionID", tr("شناسه‌ی جلسه‌ی طرف مقابل"))
    )

    suspend fun load() {
        busy = true
        val result = withContext(Dispatchers.IO) {
            client.getCmd(279, tr("L2TPv3 — تونل‌ها"))
        }
        val stateResult = withContext(Dispatchers.IO) {
            client.getCmd(398, tr("وضعیت L2TPv3"))
        }
        statusText = if (stateResult.ok) {
            stateResult.json?.optString("status").orEmpty()
        } else ""
        // Missing datas means an empty tunnel list (panel behaviour),
        // as long as the main switch state is known. A non-object entry
        // blocks saving instead of being silently dropped.
        // Panel: datas||[] and switch=="1" (missing = off + empty).
        val datasArray = ModemClient.datasList(result.json)
        val hasNonObject = result.ok && datasArray == null
        // A present-but-unknown main switch blocks saving instead
        // of reading as off (absent = off, like the panel). Tunnel
        // fields must be scalar when present.
        val switchOk = result.json == null ||
            !ModemClient.present(result.json, "l2tpv3Switch") ||
            isKnownSwitchValue(result.json.opt("l2tpv3Switch"))
        val tunnelFieldsOk = datasArray != null &&
            (0 until datasArray.length()).all { i ->
                val tunnel = datasArray.optJSONObject(i)
                tunnel != null && listOf(
                    "name", "localIP", "peerIP", "tunnelID",
                    "peertunnelID", "sessionID", "peersessionID", "state"
                ).all { key ->
                    !ModemClient.present(tunnel, key) ||
                        isScalarFieldValue(tunnel.opt(key))
                }
            }
        loadedOk = result.ok && result.json != null &&
            !ModemClient.hasErrorIndicators(result.json) &&
            datasArray != null && switchOk && tunnelFieldsOk
        if (loadedOk) {
            switchOn = knownSwitchOn(
                result.json?.opt("l2tpv3Switch")
            ) == true
            tunnels.clear()
            val datas = result.json?.optJSONArray("datas")
            if (datas != null) {
                for (i in 0 until datas.length()) {
                    datas.optJSONObject(i)?.let { tunnels.add(it) }
                }
            }
            if (statusError) {
                status = null
                statusError = false
            }
        }
        busy = false
        loaded = true
        if (!loadedOk) {
            status = if (hasNonObject) {
                tr("فهرست قانون‌ها مورد نامعتبر دارد؛ ذخیره غیرفعال است")
            } else {
                result.error ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
            }
            statusError = !result.unsupported
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("L2TPv3 — کلید اصلی و تونل‌ها")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(tr("L2TPv3 فعال باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = switchOn,
                onCheckedChange = { switchOn = it },
                enabled = loadedOk && !busy
            )
        }
        // Panel decodes cmd 398 status as a bitmask: bit i (LSB first)
        // is tunnel i connected state.
        val tunnelStates = remember(statusText) {
            val mask = statusText.toLongOrNull() ?: 0L
            (0 until 32).map { i -> (mask shr i) and 1L == 1L }
        }
        if (tunnels.isEmpty()) Text(tr("قانونی ثبت نشده است."), color = Muted)
        tunnels.forEachIndexed { index, tunnel ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Text(
                    "${tunnel.optString("name")} ${tunnel.optString("localIP")} ←→ " +
                        tunnel.optString("peerIP") + " • " +
                        if (tunnelStates.getOrElse(index) { false }) tr("متصل")
                        else tr("قطع"),
                    modifier = Modifier.weight(1f), fontSize = 14.sp
                )
                TextButton(
                    onClick = { editingIndex = index },
                    enabled = loadedOk && !busy
                ) { Text(tr("ویرایش")) }
                TextButton(
                    onClick = { tunnels.removeAt(index) },
                    enabled = loadedOk && !busy
                ) { Text(tr("حذف"), color = Color(0xFFFCA5A5)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { adding = true },
                enabled = !busy && loadedOk && tunnels.size < 32
            ) { Text(tr("افزودن قانون")) }
            Button(
                onClick = { confirmSave = true },
                enabled = !busy && loadedOk
            ) { Text(tr("ذخیره روی مودم")) }
            OutlinedButton(
                onClick = { scope.launch { load() } },
                enabled = !busy
            ) { Text(tr("خواندن دوباره")) }
        }
        Text(
            tr("هشدار: تونل لایه‌ی دو اشتباه شبکه‌ی خانه را به شبکه‌ی دیگری وصل می‌کند."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
    }

    val draft: JSONObject? = remember(adding, editingIndex) {
        when {
            adding -> JSONObject().apply {
                fields.forEach { put(it.key, it.defaultValue) }
                put("state", "0")
            }
            editingIndex != null && editingIndex!! in tunnels.indices ->
                tunnels[editingIndex!!]
            else -> null
        }
    }
    if (draft != null) {
        WifiRuleEditDialog(
            title = tr("L2TPv3 — تونل‌ها"),
            fields = fields,
            rule = draft,
            validateRule = { rule ->
                l2tpv3TunnelProblem(
                    rule,
                    tunnels.filterIndexed { index, _ ->
                        adding || index != editingIndex
                    }
                )
            },
            onDismiss = {
                adding = false
                editingIndex = null
            },
            onSave = { edited ->
                if (adding) tunnels.add(edited)
                else editingIndex?.let { tunnels[it] = edited }
                adding = false
                editingIndex = null
            }
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("ذخیره‌ی L2TPv3؟"),
            text = tr("هشدار جدی: L2TPv3 شبکه‌ی خانه را به شبکه‌ی دیگری وصل می‌کند؛ کلید اصلی و همه‌ی تونل‌ها با هم ذخیره می‌شوند و مقصد اشتباه امنیت شبکه را به خطر می‌اندازد."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                if (switchOn && tunnels.isEmpty()) {
                    status = tr("بدون هیچ تونلی نمی‌شود L2TPv3 را روشن کرد؛ اول یک تونل اضافه کن.")
                    statusError = true
                    return@ConfirmDialog
                }
                // Loaded tunnels are revalidated before enabling:
                // an invalid/duplicate tunnel from the modem must
                // not be switched on unexamined. Turning off stays
                // allowed with the list preserved as loaded.
                if (switchOn) {
                    val problem = tunnels.withIndex()
                        .firstNotNullOfOrNull { (index, tunnel) ->
                            l2tpv3TunnelProblem(
                                tunnel,
                                tunnels.filterIndexed { i, _ -> i != index }
                            )
                        }
                    if (problem != null) {
                        status = problem
                        statusError = true
                        return@ConfirmDialog
                    }
                }
                busy = true
                scope.launch {
                    if (switchOn) {
                        val gateError = vpnConflictError(client, "l2tpv3Switch")
                        if (gateError != null) {
                            busy = false
                            status = gateError
                            statusError = true
                            return@launch
                        }
                    }
                    val datas = JSONArray()
                    tunnels.forEachIndexed { index, tunnel ->
                        // Merge edits into the raw tunnel object so
                        // unknown modem fields survive the round-trip.
                        datas.put(
                            Validators.mergedJson(
                                tunnel,
                                JSONObject()
                                .put("localIP", norm(tunnel.optString("localIP")))
                                .put("peerIP", norm(tunnel.optString("peerIP")))
                                .put(
                                    "tunnelID",
                                    norm(tunnel.optString("tunnelID"))
                                )
                                .put(
                                    "peertunnelID",
                                    norm(tunnel.optString("peertunnelID"))
                                )
                                .put(
                                    "sessionID",
                                    norm(tunnel.optString("sessionID"))
                                )
                                .put(
                                    "peersessionID",
                                    norm(tunnel.optString("peersessionID"))
                                )
                                .put("name", tunnel.optString("name").trim())
                                .put(
                                    "state",
                                    tunnel.optString("state").ifEmpty { "0" }
                                )
                                .put("number", index.toString())
                            )
                        )
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            279, tr("L2TPv3 — تونل‌ها"),
                            JSONObject()
                                .put(
                                    "l2tpv3Switch",
                                    if (switchOn) "1" else "0"
                                )
                                .put("success", true)
                                .put("datas", datas)
                        )
                    }
                    busy = false
                    val ok = wifiSuccessTruthy(result)
                    status = if (ok) tr("ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) load()
                }
            }
        )
    }
}

/** VXLAN tunnel: cmd 332. */
@Composable
internal fun VxlanCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "تونل VXLAN",
            cmd = 332,
            disconnectRisk = true,
            omitWhenSwitchOff = "vxlanSwitch",
            fields = listOf(
                sw("vxlanSwitch", "VXLAN فعال باشد"),
                tx("tunnelName", "نام تونل"),
                nm("vni", "VNI (۰ تا ۱۶۷۷۷۲۱۵)"),
                nm("dstport", "پورت مقصد"),
                tx("remoteIP", "IP طرف مقابل")
            ),
            note = tr("هشدار: VXLAN اشتباه شبکه‌ی خانه را به شبکه‌ی دیگری وصل می‌کند؛ ") + tr("هم‌زمان با VPNهای دیگر روشنش نکن.")
        ),
        confirmText = tr("هشدار جدی: VXLAN شبکه‌ی خانه را به شبکه‌ی دیگری وصل می‌کند؛ مقصد اشتباه امنیت شبکه را به خطر می‌اندازد."),
        requiredKeys = setOf("vxlanSwitch"),
        validator = { values ->
            if (values["vxlanSwitch"] != "1") null
            else wifiRangeError(values, "vni", "VNI", 0..16777215)
                ?: wifiRangeError(values, "dstport", "پورت مقصد", 0..65535)
                ?: if (norm(values["tunnelName"]).length !in 1..15)
                    tr("نام تونل باید ۱ تا ۱۵ حرف باشد.")
                else if (!Validators.isValidIpv4(norm(values["remoteIP"])))
                    tr("IP طرف مقابل VXLAN درست نیست.") else null
        },
        successCheck = { it.ok && it.json != null && !ModemClient.hasErrorIndicators(it.json) },
        preSave = { values ->
            if (values["vxlanSwitch"] == "1")
                vpnConflictError(client, "vxlanSwitch") else null
        },
        buildPayload = { values, _ ->
            val payload = JSONObject()
                .put("vxlanSwitch", if (values["vxlanSwitch"] == "1") "1" else "0")
            if (values["vxlanSwitch"] == "1") {
                listOf("tunnelName", "vni", "dstport", "remoteIP").forEach {
                    payload.put(it, normForKey(it, values[it]))
                }
            }
            payload
        }
    )
}

/** 5G network slice: cmd 254. */
@Composable
internal fun SliceCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "برش شبکه‌ی 5G (Slice)",
            cmd = 254,
            omitWhenSwitchOff = "slice_sw",
            disconnectRisk = true,
            fields = listOf(
                sw("slice_sw", "برش شبکه فعال باشد"),
                tx("slice_dnn", "DNN"),
                tx("slice_appid", "شناسه‌ی برنامه (App ID)"),
                tx("slice_fqdn", "FQDN"),
                tx("ip", "IP"),
                nm("port", "پورت"),
                nm("proid", "شناسه‌ی پروتکل (۰ تا ۲۵۵)")
            ),
            note = tr("این قابلیت به پشتیبانی اپراتور نیاز دارد و روی سیم‌کارت معمولی ") + tr("معمولاً اثری ندارد؛ دست‌کم یکی از DNN یا App ID یا FQDN لازم است.")
        ),
        confirmText = tr("هشدار: برش شبکه‌ی 5G روی مودم اعمال می‌شود؛ تنظیم اشتباه اتصال دیتا را مختل می‌کند."),
        requiredKeys = setOf("slice_sw"),
        validator = { values ->
            when {
                values["slice_sw"] != "1" -> null
                norm(values["ip"]).isNotEmpty() &&
                    !Validators.isValidIpv4(norm(values["ip"])) ->
                    tr("IP برش شبکه درست نیست.")
                values["slice_dnn"].orEmpty().isBlank() &&
                    values["slice_appid"].orEmpty().isBlank() &&
                    values["slice_fqdn"].orEmpty().isBlank() ->
                    tr("دست‌کم یکی از DNN یا App ID یا FQDN لازم است.")
                else -> wifiRangeError(values, "port", "پورت", 1..65535, false)
                    ?: wifiRangeError(values, "proid", "شناسه‌ی پروتکل", 0..255, false)
            }
        },
        buildPayload = { values, _ ->
            val payload = JSONObject()
                .put("slice_sw", if (values["slice_sw"] == "1") "1" else "0")
            if (values["slice_sw"] == "1") {
                listOf(
                    "slice_dnn", "slice_appid", "slice_fqdn", "ip",
                    "port", "proid"
                ).forEach { payload.put(it, normForKey(it, values[it])) }
            }
            payload
        }
    )
}

/** eSIM: cmd 247 info, 249 reset, 250 download, 261 server URL. */
@Composable
internal fun EsimCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var infoOk by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<String?>(null) }
    var confirmResetSecond by remember { mutableStateOf(false) }

    suspend fun loadInfo() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(247, tr("اطلاعات eSIM"))
        }
        val json = result.json
        infoOk = result.ok && json != null &&
            !ModemClient.hasErrorIndicators(json) &&
            ModemClient.present(json, "esim_status") &&
            json.optString("esim_status").trim()
                .let { it.isNotEmpty() && it != "null" }
        info = if (infoOk) json else null
        loaded = true
        if (!infoOk) {
            if (esimNeutralNotice(result)) {
                // Empty/unsupported only: physical-SIM / no-eSIM
                // firmware is informational, not an error.
                status = tr("eSIM روی این مودم فعال نیست یا پشتیبانی نمی‌شود؛ دانلود و بازنشانی غیرفعال است.")
                statusError = false
            } else {
                // Network/session/error replies stay visible as errors.
                status = result.error
                    ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                statusError = true
            }
        } else if (statusError) {
            status = null
            statusError = false
        }
    }

    LaunchedEffect(Unit) { loadInfo() }

    val iccid = info?.optString("iccid").orEmpty()
    val hasProfile = iccid.isNotEmpty()

    fun runAction(action: String) {
        busy = true
        scope.launch {
            val cmd = if (action == "download") 250 else 249
            val result = withContext(Dispatchers.IO) {
                // Write-like GET: serialized under the POST mutex.
                client.actionCmd(
                    cmd,
                    if (action == "download") tr("دانلود eSIM")
                    else tr("بازنشانی eSIM")
                )
            }
            val json = result.json
            val ok = result.ok && json != null &&
                !ModemClient.hasErrorIndicators(json) &&
                json.has("flag") && json.optString("flag") == "1" &&
                json.has("isSuccess") && json.optString("isSuccess") == "0"
            status = if (ok) {
                if (action == "download") tr("eSIM نصب شد.")
                else tr("eSIM بازنشانی شد.")
            } else if (action == "download") {
                result.error ?: tr("دانلود eSIM ناموفق بود؛ کد خطا: %s")
                    .format(json?.optString("isSuccess").orEmpty())
            } else {
                result.error ?: tr("بازنشانی eSIM ناموفق بود")
            }
            statusError = !ok
            // busy held through the reload.
            if (ok) loadInfo()
            busy = false
        }
    }

    SectionCard(tr("اطلاعات eSIM")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
        } else {
            val json = info
            KeyValueRow(
                tr("وضعیت eSIM"),
                json?.optString("esim_status").orEmpty().ifEmpty { "-" }
            )
            KeyValueRow(
                tr("سازنده"),
                json?.optString("vendor").orEmpty().ifEmpty { "-" }
            )
            KeyValueRow(
                tr("نسخه‌ی SDK"),
                json?.optString("esim_sdk_version").orEmpty().ifEmpty { "-" }
            )
            KeyValueRow(
                "ICCID",
                if (iccid.length > 6) {
                    iccid.take(4) + "…" + iccid.takeLast(2)
                } else "-"
            )
        }
        Text(
            tr("اگر سیم‌کارت فیزیکی استفاده می‌کنی، این بخش را دست نزن."),
            color = Muted, fontSize = 13.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { scope.launch { loadInfo() } },
                enabled = !busy
            ) { Text(tr("خواندن دوباره")) }
            Button(
                onClick = { confirmAction = "download" },
                enabled = !busy && infoOk
            ) { Text(tr("دانلود و نصب eSIM")) }
        }
        Button(
            onClick = { confirmAction = "reset" },
            enabled = !busy && infoOk && hasProfile
        ) { Text(tr("بازنشانی eSIM")) }
        if (infoOk && !hasProfile) {
            Text(
                tr("پروفایل eSIM فعالی دیده نمی‌شود؛ بازنشانی غیرفعال است."),
                color = Muted, fontSize = 13.sp
            )
        }
    }
    WifiFormCard(
        client,
        FormSpec(
            title = "سرور eSIM",
            cmd = 261,
            disconnectRisk = true,
            fields = listOf(tx("esimUrl", "آدرس سرور eSIM")),
            note = "فقط آدرس رسمی اپراتور/سازنده را وارد کن."
        ),
        validator = { values ->
            val url = values["esimUrl"].orEmpty().trim()
            if (url.isNotEmpty() && !url.matches(Regex("https?://[^\\s]+"))) {
                tr("آدرس سرور eSIM باید با http:// یا https:// شروع شود.")
            } else null
        },
        successCheck = { wifiSuccessTruthy(it) }
    )

    confirmAction?.let { action ->
        ConfirmDialog(
            title = if (action == "download") tr("دانلود پروفایل eSIM؟")
            else tr("بازنشانی eSIM؟"),
            text = if (action == "download") {
                tr("هشدار: پروفایل eSIM از سرور دانلود و نصب می‌شود و ممکن است اتصال فعلی و سیم‌کارت فعال عوض شود.")
            } else {
                tr("هشدار جدی: پروفایل eSIM پاک می‌شود و برگشت‌پذیر نیست؛ ممکن است اتصال موبایل قطع شود.")
            },
            onDismiss = { confirmAction = null },
            onConfirm = {
                confirmAction = null
                if (action == "reset") confirmResetSecond = true
                else runAction(action)
            }
        )
    }
    if (confirmResetSecond) {
        ConfirmDialog(
            title = tr("تأیید نهایی بازنشانی eSIM؟"),
            text = tr("واقعاً مطمئنی؟ پروفایل eSIM برای همیشه پاک می‌شود و برای برگرداندنش باید دوباره از اپراتور بگیری."),
            onDismiss = { confirmResetSecond = false },
            onConfirm = {
                confirmResetSecond = false
                runAction("reset")
            }
        )
    }
}

/**
 * SIM network unlock (NCK): cmd 340. Code required, attempts shown, blocked
 * when exhausted or the feature is off, strong permanent-lock warning.
 */
@Composable
internal fun SimUnlockCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var loadedOk by remember { mutableStateOf(false) }
    var remainCount by remember { mutableStateOf("") }
    var functionSwitch by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }

    suspend fun load() {
        busy = true
        val result = withContext(Dispatchers.IO) {
            client.getCmd(
                340, tr("آنلاک سیم‌کارت (NCK)"),
                JSONObject().put("methods", "GET")
            )
        }
        loadedOk = result.ok && result.json != null &&
            !ModemClient.hasErrorIndicators(result.json) &&
            result.json.has("remainCount") &&
            result.json.has("functionSwitch")
        if (loadedOk) {
            remainCount = result.json?.optString("remainCount").orEmpty()
            functionSwitch = result.json?.optString("functionSwitch").orEmpty()
            if (statusError) {
                status = null
                statusError = false
            }
        }
        busy = false
        loaded = true
        if (!loadedOk) {
            status = result.error ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
            statusError = !result.unsupported
        }
    }

    LaunchedEffect(Unit) { load() }

    val remain = Validators.normalizeDigits(remainCount).trim().toIntOrNull()
    val exhausted = remain != null && remain <= 0
    val featureOff = functionSwitch.trim() == "0"
    // Unknown/empty/non-numeric state must never enable unlocking.
    val stateKnown = remain != null && functionSwitch.trim() in setOf("0", "1")

    SectionCard(tr("آنلاک سیم‌کارت (NCK)")) {
        Text(
            tr("هشدار: اگر مودم آنلاک است دست نزن؛ کد اشتباه می‌تواند آنلاک را بپراند یا مودم را برای همیشه قفل کند."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        KeyValueRow(
            tr("تعداد تلاش باقی‌مانده"),
            remainCount.ifEmpty { "-" }
        )
        KeyValueRow(
            tr("وضعیت قابلیت (۰=خاموش)"),
            functionSwitch.ifEmpty { "-" }
        )
        if (exhausted) {
            Text(
                tr("تلاش‌های آنلاک تمام شده است؛ دیگر کد وارد نکن، مودم ممکن است برای همیشه قفل شده باشد."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        }
        if (loadedOk && !stateKnown) {
            Text(
                tr("وضعیت تلاش‌ها یا قابلیت آنلاک مشخص نیست؛ آنلاک غیرفعال است."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        }
        if (featureOff) {
            Text(
                tr("قابلیت آنلاک روی این مودم خاموش است."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        }
        OutlinedTextField(
            value = code,
            onValueChange = {
                code = Validators.normalizeDigits(it)
                    .filter { c -> c in '0'..'9' }
            },
            label = { Text(tr("کد آنلاک NCK")) },
            singleLine = true,
            enabled = loadedOk && !busy && stateKnown && !exhausted && !featureOff,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            tr("هشدار: کد اشتباه از تلاش‌های باقی‌مانده کم می‌کند و ممکن است ") +
                tr("مودم برای همیشه روی اپراتور قفل شود. فقط کد رسمی را وارد کن."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { confirm = true },
                enabled = !busy && loadedOk && stateKnown && !exhausted &&
                    !featureOff && code.isNotEmpty() &&
                    code.all { it in '0'..'9' }
            ) { Text(tr("آنلاک کن")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("آنلاک سیم‌کارت با این کد؟"),
            text = tr("هشدار جدی: اگر کد اشتباه باشد یک تلاش از %s تلاش باقی‌مانده کم می‌شود و با تمام شدن تلاش‌ها مودم برای همیشه روی اپراتور قفل می‌شود. فقط کد رسمی آنلاک را وارد کن.")
                .format(remainCount.ifEmpty { "-" }),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                val normalizedCode = Validators.normalizeDigits(code).trim()
                if (!stateKnown || exhausted || featureOff) {
                    status = tr("وضعیت تلاش‌ها یا قابلیت آنلاک مشخص نیست؛ آنلاک غیرفعال است.")
                    statusError = true
                    return@ConfirmDialog
                }
                if (normalizedCode.isEmpty() ||
                    !normalizedCode.all { it in '0'..'9' }
                ) {
                    status = tr("کد آنلاک باید فقط رقم باشد؛ چیزی فرستاده نشد.")
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            340, tr("آنلاک سیم‌کارت (NCK)"),
                            JSONObject().put("unlock_nck_code", normalizedCode)
                        )
                    }
                    busy = false
                    val message = result.json?.optString("message").orEmpty()
                    val ok = result.ok && result.json != null &&
                        !ModemClient.hasErrorIndicators(result.json) &&
                        result.json.has("message") &&
                        message in setOf("0", "")
                    status = when {
                        ok -> tr("آنلاک انجام شد.")
                        message == "function close" ->
                            tr("قابلیت آنلاک روی این مودم خاموش است.")
                        else -> result.error ?: tr("آنلاک ناموفق بود؛ کد را بررسی کن.")
                    }
                    statusError = !ok
                    code = ""
                    // Reload only for remainCount; keep the result text
                    // (a wrong code must stay visible, it spent an
                    // attempt) even when the reload itself fails.
                    val keepStatus = status
                    val keepError = statusError
                    load()
                    if (loadedOk) {
                        status = keepStatus
                        statusError = keepError
                    } else {
                        status = tr("%s خواندن دوباره ناموفق بود؛ مقادیر نمایش‌داده‌شده ممکن است قدیمی باشند.")
                            .format(keepStatus.orEmpty())
                        statusError = true
                    }
                }
            }
        )
    }
}

/** MESH: cmd 314 switch/pairing + cmd 315 topology info. */
@Composable
internal fun MeshCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "MESH (شبکه‌ی مش)",
            cmd = 314,
            disconnectRisk = true,
            omitWhenSwitchOff = "mesh_switch",
            fields = listOf(
                sw("mesh_switch", "MESH فعال باشد"),
                ro("mesh_role", "نقش فعلی"),
                ro("curMode", "حالت فعلی (۱=کنترلر، ۲=عامل)")
            ),
            note = tr("هشدار: روشن/خاموش‌کردن MESH وای‌فای را از نو راه می‌اندازد و ممکن است مودم ری‌استارت شود؛ تنظیمات وای‌فای هم ممکن است عوض شود."),
            getExtra = JSONObject().put("networking", "0"),
            postExtra = JSONObject().put("networking", "0")
        ),
        requiredKeys = setOf("mesh_switch"),
        // reboot:"1" means the modem is restarting to apply MESH,
        // not that the save failed.
        successCheck = { wifiSuccessTruthy(it) },
        successMessage = { result, _ ->
            if (result.json?.optString("reboot") == "1") {
                tr("ذخیره شد؛ مودم در حال ری‌استارت است تا MESH اعمال شود. چند دقیقه صبر کن و بعد «خواندن دوباره» را بزن.")
            } else null
        },
        skipReload = { result, _ ->
            result.json?.optString("reboot") == "1"
        },
        reloadDelayFor = { values ->
            if (values["mesh_switch"] == "1") 0L else 60000L
        },
        confirmText = tr("روشن یا خاموش کردن MESH وای‌فای را از نو راه می‌اندازد؛ خاموش کردنش حدود یک دقیقه طول می‌کشد.")
    )

    // Pairing is only offered when the saved MESH state is known to be on;
    // it never silently turns MESH on.
    val scope = rememberCoroutineScope()
    var meshStateKnown by remember { mutableStateOf(false) }
    var meshSavedOn by remember { mutableStateOf(false) }
    var pairStatus by remember { mutableStateOf<String?>(null) }
    var pairError by remember { mutableStateOf(false) }
    var pairBusy by remember { mutableStateOf(false) }
    var pairConfirm by remember { mutableStateOf(false) }
    var topology by remember { mutableStateOf<String?>(null) }
    var topologyError by remember { mutableStateOf<String?>(null) }
    var topologyUnsupported by remember { mutableStateOf(false) }
    var topologyBusy by remember { mutableStateOf(false) }

    suspend fun loadMeshState() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(
                314, tr("MESH (شبکه‌ی مش)"),
                JSONObject().put("networking", "0")
            )
        }
        val json = result.json
        meshStateKnown = result.ok && json != null &&
            !ModemClient.hasErrorIndicators(json) && json.has("mesh_switch")
        meshSavedOn = meshStateKnown && json?.optString("mesh_switch") == "1"
        if (!meshStateKnown) {
            pairStatus = result.error
                ?: tr("وضعیت MESH خوانده نشد؛ جفت‌سازی غیرفعال است.")
            pairError = !result.unsupported
        } else if (pairError) {
            pairStatus = null
            pairError = false
        }
    }

    suspend fun loadTopology() {
        topologyBusy = true
        val result = withContext(Dispatchers.IO) {
            client.getCmd(315, tr("نقشه‌ی شبکه‌ی MESH"))
        }
        topologyBusy = false
        val json = result.json
        when {
            !result.ok || json == null -> {
                topology = null
                topologyError = result.error
                    ?: tr("نقشه‌ی شبکه‌ی MESH خوانده نشد.")
                topologyUnsupported = result.unsupported
            }
            json.optString("message") == "0" -> {
                topology = json.optString("tuopuData")
                    .ifEmpty { tr("داده‌ی توپولوژی خالی است.") }
                topologyError = null
                topologyUnsupported = false
            }
            // message "1" = normalError (mesh off), else = noSupport:
            // both are a plain unsupported/off state, not a read error.
            else -> {
                topology = tr("نقشه‌ی MESH روی این فریمور پشتیبانی نمی‌شود یا MESH خاموش است.")
                topologyError = null
            }
        }
    }

    LaunchedEffect(Unit) {
        loadMeshState()
        loadTopology()
    }

    SectionCard(tr("جفت‌سازی MESH")) {
        StatusLine(pairStatus, pairError)
        Text(
            tr("شروع جفت‌سازی با دستگاه مش دوم؛ اول MESH بالا باید روشن و ذخیره شده باشد."),
            color = Muted, fontSize = 13.sp
        )
        if (meshStateKnown && !meshSavedOn) {
            Text(
                tr("MESH الان خاموش است؛ جفت‌سازی تا روشن و ذخیره‌کردن MESH غیرفعال است و خودش MESH را روشن نمی‌کند."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { scope.launch { loadMeshState(); if (meshSavedOn) pairConfirm = true } },
                enabled = !pairBusy && meshStateKnown && meshSavedOn
            ) { Text(tr("شروع جفت‌سازی")) }
            OutlinedButton(
                onClick = { scope.launch { loadMeshState() } },
                enabled = !pairBusy
            ) { Text(tr("خواندن دوباره")) }
        }
    }
    if (pairConfirm) {
        ConfirmDialog(
            title = tr("شروع جفت‌سازی MESH؟"),
            text = tr("مودم وارد حالت جفت‌سازی می‌شود؛ دستگاه مش دوم را نزدیک مودم روشن کن. وای‌فای ممکن است لحظه‌ای قطع شود."),
            onDismiss = { pairConfirm = false },
            onConfirm = {
                pairConfirm = false
                pairBusy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            314, tr("جفت‌سازی MESH"),
                            JSONObject().put("mesh_switch", "1")
                                .put("networking", "1")
                        )
                    }
                    pairBusy = false
                    val rebooting =
                        result.json?.optString("reboot") == "1"
                    val ok = wifiSuccessTruthy(result)
                    pairStatus = when {
                        ok && rebooting ->
                            tr("ذخیره شد؛ مودم در حال ری‌استارت است تا MESH اعمال شود. چند دقیقه صبر کن و بعد «خواندن دوباره» را بزن.")
                        ok -> tr("جفت‌سازی شروع شد؛ دستگاه دوم را نزدیک مودم روشن کن.")
                        else -> result.error ?: tr("جفت‌سازی ناموفق بود")
                    }
                    pairError = !ok
                }
            }
        )
    }

    SectionCard(tr("نقشه‌ی شبکه‌ی MESH")) {
        StatusLine(topologyError, !topologyUnsupported)
        if (topology == null && topologyError == null) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
        } else if (topology != null) {
            Text(topology.orEmpty(), fontSize = 13.sp)
        }
        Text(
            tr("داده‌ی خام توپولوژی از مودم؛ اگر MESH خاموش باشد ممکن است خالی باشد."),
            color = Muted, fontSize = 13.sp
        )
        OutlinedButton(
            onClick = { scope.launch { loadTopology() } },
            enabled = !topologyBusy
        ) { Text(tr("خواندن دوباره")) }
    }
}

/**
 * Intelligent antenna: cmd 363 GET antenna_status/manual_status.
 * The direction POST is model-gated to X25/X12 in the panel and appears
 * unsupported on X28, so this is info-only with no broken save form.
 */
@Composable
internal fun AntennaCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var antennaStatus by remember { mutableStateOf("") }
    var manualStatus by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    suspend fun load() {
        busy = true
        val result = withContext(Dispatchers.IO) {
            client.getCmd(363, tr("آنتن هوشمند — وضعیت"))
        }
        busy = false
        val json = result.json
        val ok = result.ok && json != null &&
            !ModemClient.hasErrorIndicators(json) &&
            (json.has("antenna_status") || json.has("manual_status"))
        if (ok && json != null) {
            antennaStatus = json.optString("antenna_status")
            manualStatus = json.optString("manual_status")
            if (statusError) {
                status = null
                statusError = false
            }
        } else {
            antennaStatus = ""
            manualStatus = ""
            status = result.error
                ?: tr("وضعیت آنتن هوشمند خوانده نشد؛ احتمالاً روی X28 Pro پشتیبانی نمی‌شود.")
            statusError = !result.unsupported
        }
        loaded = true
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("آنتن هوشمند — وضعیت")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
        } else {
            KeyValueRow(
                tr("وضعیت آنتن"),
                when (antennaStatus.lowercase()) {
                    "auto", "0", "" -> tr("خودکار (Auto)")
                    else -> antennaStatus
                }
            )
            KeyValueRow(tr("حالت آنتن"), tr("خودکار (Auto)"))
            if (manualStatus.isNotBlank()) {
                KeyValueRow(tr("وضعیت دستی آنتن"), manualStatus)
            }
        }
        Text(
            tr("در پنل این مودم آنتن فقط حالت خودکار (Auto) دارد و گزینه‌ی دستی ندارد؛ وضعیت بالا فقط خواندنی است."),
            color = Muted, fontSize = 13.sp
        )
        OutlinedButton(
            onClick = { scope.launch { load() } },
            enabled = !busy
        ) { Text(tr("خواندن دوباره")) }
    }
}

/** WAN link detection: cmd 336. */
@Composable
internal fun WanLinkDetectCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "تشخیص قطع اینترنت (WAN Link Detect)",
            cmd = 336,
            disconnectRisk = true,
            fields = listOf(
                sw("wanLinkDetectSwitch", "تشخیص قطع فعال باشد"),
                nm("wanLinkDetectCheckTime", "فاصله‌ی بررسی (ثانیه، ۱ تا ۱۸۰۰)"),
                ch(
                    "checkWanLinkDetectMode", "روش بررسی",
                    "0" to "خودکار", "3" to "DNS", "2" to "NTP"
                ),
                tx("wanLinkDetectIP1", "IP بررسی ۱"),
                tx("wanLinkDetectIP2", "IP بررسی ۲"),
                tx("wanLinkDetectIP3", "IP بررسی ۳"),
                ch(
                    "LinkDetectAction", "اقدام هنگام قطع",
                    "0" to "فقط بررسی", "1" to "ری‌استارت مودم"
                ),
                nm("reboot_wait_time", "انتظار پیش از ری‌استارت (دقیقه، ۳ تا ۳۰)"),
                sw("dnsv4_server_sw", "سرور DNS IPv4 دستی"),
                tx("dnsv4_server1", "DNS IPv4 اول"),
                tx("dnsv4_server2", "DNS IPv4 دوم"),
                tx("dnsv4_server3", "DNS IPv4 سوم"),
                sw("dnsv6_server_sw", "سرور DNS IPv6 دستی"),
                tx("dnsv6_server1", "DNS IPv6 اول"),
                tx("dnsv6_server2", "DNS IPv6 دوم"),
                tx("dnsv6_server3", "DNS IPv6 سوم"),
                ro("wan_mode", "حالت WAN فعلی"),
                // Reported by the GET (capture 2026-12-28) but
                // not in the panel's POST payload
                // (wanLinkDetectSetting.js): read-only, never
                // editable-but-not-sent.
                ro("dial_wait_time", "انتظار شماره‌گیری (ثانیه، خواندنی)"),
                ro("selectType", "نوع انتخاب WAN (خواندنی)"),
                ro("LinkMode", "حالت پیوند (LinkMode، خواندنی)"),
                ro("IpVersion", "نسخه‌ی IP بررسی (خواندنی)")
            ),
            getExtra = JSONObject().put("methods", "GET"),
            note = tr("اگر اقدام را روی ری‌استارت بگذاری، قطع موقت اینترنت اپراتور ") + tr("مودم را خودکار ری‌استارت می‌کند.")
        ),
        // wan_mode is informational only; some firmware omits it.
        requiredKeys = setOf(
            "wanLinkDetectSwitch", "wanLinkDetectCheckTime"
        ),
        postLoad = { values, json ->
            // wan_mode 5/7 forces the detect switch on in the panel.
            if (json?.optString("wan_mode") in listOf("5", "7")) {
                values["wanLinkDetectSwitch"] = "1"
            }
        },
        validator = { values ->
            // Turning detect off is never blocked by dependents
            // (wan_mode 5/7 forces it on in the panel, so then the
            // dependents still validate).
            if (values["wanLinkDetectSwitch"] != "1" &&
                values["wan_mode"] !in listOf("5", "7")
            ) null
            else wifiRangeError(values, "wanLinkDetectCheckTime", "فاصله‌ی بررسی", 1..1800, false)
                ?: wifiRangeError(values, "reboot_wait_time", "انتظار پیش از ری‌استارت", 3..30, false)
                ?: if (values["LinkDetectAction"] == "1" &&
                    60 * (normInt(values["reboot_wait_time"]) ?: 0) <
                    (normInt(values["wanLinkDetectCheckTime"]) ?: 0)
                ) tr("انتظار ری‌استارت باید دست‌کم به اندازه‌ی فاصله‌ی بررسی باشد.")
                else if (listOf(
                        "wanLinkDetectIP1", "wanLinkDetectIP2",
                        "wanLinkDetectIP3"
                    ).any { key ->
                        val ip = norm(values[key])
                        // Capture: IP3 is a hostname (www.qq.com).
                        ip.isNotEmpty() && !Validators.isValidHost(ip)
                    }
                ) tr("IP بررسی قطع اینترنت درست نیست.")
                else if (values["dnsv4_server_sw"] == "1" &&
                    listOf("dnsv4_server1", "dnsv4_server2", "dnsv4_server3")
                        .any { key ->
                            val ip = norm(values[key])
                            ip.isNotEmpty() && !Validators.isValidIpv4(ip)
                        }
                ) tr("DNS IPv4 دستی درست نیست.")
                else if (values["dnsv6_server_sw"] == "1" &&
                    listOf("dnsv6_server1", "dnsv6_server2", "dnsv6_server3")
                        .any { key ->
                            val ip = norm(values[key])
                            ip.isNotEmpty() && !isValidIpv6Loose(ip)
                        }
                ) tr("DNS IPv6 دستی درست نیست.")
                else null
        },
        successCheck = { it.ok && it.json != null && !ModemClient.hasErrorIndicators(it.json) },
        buildPayload = { values, json ->
            // Panel sends the switch (and the two timers) as numbers.
            val forcedOn = values["wan_mode"] in listOf("5", "7")
            val detectOn = forcedOn || values["wanLinkDetectSwitch"] == "1"
            // Turning off preserves loaded dependents instead of
            // sending half-edited invalid values.
            fun eff(key: String): String = if (detectOn) {
                values[key].orEmpty()
            } else {
                json?.optString(key).orEmpty()
            }
            val payload = JSONObject()
                .put(
                    "wanLinkDetectSwitch",
                    if (forcedOn || values["wanLinkDetectSwitch"] == "1") 1 else 0
                )
            normInt(eff("wanLinkDetectCheckTime"))?.let {
                payload.put("wanLinkDetectCheckTime", it)
            }
            normInt(eff("reboot_wait_time"))?.let {
                payload.put("reboot_wait_time", it)
            }
            // Omit fields the panel did not send (unless filled here)
            // instead of writing them back as empty.
            listOf(
                "checkWanLinkDetectMode", "wanLinkDetectIP1",
                "wanLinkDetectIP2", "wanLinkDetectIP3", "LinkDetectAction",
                "dnsv4_server1", "dnsv4_server2", "dnsv4_server3",
                "dnsv6_server1", "dnsv6_server2", "dnsv6_server3"
            ).forEach {
                if (json?.has(it) == true || norm(eff(it)).isNotEmpty()) {
                    payload.put(it, norm(eff(it)))
                }
            }
            listOf("dnsv4_server_sw", "dnsv6_server_sw").forEach {
                if (json?.has(it) == true || eff(it) == "1") {
                    payload.put(it, sw01(eff(it)))
                }
            }
            payload
        }
    )
}

/** NR RSRP threshold: cmd 293. */
@Composable
internal fun NrThresholdCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "آستانه‌ی سیگنال 5G (NR RSRP)",
            cmd = 293,
            fields = listOf(
                nm("rsrpThreshold", "آستانه (۰=خاموش، ‎-۱۳۰ تا ‎-۵۰)", "0")
            ),
            note = "پایین‌تر از این آستانه مودم ممکن است از 5G به 4G برگردد."
        ),
        validator = { values ->
            val n = normInt(values["rsrpThreshold"])
            if (n == null || (n != 0 && n !in -130..-50))
                tr("آستانه باید ۰ (خاموش) یا عددی بین ‎-۱۳۰ تا ‎-۵۰ باشد.")
            else null
        },
        successCheck = { wifiSuccessTruthy(it) }
    )
}

/** Multiple APN (panel APN Settings > Multiple APN), cmd 130. */
@Composable
internal fun MultiApnCard(client: ModemClient) {
    DynamicIndexedCard(
        client = client, cmd = 130, title = "APN چندگانه (Multiple APN)",
        note = tr("APNهای اضافی پنل؛ پروفایل فعال با آن‌ها اشتباه نشود."),
        confirmText = tr("هشدار: ذخیره‌ی APN چندگانه ممکن است اینترنت را قطع و وصل کند. ادامه می‌دهی؟"),
        indexBase = 1, allowAddRemove = false, maxCount = 15,
        getExtra = JSONObject().put("methods", "GET"), counterKey = "multiApnNum",
        detectCount = { normInt(it?.optString("multiApnNum")) ?: -1 },
        fieldsFor = { i -> listOf(
            sw("apnSwitch$i", tr("APN %s فعال باشد").format(i)),
            tx("apnProfileName$i", tr("APN %s — نام پروفایل").format(i)),
            sw("apnNat$i", tr("APN %s — NAT").format(i)),
            tx("apnName$i", tr("APN %s — نام APN").format(i)),
            nm("apnMTU$i", tr("APN %s — MTU").format(i)),
            ch("pppType$i", tr("APN %s — نوع IP").format(i), "IP" to "IPv4", "IPV6" to "IPv6", "IPV4V6" to "IPv4+IPv6"),
            ch("authType$i", tr("APN %s — احراز هویت").format(i),
                "0" to "بدون احراز هویت", "1" to "PAP", "2" to "CHAP", "3" to "PAP/CHAP"),
            tx("pppUsername$i", tr("APN %s — نام کاربری").format(i)),
            pw("pppPasswd$i", tr("APN %s — رمز").format(i))
        ) },
        validatorFor = { values, count, _ ->
            (1..count).firstNotNullOfOrNull { i ->
                if (values["apnSwitch$i"] != "1") null else {
                    val mtu = normInt(values["apnMTU$i"])
                    when {
                        values["apnProfileName$i"].orEmpty().isBlank() ->
                            tr("نام پروفایل APN فعال لازم است.")
                        mtu == null || mtu !in 576..1500 ->
                            tr("MTU APN باید بین ۵۷۶ تا ۱۵۰۰ باشد.")
                        else -> null
                    }
                }
            }
        },
        successCheck = { wifiMessageZero(it) },
        buildPayloadFor = { values, count, _ ->
            val p = JSONObject()
            for (i in 1..count) {
                p.put("apnSwitch$i", sw01(values["apnSwitch$i"]))
                p.put("apnProfileName$i", values["apnProfileName$i"].orEmpty())
                p.put("apnNat$i", sw01(values["apnNat$i"]))
                p.put("apnName$i", norm(values["apnName$i"]))
                p.put("apnMTU$i", norm(values["apnMTU$i"]))
                p.put("pppType$i", values["pppType$i"].orEmpty())
                p.put("authType$i", values["authType$i"].orEmpty())
                p.put("pppUsername$i", values["pppUsername$i"].orEmpty())
                p.put("pppPasswd$i", values["pppPasswd$i"].orEmpty())
            }
            p
        }
    )
}

/** Multiple DHCP (panel Device > DHCP > Multiple DHCP), cmd 289. Count from lanMark bits. */
internal fun multiDhcpCount(lanMark: String?): Int {
    val v = lanMark?.trim()?.toLongOrNull(16) ?: return -1
    val low = (v and 0xFFFF).toString(2)
    return if (low == "0") 0 else low.length - 1
}

/** lanMark for [count] extra LANs: low bits all-ones (panel appends
 * "1" per add), VLAN high part preserved from the loaded value. */
internal fun multiDhcpLanMark(loaded: String?, count: Int): String {
    val vlanHex = loaded?.trim()?.dropLast(4)?.toLongOrNull(16)
        ?.and(0xFFFF)?.toString(16).orEmpty()
    val low = ((1 shl (count + 1)) - 1).toString(16).padStart(4, '0')
    return (vlanHex + low).toLongOrNull(16)?.toString(16) ?: low
}

/**
 * Multiple-DHCP save gate: every LAN's address/mask, pool (ordered,
 * inside its subnet, excluding the LAN address and network/
 * broadcast), DNS, lease time, IPv6 set and bind-port hex are
 * validated because all of them are written back on save; LAN
 * subnets must not overlap each other.
 */
internal fun multiDhcpProblem(
    values: Map<String, String>,
    count: Int
): String? {
    val subnets = mutableListOf<Pair<Long, Long>>()
    for (i in 1..count) {
        val lanIp = norm(values["lanIp$i"])
        val mask = norm(values["netMask$i"])
        val on = values["dhcpServer$i"] == "1"
        val begin = norm(values["ipBegin$i"])
        val end = norm(values["ipEnd$i"])
        val expire = Validators.parseUnsignedInt(
            norm(values["expireTime$i"]).removeSuffix("h")
        )
        val bindPort = norm(values["bindPort$i"])
        val ipv6Mode = norm(values["ipv6_mode$i"])
        val ipv6Any = listOf(
            "ipv6_startIp$i", "ipv6_endIp$i",
            "ipv6_main_dns$i", "ipv6_vice_dns$i"
        ).any { norm(values[it]).isNotEmpty() }
        val problem = when {
            !Validators.isValidIpv4(lanIp) || !isValidNetmask(mask) ->
                tr("IP یا ماسک یکی از LANها درست نیست.")
            isLanNetworkOrBroadcast(lanIp, lanIp, mask) ->
                tr("IP مودم در یکی از LANها آدرس شبکه یا پخش است.")
            expire == null || expire !in 1..168 ->
                tr("مدت اجاره‌ی یکی از LANها باید بین ۱ تا ۱۶۸ ساعت باشد.")
            listOf("mainDns$i", "viceDns$i").any { key ->
                val dns = norm(values[key])
                dns.isNotEmpty() && !Validators.isValidIpv4(dns)
            } -> tr("DNS یکی از LANها درست نیست.")
            on && (begin.isEmpty() || end.isEmpty()) ->
                tr("بازه‌ی DHCP یا مدت اجاره‌ی یکی از LANها درست نیست.")
            (begin.isEmpty() != end.isEmpty()) ->
                tr("بازه‌ی DHCP یا مدت اجاره‌ی یکی از LANها درست نیست.")
            begin.isNotEmpty() &&
                (!Validators.isValidIpv4(begin) ||
                    !Validators.isValidIpv4(end) ||
                    !Validators.isIpRangeOrdered(begin, end)) ->
                tr("بازه‌ی DHCP یا مدت اجاره‌ی یکی از LANها درست نیست.")
            begin.isNotEmpty() &&
                (ipInLanSubnet(begin, lanIp, mask) != true ||
                    ipInLanSubnet(end, lanIp, mask) != true) ->
                tr("بازه‌ی DHCP یکی از LANها باید داخل زیرشبکه‌ی خودش باشد.")
            begin.isNotEmpty() &&
                (ipRangeContains(begin, end, lanIp) ||
                    isLanNetworkOrBroadcast(begin, lanIp, mask) ||
                    isLanNetworkOrBroadcast(end, lanIp, mask)) ->
                tr("بازه‌ی DHCP یکی از LANها نباید شامل IP مودم یا آدرس شبکه/پخش باشد.")
            bindPort.isNotEmpty() &&
                (bindPort.length > 8 ||
                    bindPort.any { it !in "0123456789abcdefABCDEF" }) ->
                tr("پورت‌های متصل یکی از LANها باید هگز باشد.")
            // An absent IPv6 set (mode and fields all empty) stays
            // absent-compatible; anything present must validate.
            ipv6Mode.isNotEmpty() || ipv6Any -> dhcpIpv6Problem(
                ipv6Mode, values["ipv6_startIp$i"],
                values["ipv6_endIp$i"], values["ipv6_main_dns$i"],
                values["ipv6_vice_dns$i"]
            )
            else -> null
        }
        if (problem != null) return problem
        val lanLong = Validators.ipv4ToLong(lanIp) ?: return tr("IP یا ماسک یکی از LANها درست نیست.")
        val maskLong = Validators.ipv4ToLong(mask) ?: return tr("IP یا ماسک یکی از LANها درست نیست.")
        val network = lanLong and maskLong
        val broadcast = network or (maskLong.inv() and 0xFFFFFFFFL)
        if (subnets.any { (otherNetwork, otherBroadcast) ->
                network <= otherBroadcast && otherNetwork <= broadcast
            }
        ) {
            return tr("زیرشبکه‌های LANها نباید با هم هم‌پوشانی داشته باشند.")
        }
        subnets.add(network to broadcast)
    }
    return null
}

@Composable
internal fun MultiDhcpCard(client: ModemClient) {
    DynamicIndexedCard(
        client = client, cmd = 289, title = "DHCP چندگانه (Multiple DHCP)",
        note = tr("روی این فریمور DHCP چندگانه عملاً پشتیبانی نمی‌شود (پورت‌ها جز USB غیرفعال‌اند)؛ این بخش فقط برای مشاهده است و تغییرش توصیه نمی‌شود."),
        indexBase = 1, allowAddRemove = false, maxCount = 15,
        getExtra = JSONObject().put("methods", "GET"),
        requiredExtraKeys = setOf("lanMark"),
        confirmText = tr("هشدار جدی: DHCP چندگانه روی مودم اعمال می‌شود؛ تنظیم اشتباه دسترسی به پنل را قطع می‌کند."),
        detectCount = { multiDhcpCount(it?.optString("lanMark")) },
        fieldsFor = { i -> listOf(
            tx("lanIp$i", tr("LAN %s — IP مودم").format(i)),
            tx("netMask$i", tr("LAN %s — ماسک شبکه").format(i), "255.255.255.0"),
            sw("dhcpServer$i", tr("LAN %s — سرور DHCP").format(i)),
            tx("mainDns$i", tr("LAN %s — DNS اصلی").format(i)),
            tx("viceDns$i", tr("LAN %s — DNS دوم").format(i)),
            tx("ipBegin$i", tr("LAN %s — شروع بازه").format(i)),
            tx("ipEnd$i", tr("LAN %s — پایان بازه").format(i)),
            nm("expireTime$i", tr("LAN %s — مدت اجاره (ساعت)").format(i), "24"),
            ch("ipv6_mode$i", tr("LAN %s — حالت IPv6").format(i),
                "0" to "بدون حالت (Stateless)", "1" to "با حالت (Stateful)", "2" to "SLAAC"),
            tx("ipv6_startIp$i", tr("LAN %s — شروع IPv6").format(i)),
            tx("ipv6_endIp$i", tr("LAN %s — پایان IPv6").format(i)),
            tx("ipv6_main_dns$i", tr("LAN %s — DNS اصلی IPv6").format(i)),
            tx("ipv6_vice_dns$i", tr("LAN %s — DNS دوم IPv6").format(i)),
            tx("bindPort$i", tr("LAN %s — پورت‌های متصل (هگز، مثل پنل)").format(i))
        ) },
        validatorFor = { values, count, _ ->
            multiDhcpProblem(values, count)
        },
        successCheck = { wifiFlagIs(it, "0") },
        buildPayloadFor = { values, count, loaded ->
            val p = JSONObject()
            // Panel rebuilds lanMark from the list count, keeping the
            // VLAN high part (dhcpSettingMulti.js btnSaveList).
            p.put("lanMark", multiDhcpLanMark(loaded?.optString("lanMark"), count))
            for (i in 1..count) {
                p.put("lanIp$i", norm(values["lanIp$i"]))
                p.put("netMask$i", norm(values["netMask$i"]))
                p.put("dhcpServer$i", if (values["dhcpServer$i"] == "1") 1 else 0)
                p.put("mainDns$i", norm(values["mainDns$i"]))
                p.put("viceDns$i", norm(values["viceDns$i"]))
                p.put("ipBegin$i", norm(values["ipBegin$i"]))
                p.put("ipEnd$i", norm(values["ipEnd$i"]))
                p.put("expireTime$i", norm(values["expireTime$i"]).removeSuffix("h") + "h")
                p.put("ipv6_mode$i", values["ipv6_mode$i"].orEmpty().ifEmpty { "0" })
                p.put("ipv6_startIp$i", norm(values["ipv6_startIp$i"]))
                p.put("ipv6_endIp$i", norm(values["ipv6_endIp$i"]))
                p.put("ipv6_main_dns$i", norm(values["ipv6_main_dns$i"]))
                p.put("ipv6_vice_dns$i", norm(values["ipv6_vice_dns$i"]))
                val bp = norm(values["bindPort$i"])
                if (bp.isNotEmpty()) p.put("bindPort$i", bp)
            }
            p
        }
    )
}

/**
 * IPSec dependents that must be known before saving ON: every
 * field the payload sends for the chosen connect type. Absent
 * from the GET and still blank here blocks saving ON (turning
 * OFF, which posts only the switch, is always allowed); no
 * panel-default values are invented for omitted fields.
 */
internal fun ipsecSaveOnBlocked(
    values: Map<String, String>,
    loaded: JSONObject?
): Boolean {
    if (values["ipsecSwitch"] != "1") return false
    val keys = mutableSetOf(
        "ruleName", "connectType", "mtu", "peerIp", "ikeVersion",
        "ikeEncrypt", "ikeDic", "preshare", "ikeGroup",
        "ikeLifeTime", "ikeDpdSwitch", "ikeDpddelay",
        "ikeDpdtimeout", "lifeTime", "encrypt", "dic", "group"
    )
    if (values["connectType"] == "tunnel") {
        keys += setOf(
            "localIp", "localSubnetIp", "localMask",
            "peerSubnetIp", "peerMask"
        )
    }
    // ikeDpdSwitch blank in the capture while off: a switch the
    // user leaves off needs no loaded value (payload sends "0"
    // only as the explicit off state of a form being turned on
    // with every other dependent known).
    return keys.any { key ->
        key != "ikeDpdSwitch" &&
            (loaded == null || !ModemClient.present(loaded, key) ||
                !isScalarFieldValue(loaded.opt(key))) &&
            values[key].orEmpty().isBlank()
    }
}

/** IPSec VPN (panel Device > VPN > IPSec), cmd 281 subcmd 0; success flag=="1". */
@Composable
internal fun IpsecCard(client: ModemClient) {
    WifiFormCard(
        client,
        FormSpec(
            title = "VPN آی‌پی‌سک (IPSec)", cmd = 281,
            disconnectRisk = true,
            getExtra = JSONObject().put("subcmd", 0),
            postExtra = JSONObject().put("subcmd", 0),
            omitWhenSwitchOff = "ipsecSwitch",
            note = "با GRE/L2TPv3/VXLAN و VPN دیگر هم‌زمان فعال نمی‌شود؛ پنل خودش جلوی تداخل را می‌گیرد.",
            fields = listOf(
                sw("ipsecSwitch", "IPSec فعال باشد"),
                ro("vpnSwitch", "وضعیت VPN عمومی (خواندنی)"),
                ro("vpnMode", "حالت VPN عمومی (خواندنی)"),
                tx("ruleName", "نام قانون"),
                ch("connectType", "نوع اتصال", "tunnel" to "Tunnel", "transport" to "Transport"),
                nm("mtu", "MTU"),
                tx("localIp", "IP محلی"), tx("localSubnetIp", "زیرشبکه‌ی محلی"),
                tx("localMask", "ماسک محلی"),
                tx("peerIp", "IP طرف مقابل"), tx("peerSubnetIp", "زیرشبکه‌ی طرف مقابل"),
                tx("peerMask", "ماسک طرف مقابل"),
                ch("ikeVersion", "نسخه‌ی IKE", "1" to "IKE V1", "2" to "IKE V2"),
                ch(
                    "ikeEncrypt", "رمزنگاری IKE",
                    "des" to "des", "3des" to "3des", "aes128" to "aes-128",
                    "aes192" to "aes-192", "aes256" to "aes-256"
                ),
                ch(
                    "ikeDic", "احراز IKE",
                    "md5" to "md5", "sha1" to "sha1", "sha256" to "sha256"
                ),
                pw("preshare", "کلید مشترک (PSK)"),
                ch(
                    "ikeGroup", "گروه IKE (Diffie-Hellman)",
                    "modp768" to "Group1(768 Bit)",
                    "modp1024" to "Group2(1024 Bit)",
                    "modp1536" to "Group5(1536 Bit)",
                    "modp2048" to "Group14(2048 Bit)"
                ),
                nm("ikeLifeTime", "عمر IKE (ساعت)"),
                sw("ikeDpdSwitch", "تشخیص قطع همتا (DPD)"),
                nm("ikeDpddelay", "فاصله‌ی DPD"), nm("ikeDpdtimeout", "مهلت DPD"),
                nm("lifeTime", "عمر IPsec (ساعت)"),
                ch(
                    "encrypt", "رمزنگاری IPsec",
                    "des" to "des", "3des" to "3des", "aes128" to "aes-128",
                    "aes192" to "aes-192", "aes256" to "aes-256"
                ),
                ch(
                    "dic", "احراز IPsec",
                    "md5" to "md5", "sha1" to "sha1", "sha256" to "sha256"
                ),
                ch(
                    "group", "گروه PFS",
                    "modp768" to "Group1(768 Bit)",
                    "modp1024" to "Group2(1024 Bit)",
                    "modp1536" to "Group5(1536 Bit)",
                    "modp2048" to "Group14(2048 Bit)",
                    "none" to "None"
                )
            )
        ),
        validator = { v ->
            if (v["ipsecSwitch"] != "1") null else {
                val mtu = normUnsignedInt(v["mtu"])
                val encryptOptions = setOf("des", "3des", "aes128", "aes192", "aes256")
                val dicOptions = setOf("md5", "sha1", "sha256")
                val groupOptions = setOf("modp768", "modp1024", "modp1536", "modp2048")
                when {
                    // Dropdown values must be real panel options;
                    // an empty/unknown "" is never saved.
                    v["connectType"] !in setOf("tunnel", "transport") ||
                        v["ikeVersion"] !in setOf("1", "2") ||
                        v["ikeEncrypt"] !in encryptOptions ||
                        v["encrypt"] !in encryptOptions ||
                        v["ikeDic"] !in dicOptions ||
                        v["dic"] !in dicOptions ||
                        v["ikeGroup"] !in groupOptions ||
                        v["group"] !in groupOptions + "none" ->
                        tr("گزینه‌های IPSec درست نیستند؛ فرم را دوباره بخوان.")
                    v["ruleName"].orEmpty().isBlank() -> tr("نام قانون IPSec لازم است.")
                    v["preshare"].orEmpty().isBlank() -> tr("کلید مشترک (PSK) برای IPSec لازم است.")
                    mtu == null || mtu !in 1..1500 -> tr("MTU باید بین ۱ تا ۱۵۰۰ باشد.")
                    normUnsignedInt(v["ikeLifeTime"])?.let { it !in 0..24 } != false ||
                        normUnsignedInt(v["lifeTime"])?.let { it !in 0..24 } != false ->
                        tr("عمر IKE و IPsec باید بین ۰ تا ۲۴ ساعت باشد.")
                    normUnsignedInt(v["ikeDpddelay"])?.let { it !in 10..999 } != false ->
                        tr("فاصله‌ی DPD باید بین ۱۰ تا ۹۹۹ ثانیه باشد.")
                    normUnsignedInt(v["ikeDpdtimeout"])?.let { it !in 30..1000 } != false ->
                        tr("مهلت DPD باید بین ۳۰ تا ۱۰۰۰ ثانیه باشد.")
                    !Validators.isValidIpv4(norm(v["peerIp"])) ->
                        tr("IP طرف مقابل IPSec درست نیست.")
                    v["connectType"] == "tunnel" &&
                        (!Validators.isValidIpv4(norm(v["localIp"])) ||
                            !Validators.isValidIpv4(norm(v["localSubnetIp"])) ||
                            !isValidNetmask(v["localMask"]) ||
                            !Validators.isValidIpv4(norm(v["peerSubnetIp"])) ||
                            !isValidNetmask(v["peerMask"])) ->
                        tr("آدرس‌ها یا ماسک‌های تونل IPSec درست نیستند.")
                    else -> null
                }
            }
        },
        successCheck = { wifiFlagIs(it, "1") },
        // Only the switch must load: omitted dependents (capture
        // 2026-12-28 sends them blank while off; other firmware
        // may omit them) never block turning IPSec off, and
        // saving ON is blocked until every dependent is known
        // (loaded or entered) instead of inventing panel defaults.
        requiredKeys = setOf("ipsecSwitch"),
        validatorWithLoaded = { values, loaded ->
            if (ipsecSaveOnBlocked(values, loaded)) {
                tr("بعضی فیلدهای این بخش از مودم خوانده نشد؛ روشن ذخیره‌کردنش ممکن است تنظیمات ذخیره‌شده را پاک کند. فقط خاموش‌کردن مجاز است؛ اول «خواندن دوباره» را بزن.")
            } else {
                null
            }
        },
        preSave = { values ->
            if (values["ipsecSwitch"] == "1") {
                vpnConflictError(client, "ipsecSwitch")
            } else {
                null
            }
        },
        buildPayload = { values, _ ->
            // Exact panel payload (ipSec.js clickBtnSave): transport
            // mode omits every tunnel field.
            val payload = JSONObject().put("subcmd", 0)
            if (values["ipsecSwitch"] != "1") {
                payload.put("ipsecSwitch", "0")
            } else {
                payload.put("ipsecSwitch", "1")
                    .put("ruleName", values["ruleName"].orEmpty().trim())
                    .put("connectType", values["connectType"].orEmpty())
                    .put("mtu", norm(values["mtu"]))
                if (values["connectType"] == "tunnel") {
                    payload.put("localIp", norm(values["localIp"]))
                        .put("localSubnetIp", norm(values["localSubnetIp"]))
                        .put("localMask", norm(values["localMask"]))
                        .put("peerSubnetIp", norm(values["peerSubnetIp"]))
                        .put("peerMask", norm(values["peerMask"]))
                }
                payload.put("peerIp", norm(values["peerIp"]))
                    .put("ikeVersion", values["ikeVersion"].orEmpty())
                    .put("ikeEncrypt", values["ikeEncrypt"].orEmpty())
                    .put("ikeDic", values["ikeDic"].orEmpty())
                    .put("preshare", values["preshare"].orEmpty())
                    .put("ikeGroup", values["ikeGroup"].orEmpty())
                    .put("ikeLifeTime", norm(values["ikeLifeTime"]))
                    .put("ikeDpdSwitch", sw01(values["ikeDpdSwitch"]))
                    .put("ikeDpddelay", norm(values["ikeDpddelay"]))
                    .put("ikeDpdtimeout", norm(values["ikeDpdtimeout"]))
                    .put("lifeTime", norm(values["lifeTime"]))
                    .put("encrypt", values["encrypt"].orEmpty())
                    .put("dic", values["dic"].orEmpty())
                    .put("group", values["group"].orEmpty())
            }
            payload
        }
    )
    IpsecStatusCard(client)
}

/** IPSec status: cmd 281 subcmd 1, exact panel fields (ipSecStatus.js). */
@Composable
internal fun IpsecStatusCard(client: ModemClient) {
    var result by remember { mutableStateOf<CmdResult?>(null) }
    var reloadTick by remember { mutableStateOf(0) }
    LaunchedEffect(reloadTick) {
        result = withContext(Dispatchers.IO) {
            client.getCmd(281, tr("وضعیت IPSec"), JSONObject().put("subcmd", 1))
        }
    }
    SectionCard(tr("وضعیت IPSec")) {
        val r = result
        when {
            r == null -> Text(tr("در حال خواندن از مودم…"), color = Muted)
            !r.ok && r.json == null -> StatusLine(r.error, true)
            else -> {
                val json = r.json
                // Panel: a "message" field means no tunnel; all "-".
                val empty = json == null || json.has("message")
                fun field(key: String): String =
                    if (empty) "-" else json?.optString(key).orEmpty().ifEmpty { "-" }
                KeyValueRow(tr("نام قانون IPSec"), field("ipsec_policy_name"))
                KeyValueRow(tr("آدرس محلی"), field("left"))
                KeyValueRow(tr("آدرس طرف مقابل"), field("right"))
                KeyValueRow(tr("جریان داده"), field("data_stream"))
                KeyValueRow(tr("الگوریتم IKE"), field("ike"))
                KeyValueRow(tr("الگوریتم ESP"), field("esp"))
                KeyValueRow(tr("مدت اتصال"), field("ipsec_uptime"))
                KeyValueRow(
                    tr("وضعیت اتصال IPSec"),
                    if (empty) "-"
                    else if (json?.optString("ipsec_status") == "1") tr("متصل")
                    else tr("قطع")
                )
                KeyValueRow(tr("داده‌ی دریافتی"), field("ipsec_rx_data"))
                KeyValueRow(tr("داده‌ی ارسالی"), field("ipsec_tx_data"))
            }
        }
        OutlinedButton(onClick = { result = null; reloadTick++ }) {
            Text(tr("خواندن دوباره"))
        }
    }
}

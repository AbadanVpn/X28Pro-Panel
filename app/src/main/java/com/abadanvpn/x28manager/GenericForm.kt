package com.abadanvpn.x28manager

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class FType { SWITCH, TEXT, NUMBER, PASSWORD, CHOICE, READONLY }

internal data class FField(
    val key: String,
    val label: String,
    val type: FType = FType.TEXT,
    val options: List<Pair<String, String>> = emptyList(),
    val invert: Boolean = false,
    val defaultValue: String = "",
    /**
     * Send as a JSON number (Int/Long) when the value parses, for the few
     * panel fields that use v-model.number. Default keeps strings, which
     * is what most panel pages send.
     */
    val numeric: Boolean = false,
    /** Optional %s argument for a templated label (e.g. panel cap). */
    val labelArg: String? = null
)

/** Label translated first, then its %s argument substituted. */
internal fun fieldLabel(field: FField): String =
    if (field.labelArg == null) tr(field.label)
    else tr(field.label).format(field.labelArg)

internal data class FormSpec(
    val title: String,
    val cmd: Int,
    val fields: List<FField>,
    val getExtra: JSONObject? = null,
    val postExtra: JSONObject? = null,
    val note: String? = null,
    val loadCmd: Int? = null,
    /**
     * Key of a SWITCH field: while it is off, only that switch (plus
     * [postExtra]) is posted and every other field is omitted, matching
     * panel pages that send just `{switch:"0"}` when turning a feature off.
     */
    val omitWhenSwitchOff: String? = null,
    /** Wait this long after a successful save before reloading values. */
    val reloadDelayMs: Long = 0,
    /**
     * Optional validation over the current values; return a Persian error
     * message to block saving, or null when the values are acceptable.
     */
    val validator: ((Map<String, String>) -> String?)? = null,
    /** Save may disconnect internet/Wi-Fi: warn in the confirm dialog. */
    val disconnectRisk: Boolean = false,
    /** Last payload adjustment with the loaded response (e.g. SMS
     * dmCsca only sent when smscSw=="1", exactly like the panel). */
    val payloadTransform: ((JSONObject, JSONObject?) -> JSONObject)? = null
)

/**
 * A form load only counts when the response actually carries the form's
 * fields; an ok-but-empty/error-shaped payload must not enable saving
 * defaults over the modem's real configuration.
 */
/**
 * Panel off-state: sections with an omit-when-off switch (VPN tunnels,
 * TR069, portal, ...) answer with the switch absent/"0" and dependent
 * fields omitted entirely when never configured (real modem
 * 2026-12-27: IPSec/VXLAN). That is a normal empty form with panel
 * defaults, not a failed read. A present-but-unknown switch value is
 * still malformed, and while ON every field must be present.
 */
internal fun formOffState(spec: FormSpec, json: JSONObject?): Boolean {
    val key = spec.omitWhenSwitchOff ?: return false
    if (json == null) return false
    if (!ModemClient.present(json, key)) return true
    // Real modem 2026-12-28 (cmd 332 VXLAN): a never-configured
    // tunnel answers vxlanSwitch:"" — empty is its off state.
    val raw = json.opt(key)
    if (raw is String && raw.isBlank()) return true
    return knownSwitchOn(raw) == false
}

internal fun formPayloadOk(spec: FormSpec, json: JSONObject?): Boolean =
    json != null && !ModemClient.hasErrorIndicators(json) &&
        // Every writable field must be present: a partial payload would
        // enable saving defaults over the fields the modem omitted.
        // Missing fields keep saving disabled; the retry button remains.
        // Values must also be scalar (string/number/bool): an object or
        // array where a field belongs is a malformed/other-feature
        // payload, and optString() would turn it into JSON text that a
        // save would then write back over the real setting.
        spec.fields.all { field ->
            val present = ModemClient.present(json, field.key)
            when {
                field.type == FType.READONLY ->
                    !present || isScalarFieldValue(json.opt(field.key))
                // Off-state forms may omit dependents (see above);
                // present values must still be scalar.
                formOffState(spec, json) ->
                    !present || isScalarFieldValue(json.opt(field.key))
                else -> present && isScalarFieldValue(json.opt(field.key))
            }
        } && formSwitchFieldsOk(spec, json)

internal fun isScalarFieldValue(value: Any?): Boolean =
    value is String || value is Number || value is Boolean

/**
 * Scalar fields the modem sent that this form does not model (e.g.
 * wifiPMF/apIsolateSw on Wi-Fi Advance, mppe/default_route on VPN,
 * real capture 2026-12-28). They must round-trip on save: dropping
 * them can reset settings the panel page preserves. Protocol/status
 * keys and non-scalar payloads are never echoed back.
 */
internal fun preservedUnknownFields(
    spec: FormSpec,
    json: JSONObject?
): Map<String, Any> =
    preservedUnknownFields(spec.fields.map { it.key }.toSet(), json)

internal fun preservedUnknownFields(
    known: Set<String>,
    json: JSONObject?
): Map<String, Any> {
    if (json == null) return emptyMap()
    val excluded = setOf(
        "success", "cmd", "message", "token", "sessionId", "language",
        "method", "methods", "datas", "data", "flag", "errorCode",
        "sendInfo", "isSuccess", "saveFail", "login_fail", "login_fail2",
        // Read-only status/capability/counter fields: echoing them
        // back could reset counters or be rejected (capture audit).
        "FREQ", "PCI", "FREQ_5G", "PCI_5G", "current_band_5g",
        "vpn_local_ip", "vpn_peer_ip", "usedFlow", "statisticsReset",
        "connectNum", "eliminateNum", "multiPassNum", "multiWanNum"
    )
    fun excludedKey(key: String): Boolean {
        val k = key.lowercase()
        return key in excluded || k.contains("status") ||
            k.startsWith("all_band_") || k.startsWith("current_") ||
            (k.contains("flow") && k != "flow_limit_unit") ||
            k.endsWith("_speed") || k.contains("statistics")
    }
    val out = linkedMapOf<String, Any>()
    val keys = json.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        if (key in known || excludedKey(key)) continue
        val value = json.opt(key)
        if (isScalarFieldValue(value)) out[key] = value
    }
    return out
}

/**
 * A switch value the panel actually uses: "0"/"1", "true"/"false",
 * a JSON boolean, or the numbers 0/1. Anything else ("2", "", "yes",
 * an object) is unknown state — a save must be blocked, never
 * silently treated as off.
 */
internal fun isKnownSwitchValue(value: Any?): Boolean = when (value) {
    is Boolean -> true
    is Number -> value.toDouble() == 0.0 || value.toDouble() == 1.0
    is String -> value.trim().lowercase() in setOf("0", "1", "true", "false")
    else -> false
}

/** On/off of a known switch value; null when unknown/absent. */
internal fun knownSwitchOn(value: Any?): Boolean? = when {
    !isKnownSwitchValue(value) -> null
    value is Boolean -> value
    value is Number -> value.toDouble() == 1.0
    else -> (value as String).trim().lowercase() in setOf("1", "true")
}

/**
 * Rule checkbox (`enableRule`/`valid`) as a Boolean. The modem sends
 * bool, "true"/"false" and 0/1 (number or string) forms depending on
 * firmware; JSONObject.optBoolean only honours bool/"true", so a rule
 * stored as 1/"1" would display disabled and save back disabled.
 * Absent/unknown keeps [default] (panel creates rules enabled).
 */
internal fun checkboxValueOrDefault(value: Any?, default: Boolean = true): Boolean =
    knownSwitchOn(value) ?: default

/**
 * Rule list checkbox gate: a present-but-unknown enableRule/valid
 * value blocks saving instead of being read as on or off.
 */
internal fun rulesCheckboxOk(datas: JSONArray?, checkboxKey: String): Boolean =
    datas != null && (0 until datas.length()).all { i ->
        val rule = datas.optJSONObject(i)
        rule != null &&
            (!ModemClient.present(rule, checkboxKey) ||
                isKnownSwitchValue(rule.opt(checkboxKey)))
    }

/** Every field the modem actually sent must be scalar (see above). */
internal fun formScalarFieldsOk(spec: FormSpec, json: JSONObject?): Boolean =
    json != null && spec.fields.all { field ->
        !ModemClient.present(json, field.key) ||
            isScalarFieldValue(json.opt(field.key))
    }

/**
 * Every switch (or binary 0/1 choice) the modem actually sent must
 * carry a known value; an unknown value blocks saving instead of
 * being normalized to off.
 */
internal fun formSwitchFieldsOk(spec: FormSpec, json: JSONObject?): Boolean =
    json != null && spec.fields.all { field ->
        val isSwitch = field.type == FType.SWITCH ||
            (field.type == FType.CHOICE &&
                field.options.map { it.first }.toSet() == setOf("0", "1"))
        !isSwitch || !ModemClient.present(json, field.key) ||
            isKnownSwitchValue(json.opt(field.key)) ||
            // Empty-string switch = off/unconfigured on this firmware
            // (cmd 332 vxlanSwitch:"", cmd 281 ikeDpdSwitch:"" while
            // IPSec off, real capture 2026-12-28). Only inside an
            // omit-when-off form; elsewhere "" stays unknown.
            (spec.omitWhenSwitchOff != null &&
                (json.opt(field.key) as? String)?.isBlank() == true)
    }

@Composable
internal fun GenericFormCard(client: ModemClient, spec: FormSpec) {
    val scope = rememberCoroutineScope()
    // Key state by cmd+getExtra too: a different form reusing the same
    // title must reload instead of showing the previous form's values.
    val formKey = listOf(
        spec.cmd, spec.loadCmd, spec.getExtra?.toString(), spec.fields.map { it.key }
    )
    val values = remember(formKey) { mutableStateMapOf<String, String>() }
    var loaded by remember(formKey) { mutableStateOf(false) }
    // Saving is only allowed after a successful load, so defaults/empty
    // fields can never overwrite the modem's real configuration.
    var loadedOk by remember(formKey) { mutableStateOf(false) }
    var status by remember(formKey) { mutableStateOf<String?>(null) }
    var statusError by remember(formKey) { mutableStateOf(false) }
    var busy by remember(formKey) { mutableStateOf(false) }
    var confirm by remember(formKey) { mutableStateOf(false) }
    var visiblePasswords by remember(formKey) {
        mutableStateOf<Set<String>>(emptySet())
    }
    var unknownFields by remember(formKey) {
        mutableStateOf<Map<String, Any>>(emptyMap())
    }
    var loadedJson by remember(formKey) { mutableStateOf<JSONObject?>(null) }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(spec.loadCmd ?: spec.cmd, spec.title, spec.getExtra)
            }
            if (result.ok && formPayloadOk(spec, result.json)) {
                val json = result.json
                spec.fields.forEach { field ->
                    var v = json?.optString(field.key).orEmpty()
                    if (v == "null") v = ""
                    if (v.isEmpty()) v = field.defaultValue
                    if (field.type == FType.SWITCH) {
                        // Known values only (gate above): normalize
                        // "true"/"false" to the panel's "1"/"0".
                        v = if (knownSwitchOn(json?.opt(field.key)) == true) {
                            "1"
                        } else {
                            "0"
                        }
                    }
                    values[field.key] = v
                }
                unknownFields = preservedUnknownFields(spec, json)
                loadedJson = json
                loadedOk = true
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                loadedOk = false
                status = result.error
                    ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                // Unsupported-on-this-firmware is information, not error.
                statusError = !result.unsupported
            }
            loaded = true
        } finally {
            busy = false
        }
    }

    LaunchedEffect(formKey) { load() }

    val fieldsEnabled = loadedOk && !busy

    SectionCard(spec.title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        spec.fields.forEach { field ->
            val value = values[field.key].orEmpty()
            when (field.type) {
                FType.SWITCH -> {
                    val on = (value == "1" || value == "true") != field.invert
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(fieldLabel(field), modifier = Modifier.weight(1f))
                        Switch(
                            checked = on,
                            enabled = fieldsEnabled,
                            onCheckedChange = { checked ->
                                val raw = checked != field.invert
                                values[field.key] = if (raw) "1" else "0"
                            }
                        )
                    }
                }
                FType.CHOICE -> AppDropdown(
                        label = fieldLabel(field),
                        value = value,
                        options = field.options,
                        enabled = fieldsEnabled,
                        onChange = { values[field.key] = it }
                    )
                FType.READONLY -> KeyValueRow(fieldLabel(field), value.ifEmpty { "-" })
                else -> OutlinedTextField(
                    value = value,
                    onValueChange = { values[field.key] = it },
                    label = { Text(fieldLabel(field)) },
                    singleLine = true,
                    enabled = fieldsEnabled,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = when (field.type) {
                            FType.NUMBER -> KeyboardType.Number
                            FType.PASSWORD -> KeyboardType.Password
                            else -> KeyboardType.Text
                        }
                    ),
                    visualTransformation =
                        if (field.type == FType.PASSWORD &&
                            field.key !in visiblePasswords
                        ) {
                            PasswordVisualTransformation()
                        } else {
                            VisualTransformation.None
                        },
                    trailingIcon = if (field.type == FType.PASSWORD) {
                        {
                            PasswordEyeToggle(field.key in visiblePasswords) {
                                visiblePasswords =
                                    if (field.key in visiblePasswords) {
                                        visiblePasswords - field.key
                                    } else {
                                        visiblePasswords + field.key
                                    }
                            }
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (spec.note != null) {
            Text(tr(spec.note), color = Muted, fontSize = 13.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val problem = spec.validator?.invoke(values.toMap())
                    if (problem != null) {
                        status = problem
                        statusError = true
                    } else {
                        confirm = true
                    }
                },
                enabled = loadedOk && !busy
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
            title = tr("ذخیره‌ی %s").format(tr(spec.title)) + tr("؟"),
            text = if (spec.disconnectRisk) {
                tr("هشدار: ذخیره‌ی این بخش ممکن است اینترنت یا وای‌فای را قطع و وصل کند. ادامه می‌دهی؟")
            } else {
                tr("این تنظیمات روی مودم اعمال می‌شود.")
            },
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                val problem = spec.validator?.invoke(values.toMap())
                if (problem != null) {
                    status = problem
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    try {
                        val payload = JSONObject()
                        spec.postExtra?.let { extra ->
                            val keys = extra.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                payload.put(k, extra.get(k))
                            }
                        }
                        val omitKey = spec.omitWhenSwitchOff
                        val omitOthers = omitKey != null && run {
                            val switchField = spec.fields.firstOrNull { it.key == omitKey }
                            val raw = values[omitKey].orEmpty()
                            val on = (raw == "1" || raw == "true") !=
                                (switchField?.invert ?: false)
                            !on
                        }
                        if (!omitOthers) {
                            unknownFields.forEach { (k, v) ->
                                if (!payload.has(k)) payload.put(k, v)
                            }
                        }
                        spec.fields.forEach { field ->
                            if (field.type == FType.READONLY) return@forEach
                            if (omitOthers && field.key != omitKey) return@forEach
                            // Passwords are never trimmed: spaces may be
                            // part of the real password.
                            val raw = values[field.key].orEmpty()
                            val text = when {
                                field.type == FType.PASSWORD -> raw
                                field.type == FType.NUMBER || field.numeric ->
                                    Validators.normalizeDigits(raw).trim()
                                else -> raw.trim()
                            }
                            // An untouched/empty switch means off, never "".
                            val effectiveText =
                                if (field.type == FType.SWITCH && text.isEmpty()) {
                                    "0"
                                } else {
                                    text
                                }
                            val number = if (field.numeric) {
                                text.toIntOrNull() ?: text.toLongOrNull()
                            } else {
                                null
                            }
                            if (number != null) {
                                payload.put(field.key, number)
                            } else {
                                payload.put(field.key, effectiveText)
                            }
                        }
                        val finalPayload = spec.payloadTransform
                            ?.invoke(payload, loadedJson) ?: payload
                        val result = withContext(Dispatchers.IO) {
                            client.postCmd(spec.cmd, spec.title, finalPayload)
                        }
                        status = when {
                            result.ok -> result.notice ?: tr("ذخیره شد.")
                            else -> result.error ?: tr("ذخیره ناموفق بود")
                        }
                        statusError = !result.ok
                        if (result.ok) {
                            if (spec.reloadDelayMs > 0) delay(spec.reloadDelayMs)
                            // busy held through delay+reload; load()
                            // clears it, finally{} below is the backstop.
                            load(keepStatus = true)
                        }
                    } finally {
                        busy = false
                    }
                }
            }
        )
    }
}

@Composable
internal fun InfoCard(
    client: ModemClient,
    cmd: Int,
    title: String,
    getExtra: JSONObject? = null,
    note: String? = null
) {
    val infoKey = listOf(cmd, getExtra?.toString())
    var result by remember(infoKey) { mutableStateOf<CmdResult?>(null) }
    var reloadTick by remember(infoKey) { mutableStateOf(0) }
    LaunchedEffect(infoKey, reloadTick) {
        result = withContext(Dispatchers.IO) {
            if (cmd in ModemClient.RAW_TEXT_COMMANDS) {
                client.getRawCmd(cmd, title, getExtra)
            } else {
                client.getCmd(cmd, title, getExtra)
            }
        }
    }
    SectionCard(title) {
        val r = result
        when {
            r == null -> Text(tr("در حال خواندن از مودم…"), color = Muted)
            !r.ok && r.rawText == null && r.json == null -> StatusLine(r.error, true)
            r.rawText != null -> {
                if (!r.ok) StatusLine(r.error, true)
                if (r.rawText.isBlank()) {
                    Text(tr("اطلاعاتی نیست."), color = Muted, fontSize = 13.sp)
                } else {
                    SelectionContainer {
                        Text(
                            r.rawText,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
            else -> {
                if (!r.ok) StatusLine(r.error, true)
                GenericJson(r.json)
            }
        }
        if (note != null) Text(tr(note), color = Muted, fontSize = 13.sp)
        if (result?.ok == false) {
            OutlinedButton(onClick = {
                result = null
                reloadTick++
            }) { Text(tr("تلاش دوباره")) }
        }
    }
}

@Composable
internal fun ActionCard(
    title: String,
    note: String?,
    buttonLabel: String,
    danger: Boolean = false,
    action: suspend () -> Pair<Boolean, String>
) {
    val scope = rememberCoroutineScope()
    var status by remember() { mutableStateOf<String?>(null) }
    var statusError by remember() { mutableStateOf(false) }
    var busy by remember() { mutableStateOf(false) }
    var confirm by remember() { mutableStateOf(false) }
    SectionCard(title) {
        StatusLine(status, statusError)
        if (note != null) Text(tr(note), color = Muted, fontSize = 13.sp)
        Button(onClick = { confirm = true }, enabled = !busy) { Text(tr(buttonLabel)) }
    }
    if (confirm) {
        ConfirmDialog(
            title = tr(buttonLabel) + tr("؟"),
            text = if (danger) tr("این کار ممکن است اتصال را قطع کند؛ مطمئنی؟")
            else tr("انجام شود؟"),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                busy = true
                scope.launch {
                    try {
                        val (ok, message) = action()
                        status = message
                        statusError = !ok
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        status = (e as? ModemException)?.message
                            ?: tr("انجام نشد؛ دوباره تلاش کن.")
                        statusError = true
                    } finally {
                        busy = false
                    }
                }
            }
        )
    }
}

/** ssidList shapes seen: object of base64 values, array of base64
 * strings, array/object of objects with ssid-like keys. Returns
 * decoded SSID strings for duplicate checks. */
internal fun parseSsidList(raw: Any?): List<String> {
    fun one(v: Any?): String? = when (v) {
        is String -> b64Decode(v)
        is JSONObject -> listOf("ssid", "name", "SSID")
            .firstNotNullOfOrNull { k ->
                v.optString(k).takeIf { it.isNotEmpty() }
            }?.let { b64Decode(it) }
        else -> null
    }
    return when (raw) {
        is JSONArray -> (0 until raw.length()).mapNotNull { one(raw.opt(it)) }
        is JSONObject -> raw.keys().asSequence()
            .mapNotNull { one(raw.opt(it)) }.toList()
        else -> emptyList()
    }
}

/** acceptAll strict parse: null = unknown value, caller must block. */
internal fun parseAcceptAll(v: Any?): Boolean? = when (v) {
    is Boolean -> v
    is Number -> when (v.toInt()) { 1 -> true; 0 -> false; else -> null }
    is String -> when (v.trim().lowercase()) {
        "true", "1" -> true; "false", "0" -> false; else -> null
    }
    else -> null
}

/** Merge captured scalar fields not already in [payload] (manual
 * cards): values the form does not model round-trip unchanged. */
internal fun mergePreserved(payload: JSONObject, json: JSONObject?): JSONObject {
    val known = payload.keys().asSequence().toSet()
    val preserved = preservedUnknownFields(known, json)
    preserved.forEach { (k, v) -> payload.put(k, v) }
    return payload
}

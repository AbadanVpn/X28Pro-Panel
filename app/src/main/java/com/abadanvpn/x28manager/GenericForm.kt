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
    val numeric: Boolean = false
)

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
    val disconnectRisk: Boolean = false
)

/**
 * A form load only counts when the response actually carries the form's
 * fields; an ok-but-empty/error-shaped payload must not enable saving
 * defaults over the modem's real configuration.
 */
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
                else -> present && isScalarFieldValue(json.opt(field.key))
            }
        }

private fun isScalarFieldValue(value: Any?): Boolean =
    value is String || value is Number || value is Boolean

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
                    values[field.key] = v
                }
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
                        Text(tr(field.label), modifier = Modifier.weight(1f))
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
                FType.CHOICE -> {
                    Text(tr(field.label), color = Muted, fontSize = 13.sp)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        field.options.forEach { (optValue, optLabel) ->
                            FilterChip(
                                selected = value == optValue,
                                enabled = fieldsEnabled,
                                onClick = { values[field.key] = optValue },
                                label = { Text(tr(optLabel)) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF2563EB),
                                    selectedLabelColor = Color.White,
                                    containerColor = Color(0x99131E3A)
                                )
                            )
                        }
                    }
                }
                FType.READONLY -> KeyValueRow(tr(field.label), value.ifEmpty { "-" })
                else -> OutlinedTextField(
                    value = value,
                    onValueChange = { values[field.key] = it },
                    label = { Text(tr(field.label)) },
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
            Spacer(Modifier.height(6.dp))
        }
        if (spec.note != null) {
            Text(tr(spec.note), color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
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
                        val result = withContext(Dispatchers.IO) {
                            client.postCmd(spec.cmd, spec.title, payload)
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
    val infoKey = listOf(cmd, title, getExtra?.toString())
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
            Spacer(Modifier.height(6.dp))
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
    var status by remember(title) { mutableStateOf<String?>(null) }
    var statusError by remember(title) { mutableStateOf(false) }
    var busy by remember(title) { mutableStateOf(false) }
    var confirm by remember(title) { mutableStateOf(false) }
    SectionCard(title) {
        StatusLine(status, statusError)
        if (note != null) Text(tr(note), color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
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

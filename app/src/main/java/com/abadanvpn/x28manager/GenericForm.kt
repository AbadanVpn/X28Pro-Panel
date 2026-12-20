package com.abadanvpn.x28manager

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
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
    val defaultValue: String = ""
)

internal data class FormSpec(
    val title: String,
    val cmd: Int,
    val fields: List<FField>,
    val getExtra: JSONObject? = null,
    val postExtra: JSONObject? = null,
    val note: String? = null,
    val loadCmd: Int? = null
)

@Composable
internal fun GenericFormCard(client: ModemClient, spec: FormSpec) {
    val scope = rememberCoroutineScope()
    val values = remember(spec.title) { mutableStateMapOf<String, String>() }
    var loaded by remember(spec.title) { mutableStateOf(false) }
    var status by remember(spec.title) { mutableStateOf<String?>(null) }
    var statusError by remember(spec.title) { mutableStateOf(false) }
    var busy by remember(spec.title) { mutableStateOf(false) }
    var confirm by remember(spec.title) { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(spec.loadCmd ?: spec.cmd, spec.title, spec.getExtra)
        }
        val json = result.json
        spec.fields.forEach { field ->
            var v = json?.optString(field.key).orEmpty()
            if (v == "null") v = ""
            if (v.isEmpty()) v = field.defaultValue
            values[field.key] = v
        }
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect(spec.title) { load() }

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
                        Switch(checked = on, onCheckedChange = { checked ->
                            val raw = checked != field.invert
                            values[field.key] = if (raw) "1" else "0"
                        })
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
                    visualTransformation = if (field.type == FType.PASSWORD)
                        PasswordVisualTransformation() else
                        androidx.compose.ui.text.input.VisualTransformation.None,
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
            Button(onClick = { confirm = true }, enabled = !busy) {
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
            text = tr("این تنظیمات روی مودم اعمال می‌شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                busy = true
                scope.launch {
                    val payload = JSONObject()
                    spec.postExtra?.let { extra ->
                        val keys = extra.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            payload.put(k, extra.get(k))
                        }
                    }
                    spec.fields.forEach { field ->
                        if (field.type != FType.READONLY) {
                            payload.put(field.key, values[field.key].orEmpty().trim())
                        }
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(spec.cmd, spec.title, payload)
                    }
                    busy = false
                    status = if (result.ok) tr("ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !result.ok
                    if (result.ok) load()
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
    var result by remember(title) { mutableStateOf<CmdResult?>(null) }
    LaunchedEffect(title) {
        result = withContext(Dispatchers.IO) { client.getCmd(cmd, title, getExtra) }
    }
    SectionCard(title) {
        val r = result
        if (r == null) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
        } else if (!r.ok && r.json == null) {
            StatusLine(r.error, true)
        } else {
            GenericJson(r.json)
        }
        if (note != null) Text(tr(note), color = Muted, fontSize = 13.sp)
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
            title = tr(buttonLabel) + "؟",
            text = if (danger) tr("این کار ممکن است اتصال را قطع کند؛ مطمئنی؟")
            else tr("انجام شود؟"),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                busy = true
                scope.launch {
                    val (ok, message) = action()
                    busy = false
                    status = message
                    statusError = !ok
                }
            }
        )
    }
}

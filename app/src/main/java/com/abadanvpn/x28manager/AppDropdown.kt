package com.abadanvpn.x28manager

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Shared dropdown selector matching the app's glass-navy theme.
 * Replaces chip rows for single-choice fields so screens stay uncluttered;
 * the current value is always visible in the field. Labels are Persian
 * source strings translated with [tr] (already-translated labels pass
 * through unchanged, since they are not dictionary keys).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppDropdown(
    label: String?,
    value: String,
    options: List<Pair<String, String>>,
    enabled: Boolean = true,
    onChange: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    // Keep an unknown modem value visible/selectable instead of blank.
    val allOptions = if (value.isNotEmpty() && options.none { it.first == value }) {
        options + (value to value)
    } else {
        options
    }
    val selectedLabel = allOptions.firstOrNull { it.first == value }?.second
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = it },
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = selectedLabel?.let { tr(it) } ?: value,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = label?.let { { Text(tr(it)) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            singleLine = true,
            modifier = Modifier
                .menuAnchor()
                .fillMaxWidth()
        )
        ExposedDropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
            containerColor = Color(0xFF0D1730),
            shape = RoundedCornerShape(16.dp)
        ) {
            allOptions.forEach { (optValue, optLabel) ->
                DropdownMenuItem(
                    text = {
                        Text(
                            tr(optLabel),
                            fontWeight = if (optValue == value) FontWeight.Bold else null
                        )
                    },
                    onClick = {
                        expanded = false
                        if (optValue != value) onChange(optValue)
                    },
                    colors = MenuDefaults.itemColors(
                        textColor = if (optValue == value) Accent else Color(0xFFE2E8F0)
                    )
                )
            }
        }
    }
}

package com.yumzy.admin.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yumzy.admin.data.AdminLocation
import com.yumzy.admin.data.allAreas
import com.yumzy.admin.data.areaToDistrict
import com.yumzy.admin.data.districts

/**
 * A field that shows the selected areas grouped by district, and opens
 * a District -> Main location -> Area picker when tapped.
 * Replaces the old flat MultiSelectDropdown for locations.
 */
@Composable
fun LocationPickerField(
    label: String,
    locations: List<AdminLocation>,
    selected: List<String>,
    onSelectionChanged: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
    emptyText: String = "Tap to choose areas",
    isError: Boolean = false
) {
    var showPicker by remember { mutableStateOf(false) }
    val summary = remember(locations, selected) { selectionSummary(locations, selected) }

    OutlinedCard(
        modifier = modifier
            .fillMaxWidth()
            .clickable { showPicker = true },
        border = BorderStroke(
            1.dp,
            if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.Place,
                contentDescription = null,
                tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    if (selected.isEmpty()) emptyText else summary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Default.ExpandMore, contentDescription = "Choose")
        }
    }

    if (showPicker) {
        LocationPickerDialog(
            title = label,
            locations = locations,
            initialSelection = selected,
            onDismiss = { showPicker = false },
            onConfirm = {
                onSelectionChanged(it)
                showPicker = false
            }
        )
    }
}

/** "Dhaka: 8 areas · Faridpur: all 5 areas" */
fun selectionSummary(locations: List<AdminLocation>, selected: List<String>): String {
    if (selected.isEmpty()) return ""
    val areaToDistrict = locations.areaToDistrict()
    val byDistrict = selected.groupBy { areaToDistrict[it] ?: "Unknown" }
    return locations.districts().plus("Unknown").mapNotNull { d ->
        val chosen = byDistrict[d]?.size ?: return@mapNotNull null
        val total = locations.filter { it.districtLabel == d }.sumOf { it.areas.size }
        when {
            d == "Unknown" -> "$chosen old/unknown area(s)"
            total > 0 && chosen >= total -> "$d: all $total areas"
            else -> "$d: $chosen of $total areas"
        }
    }.joinToString(" · ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocationPickerDialog(
    title: String,
    locations: List<AdminLocation>,
    initialSelection: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit
) {
    var selected by remember { mutableStateOf(initialSelection.toSet()) }
    var query by remember { mutableStateOf("") }
    val districts = remember(locations) { locations.districts() }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    val known = remember(locations) { locations.allAreas().toSet() }
    val unknownSelected = selected.filter { it !in known }

    fun stateOf(areas: List<String>): ToggleableState {
        if (areas.isEmpty()) return ToggleableState.Off
        val count = areas.count { it in selected }
        return when (count) {
            0 -> ToggleableState.Off
            areas.size -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
    }

    fun toggleGroup(areas: List<String>) {
        selected = if (stateOf(areas) == ToggleableState.On) selected - areas.toSet() else selected + areas
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.88f),
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close") }
                }
                Text(
                    "${selected.size} area(s) selected",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search area or location") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    },
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.height(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { selected = selected + known }) { Text("All areas") }
                    OutlinedButton(onClick = { selected = emptySet() }) { Text("Clear") }
                }
                Spacer(Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (locations.isEmpty()) {
                        item {
                            Text(
                                "No locations yet. Add them from the Locations screen (Store tab → location icon).",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp)
                            )
                        }
                    }

                    if (unknownSelected.isNotEmpty()) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(
                                        "Old areas that no longer exist in Locations — tap to remove:",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        unknownSelected.forEach { area ->
                                            AssistChip(
                                                onClick = { selected = selected - area },
                                                label = { Text(area) },
                                                trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    districts.forEach { district ->
                        val districtLocations = locations.filter { it.districtLabel == district }
                            .map { loc ->
                                if (query.isBlank() || loc.name.contains(query, true)) loc
                                else loc.copy(areas = loc.areas.filter { it.name.contains(query, true) })
                            }
                            .filter { it.areas.isNotEmpty() }
                        if (districtLocations.isEmpty()) return@forEach

                        val districtAreas = districtLocations.flatMap { it.areaNames }
                        val isOpen = expanded[district] ?: (districts.size <= 2 || query.isNotBlank())

                        item(key = "d_$district") {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { expanded[district] = !isOpen }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TriStateCheckbox(
                                        state = stateOf(districtAreas),
                                        onClick = { toggleGroup(districtAreas) }
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(district, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            "${districtAreas.count { it in selected }} of ${districtAreas.size} areas",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                    Icon(
                                        if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = if (isOpen) "Collapse" else "Expand",
                                        modifier = Modifier.padding(end = 8.dp)
                                    )
                                }
                            }
                        }

                        if (isOpen) {
                            items(districtLocations, key = { "l_${district}_${it.id}_${it.name}" }) { loc ->
                                Column(Modifier.padding(start = 8.dp, bottom = 4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TriStateCheckbox(
                                            state = stateOf(loc.areaNames),
                                            onClick = { toggleGroup(loc.areaNames) }
                                        )
                                        Text(
                                            loc.name.ifBlank { "(no name)" },
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            "${loc.areaNames.count { it in selected }}/${loc.areas.size}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.Gray,
                                            modifier = Modifier.padding(end = 8.dp)
                                        )
                                    }
                                    FlowRow(
                                        modifier = Modifier.padding(start = 12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        loc.areas.forEach { area ->
                                            val isSel = area.name in selected
                                            FilterChip(
                                                selected = isSel,
                                                onClick = {
                                                    selected = if (isSel) selected - area.name else selected + area.name
                                                },
                                                label = { Text(area.name) },
                                                leadingIcon = if (isSel) {
                                                    { Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }
                                                } else null,
                                                colors = FilterChipDefaults.filterChipColors()
                                            )
                                        }
                                    }
                                    HorizontalDivider(Modifier.padding(top = 4.dp))
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        // Keep a stable order: same order as in the Locations list, unknown ones last
                        val ordered = locations.allAreas().filter { it in selected } +
                                selected.filter { it !in known }
                        onConfirm(ordered)
                    }) { Text("Done (${selected.size})") }
                }
            }
        }
    }
}

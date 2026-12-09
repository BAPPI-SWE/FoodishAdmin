package com.yumzy.admin.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavController
import com.yumzy.admin.data.AdminAccess
import com.yumzy.admin.data.AdminArea
import com.yumzy.admin.data.DistrictScope
import com.yumzy.admin.data.AdminLocation
import com.yumzy.admin.data.LocationRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Add / edit / delete delivery locations (the "locations" collection).
 * District -> Main location (name) -> Areas (subLocations) with their charges.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationsScreen(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var locations by remember { mutableStateOf<List<AdminLocation>>(emptyList()) }
    var isFirstLoad by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var districtFilter by remember { mutableStateOf<String?>(null) }

    var editorTarget by remember { mutableStateOf<AdminLocation?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<AdminLocation?>(null) }
    var busyMessage by remember { mutableStateOf<String?>(null) }

    fun load() {
        scope.launch {
            isRefreshing = true
            try {
                locations = LocationRepository.loadAll()
                loadError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadError = e.message ?: "Could not load locations"
            } finally {
                isRefreshing = false
                isFirstLoad = false
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    // A district admin only sees and edits their own district's locations
    val session = AdminAccess.current
    val access = remember(session, locations) { DistrictScope(session, locations) }
    val districts = access.myDistricts
    val shown = access.myLocations.filter { districtFilter == null || it.districtLabel == districtFilter }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Locations")
                        Text(
                            (if (access.isSuper) "" else "${session.label} · ") +
                                    "${access.myLocations.size} main locations · ${access.myLocations.sumOf { it.areas.size }} areas",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { load() }, enabled = !isRefreshing) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    editorTarget = null
                    showEditor = true
                },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Add location") }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (isRefreshing && !isFirstLoad) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            when {
                isFirstLoad -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }

                loadError != null && locations.isEmpty() -> Box(
                    Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Could not load locations:\n$loadError", color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { load() }) { Text("Try again") }
                    }
                }

                else -> {
                    if (districts.size > 1) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item {
                                FilterChip(
                                    selected = districtFilter == null,
                                    onClick = { districtFilter = null },
                                    label = { Text("All") }
                                )
                            }
                            items(districts) { d ->
                                FilterChip(
                                    selected = districtFilter == d,
                                    onClick = { districtFilter = if (districtFilter == d) null else d },
                                    label = { Text("$d (${locations.count { it.districtLabel == d }})") }
                                )
                            }
                        }
                    }

                    if (access.isSuper && locations.any { it.district.isBlank() }) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Some locations have no district. Tap Edit and set one, so customers can find them under the right district.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }

                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (shown.isEmpty()) {
                            item {
                                Text(
                                    "No locations yet. Tap \"Add location\".",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(24.dp)
                                )
                            }
                        }
                        val grouped = shown.groupBy { it.districtLabel }
                        districts.filter { grouped.containsKey(it) }.forEach { district ->
                            item(key = "h_$district") {
                                Text(
                                    district,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 8.dp)
                                )
                            }
                            items(grouped[district].orEmpty(), key = { it.id }) { loc ->
                                LocationCard(
                                    location = loc,
                                    onEdit = {
                                        editorTarget = loc
                                        showEditor = true
                                    },
                                    onDelete = { deleteTarget = loc }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        LocationEditorDialog(
            original = editorTarget,
            allLocations = locations,
            // null = any district (super admin); otherwise only these
            allowedDistricts = if (access.isSuper) null else session.districts,
            onDismiss = { showEditor = false },
            onSave = { updated, options ->
                showEditor = false
                scope.launch {
                    busyMessage = "Saving location…"
                    val notes = mutableListOf<String>()
                    try {
                        val id = LocationRepository.save(updated)
                        val saved = updated.copy(id = id)
                        // Update the list on screen right away (no reload)
                        locations = (locations.filter { it.id != id } + saved).sortedWith(
                            compareBy<AdminLocation>({ it.district.isBlank() }, { it.districtLabel.lowercase() }, { it.name.lowercase() })
                        )

                        if (options.updateLinkedDocs && options.areaRenames.isNotEmpty()) {
                            busyMessage = "Updating shops, categories and offers…"
                            try {
                                val n = LocationRepository.renameAreaEverywhere(options.areaRenames)
                                notes += "$n shop/category/offer document(s) updated"
                            } catch (e: Exception) {
                                notes += "Could not update shops/offers: ${e.message}"
                            }
                        }
                        if (options.removeDeletedEverywhere && options.removedAreas.isNotEmpty()) {
                            busyMessage = "Removing deleted areas from shops and offers…"
                            try {
                                val n = LocationRepository.removeAreasEverywhere(options.removedAreas)
                                notes += "Deleted areas removed from $n document(s)"
                            } catch (e: Exception) {
                                notes += "Could not remove deleted areas: ${e.message}"
                            }
                        }
                        if (options.updateCustomers && (options.areaRenames.isNotEmpty() || options.mainRename != null)) {
                            busyMessage = "Updating customers…"
                            try {
                                val n = LocationRepository.renameForUsers(options.areaRenames, options.mainRename)
                                notes += "$n customer profile(s) updated"
                            } catch (e: Exception) {
                                notes += "Could not update customers: ${e.message}"
                            }
                        }
                        if (options.writeDistrictToCustomers && saved.district.isNotBlank()) {
                            busyMessage = "Setting district on customers…"
                            try {
                                val n = LocationRepository.setDistrictForUsers(saved.name, saved.district)
                                if (n > 0) notes += "District set on $n customer profile(s)"
                            } catch (e: Exception) {
                                notes += "Could not set district on customers: ${e.message}"
                            }
                        }
                        Toast.makeText(
                            context,
                            (listOf("Location saved") + notes).joinToString("\n"),
                            Toast.LENGTH_LONG
                        ).show()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Toast.makeText(context, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
                    } finally {
                        busyMessage = null
                    }
                }
            }
        )
    }

    deleteTarget?.let { loc ->
        var alsoRemove by remember(loc.id) { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete \"${loc.name}\"?") },
            text = {
                Column {
                    Text(
                        "This deletes the main location and its ${loc.areas.size} area(s). " +
                                "Customers who saved one of these areas will have to choose a new one in Edit Profile."
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = alsoRemove, onCheckedChange = { alsoRemove = it })
                        Text("Also remove these areas from shops, categories, banners and offer cards")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        deleteTarget = null
                        scope.launch {
                            busyMessage = "Deleting…"
                            try {
                                LocationRepository.delete(loc.id)
                                locations = locations.filter { it.id != loc.id }
                                var msg = "Location deleted"
                                if (alsoRemove) {
                                    val n = LocationRepository.removeAreasEverywhere(loc.areaNames)
                                    msg += "\nAreas removed from $n document(s)"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Toast.makeText(context, "Delete failed: ${e.message}", Toast.LENGTH_LONG).show()
                            } finally {
                                busyMessage = null
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
        )
    }

    busyMessage?.let { msg ->
        Dialog(onDismissRequest = {}) {
            Card {
                Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                    Spacer(Modifier.width(16.dp))
                    Text(msg)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocationCard(
    location: AdminLocation,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(location.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        buildString {
                            append("${location.areas.size} area(s)")
                            if (location.rainyCharge > 0) append(" · Rainy ৳${formatMoney(location.rainyCharge)}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                }
            }
            if (location.areas.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    location.areas.forEach { area ->
                        AssistChip(
                            onClick = onEdit,
                            label = {
                                Text(
                                    "${area.name} · ৳${formatMoney(area.deliveryInstant ?: 20.0)}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun formatMoney(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else "%.2f".format(v)

/** What else to update after a location is saved. */
data class LocationSaveOptions(
    val areaRenames: Map<String, String> = emptyMap(),
    val removedAreas: List<String> = emptyList(),
    val mainRename: Pair<String, String>? = null,
    val updateLinkedDocs: Boolean = true,
    val updateCustomers: Boolean = true,
    val removeDeletedEverywhere: Boolean = true,
    val writeDistrictToCustomers: Boolean = false
)

private class AreaRow(
    val key: Long,
    val originalName: String?,
    name: String,
    deliveryInstant: String,
    serviceInstant: String,
    deliveryPre: String,
    servicePre: String
) {
    var name by mutableStateOf(name)
    var deliveryInstant by mutableStateOf(deliveryInstant)
    var serviceInstant by mutableStateOf(serviceInstant)
    var deliveryPre by mutableStateOf(deliveryPre)
    var servicePre by mutableStateOf(servicePre)
}

private fun Double?.toField(default: Double): String = formatMoney(this ?: default)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocationEditorDialog(
    original: AdminLocation?,
    allLocations: List<AdminLocation>,
    allowedDistricts: List<String>? = null,
    onDismiss: () -> Unit,
    onSave: (AdminLocation, LocationSaveOptions) -> Unit
) {
    val existingDistricts = remember(allLocations, allowedDistricts) {
        allowedDistricts ?: allLocations.map { it.district }.filter { it.isNotBlank() }.distinct().sorted()
    }
    var district by remember { mutableStateOf(original?.district ?: existingDistricts.singleOrNull().orEmpty()) }
    var districtMenu by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var rainy by remember { mutableStateOf(formatMoney(original?.rainyCharge ?: 0.0)) }
    var nextKey by remember { mutableStateOf(1000L) }
    val rows = remember {
        mutableStateListOf<AreaRow>().apply {
            original?.areas?.forEachIndexed { i, a ->
                add(
                    AreaRow(
                        key = i.toLong(),
                        originalName = a.name,
                        name = a.name,
                        deliveryInstant = a.deliveryInstant.toField(20.0),
                        serviceInstant = a.serviceInstant.toField(5.0),
                        deliveryPre = a.deliveryPreOrder.toField(20.0),
                        servicePre = a.servicePreOrder.toField(5.0)
                    )
                )
            }
        }
    }
    var errorText by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Pair<AdminLocation, LocationSaveOptions>?>(null) }

    fun addRow() {
        val template = rows.lastOrNull()
        rows.add(
            AreaRow(
                key = nextKey++,
                originalName = null,
                name = "",
                deliveryInstant = template?.deliveryInstant ?: "20",
                serviceInstant = template?.serviceInstant ?: "5",
                deliveryPre = template?.deliveryPre ?: "20",
                servicePre = template?.servicePre ?: "5"
            )
        )
    }

    fun validateAndBuild(): Pair<AdminLocation, LocationSaveOptions>? {
        val cleanName = name.trim()
        val cleanDistrict = district.trim()
        val others = allLocations.filter { it.id != original?.id }
        if (cleanDistrict.isBlank()) return null.also { errorText = "District is required" }
        if (allowedDistricts != null && cleanDistrict !in allowedDistricts) {
            return null.also { errorText = "You can only manage: ${allowedDistricts.joinToString()}" }
        }
        if (cleanName.isBlank()) return null.also { errorText = "Main location name is required" }
        if (others.any { it.name.equals(cleanName, ignoreCase = true) }) {
            return null.also { errorText = "\"$cleanName\" already exists. Main location names must be unique." }
        }
        if (rows.isEmpty()) return null.also { errorText = "Add at least one area" }
        val areaNames = rows.map { it.name.trim() }
        if (areaNames.any { it.isBlank() }) return null.also { errorText = "Every area needs a name" }
        val dupInside = areaNames.groupBy { it.lowercase() }.filter { it.value.size > 1 }.keys
        if (dupInside.isNotEmpty()) return null.also { errorText = "Area listed twice: ${dupInside.joinToString()}" }
        val otherAreas = others.flatMap { o -> o.areaNames.map { it.lowercase() to o.name } }.toMap()
        areaNames.firstOrNull { otherAreas.containsKey(it.lowercase()) }?.let {
            return null.also { _ ->
                errorText = "Area \"$it\" already exists in \"${otherAreas[it.lowercase()]}\". Area names must be unique across all locations."
            }
        }
        val parsed = rows.map { r ->
            val vals = listOf(r.deliveryInstant, r.serviceInstant, r.deliveryPre, r.servicePre).map { it.trim().toDoubleOrNull() }
            if (vals.any { it == null || it < 0 }) {
                return null.also { errorText = "Check the charges of \"${r.name}\" (numbers only)" }
            }
            AdminArea(r.name.trim(), vals[0], vals[1], vals[2], vals[3])
        }
        val rainyValue = rainy.trim().ifBlank { "0" }.toDoubleOrNull()
            ?: return null.also { errorText = "Rainy charge must be a number" }

        val renames = rows.filter { it.originalName != null && it.originalName != it.name.trim() }
            .associate { it.originalName!! to it.name.trim() }
        val keptOriginals = rows.mapNotNull { it.originalName }.toSet()
        val removed = original?.areaNames?.filter { it !in keptOriginals }.orEmpty()
        val mainRename = if (original != null && original.name != cleanName) original.name to cleanName else null
        val districtChanged = original == null || original.district != cleanDistrict

        errorText = null
        return AdminLocation(
            id = original?.id.orEmpty(),
            district = cleanDistrict,
            name = cleanName,
            areas = parsed,
            rainyCharge = rainyValue
        ) to LocationSaveOptions(
            areaRenames = renames,
            removedAreas = removed,
            mainRename = mainRename,
            writeDistrictToCustomers = original != null && districtChanged
        )
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.92f),
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (original == null) "Add location" else "Edit location",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close") }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        ExposedDropdownMenuBox(
                            expanded = districtMenu && existingDistricts.isNotEmpty(),
                            onExpandedChange = { districtMenu = !districtMenu }
                        ) {
                            OutlinedTextField(
                                value = district,
                                // District admins pick from their own districts only (no typing)
                                onValueChange = { if (allowedDistricts == null) district = it },
                                readOnly = allowedDistricts != null,
                                label = { Text("District *") },
                                placeholder = { Text("e.g. Dhaka") },
                                singleLine = true,
                                trailingIcon = {
                                    if (existingDistricts.isNotEmpty()) {
                                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = districtMenu)
                                    }
                                },
                                modifier = Modifier
                                    .menuAnchor(
                                        if (allowedDistricts == null) MenuAnchorType.PrimaryEditable
                                        else MenuAnchorType.PrimaryNotEditable
                                    )
                                    .fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = districtMenu && existingDistricts.isNotEmpty(),
                                onDismissRequest = { districtMenu = false }
                            ) {
                                existingDistricts.forEach { d ->
                                    DropdownMenuItem(
                                        text = { Text(d) },
                                        onClick = {
                                            district = d
                                            districtMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    item {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("Main location name *") },
                            placeholder = { Text("e.g. Daffodil Smart City") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        OutlinedTextField(
                            value = rainy,
                            onValueChange = { rainy = it },
                            label = { Text("Rainy day charge (৳)") },
                            supportingText = { Text("0 = no rainy charge") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        HorizontalDivider()
                        Spacer(Modifier.height(4.dp))
                        Text("Areas (${rows.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Charges in ৳. Instant = normal orders, Pre-order = pre-orders.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    itemsIndexed(rows, key = { _, r -> r.key }) { index, row ->
                        AreaEditorRow(
                            row = row,
                            canMoveUp = index > 0,
                            canMoveDown = index < rows.lastIndex,
                            onMoveUp = { rows.add(index - 1, rows.removeAt(index)) },
                            onMoveDown = { rows.add(index + 1, rows.removeAt(index)) },
                            onRemove = { rows.removeAt(index) }
                        )
                    }
                    item {
                        OutlinedButton(onClick = { addRow() }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Add area")
                        }
                    }
                }

                errorText?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        val built = validateAndBuild() ?: return@Button
                        val (_, opts) = built
                        if (opts.areaRenames.isEmpty() && opts.removedAreas.isEmpty() &&
                            opts.mainRename == null && !opts.writeDistrictToCustomers
                        ) {
                            onSave(built.first, built.second)
                        } else {
                            pending = built
                        }
                    }) { Text("Save") }
                }
            }
        }
    }

    pending?.let { (loc, opts) ->
        var updateLinked by remember { mutableStateOf(true) }
        var updateCustomers by remember { mutableStateOf(true) }
        var removeDeleted by remember { mutableStateOf(true) }
        var writeDistrict by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Update linked data?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Shops, offers and customers store area names as text, so changes here should be copied to them.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (opts.areaRenames.isNotEmpty()) {
                        Text("Renamed: " + opts.areaRenames.entries.joinToString { "${it.key} → ${it.value}" }, fontWeight = FontWeight.SemiBold)
                    }
                    opts.mainRename?.let { Text("Main location: ${it.first} → ${it.second}", fontWeight = FontWeight.SemiBold) }
                    if (opts.removedAreas.isNotEmpty()) {
                        Text("Removed: " + opts.removedAreas.joinToString(), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                    }
                    if (opts.areaRenames.isNotEmpty()) {
                        CheckRow("Rename in shops, categories, banners and offer cards", updateLinked) { updateLinked = it }
                    }
                    if (opts.areaRenames.isNotEmpty() || opts.mainRename != null) {
                        CheckRow("Update customers' saved location", updateCustomers) { updateCustomers = it }
                    }
                    if (opts.removedAreas.isNotEmpty()) {
                        CheckRow("Remove deleted areas from shops, categories, banners and offer cards", removeDeleted) { removeDeleted = it }
                    }
                    if (opts.writeDistrictToCustomers) {
                        CheckRow("Set district \"${loc.district}\" on customers in ${loc.name}", writeDistrict) { writeDistrict = it }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    pending = null
                    onSave(
                        loc,
                        opts.copy(
                            updateLinkedDocs = updateLinked,
                            updateCustomers = updateCustomers,
                            removeDeletedEverywhere = removeDeleted,
                            writeDistrictToCustomers = opts.writeDistrictToCustomers && writeDistrict
                        )
                    )
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Back") } }
        )
    }
}

@Composable
private fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun AreaEditorRow(
    row: AreaRow,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = row.name,
                    onValueChange = { row.name = it },
                    label = { Text("Area name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Column {
                    IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move up")
                    }
                    IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move down")
                    }
                }
                IconButton(onClick = onRemove) {
                    Icon(Icons.Default.Delete, contentDescription = "Remove area", tint = MaterialTheme.colorScheme.error)
                }
            }
            if (row.originalName != null && row.originalName != row.name.trim()) {
                Text(
                    "Was \"${row.originalName}\"",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFB26A00)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MoneyField("Instant delivery", row.deliveryInstant, Modifier.weight(1f)) { row.deliveryInstant = it }
                MoneyField("Instant service", row.serviceInstant, Modifier.weight(1f)) { row.serviceInstant = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MoneyField("Pre-order delivery", row.deliveryPre, Modifier.weight(1f)) { row.deliveryPre = it }
                MoneyField("Pre-order service", row.servicePre, Modifier.weight(1f)) { row.servicePre = it }
            }
        }
    }
}

@Composable
private fun MoneyField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> if (v.all { it.isDigit() || it == '.' }) onChange(v) },
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}

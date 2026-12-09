package com.yumzy.admin.screens

import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.google.firebase.Timestamp
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import com.google.firebase.firestore.DocumentSnapshot
import com.yumzy.admin.data.AdminAccess
import com.yumzy.admin.data.AdminLocation
import com.yumzy.admin.data.DistrictScope
import com.yumzy.admin.data.LocationRepository
import com.yumzy.admin.data.areaToDistrict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.*

// Enhanced order data class with phone number
data class AdminOrder(
    val id: String = "",
    val userId: String = "",
    val restaurantName: String = "",
    val userName: String = "",
    val userPhone: String = "",
    val userSubLocation: String = "",
    val riderName: String? = null,
    val orderStatus: String = "",
    val totalPrice: Double = 0.0,
    val note: String = "",
    val userNote: String = "",
    val createdAt: Timestamp = Timestamp.now(),
    val items: List<OrderItemDetail> = emptyList()
)

// UPDATED: Added miniResName and partnerStatus
data class OrderItemDetail(
    val name: String = "",
    val quantity: Int = 0,
    val price: Double = 0.0,
    val miniResName: String? = null,
    val partnerStatus: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveOrdersScreen() {
    var allOrders by remember { mutableStateOf<List<AdminOrder>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }

    // Shared cache of userId -> verificationStatus so that repeat customers
    // across many orders in the feed only trigger one Firestore read each,
    // and changing a badge on one order instantly updates every other order
    // card from that same customer currently on screen.
    val userStatusCache = remember { mutableStateMapOf<String, String>() }

    // Filter states
    var selectedStatuses by remember { mutableStateOf(setOf<String>()) }
    var selectedSubLocations by remember { mutableStateOf(setOf<String>()) }
    var searchQuery by remember { mutableStateOf("") }
    var showFilterDialog by remember { mutableStateOf(false) }

    // District filter (Dhaka / Faridpur …). An order's district comes from its area.
    var selectedDistrict by remember { mutableStateOf<String?>(null) }
    var orderLocations by remember { mutableStateOf<List<AdminLocation>>(emptyList()) }
    LaunchedEffect(Unit) {
        orderLocations = try { LocationRepository.loadAll() } catch (e: Exception) { emptyList() }
    }
    val areaDistrictMap = remember(orderLocations) { orderLocations.areaToDistrict() }

    // Who is signed in: a district admin only sees orders from their district
    val session = AdminAccess.current
    val scope = remember(session, orderLocations) { DistrictScope(session, orderLocations) }
    val orderDistricts = scope.myDistricts
    var showDateFilter by remember { mutableStateOf(false) }

    // Delete-by-date-range states
    var showDeleteDialog by remember { mutableStateOf(false) }
    var isDeleting by remember { mutableStateOf(false) }
    var deletedSoFar by remember { mutableStateOf(0) }   // live progress shown in the dialog
    var deleteJob by remember { mutableStateOf<Job?>(null) } // lets the admin stop a running delete
    val context = LocalContext.current

    // Date range filter
    var startDate by remember { mutableStateOf<LocalDate?>(null) }
    var endDate by remember { mutableStateOf<LocalDate?>(null) }

    // Time range filter
    var startTime by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var endTime by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    // Available filter options
    val allStatuses = listOf("Pending", "Accepted", "Preparing", "On the way", "Delivered", "Rejected", "Cancelled")
    val allSubLocations = remember { mutableStateOf<List<String>>(emptyList()) }

    // Scroll state for the orders list and scroll-to-top FAB
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val showScrollToTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 3 }
    }

    // Real-time listener.
    // FIX: it was started with LaunchedEffect and never removed, so every visit to
    // this tab added one more listener. During a big delete, every listener reloaded
    // 500 orders after each batch, which made deleting extremely slow.
    // Now it is removed when the screen closes, and paused while a delete runs.
    DisposableEffect(isDeleting) {
        if (isDeleting) {
            return@DisposableEffect onDispose { }
        }
        val registration = Firebase.firestore.collection("orders")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(500)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    isLoading = false
                    return@addSnapshotListener
                }

                if (snapshot != null) {
                    val orders = snapshot.documents.mapNotNull { doc ->
                        try {
                            val itemsData = doc.get("items") as? List<Map<String, Any>> ?: emptyList()
                            val orderItems = itemsData.map { itemMap ->
                                OrderItemDetail(
                                    name = itemMap["itemName"] as? String
                                        ?: itemMap["name"] as? String
                                        ?: "Unknown Item",
                                    quantity = (itemMap["quantity"] as? Number)?.toInt() ?: 0,
                                    price = (itemMap["itemPrice"] as? Number)?.toDouble()
                                        ?: (itemMap["price"] as? Number)?.toDouble()
                                        ?: 0.0,
                                    // Mapping new fields
                                    miniResName = itemMap["miniResName"] as? String,
                                    partnerStatus = itemMap["partnerStatus"] as? String
                                )
                            }

                            AdminOrder(
                                id = doc.id,
                                userId = doc.getString("userId") ?: "",
                                restaurantName = doc.getString("restaurantName") ?: "",
                                userName = doc.getString("userName") ?: "",
                                userPhone = doc.getString("userPhone") ?: "",
                                userSubLocation = doc.getString("userSubLocation") ?: "N/A",
                                riderName = doc.getString("riderName"),
                                orderStatus = doc.getString("orderStatus") ?: "",
                                totalPrice = doc.getDouble("totalPrice") ?: 0.0,
                                note = doc.getString("note") ?: "",
                                userNote = doc.getString("userNote") ?: "",
                                createdAt = doc.getTimestamp("createdAt") ?: Timestamp.now(),
                                items = orderItems
                            )
                        } catch (e: Exception) {
                            null
                        }
                    }
                    allOrders = orders

                    // Extract unique sub-locations
                    allSubLocations.value = orders.map { it.userSubLocation }
                        .filter { it.isNotBlank() && it != "N/A" }
                        .distinct()
                        .sorted()
                }
                isLoading = false
            }
        onDispose { registration.remove() }
    }

    // Apply filters
    val filteredOrders = remember(allOrders, selectedStatuses, selectedSubLocations, searchQuery, startDate, endDate, startTime, endTime, selectedDistrict, areaDistrictMap, scope) {
        allOrders.filter { order ->
            // District: what this admin may see, then the selected chip
            val districtMatch = scope.canSeeArea(order.userSubLocation) &&
                    (selectedDistrict == null || areaDistrictMap[order.userSubLocation] == selectedDistrict)

            // Status filter
            val statusMatch = selectedStatuses.isEmpty() || selectedStatuses.contains(order.orderStatus)

            // Sub-location filter
            val locationMatch = selectedSubLocations.isEmpty() || selectedSubLocations.contains(order.userSubLocation)

            // Search filter
            val searchMatch = if (searchQuery.isBlank()) {
                true
            } else {
                val query = searchQuery.trim()
                val phoneDigitsOnly = order.userPhone.filter { it.isDigit() }
                val queryDigitsOnly = query.filter { it.isDigit() }

                // Match full/partial phone number
                val phoneMatch = queryDigitsOnly.isNotEmpty() &&
                        phoneDigitsOnly.contains(queryDigitsOnly)

                // Match last 4 digits exactly when query is exactly 4 digits
                val lastFourMatch = queryDigitsOnly.length == 4 &&
                        phoneDigitsOnly.length >= 4 &&
                        phoneDigitsOnly.takeLast(4) == queryDigitsOnly

                order.items.any { item ->
                    item.name.contains(query, ignoreCase = true)
                } || order.restaurantName.contains(query, ignoreCase = true)
                        || order.userName.contains(query, ignoreCase = true)
                        || phoneMatch
                        || lastFourMatch
            }

            // Date range filter with time
            val dateTimeMatch = if (startDate == null && endDate == null && startTime == null && endTime == null) {
                true
            } else {
                val orderDateTime = order.createdAt.toDate()
                val calendar = Calendar.getInstance().apply { time = orderDateTime }

                val orderDate = Instant.ofEpochMilli(orderDateTime.time)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate()

                val orderHour = calendar.get(Calendar.HOUR_OF_DAY)
                val orderMinute = calendar.get(Calendar.MINUTE)

                // Date filter
                val afterStart = startDate?.let { orderDate.isAfter(it.minusDays(1)) } ?: true
                val beforeEnd = endDate?.let { orderDate.isBefore(it.plusDays(1)) } ?: true

                // Time filter
                val timeMatch = if (startTime != null || endTime != null) {
                    val orderTimeInMinutes = orderHour * 60 + orderMinute
                    val startTimeInMinutes = startTime?.let { it.first * 60 + it.second } ?: 0
                    val endTimeInMinutes = endTime?.let { it.first * 60 + it.second } ?: (23 * 60 + 59)

                    orderTimeInMinutes >= startTimeInMinutes && orderTimeInMinutes <= endTimeInMinutes
                } else {
                    true
                }

                afterStart && beforeEnd && timeMatch
            }

            districtMatch && statusMatch && locationMatch && searchMatch && dateTimeMatch
        }
    }

    val activeFilterCount = selectedStatuses.size + selectedSubLocations.size +
            (if (startDate != null || endDate != null) 1 else 0) +
            (if (startTime != null || endTime != null) 1 else 0)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Live Order Feed")
                        Text(
                            (if (scope.isSuper) "" else "${session.label} · ") + "${filteredOrders.size} orders",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showDeleteDialog = true }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Delete orders by date range",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }

                    IconButton(onClick = { showDateFilter = true }) {
                        Badge(
                            containerColor = if (startDate != null || endDate != null)
                                MaterialTheme.colorScheme.primary else Color.Transparent
                        ) {
                            Icon(Icons.Default.DateRange, contentDescription = "Date Filter")
                        }
                    }

                    IconButton(onClick = { showFilterDialog = true }) {
                        if (activeFilterCount > 0) {
                            Badge(
                                containerColor = MaterialTheme.colorScheme.primary
                            ) {
                                Text("$activeFilterCount")
                            }
                        }
                        Icon(Icons.Default.FilterList, contentDescription = "Filter")
                    }
                }
            )
        },
        floatingActionButton = {
            AnimatedVisibility(
                visible = showScrollToTop,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut()
            ) {
                FloatingActionButton(
                    onClick = {
                        coroutineScope.launch {
                            listState.animateScrollToItem(0)
                        }
                    }
                ) {
                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Scroll to top")
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // Search bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text("Search by name, phone, restaurant, or food...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )

            if (orderDistricts.size > 1) {
                DistrictFilterRow(
                    districts = orderDistricts,
                    selected = selectedDistrict,
                    onSelected = { selectedDistrict = it }
                )
            }

            // Active filters display
            if (selectedStatuses.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(selectedStatuses.toList()) { status ->
                        FilterChip(
                            selected = true,
                            onClick = { selectedStatuses = selectedStatuses - status },
                            label = { Text(status) },
                            trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp)) }
                        )
                    }
                }
            }

            if (selectedSubLocations.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(selectedSubLocations.toList()) { location ->
                        FilterChip(
                            selected = true,
                            onClick = { selectedSubLocations = selectedSubLocations - location },
                            label = { Text(location) },
                            trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp)) }
                        )
                    }
                }
            }

            if (startDate != null || endDate != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Date: ${startDate ?: "Start"} to ${endDate ?: "End"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        IconButton(
                            onClick = {
                                startDate = null
                                endDate = null
                            },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Clear dates",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            if (startTime != null || endTime != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Time: ${startTime?.let { "${it.first}:${it.second.toString().padStart(2, '0')}" } ?: "Start"} to ${endTime?.let { "${it.first}:${it.second.toString().padStart(2, '0')}" } ?: "End"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        IconButton(
                            onClick = {
                                startTime = null
                                endTime = null
                            },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Clear times",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            if (activeFilterCount > 0 || searchQuery.isNotEmpty() || selectedDistrict != null) {
                TextButton(
                    onClick = {
                        selectedStatuses = setOf()
                        selectedSubLocations = setOf()
                        selectedDistrict = null
                        searchQuery = ""
                        startDate = null
                        endDate = null
                        startTime = null
                        endTime = null
                    },
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    Icon(Icons.Default.Clear, contentDescription = "Clear all", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Clear all filters")
                }
            }

            Divider()

            // Orders list
            if (isLoading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (filteredOrders.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = "No results",
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            "No orders found",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(filteredOrders) { order ->
                        EnhancedOrderCard(order = order, userStatusCache = userStatusCache)
                    }
                }
            }
        }
    }

    if (showFilterDialog) {
        FilterDialog(
            allStatuses = allStatuses,
            selectedStatuses = selectedStatuses,
            onStatusesChanged = { selectedStatuses = it },
            allSubLocations = allSubLocations.value.filter { scope.canSeeArea(it) },
            selectedSubLocations = selectedSubLocations,
            onSubLocationsChanged = { selectedSubLocations = it },
            onDismiss = { showFilterDialog = false }
        )
    }

    if (showDateFilter) {
        DateTimeRangeFilterDialog(
            startDate = startDate,
            endDate = endDate,
            startTime = startTime,
            endTime = endTime,
            onStartDateSelected = { startDate = it },
            onEndDateSelected = { endDate = it },
            onStartTimeSelected = { startTime = it },
            onEndTimeSelected = { endTime = it },
            onDismiss = { showDateFilter = false }
        )
    }

    if (showDeleteDialog) {
        DeleteByDateRangeDialog(
            isDeleting = isDeleting,
            deletedSoFar = deletedSoFar,
            scopeNote = if (scope.isSuper) null else "Only orders from ${session.districts.joinToString(" + ")} will be deleted. Other districts' orders are not touched.",
            onDismiss = { if (!isDeleting) showDeleteDialog = false },
            onStop = { deleteJob?.cancel() },
            onConfirmDelete = { delStart, delEnd ->
                // Build timestamp bounds: start of delStart day .. end of delEnd day (phone's time zone)
                val zone = ZoneId.systemDefault()
                val startInstant = delStart.atStartOfDay(zone).toInstant()
                // plusDays(1) start-of-day gives an exclusive upper bound covering all of delEnd
                val endInstantExclusive = delEnd.plusDays(1).atStartOfDay(zone).toInstant()

                val startTs = Timestamp(Date.from(startInstant))
                val endTs = Timestamp(Date.from(endInstantExclusive))

                deletedSoFar = 0
                isDeleting = true // also pauses the live listener (see DisposableEffect above)

                deleteJob = coroutineScope.launch {
                    val db = Firebase.firestore
                    var totalDeleted = 0
                    // Which step is running, so an error message can say where it got stuck
                    var step = "reading orders"
                    var stepStartedAt = System.currentTimeMillis()
                    try {
                        // Delete page by page. Each page is read again from the start of the
                        // range, because the previous page no longer exists after it is deleted.
                        // A district admin skips other districts' orders, so for them the next
                        // page starts after the last order read (otherwise it would read the same
                        // skipped orders forever).
                        val onlyMyDistrict = !scope.isSuper
                        var lastRead: DocumentSnapshot? = null
                        while (true) {
                            // FIX: Source.SERVER. Before, an offline phone read orders from its
                            // cache and queued the delete, and commit().await() then waited
                            // for the server forever: the "loading and loading" with nothing deleted.
                            // FIX: time limits, so a bad connection shows an error instead of hanging.
                            step = "reading orders"
                            stepStartedAt = System.currentTimeMillis()
                            val snapshot = withTimeout(READ_TIMEOUT_MS) {
                                var query = db.collection("orders")
                                    .whereGreaterThanOrEqualTo("createdAt", startTs)
                                    .whereLessThan("createdAt", endTs)
                                    .orderBy("createdAt")
                                val after = lastRead
                                if (onlyMyDistrict && after != null) query = query.startAfter(after)
                                query.limit(DELETE_PAGE_SIZE.toLong())
                                    .get(Source.SERVER)
                                    .await()
                            }

                            Log.d(
                                "OrderDelete",
                                "Read ${snapshot.size()} orders in ${System.currentTimeMillis() - stepStartedAt} ms"
                            )
                            if (snapshot.isEmpty) break
                            lastRead = snapshot.documents.last()

                            val toDelete = if (onlyMyDistrict) {
                                snapshot.documents.filter { scope.canSeeArea(it.getString("userSubLocation") ?: "") }
                            } else {
                                snapshot.documents
                            }

                            if (toDelete.isNotEmpty()) {
                                step = "deleting orders"
                                stepStartedAt = System.currentTimeMillis()
                                val batch = db.batch()
                                toDelete.forEach { batch.delete(it.reference) }
                                withTimeout(COMMIT_TIMEOUT_MS) { batch.commit().await() }
                                Log.d(
                                    "OrderDelete",
                                    "Deleted ${toDelete.size} orders in ${System.currentTimeMillis() - stepStartedAt} ms"
                                )
                            }

                            totalDeleted += toDelete.size
                            deletedSoFar = totalDeleted

                            // Last page reached
                            if (snapshot.size() < DELETE_PAGE_SIZE) break
                        }

                        Toast.makeText(
                            context,
                            if (totalDeleted == 0) "No orders found in this date range."
                            else "Deleted $totalDeleted order(s).",
                            Toast.LENGTH_LONG
                        ).show()
                        showDeleteDialog = false
                    } catch (e: TimeoutCancellationException) {
                        val seconds = (System.currentTimeMillis() - stepStartedAt) / 1000
                        Log.e("OrderDelete", "Timed out while $step after $seconds s", e)
                        Toast.makeText(
                            context,
                            "Stopped: no answer from Firebase while $step ($seconds s). " +
                                    "Deleted $totalDeleted order(s). Run it again to continue.",
                            Toast.LENGTH_LONG
                        ).show()
                    } catch (e: CancellationException) {
                        // The admin pressed Stop (or left the screen)
                        Toast.makeText(
                            context,
                            "Stopped. Deleted $totalDeleted order(s).",
                            Toast.LENGTH_LONG
                        ).show()
                        throw e
                    } catch (e: Exception) {
                        Log.e("OrderDelete", "Failed while $step", e)
                        Toast.makeText(
                            context,
                            "Delete failed while $step after $totalDeleted order(s): ${e.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    } finally {
                        isDeleting = false // resumes the live listener with fresh data
                        deleteJob = null
                    }
                }
            }
        )
    }
}

// Orders deleted per batch. Every order is downloaded in full before it can be
// deleted, so a small batch keeps each step short on a mobile connection.
private const val DELETE_PAGE_SIZE = 50

// How long one step may take before the delete stops with a message
private const val READ_TIMEOUT_MS = 90_000L
private const val COMMIT_TIMEOUT_MS = 90_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeleteByDateRangeDialog(
    isDeleting: Boolean,
    deletedSoFar: Int,
    scopeNote: String? = null,
    onDismiss: () -> Unit,
    onStop: () -> Unit,
    onConfirmDelete: (LocalDate, LocalDate) -> Unit
) {
    var delStartDate by remember { mutableStateOf<LocalDate?>(null) }
    var delEndDate by remember { mutableStateOf<LocalDate?>(null) }
    var showStartPicker by remember { mutableStateOf(false) }
    var showEndPicker by remember { mutableStateOf(false) }
    var confirmChecked by remember { mutableStateOf(false) }

    val canDelete = delStartDate != null && delEndDate != null &&
            !delEndDate!!.isBefore(delStartDate!!) && confirmChecked && !isDeleting

    Dialog(onDismissRequest = onDismiss) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Delete Orders",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(Modifier.height(12.dp))

                Text(
                    "This will permanently delete ALL orders created within the selected date range (inclusive). This cannot be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
                scopeNote?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }

                Spacer(Modifier.height(16.dp))

                OutlinedButton(
                    onClick = { showStartPicker = true },
                    enabled = !isDeleting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.DateRange, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(delStartDate?.toString() ?: "Select Start Date")
                }

                Spacer(Modifier.height(8.dp))

                OutlinedButton(
                    onClick = { showEndPicker = true },
                    enabled = !isDeleting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.DateRange, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(delEndDate?.toString() ?: "Select End Date")
                }

                if (delStartDate != null && delEndDate != null && delEndDate!!.isBefore(delStartDate!!)) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "End date must be on or after start date.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isDeleting) { confirmChecked = !confirmChecked }
                ) {
                    Checkbox(
                        checked = confirmChecked,
                        onCheckedChange = { confirmChecked = it },
                        enabled = !isDeleting
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "I understand this permanently deletes these orders.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Spacer(Modifier.height(16.dp))

                // Live progress while deleting
                if (isDeleting) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (deletedSoFar == 0) "Finding orders…" else "Deleted $deletedSoFar order(s) so far…",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isDeleting) {
                        // Stops after the current batch. Already deleted orders stay deleted.
                        TextButton(onClick = onStop) {
                            Text("Stop")
                        }
                    } else {
                        TextButton(onClick = onDismiss) {
                            Text("Cancel")
                        }
                        Spacer(Modifier.width(4.dp))
                        Button(
                            onClick = { onConfirmDelete(delStartDate!!, delEndDate!!) },
                            enabled = canDelete,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text("Delete")
                        }
                    }
                }
            }
        }
    }

    if (showStartPicker) {
        // The date picker works in UTC, so convert with UTC (otherwise the day can shift by one)
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = delStartDate?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showStartPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let {
                        delStartDate = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    showStartPicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showStartPicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showEndPicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = delEndDate?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showEndPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let {
                        delEndDate = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    showEndPicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showEndPicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}

// ---------------------------------------------------------------------------
// Note feature — self-contained
// ---------------------------------------------------------------------------

@Composable
fun LiveNoteIconButton(orderId: String, existingNote: String) {
    var showDialog by remember { mutableStateOf(false) }
    var localNote by remember(existingNote) { mutableStateOf(existingNote) }

    if (showDialog) {
        LiveNoteDialog(
            orderId = orderId,
            initialNote = localNote,
            onDismiss = { showDialog = false },
            onSaved = { saved -> localNote = saved; showDialog = false }
        )
    }

    IconButton(onClick = { showDialog = true }, modifier = Modifier.size(40.dp)) {
        Icon(
            imageVector = if (localNote.isNotBlank()) Icons.Default.NoteAlt else Icons.Default.EditNote,
            contentDescription = if (localNote.isNotBlank()) "View note" else "Add note",
            tint = if (localNote.isNotBlank()) Color(0xFFF59E0B) else Color(0xFF9E9E9E),
            modifier = Modifier.size(26.dp)
        )
    }
}

@Composable
fun LiveNoteDialog(
    orderId: String,
    initialNote: String,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit
) {
    var noteText by remember { mutableStateOf(initialNote) }
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.NoteAlt, contentDescription = null, tint = Color(0xFFF59E0B), modifier = Modifier.size(24.dp))
                Text("Rider Note", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("View or edit the rider's note for this order.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp),
                    placeholder = { Text("No note yet...") },
                    maxLines = 6,
                    enabled = !isSaving
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    isSaving = true
                    Firebase.firestore.collection("orders").document(orderId)
                        .update("note", noteText.trim())
                        .addOnCompleteListener { isSaving = false; onSaved(noteText.trim()) }
                },
                enabled = !isSaving
            ) {
                if (isSaving) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                else Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !isSaving) { Text("Cancel") } }
    )
}

// ---------------------------------------------------------------------------
// Customer verification badge feature
// ---------------------------------------------------------------------------
// Status lives on the user's doc (users/{userId}.verificationStatus), not on
// the order, so marking a customer once applies to every order they've ever
// placed or will place — exactly what shows up on this badge next time.

enum class UserVerificationStatus(val label: String, val color: Color, val icon: ImageVector) {
    NOT_VERIFIED("Not Verified", Color(0xFF757575), Icons.Default.HelpOutline),
    VERIFIED("Verified", Color(0xFF2E7D32), Icons.Default.Verified),
    FAKE("Fake", Color(0xFFE65100), Icons.Default.Block),
    PROBLEM("Problem", Color(0xFFD32F2F), Icons.Default.ReportProblem);

    companion object {
        fun fromRaw(raw: String?): UserVerificationStatus =
            values().firstOrNull { it.label.equals(raw, ignoreCase = true) } ?: NOT_VERIFIED
    }
}

@Composable
fun UserVerificationBadge(userId: String, statusCache: SnapshotStateMap<String, String>) {
    var showDialog by remember { mutableStateOf(false) }

    // Fetch once per customer and cache it — repeat orders from the same
    // customer reuse the cached value instead of re-reading Firestore.
    LaunchedEffect(userId) {
        if (!statusCache.containsKey(userId)) {
            try {
                val snap = Firebase.firestore.collection("users").document(userId).get().await()
                statusCache[userId] = snap.getString("verificationStatus") ?: ""
            } catch (e: Exception) {
                // Leave uncached; a later recomposition (e.g. list refresh) will retry.
            }
        }
    }

    val currentStatus = UserVerificationStatus.fromRaw(statusCache[userId])

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = currentStatus.color.copy(alpha = 0.15f),
        onClick = { showDialog = true }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(currentStatus.icon, contentDescription = null, tint = currentStatus.color, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                currentStatus.label,
                color = currentStatus.color,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(2.dp))
            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = currentStatus.color, modifier = Modifier.size(16.dp))
        }
    }

    if (showDialog) {
        UserVerificationDialog(
            userId = userId,
            currentStatus = currentStatus,
            onDismiss = { showDialog = false },
            onChanged = { newStatus ->
                statusCache[userId] = newStatus.label
                showDialog = false
            }
        )
    }
}

@Composable
fun UserVerificationDialog(
    userId: String,
    currentStatus: UserVerificationStatus,
    onDismiss: () -> Unit,
    onChanged: (UserVerificationStatus) -> Unit
) {
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        shape = RoundedCornerShape(16.dp),
        title = { Text("Customer Status", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "This applies to the customer, so it'll show on all their orders.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray
                )
                Spacer(Modifier.height(8.dp))
                UserVerificationStatus.values().forEach { option ->
                    val isSelected = option == currentStatus
                    OutlinedButton(
                        onClick = {
                            if (!isSelected) {
                                isSaving = true
                                Firebase.firestore.collection("users").document(userId)
                                    .set(mapOf("verificationStatus" to option.label), SetOptions.merge())
                                    .addOnCompleteListener {
                                        isSaving = false
                                        onChanged(option)
                                    }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isSaving && !isSelected,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = option.color),
                        border = BorderStroke(1.dp, if (isSelected) option.color.copy(alpha = 0.3f) else option.color)
                    ) {
                        if (isSaving && isSelected) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(option.icon, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (isSelected) "✓ ${option.label} (current)" else option.label,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss, enabled = !isSaving) { Text("Close") } }
    )
}

// ---------------------------------------------------------------------------
// Customer details dialog — opened by tapping the customer's name
// ---------------------------------------------------------------------------

@Composable
fun UserDetailsDialog(userId: String, onDismiss: () -> Unit) {
    var userData by remember { mutableStateOf<Map<String, Any>?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current

    LaunchedEffect(userId) {
        try {
            val snap = Firebase.firestore.collection("users").document(userId).get().await()
            if (snap.exists()) {
                userData = snap.data
            } else {
                errorMessage = "User profile not found."
            }
        } catch (e: Exception) {
            errorMessage = e.localizedMessage ?: "Failed to load user details."
        } finally {
            isLoading = false
        }
    }

    // Pulls the first non-blank value found under any of the given keys —
    // profile field names have drifted a bit between app versions (e.g.
    // "phone" vs "phoneNumber"), so this covers both without guessing wrong.
    fun field(vararg keys: String): String {
        val data = userData ?: return "N/A"
        for (k in keys) {
            val v = data[k]?.toString()
            if (!v.isNullOrBlank()) return v
        }
        return "N/A"
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Customer Details", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Spacer(Modifier.height(12.dp))

                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) { CircularProgressIndicator() }
                    }
                    errorMessage != null -> {
                        Text(errorMessage!!, color = Color(0xFFD32F2F))
                    }
                    else -> {
                        Column {
                            UserDetailRow(label = "Name", value = field("name"))
                            UserDetailCopyableRow(
                                label = "Email",
                                value = field("email"),
                                onCopy = { value ->
                                    clipboardManager.setText(AnnotatedString(value))
                                    Toast.makeText(context, "Email copied", Toast.LENGTH_SHORT).show()
                                }
                            )
                            UserDetailCopyableRow(
                                label = "Phone",
                                value = field("phoneNumber", "phone"),
                                onCopy = { value ->
                                    clipboardManager.setText(AnnotatedString(value))
                                    Toast.makeText(context, "Phone copied", Toast.LENGTH_SHORT).show()
                                }
                            )
                            UserDetailRow(label = "Location", value = field("baseLocation"))
                            UserDetailRow(label = "Sub-location", value = field("subLocation"))
                            UserDetailRow(label = "Building", value = field("building"))
                            UserDetailRow(label = "Floor", value = field("floor"))
                            UserDetailRow(label = "Room", value = field("room"))
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Close") }
            }
        }
    }
}

@Composable
fun UserDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = Color.Gray,
            modifier = Modifier.width(100.dp)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun UserDetailCopyableRow(label: String, value: String, onCopy: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = Color.Gray,
            modifier = Modifier.width(100.dp)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        if (value != "N/A") {
            IconButton(onClick = { onCopy(value) }, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Default.ContentCopy,
                    contentDescription = "Copy $label",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Status change feature
// ---------------------------------------------------------------------------

@Composable
fun StatusChangeBadge(orderId: String, currentStatus: String, statusColor: Color) {
    var showDialog by remember { mutableStateOf(false) }
    var localStatus by remember(currentStatus) { mutableStateOf(currentStatus) }

    if (showDialog) {
        LiveStatusChangeDialog(
            orderId = orderId,
            currentStatus = localStatus,
            onDismiss = { showDialog = false },
            onChanged = { newStatus -> localStatus = newStatus; showDialog = false }
        )
    }

    val localColor = when (localStatus) {
        "Pending" -> Color(0xFF757575)
        "Accepted", "Preparing" -> Color(0xFF0D47A1)
        "On the way" -> Color(0xFFE65100)
        "Delivered" -> Color(0xFF1B5E20)
        "Rejected", "Cancelled" -> Color(0xFFD32F2F)
        else -> Color.Black
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = localColor.copy(alpha = 0.15f),
        modifier = Modifier.fillMaxWidth(),
        onClick = { showDialog = true }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(modifier = Modifier.size(10.dp).background(localColor, RoundedCornerShape(50)))
            Spacer(Modifier.width(8.dp))
            Text(text = localStatus, color = localColor, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Default.EditNote, contentDescription = "Change status", tint = localColor, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
fun LiveStatusChangeDialog(
    orderId: String,
    currentStatus: String,
    onDismiss: () -> Unit,
    onChanged: (String) -> Unit
) {
    var isSaving by remember { mutableStateOf(false) }
    val targetStatuses = listOf("Pending", "Cancelled")

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        title = { Text("Change Order Status", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Current: $currentStatus", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                Spacer(Modifier.height(8.dp))
                targetStatuses.forEach { status ->
                    val isSelected = status == currentStatus
                    val color = if (status == "Cancelled") Color(0xFFD32F2F) else Color(0xFF757575)
                    OutlinedButton(
                        onClick = {
                            if (!isSelected) {
                                isSaving = true
                                Firebase.firestore.collection("orders").document(orderId)
                                    .update("orderStatus", status)
                                    .addOnCompleteListener { isSaving = false; onChanged(status) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isSaving && !isSelected,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
                        border = BorderStroke(1.dp, if (isSelected) color.copy(alpha = 0.3f) else color)
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text(if (isSelected) "✓ $status (current)" else status, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss, enabled = !isSaving) { Text("Close") } }
    )
}

@Composable
fun EnhancedOrderCard(order: AdminOrder, userStatusCache: SnapshotStateMap<String, String>) {
    val sdf = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()) }
    val context = LocalContext.current

    val statusColor = when (order.orderStatus) {
        "Pending" -> Color(0xFF757575)
        "Accepted", "Preparing" -> Color(0xFF0D47A1)
        "On the way" -> Color(0xFFE65100)
        "Delivered" -> Color(0xFF1B5E20)
        "Rejected", "Cancelled" -> Color(0xFFD32F2F)
        else -> Color.Black
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(3.dp),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            // Customer verification badge — at the very top of the card
            if (order.userId.isNotBlank()) {
                UserVerificationBadge(userId = order.userId, statusCache = userStatusCache)
                Spacer(Modifier.height(8.dp))
            }

            // Header
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        order.restaurantName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        sdf.format(order.createdAt.toDate()),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LiveNoteIconButton(orderId = order.id, existingNote = order.note)
                    Text(
                        "৳${order.totalPrice}",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Divider()
            Spacer(Modifier.height(12.dp))

            // Items - UPDATED UI
            Text(
                "Items:",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))

            // Item deletion is only allowed while the order is still being
            // worked on — editing items after it's on the way/delivered/
            // cancelled/rejected doesn't make sense.
            val canEditItems = order.orderStatus in listOf("Pending", "Accepted", "Preparing")

            order.items.forEachIndexed { index, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp), // Increased padding slightly for spacing
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Item Name + MiniRes Name + Partner Status Badge
                    Column(modifier = Modifier.weight(1f)) {
                        // Logic from Rider App
                        val displayText = if (!item.miniResName.isNullOrBlank()) {
                            "${item.quantity}x ${item.name} (${item.miniResName})"
                        } else {
                            "${item.quantity}x ${item.name}"
                        }

                        Text(
                            displayText,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )

                        // Show partner status badge if available
                        if (!item.partnerStatus.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = when (item.partnerStatus) {
                                    "Accepted" -> Color(0xFF0D47A1).copy(alpha = 0.15f)
                                    "Ready" -> Color(0xFF2E7D32).copy(alpha = 0.15f)
                                    else -> Color.Gray.copy(alpha = 0.15f)
                                },
                                modifier = Modifier.padding(top = 4.dp)
                            ) {
                                Text(
                                    text = item.partnerStatus,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when (item.partnerStatus) {
                                        "Accepted" -> Color(0xFF0D47A1)
                                        "Ready" -> Color(0xFF2E7D32)
                                        else -> Color.Gray
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    // Item Price + delete button
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "৳${item.price * item.quantity}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (canEditItems) {
                            DeleteItemButton(order = order, item = item, itemIndex = index)
                        }
                    }
                }
            }

            // Customer's own note from checkout (e.g. "less spicy, no onions") —
            // shown directly, same idea as the rider app surfaces it.
            if (order.userNote.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFFFFF3E0),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Default.StickyNote2,
                            contentDescription = null,
                            tint = Color(0xFFE65100),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                "Customer Note",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFE65100)
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                order.userNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF5D4037)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Divider()
            Spacer(Modifier.height(12.dp))

            // Customer Info with Contact Actions
            var showUserDetails by remember { mutableStateOf(false) }
            if (showUserDetails && order.userId.isNotBlank()) {
                UserDetailsDialog(userId = order.userId, onDismiss = { showUserDetails = false })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    InfoRow(
                        label = "Customer:",
                        value = order.userName,
                        onClick = if (order.userId.isNotBlank()) { { showUserDetails = true } } else null
                    )
                    InfoRow(label = "Location:", value = order.userSubLocation)
                    InfoRow(label = "Rider:", value = order.riderName ?: "Not Assigned")

                    // Phone number with icons
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 2.dp)
                    ) {
                        Icon(
                            Icons.Default.Phone,
                            contentDescription = "Phone",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            order.userPhone,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Contact Action Buttons
                Row {
                    IconButton(onClick = {
                        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${order.userPhone}"))
                        context.startActivity(intent)
                    }) {
                        Icon(
                            Icons.Default.Call,
                            contentDescription = "Call Customer",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    IconButton(onClick = {
                        try {
                            var formattedNumber = order.userPhone.replace(Regex("[^0-9+]"), "")
                            if (formattedNumber.startsWith("01") && formattedNumber.length == 11) {
                                formattedNumber = "+880${formattedNumber.substring(1)}"
                            }
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                data = Uri.parse("https://api.whatsapp.com/send?phone=$formattedNumber")
                                setPackage("com.whatsapp.w4b")
                            }
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            Toast.makeText(context, "WhatsApp is not installed.", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Icon(
                            Icons.Default.Chat,
                            contentDescription = "WhatsApp Customer",
                            tint = Color(0xFF25D366)
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Clickable Status Badge
            StatusChangeBadge(orderId = order.id, currentStatus = order.orderStatus, statusColor = statusColor)
        }
    }
}

// ---------------------------------------------------------------------------
// Delete single item feature
// ---------------------------------------------------------------------------

@Composable
fun DeleteItemButton(order: AdminOrder, item: OrderItemDetail, itemIndex: Int) {
    var showDialog by remember { mutableStateOf(false) }

    IconButton(
        onClick = { showDialog = true },
        modifier = Modifier.size(28.dp).padding(start = 4.dp)
    ) {
        Icon(
            Icons.Default.DeleteOutline,
            contentDescription = "Remove item",
            tint = Color(0xFFD32F2F),
            modifier = Modifier.size(18.dp)
        )
    }

    if (showDialog) {
        DeleteItemConfirmDialog(
            order = order,
            item = item,
            itemIndex = itemIndex,
            onDismiss = { showDialog = false },
            onDeleted = { showDialog = false }
        )
    }
}

@Composable
fun DeleteItemConfirmDialog(
    order: AdminOrder,
    item: OrderItemDetail,
    itemIndex: Int,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit
) {
    var isDeleting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val isLastItem = order.items.size <= 1

    AlertDialog(
        onDismissRequest = { if (!isDeleting) onDismiss() },
        shape = RoundedCornerShape(16.dp),
        icon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = Color(0xFFD32F2F)) },
        title = { Text("Remove item?", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Remove \"${item.quantity}x ${item.name}\" from this order?")
                Text(
                    "৳${item.price * item.quantity} will be deducted from the total.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray
                )
                if (isLastItem) {
                    Spacer(Modifier.height(4.dp))
                    Surface(
                        color = Color(0xFFFFF3E0),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "This is the only item left — removing it will also cancel the order.",
                            modifier = Modifier.padding(8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFE65100)
                        )
                    }
                }
                errorMessage?.let {
                    Spacer(Modifier.height(2.dp))
                    Text(it, color = Color(0xFFD32F2F), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    isDeleting = true
                    errorMessage = null
                    val db = Firebase.firestore
                    val docRef = db.collection("orders").document(order.id)

                    fun matches(map: Map<String, Any>): Boolean {
                        val name = map["itemName"] as? String ?: map["name"] as? String ?: ""
                        val qty = (map["quantity"] as? Number)?.toInt() ?: -1
                        val price = (map["itemPrice"] as? Number)?.toDouble()
                            ?: (map["price"] as? Number)?.toDouble() ?: -1.0
                        return name == item.name && qty == item.quantity && price == item.price
                    }

                    // Run as a transaction so two admins removing items on the
                    // same order at the same time can't clobber each other's
                    // write — each transaction re-reads the freshest array.
                    db.runTransaction { transaction ->
                        val snapshot = transaction.get(docRef)
                        @Suppress("UNCHECKED_CAST")
                        val rawItems = (snapshot.get("items") as? List<Map<String, Any>>)
                            ?.toMutableList() ?: mutableListOf()

                        // Fast path: the item is still at the index we saw it
                        // at. Fallback: the array shifted (someone else edited
                        // it concurrently) — find it by matching content instead.
                        val targetIndex = if (itemIndex < rawItems.size && matches(rawItems[itemIndex])) {
                            itemIndex
                        } else {
                            rawItems.indexOfFirst { matches(it) }
                        }

                        if (targetIndex == -1) {
                            // Already removed by someone else — nothing to do.
                            false
                        } else {
                            rawItems.removeAt(targetIndex)

                            val currentTotal = snapshot.getDouble("totalPrice") ?: order.totalPrice
                            val newTotal = (currentTotal - (item.price * item.quantity)).coerceAtLeast(0.0)

                            transaction.update(docRef, "items", rawItems)
                            transaction.update(docRef, "totalPrice", newTotal)

                            // Don't leave a zero-item order sitting active.
                            if (rawItems.isEmpty()) {
                                transaction.update(docRef, "orderStatus", "Cancelled")
                            }
                            true
                        }
                    }.addOnSuccessListener { removed ->
                        isDeleting = false
                        if (removed) {
                            onDeleted()
                        } else {
                            errorMessage = "This item was already removed."
                        }
                    }.addOnFailureListener { e ->
                        isDeleting = false
                        errorMessage = e.localizedMessage ?: "Failed to remove item. Try again."
                    }
                },
                enabled = !isDeleting,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
            ) {
                if (isDeleting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                } else {
                    Text(if (isLastItem) "Remove & Cancel Order" else "Remove")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isDeleting) { Text("Cancel") }
        }
    )
}

@Composable
fun InfoRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .padding(vertical = 2.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = Color.Gray,
            modifier = Modifier.width(80.dp)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = if (onClick != null) MaterialTheme.colorScheme.primary else Color.Unspecified,
            textDecoration = if (onClick != null) TextDecoration.Underline else TextDecoration.None
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterDialog(
    allStatuses: List<String>,
    selectedStatuses: Set<String>,
    onStatusesChanged: (Set<String>) -> Unit,
    allSubLocations: List<String>,
    selectedSubLocations: Set<String>,
    onSubLocationsChanged: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Filters",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Spacer(Modifier.height(16.dp))

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        Text(
                            "Order Status",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(8.dp))
                    }

                    items(allStatuses) { status ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onStatusesChanged(
                                        if (selectedStatuses.contains(status)) {
                                            selectedStatuses - status
                                        } else {
                                            selectedStatuses + status
                                        }
                                    )
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = selectedStatuses.contains(status),
                                onCheckedChange = null
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(status)
                        }
                    }

                    if (allSubLocations.isNotEmpty()) {
                        item {
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "Sub-Location",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(8.dp))
                        }

                        items(allSubLocations) { location ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSubLocationsChanged(
                                            if (selectedSubLocations.contains(location)) {
                                                selectedSubLocations - location
                                            } else {
                                                selectedSubLocations + location
                                            }
                                        )
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = selectedSubLocations.contains(location),
                                    onCheckedChange = null
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(location)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = {
                        onStatusesChanged(setOf())
                        onSubLocationsChanged(setOf())
                    }) {
                        Text("Clear All")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = onDismiss) {
                        Text("Apply")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimeRangeFilterDialog(
    startDate: LocalDate?,
    endDate: LocalDate?,
    startTime: Pair<Int, Int>?,
    endTime: Pair<Int, Int>?,
    onStartDateSelected: (LocalDate?) -> Unit,
    onEndDateSelected: (LocalDate?) -> Unit,
    onStartTimeSelected: (Pair<Int, Int>?) -> Unit,
    onEndTimeSelected: (Pair<Int, Int>?) -> Unit,
    onDismiss: () -> Unit
) {
    var showStartDatePicker by remember { mutableStateOf(false) }
    var showEndDatePicker by remember { mutableStateOf(false) }
    var showStartTimePicker by remember { mutableStateOf(false) }
    var showEndTimePicker by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "Date & Time Filter",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(16.dp))

                Text(
                    "Date Range",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(Modifier.height(8.dp))

                OutlinedButton(
                    onClick = { showStartDatePicker = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.DateRange, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(startDate?.toString() ?: "Select Start Date")
                }

                Spacer(Modifier.height(8.dp))

                OutlinedButton(
                    onClick = { showEndDatePicker = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.DateRange, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(endDate?.toString() ?: "Select End Date")
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = {
                        onStartDateSelected(null)
                        onEndDateSelected(null)
                        onStartTimeSelected(null)
                        onEndTimeSelected(null)
                    }) {
                        Text("Clear All")
                    }

                    Row {
                        TextButton(onClick = onDismiss) {
                            Text("Cancel")
                        }
                        Button(onClick = onDismiss) {
                            Text("Apply")
                        }
                    }
                }
            }
        }
    }

    // Date Pickers
    if (showStartDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = startDate?.atStartOfDay(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showStartDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let {
                        onStartDateSelected(
                            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()
                        )
                    }
                    showStartDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showStartDatePicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showEndDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = endDate?.atStartOfDay(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showEndDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let {
                        onEndDateSelected(
                            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()
                        )
                    }
                    showEndDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showEndDatePicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    // Time Pickers
    if (showStartTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = startTime?.first ?: 0,
            initialMinute = startTime?.second ?: 0,
            is24Hour = true
        )
        TimePickerDialog(
            onDismissRequest = { showStartTimePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    onStartTimeSelected(Pair(timePickerState.hour, timePickerState.minute))
                    showStartTimePicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showStartTimePicker = false }) { Text("Cancel") }
            }
        ) {
            TimePicker(state = timePickerState)
        }
    }

    if (showEndTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = endTime?.first ?: 23,
            initialMinute = endTime?.second ?: 59,
            is24Hour = true
        )
        TimePickerDialog(
            onDismissRequest = { showEndTimePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    onEndTimeSelected(Pair(timePickerState.hour, timePickerState.minute))
                    showEndTimePicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showEndTimePicker = false }) { Text("Cancel") }
            }
        ) {
            TimePicker(state = timePickerState)
        }
    }
}

@Composable
fun TimePickerDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Dialog(onDismissRequest = onDismissRequest) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                content()
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    dismissButton()
                    Spacer(Modifier.width(8.dp))
                    confirmButton()
                }
            }
        }
    }
}
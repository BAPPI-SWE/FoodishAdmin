package com.yumzy.admin.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.MenuAnchorType
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import com.yumzy.admin.components.LocationPickerField
import com.yumzy.admin.data.AdminAccess
import com.yumzy.admin.data.AdminLocation
import com.yumzy.admin.data.DistrictScope
import com.yumzy.admin.data.GroupedCategory
import com.yumzy.admin.data.LocationRepository
import com.yumzy.admin.data.MainCategory
import com.yumzy.admin.data.MiniRestaurant
import com.yumzy.admin.data.StoreScreenCache
import com.yumzy.admin.data.StoreSubCategory
import com.yumzy.admin.data.districts
import com.yumzy.admin.data.districtsOf
import com.yumzy.admin.navigation.Screen
import com.yumzy.admin.utils.ImageUploadHelper
import com.yumzy.admin.utils.ImageUploadHelper.ImageType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** How the bulk location tool changes the lists. */
enum class BulkLocationMode(val label: String) {
    ADD("Add these areas"),
    REMOVE("Remove these areas"),
    REPLACE("Replace the whole list")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoreManagementScreen(navController: NavController) {
    // Data is kept in a ViewModel, so coming Back from a shop (or switching tabs)
    // shows the list instantly instead of loading the whole page again.
    val cache: StoreScreenCache = viewModel()
    var groupedCategories by cache::groupedCategories
    var miniRestaurants by cache::miniRestaurants
    var mainCategories by cache::mainCategories
    var locations by cache::locations

    // Spinner only on the very first load. After that, refreshes happen quietly
    // in the background (thin bar at the top) and the list never disappears.
    var isFirstLoad by remember { mutableStateOf(!cache.loadedOnce) }
    var isRefreshing by remember { mutableStateOf(false) }
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    var districtFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val tabs = listOf("Categories", "Shops")
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    // Shops whose open/close switch is being saved right now
    var updatingShopIds by remember { mutableStateOf(setOf<String>()) }

    var showAddEditDialog by remember { mutableStateOf(false) }
    var restaurantToEdit by remember { mutableStateOf<MiniRestaurant?>(null) }

    // For category management
    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var categoryToEdit by remember { mutableStateOf<StoreSubCategory?>(null) }

    // For delete confirmation
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var itemToDelete by remember { mutableStateOf<Any?>(null) }
    var deleteType by remember { mutableStateOf("") } // "shop" or "category"

    // Open / close many shops at once
    var showCloseAllConfirm by remember { mutableStateOf(false) }

    // Bulk location assignment
    var showBulkLocationDialog by remember { mutableStateOf(false) }
    var isBulkUpdating by remember { mutableStateOf(false) }

    // Who is signed in: a district admin only sees and changes their own district
    val session = AdminAccess.current
    val scope = remember(session, locations) { DistrictScope(session, locations) }
    val districts = scope.myDistricts

    fun refreshData() {
        coroutineScope.launch {
            isRefreshing = true
            try {
                val db = Firebase.firestore
                val mainCatsResult = db.collection("store_main_categories").get().await()
                val subCatsResult = db.collection("store_sub_categories").get().await()
                val miniResResult = db.collection("mini_restaurants").get().await()
                locations = try {
                    LocationRepository.loadAll()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    locations
                }

                mainCategories = mainCatsResult.documents.mapNotNull { it.toObject(MainCategory::class.java)?.copy(id = it.id) }

                val subCategories = subCatsResult.documents.mapNotNull { it.toObject(StoreSubCategory::class.java)?.copy(id = it.id) }
                    .sortedBy { it.priority }

                miniRestaurants = miniResResult.documents.mapNotNull { it.toObject(MiniRestaurant::class.java)?.copy(id = it.id) }
                    .sortedBy { it.priority }

                val subCategoriesMap = subCategories.groupBy { it.parentCategory }
                groupedCategories = mainCategories.map { mainCat ->
                    GroupedCategory(mainCategory = mainCat, subCategories = subCategoriesMap[mainCat.id] ?: emptyList())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, "Error fetching data: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                isRefreshing = false
                isFirstLoad = false
                cache.loadedOnce = true
            }
        }
    }

    /** Change one shop in the list on screen, without reloading anything. */
    fun updateShopLocally(id: String, transform: (MiniRestaurant) -> MiniRestaurant) {
        miniRestaurants = miniRestaurants.map { if (it.id == id) transform(it) else it }
    }

    /** Open/close one shop. The switch flips instantly; it flips back only if saving fails. */
    fun setShopOpen(shop: MiniRestaurant, isOpen: Boolean) {
        val newStatus = if (isOpen) "yes" else "no"
        val oldStatus = shop.open
        updateShopLocally(shop.id) { it.copy(open = newStatus) }
        updatingShopIds = updatingShopIds + shop.id
        Firebase.firestore.collection("mini_restaurants").document(shop.id)
            .update("open", newStatus)
            .addOnSuccessListener {
                updatingShopIds = updatingShopIds - shop.id
            }
            .addOnFailureListener { e ->
                updatingShopIds = updatingShopIds - shop.id
                updateShopLocally(shop.id) { it.copy(open = oldStatus) }
                Toast.makeText(context, "Could not update ${shop.name}: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    fun deleteShop(restaurant: MiniRestaurant) {
        // Remove from the screen right away; put it back if deleting fails.
        val before = miniRestaurants
        miniRestaurants = miniRestaurants.filter { it.id != restaurant.id }
        coroutineScope.launch {
            try {
                Firebase.firestore.collection("mini_restaurants").document(restaurant.id).delete().await()

                // Also delete all items associated with this shop
                val itemsSnapshot = Firebase.firestore.collection("store_items")
                    .whereEqualTo("miniRes", restaurant.id)
                    .get().await()
                for (doc in itemsSnapshot.documents) {
                    val itemImageUrl = doc.getString("imageUrl")
                    if (!itemImageUrl.isNullOrBlank()) {
                        try { ImageUploadHelper.deleteImage(itemImageUrl) } catch (_: Exception) { }
                    }
                    doc.reference.delete().await()
                }
                if (restaurant.imageUrl.isNotBlank()) {
                    try { ImageUploadHelper.deleteImage(restaurant.imageUrl) } catch (_: Exception) { }
                }
                Toast.makeText(context, "Shop deleted", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                miniRestaurants = before
                Toast.makeText(context, "Error deleting shop: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * A district admin cannot delete a shop/category that another district also uses.
     * Instead, only their own areas are removed from it (it disappears from their list).
     */
    fun removeFromMyDistrict(collection: String, id: String, areas: List<String>, onLocal: (List<String>) -> Unit, undo: () -> Unit) {
        val remaining = scope.lockedAreas(areas)
        onLocal(remaining)
        Firebase.firestore.collection(collection).document(id)
            .update("availableLocations", remaining)
            .addOnSuccessListener {
                Toast.makeText(context, "Removed from your district", Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener { e ->
                undo()
                Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    fun deleteOrDetachShop(shop: MiniRestaurant) {
        if (scope.isShared(shop.availableLocations)) {
            val before = miniRestaurants
            removeFromMyDistrict(
                "mini_restaurants", shop.id, shop.availableLocations,
                onLocal = { remaining -> updateShopLocally(shop.id) { it.copy(availableLocations = remaining) } },
                undo = { miniRestaurants = before }
            )
        } else {
            deleteShop(shop)
        }
    }

    fun deleteOrDetachCategory(category: StoreSubCategory) {
        val before = groupedCategories
        if (scope.isShared(category.availableLocations)) {
            removeFromMyDistrict(
                "store_sub_categories", category.id, category.availableLocations,
                onLocal = { remaining ->
                    groupedCategories = groupedCategories.map { g ->
                        g.copy(subCategories = g.subCategories.map {
                            if (it.id == category.id) it.copy(availableLocations = remaining) else it
                        })
                    }
                },
                undo = { groupedCategories = before }
            )
            return
        }
        // Remove from screen now; restore if it fails
        groupedCategories = groupedCategories.map { g ->
            g.copy(subCategories = g.subCategories.filter { it.id != category.id })
        }
        coroutineScope.launch {
            try {
                Firebase.firestore.collection("store_sub_categories").document(category.id).delete().await()
                category.imageUrl?.let {
                    try { ImageUploadHelper.deleteImage(it) } catch (_: Exception) { }
                }
                Toast.makeText(context, "Category Deleted", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                groupedCategories = before
                Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * Bulk location tool.
     * shopDistrict = null -> all shops, otherwise only shops that already serve that district.
     */
    fun applyBulkLocations(
        mode: BulkLocationMode,
        areas: List<String>,
        includeCategories: Boolean,
        includeShops: Boolean,
        shopDistrict: String?
    ) {
        coroutineScope.launch {
            isBulkUpdating = true
            try {
                val db = Firebase.firestore
                // Only what this admin can see (a district admin: only their district)
                val categories = if (includeCategories) {
                    groupedCategories.flatMap { it.subCategories }.filter { scope.isVisible(it.availableLocations, null) }
                } else emptyList()
                val shops = if (!includeShops) emptyList() else miniRestaurants.filter {
                    scope.isVisible(it.availableLocations, shopDistrict)
                }

                // New list for one document. Replace keeps other districts' areas for district admins.
                fun newList(old: List<String>): List<String> = when (mode) {
                    BulkLocationMode.ADD -> (old + areas).distinct()
                    BulkLocationMode.REMOVE -> old - areas.toSet()
                    BulkLocationMode.REPLACE -> scope.mergeSelection(old, areas)
                }
                fun valueFor(old: List<String>): Any = when (mode) {
                    BulkLocationMode.ADD -> FieldValue.arrayUnion(*areas.toTypedArray())
                    BulkLocationMode.REMOVE -> FieldValue.arrayRemove(*areas.toTypedArray())
                    BulkLocationMode.REPLACE -> newList(old)
                }
                val writes = categories.map { db.collection("store_sub_categories").document(it.id) to valueFor(it.availableLocations) } +
                        shops.map { db.collection("mini_restaurants").document(it.id) to valueFor(it.availableLocations) }

                writes.chunked(400).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { (ref, value) -> batch.update(ref, "availableLocations", value) }
                    batch.commit().await()
                }

                val catIds = categories.map { it.id }.toSet()
                val shopIds = shops.map { it.id }.toSet()
                groupedCategories = groupedCategories.map { g ->
                    g.copy(subCategories = g.subCategories.map {
                        if (it.id in catIds) it.copy(availableLocations = newList(it.availableLocations)) else it
                    })
                }
                miniRestaurants = miniRestaurants.map {
                    if (it.id in shopIds) it.copy(availableLocations = newList(it.availableLocations)) else it
                }

                Toast.makeText(
                    context,
                    "Updated ${categories.size} categories and ${shops.size} shops",
                    Toast.LENGTH_LONG
                ).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, "Error updating locations: ${e.message}", Toast.LENGTH_LONG).show()
                refreshData()
            } finally {
                isBulkUpdating = false
            }
        }
    }

    /** Open or close many shops. district = null -> every shop. */
    fun setManyShopsOpen(isOpen: Boolean, district: String?) {
        val newStatus = if (isOpen) "yes" else "no"
        val targets = miniRestaurants.filter { scope.isVisible(it.availableLocations, district) }
        if (targets.isEmpty()) return
        val before = miniRestaurants
        val ids = targets.map { it.id }.toSet()
        miniRestaurants = miniRestaurants.map { if (it.id in ids) it.copy(open = newStatus) else it }
        coroutineScope.launch {
            try {
                val db = Firebase.firestore
                targets.chunked(400).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { batch.update(db.collection("mini_restaurants").document(it.id), "open", newStatus) }
                    batch.commit().await()
                }
                val where = district?.let { " in $it" } ?: ""
                Toast.makeText(
                    context,
                    "${targets.size} shops$where ${if (isOpen) "opened" else "closed"}",
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                miniRestaurants = before
                Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshData()
    }

    // Lists after the district filter
    val filteredShops = miniRestaurants.filter { scope.isVisible(it.availableLocations, districtFilter) }
    val filteredGroups = if (scope.isSuper && districtFilter == null) groupedCategories else groupedCategories.map { g ->
        g.copy(subCategories = g.subCategories.filter { scope.isVisible(it.availableLocations, districtFilter) })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Store Management")
                        Text(
                            (if (scope.isSuper) "" else "${session.label} · ") + if (selectedTabIndex == 1) {
                                val open = filteredShops.count { !it.open.equals("no", true) }
                                "$open open · ${filteredShops.size - open} closed"
                            } else {
                                "${filteredGroups.sumOf { it.subCategories.size }} categories"
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                actions = {
                    if (scope.isSuper) {
                        IconButton(onClick = { navController.navigate(Screen.Admins.route) }) {
                            Icon(Icons.Default.AdminPanelSettings, contentDescription = "Manage Admins")
                        }
                    }
                    IconButton(onClick = { navController.navigate(Screen.Locations.route) }) {
                        Icon(Icons.Default.Map, contentDescription = "Manage Locations")
                    }
                    IconButton(onClick = { showBulkLocationDialog = true }) {
                        Icon(
                            Icons.Default.EditLocationAlt,
                            contentDescription = "Set Locations For Many",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (selectedTabIndex == 1) {
                        IconButton(onClick = { showCloseAllConfirm = true }) {
                            Icon(
                                Icons.Default.DoNotDisturb,
                                contentDescription = "Open / Close Many Shops",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            when (selectedTabIndex) {
                0 -> FloatingActionButton(onClick = {
                    categoryToEdit = null
                    showAddCategoryDialog = true
                }) {
                    Icon(Icons.Default.Add, contentDescription = "Add Sub-Category")
                }
                1 -> FloatingActionButton(onClick = {
                    restaurantToEdit = null
                    showAddEditDialog = true
                }) {
                    Icon(Icons.Default.Add, contentDescription = "Add Mini-Restaurant")
                }
            }
        }
    ) { paddingValues ->
        Column(Modifier.padding(paddingValues)) {
            TabRow(selectedTabIndex = selectedTabIndex) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTabIndex == index,
                        onClick = { selectedTabIndex = index },
                        text = { Text(title) }
                    )
                }
            }

            // Thin bar while saving / refreshing in the background (page stays visible)
            if (isRefreshing && !isFirstLoad || isBulkUpdating) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                Spacer(Modifier.height(4.dp))
            }

            if (districts.size > 1) {
                DistrictFilterRow(
                    districts = districts,
                    selected = districtFilter,
                    onSelected = { districtFilter = it }
                )
            }

            if (isFirstLoad) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                when (selectedTabIndex) {
                    0 -> CategoriesManagementContent(
                        groupedCategories = filteredGroups,
                        locations = locations,
                        onCategoryClick = { categoryToEdit = it },
                        onDeleteClick = { category ->
                            itemToDelete = category
                            deleteType = "category"
                            showDeleteConfirm = true
                        }
                    )
                    1 -> ShopsContent(
                        miniRestaurants = filteredShops,
                        locations = locations,
                        updatingShopIds = updatingShopIds,
                        onCardClick = { miniRes ->
                            navController.navigate(Screen.MiniResSubCategories.createRoute(miniRes.id, miniRes.name, miniRes.parentCategory))
                        },
                        onEditClick = { miniRes ->
                            restaurantToEdit = miniRes
                            showAddEditDialog = true
                        },
                        onDeleteClick = { miniRes ->
                            itemToDelete = miniRes
                            deleteType = "shop"
                            showDeleteConfirm = true
                        },
                        onStatusChange = { miniRes, isOpen -> setShopOpen(miniRes, isOpen) }
                    )
                }
            }
        }

        if (showBulkLocationDialog) {
            BulkLocationDialog(
                locations = scope.myLocations,
                totalCategories = groupedCategories.sumOf { g -> g.subCategories.count { scope.isVisible(it.availableLocations, null) } },
                shops = miniRestaurants.filter { scope.isVisible(it.availableLocations, null) },
                isSuper = scope.isSuper,
                initialDistrict = districtFilter,
                isUpdating = isBulkUpdating,
                onDismiss = { showBulkLocationDialog = false },
                onApply = { mode, areas, includeCategories, includeShops, shopDistrict ->
                    applyBulkLocations(mode, areas, includeCategories, includeShops, shopDistrict)
                    showBulkLocationDialog = false
                }
            )
        }

        if (showCloseAllConfirm) {
            OpenCloseManyDialog(
                // A district admin with one district only needs "All my shops"
                districts = if (scope.isSuper || districts.size > 1) districts else emptyList(),
                allLabel = if (scope.isSuper) "All shops" else "All my shops",
                initialDistrict = districtFilter,
                countFor = { d -> miniRestaurants.count { scope.isVisible(it.availableLocations, d) } },
                onDismiss = { showCloseAllConfirm = false },
                onConfirm = { isOpen, district ->
                    showCloseAllConfirm = false
                    setManyShopsOpen(isOpen, district)
                }
            )
        }

        // Delete Confirmation Dialog
        if (showDeleteConfirm) {
            AlertDialog(
                onDismissRequest = { showDeleteConfirm = false },
                title = { Text("Confirm Delete") },
                text = {
                    when (deleteType) {
                        "shop" -> {
                            val shop = itemToDelete as? MiniRestaurant
                            if (shop != null && scope.isShared(shop.availableLocations)) {
                                Text("'${shop.name}' is also used in ${scope.otherDistricts(shop.availableLocations).joinToString()}. It will only be removed from your district, not deleted.")
                            } else {
                                Text("Are you sure you want to delete '${shop?.name}'? This will also delete all items in this shop.")
                            }
                        }
                        "category" -> {
                            val category = itemToDelete as? StoreSubCategory
                            if (category != null && scope.isShared(category.availableLocations)) {
                                Text("'${category.name}' is also used in ${scope.otherDistricts(category.availableLocations).joinToString()}. It will only be removed from your district, not deleted.")
                            } else {
                                Text("Are you sure you want to delete '${category?.name}' category?")
                            }
                        }
                        else -> Text("Are you sure you want to delete this item?")
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            when (deleteType) {
                                "shop" -> deleteOrDetachShop(itemToDelete as MiniRestaurant)
                                "category" -> deleteOrDetachCategory(itemToDelete as StoreSubCategory)
                            }
                            showDeleteConfirm = false
                            itemToDelete = null
                        }
                    ) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showDeleteConfirm = false
                        itemToDelete = null
                    }) {
                        Text("Cancel")
                    }
                }
            )
        }

        // Shop Add/Edit Dialog
        if (showAddEditDialog) {
            val editing = restaurantToEdit
            AddEditMiniRestaurantDialog(
                // A district admin only sees and edits their own areas; the others are kept on save
                restaurant = editing?.copy(availableLocations = scope.editableSelection(editing.availableLocations)),
                mainCategories = mainCategories,
                locations = scope.myLocations,
                note = editing?.let { scope.sharedNote(it.availableLocations) },
                onDismiss = { showAddEditDialog = false },
                onSave = { name: String, imageUri: Uri?, parentId: String, pickedAreas: List<String>, openStatus: Boolean, password: String, priority: Int, cuisine: String ->
                    val areas = scope.mergeSelection(editing?.availableLocations.orEmpty(), pickedAreas)
                    coroutineScope.launch {
                        isRefreshing = true
                        try {
                            if (imageUri != null) {
                                Toast.makeText(context, "Uploading image...", Toast.LENGTH_SHORT).show()
                            }
                            val imageUrl: String = if (imageUri != null) {
                                if (editing != null) {
                                    ImageUploadHelper.replaceImage(
                                        context = context,
                                        oldImageUrl = editing.imageUrl,
                                        newImageUri = imageUri,
                                        folder = "mini_restaurants",
                                        imageType = ImageType.RESTAURANT
                                    )
                                } else {
                                    ImageUploadHelper.uploadImage(
                                        context = context,
                                        uri = imageUri,
                                        folder = "mini_restaurants",
                                        imageType = ImageType.RESTAURANT
                                    )
                                }
                            } else {
                                editing?.imageUrl ?: ""
                            }

                            val data = hashMapOf<String, Any>(
                                "name" to name,
                                "imageUrl" to imageUrl,
                                "parentCategory" to parentId,
                                "availableLocations" to areas,
                                "open" to if (openStatus) "yes" else "no",
                                "password" to password,
                                "priority" to priority,
                                "cuisine" to cuisine
                            )

                            val updated = MiniRestaurant(
                                name = name, imageUrl = imageUrl, open = if (openStatus) "yes" else "no",
                                parentCategory = parentId, availableLocations = areas,
                                password = password, priority = priority, cuisine = cuisine
                            )
                            if (editing == null) {
                                val ref = Firebase.firestore.collection("mini_restaurants").add(data).await()
                                miniRestaurants = (miniRestaurants + updated.copy(id = ref.id)).sortedBy { it.priority }
                            } else {
                                // merge = keep any other field (e.g. hiddenCharge, discounts) that this form does not show
                                Firebase.firestore.collection("mini_restaurants").document(editing.id)
                                    .set(data, SetOptions.merge()).await()
                                miniRestaurants = miniRestaurants
                                    .map { if (it.id == editing.id) updated.copy(id = editing.id) else it }
                                    .sortedBy { it.priority }
                            }
                            Toast.makeText(context, "Shop Saved!", Toast.LENGTH_SHORT).show()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                        } finally {
                            isRefreshing = false
                        }
                    }
                    showAddEditDialog = false
                },
                onDelete = { _ ->
                    editing?.let { deleteOrDetachShop(it) }
                    showAddEditDialog = false
                }
            )
        }

        // Category Add Dialog
        if (showAddCategoryDialog) {
            EditCategoryDialog(
                mainCategories = mainCategories,
                locations = scope.myLocations,
                onDismiss = { showAddCategoryDialog = false },
                onSave = { name: String, imageUri: Uri?, parentId: String, areas: List<String>, priority: Int ->
                    coroutineScope.launch {
                        try {
                            if (imageUri == null) {
                                Toast.makeText(context, "Please select an image.", Toast.LENGTH_SHORT).show()
                                return@launch
                            }
                            isRefreshing = true
                            Toast.makeText(context, "Uploading image...", Toast.LENGTH_SHORT).show()
                            val imageUrl: String = ImageUploadHelper.uploadImage(
                                context = context,
                                uri = imageUri,
                                folder = "subcategories",
                                imageType = ImageType.SUBCATEGORY
                            )
                            val newCategory = hashMapOf<String, Any>(
                                "name" to name,
                                "imageUrl" to imageUrl,
                                "parentCategory" to parentId,
                                "availableLocations" to areas,
                                "priority" to priority
                            )
                            val ref = Firebase.firestore.collection("store_sub_categories").add(newCategory).await()
                            val created = StoreSubCategory(
                                id = ref.id, name = name, parentCategory = parentId,
                                imageUrl = imageUrl, availableLocations = areas, priority = priority
                            )
                            groupedCategories = groupedCategories.map { g ->
                                if (g.mainCategory.id == parentId) g.copy(subCategories = (g.subCategories + created).sortedBy { it.priority }) else g
                            }
                            Toast.makeText(context, "Category Added", Toast.LENGTH_SHORT).show()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                        } finally {
                            isRefreshing = false
                        }
                    }
                    showAddCategoryDialog = false
                }
            )
        }

        // Category Edit Dialog
        categoryToEdit?.let { category ->
            EditCategoryDialog(
                mainCategories = mainCategories,
                locations = scope.myLocations,
                subCategory = category.copy(availableLocations = scope.editableSelection(category.availableLocations)),
                note = scope.sharedNote(category.availableLocations),
                onDismiss = { categoryToEdit = null },
                onSave = { name: String, imageUri: Uri?, parentId: String, pickedAreas: List<String>, priority: Int ->
                    val areas = scope.mergeSelection(category.availableLocations, pickedAreas)
                    coroutineScope.launch {
                        isRefreshing = true
                        try {
                            val imageUrl: String = if (imageUri != null) {
                                Toast.makeText(context, "Uploading image...", Toast.LENGTH_SHORT).show()
                                ImageUploadHelper.replaceImage(
                                    context = context,
                                    oldImageUrl = category.imageUrl ?: "",
                                    newImageUri = imageUri,
                                    folder = "subcategories",
                                    imageType = ImageType.SUBCATEGORY
                                )
                            } else {
                                category.imageUrl ?: ""
                            }

                            val updatedCategory = mapOf(
                                "name" to name,
                                "imageUrl" to imageUrl,
                                "parentCategory" to parentId,
                                "availableLocations" to areas,
                                "priority" to priority
                            )
                            Firebase.firestore.collection("store_sub_categories").document(category.id)
                                .update(updatedCategory).await()

                            val updated = category.copy(
                                name = name, imageUrl = imageUrl, parentCategory = parentId,
                                availableLocations = areas, priority = priority
                            )
                            groupedCategories = groupedCategories.map { g ->
                                val without = g.subCategories.filter { it.id != category.id }
                                val list = if (g.mainCategory.id == parentId) without + updated else without
                                g.copy(subCategories = list.sortedBy { it.priority })
                            }
                            Toast.makeText(context, "Category Updated", Toast.LENGTH_SHORT).show()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                        } finally {
                            isRefreshing = false
                        }
                    }
                    categoryToEdit = null
                },
                onDelete = {
                    deleteOrDetachCategory(category)
                    categoryToEdit = null
                }
            )
        }
    }
}

/** "All | Dhaka | Faridpur" chips. Used on the Store screen. */
@Composable
fun DistrictFilterRow(
    districts: List<String>,
    selected: String?,
    onSelected: (String?) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            FilterChip(
                selected = selected == null,
                onClick = { onSelected(null) },
                label = { Text("All districts") }
            )
        }
        items(districts) { d ->
            FilterChip(
                selected = selected == d,
                onClick = { onSelected(if (selected == d) null else d) },
                label = { Text(d) },
                leadingIcon = if (selected == d) {
                    { Icon(Icons.Default.Place, contentDescription = null, modifier = Modifier.size(16.dp)) }
                } else null
            )
        }
    }
}

/** Open or close all shops, or only the shops of one district. */
@Composable
fun OpenCloseManyDialog(
    districts: List<String>,
    allLabel: String = "All shops",
    initialDistrict: String?,
    countFor: (String?) -> Int,
    onDismiss: () -> Unit,
    onConfirm: (isOpen: Boolean, district: String?) -> Unit
) {
    var isOpen by remember { mutableStateOf(false) }
    var district by remember { mutableStateOf(initialDistrict?.takeIf { it in districts }) }
    val options: List<String?> = listOf<String?>(null) + districts

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isOpen) "Open shops" else "Close shops") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !isOpen, onClick = { isOpen = false }, label = { Text("Close") })
                    FilterChip(selected = isOpen, onClick = { isOpen = true }, label = { Text("Open") })
                }
                Spacer(Modifier.height(4.dp))
                Text("Which shops?", style = MaterialTheme.typography.labelLarge)
                options.forEach { d ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = district == d, onClick = { district = d }),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = district == d, onClick = { district = d })
                        Text(if (d == null) "$allLabel (${countFor(null)})" else "Only $d shops (${countFor(d)})")
                    }
                }
                Text(
                    "A shop belongs to a district when at least one of its areas is in that district.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(isOpen, district) },
                enabled = countFor(district) > 0,
                colors = if (isOpen) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Text(if (isOpen) "Open ${countFor(district)}" else "Close ${countFor(district)}")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun CategoriesManagementContent(
    groupedCategories: List<GroupedCategory>,
    locations: List<AdminLocation>,
    onCategoryClick: (StoreSubCategory) -> Unit,
    onDeleteClick: (StoreSubCategory) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(groupedCategories.filter { it.subCategories.isNotEmpty() }, key = { it.mainCategory.id }) { group ->
            Text(
                text = group.mainCategory.name,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            group.subCategories.forEach { subCat ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onCategoryClick(subCat) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AsyncImage(
                                model = subCat.imageUrl,
                                contentDescription = subCat.name,
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = subCat.name,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Priority: ${subCat.priority}", // Show Priority
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.Gray
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = locationBadge(locations, subCat.availableLocations),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 12.dp)
                            )
                            IconButton(
                                onClick = { onDeleteClick(subCat) },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Delete",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
fun ShopsContent(
    miniRestaurants: List<MiniRestaurant>,
    locations: List<AdminLocation>,
    updatingShopIds: Set<String>,
    onCardClick: (MiniRestaurant) -> Unit,
    onEditClick: (MiniRestaurant) -> Unit,
    onDeleteClick: (MiniRestaurant) -> Unit,
    onStatusChange: (MiniRestaurant, Boolean) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (miniRestaurants.isEmpty()) {
            item {
                Text(
                    "No shops here.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp)
                )
            }
        }
        // key = shop id, so only the changed card redraws when a switch is flipped
        items(miniRestaurants, key = { it.id }) { restaurant ->
            MiniRestaurantAdminCard(
                restaurant = restaurant,
                subtitle = locationBadge(locations, restaurant.availableLocations),
                isUpdating = restaurant.id in updatingShopIds,
                onClick = { onCardClick(restaurant) },
                onStatusChange = { isOpen -> onStatusChange(restaurant, isOpen) },
                onEditClick = { onEditClick(restaurant) },
                onDeleteClick = { onDeleteClick(restaurant) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniRestaurantAdminCard(
    restaurant: MiniRestaurant,
    subtitle: String = "",
    isUpdating: Boolean = false,
    onClick: () -> Unit,
    onStatusChange: (Boolean) -> Unit,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val isClosed = restaurant.open.equals("no", ignoreCase = true)
    Card(
        modifier = Modifier.fillMaxWidth().height(180.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(4.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = restaurant.imageUrl,
                contentDescription = restaurant.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
            )
            if (isClosed) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Lock, contentDescription = "Closed", tint = Color.White, modifier = Modifier.size(48.dp))
                }
            }
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onEditClick) {
                            Text("EDIT", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        IconButton(
                            onClick = onDeleteClick,
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Delete",
                                tint = Color.White
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isUpdating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(if (isClosed) "Closed" else "Open", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = !isClosed,
                            onCheckedChange = onStatusChange,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.primary,
                                checkedTrackColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                }
                Column {
                    Text(
                        text = restaurant.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontSize = 22.sp
                    )
                    Text(
                        text = if (subtitle.isBlank()) "Priority: ${restaurant.priority}"
                        else "Priority: ${restaurant.priority} · $subtitle",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditMiniRestaurantDialog(
    restaurant: MiniRestaurant?,
    mainCategories: List<MainCategory>,
    locations: List<AdminLocation>,
    note: String? = null,
    onDismiss: () -> Unit,
    onSave: (String, Uri?, String, List<String>, Boolean, String, Int, String) -> Unit,
    onDelete: ((MiniRestaurant) -> Unit)? = null
) {
    var name by remember { mutableStateOf(restaurant?.name ?: "") }
    var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
    var isOpen by remember { mutableStateOf(restaurant?.open?.equals("yes", true) ?: true) }

    // UPDATED: New State variables
    var password by remember { mutableStateOf(restaurant?.password ?: "") }
    var priority by remember { mutableStateOf(restaurant?.priority?.toString() ?: "1") }
    var cuisine by remember { mutableStateOf(restaurant?.cuisine ?: "") }
    var cuisineExpanded by remember { mutableStateOf(false) }
    val cuisineSuggestions = listOf(
        "fast food", "biryani", "chinese", "bengali", "indian",
        "pizza", "burger", "coffee", "dessert", "snacks", "beverage"
    )

    var expanded by remember { mutableStateOf(false) }
    var selectedParent by remember { mutableStateOf(mainCategories.find { it.id == restaurant?.parentCategory }) }
    var selectedLocations by remember { mutableStateOf(restaurant?.availableLocations ?: emptyList()) }
    var triedSave by remember { mutableStateOf(false) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        selectedImageUri = uri
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.padding(16.dp)) {
            Column(modifier = Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (restaurant == null) "Add Shop" else "Edit Shop", style = MaterialTheme.typography.titleLarge)

                TextField(value = name, onValueChange = { name = it }, label = { Text("Shop Name") }, isError = triedSave && name.isBlank())

                // UPDATED: Password and Priority Fields
                TextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    placeholder = { Text("For restaurant login") }
                )

                TextField(
                    value = priority,
                    onValueChange = { if (it.all { char -> char.isDigit() }) priority = it },
                    label = { Text("Priority") },
                    placeholder = { Text("Lower number shows first") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )

                // Cuisine field — what type of food this shop serves
                ExposedDropdownMenuBox(
                    expanded = cuisineExpanded,
                    onExpandedChange = { cuisineExpanded = !cuisineExpanded }
                ) {
                    TextField(
                        value = cuisine,
                        onValueChange = { cuisine = it },
                        label = { Text("Cuisine (type of food)") },
                        placeholder = { Text("e.g. fast food, biryani, coffee") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = cuisineExpanded) },
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryEditable)
                    )
                    ExposedDropdownMenu(
                        expanded = cuisineExpanded,
                        onDismissRequest = { cuisineExpanded = false }
                    ) {
                        cuisineSuggestions.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option) },
                                onClick = {
                                    cuisine = option
                                    cuisineExpanded = false
                                }
                            )
                        }
                    }
                }

                // Image Picker Field
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clickable { imagePickerLauncher.launch("image/*") },
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        when {
                            selectedImageUri != null -> {
                                AsyncImage(
                                    model = selectedImageUri,
                                    contentDescription = "Selected image",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            }
                            restaurant?.imageUrl?.isNotBlank() == true -> {
                                AsyncImage(
                                    model = restaurant.imageUrl,
                                    contentDescription = "Current image",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            }
                            else -> {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        Icons.Default.AddPhotoAlternate,
                                        contentDescription = "Select image",
                                        modifier = Modifier.size(48.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text("Tap to select image", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }

                        // Show upload icon overlay
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp),
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Icon(
                                Icons.Default.CloudUpload,
                                contentDescription = "Upload",
                                modifier = Modifier.padding(8.dp).size(24.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                    TextField(
                        value = selectedParent?.name ?: "Select Main Category",
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        mainCategories.forEach { mainCat ->
                            DropdownMenuItem(text = { Text(mainCat.name) }, onClick = { selectedParent = mainCat; expanded = false })
                        }
                    }
                }

                note?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFFB26A00))
                }
                LocationPickerField(
                    label = "Delivers to (areas) *",
                    locations = locations,
                    selected = selectedLocations,
                    onSelectionChanged = { selectedLocations = it },
                    isError = triedSave && selectedLocations.isEmpty()
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Shop Status:")
                    Spacer(Modifier.width(8.dp))
                    Text(if (isOpen) "Open" else "Closed")
                    Spacer(Modifier.weight(1f))
                    Switch(checked = isOpen, onCheckedChange = { isOpen = it })
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    if (restaurant != null && onDelete != null) {
                        var showDeleteConfirm by remember { mutableStateOf(false) }
                        TextButton(
                            onClick = { showDeleteConfirm = true },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Delete Shop")
                        }
                        if (showDeleteConfirm) {
                            AlertDialog(
                                onDismissRequest = { showDeleteConfirm = false },
                                title = { Text("Delete Shop?") },
                                text = { Text("Are you sure you want to delete '${restaurant.name}'? This will also delete all items in this shop.") },
                                confirmButton = {
                                    Button(
                                        onClick = {
                                            onDelete(restaurant)
                                            showDeleteConfirm = false
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                                    ) {
                                        Text("Delete")
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = { showDeleteConfirm = false }) {
                                        Text("Cancel")
                                    }
                                }
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    Row {
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                        Button(onClick = {
                            triedSave = true
                            val parent = selectedParent
                            if (name.isBlank() || parent == null || selectedLocations.isEmpty()) {
                                return@Button
                            }
                            // Only require image for new restaurants
                            if (restaurant == null && selectedImageUri == null) {
                                return@Button
                            }
                            onSave(name, selectedImageUri, parent.id, selectedLocations, isOpen, password, priority.toIntOrNull() ?: 0, cuisine.trim())
                        }) { Text("Save") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditCategoryDialog(
    mainCategories: List<MainCategory>,
    locations: List<AdminLocation>,
    subCategory: StoreSubCategory? = null,
    note: String? = null,
    onDismiss: () -> Unit,
    onSave: (String, Uri?, String, List<String>, Int) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    var name by remember { mutableStateOf(subCategory?.name ?: "") }
    var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var selectedParent by remember { mutableStateOf(mainCategories.find { it.id == subCategory?.parentCategory }) }
    var selectedLocations by remember { mutableStateOf(subCategory?.availableLocations ?: emptyList()) }
    var triedSave by remember { mutableStateOf(false) }

    // UPDATED: Priority State
    var priority by remember { mutableStateOf(subCategory?.priority?.toString() ?: "1") }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        selectedImageUri = uri
    }

    Dialog(onDismissRequest = onDismiss) {
        Card {
            Column(modifier = Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (subCategory == null) "Add Sub-Category" else "Edit Sub-Category", style = MaterialTheme.typography.titleLarge)

                TextField(value = name, onValueChange = { name = it }, label = { Text("Sub-Category Name") }, isError = triedSave && name.isBlank())

                // UPDATED: Priority Field
                TextField(
                    value = priority,
                    onValueChange = { if (it.all { char -> char.isDigit() }) priority = it },
                    label = { Text("Priority") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )

                // Image Picker Field
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clickable { imagePickerLauncher.launch("image/*") },
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        when {
                            selectedImageUri != null -> {
                                AsyncImage(
                                    model = selectedImageUri,
                                    contentDescription = "Selected image",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            }
                            subCategory?.imageUrl?.isNotBlank() == true -> {
                                AsyncImage(
                                    model = subCategory.imageUrl,
                                    contentDescription = "Current image",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            }
                            else -> {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        Icons.Default.AddPhotoAlternate,
                                        contentDescription = "Select image",
                                        modifier = Modifier.size(48.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text("Tap to select image", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }

                        // Show upload icon overlay
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp),
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Icon(
                                Icons.Default.CloudUpload,
                                contentDescription = "Upload",
                                modifier = Modifier.padding(8.dp).size(24.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                    TextField(
                        value = selectedParent?.name ?: "Select Main Category",
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        mainCategories.forEach { mainCat ->
                            DropdownMenuItem(text = { Text(mainCat.name) }, onClick = { selectedParent = mainCat; expanded = false })
                        }
                    }
                }

                note?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFFB26A00))
                }
                LocationPickerField(
                    label = "Show in areas *",
                    locations = locations,
                    selected = selectedLocations,
                    onSelectionChanged = { selectedLocations = it },
                    isError = triedSave && selectedLocations.isEmpty()
                )

                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (onDelete != null) {
                        var showDeleteConfirm by remember { mutableStateOf(false) }
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                        }
                        if(showDeleteConfirm){
                            AlertDialog(
                                onDismissRequest = { showDeleteConfirm = false },
                                title = { Text("Delete Category?") },
                                text = { Text("Are you sure you want to delete '${subCategory?.name}'? This cannot be undone.")},
                                confirmButton = {
                                    Button(
                                        onClick = { onDelete(); showDeleteConfirm = false },
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                                    ) {
                                        Text("Delete")
                                    }
                                },
                                dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }}
                            )
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = {
                        triedSave = true
                        val currentParent = selectedParent
                        if(name.isBlank() || currentParent == null || selectedLocations.isEmpty()){
                            return@Button
                        }
                        // Only require image for new categories
                        if (subCategory == null && selectedImageUri == null) {
                            return@Button
                        }
                        onSave(name, selectedImageUri, currentParent.id, selectedLocations, priority.toIntOrNull() ?: 0)
                    }) {
                        Text("Save")
                    }
                }
            }
        }
    }
}

/** "Dhaka · 8 areas" / "Dhaka + Faridpur · 12 areas" / "No areas" */
fun locationBadge(locations: List<AdminLocation>, areas: List<String>): String {
    if (areas.isEmpty()) return "No areas"
    val districts = locations.districtsOf(areas)
    val prefix = if (districts.isEmpty()) "" else districts.joinToString(" + ") + " · "
    return "$prefix${areas.size} area${if (areas.size == 1) "" else "s"}"
}

/**
 * Change the area list of many sub-categories and shops at once.
 * Add / Remove keep every other area as it is (safe for two districts).
 * Replace overwrites the whole list (the old behaviour).
 */
@Composable
fun BulkLocationDialog(
    locations: List<AdminLocation>,
    totalCategories: Int,
    shops: List<MiniRestaurant>,
    isSuper: Boolean = true,
    initialDistrict: String?,
    isUpdating: Boolean,
    onDismiss: () -> Unit,
    onApply: (mode: BulkLocationMode, areas: List<String>, includeCategories: Boolean, includeShops: Boolean, shopDistrict: String?) -> Unit
) {
    var selectedAreas by remember { mutableStateOf<List<String>>(emptyList()) }
    var mode by remember { mutableStateOf(BulkLocationMode.ADD) }
    var includeCategories by remember { mutableStateOf(true) }
    var includeShops by remember { mutableStateOf(true) }
    var shopDistrict by remember { mutableStateOf(initialDistrict?.takeIf { d -> locations.any { it.districtLabel == d } }) }
    var showConfirm by remember { mutableStateOf(false) }

    val districts = locations.districts()
    val shopCount = shops.count { shopDistrict == null || shopDistrict in locations.districtsOf(it.availableLocations) }
    val targetCategories = if (includeCategories) totalCategories else 0
    val targetShops = if (includeShops) shopCount else 0

    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.padding(8.dp)) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Set Locations For Many", style = MaterialTheme.typography.titleLarge)

                Text("1. What to do", style = MaterialTheme.typography.labelLarge)
                BulkLocationMode.entries.forEach { m ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = mode == m, onClick = { mode = m }),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = mode == m, onClick = { mode = m })
                        Text(m.label)
                    }
                }
                if (mode == BulkLocationMode.REPLACE) {
                    Text(
                        if (isSuper) "Careful: Replace removes every area that you do not select — including the other district's areas."
                        else "Replace changes only your district's areas. Other districts' areas stay as they are.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Text("2. Areas", style = MaterialTheme.typography.labelLarge)
                LocationPickerField(
                    label = "Areas",
                    locations = locations,
                    selected = selectedAreas,
                    onSelectionChanged = { selectedAreas = it }
                )

                Text("3. Apply to", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeCategories, onCheckedChange = { includeCategories = it })
                    Text("All $totalCategories store sub-categories")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeShops, onCheckedChange = { includeShops = it })
                    Text("Shops")
                }
                if (includeShops && districts.size > 1) {
                    Column(Modifier.padding(start = 24.dp)) {
                        (listOf<String?>(null) + districts).forEach { d ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .selectable(selected = shopDistrict == d, onClick = { shopDistrict = d }),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = shopDistrict == d, onClick = { shopDistrict = d })
                                val n = shops.count { d == null || d in locations.districtsOf(it.availableLocations) }
                                Text(if (d == null) (if (isSuper) "All shops ($n)" else "All my shops ($n)") else "Only $d shops ($n)")
                            }
                        }
                    }
                }

                Text(
                    "Will change $targetCategories categories and $targetShops shops.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss, enabled = !isUpdating) { Text("Cancel") }
                    Button(
                        onClick = { showConfirm = true },
                        enabled = selectedAreas.isNotEmpty() && !isUpdating && (targetCategories + targetShops) > 0
                    ) {
                        if (isUpdating) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("Apply")
                    }
                }
            }
        }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("Apply?") },
            text = {
                val verb = when (mode) {
                    BulkLocationMode.ADD -> "ADD ${selectedAreas.size} area(s) to"
                    BulkLocationMode.REMOVE -> "REMOVE ${selectedAreas.size} area(s) from"
                    BulkLocationMode.REPLACE -> "OVERWRITE the area list with ${selectedAreas.size} area(s) on"
                }
                Text("This will $verb $targetCategories categories and $targetShops shops. Continue?")
            },
            confirmButton = {
                Button(onClick = {
                    showConfirm = false
                    onApply(mode, selectedAreas, includeCategories, includeShops, shopDistrict)
                }) { Text("Yes, Apply") }
            },
            dismissButton = { TextButton(onClick = { showConfirm = false }) { Text("Cancel") } }
        )
    }
}

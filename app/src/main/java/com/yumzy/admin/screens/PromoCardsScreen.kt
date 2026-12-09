package com.yumzy.admin.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.exifinterface.media.ExifInterface
import coil.compose.AsyncImage
import com.google.firebase.Timestamp
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import com.google.firebase.storage.ktx.storage
import com.yumzy.admin.components.LocationPickerField
import com.yumzy.admin.data.AdminAccess
import com.yumzy.admin.data.AdminLocation
import com.yumzy.admin.data.DistrictScope
import com.yumzy.admin.data.LocationRepository
import com.yumzy.admin.data.allAreas
import com.yumzy.admin.data.areasInDistrict
import com.yumzy.admin.utils.ImageUploadHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

// ─────────────────────────────────────────────────────────────────────────
// OFFERS TAB  =  two things the user app shows on its home screen
//
//  1) OFFER CARDS  : the small cards in a scrolling row under the top bar.
//                    Firestore: promo_cards      Storage: promo_cards/
//                    Image: 1000 x 800 px (5:4). Shown for every location.
//                    Tapping a card opens the selected restaurant.
//
//  2) BANNERS      : the wide sliding banner under the categories.
//                    Firestore: offers           Storage: offers/
//                    Image: 1320 x 600 px (11:5). Shown only in the selected locations.
//
// The admin can pick any photo. The built-in cropper cuts and resizes it to
// exactly the right size, so every image fits the user app perfectly.
// ─────────────────────────────────────────────────────────────────────────
private const val PROMO_COLLECTION = "promo_cards"
private const val PROMO_STORAGE_FOLDER = "promo_cards"
private const val PromoAspectRatio = 5f / 4f
private const val PromoOutputWidth = 1000
private const val PromoOutputHeight = 800

private const val BANNER_COLLECTION = "offers"
private const val BANNER_STORAGE_FOLDER = "offers"
private const val BannerAspectRatio = 11f / 5f
private const val BannerOutputWidth = 1320
private const val BannerOutputHeight = 600

private data class PromoCard(
    val id: String,
    val imageUrl: String,
    val restaurantId: String,
    val restaurantName: String,
    val restaurantType: String, // "MINI" = mini_restaurants, "MAIN" = restaurants
    val priority: Int,
    val active: Boolean,
    // Areas where the card shows. Empty = everywhere (old cards have no field = everywhere).
    val availableLocations: List<String> = emptyList()
)

private data class OfferBanner(
    val id: String,
    val imageUrl: String,
    val availableLocations: List<String>,
    val priority: Int,
    val active: Boolean
)

// One entry in the "Restaurant / shop" dropdown.
private data class ShopOption(
    val id: String,
    val name: String,
    val type: String,
    val areas: List<String> = emptyList() // where this shop delivers
)

private fun shopLabel(shop: ShopOption): String =
    if (shop.type == "MAIN") "${shop.name} (pre-order restaurant)" else shop.name

// ═════════════════════════════════════════════════════════════════════════
// SCREEN  (title + two tabs)
// ═════════════════════════════════════════════════════════════════════════
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromoCardsScreen() {
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Offer Cards", "Banners")
    var locations by remember { mutableStateOf<List<AdminLocation>>(emptyList()) }
    var districtFilter by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        locations = try { LocationRepository.loadAll() } catch (e: Exception) { emptyList() }
    }
    // A district admin only sees and manages their district's cards and banners
    val session = AdminAccess.current
    val scope = remember(session, locations) { DistrictScope(session, locations) }
    val districts = scope.myDistricts

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Offers") })
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            TabRow(selectedTabIndex = selectedTabIndex) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTabIndex == index,
                        onClick = { selectedTabIndex = index },
                        text = { Text(title) }
                    )
                }
            }
            if (districts.size > 1) {
                DistrictFilterRow(
                    districts = districts,
                    selected = districtFilter,
                    onSelected = { districtFilter = it }
                )
            }
            when (selectedTabIndex) {
                0 -> PromoCardsTab(locations = locations, scope = scope, districtFilter = districtFilter)
                1 -> OfferBannersTab(locations = locations, scope = scope, districtFilter = districtFilter)
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════
// TAB 1: OFFER CARDS
// ═════════════════════════════════════════════════════════════════════════
@Composable
private fun PromoCardsTab(locations: List<AdminLocation>, scope: DistrictScope, districtFilter: String?) {
    var cards by remember { mutableStateOf<List<PromoCard>>(emptyList()) }
    var shops by remember { mutableStateOf<List<ShopOption>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }      // first load only
    var isRefreshing by remember { mutableStateOf(false) }  // quiet refresh, list stays

    var showEditor by remember { mutableStateOf(false) }
    var cardToEdit by remember { mutableStateOf<PromoCard?>(null) }
    var cardToDelete by remember { mutableStateOf<PromoCard?>(null) }

    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    fun refreshData() {
        if (cards.isEmpty()) isLoading = true else isRefreshing = true
        coroutineScope.launch {
            try {
                val db = Firebase.firestore

                // Existing offer cards
                val cardSnapshot = db.collection(PROMO_COLLECTION).get().await()
                cards = cardSnapshot.documents.map { doc ->
                    PromoCard(
                        id = doc.id,
                        imageUrl = doc.get("imageUrl") as? String ?: "",
                        restaurantId = doc.get("restaurantId") as? String ?: "",
                        restaurantName = doc.get("restaurantName") as? String ?: "",
                        restaurantType = doc.get("restaurantType") as? String ?: "MINI",
                        priority = (doc.get("priority") as? Number)?.toInt() ?: 0,
                        active = doc.get("active") as? Boolean ?: true,
                        availableLocations = (doc.get("availableLocations") as? List<*>)
                            ?.mapNotNull { it?.toString() } ?: emptyList()
                    )
                }.sortedWith(compareBy<PromoCard> { it.priority }.thenBy { it.restaurantName })

                // Restaurants for the dropdown
                val options = mutableListOf<ShopOption>()
                val miniResSnapshot = db.collection("mini_restaurants").get().await()
                miniResSnapshot.documents.forEach { doc ->
                    options.add(
                        ShopOption(
                            doc.id, doc.get("name") as? String ?: "Unnamed shop", "MINI",
                            (doc.get("availableLocations") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
                        )
                    )
                }
                try {
                    // The older "restaurants" collection (pre-order restaurants) is optional.
                    val mainResSnapshot = db.collection("restaurants").get().await()
                    mainResSnapshot.documents.forEach { doc ->
                        options.add(
                            ShopOption(
                                doc.id, doc.get("name") as? String ?: "Unnamed restaurant", "MAIN",
                                (doc.get("deliveryLocations") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
                            )
                        )
                    }
                } catch (e: Exception) {
                    // Not readable or not used: the dropdown simply shows the shops only.
                }
                shops = options.sortedBy { it.name.lowercase() }
            } catch (e: Exception) {
                Toast.makeText(context, "Error loading offer cards: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                isLoading = false
                isRefreshing = false
            }
        }
    }

    fun deleteCard(card: PromoCard) {
        val before = cards
        // A card also used by another district: only remove this admin's areas from it
        if (scope.isShared(card.availableLocations) && card.availableLocations.isNotEmpty()) {
            val remaining = scope.lockedAreas(card.availableLocations)
            cards = cards.map { if (it.id == card.id) it.copy(availableLocations = remaining) else it }
            Firebase.firestore.collection(PROMO_COLLECTION).document(card.id)
                .update("availableLocations", remaining)
                .addOnSuccessListener { Toast.makeText(context, "Removed from your district", Toast.LENGTH_SHORT).show() }
                .addOnFailureListener { e ->
                    cards = before
                    Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            return
        }
        // Remove from the screen now; put it back if deleting fails
        cards = cards.filter { it.id != card.id }
        coroutineScope.launch {
            try {
                Firebase.firestore.collection(PROMO_COLLECTION).document(card.id).delete().await()
                if (card.imageUrl.isNotBlank()) {
                    try { ImageUploadHelper.deleteImage(card.imageUrl) } catch (_: Exception) { }
                }
                Toast.makeText(context, "Offer card deleted", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                cards = before
                Toast.makeText(context, "Error deleting card: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun setCardActive(card: PromoCard, isActive: Boolean) {
        // Update the list straight away so the switch feels instant
        cards = cards.map { if (it.id == card.id) it.copy(active = isActive) else it }
        Firebase.firestore.collection(PROMO_COLLECTION).document(card.id)
            .update("active", isActive)
            .addOnFailureListener { e ->
                cards = cards.map { if (it.id == card.id) it.copy(active = card.active) else it }
                Toast.makeText(context, "Could not update: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    // District filter: cards for "everywhere" show under every district
    // District admins also see "everywhere" cards, but read-only.
    val shownCards = cards.filter { c ->
        c.availableLocations.isEmpty() || scope.isVisible(c.availableLocations, districtFilter)
    }

    LaunchedEffect(Unit) {
        refreshData()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (isRefreshing) {
            LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    HelpCard(
                        title = "Offer cards (small cards row)",
                        body = "• ${cards.size} cards, ${cards.count { it.active }} showing in the app.\n" +
                                "• Each card can show everywhere or only in selected areas. " +
                                "Guests (not logged in) see every card.\n" +
                                "• Tapping a card opens the restaurant you select here.\n" +
                                "• Lower priority number shows first. The home screen shows the first 6 cards, " +
                                "the rest appear under \"See all offers\".\n" +
                                "• Image size: $PromoOutputWidth × $PromoOutputHeight px (5:4). " +
                                "Any photo works: you crop it here and the app resizes it for you.\n" +
                                "• The user app adds an \"Order Now\" tag in the bottom-left corner, " +
                                "so keep that corner of the picture free of text."
                    )
                }

                if (shownCards.isEmpty()) {
                    item { EmptyListMessage(if (cards.isEmpty()) "No offer cards yet. Tap + to add the first one." else "No offer cards for this district.") }
                } else {
                    items(shownCards, key = { it.id }) { card ->
                        val readOnly = !scope.isSuper && card.availableLocations.isEmpty()
                        PromoCardAdminRow(
                            card = card,
                            readOnly = readOnly,
                            locationText = when {
                                readOnly -> "Everywhere · only a super admin can change it"
                                card.availableLocations.isEmpty() -> "Everywhere"
                                else -> locationBadge(locations, card.availableLocations)
                            },
                            onEditClick = {
                                cardToEdit = card
                                showEditor = true
                            },
                            onDeleteClick = { cardToDelete = card },
                            onActiveChange = { isActive -> setCardActive(card, isActive) }
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                cardToEdit = null
                showEditor = true
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = "Add offer card")
        }
    }

    // Add / edit
    if (showEditor) {
        PromoCardEditorDialog(
            card = cardToEdit,
            scope = scope,
            // A district admin can only link cards to shops in their district
            shops = if (scope.isSuper) shops else shops.filter { s -> s.areas.any { it in scope.myAreas } },
            locations = locations,
            onDismiss = { showEditor = false },
            onSaved = {
                showEditor = false
                refreshData()
            }
        )
    }

    // Delete confirmation
    cardToDelete?.let { card ->
        AlertDialog(
            onDismissRequest = { cardToDelete = null },
            title = { Text("Delete offer card?") },
            text = { Text("The card for '${card.restaurantName}' will be removed from the user app.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteCard(card)
                    cardToDelete = null
                }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { cardToDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun PromoCardAdminRow(
    card: PromoCard,
    readOnly: Boolean = false,
    locationText: String,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onActiveChange: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = card.imageUrl,
                contentDescription = "Offer image",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(110.dp)
                    .aspectRatio(PromoAspectRatio)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = card.restaurantName.ifBlank { "Unknown restaurant" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Priority: ${card.priority} · $locationText",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                ActiveStatusText(isActive = card.active)
                if (!readOnly) EditDeleteButtons(onEditClick = onEditClick, onDeleteClick = onDeleteClick)
            }
            Switch(checked = card.active, onCheckedChange = onActiveChange, enabled = !readOnly)
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════
// TAB 2: BANNERS  (the wide slider, "offers" collection)
// ═════════════════════════════════════════════════════════════════════════
@Composable
private fun OfferBannersTab(locations: List<AdminLocation>, scope: DistrictScope, districtFilter: String?) {
    var banners by remember { mutableStateOf<List<OfferBanner>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }      // first load only
    var isRefreshing by remember { mutableStateOf(false) }  // quiet refresh, list stays

    var showEditor by remember { mutableStateOf(false) }
    var bannerToEdit by remember { mutableStateOf<OfferBanner?>(null) }
    var bannerToDelete by remember { mutableStateOf<OfferBanner?>(null) }

    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    fun refreshData() {
        if (banners.isEmpty()) isLoading = true else isRefreshing = true
        coroutineScope.launch {
            try {
                val db = Firebase.firestore

                // Existing banners. Banners you added by hand in Firebase appear here too.
                val bannerSnapshot = db.collection(BANNER_COLLECTION).get().await()
                banners = bannerSnapshot.documents.map { doc ->
                    OfferBanner(
                        id = doc.id,
                        imageUrl = doc.get("imageUrl") as? String ?: "",
                        availableLocations = (doc.get("availableLocations") as? List<*>)
                            ?.filterIsInstance<String>() ?: emptyList(),
                        priority = (doc.get("priority") as? Number)?.toInt() ?: 0,
                        active = doc.get("active") as? Boolean ?: true
                    )
                }.sortedBy { it.priority }
            } catch (e: Exception) {
                Toast.makeText(context, "Error loading banners: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                isLoading = false
                isRefreshing = false
            }
        }
    }

    fun deleteBanner(banner: OfferBanner) {
        val before = banners
        // A banner also used by another district: only remove this admin's areas from it
        if (scope.isShared(banner.availableLocations)) {
            val remaining = scope.lockedAreas(banner.availableLocations)
            banners = banners.map { if (it.id == banner.id) it.copy(availableLocations = remaining) else it }
            Firebase.firestore.collection(BANNER_COLLECTION).document(banner.id)
                .update("availableLocations", remaining)
                .addOnSuccessListener { Toast.makeText(context, "Removed from your district", Toast.LENGTH_SHORT).show() }
                .addOnFailureListener { e ->
                    banners = before
                    Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            return
        }
        banners = banners.filter { it.id != banner.id }
        coroutineScope.launch {
            try {
                Firebase.firestore.collection(BANNER_COLLECTION).document(banner.id).delete().await()
                if (banner.imageUrl.isNotBlank()) {
                    try { ImageUploadHelper.deleteImage(banner.imageUrl) } catch (_: Exception) { }
                }
                Toast.makeText(context, "Banner deleted", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                banners = before
                Toast.makeText(context, "Error deleting banner: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun setBannerActive(banner: OfferBanner, isActive: Boolean) {
        banners = banners.map { if (it.id == banner.id) it.copy(active = isActive) else it }
        Firebase.firestore.collection(BANNER_COLLECTION).document(banner.id)
            .update("active", isActive)
            .addOnFailureListener { e ->
                banners = banners.map { if (it.id == banner.id) it.copy(active = banner.active) else it }
                Toast.makeText(context, "Could not update: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    LaunchedEffect(Unit) {
        refreshData()
    }

    val allAreaCount = locations.sumOf { it.areas.size }
    val shownBanners = banners.filter { b -> scope.isVisible(b.availableLocations, districtFilter) }

    Box(modifier = Modifier.fillMaxSize()) {
        if (isRefreshing) {
            LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    HelpCard(
                        title = "Banners (wide slider)",
                        body = "• ${banners.size} banners, ${banners.count { it.active }} switched on.\n" +
                                "• Banners slide automatically under the categories in the user app.\n" +
                                "• A banner shows only to users in the locations you select for it.\n" +
                                "• Lower priority number shows first.\n" +
                                "• Image size: $BannerOutputWidth × $BannerOutputHeight px (11:5, wide). " +
                                "Any photo works: you crop it here and the app resizes it for you."
                    )
                }

                if (shownBanners.isEmpty()) {
                    item { EmptyListMessage(if (banners.isEmpty()) "No banners yet. Tap + to add the first one." else "No banners for this district.") }
                } else {
                    items(shownBanners, key = { it.id }) { banner ->
                        OfferBannerAdminRow(
                            banner = banner,
                            locationText = when {
                                banner.availableLocations.isEmpty() -> "No location selected (not showing)"
                                allAreaCount > 0 && banner.availableLocations.toSet().containsAll(locations.flatMap { it.areaNames }) -> "All areas"
                                else -> locationBadge(locations, banner.availableLocations)
                            },
                            onEditClick = {
                                bannerToEdit = banner
                                showEditor = true
                            },
                            onDeleteClick = { bannerToDelete = banner },
                            onActiveChange = { isActive -> setBannerActive(banner, isActive) }
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                bannerToEdit = null
                showEditor = true
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = "Add banner")
        }
    }

    // Add / edit
    if (showEditor) {
        OfferBannerEditorDialog(
            banner = bannerToEdit,
            scope = scope,
            defaultAreas = if (districtFilter == null) scope.myLocations.allAreas() else locations.areasInDistrict(districtFilter),
            onDismiss = { showEditor = false },
            onSaved = {
                showEditor = false
                refreshData()
            }
        )
    }

    // Delete confirmation
    bannerToDelete?.let { banner ->
        AlertDialog(
            onDismissRequest = { bannerToDelete = null },
            title = { Text("Delete banner?") },
            text = { Text("This banner will be removed from the user app.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteBanner(banner)
                    bannerToDelete = null
                }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { bannerToDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun OfferBannerAdminRow(
    banner: OfferBanner,
    locationText: String,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onActiveChange: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            AsyncImage(
                model = banner.imageUrl,
                contentDescription = "Banner image",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(BannerAspectRatio)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = locationText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (banner.availableLocations.isEmpty()) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                    Text(
                        text = "Priority: ${banner.priority}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                    ActiveStatusText(isActive = banner.active)
                }
                Switch(checked = banner.active, onCheckedChange = onActiveChange)
            }
            EditDeleteButtons(onEditClick = onEditClick, onDeleteClick = onDeleteClick)
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════
// SMALL SHARED PIECES
// ═════════════════════════════════════════════════════════════════════════
@Composable
private fun HelpCard(title: String, body: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(body, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EmptyListMessage(message: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Default.LocalOffer,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ActiveStatusText(isActive: Boolean) {
    Text(
        text = if (isActive) "Showing in the app" else "Hidden",
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
        color = if (isActive) Color(0xFF2E7D32) else Color.Gray
    )
}

@Composable
private fun EditDeleteButtons(onEditClick: () -> Unit, onDeleteClick: () -> Unit) {
    Row {
        TextButton(
            onClick = onEditClick,
            contentPadding = PaddingValues(horizontal = 8.dp)
        ) { Text("Edit") }
        TextButton(
            onClick = onDeleteClick,
            contentPadding = PaddingValues(horizontal = 8.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
        ) { Text("Delete") }
    }
}

// Top row of an add / edit screen: close, title, save.
@Composable
private fun EditorTopRow(
    title: String,
    isSaving: Boolean,
    saveEnabled: Boolean,
    onCloseClick: () -> Unit,
    onSaveClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onCloseClick, enabled = !isSaving) {
            Icon(Icons.Default.Close, contentDescription = "Close")
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f)
        )
        Button(onClick = onSaveClick, enabled = saveEnabled) {
            if (isSaving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(Modifier.width(8.dp))
                Text("Saving")
            } else {
                Text("Save")
            }
        }
    }
}

@Composable
private fun PriorityField(value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.all { char -> char.isDigit() }) onValueChange(it) },
        label = { Text("Priority") },
        supportingText = { Text("Lower number shows first") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ActiveSwitchRow(isActive: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Show in the user app", fontWeight = FontWeight.SemiBold)
            Text(
                if (isActive) "Users can see this" else "Hidden from users",
                style = MaterialTheme.typography.bodySmall,
                color = Color.Gray
            )
        }
        Switch(checked = isActive, onCheckedChange = onChange)
    }
}

// ═════════════════════════════════════════════════════════════════════════
// ADD / EDIT AN OFFER CARD  (full-screen dialog)
// ═════════════════════════════════════════════════════════════════════════
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PromoCardEditorDialog(
    card: PromoCard?, // null = new card
    scope: DistrictScope,
    shops: List<ShopOption>,
    locations: List<AdminLocation>,
    onDismiss: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var selectedShop by remember {
        mutableStateOf(
            shops.find { it.id == card?.restaurantId }
                ?: card?.let { ShopOption(it.restaurantId, it.restaurantName, it.restaurantType) }
        )
    }
    var shopMenuExpanded by remember { mutableStateOf(false) }
    var priority by remember { mutableStateOf(card?.priority?.toString() ?: "1") }
    var isActive by remember { mutableStateOf(card?.active ?: true) }
    var isSaving by remember { mutableStateOf(false) }

    // Where the card shows. Old cards (no field) = everywhere.
    // District admins cannot make "everywhere" cards; they edit only their own areas.
    var showEverywhere by remember { mutableStateOf(scope.isSuper && card != null && card.availableLocations.isEmpty()) }
    var selectedAreas by remember { mutableStateOf(scope.editableSelection(card?.availableLocations ?: emptyList())) }
    // A shop's delivery areas that this admin may use
    fun usableAreas(shop: ShopOption?): List<String> =
        shop?.areas.orEmpty().filter { scope.isSuper || it in scope.myAreas }

    // The newly picked photo (empty = keep the current image when editing)
    val pickedImage = remember { PickedImageState() }
    val pickImage = rememberImagePicker(pickedImage)

    fun save() {
        val shop = selectedShop
        if (shop == null || shop.id.isBlank()) {
            Toast.makeText(context, "Please select a restaurant.", Toast.LENGTH_SHORT).show()
            return
        }
        val bitmap = pickedImage.bitmap
        if (card == null && bitmap == null) {
            Toast.makeText(context, "Please choose an image.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!showEverywhere && selectedAreas.isEmpty()) {
            Toast.makeText(context, "Choose areas, or select \"Everywhere\".", Toast.LENGTH_SHORT).show()
            return
        }
        val areasToSave = if (showEverywhere) emptyList()
        else scope.mergeSelection(card?.availableLocations ?: emptyList(), selectedAreas)

        // Read the crop position now, on the main thread
        val cropScale = pickedImage.crop.scale
        val cropOffset = pickedImage.crop.offset
        val cropViewSize = pickedImage.crop.viewSize

        isSaving = true
        coroutineScope.launch {
            try {
                val imageUrl: String = if (bitmap != null) {
                    val newUrl = uploadCroppedImage(
                        source = bitmap,
                        scale = cropScale,
                        offset = cropOffset,
                        viewSize = cropViewSize,
                        outWidth = PromoOutputWidth,
                        outHeight = PromoOutputHeight,
                        folder = PROMO_STORAGE_FOLDER
                    )
                    // Remove the image this one replaces
                    if (card != null && card.imageUrl.isNotBlank()) {
                        ImageUploadHelper.deleteImage(card.imageUrl)
                    }
                    newUrl
                } else {
                    card?.imageUrl ?: ""
                }

                val data = hashMapOf<String, Any>(
                    "imageUrl" to imageUrl,
                    "restaurantId" to shop.id,
                    "restaurantName" to shop.name,
                    "restaurantType" to shop.type,
                    "priority" to (priority.toIntOrNull() ?: 0),
                    "active" to isActive,
                    // Empty list = shows everywhere (the user app treats it like old cards)
                    "availableLocations" to areasToSave
                )

                val collection = Firebase.firestore.collection(PROMO_COLLECTION)
                if (card == null) {
                    data["createdAt"] = Timestamp.now()
                    collection.add(data).await()
                } else {
                    collection.document(card.id).set(data, SetOptions.merge()).await()
                }

                Toast.makeText(context, "Offer card saved", Toast.LENGTH_SHORT).show()
                onSaved()
            } catch (e: Exception) {
                Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                isSaving = false
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                EditorTopRow(
                    title = if (card == null) "New Offer Card" else "Edit Offer Card",
                    isSaving = isSaving,
                    saveEnabled = !isSaving && !pickedImage.isLoading,
                    onCloseClick = onDismiss,
                    onSaveClick = { save() }
                )

                // Image (kept outside the scrolling area so dragging the photo never scrolls the page)
                CropImageSection(
                    state = pickedImage,
                    aspectRatio = PromoAspectRatio,
                    outputWidth = PromoOutputWidth,
                    outputHeight = PromoOutputHeight,
                    sizeLabel = "5:4",
                    currentImageUrl = card?.imageUrl,
                    enabled = !isSaving,
                    onPickClick = pickImage
                )

                // Other fields (scrollable)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Restaurant
                    ExposedDropdownMenuBox(
                        expanded = shopMenuExpanded,
                        onExpandedChange = { shopMenuExpanded = !shopMenuExpanded }
                    ) {
                        OutlinedTextField(
                            value = selectedShop?.let { shopLabel(it) } ?: "",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Restaurant / shop") },
                            placeholder = { Text("Select the restaurant for this offer") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = shopMenuExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = shopMenuExpanded,
                            onDismissRequest = { shopMenuExpanded = false }
                        ) {
                            if (shops.isEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("No restaurants found") },
                                    onClick = { shopMenuExpanded = false }
                                )
                            }
                            shops.forEach { shop ->
                                DropdownMenuItem(
                                    text = { Text(shopLabel(shop)) },
                                    onClick = {
                                        selectedShop = shop
                                        shopMenuExpanded = false
                                        // New card: start with the areas this shop delivers to
                                        if (card == null && usableAreas(shop).isNotEmpty()) {
                                            selectedAreas = usableAreas(shop)
                                            showEverywhere = false
                                        }
                                    }
                                )
                            }
                        }
                    }
                    Text(
                        "When a user taps this card, the app opens this restaurant.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )

                    // Where to show the card
                    Text("Show this card to", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (scope.isSuper) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = showEverywhere, onClick = { showEverywhere = true })
                            Text("Everywhere (all areas)", modifier = Modifier.clickable { showEverywhere = true })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = !showEverywhere, onClick = { showEverywhere = false })
                            Text("Only selected areas", modifier = Modifier.clickable { showEverywhere = false })
                        }
                    }
                    card?.let { scope.sharedNote(it.availableLocations) }?.let { note ->
                        Text(note, style = MaterialTheme.typography.bodySmall, color = Color(0xFFB26A00))
                    }
                    if (!showEverywhere) {
                        LocationPickerField(
                            label = "Areas",
                            locations = scope.myLocations,
                            selected = selectedAreas,
                            onSelectionChanged = { selectedAreas = it },
                            isError = selectedAreas.isEmpty()
                        )
                        val shopAreas = usableAreas(selectedShop)
                        if (shopAreas.isNotEmpty()) {
                            TextButton(onClick = { selectedAreas = shopAreas }) {
                                Text("Use the shop's ${shopAreas.size} delivery areas")
                            }
                            val notServed = selectedAreas.filter { it !in shopAreas }
                            if (notServed.isNotEmpty()) {
                                Text(
                                    "Note: this shop does not deliver to ${notServed.size} of the selected area(s): " +
                                            notServed.take(5).joinToString() + if (notServed.size > 5) "…" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                    Text(
                        "Guests (not logged in) see every card. Logged-in users see the card only if their area is selected.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )

                    PriorityField(value = priority, onValueChange = { priority = it })
                    ActiveSwitchRow(isActive = isActive, onChange = { isActive = it })
                }
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════
// ADD / EDIT A BANNER  (full-screen dialog)
// ═════════════════════════════════════════════════════════════════════════
@Composable
private fun OfferBannerEditorDialog(
    banner: OfferBanner?, // null = new banner
    scope: DistrictScope,
    defaultAreas: List<String>,
    onDismiss: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // A new banner starts with the areas of the district you are viewing (or all areas).
    var selectedLocations by remember {
        mutableStateOf(banner?.let { scope.editableSelection(it.availableLocations) } ?: defaultAreas)
    }
    var priority by remember { mutableStateOf(banner?.priority?.toString() ?: "1") }
    var isActive by remember { mutableStateOf(banner?.active ?: true) }
    var isSaving by remember { mutableStateOf(false) }


    val pickedImage = remember { PickedImageState() }
    val pickImage = rememberImagePicker(pickedImage)

    fun save() {
        val bitmap = pickedImage.bitmap
        val hasCurrentImage = banner != null && banner.imageUrl.isNotBlank()
        if (bitmap == null && !hasCurrentImage) {
            Toast.makeText(context, "Please choose an image.", Toast.LENGTH_SHORT).show()
            return
        }
        if (selectedLocations.isEmpty()) {
            Toast.makeText(context, "Please select at least one location.", Toast.LENGTH_SHORT).show()
            return
        }

        // Read the crop position now, on the main thread
        val cropScale = pickedImage.crop.scale
        val cropOffset = pickedImage.crop.offset
        val cropViewSize = pickedImage.crop.viewSize
        // Keeps other districts' areas when a district admin saves
        val locationsToSave = scope.mergeSelection(banner?.availableLocations ?: emptyList(), selectedLocations)

        isSaving = true
        coroutineScope.launch {
            try {
                val imageUrl: String = if (bitmap != null) {
                    val newUrl = uploadCroppedImage(
                        source = bitmap,
                        scale = cropScale,
                        offset = cropOffset,
                        viewSize = cropViewSize,
                        outWidth = BannerOutputWidth,
                        outHeight = BannerOutputHeight,
                        folder = BANNER_STORAGE_FOLDER
                    )
                    // Remove the image this one replaces
                    if (banner != null && banner.imageUrl.isNotBlank()) {
                        ImageUploadHelper.deleteImage(banner.imageUrl)
                    }
                    newUrl
                } else {
                    banner?.imageUrl ?: ""
                }

                val data = hashMapOf<String, Any>(
                    "imageUrl" to imageUrl,
                    "availableLocations" to locationsToSave,
                    "priority" to (priority.toIntOrNull() ?: 0),
                    "active" to isActive
                )

                val collection = Firebase.firestore.collection(BANNER_COLLECTION)
                if (banner == null) {
                    data["createdAt"] = Timestamp.now()
                    collection.add(data).await()
                } else {
                    // merge = any other field already on the document is kept
                    collection.document(banner.id).set(data, SetOptions.merge()).await()
                }

                Toast.makeText(context, "Banner saved", Toast.LENGTH_SHORT).show()
                onSaved()
            } catch (e: Exception) {
                Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                isSaving = false
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                EditorTopRow(
                    title = if (banner == null) "New Banner" else "Edit Banner",
                    isSaving = isSaving,
                    saveEnabled = !isSaving && !pickedImage.isLoading,
                    onCloseClick = onDismiss,
                    onSaveClick = { save() }
                )

                CropImageSection(
                    state = pickedImage,
                    aspectRatio = BannerAspectRatio,
                    outputWidth = BannerOutputWidth,
                    outputHeight = BannerOutputHeight,
                    sizeLabel = "11:5, wide",
                    currentImageUrl = banner?.imageUrl,
                    enabled = !isSaving,
                    onPickClick = pickImage
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Locations
                    banner?.let { scope.sharedNote(it.availableLocations) }?.let { note ->
                        Text(note, style = MaterialTheme.typography.bodySmall, color = Color(0xFFB26A00))
                    }
                    LocationPickerField(
                        label = "Show in these areas",
                        locations = scope.myLocations,
                        selected = selectedLocations,
                        onSelectionChanged = { selectedLocations = it },
                        isError = selectedLocations.isEmpty()
                    )
                    Text(
                        text = if (selectedLocations.isEmpty()) {
                            "No area selected. The banner will not show to anyone."
                        } else {
                            "Showing in ${selectedLocations.size} area(s). Guests (not logged in) see every banner."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (selectedLocations.isEmpty()) MaterialTheme.colorScheme.error else Color.Gray
                    )

                    PriorityField(value = priority, onValueChange = { priority = it })
                    ActiveSwitchRow(isActive = isActive, onChange = { isActive = it })
                }
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════
// IMAGE PICKING + CROPPING  (shared by offer cards and banners)
// ═════════════════════════════════════════════════════════════════════════

// Where the photo sits inside the crop frame.
private class CropState {
    var scale by mutableStateOf(1f)              // 1f = photo just covers the frame
    var offset by mutableStateOf(Offset.Zero)    // how far the photo is dragged from the centre, in px
    var viewSize by mutableStateOf(IntSize.Zero) // size of the frame on screen, in px

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }
}

// The photo the admin just picked, plus its crop position.
private class PickedImageState {
    var bitmap by mutableStateOf<Bitmap?>(null)
    var isLoading by mutableStateOf(false)
    val crop = CropState()
}

// Returns a function that opens the phone's image picker and loads the result into [state].
@Composable
private fun rememberImagePicker(state: PickedImageState): () -> Unit {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            state.isLoading = true
            coroutineScope.launch {
                val loaded = withContext(Dispatchers.IO) { loadBitmapForCrop(context, uri) }
                state.isLoading = false
                if (loaded == null) {
                    Toast.makeText(context, "Could not open this image. Please try another one.", Toast.LENGTH_LONG).show()
                } else {
                    state.crop.reset()
                    state.bitmap = loaded
                }
            }
        }
    }

    return { launcher.launch("image/*") }
}

// The image area of an add / edit screen: cropper, current image or an empty placeholder,
// then a hint and the "Choose image" button.
@Composable
private fun CropImageSection(
    state: PickedImageState,
    aspectRatio: Float,
    outputWidth: Int,
    outputHeight: Int,
    sizeLabel: String,
    currentImageUrl: String?,
    enabled: Boolean,
    onPickClick: () -> Unit
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        val pickedBitmap = state.bitmap
        val hasCurrentImage = !currentImageUrl.isNullOrBlank()

        when {
            state.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }

            pickedBitmap != null -> {
                ImageCropper(source = pickedBitmap, cropState = state.crop, aspectRatio = aspectRatio)
            }

            hasCurrentImage -> {
                AsyncImage(
                    model = currentImageUrl,
                    contentDescription = "Current image",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
            }

            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(enabled = enabled, onClick = onPickClick),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.AddPhotoAlternate,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("Tap to choose an image")
                        Text(
                            "Best size: $outputWidth × $outputHeight px ($sizeLabel)",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.Gray
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        if (pickedBitmap != null) {
            Text(
                "Drag to move, pinch to zoom. The area inside the frame is what users will see.",
                style = MaterialTheme.typography.bodySmall,
                color = Color.Gray
            )
            if (pickedBitmap.width < outputWidth || pickedBitmap.height < outputHeight) {
                Text(
                    "This photo is smaller than $outputWidth × $outputHeight px, so it may look a little blurry.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        OutlinedButton(
            onClick = onPickClick,
            enabled = enabled && !state.isLoading
        ) {
            Icon(
                Icons.Default.AddPhotoAlternate,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(if (pickedBitmap != null || hasCurrentImage) "Choose another image" else "Choose image")
        }
    }
}

// Fixed-shape frame. Drag to move the photo, pinch to zoom.
@Composable
private fun ImageCropper(
    source: Bitmap,
    cropState: CropState,
    aspectRatio: Float,
    modifier: Modifier = Modifier
) {
    val image = remember(source) { source.asImageBitmap() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
            .onSizeChanged { cropState.viewSize = it }
            .pointerInput(source) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (cropState.scale * zoom).coerceIn(1f, 5f)
                    cropState.scale = newScale
                    cropState.offset = clampCropOffset(
                        offset = cropState.offset + pan,
                        scale = newScale,
                        imageWidth = source.width,
                        imageHeight = source.height,
                        viewSize = cropState.viewSize
                    )
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // "base" scale makes the photo just cover the frame; the user's zoom multiplies it
            val baseScale = max(size.width / source.width, size.height / source.height)
            val totalScale = baseScale * cropState.scale
            val drawnWidth = source.width * totalScale
            val drawnHeight = source.height * totalScale
            val left = (size.width - drawnWidth) / 2f + cropState.offset.x
            val top = (size.height - drawnHeight) / 2f + cropState.offset.y

            drawImage(
                image = image,
                dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(drawnWidth.roundToInt(), drawnHeight.roundToInt())
            )

            // Light guide lines (rule of thirds)
            val lineColor = Color.White.copy(alpha = 0.35f)
            val lineWidth = 1.dp.toPx()
            for (i in 1..2) {
                val x = size.width * i / 3f
                val y = size.height * i / 3f
                drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = lineWidth)
                drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = lineWidth)
            }
        }
    }
}

// Stops the photo being dragged so far that empty space shows inside the frame.
private fun clampCropOffset(
    offset: Offset,
    scale: Float,
    imageWidth: Int,
    imageHeight: Int,
    viewSize: IntSize
): Offset {
    if (viewSize.width == 0 || viewSize.height == 0) return Offset.Zero
    val baseScale = max(
        viewSize.width / imageWidth.toFloat(),
        viewSize.height / imageHeight.toFloat()
    )
    val totalScale = baseScale * scale
    val maxX = ((imageWidth * totalScale - viewSize.width) / 2f).coerceAtLeast(0f)
    val maxY = ((imageHeight * totalScale - viewSize.height) / 2f).coerceAtLeast(0f)
    return Offset(
        x = offset.x.coerceIn(-maxX, maxX),
        y = offset.y.coerceIn(-maxY, maxY)
    )
}

// Cuts the area that is visible inside the frame out of the photo
// and resizes it to exactly outWidth x outHeight px.
private fun cropToSize(
    source: Bitmap,
    scale: Float,
    offset: Offset,
    viewSize: IntSize,
    outWidth: Int,
    outHeight: Int
): Bitmap {
    // If the frame was never measured, fall back to a plain centre crop.
    val hasView = viewSize.width > 0 && viewSize.height > 0
    val viewWidth = if (hasView) viewSize.width.toFloat() else outWidth.toFloat()
    val viewHeight = if (hasView) viewSize.height.toFloat() else outHeight.toFloat()
    val userScale = if (hasView) scale else 1f
    val userOffset = if (hasView) offset else Offset.Zero

    val baseScale = max(viewWidth / source.width, viewHeight / source.height)
    val totalScale = baseScale * userScale
    val left = (viewWidth - source.width * totalScale) / 2f + userOffset.x
    val top = (viewHeight - source.height * totalScale) / 2f + userOffset.y

    // Convert the frame back into photo pixels
    val srcX = (-left / totalScale).roundToInt().coerceIn(0, source.width - 1)
    val srcY = (-top / totalScale).roundToInt().coerceIn(0, source.height - 1)
    val srcWidth = (viewWidth / totalScale).roundToInt().coerceIn(1, source.width - srcX)
    val srcHeight = (viewHeight / totalScale).roundToInt().coerceIn(1, source.height - srcY)

    val cropped = Bitmap.createBitmap(source, srcX, srcY, srcWidth, srcHeight)
    return Bitmap.createScaledBitmap(cropped, outWidth, outHeight, true)
}

// Crops, compresses and uploads the photo. Returns its download URL.
private suspend fun uploadCroppedImage(
    source: Bitmap,
    scale: Float,
    offset: Offset,
    viewSize: IntSize,
    outWidth: Int,
    outHeight: Int,
    folder: String
): String {
    val imageBytes = withContext(Dispatchers.Default) {
        val cropped = cropToSize(source, scale, offset, viewSize, outWidth, outHeight)
        val stream = ByteArrayOutputStream()
        cropped.compress(Bitmap.CompressFormat.JPEG, 88, stream)
        stream.toByteArray()
    }
    val storageRef = Firebase.storage.reference.child("$folder/${UUID.randomUUID()}.jpg")
    storageRef.putBytes(imageBytes).await()
    return storageRef.downloadUrl.await().toString()
}

// Opens the picked photo at a safe size (longest side about 2000 px)
// and turns it the right way up.
private fun loadBitmapForCrop(context: Context, uri: Uri, maxSide: Int = 2048): Bitmap? {
    return try {
        // 1) Read only the size
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // 2) Decode a smaller version of very large photos to save memory
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxSide || bounds.outHeight / sampleSize > maxSide) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        } ?: return null

        // 3) Camera photos are often stored sideways: rotate them upright
        val degrees = context.contentResolver.openInputStream(uri)?.use { stream ->
            when (
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            ) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

        if (degrees == 0f) {
            decoded
        } else {
            val matrix = Matrix().apply { postRotate(degrees) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        }
    } catch (e: Throwable) {
        null
    }
}
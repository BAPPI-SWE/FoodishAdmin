package com.yumzy.admin.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.ktx.auth
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import com.yumzy.admin.data.AdminAccess
import com.yumzy.admin.data.AdminSession
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.yumzy.admin.screens.*
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

sealed class Screen(val route: String) {
    object Orders : Screen("orders")
    object MiniRestaurants : Screen("mini_restaurants")
    object Store : Screen("store")
    object Analytics : Screen("analytics")
    object Offers : Screen("offers") // NEW: offer cards for the user app's home screen
    object Locations : Screen("locations") // Districts, main locations and areas (opened from the Store tab)
    object Admins : Screen("admins") // Super admins only: who can use the admin app, and which district

    // UPDATED: Added startTimeMillis and endTimeMillis parameters
    object RiderDetails : Screen("rider_details/{riderId}/{riderName}/{dateMillis}/{startTimeMillis}/{endTimeMillis}") {
        fun createRoute(
            riderId: String,
            riderName: String,
            dateMillis: Long,
            startTimeMillis: Long? = null,
            endTimeMillis: Long? = null
        ): String {
            // Use -1 to indicate no time filter
            val startMillis = startTimeMillis ?: -1L
            val endMillis = endTimeMillis ?: -1L
            return "rider_details/$riderId/$riderName/$dateMillis/$startMillis/$endMillis"
        }
    }

    // --- RESTAURANT ANALYTICS SCREEN ---
    object RestaurantAnalytics : Screen("restaurant_analytics/{miniResId}/{miniResName}") {
        fun createRoute(miniResId: String, miniResName: String): String {
            val encodedName = URLEncoder.encode(miniResName, StandardCharsets.UTF_8.toString())
            return "restaurant_analytics/$miniResId/$encodedName"
        }
    }

    // --- SUB-CATEGORY AND ITEMS SCREENS ---
    object MiniResSubCategories : Screen("mini_res_sub_categories/{miniResId}/{miniResName}/{parentCatId}") {
        fun createRoute(miniResId: String, miniResName: String, parentCatId: String): String {
            val encodedName = URLEncoder.encode(miniResName, StandardCharsets.UTF_8.toString())
            return "mini_res_sub_categories/$miniResId/$encodedName/$parentCatId"
        }
    }

    object MiniResItems : Screen("mini_res_items/{miniResId}/{subCategoryName}") {
        fun createRoute(miniResId: String, subCategoryName: String): String {
            val encodedSubCatName = URLEncoder.encode(subCategoryName, StandardCharsets.UTF_8.toString())
            return "mini_res_items/$miniResId/$encodedSubCatName"
        }
    }
}

data class BottomNavItem(val screen: Screen, val label: String, val icon: ImageVector)

/**
 * Checks who is signed in before showing the app.
 * - Normally the role was already loaded at login (MainActivity).
 * - If Android restarted the app in the background, it is loaded again here.
 * - It also listens to this admin's document, so if a super admin changes
 *   the role or removes the admin, the app follows right away.
 */
@Composable
fun AppNavigation() {
    val lookupEmail = remember {
        AdminAccess.session?.email?.takeIf { it.isNotBlank() } ?: Firebase.auth.currentUser?.email
    }
    var gate by remember { mutableStateOf(if (AdminAccess.session != null) "ready" else "loading") }

    DisposableEffect(lookupEmail) {
        if (lookupEmail == null) {
            gate = "denied"
            return@DisposableEffect onDispose { }
        }
        val registration = Firebase.firestore.collection("admins")
            .whereEqualTo("email", lookupEmail)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    if (AdminAccess.session == null) gate = "error"
                    return@addSnapshotListener
                }
                val doc = snapshot?.documents?.firstOrNull()
                if (doc == null) {
                    AdminAccess.session = null
                    gate = "denied"
                } else {
                    AdminAccess.session = AdminSession.fromDoc(doc)
                    gate = "ready"
                }
            }
        onDispose { registration.remove() }
    }

    val session = AdminAccess.session
    when {
        gate == "loading" -> GateMessage(null)
        gate == "denied" || session == null && gate != "error" ->
            GateMessage("Access denied. This account is not an admin any more.")
        gate == "error" -> GateMessage("Could not check your admin access. Check the internet and reopen the app.")
        session != null && !session.isSuper && session.districts.isEmpty() ->
            GateMessage("Your admin account has no district yet.\nAsk a super admin to set your district in Admins.")
        else -> MainAdminScaffold()
    }
}

@Composable
private fun GateMessage(text: String?) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        if (text == null) CircularProgressIndicator()
        else Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun MainAdminScaffold() {
    val navController = rememberNavController()
    val items = listOf(
        BottomNavItem(Screen.Orders, "Orders", Icons.Default.List),
        BottomNavItem(Screen.MiniRestaurants, "Restaurants", Icons.Default.Restaurant),
        BottomNavItem(Screen.Store, "Store", Icons.Default.ShoppingCart),
        BottomNavItem(Screen.Offers, "Offers", Icons.Default.LocalOffer),
        BottomNavItem(Screen.Analytics, "Analytics", Icons.Default.Analytics)
    )

    Scaffold(
        bottomBar = {
            NavigationBar {
                val navBackStackEntry by navController.currentBackStackEntryAsState()
                val currentDestination = navBackStackEntry?.destination
                items.forEach { item ->
                    NavigationBarItem(
                        icon = { Icon(item.icon, contentDescription = item.label) },
                        label = { Text(item.label) },
                        selected = currentDestination?.hierarchy?.any { it.route == item.screen.route } == true,
                        onClick = {
                            navController.navigate(item.screen.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(navController = navController, startDestination = Screen.Orders.route, modifier = Modifier.padding(innerPadding)) {
            composable(Screen.Orders.route) { LiveOrdersScreen() }
            composable(Screen.MiniRestaurants.route) { CategoryManagementScreen(navController = navController) }
            composable(Screen.Store.route) { StoreManagementScreen(navController = navController) }
            composable(Screen.Analytics.route) { AnalyticsScreen(navController = navController) }
            composable(Screen.Offers.route) { PromoCardsScreen() }
            composable(Screen.Locations.route) { LocationsScreen(navController = navController) }
            composable(Screen.Admins.route) { AdminsScreen(navController = navController) }

            // UPDATED: Added startTimeMillis and endTimeMillis arguments
            composable(
                route = Screen.RiderDetails.route,
                arguments = listOf(
                    navArgument("riderId") { type = NavType.StringType },
                    navArgument("riderName") { type = NavType.StringType },
                    navArgument("dateMillis") { type = NavType.LongType },
                    navArgument("startTimeMillis") { type = NavType.LongType; defaultValue = -1L },
                    navArgument("endTimeMillis") { type = NavType.LongType; defaultValue = -1L }
                )
            ) { backStackEntry ->
                val riderId = backStackEntry.arguments?.getString("riderId") ?: ""
                val riderName = backStackEntry.arguments?.getString("riderName") ?: ""
                val dateMillis = backStackEntry.arguments?.getLong("dateMillis") ?: 0L
                val startTimeMillis = backStackEntry.arguments?.getLong("startTimeMillis") ?: -1L
                val endTimeMillis = backStackEntry.arguments?.getLong("endTimeMillis") ?: -1L

                RiderDetailsScreen(
                    riderId = riderId,
                    riderName = riderName,
                    dateMillis = dateMillis,
                    startTimeMillis = startTimeMillis,
                    endTimeMillis = endTimeMillis,
                    navController = navController
                )
            }

            // --- RESTAURANT ANALYTICS SCREEN ---
            composable(
                route = Screen.RestaurantAnalytics.route,
                arguments = listOf(
                    navArgument("miniResId") { type = NavType.StringType },
                    navArgument("miniResName") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                val miniResId = backStackEntry.arguments?.getString("miniResId") ?: ""
                val encodedName = backStackEntry.arguments?.getString("miniResName") ?: ""
                val miniResName = URLDecoder.decode(encodedName, StandardCharsets.UTF_8.toString())
                RestaurantAnalyticsScreen(
                    miniResId = miniResId,
                    miniResName = miniResName,
                    navController = navController
                )
            }

            // --- SUB-CATEGORY SCREEN ---
            composable(
                route = Screen.MiniResSubCategories.route,
                arguments = listOf(
                    navArgument("miniResId") { type = NavType.StringType },
                    navArgument("miniResName") { type = NavType.StringType },
                    navArgument("parentCatId") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                val miniResId = backStackEntry.arguments?.getString("miniResId") ?: ""
                val encodedName = backStackEntry.arguments?.getString("miniResName") ?: ""
                val miniResName = URLDecoder.decode(encodedName, StandardCharsets.UTF_8.toString())
                val parentCatId = backStackEntry.arguments?.getString("parentCatId") ?: ""
                MiniRestaurantSubCategoryScreen(
                    miniResId = miniResId,
                    miniResName = miniResName,
                    parentCategoryId = parentCatId,
                    navController = navController
                )
            }

            // --- ITEMS SCREEN ---
            composable(
                route = Screen.MiniResItems.route,
                arguments = listOf(
                    navArgument("miniResId") { type = NavType.StringType },
                    navArgument("subCategoryName") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                val miniResId = backStackEntry.arguments?.getString("miniResId") ?: ""
                val encodedSubCatName = backStackEntry.arguments?.getString("subCategoryName") ?: ""
                val subCategoryName = URLDecoder.decode(encodedSubCatName, StandardCharsets.UTF_8.toString())
                MiniRestaurantItemListScreen(
                    miniResId = miniResId,
                    subCategoryName = subCategoryName,
                    navController = navController
                )
            }
        }
    }
}
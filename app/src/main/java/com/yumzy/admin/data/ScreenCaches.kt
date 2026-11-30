package com.yumzy.admin.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel

/*
 * Why these exist:
 * When you open a shop and press Back, or switch bottom tabs, Compose throws away
 * everything stored with `remember`, so the screen loaded again from zero with a
 * full-page spinner. A ViewModel lives as long as the screen is in the back stack,
 * so the last data is shown immediately and only a quiet background refresh runs.
 */

/** Data for the Store tab (StoreManagementScreen). */
class StoreScreenCache : ViewModel() {
    var loadedOnce by mutableStateOf(false)
    var groupedCategories by mutableStateOf<List<GroupedCategory>>(emptyList())
    var miniRestaurants by mutableStateOf<List<MiniRestaurant>>(emptyList())
    var mainCategories by mutableStateOf<List<MainCategory>>(emptyList())
    var locations by mutableStateOf<List<AdminLocation>>(emptyList())
}

/** Data for the Restaurants tab (CategoryManagementScreen). */
class RestaurantsScreenCache : ViewModel() {
    var loadedOnce by mutableStateOf(false)
    var miniRestaurants by mutableStateOf<List<MiniRestaurant>>(emptyList())
    var locations by mutableStateOf<List<AdminLocation>>(emptyList())
}

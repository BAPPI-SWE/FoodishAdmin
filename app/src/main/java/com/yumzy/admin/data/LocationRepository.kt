package com.yumzy.admin.data

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import kotlinx.coroutines.tasks.await

/**
 * One area (sub-location) inside a main location, with its charges.
 * The charges live in 4 arrays on the location document, in the SAME order as "subLocations":
 *   deliveryChargeYumzy / serviceChargeYumzy -> instant orders
 *   deliveryCharge      / serviceCharge      -> pre-orders
 * A null charge means "not set" (the user app then uses its default: 20 delivery, 5 service).
 */
data class AdminArea(
    val name: String,
    val deliveryInstant: Double? = null,
    val serviceInstant: Double? = null,
    val deliveryPreOrder: Double? = null,
    val servicePreOrder: Double? = null
)

/** One document of the "locations" collection. */
data class AdminLocation(
    val id: String = "",
    val district: String = "",
    val name: String = "",
    val areas: List<AdminArea> = emptyList(),
    val rainyCharge: Double = 0.0
) {
    val areaNames: List<String> get() = areas.map { it.name }

    /** District label used for grouping. Documents without a district are shown as "No district". */
    val districtLabel: String get() = district.ifBlank { LocationRepository.NO_DISTRICT }
}

object LocationRepository {

    const val NO_DISTRICT = "No district"
    private const val COLLECTION = "locations"

    // Collections that store area names in "availableLocations"
    val AREA_LIST_COLLECTIONS = listOf("mini_restaurants", "store_sub_categories", "offers", "promo_cards")

    private val db: FirebaseFirestore get() = Firebase.firestore

    suspend fun loadAll(): List<AdminLocation> {
        val snap = db.collection(COLLECTION).get().await()
        return snap.documents.mapNotNull { parse(it) }
            .sortedWith(compareBy<AdminLocation>({ it.district.isBlank() }, { it.districtLabel.lowercase() }, { it.name.lowercase() }))
    }

    private fun numberList(doc: DocumentSnapshot, field: String): List<Double?> =
        (doc.get(field) as? List<*>)?.map { (it as? Number)?.toDouble() } ?: emptyList()

    private fun parse(doc: DocumentSnapshot): AdminLocation? {
        val name = doc.getString("name")?.trim().orEmpty()
        val subs = (doc.get("subLocations") as? List<*>)?.map { it?.toString()?.trim().orEmpty() } ?: emptyList()
        val dInstant = numberList(doc, "deliveryChargeYumzy")
        val sInstant = numberList(doc, "serviceChargeYumzy")
        val dPre = numberList(doc, "deliveryCharge")
        val sPre = numberList(doc, "serviceCharge")
        val areas = subs.mapIndexedNotNull { i, sub ->
            if (sub.isBlank()) null else AdminArea(
                name = sub,
                deliveryInstant = dInstant.getOrNull(i),
                serviceInstant = sInstant.getOrNull(i),
                deliveryPreOrder = dPre.getOrNull(i),
                servicePreOrder = sPre.getOrNull(i)
            )
        }
        if (name.isBlank() && areas.isEmpty()) return null
        return AdminLocation(
            id = doc.id,
            district = doc.getString("district")?.trim().orEmpty(),
            name = name,
            areas = areas,
            rainyCharge = (doc.get("rainyCharge") as? Number)?.toDouble() ?: 0.0
        )
    }

    /** Whole numbers are saved as Long (like values typed in the Firebase console). */
    private fun asFirestoreNumber(value: Double): Number =
        if (value % 1.0 == 0.0) value.toLong() else value

    /**
     * Saves one location. Only the fields this screen manages are written (merge),
     * so any other field you added in Firebase stays untouched.
     * Missing charges are written as the user-app defaults so the arrays always line up.
     */
    suspend fun save(location: AdminLocation): String {
        val data = hashMapOf<String, Any>(
            "district" to location.district.trim(),
            "name" to location.name.trim(),
            "subLocations" to location.areas.map { it.name.trim() },
            "deliveryChargeYumzy" to location.areas.map { asFirestoreNumber(it.deliveryInstant ?: 20.0) },
            "serviceChargeYumzy" to location.areas.map { asFirestoreNumber(it.serviceInstant ?: 5.0) },
            "deliveryCharge" to location.areas.map { asFirestoreNumber(it.deliveryPreOrder ?: 20.0) },
            "serviceCharge" to location.areas.map { asFirestoreNumber(it.servicePreOrder ?: 5.0) },
            "rainyCharge" to asFirestoreNumber(location.rainyCharge)
        )
        return if (location.id.isBlank()) {
            db.collection(COLLECTION).add(data).await().id
        } else {
            db.collection(COLLECTION).document(location.id).set(data, SetOptions.merge()).await()
            location.id
        }
    }

    suspend fun delete(locationId: String) {
        db.collection(COLLECTION).document(locationId).delete().await()
    }

    /** Commit updates in chunks (Firestore allows max 500 writes per batch). */
    private suspend fun commitInChunks(updates: List<Pair<com.google.firebase.firestore.DocumentReference, Map<String, Any>>>) {
        updates.chunked(400).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { (ref, fields) -> batch.update(ref, fields) }
            batch.commit().await()
        }
    }

    /**
     * Renamed areas: replace the old name with the new one in every
     * shop / category / banner / offer card that lists it.
     * Returns how many documents were changed.
     */
    suspend fun renameAreaEverywhere(renames: Map<String, String>): Int {
        if (renames.isEmpty()) return 0
        var changed = 0
        for (collection in AREA_LIST_COLLECTIONS) {
            val docs = db.collection(collection).get().await().documents
            val updates = docs.mapNotNull { doc ->
                val list = (doc.get("availableLocations") as? List<*>)?.map { it.toString() } ?: return@mapNotNull null
                if (list.none { it in renames }) return@mapNotNull null
                val newList = list.map { renames[it] ?: it }.distinct()
                doc.reference to mapOf<String, Any>("availableLocations" to newList)
            }
            commitInChunks(updates)
            changed += updates.size
        }
        return changed
    }

    /** Customers whose saved area / main location was renamed get the new name. */
    suspend fun renameForUsers(areaRenames: Map<String, String>, mainRename: Pair<String, String>?): Int {
        val updates = mutableMapOf<String, Pair<com.google.firebase.firestore.DocumentReference, MutableMap<String, Any>>>()
        for ((old, new) in areaRenames) {
            val docs = db.collection("users").whereEqualTo("subLocation", old).get().await().documents
            docs.forEach { d ->
                updates.getOrPut(d.id) { d.reference to mutableMapOf() }.second["subLocation"] = new
            }
        }
        if (mainRename != null) {
            val (old, new) = mainRename
            val docs = db.collection("users").whereEqualTo("baseLocation", old).get().await().documents
            docs.forEach { d ->
                updates.getOrPut(d.id) { d.reference to mutableMapOf() }.second["baseLocation"] = new
            }
        }
        commitInChunks(updates.values.map { it.first to it.second })
        return updates.size
    }

    /** Customers in the given main location get the new district written on their profile. */
    suspend fun setDistrictForUsers(mainLocationName: String, district: String): Int {
        val docs = db.collection("users").whereEqualTo("baseLocation", mainLocationName).get().await().documents
        val updates = docs.filter { it.getString("district").orEmpty() != district }
            .map { it.reference to mapOf<String, Any>("district" to district) }
        commitInChunks(updates)
        return updates.size
    }

    /** Removes deleted areas from every shop / category / banner / offer card. */
    suspend fun removeAreasEverywhere(areas: Collection<String>): Int {
        if (areas.isEmpty()) return 0
        var changed = 0
        for (collection in AREA_LIST_COLLECTIONS) {
            val docs = db.collection(collection).get().await().documents
            val refs = docs.filter { doc ->
                val list = (doc.get("availableLocations") as? List<*>)?.map { it.toString() } ?: emptyList()
                list.any { it in areas }
            }.map { it.reference }
            val updates = refs.map { ref ->
                ref to mapOf<String, Any>("availableLocations" to FieldValue.arrayRemove(*areas.toTypedArray()))
            }
            commitInChunks(updates)
            changed += updates.size
        }
        return changed
    }

    /** How many customers have this area / main location saved (for warnings). */
    suspend fun countUsersWithArea(area: String): Int =
        db.collection("users").whereEqualTo("subLocation", area).get().await().size()
}

/** Helpers used by the screens. */
fun List<AdminLocation>.districts(): List<String> =
    map { it.districtLabel }.distinct().sortedWith(compareBy<String>({ it == LocationRepository.NO_DISTRICT }, { it.lowercase() }))

fun List<AdminLocation>.areasInDistrict(district: String): List<String> =
    filter { it.districtLabel == district }.flatMap { it.areaNames }.distinct()

fun List<AdminLocation>.allAreas(): List<String> = flatMap { it.areaNames }.distinct()

/** area name -> district label */
fun List<AdminLocation>.areaToDistrict(): Map<String, String> =
    flatMap { loc -> loc.areaNames.map { it to loc.districtLabel } }.toMap()

/** Districts that a shop / category / banner covers, based on its area list. */
fun List<AdminLocation>.districtsOf(areas: List<String>): List<String> {
    val map = areaToDistrict()
    return areas.mapNotNull { map[it] }.distinct()
}

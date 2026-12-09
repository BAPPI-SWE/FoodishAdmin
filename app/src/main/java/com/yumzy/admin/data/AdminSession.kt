package com.yumzy.admin.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import kotlinx.coroutines.tasks.await

/*
 * WHO IS USING THE ADMIN APP
 *
 * Each document in the "admins" collection:
 *   email     : "someone@gmail.com"   (the Google account used to sign in)
 *   name      : "Faridpur manager"     (optional, only for display)
 *   role      : "super" or "district"
 *   districts : ["Faridpur"]           (only used when role = "district")
 *
 * - role "super"    -> sees and manages everything (like before).
 * - role "district" -> sees and manages only the listed district(s).
 * - No role field   -> treated as "super", so the admins you already have keep full access.
 *
 * This is checked inside the app only (Firestore rules still just check "is an admin").
 */

enum class AdminRole(val firestoreValue: String) {
    SUPER("super"),
    DISTRICT("district");

    companion object {
        fun from(value: String?): AdminRole =
            if (value?.trim()?.lowercase() == DISTRICT.firestoreValue) DISTRICT else SUPER
    }
}

data class AdminSession(
    val docId: String,
    val email: String,
    val name: String,
    val role: AdminRole,
    val districts: List<String>
) {
    val isSuper: Boolean get() = role == AdminRole.SUPER

    /** "Super admin" / "Faridpur admin" / "Dhaka + Faridpur admin" */
    val label: String
        get() = when {
            isSuper -> "Super admin"
            districts.isEmpty() -> "Admin (no district)"
            else -> districts.joinToString(" + ") + " admin"
        }

    companion object {
        /** Used only if something asks before the session is loaded: sees nothing. Never "super". */
        val NONE = AdminSession("", "", "", AdminRole.DISTRICT, emptyList())

        fun fromDoc(doc: DocumentSnapshot): AdminSession {
            val listField = (doc.get("districts") as? List<*>)
                ?.mapNotNull { it?.toString()?.trim() }
                ?.filter { it.isNotBlank() }
                .orEmpty()
            // Also accept a single text field "district", in case it is typed by hand in Firebase
            val single = doc.getString("district")?.trim().orEmpty()
            val districts = (listField + listOfNotNull(single.takeIf { it.isNotBlank() })).distinct()
            return AdminSession(
                docId = doc.id,
                email = doc.getString("email").orEmpty(),
                name = doc.getString("name").orEmpty(),
                role = AdminRole.from(doc.getString("role")),
                districts = districts
            )
        }
    }
}

/** The signed-in admin, available to every screen. */
object AdminAccess {
    var session by mutableStateOf<AdminSession?>(null)

    /** Safe value for screens: before loading it is NONE (sees nothing), never super. */
    val current: AdminSession get() = session ?: AdminSession.NONE

    /** Finds the admin document for this email. Returns null if the email is not an admin. */
    suspend fun load(email: String): AdminSession? {
        val db = Firebase.firestore
        var docs = db.collection("admins").whereEqualTo("email", email).get().await().documents
        if (docs.isEmpty() && email != email.lowercase()) {
            docs = db.collection("admins").whereEqualTo("email", email.lowercase()).get().await().documents
        }
        val doc = docs.firstOrNull() ?: return null
        return AdminSession.fromDoc(doc).also { session = it }
    }
}

/**
 * What the signed-in admin may see, based on the locations list.
 * Every screen uses this, so the rules are the same everywhere.
 */
class DistrictScope(val session: AdminSession, allLocations: List<AdminLocation>) {

    val isSuper: Boolean = session.isSuper

    /** Locations this admin can see and choose from. */
    val myLocations: List<AdminLocation> =
        if (isSuper) allLocations else allLocations.filter { it.districtLabel in session.districts }

    /** Districts this admin can see (for the filter chips). */
    val myDistricts: List<String> =
        if (isSuper) allLocations.districts()
        else session.districts.filter { d -> allLocations.any { it.districtLabel == d } }

    /** Area names this admin manages. */
    val myAreas: Set<String> = myLocations.flatMap { it.areaNames }.toSet()

    private val areaToDistrict: Map<String, String> = allLocations.areaToDistrict()

    /**
     * Should something with this area list be shown?
     * filter = the selected district chip (null = "All").
     */
    fun isVisible(areas: List<String>, filter: String?): Boolean = when {
        filter != null -> (isSuper || filter in session.districts) && areas.any { areaToDistrict[it] == filter }
        isSuper -> true
        else -> areas.any { it in myAreas }
    }

    /** True when a district admin's item is also used outside their district. */
    fun isShared(areas: List<String>): Boolean = !isSuper && areas.any { it !in myAreas }

    /** Other districts that also use this item (for warnings). */
    fun otherDistricts(areas: List<String>): List<String> =
        areas.filter { it !in myAreas }.map { areaToDistrict[it] ?: "other areas" }.distinct()

    /** The part of an area list this admin is allowed to edit. */
    fun editableSelection(original: List<String>): List<String> =
        if (isSuper) original else original.filter { it in myAreas }

    /** The part this admin must NOT lose when saving (other districts' areas). */
    fun lockedAreas(original: List<String>): List<String> =
        if (isSuper) emptyList() else original.filter { it !in myAreas }

    /** Combine the admin's new selection with the areas they cannot see. */
    fun mergeSelection(original: List<String>, selected: List<String>): List<String> =
        if (isSuper) selected else (lockedAreas(original) + selected).distinct()

    /** Can this admin see an order delivered to this area? */
    fun canSeeArea(area: String): Boolean =
        isSuper || areaToDistrict[area]?.let { it in session.districts } == true

    /** Note shown in edit dialogs for shared items, or null. */
    fun sharedNote(areas: List<String>): String? {
        if (!isShared(areas)) return null
        return "Also used in ${otherDistricts(areas).joinToString()}. " +
                "Your area changes only affect your district, but name, photo and open/close changes affect them too."
    }
}

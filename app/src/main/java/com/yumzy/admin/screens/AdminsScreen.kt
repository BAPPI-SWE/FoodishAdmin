package com.yumzy.admin.screens

import android.util.Patterns
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import com.yumzy.admin.data.AdminAccess
import com.yumzy.admin.data.AdminRole
import com.yumzy.admin.data.AdminSession
import com.yumzy.admin.data.LocationRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Super admins only: add / edit / remove admins.
 * Each admin signs in with Google; the email decides who they are,
 * and the role decides what they can see.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminsScreen(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val me = AdminAccess.current

    var admins by remember { mutableStateOf<List<AdminSession>>(emptyList()) }
    var districtOptions by remember { mutableStateOf<List<String>>(emptyList()) }
    var isFirstLoad by remember { mutableStateOf(true) }
    var isBusy by remember { mutableStateOf(false) }
    var editorTarget by remember { mutableStateOf<AdminSession?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<AdminSession?>(null) }

    fun load() {
        scope.launch {
            isBusy = true
            try {
                val docs = Firebase.firestore.collection("admins").get().await().documents
                admins = docs.map { AdminSession.fromDoc(it) }
                    .sortedWith(compareBy<AdminSession>({ !it.isSuper }, { it.email.lowercase() }))
                districtOptions = try {
                    LocationRepository.loadAll().map { it.district }.filter { it.isNotBlank() }.distinct().sorted()
                } catch (e: Exception) {
                    districtOptions
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, "Could not load admins: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                isBusy = false
                isFirstLoad = false
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    // Only super admins may open this screen
    if (!me.isSuper) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("Only a super admin can manage admins.")
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Admins")
                        Text(
                            "${admins.count { it.isSuper }} super · ${admins.count { !it.isSuper }} district",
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
                    IconButton(onClick = { load() }, enabled = !isBusy) {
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
                text = { Text("Add admin") }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (isBusy && !isFirstLoad) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (isFirstLoad) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text(
                            "Admins sign in with their Google account. Super admins see everything. " +
                                    "District admins see and manage only their district's orders, shops, offers and locations.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(admins, key = { it.docId }) { admin ->
                        AdminCard(
                            admin = admin,
                            isMe = admin.docId == me.docId,
                            onEdit = {
                                editorTarget = admin
                                showEditor = true
                            },
                            onDelete = { deleteTarget = admin }
                        )
                    }
                }
            }
        }
    }

    if (showEditor) {
        AdminEditorDialog(
            original = editorTarget,
            isMe = editorTarget?.docId == me.docId,
            districtOptions = districtOptions,
            existingEmails = admins.filter { it.docId != editorTarget?.docId }.map { it.email.lowercase() },
            onDismiss = { showEditor = false },
            onSave = { email, name, role, districts ->
                showEditor = false
                val original = editorTarget
                scope.launch {
                    isBusy = true
                    try {
                        val data = hashMapOf<String, Any>(
                            "email" to email,
                            "name" to name,
                            "role" to role.firestoreValue,
                            "districts" to if (role == AdminRole.SUPER) emptyList() else districts
                        )
                        val col = Firebase.firestore.collection("admins")
                        val id = if (original == null) {
                            col.add(data).await().id
                        } else {
                            // merge = keep any other field already on the admin document
                            col.document(original.docId).set(data, SetOptions.merge()).await()
                            original.docId
                        }
                        val saved = AdminSession(id, email, name, role, if (role == AdminRole.SUPER) emptyList() else districts)
                        admins = (admins.filter { it.docId != id } + saved)
                            .sortedWith(compareBy<AdminSession>({ !it.isSuper }, { it.email.lowercase() }))
                        Toast.makeText(context, "Admin saved", Toast.LENGTH_SHORT).show()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Toast.makeText(context, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
                    } finally {
                        isBusy = false
                    }
                }
            }
        )
    }

    deleteTarget?.let { admin ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Remove admin?") },
            text = { Text("${admin.email} will lose access to the admin app right away.") },
            confirmButton = {
                Button(
                    onClick = {
                        deleteTarget = null
                        val before = admins
                        admins = admins.filter { it.docId != admin.docId }
                        scope.launch {
                            try {
                                Firebase.firestore.collection("admins").document(admin.docId).delete().await()
                                Toast.makeText(context, "Admin removed", Toast.LENGTH_SHORT).show()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                admins = before
                                Toast.makeText(context, "Remove failed: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AdminCard(
    admin: AdminSession,
    isMe: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = if (admin.isSuper) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else CardDefaults.cardColors()
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (admin.isSuper) Icons.Default.AdminPanelSettings else Icons.Default.Place,
                contentDescription = null
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    admin.name.ifBlank { admin.email } + if (isMe) "  (you)" else "",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
                if (admin.name.isNotBlank()) {
                    Text(admin.email, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    admin.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (!admin.isSuper && admin.districts.isEmpty()) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary
                )
            }
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
            // You cannot remove yourself (so the app always keeps at least one super admin)
            if (!isMe) {
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Remove", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdminEditorDialog(
    original: AdminSession?,
    isMe: Boolean,
    districtOptions: List<String>,
    existingEmails: List<String>,
    onDismiss: () -> Unit,
    onSave: (email: String, name: String, role: AdminRole, districts: List<String>) -> Unit
) {
    var email by remember { mutableStateOf(original?.email.orEmpty()) }
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var role by remember { mutableStateOf(original?.role ?: AdminRole.DISTRICT) }
    var districts by remember { mutableStateOf(original?.districts.orEmpty().toSet()) }
    var error by remember { mutableStateOf<String?>(null) }

    // Districts saved on the admin that no longer exist in Locations are still shown, so they can be removed
    val allOptions = (districtOptions + districts).distinct()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (original == null) "Add admin" else "Edit admin") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Google email *") },
                    singleLine = true,
                    enabled = !isMe, // changing your own email would lock you out
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Role", style = MaterialTheme.typography.labelLarge)
                AdminRole.entries.forEach { r ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = role == r,
                                enabled = !isMe, // you cannot downgrade yourself
                                onClick = { role = r }
                            ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = role == r, onClick = { role = r }, enabled = !isMe)
                        Column {
                            Text(if (r == AdminRole.SUPER) "Super admin" else "District admin")
                            Text(
                                if (r == AdminRole.SUPER) "Sees and manages everything, including admins"
                                else "Sees and manages only the districts below",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (isMe) {
                    Text(
                        "You can't change your own role or email.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (role == AdminRole.DISTRICT) {
                    Text("Districts *", style = MaterialTheme.typography.labelLarge)
                    if (allOptions.isEmpty()) {
                        Text(
                            "No districts yet. Set districts in Locations first.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        allOptions.forEach { d ->
                            val selected = d in districts
                            FilterChip(
                                selected = selected,
                                onClick = { districts = if (selected) districts - d else districts + d },
                                label = { Text(d) },
                                leadingIcon = if (selected) {
                                    { Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }
                                } else null
                            )
                        }
                    }
                }

                error?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val cleanEmail = email.trim().lowercase()
                val finalEmail = if (isMe) original?.email.orEmpty() else cleanEmail
                when {
                    !isMe && !Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches() ->
                        error = "Enter a valid email address"
                    !isMe && cleanEmail in existingEmails ->
                        error = "This email is already an admin"
                    role == AdminRole.DISTRICT && districts.isEmpty() ->
                        error = "Choose at least one district"
                    else -> onSave(
                        finalEmail,
                        name.trim(),
                        if (isMe) (original?.role ?: AdminRole.SUPER) else role,
                        allOptions.filter { it in districts }
                    )
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

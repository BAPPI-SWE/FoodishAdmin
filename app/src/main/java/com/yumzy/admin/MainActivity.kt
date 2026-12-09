package com.yumzy.admin

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.google.android.gms.auth.api.identity.Identity
import com.google.firebase.auth.ktx.auth
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import com.yumzy.admin.auth.GoogleAuthUiClient
import com.yumzy.admin.data.AdminAccess
import com.yumzy.admin.navigation.AppNavigation
import com.yumzy.admin.screens.AuthScreen
import com.yumzy.admin.ui.theme.YumzyAdminTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val googleAuthUiClient by lazy {
        GoogleAuthUiClient(
            context = applicationContext,
            oneTapClient = Identity.getSignInClient(applicationContext)
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useMemoryCacheForFirestore()
        setContent {
            YumzyAdminTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val navController = rememberNavController()

                    NavHost(navController = navController, startDestination = "splash") {
                        composable("splash") {
                            SplashScreen(navController)
                        }
                        composable("auth") {
                            val launcher = rememberLauncherForActivityResult(
                                contract = ActivityResultContracts.StartIntentSenderForResult()
                            ) { result ->
                                if (result.resultCode == RESULT_OK) {
                                    lifecycleScope.launch {
                                        val signInResult = googleAuthUiClient.signInWithIntent(
                                            intent = result.data ?: return@launch
                                        )
                                        if(signInResult.data != null) {
                                            checkAdminStatus(navController)
                                        } else {
                                            Toast.makeText(applicationContext, signInResult.errorMessage ?: "Sign-in failed", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
                            }
                            AuthScreen(onSignInClick = {
                                lifecycleScope.launch {
                                    val signInIntentSender = googleAuthUiClient.signIn()
                                    launcher.launch(IntentSenderRequest.Builder(signInIntentSender ?: return@launch).build())
                                }
                            })
                        }
                        composable("not_admin") {
                            AccessDeniedScreen()
                        }
                        composable("main_app") {
                            AppNavigation()
                        }
                    }
                }
            }
        }
    }

    // FIX for "delete orders" timing out (and a slow admin app in general):
    // By default Firestore keeps a copy of every document it has ever downloaded
    // in a database on the phone. The admin app downloads a lot of orders
    // (live list, analytics, deletes), so that copy became huge, and every order
    // query made the phone scan all of it again: the logcat showed "CursorWindow:
    // Window is full" and constant garbage collection for the whole 90 seconds.
    // The admin app is always used online, so it keeps data in memory only.
    // This must run before Firestore is used for anything else.
    private fun useMemoryCacheForFirestore() {
        try {
            Firebase.firestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
                .build()
        } catch (e: IllegalStateException) {
            // Firestore was already started (e.g. the screen was rotated and onCreate ran
            // again). The setting from the first time is still active, so nothing to do.
        }
    }

    @Composable
    private fun SplashScreen(navController: NavController) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        LaunchedEffect(key1 = Unit) {
            if (googleAuthUiClient.getSignedInUser() == null) {
                navController.navigate("auth") { popUpTo("splash") { inclusive = true } }
            } else {
                checkAdminStatus(navController)
            }
        }
    }

    @Composable
    private fun AccessDeniedScreen() {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Access Denied. You are not an authorized admin.")
        }
    }

    private fun checkAdminStatus(navController: NavController) {
        val userEmail = Firebase.auth.currentUser?.email
        if (userEmail == null) {
            navController.navigate("not_admin") { popUpTo("splash") { inclusive = true } }
            return
        }

        // Loads the admin document and remembers the role (super / district) for every screen.
        lifecycleScope.launch {
            try {
                val session = AdminAccess.load(userEmail)
                if (session == null) {
                    navController.navigate("not_admin") { popUpTo("splash") { inclusive = true } }
                } else {
                    navController.navigate("main_app") { popUpTo("splash") { inclusive = true } }
                }
            } catch (e: Exception) {
                Toast.makeText(applicationContext, "Error checking admin status.", Toast.LENGTH_SHORT).show()
                navController.navigate("not_admin") { popUpTo("splash") { inclusive = true } }
            }
        }
    }
}
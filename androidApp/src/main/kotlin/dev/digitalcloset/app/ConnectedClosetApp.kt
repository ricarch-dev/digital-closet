package dev.digitalcloset.app

import android.content.ContentResolver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.digitalcloset.contracts.GarmentResponse
import dev.digitalcloset.contracts.GenerateOutfitsResponse
import dev.digitalcloset.contracts.SessionResponse
import java.util.concurrent.ExecutorService

/** The connected MVP never falls back to sample data on an API or storage failure. */
@Composable
internal fun ConnectedClosetApp(api: ClosetApi, resolver: ContentResolver, executor: ExecutorService) {
    var token by remember { mutableStateOf<String?>(null) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("top") }
    var photo by remember { mutableStateOf<Uri?>(null) }
    var garments by remember { mutableStateOf<List<GarmentResponse>>(emptyList()) }
    var recommendation by remember { mutableStateOf<GenerateOutfitsResponse?>(null) }
    var message by remember { mutableStateOf("Connect to the local API to get started.") }
    var busy by remember { mutableStateOf(false) }
    val main = remember { Handler(Looper.getMainLooper()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        photo = it
    }

    fun run(operation: () -> Unit) {
        if (busy) return
        busy = true
        message = "Working..."
        executor.execute {
            try {
                operation()
            } catch (error: Exception) {
                main.post { message = error.message ?: "Request failed" }
            } finally {
                main.post { busy = false }
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Digital Closet · Connected MVP")
        Text(message)
        if (token == null) {
            OutlinedTextField(email, { email = it }, label = { Text("Email") },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(password, { password = it }, label = { Text("Password") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(enabled = !busy && email.isNotBlank() && password.isNotBlank(),
                    onClick = {
                        val user = email.trim()
                        val secret = password
                        run {
                            commitBeforeRefresh(
                                create = { api.register(user, secret) },
                                publish = { session: SessionResponse ->
                                    main.post {
                                        token = session.accessToken
                                        password = ""
                                        message = "Account created. Refreshing closet..."
                                    }
                                },
                                refresh = { session: SessionResponse ->
                                    val owned = api.garments(session.accessToken)
                                    main.post { garments = owned; message = "Account created." }
                                },
                            )
                        }
                    }) { Text("Create account") }
                OutlinedButton(enabled = !busy && email.isNotBlank() && password.isNotBlank(),
                    onClick = {
                        val user = email.trim()
                        val secret = password
                        run {
                            commitBeforeRefresh(
                                create = { api.login(user, secret) },
                                publish = { session: SessionResponse ->
                                    main.post {
                                        token = session.accessToken
                                        password = ""
                                        message = "Signed in. Refreshing closet..."
                                    }
                                },
                                refresh = { session: SessionResponse ->
                                    val owned = api.garments(session.accessToken)
                                    main.post { garments = owned; message = "Signed in." }
                                },
                            )
                        }
                    }) { Text("Sign in") }
            }
        } else {
            Text("Your closet (${garments.size})")
            garments.forEach { garment ->
                Text("${garment.name.ifBlank { garment.category }} · ${garment.category}")
            }
            OutlinedButton(enabled = !busy, onClick = {
                val current = token ?: return@OutlinedButton
                run {
                    val owned = api.garments(current)
                    main.post { garments = owned; message = "Closet refreshed." }
                }
            }) { Text("Refresh closet") }
            OutlinedTextField(name, { name = it }, label = { Text("Garment name") },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            Text("Category")
            listOf("top", "bottom", "one_piece", "outerwear", "shoes").forEach { option ->
                OutlinedButton(enabled = !busy, onClick = { category = option }) {
                    Text(if (category == option) "✓ $option" else option)
                }
            }
            OutlinedButton(enabled = !busy, onClick = { picker.launch("image/*") }) {
                Text(if (photo == null) "Choose photo" else "Photo selected · change")
            }
            Button(enabled = !busy && name.isNotBlank() && photo != null, onClick = {
                val current = token ?: return@Button
                val selected = photo ?: return@Button
                val garmentName = name.trim()
                val garmentCategory = category
                run {
                    val mime = resolver.getType(selected) ?: throw IllegalArgumentException("Unknown image type")
                    val bytes = resolver.openInputStream(selected)?.use { stream ->
                        readPhoto(stream)
                    } ?: throw IllegalArgumentException("Cannot read photo")
                    commitBeforeRefresh(
                        create = { api.addGarment(current, bytes, mime, garmentName, garmentCategory) },
                        publish = { created: GarmentResponse ->
                            main.post {
                                garments = garments + created
                                name = ""
                                photo = null
                                message = "Garment added. Refreshing closet..."
                            }
                        },
                        refresh = {
                            val owned = api.garments(current)
                            main.post { garments = owned; message = "Garment added." }
                        },
                    )
                }
            }) { Text("Upload and add garment") }
            Button(enabled = !busy, onClick = {
                val current = token ?: return@Button
                run {
                    val result = api.generate(current)
                    main.post {
                        recommendation = result
                        message = if (result.outfits.isEmpty()) {
                            "No complete outfit yet. Add the missing pieces below."
                        } else "Outfit ready."
                    }
                }
            }) { Text("Suggest outfit") }
            recommendation?.let { result ->
                result.outfits.firstOrNull()?.let { outfit ->
                    Text(outfit.garmentIds.mapNotNull { id ->
                        garments.find { it.id == id }?.name?.ifBlank { id }
                    }.joinToString(" + "))
                    Text(outfit.explanation)
                }
                if (result.outfits.isEmpty()) {
                    Text(result.missingItems.joinToString(", ").ifBlank {
                        result.explanation ?: "Add more garments to your closet."
                    })
                }
            }
            OutlinedButton(enabled = !busy, onClick = {
                token = null
                garments = emptyList()
                recommendation = null
                photo = null
                message = "Signed out locally. Your session expires on the server."
            }) { Text("Leave this device") }
        }
    }
}

internal fun <T> commitBeforeRefresh(
    create: () -> T,
    publish: (T) -> Unit,
    refresh: (T) -> Unit,
): T {
    val created = create()
    publish(created)
    refresh(created)
    return created
}

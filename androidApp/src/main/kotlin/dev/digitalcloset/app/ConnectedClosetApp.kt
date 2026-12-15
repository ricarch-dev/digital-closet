package dev.digitalcloset.app

import android.content.ContentResolver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.AlertDialog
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
import dev.digitalcloset.contracts.UpdateGarmentRequest
import dev.digitalcloset.shared.LocalAppStrings
import dev.digitalcloset.shared.UiText
import java.util.concurrent.ExecutorService

/** The connected MVP never falls back to sample data on an API or storage failure. */
@Composable
internal fun ConnectedClosetApp(
    api: ClosetApi, resolver: ContentResolver, executor: ExecutorService, photoExecutor: ExecutorService,
) {
    val strings = LocalAppStrings.current
    var token by remember { mutableStateOf<String?>(null) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("top") }
    var photo by remember { mutableStateOf<Uri?>(null) }
    var garments by remember { mutableStateOf<List<GarmentResponse>>(emptyList()) }
    var recommendation by remember { mutableStateOf<GenerateOutfitsResponse?>(null) }
    var message by remember { mutableStateOf(UiText.CONNECT_START) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<GarmentResponse?>(null) }
    var deleting by remember { mutableStateOf<GarmentResponse?>(null) }
    var deletionError by remember { mutableStateOf<UiText?>(null) }
    var showArchived by remember { mutableStateOf(false) }
    val main = remember { Handler(Looper.getMainLooper()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        photo = it
    }

    fun run(onError: (UiText) -> Unit = {}, operation: () -> Unit) {
        if (busy) return
        busy = true
        message = UiText.WORKING
        executor.execute {
            try {
                operation()
            } catch (error: Exception) {
                val failure = localizedFailure(error)
                main.post { message = failure; onError(failure) }
            } finally {
                main.post { busy = false }
            }
        }
    }

    val currentToken = token
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "heading") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings[UiText.CONNECTED_TITLE])
                Text(strings[message])
            }
        }
        if (currentToken == null) {
            item(key = "auth") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(email, { email = it }, label = { Text(strings[UiText.EMAIL]) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(password, { password = it }, label = { Text(strings[UiText.PASSWORD]) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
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
                                            message = UiText.ACCOUNT_REFRESHING
                                        }
                                    },
                                    refresh = { session: SessionResponse ->
                                        val owned = api.garments(session.accessToken)
                                        main.post { garments = owned; message = UiText.ACCOUNT_CREATED }
                                    },
                                )
                            }
                        }) { Text(strings[UiText.CREATE_ACCOUNT]) }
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
                                            message = UiText.LOGIN_REFRESHING
                                        }
                                    },
                                    refresh = { session: SessionResponse ->
                                        val owned = api.garments(session.accessToken)
                                        main.post { garments = owned; message = UiText.SIGNED_IN }
                                    },
                                )
                            }
                        }) { Text(strings[UiText.SIGN_IN]) }
                }
            }
        } else {
            val selected = editing
            if (selected != null) {
                item(key = "editor") {
                    GarmentEditor(
                        original = selected, enabled = !busy,
                        onCancel = { editing = null },
                        onSave = save@ { update ->
                            val current = token ?: return@save
                            run {
                                commitBeforeRefresh(
                                    create = { api.updateGarment(current, selected.id, update) },
                                    publish = { updated: GarmentResponse ->
                                        main.post {
                                            garments = garments.map { if (it.id == updated.id) updated else it }
                                            editing = null
                                            recommendation = null
                                            message = UiText.GARMENT_UPDATED
                                        }
                                    },
                                    refresh = {
                                        val owned = api.garments(current)
                                        main.post { garments = owned }
                                    },
                                )
                            }
                        },
                    )
                }
            } else {
                val visible = garments.filter { (it.status == "archived") == showArchived }
                item(key = "closet-heading") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(strings.closetCount(visible.size))
                        OutlinedButton(enabled = !busy, onClick = { showArchived = !showArchived }) {
                            Text(strings[if (showArchived) UiText.SHOW_ACTIVE else UiText.SHOW_ARCHIVED])
                        }
                        if (visible.isEmpty()) Text(strings[UiText.EMPTY_CLOSET])
                        OutlinedButton(enabled = !busy, onClick = {
                            val current = token ?: return@OutlinedButton
                            run {
                                val owned = api.garments(current)
                                main.post { garments = owned; message = UiText.CLOSET_REFRESHED }
                            }
                        }) { Text(strings[UiText.REFRESH_CLOSET]) }
                    }
                }
                items(visible, key = { "garment:${it.id}" }) { garment ->
                    GarmentItem(
                        garment, api, currentToken, photoExecutor, !busy,
                        onEdit = { editing = garment },
                        onDelete = { deleting = garment; deletionError = null },
                        onArchive = archive@ {
                            val current = token ?: return@archive
                            val status = if (garment.status == "archived") "active" else "archived"
                            run {
                                commitBeforeRefresh(
                                    create = { api.updateGarment(current, garment.id, UpdateGarmentRequest(status = status)) },
                                    publish = { updated: GarmentResponse ->
                                        main.post {
                                            garments = garments.map { if (it.id == updated.id) updated else it }
                                            recommendation = null
                                            message = if (status == "archived") UiText.GARMENT_ARCHIVED else UiText.GARMENT_RESTORED
                                        }
                                    },
                                    refresh = {
                                        val owned = api.garments(current)
                                        main.post { garments = owned }
                                    },
                                )
                            }
                        },
                    )
                }
                item(key = "add-garment") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(name, { name = it }, label = { Text(strings[UiText.GARMENT_NAME]) },
                            modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Text(strings[UiText.CATEGORY])
                        listOf("top", "bottom", "one_piece", "outerwear", "shoes").forEach { option ->
                            OutlinedButton(enabled = !busy, onClick = { category = option }) {
                                Text(if (category == option) "✓ ${strings.category(option)}" else strings.category(option))
                            }
                        }
                        OutlinedButton(enabled = !busy, onClick = { picker.launch("image/*") }) {
                            Text(strings[if (photo == null) UiText.CHOOSE_PHOTO else UiText.CHANGE_PHOTO])
                        }
                        Button(enabled = !busy && name.isNotBlank() && photo != null, onClick = {
                            val current = token ?: return@Button
                            val selectedPhoto = photo ?: return@Button
                            val garmentName = name.trim()
                            val garmentCategory = category
                            run {
                                val mime = resolver.getType(selectedPhoto) ?: throw IllegalArgumentException("Unknown image type")
                                val bytes = resolver.openInputStream(selectedPhoto)?.use { stream ->
                                    readPhoto(stream)
                                } ?: throw IllegalArgumentException("Cannot read photo")
                                commitBeforeRefresh(
                                    create = { api.addGarment(current, bytes, mime, garmentName, garmentCategory) },
                                    publish = { created: GarmentResponse ->
                                        main.post {
                                            garments = garments + created
                                            name = ""
                                            photo = null
                                            message = UiText.GARMENT_REFRESHING
                                        }
                                    },
                                    refresh = {
                                        val owned = api.garments(current)
                                        main.post { garments = owned; message = UiText.GARMENT_ADDED }
                                    },
                                )
                            }
                        }) { Text(strings[UiText.UPLOAD_GARMENT]) }
                    }
                }
                item(key = "outfit") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(enabled = !busy, onClick = {
                            val current = token ?: return@Button
                            run {
                                val result = api.generate(current)
                                main.post {
                                    recommendation = result
                                    message = if (result.outfits.isEmpty()) UiText.NO_OUTFIT else UiText.OUTFIT_READY
                                }
                            }
                        }) { Text(strings[UiText.SUGGEST_OUTFIT]) }
                        recommendation?.let { result ->
                            result.outfits.firstOrNull()?.let { outfit ->
                                Text(outfit.garmentIds.mapNotNull { id ->
                                    garments.find { it.id == id }?.name?.ifBlank { id }
                                }.joinToString(" + "))
                                Text(strings.outfitExplanation(outfit.explanation))
                            }
                            if (result.outfits.isEmpty()) {
                                Text(result.missingItems.joinToString(", ") { strings.missingItem(it) }.ifBlank {
                                    result.explanation?.let { strings.outfitExplanation(it) } ?: strings[UiText.ADD_MORE]
                                })
                            }
                        }
                    }
                }
            }
            item(key = "leave") {
                OutlinedButton(enabled = !busy, onClick = {
                    token = null
                    garments = emptyList()
                    recommendation = null
                    photo = null
                    name = ""
                    category = "top"
                    editing = null
                    deleting = null
                    showArchived = false
                    message = UiText.SIGNED_OUT
                }) { Text(strings[UiText.LEAVE_DEVICE]) }
            }
        }
    }
    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleting = null },
            title = { Text(strings[UiText.DELETE_GARMENT]) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(target.name.ifBlank { strings.category(target.category) })
                    Text(strings[UiText.DELETE_WARNING])
                    deletionError?.let { Text(strings[it]) }
                }
            },
            confirmButton = {
                Button(enabled = !busy, onClick = confirm@ {
                    val current = token ?: return@confirm
                    deletionError = null
                    run(onError = { deletionError = it }) {
                        commitBeforeRefresh(
                            create = { api.deleteGarment(current, target.id) },
                            publish = {
                                main.post {
                                    garments = garments.filterNot { it.id == target.id }
                                    recommendation = null
                                    deleting = null
                                    message = UiText.GARMENT_DELETED
                                }
                            },
                            refresh = {
                                val owned = api.garments(current)
                                main.post { garments = owned }
                            },
                        )
                    }
                }) { Text(strings[UiText.DELETE_PERMANENTLY]) }
            },
            dismissButton = {
                OutlinedButton(enabled = !busy, onClick = { deleting = null }) {
                    Text(strings[UiText.CANCEL])
                }
            },
        )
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

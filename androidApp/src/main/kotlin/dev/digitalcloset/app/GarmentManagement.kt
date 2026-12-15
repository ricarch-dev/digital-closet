package dev.digitalcloset.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.Divider
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.digitalcloset.contracts.GarmentResponse
import dev.digitalcloset.contracts.UpdateGarmentRequest
import dev.digitalcloset.shared.LocalAppStrings
import dev.digitalcloset.shared.UiText
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean

@Composable
internal fun GarmentItem(
    garment: GarmentResponse,
    api: ClosetApi,
    token: String,
    photoExecutor: ExecutorService,
    enabled: Boolean,
    onEdit: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    val strings = LocalAppStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(garment.name.ifBlank { strings.category(garment.category) })
        Text("${strings.category(garment.category)} · ${strings.garmentStatus(garment.status)}")
        if (!garment.available) Text(strings[UiText.UNAVAILABLE])
        PrivateGarmentPhoto(api, token, garment, photoExecutor)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(enabled = enabled, onClick = onEdit, modifier = Modifier.weight(1f)) {
                Text(strings[UiText.EDIT_GARMENT])
            }
            OutlinedButton(enabled = enabled, onClick = onArchive, modifier = Modifier.weight(1f)) {
                Text(strings[if (garment.status == "archived") UiText.RESTORE else UiText.ARCHIVE])
            }
            OutlinedButton(enabled = enabled, onClick = onDelete, modifier = Modifier.weight(1f)) {
                Text(strings[UiText.DELETE_GARMENT])
            }
        }
        Divider(Modifier.padding(vertical = 8.dp))
    }
}

@Composable
private fun PrivateGarmentPhoto(
    api: ClosetApi, token: String, garment: GarmentResponse, executor: ExecutorService,
) {
    val strings = LocalAppStrings.current
    var bitmap by remember(api, token, garment.photoId) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(api, token, garment.photoId) { mutableStateOf(false) }
    var attempt by remember(api, token, garment.photoId) { mutableStateOf(0) }
    val main = remember { Handler(Looper.getMainLooper()) }
    DisposableEffect(api, token, garment.photoId, attempt) {
        val active = AtomicBoolean(true)
        bitmap = null
        failed = false
        val future = executor.submit {
            try {
                val bytes = api.photoBytes(token, garment.photoId)
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                options.inSampleSize = photoSampleSize(options.outWidth, options.outHeight)
                options.inJustDecodeBounds = false
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    ?: throw IllegalArgumentException("Cannot read photo")
                main.post { if (active.get()) bitmap = decoded }
            } catch (_: Exception) {
                main.post { if (active.get()) failed = true }
            }
        }
        onDispose {
            active.set(false)
            future.cancel(true)
        }
    }
    val image = bitmap
    when {
        image != null -> Image(
            bitmap = image.asImageBitmap(),
            contentDescription = garment.name.ifBlank { strings.category(garment.category) },
            modifier = Modifier.fillMaxWidth().height(192.dp),
            contentScale = ContentScale.Fit,
        )
        failed -> {
            Text(strings[UiText.PHOTO_UNAVAILABLE])
            OutlinedButton(onClick = { attempt++ }) { Text(strings[UiText.RETRY_PHOTO]) }
        }
        else -> Text(strings[UiText.PHOTO_LOADING])
    }
}

@Composable
internal fun GarmentEditor(
    original: GarmentResponse,
    enabled: Boolean,
    onSave: (UpdateGarmentRequest) -> Unit,
    onCancel: () -> Unit,
) {
    val strings = LocalAppStrings.current
    var draft by remember(original.id) { mutableStateOf(GarmentDraft.from(original)) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings[UiText.EDIT_GARMENT])
        OutlinedTextField(draft.name, { draft = draft.copy(name = it) },
            enabled = enabled, label = { Text(strings[UiText.GARMENT_NAME]) },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        Text(strings[UiText.CATEGORY])
        listOf("top", "bottom", "one_piece", "outerwear", "shoes", "accessory").forEach { option ->
            OutlinedButton(
                enabled = enabled, onClick = { draft = draft.copy(category = option) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("${strings.category(option)}${if (draft.category == option) " · ${strings[UiText.SELECTED]}" else ""}")
            }
        }
        OutlinedTextField(draft.color, { draft = draft.copy(color = it) },
            enabled = enabled, label = { Text(strings[UiText.COLOR]) },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(draft.season, { draft = draft.copy(season = it) },
            enabled = enabled, label = { Text(strings[UiText.SEASON]) },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(draft.notes, { draft = draft.copy(notes = it) },
            enabled = enabled, label = { Text(strings[UiText.NOTES]) },
            modifier = Modifier.fillMaxWidth())
        OutlinedTextField(draft.tags, { draft = draft.copy(tags = it) },
            enabled = enabled, label = { Text(strings[UiText.TAGS]) },
            modifier = Modifier.fillMaxWidth())
        OutlinedTextField(draft.occasions, { draft = draft.copy(occasions = it) },
            enabled = enabled, label = { Text(strings[UiText.OCCASIONS]) },
            modifier = Modifier.fillMaxWidth())
        OutlinedTextField(draft.styles, { draft = draft.copy(styles = it) },
            enabled = enabled, label = { Text(strings[UiText.STYLES]) },
            modifier = Modifier.fillMaxWidth())
        OutlinedButton(enabled = enabled, onClick = { draft = draft.copy(available = !draft.available) }) {
            Text(strings[if (draft.available) UiText.AVAILABLE else UiText.UNAVAILABLE])
        }
        Button(
            enabled = enabled && draft.name.isNotBlank() && draft.name.trim().length <= 120 &&
                draft.color.isNotBlank() && draft.season.isNotBlank() &&
                draft.update(original) != UpdateGarmentRequest(),
            onClick = { onSave(draft.update(original)) },
        ) { Text(strings[UiText.SAVE_CHANGES]) }
        OutlinedButton(enabled = enabled, onClick = onCancel) { Text(strings[UiText.CANCEL]) }
    }
}

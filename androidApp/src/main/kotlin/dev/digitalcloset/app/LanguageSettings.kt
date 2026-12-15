package dev.digitalcloset.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.digitalcloset.shared.LanguagePreference
import dev.digitalcloset.shared.LanguagePreferenceStore
import dev.digitalcloset.shared.LocalAppStrings
import dev.digitalcloset.shared.UiText

internal fun languagePreferenceStore(context: Context): LanguagePreferenceStore {
    val preferences = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    return LanguagePreferenceStore(
        read = { preferences.getString("language", null) },
        write = { preferences.edit().putString("language", it).apply() },
    )
}

@Composable
internal fun LanguageSettings(preference: LanguagePreference, onSelect: (LanguagePreference) -> Unit) {
    val strings = LocalAppStrings.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(strings[UiText.LANGUAGE])
        LanguagePreference.entries.forEach { choice ->
            val label = when (choice) {
                LanguagePreference.SYSTEM -> strings[UiText.SYSTEM]
                LanguagePreference.ENGLISH -> "English"
                LanguagePreference.SPANISH -> "Español"
            }
            if (choice == preference) {
                Button(onClick = { onSelect(choice) }, modifier = Modifier.fillMaxWidth()) {
                    Text("$label · ${strings[UiText.SELECTED]}")
                }
            } else {
                OutlinedButton(onClick = { onSelect(choice) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
            }
        }
    }
}

/** Do not display untranslated server or transport diagnostics in the interface. */
internal fun localizedFailure(error: Exception): UiText {
    val message = error.message.orEmpty()
    return when {
        message == "Unknown image type" -> UiText.UNKNOWN_IMAGE
        message == "Cannot read photo" || message == "Photo stream made no progress" -> UiText.UNREADABLE_PHOTO
        message == "Unsupported image type" -> UiText.UNSUPPORTED_IMAGE
        message == "Choose an image under 10 MB" || message == "Photo exceeds 10 MiB" -> UiText.PHOTO_TOO_LARGE
        message.endsWith("(401)") || message.endsWith("(403)") -> UiText.AUTH_FAILED
        message.endsWith("(409)") -> if (message.contains("email", ignoreCase = true)) {
            UiText.ACCOUNT_EXISTS
        } else UiText.CONFLICT
        message.endsWith("(404)") -> UiText.NOT_FOUND
        message.endsWith("(400)") -> UiText.INVALID_REQUEST
        message.endsWith("(413)") -> UiText.PHOTO_TOO_LARGE
        message.endsWith("(415)") -> UiText.UNSUPPORTED_IMAGE
        message.endsWith("(503)") || message == "Photo upload failed" -> UiText.STORAGE_UNAVAILABLE
        else -> UiText.REQUEST_FAILED
    }
}

package dev.digitalcloset.app

import dev.digitalcloset.shared.AppLanguage
import dev.digitalcloset.shared.AppStrings
import dev.digitalcloset.shared.UiText
import kotlin.test.Test
import kotlin.test.assertEquals

class LanguageSettingsTest {
    @Test
    fun apiAndPhotoErrorsArePresentedInTheSelectedLanguage() {
        val spanish = AppStrings(AppLanguage.SPANISH)
        val cases = mapOf(
            "Invalid credentials (401)" to UiText.AUTH_FAILED,
            "Invalid request (400)" to UiText.INVALID_REQUEST,
            "Email already registered (409)" to UiText.ACCOUNT_EXISTS,
            "Upload is not ready (409)" to UiText.CONFLICT,
            "Missing photo (404)" to UiText.NOT_FOUND,
            "Storage unavailable (503)" to UiText.STORAGE_UNAVAILABLE,
            "Choose an image under 10 MB" to UiText.PHOTO_TOO_LARGE,
            "Unsupported image type" to UiText.UNSUPPORTED_IMAGE,
            "Cannot read photo" to UiText.UNREADABLE_PHOTO,
            "Unknown image type" to UiText.UNKNOWN_IMAGE,
            "Photo stream made no progress" to UiText.UNREADABLE_PHOTO,
            "Photo upload failed" to UiText.STORAGE_UNAVAILABLE,
            "Connection refused" to UiText.REQUEST_FAILED,
        )
        cases.forEach { (message, key) ->
            assertEquals(key, localizedFailure(IllegalStateException(message)))
            assertEquals(key.spanish, spanish[localizedFailure(IllegalStateException(message))])
        }
        assertEquals(UiText.REQUEST_FAILED, localizedFailure(Exception()))
    }
}

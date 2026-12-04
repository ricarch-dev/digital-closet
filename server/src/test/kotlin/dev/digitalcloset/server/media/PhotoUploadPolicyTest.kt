package dev.digitalcloset.server.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoUploadPolicyTest {
    @Test
    fun configuredImageTypesAndSizeLimitApplyToUploadRequests() {
        val policy = PhotoUploadPolicy.fromEnvironment(
            mapOf("PHOTO_MAX_BYTES" to "512", "PHOTO_ALLOWED_TYPES" to "image/jpeg,image/webp"),
        )
        assertTrue(policy.accepts("image/jpeg", 512))
        assertFalse(policy.accepts("image/png", 128))
        assertFalse(policy.accepts("image/webp", 513))
        assertFalse(policy.accepts("image/jpeg", 0))
        assertEquals(512, policy.maxBytes)
    }

    @Test
    fun invalidUploadPolicyCannotStartTheServer() {
        assertFailsWith<IllegalStateException> {
            PhotoUploadPolicy.fromEnvironment(mapOf("PHOTO_MAX_BYTES" to "-1"))
        }
        assertFailsWith<IllegalStateException> {
            PhotoUploadPolicy.fromEnvironment(mapOf("PHOTO_ALLOWED_TYPES" to "application/octet-stream"))
        }
    }
}

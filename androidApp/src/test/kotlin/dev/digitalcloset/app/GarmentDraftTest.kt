package dev.digitalcloset.app

import dev.digitalcloset.contracts.GarmentResponse
import dev.digitalcloset.contracts.UpdateGarmentRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GarmentDraftTest {
    private val original = GarmentResponse(
        "g1", "p1", "top", "blue", listOf("blue, green", "casual"), "summer", "My notes",
        "active", true, "Shirt", listOf("daily"), listOf("relaxed"),
    )

    @Test
    fun untouchedDraftNeverRewritesExistingAttributes() {
        assertEquals(UpdateGarmentRequest(), GarmentDraft.from(original).update(original))
    }

    @Test
    fun editedFieldsAreNormalizedWithoutChangingStatusOrPhoto() {
        val draft = GarmentDraft.from(original).copy(
            name = "  New shirt  ", category = "outerwear", color = " green ",
            tags = "soft, warm", occasions = "", styles = "casual", available = false,
        )
        assertEquals(
            UpdateGarmentRequest(
                name = "New shirt", category = "outerwear", color = "green",
                tags = listOf("soft", "warm"), occasions = emptyList(),
                styles = listOf("casual"), available = false,
            ),
            draft.update(original),
        )
        assertEquals("active", original.status)
        assertEquals("p1", original.photoId)
    }

    @Test
    fun photosAreSampledToBoundMemoryBeforeDecoding() {
        assertEquals(1, photoSampleSize(1024, 512))
        assertEquals(4, photoSampleSize(4000, 3000))
        assertEquals(2, photoSampleSize(1025, 500))
        assertEquals(32, photoSampleSize(32768, 32768))
        assertFailsWith<IllegalArgumentException> { photoSampleSize(0, 100) }
        assertFailsWith<IllegalArgumentException> { photoSampleSize(100, -1) }
        assertFailsWith<IllegalArgumentException> { photoSampleSize(100_000, 100) }
    }
}

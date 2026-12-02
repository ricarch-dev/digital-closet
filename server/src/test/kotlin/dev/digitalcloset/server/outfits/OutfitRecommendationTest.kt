package dev.digitalcloset.server.outfits

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutfitRecommendationTest {
    @Test
    fun `only active available garments are considered`() {
        val result = recommendOutfits(
            OutfitRecommendationRequest(
                garments = listOf(
                    garment("top", "top"),
                    garment("bottom", "bottom"),
                    garment("archived-top", "top", status = "archived"),
                    garment("unavailable-bottom", "bottom", available = false),
                ),
            ),
        )

        assertEquals(listOf(setOf("top", "bottom")), result.outfits.map { it.garmentIds })
    }

    @Test
    fun `outfits have a complete base and optional single shoes accessories and outerwear`() {
        val result = recommendOutfits(
            OutfitRecommendationRequest(
                garments = listOf(
                    garment("top", "top"),
                    garment("bottom", "bottom"),
                    garment("dress", "one_piece"),
                    garment("shoes", "shoes"),
                    garment("accessory", "accessory"),
                    garment("coat", "outerwear"),
                ),
                limit = 100,
            ),
        )

        assertTrue(result.outfits.isNotEmpty())
        assertTrue(result.outfits.all { outfit ->
            val categories = outfit.garments.map { it.category }
            val hasTopAndBottom = categories.containsAll(listOf("top", "bottom"))
            val hasOnePiece = categories.contains("one_piece")
            (hasTopAndBottom xor hasOnePiece) &&
                listOf("shoes", "accessory", "outerwear").all { category ->
                    categories.count { it == category } <= 1
                } &&
                outfit.garments.map { it.id }.distinct().size == outfit.garments.size
        })
        assertTrue(result.outfits.any { "shoes" in it.garmentIds })
        assertTrue(result.outfits.any { "accessory" in it.garmentIds })
        assertTrue(result.outfits.any { "coat" in it.garmentIds })
    }

    @Test
    fun `filters and never suggest again use the exact canonical composition`() {
        val result = recommendOutfits(
            OutfitRecommendationRequest(
                garments = listOf(
                    garment("top-a", "top", occasions = setOf("formal"), styles = setOf("classic")),
                    garment("top-b", "top", occasions = setOf("casual"), styles = setOf("classic")),
                    garment("top-c", "top", occasions = setOf("formal"), styles = setOf("classic")),
                    garment("bottom", "bottom", occasions = setOf("formal"), styles = setOf("classic")),
                ),
                occasion = "formal",
                style = "classic",
                feedback = listOf(
                    OutfitFeedback(
                        FeedbackSignal.NEVER_SUGGEST_AGAIN,
                        FeedbackTarget.Combination(setOf("top-a", "bottom")),
                    ),
                ),
            ),
        )

        assertEquals("bottom,top-a", canonicalComboSignature(setOf("top-a", "bottom")))
        assertEquals(listOf(setOf("top-c", "bottom")), result.outfits.map { it.garmentIds })
    }

    @Test
    fun `matching colors and tags improve deterministic compatibility ranking`() {
        val result = recommendOutfits(
            OutfitRecommendationRequest(
                garments = listOf(
                    garment("top-a", "top", color = "navy", tags = setOf("minimal")),
                    garment("top-b", "top", color = "red", tags = setOf("sport")),
                    garment("bottom", "bottom", color = "navy", tags = setOf("minimal")),
                ),
            ),
        )

        assertEquals(setOf("top-a", "bottom"), result.outfits.first().garmentIds)
        assertTrue(result.outfits.first().score > result.outfits.last().score)
    }

    @Test
    fun `saved and worn outfits positively rank similar combinations`() {
        val garments = listOf(
            garment("top-a", "top"),
            garment("top-b", "top"),
            garment("bottom", "bottom"),
        )
        val saved = recommendOutfits(
            OutfitRecommendationRequest(garments = garments, savedOutfits = listOf(setOf("top-b", "bottom"))),
        )
        val worn = recommendOutfits(
            OutfitRecommendationRequest(garments = garments, wornOutfits = listOf(setOf("top-b", "bottom"))),
        )
        val liked = recommendOutfits(
            OutfitRecommendationRequest(
                garments = garments,
                feedback = listOf(
                    OutfitFeedback(
                        FeedbackSignal.LIKE,
                        FeedbackTarget.Combination(setOf("top-b", "bottom")),
                    ),
                ),
            ),
        )

        assertEquals(setOf("top-b", "bottom"), saved.outfits.first().garmentIds)
        assertEquals(setOf("top-b", "bottom"), worn.outfits.first().garmentIds)
        assertEquals(setOf("top-b", "bottom"), liked.outfits.first().garmentIds)
    }

    @Test
    fun `negative feedback lowers matching combinations without excluding them`() {
        val garments = listOf(
            garment("top-a", "top"),
            garment("top-b", "top"),
            garment("bottom", "bottom"),
        )
        val garmentDislike = recommendOutfits(
            OutfitRecommendationRequest(
                garments = garments,
                feedback = listOf(OutfitFeedback(FeedbackSignal.DISLIKE, FeedbackTarget.Garment("top-a"))),
            ),
        )
        val combinationDislike = recommendOutfits(
            OutfitRecommendationRequest(
                garments = garments,
                feedback = listOf(
                    OutfitFeedback(
                        FeedbackSignal.DISLIKE,
                        FeedbackTarget.Combination(setOf("top-a", "bottom")),
                    ),
                ),
            ),
        )

        assertEquals(setOf("top-b", "bottom"), garmentDislike.outfits.first().garmentIds)
        assertEquals(setOf("top-b", "bottom"), combinationDislike.outfits.first().garmentIds)
        assertTrue(combinationDislike.outfits.any { it.garmentIds == setOf("top-a", "bottom") })
    }

    @Test
    fun `recently worn garments rotate behind less recent alternatives`() {
        val result = recommendOutfits(
            OutfitRecommendationRequest(
                garments = listOf(
                    garment("top-a", "top"),
                    garment("top-b", "top"),
                    garment("bottom", "bottom"),
                ),
                recentlyWornGarmentIds = listOf("top-a"),
            ),
        )

        assertEquals(setOf("top-b", "bottom"), result.outfits.first().garmentIds)
    }

    @Test
    fun `explanations are short and missing core garments get an honest fallback`() {
        val explained = recommendOutfits(
            OutfitRecommendationRequest(
                garments = listOf(garment("top", "top"), garment("bottom", "bottom")),
                savedOutfits = listOf(setOf("top", "bottom")),
            ),
        )
        val missing = recommendOutfits(
            OutfitRecommendationRequest(garments = listOf(garment("shoes", "shoes"))),
        )

        assertEquals("Similar to an outfit you saved.", explained.outfits.single().explanation)
        assertTrue(explained.outfits.single().explanation.length <= 100)
        assertEquals(emptyList(), missing.outfits)
        assertEquals(listOf("top + bottom", "one_piece"), missing.missingItems)
        assertEquals("Add a top and bottom, or a one-piece garment, to make a complete outfit.", missing.explanation)
    }

    @Test
    fun `replacement preserves the outfit and rejects incompatible candidates`() {
        val top = garment("top", "top")
        val bottom = garment("bottom", "bottom")
        val shoes = garment("shoes", "shoes")
        val replacement = garment("replacement", "top", occasions = setOf("formal"))
        val outfit = listOf(top, bottom, shoes)

        val replaced = replaceOutfitItem(outfit, "top", replacement, occasion = "formal")

        assertNotNull(replaced)
        assertEquals(listOf("replacement", "bottom", "shoes"), replaced.map { it.id })
        assertNull(replaceOutfitItem(outfit, "top", garment("wrong-category", "accessory")))
        assertNull(replaceOutfitItem(outfit, "top", replacement, occasion = "casual"))
    }

    private fun garment(
        id: String,
        category: String,
        color: String = "black",
        tags: Set<String> = emptySet(),
        occasions: Set<String> = emptySet(),
        styles: Set<String> = emptySet(),
        status: String = "active",
        available: Boolean = true,
    ) = RecommendationGarment(id, category, color, tags, occasions, styles, status, available)
}

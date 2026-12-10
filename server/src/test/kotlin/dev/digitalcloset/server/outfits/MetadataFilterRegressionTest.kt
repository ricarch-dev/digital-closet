package dev.digitalcloset.server.outfits

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MetadataFilterRegressionTest {
    @Test
    fun untaggedItemsCannotEnterFilteredOutfitsOrReplaceTaggedItems() {
        fun item(id: String, category: String, tagged: Boolean = true) = RecommendationGarment(
            id, category, "navy",
            occasions = if (tagged) setOf("work") else emptySet(),
            styles = if (tagged) setOf("classic") else emptySet(),
        )
        val top = item("top", "top")
        val bottom = item("bottom", "bottom")
        val old = item("old", "top", false)
        val coat = item("coat", "outerwear")
        val result = recommendOutfits(OutfitRecommendationRequest(
            listOf(top, bottom, old, coat), occasion = "WORK", style = "CLASSIC",
        ))
        assertEquals(
            setOf("bottom,top", "bottom,coat,top"),
            result.outfits.map { it.comboSignature }.toSet(),
        )
        assertNull(replaceOutfitItem(listOf(top, bottom), "top", old, "work", "classic"))
        assertEquals(
            setOf("bottom,old"),
            recommendOutfits(OutfitRecommendationRequest(
                listOf(old, bottom),
            )).outfits.map { it.comboSignature }.toSet(),
        )
    }
}

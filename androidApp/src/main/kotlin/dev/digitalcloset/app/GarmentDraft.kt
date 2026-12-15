package dev.digitalcloset.app

import dev.digitalcloset.contracts.GarmentResponse
import dev.digitalcloset.contracts.UpdateGarmentRequest

internal data class GarmentDraft(
    val name: String,
    val category: String,
    val color: String,
    val season: String,
    val notes: String,
    val tags: String,
    val occasions: String,
    val styles: String,
    val available: Boolean,
) {
    /** Omit untouched attributes, including existing list entries containing commas. */
    fun update(original: GarmentResponse): UpdateGarmentRequest {
        val before = from(original)
        return UpdateGarmentRequest(
            name = name.trim().takeIf { name != before.name },
            category = category.takeIf { category != before.category },
            color = color.trim().takeIf { color != before.color },
            season = season.trim().takeIf { season != before.season },
            notes = notes.takeIf { notes != before.notes },
            tags = if (tags == before.tags) null else entries(tags),
            occasions = if (occasions == before.occasions) null else entries(occasions),
            styles = if (styles == before.styles) null else entries(styles),
            available = available.takeIf { available != before.available },
        )
    }

    companion object {
        fun from(garment: GarmentResponse) = GarmentDraft(
            garment.name, garment.category, garment.color, garment.season, garment.notes,
            garment.tags.joinToString(", "), garment.occasions.joinToString(", "),
            garment.styles.joinToString(", "), garment.available,
        )

        private fun entries(value: String): List<String> =
            value.split(',').map(String::trim).filter(String::isNotEmpty)
    }
}

/** Bound decoded memory independently of the compressed photo's byte-size limit. */
internal fun photoSampleSize(width: Int, height: Int): Int {
    require(width in 1..32768 && height in 1..32768) { "Cannot read photo" }
    var sample = 1
    while ((width + sample - 1) / sample > 1024 || (height + sample - 1) / sample > 1024) {
        sample *= 2
    }
    return sample
}

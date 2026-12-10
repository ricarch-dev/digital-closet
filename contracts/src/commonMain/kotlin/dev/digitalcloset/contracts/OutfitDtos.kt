package dev.digitalcloset.contracts

import kotlinx.serialization.Serializable

@Serializable
data class GenerateOutfitsRequest(
    val occasion: String? = null,
    val style: String? = null,
    val limit: Int = 5,
)

@Serializable
data class OutfitResponse(
    val id: String,
    val garmentIds: List<String>,
    val comboSignature: String,
    val score: Int,
    val explanation: String,
    val status: String,
    val occasion: String? = null,
    val style: String? = null,
)

@Serializable
data class GenerateOutfitsResponse(
    val outfits: List<OutfitResponse>,
    val missingItems: List<String>,
    val explanation: String? = null,
)

@Serializable
data class ReplaceOutfitItemRequest(val garmentId: String, val replacementId: String)

@Serializable
data class OutfitFeedbackRequest(val signal: String, val garmentId: String? = null)

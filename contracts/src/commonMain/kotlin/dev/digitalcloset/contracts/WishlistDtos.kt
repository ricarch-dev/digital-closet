package dev.digitalcloset.contracts

import kotlinx.serialization.Serializable

@Serializable
data class CreateWishlistItemRequest(
    val category: String? = null,
    val piece: String? = null,
    val reason: String,
)

@Serializable
data class UpdateWishlistItemRequest(
    val status: String? = null,
    val reason: String? = null,
)

@Serializable
data class WishlistItemResponse(
    val id: String,
    val category: String?,
    val piece: String?,
    val reason: String,
    val status: String,
)

package dev.digitalcloset.server.wishlist

import dev.digitalcloset.contracts.ApiError
import dev.digitalcloset.contracts.CreateWishlistItemRequest
import dev.digitalcloset.contracts.UpdateWishlistItemRequest
import dev.digitalcloset.server.auth.authenticatedUserId
import dev.digitalcloset.server.db.WishlistStore
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route

internal fun Route.wishlistRoutes(store: WishlistStore) {
    route("/api/v1/wishlist-items") {
        get {
            call.respond(store.list(call.authenticatedUserId()!!))
        }
        post {
            val request = call.receive<CreateWishlistItemRequest>()
            val hasCategory = request.category?.isNotBlank() == true
            val hasPiece = request.piece?.isNotBlank() == true
            if (hasCategory == hasPiece ||
                request.category?.isBlank() == true ||
                request.piece?.isBlank() == true ||
                request.category?.length?.let { it > 120 } == true ||
                request.piece?.length?.let { it > 120 } == true ||
                request.reason.isBlank() || request.reason.length > 500) {
                call.respond(HttpStatusCode.BadRequest, ApiError("invalid_wishlist_item", "Wishlist item is invalid"))
                return@post
            }
            call.respond(HttpStatusCode.Created, store.create(call.authenticatedUserId()!!, request))
        }
        patch("/{id}") {
            val request = call.receive<UpdateWishlistItemRequest>()
            if ((request.status == null && request.reason == null) ||
                (request.status != null && request.status !in setOf("pending", "added", "discarded")) ||
                request.reason?.let { it.isBlank() || it.length > 500 } == true) {
                call.respond(HttpStatusCode.BadRequest, ApiError("invalid_wishlist_item", "Wishlist item is invalid"))
                return@patch
            }
            val updated = store.update(call.authenticatedUserId()!!, call.parameters["id"].orEmpty(), request)
            if (updated == null) call.respond(HttpStatusCode.NotFound, ApiError("not_found", "Wishlist item was not found"))
            else call.respond(updated)
        }
        delete("/{id}") {
            if (store.delete(call.authenticatedUserId()!!, call.parameters["id"].orEmpty())) {
                call.respond(HttpStatusCode.NoContent)
            } else {
                call.respond(HttpStatusCode.NotFound, ApiError("not_found", "Wishlist item was not found"))
            }
        }
    }
}

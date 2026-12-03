package dev.digitalcloset.server.outfits

import dev.digitalcloset.contracts.ApiError
import dev.digitalcloset.contracts.GenerateOutfitsRequest
import dev.digitalcloset.contracts.GenerateOutfitsResponse
import dev.digitalcloset.contracts.OutfitFeedbackRequest
import dev.digitalcloset.contracts.ReplaceOutfitItemRequest
import dev.digitalcloset.server.auth.authenticatedUserId
import dev.digitalcloset.server.db.GarmentStore
import dev.digitalcloset.server.db.OutfitStore
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

internal fun Route.outfitRoutes(garments: GarmentStore, outfits: OutfitStore) {
    route("/api/v1/outfits") {
        post("/generate") {
            val owner = call.authenticatedUserId()!!
            val request = call.receive<GenerateOutfitsRequest>()
            if (request.limit !in 1..20) {
                call.respond(HttpStatusCode.BadRequest,
                    ApiError("unsupported_filter", "Occasion and style filters are not available until garment metadata is supported"))
                return@post
            }
            if (request.occasion?.isBlank() == true || request.style?.isBlank() == true ||
                request.occasion?.length?.let { it > 60 } == true ||
                request.style?.length?.let { it > 60 } == true) {
                call.respond(HttpStatusCode.BadRequest,
                    ApiError("invalid_filter", "Outfit filters or limit are invalid"))
                return@post
            }
            val history = outfits.history(owner)
            val generated = recommendOutfits(OutfitRecommendationRequest(
                garments = garments.garments(owner, null, null, null).map {
                    RecommendationGarment(it.id, it.category, it.color, it.tags.toSet(),
                        occasions = it.occasions.toSet(), styles = it.styles.toSet(),
                        status = it.status, available = it.available)
                },
                feedback = history.feedback,
                occasion = request.occasion,
                style = request.style,
                savedOutfits = history.saved,
                wornOutfits = history.worn,
                recentlyWornGarmentIds = history.recentlyWorn,
                limit = request.limit,
            ))
            call.respond(GenerateOutfitsResponse(
                outfits.saveGenerated(owner, request.occasion, request.style, generated.outfits),
                generated.missingItems,
                generated.explanation,
            ))
        }
        get("/saved") {
            call.respond(outfits.saved(call.authenticatedUserId()!!))
        }
        get("/{id}") {
            val outfit = outfits.find(call.authenticatedUserId()!!, call.parameters["id"].orEmpty())
            if (outfit == null) call.respond(HttpStatusCode.NotFound, ApiError("not_found", "Outfit was not found"))
            else call.respond(outfit)
        }
        post("/{id}/save") {
            val outfit = outfits.markSaved(call.authenticatedUserId()!!, call.parameters["id"].orEmpty())
            if (outfit == null) call.respond(HttpStatusCode.NotFound, ApiError("not_found", "Outfit was not found"))
            else call.respond(outfit)
        }
        post("/{id}/replace-item") {
            val owner = call.authenticatedUserId()!!
            val current = outfits.find(owner, call.parameters["id"].orEmpty())
            if (current == null) {
                call.respond(HttpStatusCode.NotFound, ApiError("not_found", "Outfit was not found"))
                return@post
            }
            val request = call.receive<ReplaceOutfitItemRequest>()
            val available = garments.garments(owner, null, null, null).associateBy { it.id }
            val previous = current.garmentIds.mapNotNull { available[it] }
                .map { RecommendationGarment(it.id, it.category, it.color, it.tags.toSet(),
                    occasions = it.occasions.toSet(), styles = it.styles.toSet(),
                    status = it.status, available = it.available) }
            val replacement = available[request.replacementId]?.let {
                RecommendationGarment(it.id, it.category, it.color, it.tags.toSet(),
                    occasions = it.occasions.toSet(), styles = it.styles.toSet(),
                    status = it.status, available = it.available)
            }
            val next = replacement?.let {
                replaceOutfitItem(previous, request.garmentId, it, current.occasion, current.style)
            }
            if (next == null || previous.size != current.garmentIds.size) {
                call.respond(HttpStatusCode.BadRequest, ApiError("invalid_replacement", "Replacement is not compatible"))
                return@post
            }
            val updated = outfits.replace(owner, current.id, current.comboSignature, next.map { it.id })
            if (updated == null) call.respond(HttpStatusCode.Conflict, ApiError("outfit_changed", "Outfit has changed"))
            else call.respond(updated)
        }
        post("/{id}/feedback") {
            val owner = call.authenticatedUserId()!!
            val request = call.receive<OutfitFeedbackRequest>()
            val signal = FeedbackSignal.entries.firstOrNull { it.name == request.signal }
            if (signal == null) {
                call.respond(HttpStatusCode.BadRequest, ApiError("invalid_feedback", "Feedback signal is invalid"))
                return@post
            }
            val updated = outfits.feedback(owner, call.parameters["id"].orEmpty(), signal, request.garmentId)
            if (updated == null) call.respond(HttpStatusCode.NotFound, ApiError("not_found", "Outfit was not found"))
            else call.respond(updated)
        }
    }
}

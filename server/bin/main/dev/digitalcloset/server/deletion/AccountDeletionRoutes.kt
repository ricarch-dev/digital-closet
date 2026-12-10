package dev.digitalcloset.server.deletion

import dev.digitalcloset.contracts.ApiError
import dev.digitalcloset.server.auth.authenticatedUserId
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import kotlinx.serialization.Serializable

@Serializable
internal data class AccountDeletionRequest(val password: String)

@Serializable
internal data class AccountDeletionResponse(val status: String)

internal fun Route.accountDeletionRoutes(service: AccountDeletionService) {
    delete("/api/v1/account") {
        val ownerId = call.authenticatedUserId()
        if (ownerId == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ApiError("unauthorized", "Authentication is required"),
            )
            return@delete
        }
        when (service.requestDeletion(ownerId, call.receive<AccountDeletionRequest>().password)) {
            AccountDeletionResult.Accepted ->
                call.respond(HttpStatusCode.Accepted, AccountDeletionResponse("pending"))
            AccountDeletionResult.InvalidPassword ->
                call.respond(
                    HttpStatusCode.Forbidden,
                    ApiError("invalid_password", "Password is incorrect"),
                )
            AccountDeletionResult.AccountUnavailable ->
                call.respond(
                    HttpStatusCode.Unauthorized,
                    ApiError("unauthorized", "Authentication is required"),
                )
        }
    }
}

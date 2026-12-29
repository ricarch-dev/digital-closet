package dev.digitalcloset.app

import dev.digitalcloset.contracts.ApiError
import dev.digitalcloset.contracts.ConfirmUploadResponse
import dev.digitalcloset.contracts.CreateGarmentRequest
import dev.digitalcloset.contracts.GarmentResponse
import dev.digitalcloset.contracts.GenerateOutfitsRequest
import dev.digitalcloset.contracts.GenerateOutfitsResponse
import dev.digitalcloset.contracts.LoginRequest
import dev.digitalcloset.contracts.RegisterRequest
import dev.digitalcloset.contracts.RequestUploadUrl
import dev.digitalcloset.contracts.SessionResponse
import dev.digitalcloset.contracts.UploadUrlResponse
import dev.digitalcloset.contracts.UpdateGarmentRequest
import dev.digitalcloset.contracts.ReadPhotoUrlResponse
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/** Synchronous transport; callers must run this off the UI thread. Tokens stay in memory. */
internal class ClosetApi(private val baseUrl: String) {
    private val json = Json { ignoreUnknownKeys = true }
    // HttpURLConnection cannot issue PATCH. Existing request/upload paths stay unchanged.
    private val patchClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE)
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    init {
        val url = URL(baseUrl)
        require(url.protocol == "https" || (url.protocol == "http" &&
            url.host in setOf("10.0.2.2", "127.0.0.1", "localhost"))) {
            "The API must use HTTPS outside local development"
        }
        require(url.userInfo == null && url.path.trimEnd('/').isEmpty() && url.query == null) {
            "The API URL must contain only a host and optional port"
        }
    }

    fun register(email: String, password: String): SessionResponse =
        json.decodeFromString(request("POST", "/api/v1/auth/register",
            json.encodeToString(RegisterRequest(email, password))))

    fun login(email: String, password: String): SessionResponse =
        json.decodeFromString(request("POST", "/api/v1/auth/login",
            json.encodeToString(LoginRequest(email, password))))

    fun garments(token: String): List<GarmentResponse> =
        json.decodeFromString(request("GET", "/api/v1/garments", token = token))

    fun generate(token: String): GenerateOutfitsResponse =
        json.decodeFromString(request("POST", "/api/v1/outfits/generate",
            json.encodeToString(GenerateOutfitsRequest()), token))

    fun updateGarment(token: String, id: String, update: UpdateGarmentRequest): GarmentResponse {
        val body = json.encodeToString(update).toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/v1/garments/${pathSegment(id)}")
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $token")
            .patch(body)
            .build()
        return patchClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching { json.decodeFromString<ApiError>(text).message }
                    .getOrDefault("Request failed")
                throw IllegalStateException("$message (${response.code})")
            }
            json.decodeFromString(text)
        }
    }

    fun deleteGarment(token: String, id: String) {
        request("DELETE", "/api/v1/garments/${pathSegment(id)}", token = token, expectedStatus = 204)
    }

    /** Signed storage requests never receive the API token or follow redirects. */
    fun photoBytes(token: String, photoId: String): ByteArray {
        val signed: ReadPhotoUrlResponse = json.decodeFromString(
            request("GET", "/api/v1/media/${pathSegment(photoId)}/read-url", token = token),
        )
        val connection = validateSignedUrl(signed.url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Cache-Control", "no-store")
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            val status = connection.responseCode
            if (status != 200) throw IllegalStateException("Cannot read photo ($status)")
            require(connection.contentLengthLong <= 10_485_760) { "Choose an image under 10 MB" }
            return connection.inputStream.use { readPhoto(it) }.also {
                require(it.isNotEmpty()) { "Cannot read photo" }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun pathSegment(value: String): String {
        require(value.isNotBlank() && value != "." && value != "..")
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }

    fun addGarment(
        token: String, image: ByteArray, contentType: String, name: String, category: String,
    ): GarmentResponse {
        require(image.isNotEmpty() && image.size <= 10_485_760) { "Choose an image under 10 MB" }
        require(contentType in setOf("image/jpeg", "image/png", "image/webp")) { "Unsupported image type" }
        val upload: UploadUrlResponse = json.decodeFromString(
            request("POST", "/api/v1/media/upload-url",
                json.encodeToString(RequestUploadUrl(contentType, image.size.toLong())), token))
        val signedUrl = validateSignedUrl(upload.url)
        val signed = (signedUrl.openConnection() as HttpURLConnection)
        try {
            signed.requestMethod = "PUT"
            signed.instanceFollowRedirects = false
            signed.connectTimeout = 10_000
            signed.readTimeout = 20_000
            signed.doOutput = true
            upload.headers.forEach { (key, value) ->
                require(key.lowercase() !in setOf("authorization", "host", "cookie")) {
                    "Unsafe upload header"
                }
                signed.setRequestProperty(key, value)
            }
            signed.setFixedLengthStreamingMode(image.size)
            signed.outputStream.use { it.write(image) }
            if (signed.responseCode !in 200..299) throw IllegalStateException("Photo upload failed")
        } finally {
            signed.disconnect()
        }
        val confirmed: ConfirmUploadResponse = json.decodeFromString(
            request("POST", "/api/v1/media/${upload.uploadId}/confirm", token = token))
        return json.decodeFromString(request("POST", "/api/v1/garments",
            json.encodeToString(CreateGarmentRequest(
                uploadId = confirmed.uploadId, category = category, color = "unspecified",
                tags = emptyList(), season = "all", notes = "", name = name,
            )), token))
    }

    internal fun validateSignedUrl(raw: String): URL {
        val url = URL(raw)
        require(url.userInfo == null && url.ref == null &&
            (url.protocol == "https" ||
                (url.protocol == "http" &&
                    (url.host in setOf("localhost", "127.0.0.1") ||
                        (URL(baseUrl).host == "10.0.2.2" && url.host == "10.0.2.2"))))) {
            "Signed photo URL must use HTTPS"
        }
        return url
    }

    private fun request(
        method: String, path: String, body: String? = null, token: String? = null,
        expectedStatus: Int? = null,
    ): String {
        val connection = (URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Accept", "application/json")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val response = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val message = runCatching { json.decodeFromString<ApiError>(response).message }
                    .getOrDefault("Request failed")
                throw IllegalStateException("$message ($status)")
            }
            if (expectedStatus != null && status != expectedStatus) {
                throw IllegalStateException("Unexpected response ($status)")
            }
            return response
        } finally {
            connection.disconnect()
        }
    }
}

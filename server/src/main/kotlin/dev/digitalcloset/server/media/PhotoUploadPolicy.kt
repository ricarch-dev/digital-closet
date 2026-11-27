package dev.digitalcloset.server.media

internal data class PhotoUploadPolicy(
    val maxBytes: Long = 10L * 1024 * 1024,
    val allowedTypes: Set<String> = setOf("image/jpeg", "image/png", "image/webp"),
) {
    fun accepts(contentType: String, byteSize: Long): Boolean =
        contentType in allowedTypes && byteSize in 1..maxBytes

    companion object {
        private val supportedTypes = setOf("image/jpeg", "image/png", "image/webp")

        fun fromEnvironment(values: Map<String, String>): PhotoUploadPolicy {
            val maxBytes = values["PHOTO_MAX_BYTES"]?.toLongOrNull() ?: run {
                check("PHOTO_MAX_BYTES" !in values) { "PHOTO_MAX_BYTES must be a positive integer" }
                10L * 1024 * 1024
            }
            check(maxBytes > 0) { "PHOTO_MAX_BYTES must be a positive integer" }
            val allowedTypes = values["PHOTO_ALLOWED_TYPES"]
                ?.split(',')
                ?.map(String::trim)
                ?.toSet()
                ?: supportedTypes
            check(allowedTypes.isNotEmpty() && allowedTypes.all { it in supportedTypes }) {
                "PHOTO_ALLOWED_TYPES must list supported image MIME types"
            }
            return PhotoUploadPolicy(maxBytes, allowedTypes)
        }
    }
}

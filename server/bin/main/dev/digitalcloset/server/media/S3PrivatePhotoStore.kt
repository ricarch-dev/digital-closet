package dev.digitalcloset.server.media

import java.net.URI
import java.time.Duration
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.HeadObjectRequest
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.model.S3Exception
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest

internal data class S3PhotoConfig(
    val endpoint: URI,
    val bucket: String,
    val region: Region,
    val accessKey: String,
    val secretKey: String,
) {
    companion object {
        private val requiredKeys = listOf(
            "PHOTO_S3_ENDPOINT",
            "PHOTO_S3_BUCKET",
            "PHOTO_S3_REGION",
            "PHOTO_S3_ACCESS_KEY",
            "PHOTO_S3_SECRET_KEY",
        )

        fun fromEnvironment(values: Map<String, String>): S3PhotoConfig? {
            if (requiredKeys.none { it in values }) return null
            check(requiredKeys.all { !values[it].isNullOrBlank() }) {
                "All PHOTO_S3_* settings must be provided together"
            }
            val endpoint = runCatching { URI.create(values.getValue("PHOTO_S3_ENDPOINT")) }
                .getOrElse { throw IllegalStateException("PHOTO_S3_ENDPOINT must be a valid URI") }
            check(
                endpoint.host != null &&
                    (endpoint.scheme == "https" ||
                        (endpoint.scheme == "http" && endpoint.host in setOf("localhost", "127.0.0.1"))) &&
                    endpoint.rawUserInfo == null && endpoint.rawQuery == null && endpoint.rawFragment == null,
            ) {
                "PHOTO_S3_ENDPOINT must use HTTPS or local HTTP without credentials or query parameters"
            }
            return S3PhotoConfig(
                endpoint,
                values.getValue("PHOTO_S3_BUCKET"),
                Region.of(values.getValue("PHOTO_S3_REGION")),
                values.getValue("PHOTO_S3_ACCESS_KEY"),
                values.getValue("PHOTO_S3_SECRET_KEY"),
            )
        }
    }
}

internal class S3PrivatePhotoStore(config: S3PhotoConfig) : PrivatePhotoStore, AutoCloseable {
    private val bucket = config.bucket
    override val signedUrlLifetime: Duration = URL_LIFETIME
    private val credentials = StaticCredentialsProvider.create(
        AwsBasicCredentials.create(config.accessKey, config.secretKey),
    )
    private val service = S3Configuration.builder().pathStyleAccessEnabled(true).build()
    private val presigner = S3Presigner.builder()
        .credentialsProvider(credentials)
        .endpointOverride(config.endpoint)
        .serviceConfiguration(service)
        .region(config.region)
        .build()
    private val client = S3Client.builder()
        .credentialsProvider(credentials)
        .endpointOverride(config.endpoint)
        .serviceConfiguration(service)
        .region(config.region)
        .build()

    override fun presignUpload(key: String, contentType: String, byteSize: Long): SignedUpload {
        val request = PutObjectRequest.builder()
            .bucket(bucket).key(key).contentType(contentType).contentLength(byteSize).build()
        val signed = presigner.presignPutObject(
            PutObjectPresignRequest.builder()
                .signatureDuration(URL_LIFETIME)
                .putObjectRequest(request)
                .build(),
        )
        val headers = signed.signedHeaders()
            .filterKeys { it.lowercase() != "host" }
            .mapKeys { (name, _) -> name.lowercase() }
            .mapValues { (_, values) -> values.single() }
        return SignedUpload(signed.url().toString(), headers)
    }

    override fun metadata(key: String): PhotoMetadata? {
        val response = try {
            client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build())
        } catch (failure: S3Exception) {
            if (failure.statusCode() == 404) return null
            throw failure
        }
        return PhotoMetadata(response.contentType(), response.contentLength())
    }

    override fun presignRead(key: String): String =
        presigner.presignGetObject(
            GetObjectPresignRequest.builder()
                .signatureDuration(URL_LIFETIME)
                .getObjectRequest(GetObjectRequest.builder().bucket(bucket).key(key).build())
                .build(),
        ).url().toString()

    override fun delete(key: String) {
        client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build())
    }

    override fun close() {
        client.close()
        presigner.close()
    }

    private companion object {
        val URL_LIFETIME: Duration = Duration.ofMinutes(5)
    }
}

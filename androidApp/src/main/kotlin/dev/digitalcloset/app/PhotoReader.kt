package dev.digitalcloset.app

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

internal fun readPhoto(stream: InputStream, maxBytes: Int = 10_485_760): ByteArray {
    require(maxBytes > 0)
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = stream.read(buffer, 0, minOf(buffer.size, maxBytes - output.size() + 1))
        if (count == -1) return output.toByteArray()
        if (count == 0) throw IOException("Photo stream made no progress")
        if (output.size() + count > maxBytes) {
            throw IllegalArgumentException("Choose an image under 10 MB")
        }
        output.write(buffer, 0, count)
    }
}

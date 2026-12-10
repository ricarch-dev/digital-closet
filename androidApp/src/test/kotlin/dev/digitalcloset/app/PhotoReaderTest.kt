package dev.digitalcloset.app

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class PhotoReaderTest {
    @Test
    fun readsSmallPhotoWithoutChangingBytes() {
        val bytes = byteArrayOf(1, 2, 3)
        assertContentEquals(bytes, readPhoto(ByteArrayInputStream(bytes), 3))
    }

    @Test
    fun rejectsPhotoOverTheLimit() {
        assertFailsWith<IllegalArgumentException> {
            readPhoto(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)), 3)
        }
    }
}

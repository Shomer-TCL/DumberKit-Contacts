package com.shomer.contacts.helpers

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ContactPhotoInputTest {
    @Test fun streamsValidInputThroughTheExactLimit() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val sink = ByteArrayOutputStream()
        copyContactPhotoInput(ByteArrayInputStream(bytes), sink, limit = 4)
        assertArrayEquals(bytes, sink.toByteArray())
    }

    @Test fun rejectsAnEmptyOrOversizedResultWithoutWritingBeyondTheLimit() {
        assertThrows(IOException::class.java) {
            copyContactPhotoInput(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream(), limit = 4)
        }
        val sink = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            copyContactPhotoInput(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5)), sink, limit = 4)
        }
        assertEquals(4, sink.size())
    }
}

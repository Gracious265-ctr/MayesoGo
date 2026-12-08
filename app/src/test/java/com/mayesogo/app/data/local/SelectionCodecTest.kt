package com.mayesogo.app.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionCodecTest {
    @Test
    fun `empty selection encodes as an empty array`() {
        assertEquals("[]", SelectionCodec.encode(emptySet()))
        assertTrue(SelectionCodec.decode("[]").isEmpty())
        assertTrue(SelectionCodec.decode(null).isEmpty())
        assertTrue(SelectionCodec.decode("not json").isEmpty())
    }

    @Test
    fun `option ids are sorted and duplicates are removed`() {
        val encoded = SelectionCodec.encode(listOf(24L, 21L, 24L, 30L))

        assertEquals("[21,24,30]", encoded)
        assertEquals(listOf(21L, 24L, 30L), SelectionCodec.decode(encoded))
    }
}

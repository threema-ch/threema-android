package ch.threema.app.libthreema.helper

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BatchCursorTest {

    @Test
    fun `nextBatch returns batches in order`() {
        val batchCursor = BatchCursor { batchIndex ->
            when (batchIndex) {
                0 -> listOf("a", "b")
                1 -> listOf("c")
                else -> null
            }
        }

        assertEquals(listOf("a", "b"), batchCursor.nextBatch())
        assertEquals(listOf("c"), batchCursor.nextBatch())
        assertNull(batchCursor.nextBatch())
    }

    @Test
    fun `nextBatch returns null once the source returns null and stays null`() {
        val batchCursor = BatchCursor { batchIndex -> if (batchIndex == 0) listOf("a") else null }

        assertEquals(listOf("a"), batchCursor.nextBatch())
        assertNull(batchCursor.nextBatch())
        assertNull(batchCursor.nextBatch())
    }

    @Test
    fun `nextBatch returns null immediately for an exhausted source`() {
        val batchCursor = BatchCursor<String> { null }

        assertNull(batchCursor.nextBatch())
        assertNull(batchCursor.nextBatch())
    }

    @Test
    fun `nextBatch returns empty batches as is and continues with the next batch index`() {
        val batchCursor = BatchCursor { batchIndex ->
            when (batchIndex) {
                0 -> emptyList()
                1 -> listOf("a")
                else -> null
            }
        }

        assertEquals(emptyList(), batchCursor.nextBatch())
        assertEquals(listOf("a"), batchCursor.nextBatch())
        assertNull(batchCursor.nextBatch())
    }
}

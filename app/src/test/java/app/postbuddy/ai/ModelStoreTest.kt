package app.postbuddy.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelStoreTest {

    private val reserve = ModelStore.SPACE_RESERVE

    @Test
    fun `enough space means nothing is missing`() {
        assertEquals(0L, ModelStore.missingSpace(1_000L, 1_000L + reserve))
        assertEquals(0L, ModelStore.missingSpace(ModelSpec.SIZE_BYTES, 50_000_000_000L))
    }

    @Test
    fun `missing space includes the reserve`() {
        assertEquals(1L, ModelStore.missingSpace(1_000L, 999L + reserve))
        assertEquals(ModelSpec.SIZE_BYTES + reserve, ModelStore.missingSpace(ModelSpec.SIZE_BYTES, 0L))
    }
}

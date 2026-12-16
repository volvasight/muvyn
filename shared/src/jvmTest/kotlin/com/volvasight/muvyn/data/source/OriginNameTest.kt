package com.volvasight.muvyn.data.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OriginNameTest {
    @Test fun addOnCopiesRankWithLossless() {
        assertEquals(3, qualityRank("addon-hifi-box"))
        assertEquals(3, qualityRank("monochrome"))
        assertEquals(3, qualityRank("hifi"))
        assertEquals(2, qualityRank("saavn"))
        assertEquals(0, qualityRank("addon"))
    }

    @Test fun namesInPlainWords() {
        fun name(o: String?, label: (String) -> String? = { null }) = originName(o, "A file on this phone", "Saved on this phone", label)
        assertEquals("Monochrome", name("monochrome"))
        assertEquals("HiFi", name("hifi"))
        assertEquals("Removed add-on", name("addon-gone"))
        assertEquals("A file on this phone", name("local"))
        assertEquals("Saved on this phone", name("saved"))
        assertEquals("Not known yet", name(null))
        val names = mapOf("hifi-box" to "Hi-Fi Box", "lab" to "Lossless Lab")
        val label = { k: String -> addOnLabel(k, names, setOf("hifi-box")) }
        assertEquals("Hi-Fi Box · add-on", name("addon-hifi-box", label))
        assertEquals("Lossless Lab · removed add-on", name("addon-lab", label))
        assertNull(addOnLabel("never", names, emptySet()))
    }
}

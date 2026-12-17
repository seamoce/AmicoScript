package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Test
import java.net.URL

class ModelSourceTest {
    @Test fun onlyHttpsModelHubAndItsCdnAreAllowed() {
        fun allows(url: String) = PinnedHttps.allows(URL(url))
        assertTrue(allows("https://huggingface.co/some/revision/model.bin"))
        assertTrue(allows("https://us.aws.cdn.hf.co/model.bin"))
        assertTrue(allows("https://cdn-lfs.huggingface.co/model.bin"))
        assertFalse(allows("http://huggingface.co/model.bin"))
        assertFalse(allows("https://huggingface.co.example.org/model.bin"))
        assertFalse(allows("https://not-hf.co/model.bin"))
        assertFalse(allows("https://huggingface.co:8443/model.bin"))
        assertFalse(allows("https://other.example@huggingface.co/model.bin"))
    }
}

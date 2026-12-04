package app.resound.transcribe

import org.junit.Assert.assertEquals
import org.junit.Test

class DefaultSource223Test {
    private fun store(saved: MutableMap<String, String>) = TranscribePreferenceStore(
        { k, d -> saved[k] ?: d }, { _, d -> d }, { _, d -> d }, { saved.containsKey(it) },
        { k, v -> saved[k] = v; true }, { _, _ -> true }, { _, _ -> true },
        { _, d -> d }, { _, _ -> }, {}, {}, {})

    @Test fun freshInstallDefaultsToLocalAndRemembers() {
        val saved = mutableMapOf<String, String>()
        assertEquals(TranscribeSource.Local, store(saved).source.value)
        assertEquals("Local", saved["source"])
    }

    @Test fun legacySourcesMigrateToLocal() {
        for (old in listOf("Doubao", "OfficialCloud")) {
            val saved = mutableMapOf("source" to old)
            assertEquals(TranscribeSource.Local, store(saved).source.value)
            assertEquals("Local", saved["source"])
        }
        assertEquals(TranscribeSource.Local, store(mutableMapOf("encryptedKey" to "legacy")).source.value)
    }

    @Test fun savedChoiceWins() {
        assertEquals(TranscribeSource.Custom, store(mutableMapOf("source" to "Custom")).source.value)
    }
}

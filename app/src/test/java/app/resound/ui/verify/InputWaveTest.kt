package app.resound.ui.verify

import app.resound.audio.CaptureHealth
import app.resound.capture.PhoneMicGate
import app.resound.capture.WatchdogEvent
import app.resound.capture.WatchdogEventType
import app.resound.audio.StreamingVad
import app.resound.audio.VadSensitivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputWaveTest {
    @Test fun silentAndDisabledMicAreNotGroupedAsContention() {
        val events = listOf(
            WatchdogEvent(4, WatchdogEventType.MicReleased),
            WatchdogEvent(3, WatchdogEventType.MicBusy, PhoneMicGate.DETAIL),
            WatchdogEvent(2, WatchdogEventType.MicBusy, "${CaptureHealth.ZERO_PCM}，第 1 次重开"),
            WatchdogEvent(1, WatchdogEventType.MicBusy),
        )
        assertEquals(events, compactEvents(events))
    }

    @Test fun tapIsVisibleEvenWhenDetectorRejectsItAsSpeech() {
        val vad = StreamingVad(VadSensitivity.DEFAULT) { _, _ -> 0f }
        val frames = mutableListOf<Float>()
        val input = ShortArray(512 * 3)
        input[520] = 25000
        vad.accept(input) { _, speech, rms ->
            assertFalse(speech)
            frames += waveHeight(rms, active = true)
        }
        assertEquals(3, frames.size)
        assertEquals(0f, frames.first())
        assertTrue(frames[1] > 0f)
        assertEquals(0f, frames.last())
    }

    @Test fun pausedInputIsFlatAndLouderSoundProducesTallerBars() {
        assertEquals(0f, waveHeight(0.8f, active = false))
        assertEquals(0f, waveHeight(0.0005f, active = true))
        assertTrue(waveHeight(0.2f, true) > waveHeight(0.01f, true))
    }
}

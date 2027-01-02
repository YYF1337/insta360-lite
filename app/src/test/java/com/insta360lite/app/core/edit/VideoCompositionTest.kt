package com.insta360lite.app.core.edit

import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@androidx.annotation.OptIn(UnstableApi::class)
class VideoCompositionTest {
    // Inspect the actual Media3 graph before starting a hardware encoder.
    private fun composition(vararg clips: EditClip): Composition {
        val build = VideoEditEngine::class.java.getDeclaredMethod(
            "buildComposition", EditProject::class.java, ExportWatermark::class.java,
        ).apply { isAccessible = true }
        return build.invoke(VideoEditEngine, EditProject(clips = clips.toList()), null) as Composition
    }

    private val source = EditClip(
        "first", "file:///clip.mp4", "clip", durationMs = 3370,
        trimStartMs = 520, speed = 1.25f, muted = true,
    )

    @Test fun mutedToAudibleTransitionDoesNotWaitForAudioToProduceVideoTimestamps() {
        val graph = composition(source, source.duplicate().copy(muted = false))
        val (silent, audible) = graph.sequences.single().editedMediaItems
        assertTrue(graph.forceAudioTrack)
        assertTrue(silent.removeAudio)
        assertFalse(audible.removeAudio)
        assertTrue(silent.effects.audioProcessors.isEmpty())
        val audio = audible.effects.audioProcessors.single()
        assertTrue(audio is SonicAudioProcessor)
        val lengthUs = source.lengthMs * 1000L
        assertEquals(2_280_000L, audio.getDurationAfterProcessorApplied(lengthUs))
        for (item in listOf(silent, audible)) {
            assertEquals(3_370_000L, item.durationUs)
            assertEquals(520L, item.mediaItem.clippingConfiguration.startPositionMs)
            val speed = item.effects.videoEffects.filterIsInstance<SpeedChangeEffect>().single()
            assertEquals(2_280_000L, speed.getDurationAfterEffectApplied(lengthUs))
        }
    }

    @Test fun slowSilentAndNormalClipsDoNotInsertAnUnnecessaryAudioTrack() {
        val graph = composition(source.copy(speed = .5f), source.duplicate().copy(speed = 1f))
        val (slow, normal) = graph.sequences.single().editedMediaItems
        assertFalse(graph.forceAudioTrack)
        assertTrue(slow.effects.audioProcessors.isEmpty())
        assertTrue(normal.effects.audioProcessors.isEmpty())
        assertTrue(normal.effects.videoEffects.none { it is SpeedChangeEffect })
        val video = slow.effects.videoEffects.filterIsInstance<SpeedChangeEffect>().single()
        assertEquals(5_700_000L, video.getDurationAfterEffectApplied(source.lengthMs * 1000L))
    }
}

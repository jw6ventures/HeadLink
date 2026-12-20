package com.jw6ventures.headlink

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.tts.TextToSpeech
import java.io.File
import java.io.IOException

/**
 * Prepared audio for just the current maneuver and its route announcements, and the silent
 * warm-up render before the assistant speaks. Main thread only. One speculative synthesis
 * at a time, on the same voice as live speech. Never plays by itself.
 */
internal class GuidanceAudio {
    private class Clip {
        var player: MediaPlayer? = null
        var prepared = false
    }

    private class Render(val id: String, val prompt: VoicePrompt, val file: ParcelFileDescriptor)

    private var upcoming = emptyList<VoicePrompt>()
    private val clips = HashMap<VoicePrompt, Clip>()
    private var rendering: Render? = null
    private var warming: Pair<String, ParcelFileDescriptor>? = null
    private var nextId = 0L

    /** Releases stale clips and tells the caller whether to stop an obsolete synthesis. */
    fun update(prompts: List<VoicePrompt>): Boolean {
        if (upcoming == prompts) return false
        upcoming = prompts
        val obsolete = rendering?.prompt?.let { it !in prompts } == true
        if (obsolete) cancelRender()
        val entries = clips.entries.iterator()
        while (entries.hasNext()) {
            val (prompt, clip) = entries.next()
            if (prompt !in prompts) {
                clip.player?.release()
                entries.remove()
            }
        }
        return obsolete
    }

    fun prefetch(engine: TextToSpeech, context: Context) {
        if (rendering != null || warming != null) return
        for (prompt in upcoming) {
            if (prompt in clips) continue
            // Failed requests stay marked until the prompt changes, not retried on every fix.
            clips[prompt] = Clip()
            val file = openAudio(context.cacheDir) ?: continue
            val id = "guide-render-${++nextId}"
            if (engine.synthesizeToFile(prompt.text, Bundle.EMPTY, file, id) == TextToSpeech.SUCCESS) {
                rendering = Render(id, prompt, file)
                return
            }
            file.close()
        }
    }

    /**
     * Renders [WARM_TEXT] to an unlinked file and throws it away, so the engine has loaded
     * its voice (or reached its server) before the assistant's next sentence. Skipped while
     * any render is under way: the engine is busy, so already warm.
     */
    fun warm(engine: TextToSpeech, context: Context): Boolean {
        if (rendering != null || warming != null) return false
        val file = openAudio(context.cacheDir) ?: return false
        val id = "warm-${++nextId}"
        if (engine.synthesizeToFile(WARM_TEXT, Bundle.EMPTY, file, id) != TextToSpeech.SUCCESS) {
            file.close()
            return false
        }
        warming = id to file
        return true
    }

    /** Forgets a synthesis that is about to be flushed by foreground speech. */
    fun cancelRender(): Boolean {
        val warm = warming?.also { it.second.close() }
        warming = null
        val work = rendering ?: return warm != null
        rendering = null
        clips.remove(work.prompt)
        work.file.close()
        return true
    }

    fun rendered(id: String, end: SpeechEnd, attributes: AudioAttributes): Boolean {
        warming?.takeIf { it.first == id }?.let { (_, file) ->
            warming = null
            file.close()
            return true
        }
        val work = rendering?.takeIf { it.id == id } ?: return false
        rendering = null
        work.file.use { file ->
            if (end == SpeechEnd.COMPLETED) prepare(clips.getValue(work.prompt), file, attributes)
        }
        return true
    }

    /** Transfers a player only for an exact, fully prepared match; never waits for a render. */
    fun take(prompt: GuidePrompt): MediaPlayer? {
        val key = upcoming.firstOrNull { it.stage.label == prompt.stage && it.text == prompt.text } ?: return null
        val clip = clips[key]?.takeIf { it.prepared } ?: return null
        clips.remove(key)
        return clip.player
    }

    private fun prepare(clip: Clip, file: ParcelFileDescriptor, attributes: AudioAttributes) {
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(attributes)
            player.setDataSource(file.fileDescriptor)
            player.setOnPreparedListener { clip.prepared = true }
            player.setOnErrorListener { _, _, _ ->
                clip.player = null
                clip.prepared = false
                player.release()
                true
            }
            clip.player = player
            player.prepareAsync()
        } catch (_: IOException) {
            clip.player = null
            player.release()
        } catch (_: IllegalArgumentException) {
            clip.player = null
            player.release()
        }
    }

    private fun openAudio(cacheDir: File): ParcelFileDescriptor? = try {
        val path = File.createTempFile("guide-", ".wav", cacheDir)
        try {
            ParcelFileDescriptor.open(path, ParcelFileDescriptor.MODE_READ_WRITE).let { file ->
                // No named file containing speech survives a crash or projection end.
                if (path.delete()) file else {
                    file.close()
                    null
                }
            }
        } finally {
            path.delete()
        }
    } catch (_: IOException) {
        null
    }

    private companion object {
        /** Short, and a word the assistant says, so the voice's common sounds are loaded. */
        const val WARM_TEXT = "Okay."
    }
}

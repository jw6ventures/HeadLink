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
 * Prepared audio for just the current maneuver and its route announcements. Main thread only.
 * One speculative synthesis at a time, on the same voice as live speech. Never plays by itself.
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
        if (rendering != null) return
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

    /** Forgets a synthesis that is about to be flushed by foreground speech. */
    fun cancelRender(): Boolean {
        val work = rendering ?: return false
        rendering = null
        clips.remove(work.prompt)
        work.file.close()
        return true
    }

    fun rendered(id: String, end: SpeechEnd, attributes: AudioAttributes): Boolean {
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
}

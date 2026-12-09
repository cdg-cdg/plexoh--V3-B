package com.cdgapp.plexoh.data.sniffer

import com.cdgapp.plexoh.domain.model.AudioQualityFormat
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.VideoQualityOption
import java.util.Locale

internal object MediaOptionFactory {

    fun defaultAudioOptions(seed: Int = 1): List<MediaFormatOption> {
        val factor = 1.0 + (seed % 3) * 0.15
        return listOf(
            audioOption(AudioQualityFormat.MP3, (8.4 * factor)),
            audioOption(AudioQualityFormat.M4A, (6.8 * factor)),
            audioOption(AudioQualityFormat.AAC, (6.5 * factor)),
            audioOption(AudioQualityFormat.FLAC, (28.5 * factor)),
            audioOption(AudioQualityFormat.WAV, (42.0 * factor))
        )
    }

    fun defaultVideoOptions(seed: Int = 1): List<MediaFormatOption> {
        val factor = 1.0 + (seed % 3) * 0.2
        return listOf(
            videoOption(VideoQualityOption.P1080, (118.6 * factor), requiresMuxing = true),
            videoOption(VideoQualityOption.P840, (68.2 * factor), requiresMuxing = true),
            videoOption(VideoQualityOption.P720, (44.8 * factor), requiresMuxing = false)
        )
    }

    fun bestVideoOption(): MediaFormatOption = MediaFormatOption(
        id = "video_best",
        label = "Mejor calidad disponible",
        extension = "mp4",
        category = MediaCategory.VIDEO,
        resolution = null,
        estimatedSizeBytes = 0L,
        estimatedSizeLabel = "Se calculará al descargar",
        requiresMuxing = true
    )

    private fun audioOption(format: AudioQualityFormat, sizeMb: Double): MediaFormatOption {
        val bytes = (sizeMb * 1024 * 1024).toLong()
        return MediaFormatOption(
            id = "audio_${format.extension}",
            label = "${format.label} (${format.bitrateHint})",
            extension = format.extension,
            category = MediaCategory.AUDIO,
            resolution = format.bitrateHint,
            estimatedSizeBytes = bytes,
            estimatedSizeLabel = formatMb(sizeMb),
            requiresMuxing = false
        )
    }

    private fun videoOption(
        quality: VideoQualityOption,
        sizeMb: Double,
        requiresMuxing: Boolean
    ): MediaFormatOption {
        val bytes = (sizeMb * 1024 * 1024).toLong()
        return MediaFormatOption(
            id = "video_${quality.label}",
            label = "${quality.label} ${quality.container.uppercase()}",
            extension = quality.container,
            category = MediaCategory.VIDEO,
            resolution = quality.label,
            estimatedSizeBytes = bytes,
            estimatedSizeLabel = formatMb(sizeMb),
            requiresMuxing = requiresMuxing
        )
    }

    private fun formatMb(mb: Double): String = String.format(Locale.US, "~%.1f MB", mb)
}

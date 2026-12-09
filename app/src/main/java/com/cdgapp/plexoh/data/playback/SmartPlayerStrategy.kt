package com.cdgapp.plexoh.data.playback

import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.VideoPlayerEngine

object SmartPlayerStrategy {
    fun decideEngine(
        item: LibraryItem,
        preference: VideoPlayerEngine
    ): VideoPlayerEngine {
        if (preference != VideoPlayerEngine.AUTO) return preference

        val path = item.filePath.lowercase()
        val url = item.sourceUrl.lowercase()

        // 1. Prioridad LibVLC: Formatos pesados o codecs complejos conocidos por fallar en Media3
        if (path.endsWith(".mkv") || path.endsWith(".avi") || path.endsWith(".flv") || 
            path.endsWith(".ts") || path.endsWith(".vob") || path.endsWith(".3gp")) {
            return VideoPlayerEngine.LIBVLC
        }

        // 2. Prioridad LibVLC: Streams de red externos (no YouTube) que suelen requerir buffers agresivos
        if ((url.startsWith("http") || url.startsWith("rtmp") || url.startsWith("rtsp")) && 
            !url.contains("googlevideo.com") && !url.contains("manifest")) {
            return VideoPlayerEngine.LIBVLC
        }

        // 3. Prioridad Media3: YouTube, Shorts y archivos MP4/WebM locales (Máxima eficiencia de batería)
        return VideoPlayerEngine.MEDIA3
    }
}

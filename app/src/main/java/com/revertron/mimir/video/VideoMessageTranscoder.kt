package com.revertron.mimir.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodecInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.Effects
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File

/**
 * Square-crops and recompresses a recorded video-message take.
 *
 * Center-crops the (rectangular) capture to a square and scales it to
 * [SIZE]x[SIZE], re-encoding video (H.264) and audio (AAC) to keep the
 * on-the-wire size small for the P2P network. Must be called on the main thread —
 * media3 Transformer requires a Looper.
 *
 * [AUDIO_BITRATE] is honoured: `DefaultEncoderFactory` writes it straight to the
 * encoder's `MediaFormat`, and real takes measure within 1% of it.
 *
 * [VIDEO_BITRATE] is only honoured **above a floor proportional to
 * `width * height * frameRate`** — `DefaultEncoderFactory` clamps the request up
 * into the encoder's supported range (`Range.clamp`), so below that floor this
 * constant does nothing at all. Verified by reading the encoder's actual
 * `coded.bitrate.value`:
 *
 *   480²: request 500_000   -> encoder configured 691_200    (clamped up)
 *   480²: request 2_000_000 -> encoder configured 2_000_000  (honoured)
 *   320²: request 500_000   -> encoder configured 500_000    (honoured)
 *
 * The floor is device-specific: on real hardware 480²@30fps floors around
 * ~965 kbps, so requesting 500_000 and 200_000 both produced ~952 kbps output —
 * a 0.24% spread across a 2.5x swing in the request. `setEnableFallback(false)`
 * does not help either; both branches of that flag read the same resolved
 * settings. Don't re-litigate this by tuning the constant alone.
 *
 * Hence [SIZE] and [VideoMessageRecorder.CAPTURE_FPS] are the levers that
 * actually move a take's size, and they are chosen together: 480²@30fps cost
 * ~0.15 MB/s, so the 60 s maximum landed near 9 MB and blew past the receiver's
 * default 5 MiB auto-download cap. 384²@24fps drops the floor ~49% (0.64 * 0.8),
 * putting the 60 s worst case near 4.8 MB — inside the cap, so long takes arrive
 * without a tap.
 */
object VideoMessageTranscoder {

    private const val TAG = "VideoMsgTranscoder"
    const val SIZE = 384
    const val VIDEO_BITRATE = 350_000
    const val AUDIO_BITRATE = 64_000

    // Black-intro probe tuning. Front-camera takes open with a few dark frames
    // while the sensor warms up; we scan from the start in STEP_MS steps up to
    // MAX_PROBE_MS and treat a frame as black when its mean luma (0..255) is
    // below BLACK_LUMA_THRESHOLD.
    private const val STEP_MS = 66L
    private const val MAX_PROBE_MS = 1200L
    private const val BLACK_LUMA_THRESHOLD = 18

    /**
     * @return the running [Transformer] so the caller can [Transformer.cancel]
     *   it if the screen goes away mid-transcode.
     */
    @androidx.annotation.OptIn(markerClass = [UnstableApi::class])
    fun transcode(
        context: Context,
        input: File,
        output: File,
        startMs: Long,
        onSuccess: (File) -> Unit,
        onError: (String) -> Unit,
    ): Transformer {
        // When startMs > 0, clip off the leading black frames. The re-encode
        // below produces a fresh keyframe at the clip start, so the output (and
        // its frame-0 poster) begins on real content; audio is clipped in sync.
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.fromFile(input))
            .apply {
                if (startMs > 0) {
                    setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(startMs)
                            .build()
                    )
                }
            }
            .build()
        val presentation = Presentation.createForWidthAndHeight(
            SIZE, SIZE, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
        )
        val edited = EditedMediaItem.Builder(mediaItem)
            .setEffects(Effects(/* audioProcessors = */ emptyList(), /* videoEffects = */ listOf<Effect>(presentation)))
            .build()

        // Pin a widely-decodable H.264 profile/level. Left unconstrained, some
        // hardware encoders tag the 480² clip as High@L6.0, which weaker decoders
        // (e.g. the emulator's MediaMetadataRetriever) refuse to extract a poster
        // frame from — the receiver then shows a black tile. Baseline@L4 matches
        // what every decoder we've seen can read; DefaultEncoderFactory falls back
        // automatically if an encoder doesn't support the request.
        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(VIDEO_BITRATE)
                    .setEncodingProfileLevel(
                        MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
                        MediaCodecInfo.CodecProfileLevel.AVCLevel4
                    )
                    .build()
            )
            // Left unpinned, the audio track uses whatever the encoder defaults
            // to, so a take's total size isn't predictable from VIDEO_BITRATE
            // alone — and a 60 s take could drift over the receiver's
            // auto-download cap, silently falling back to a download button.
            .setRequestedAudioEncoderSettings(
                AudioEncoderSettings.Builder()
                    .setBitrate(AUDIO_BITRATE)
                    .build()
            )
            .build()

        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoderFactory)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    onSuccess(output)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    Log.e(TAG, "Transcode failed", exportException)
                    onError(exportException.message ?: "transcode failed")
                }
            })
            .build()

        transformer.start(edited, output.absolutePath)
        return transformer
    }

    /**
     * Probes [file] for the timestamp (ms) of the first non-black frame, scanning
     * from the start in [STEP_MS] steps up to [MAX_PROBE_MS]. Lets the transcoder
     * clip off the dark sensor warm-up frames so the clip starts on real content.
     *
     * Returns 0 when no non-black frame is found within the probe window (e.g. a
     * genuinely dark clip) or on any failure — i.e. "don't trim". May be slow
     * (decodes a handful of frames), so call it off the main thread.
     */
    fun firstNonBlackFrameMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            var t = 0L
            while (t <= MAX_PROBE_MS) {
                // OPTION_CLOSEST (not _SYNC): decode the actual frame near t. Sync
                // would keep returning the same first keyframe, which is the black one.
                val frame = retriever.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                if (frame != null) {
                    val black = isMostlyBlack(frame)
                    frame.recycle()
                    if (!black) return t
                }
                t += STEP_MS
            }
        } catch (e: Exception) {
            Log.w(TAG, "Black-frame probe failed: ${e.message}")
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
        return 0L
    }

    private fun isMostlyBlack(frame: Bitmap): Boolean {
        val small = Bitmap.createScaledBitmap(frame, 16, 16, true)
        val pixels = IntArray(16 * 16)
        small.getPixels(pixels, 0, 16, 0, 0, 16, 16)
        if (small != frame) small.recycle()
        var sum = 0L
        for (p in pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            sum += (r * 30 + g * 59 + b * 11) / 100
        }
        return sum / pixels.size < BLACK_LUMA_THRESHOLD
    }
}

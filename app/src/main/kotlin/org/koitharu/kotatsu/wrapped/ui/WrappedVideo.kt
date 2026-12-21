package org.koitharu.kotatsu.wrapped.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.view.Surface
import java.io.File

/**
 * Writes what the story shows into an MP4. Every frame handed to [write] is drawn on the input
 * surface of an H.264 encoder, and the encoded frames go to a muxer. A frame carries the time it
 * was drawn at, so a slow phone gives fewer frames per second but never a video that plays too
 * fast. There is no sound.
 */
internal class WrappedRecorder(private val file: File, val width: Int, val height: Int) {

	private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
	private val muxer: MediaMuxer
	private val info = MediaCodec.BufferInfo()
	private val target = Rect(0, 0, width, height)
	private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
	private lateinit var surface: Surface
	private var track = -1
	private var firstUs = -1L
	private var open = true

	init {
		try {
			val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
				setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
				setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
				setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
				setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
			}
			codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
			surface = codec.createInputSurface()
			codec.start()
		} catch (e: Throwable) {
			codec.release()
			throw e
		}
		muxer = try {
			MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
		} catch (e: Throwable) {
			runCatching { codec.stop() }
			codec.release()
			surface.release()
			throw e
		}
	}

	/** Draws one picture of the story as the next frame. */
	fun write(bitmap: Bitmap) {
		val canvas = surface.lockHardwareCanvas()
		try {
			canvas.drawBitmap(bitmap, null, target, paint)
		} finally {
			surface.unlockCanvasAndPost(canvas)
		}
		drain(end = false)
	}

	/** Ends the video and closes the file. */
	fun finish() {
		if (!open) return
		open = false
		try {
			codec.signalEndOfInputStream()
			drain(end = true)
			check(track >= 0) { "The encoder produced no frames" }
			muxer.stop()
		} finally {
			release()
		}
	}

	/** Gives up: closes everything and deletes the half-written file. */
	fun abort() {
		if (!open) return
		open = false
		release()
		file.delete()
	}

	private fun release() {
		runCatching { codec.stop() }
		runCatching { codec.release() }
		runCatching { muxer.release() }
		runCatching { surface.release() }
	}

	private fun drain(end: Boolean) {
		val deadline = SystemClock.elapsedRealtime() + DRAIN_LIMIT_MS
		while (true) {
			val index = codec.dequeueOutputBuffer(info, if (end) TIMEOUT_US else 0L)
			when {
				index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
					if (!end) return
					check(SystemClock.elapsedRealtime() < deadline) { "The encoder did not finish" }
				}

				index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
					track = muxer.addTrack(codec.outputFormat)
					muxer.start()
				}

				index >= 0 -> {
					val buffer = codec.getOutputBuffer(index)
					val config = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
					if (buffer != null && info.size > 0 && !config && track >= 0) {
						if (firstUs < 0L) firstUs = info.presentationTimeUs
						info.presentationTimeUs -= firstUs
						buffer.position(info.offset)
						buffer.limit(info.offset + info.size)
						muxer.writeSampleData(track, buffer, info)
					}
					codec.releaseOutputBuffer(index, false)
					if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
				}
			}
		}
	}

	companion object {
		private const val FPS = 30
		private const val BIT_RATE = 10_000_000
		private const val TIMEOUT_US = 10_000L
		private const val DRAIN_LIMIT_MS = 8_000L

		/**
		 * The size of the video for a story that is [width] by [height] pixels on screen: no more
		 * than 1080 wide and 1920 tall, and a multiple of 16 each way, which every encoder takes.
		 */
		fun fit(width: Int, height: Int): Pair<Int, Int> {
			val scale = minOf(1f, 1080f / width, 1920f / height)
			val w = ((width * scale).toInt() / 16 * 16).coerceAtLeast(16)
			val h = ((height * scale).toInt() / 16 * 16).coerceAtLeast(16)
			return w to h
		}
	}
}

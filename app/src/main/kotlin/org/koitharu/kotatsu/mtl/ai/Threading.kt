package org.koitharu.kotatsu.mtl.ai

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory

/** How many CPU threads the TFLite interpreters may use. */
enum class ThreadMode { HIGH, MEDIUM, LOW, OFF }

/**
 * Thread counts for the on-device models.
 *
 * Mobile inference stops scaling past a handful of threads, and phones with
 * big.LITTLE cores can even slow down when every little core joins in, so the
 * high setting is capped. The labels carry the real number for this device, so
 * "High · 6 cores" on an eight-core phone and "High · 4 cores" on a quad are
 * not a surprise.
 */
object Threading {

    const val MAX_THREADS = 6

    val cores: Int get() = Runtime.getRuntime().availableProcessors()

    fun threadsFor(mode: ThreadMode, cores: Int = this.cores): Int {
        val cap = cores.coerceIn(1, MAX_THREADS)
        return when (mode) {
            ThreadMode.HIGH -> cap
            // Round two thirds, never below 2 unless the device cannot do it.
            ThreadMode.MEDIUM -> maxOf(2, (cap * 2 + 1) / 3).coerceAtMost(cap)
            ThreadMode.LOW -> maxOf(2, cap / 3).coerceAtMost(cap)
            ThreadMode.OFF -> 1
        }
    }

    fun label(mode: ThreadMode, cores: Int = this.cores): String {
        val count = threadsFor(mode, cores)
        val unit = if (count == 1) "core" else "cores"
        return when (mode) {
            ThreadMode.HIGH -> "High · $count $unit"
            ThreadMode.MEDIUM -> "Medium · $count $unit"
            ThreadMode.LOW -> "Low · $count $unit"
            ThreadMode.OFF -> "Off · 1 core"
        }
    }

    /**
     * A thread factory whose threads run at Android's display nice level.
     *
     * The pipeline is started by the user and is the only thing that app is
     * doing, but a backgrounded process is scheduled behind the foreground
     * app's. Raising the pool's nice value keeps the Kotlin half of a stage -
     * decoding, letterboxing, box math, mask building - from losing the CPU to
     * whatever else is runnable. Android allows this for an app's own threads;
     * it is still below the audio and system threads.
     */
    fun priorityFactory(name: String): ThreadFactory = ThreadFactory { runnable ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY)
            runnable.run()
        }, name)
    }

    /**
     * The dispatcher the pipeline's CPU work runs on, at [priorityFactory]'s
     * nice level. A fixed pool, not [kotlinx.coroutines.Dispatchers.Default]:
     * the shared pool's threads keep the default priority, which is what made
     * a background run slower than the same run on screen.
     */
    val cpu: CoroutineDispatcher by lazy {
        val count = maxOf(2, minOf(cores, 4))
        Executors.newFixedThreadPool(count, priorityFactory("lemon-cpu"))
            .asCoroutineDispatcher()
    }
}

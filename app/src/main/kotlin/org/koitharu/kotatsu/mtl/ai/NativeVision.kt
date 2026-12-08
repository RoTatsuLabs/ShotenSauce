package org.koitharu.kotatsu.mtl.ai

import org.koitharu.kotatsu.core.util.NativeLib

/** The pixel loops of line detection in native code; null means "use the Kotlin path". */
object NativeVision {

    /** Resamples ARGB pixels to the detector's input size as three normalized planes. */
    fun scaleToTensor(
        pixels: IntArray,
        sourceWidth: Int,
        sourceHeight: Int,
        width: Int,
        height: Int,
        mean: FloatArray,
        std: FloatArray,
    ): FloatArray? = guarded { preprocess(pixels, sourceWidth, sourceHeight, width, height, mean, std) }

    /** Thresholds a probability map into blobs: `[minX, minY, maxX, maxY]` per blob. */
    fun findBlobs(
        map: FloatArray,
        width: Int,
        height: Int,
        threshold: Float,
        minCells: Int,
        boxScore: Float,
        minSide: Int,
    ): IntArray? = guarded { components(map, width, height, threshold, minCells, boxScore, minSide) }

    private inline fun <T> guarded(block: () -> T?): T? =
        if (NativeLib.isLoaded) {
            try {
                block()
            } catch (_: UnsatisfiedLinkError) {
                null
            }
        } else {
            null
        }

    @JvmStatic
    private external fun preprocess(
        pixels: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        mean: FloatArray,
        std: FloatArray,
    ): FloatArray?

    @JvmStatic
    private external fun components(
        map: FloatArray,
        width: Int,
        height: Int,
        threshold: Float,
        minCells: Int,
        boxScore: Float,
        minSide: Int,
    ): IntArray?
}

package com.uran.tashtari.camera

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.roundToInt

/** Anything that turns a camera frame into normalized candidates. */
interface CandidateDetector : AutoCloseable {
    fun detect(frame: Bitmap): List<DotCandidate>
    override fun close() {}
}

/** The old classical black-dot detector, kept as a fallback. */
class ClassicCandidateDetector(
    private val workWidth: Int = 240,
    private val detector: DotDetector = DotDetector()
) : CandidateDetector {
    override fun detect(frame: Bitmap): List<DotCandidate> {
        val ww = workWidth
        val wh = max(8, (frame.height * ww.toFloat() / frame.width).roundToInt())
        val small = Bitmap.createScaledBitmap(frame, ww, wh, true)
        val px = IntArray(ww * wh)
        small.getPixels(px, 0, ww, 0, 0, ww, wh)
        if (small !== frame) small.recycle()
        return detector.detect(px, ww, wh)
    }
}
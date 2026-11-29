package com.uran.tashtari.camera

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/** YOLO11n "cap" detector (ONNX, 416x416). Output is [1, 4+nc, N]: cx, cy, w, h, class scores. */
class YoloCapDetector(
    context: Context,
    modelAsset: String = "best.onnx",
    private val inputSize: Int = 416,
    private val confThreshold: Float = 0.25f,
    private val iouThreshold: Float = 0.45f,
    private val maxCandidates: Int = 5
) : CandidateDetector {

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputName: String
    private val letterbox = Bitmap.createBitmap(inputSize, inputSize, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(letterbox)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pixels = IntArray(inputSize * inputSize)
    private val input = ByteBuffer.allocateDirect(4 * 3 * inputSize * inputSize)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()

    init {
        val bytes = context.assets.open(modelAsset).use { it.readBytes() }
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
        session = env.createSession(bytes, options)
        inputName = session.inputNames.first()
    }

    @Synchronized
    override fun detect(frame: Bitmap): List<DotCandidate> {
        val fw = frame.width
        val fh = frame.height
        if (fw <= 0 || fh <= 0) return emptyList()

        // Letterbox like Ultralytics: keep aspect ratio, pad with gray 114.
        val scale = min(inputSize.toFloat() / fw, inputSize.toFloat() / fh)
        val nw = max(1, (fw * scale).toInt())
        val nh = max(1, (fh * scale).toInt())
        val padX = (inputSize - nw) / 2f
        val padY = (inputSize - nh) / 2f
        canvas.drawColor(Color.rgb(114, 114, 114))
        canvas.drawBitmap(frame, null, RectF(padX, padY, padX + nw, padY + nh), paint)
        letterbox.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)

        val plane = inputSize * inputSize
        for (i in 0 until plane) {
            val p = pixels[i]
            input.put(i, ((p shr 16) and 0xFF) / 255f)
            input.put(plane + i, ((p shr 8) and 0xFF) / 255f)
            input.put(2 * plane + i, (p and 0xFF) / 255f)
        }
        input.rewind()

        val shape = longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong())
        return OnnxTensor.createTensor(env, input, shape).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val out = (result[0].value as Array<Array<FloatArray>>)[0]
                decode(out, scale, padX, padY, fw, fh)
            }
        }
    }

    private fun decode(
        raw: Array<FloatArray>, scale: Float, padX: Float, padY: Float, fw: Int, fh: Int
    ): List<DotCandidate> {
        // Normal layout is [4+nc][N]. Handle [N][4+nc] too.
        val out = if (raw.size > raw[0].size) transpose(raw) else raw
        require(out.size >= 5) { "Unexpected model output: ${out.size} rows" }
        val n = out[0].size

        val boxes = ArrayList<FloatArray>()   // x1, y1, x2, y2, conf (in 416 space)
        for (i in 0 until n) {
            var conf = 0f
            for (c in 4 until out.size) conf = max(conf, out[c][i])
            if (conf < confThreshold) continue
            val cx = out[0][i]; val cy = out[1][i]; val w = out[2][i]; val h = out[3][i]
            boxes.add(floatArrayOf(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f, conf))
        }
        boxes.sortByDescending { it[4] }

        val kept = ArrayList<FloatArray>()
        for (b in boxes) {
            if (kept.size >= maxCandidates) break
            if (kept.none { iou(it, b) > iouThreshold }) kept.add(b)
        }

        return kept.map { b ->
            val x1 = ((b[0] - padX) / scale).coerceIn(0f, fw.toFloat())
            val y1 = ((b[1] - padY) / scale).coerceIn(0f, fh.toFloat())
            val x2 = ((b[2] - padX) / scale).coerceIn(0f, fw.toFloat())
            val y2 = ((b[3] - padY) / scale).coerceIn(0f, fh.toFloat())
            val bw = x2 - x1
            val bh = y2 - y1
            DotCandidate(
                cx = ((x1 + x2) / 2f) / fw,
                cy = ((y1 + y2) / 2f) / fh,
                radius = ((bw + bh) / 4f) / fw,        // fraction of frame width
                confidence = b[4].coerceIn(0f, 1f),
                whiteRing = 1f,
                areaFrac = (bw * bh) / (fw.toFloat() * fh)
            )
        }
    }

    private fun transpose(m: Array<FloatArray>): Array<FloatArray> =
        Array(m[0].size) { c -> FloatArray(m.size) { r -> m[r][c] } }

    private fun iou(a: FloatArray, b: FloatArray): Float {
        val ix = max(0f, min(a[2], b[2]) - max(a[0], b[0]))
        val iy = max(0f, min(a[3], b[3]) - max(a[1], b[1]))
        val inter = ix * iy
        val union = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter
        return if (union <= 0f) 0f else inter / union
    }

    @Synchronized
    override fun close() {
        session.close()
        letterbox.recycle()
    }
}
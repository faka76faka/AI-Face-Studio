package com.example.aifacestudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.google.mlkit.vision.face.Face
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Local FRAN face re-aging. The model predicts an RGB residual for a 512x512
 * face crop; a soft oval mask keeps the change inside the facial region.
 */
internal class FaceAgeProcessor(context: Context) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val sessionOptions = OrtSession.SessionOptions()
    private val session: OrtSession
    private val inputName: String

    init {
        val modelFile = File(context.filesDir, "face_reaging.onnx")
        if (!modelFile.exists() || modelFile.length() != MODEL_BYTES) {
            context.assets.open("face_reaging.onnx").use { input ->
                modelFile.outputStream().use { output -> input.copyTo(output) }
            }
            check(modelFile.length() == MODEL_BYTES) { "Файл модели возраста повреждён" }
        }

        sessionOptions.setIntraOpNumThreads(max(1, min(4, Runtime.getRuntime().availableProcessors())))
        sessionOptions.setInterOpNumThreads(1)
        sessionOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        session = environment.createSession(modelFile.absolutePath, sessionOptions)
        inputName = session.inputNames.first()
    }

    fun apply(
        source: Bitmap,
        face: Face,
        sourceAge: Int,
        targetAge: Int,
        strength: Float
    ): Bitmap {
        if (sourceAge == targetAge) return source
        val bounds = face.boundingBox
        if (bounds.width() < 16 || bounds.height() < 16) return source

        val maxSide = min(source.width, source.height)
        val side = min(max(bounds.width(), bounds.height()) * 1.55f, maxSide.toFloat())
            .toInt().coerceAtLeast(1)
        if (side < 32) return source

        val centerX = (bounds.left + bounds.right) * 0.5f
        val centerY = (bounds.top + bounds.bottom) * 0.5f
        val left = (centerX - side * 0.5f).toInt().coerceIn(0, source.width - side)
        val top = (centerY - side * 0.5f).toInt().coerceIn(0, source.height - side)

        val crop = Bitmap.createBitmap(source, left, top, side, side)
        var resized: Bitmap? = null
        var agedSmall: Bitmap? = null
        var agedCrop: Bitmap? = null
        try {
            resized = Bitmap.createScaledBitmap(crop, SIZE, SIZE, true)
            val pixels = IntArray(PIXELS)
            resized.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)

            val input = FloatArray(5 * PIXELS)
            val sourceAgeValue = sourceAge.coerceIn(1, 100) / 100f
            val targetAgeValue = targetAge.coerceIn(1, 100) / 100f
            for (i in 0 until PIXELS) {
                val color = pixels[i]
                input[i] = Color.red(color) / 255f
                input[PIXELS + i] = Color.green(color) / 255f
                input[2 * PIXELS + i] = Color.blue(color) / 255f
                input[3 * PIXELS + i] = sourceAgeValue
                input[4 * PIXELS + i] = targetAgeValue
            }

            val residual = FloatArray(3 * PIXELS)
            val tensor = OnnxTensor.createTensor(
                environment,
                FloatBuffer.wrap(input),
                longArrayOf(1, 5, SIZE.toLong(), SIZE.toLong())
            )
            try {
                session.run(mapOf(inputName to tensor)).use { result ->
                    val output = result.get(0) as? OnnxTensor
                        ?: error("Модель возраста вернула неподдерживаемый формат")
                    val outputBuffer = output.floatBuffer
                    require(outputBuffer.remaining() == residual.size) {
                        "Неожиданный размер выхода модели возраста: ${outputBuffer.remaining()}"
                    }
                    outputBuffer.get(residual)
                }
            } finally {
                tensor.close()
            }

            val amount = strength.coerceIn(0f, 1.5f)
            val editedPixels = IntArray(PIXELS)
            for (y in 0 until SIZE) {
                val ny = (y - SIZE * 0.5f) / (SIZE * 0.47f)
                for (x in 0 until SIZE) {
                    val nx = (x - SIZE * 0.5f) / (SIZE * 0.46f)
                    val distance = sqrt(nx * nx + ny * ny)
                    val edge = ((1f - distance) / 0.12f).coerceIn(0f, 1f)
                    val mask = edge * edge * (3f - 2f * edge)
                    val i = y * SIZE + x
                    val original = pixels[i]
                    val red = Color.red(original) / 255f + residual[i] * amount * mask
                    val green = Color.green(original) / 255f + residual[PIXELS + i] * amount * mask
                    val blue = Color.blue(original) / 255f + residual[2 * PIXELS + i] * amount * mask
                    editedPixels[i] = Color.rgb(
                        (red * 255f).takeIf { it.isFinite() }?.toInt()?.coerceIn(0, 255) ?: Color.red(original),
                        (green * 255f).takeIf { it.isFinite() }?.toInt()?.coerceIn(0, 255) ?: Color.green(original),
                        (blue * 255f).takeIf { it.isFinite() }?.toInt()?.coerceIn(0, 255) ?: Color.blue(original)
                    )
                }
            }

            agedSmall = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
            agedSmall.setPixels(editedPixels, 0, SIZE, 0, 0, SIZE, SIZE)
            agedCrop = Bitmap.createScaledBitmap(agedSmall, side, side, true)
            val output = source.copy(Bitmap.Config.ARGB_8888, true)
                ?: error("Не удалось создать копию фотографии")
            Canvas(output).drawBitmap(agedCrop, left.toFloat(), top.toFloat(), null)
            return output
        } finally {
            agedCrop?.takeIf { it !== agedSmall && !it.isRecycled }?.recycle()
            agedSmall?.takeIf { !it.isRecycled }?.recycle()
            resized?.takeIf { it !== crop && !it.isRecycled }?.recycle()
            if (!crop.isRecycled) crop.recycle()
        }
    }

    override fun close() {
        session.close()
        sessionOptions.close()
    }

    private companion object {
        const val SIZE = 512
        const val PIXELS = SIZE * SIZE
        const val MODEL_BYTES = 124_230_760L
    }
}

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
import kotlin.math.PI
import kotlin.math.cos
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
        var createdSession: OrtSession? = null
        try {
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
            val newSession = environment.createSession(modelFile.absolutePath, sessionOptions)
            createdSession = newSession
            session = newSession
            inputName = newSession.inputNames.first()
        } catch (error: Throwable) {
            // A failure while reading session metadata must release both native objects.
            createdSession?.close()
            sessionOptions.close()
            throw error
        }
    }

    fun apply(
        source: Bitmap,
        face: Face,
        sourceAge: Int,
        targetAge: Int,
        strength: Float,
        checkCancelled: () -> Unit = {}
    ): Bitmap {
        checkCancelled()
        val amount = strength.takeIf { it.isFinite() }?.coerceIn(0f, 1.5f) ?: 0f
        if (amount <= 0.001f || sourceAge.coerceIn(1, 100) == targetAge.coerceIn(1, 100)) return source
        // Reject invalid image geometry before deriving crop bounds or allocating
        // the model's fixed-size tensors. Android bitmaps should be positive-sized,
        // but this keeps the processor fail-safe for stale/recycled UI state.
        if (source.isRecycled || source.width < 32 || source.height < 32) return source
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
            // FRAN's reference inference uses a 1024px face crop and nine
            // overlapping 512px windows, not a single 512px downscaled face.
            resized = Bitmap.createScaledBitmap(crop, INPUT_SIZE, INPUT_SIZE, true)
            val pixels = IntArray(INPUT_PIXELS)
            resized.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)

            val sourceAgeValue = sourceAge.coerceIn(1, 100) / 100f
            val targetAgeValue = targetAge.coerceIn(1, 100) / 100f
            val input = FloatArray(5 * WINDOW_PIXELS)
            val residual = FloatArray(3 * WINDOW_PIXELS)
            val accumulated = FloatArray(3 * INPUT_PIXELS)
            val weightSums = FloatArray(INPUT_PIXELS)

            for (tileY in 0..2) {
                checkCancelled()
                for (tileX in 0..2) {
                    checkCancelled()
                    val originX = tileX * STRIDE
                    val originY = tileY * STRIDE
                    for (y in 0 until WINDOW_SIZE) {
                        if (y % 8 == 0) checkCancelled()
                        val globalY = originY + y
                        for (x in 0 until WINDOW_SIZE) {
                            val globalIndex = globalY * INPUT_SIZE + originX + x
                            val localIndex = y * WINDOW_SIZE + x
                            val color = pixels[globalIndex]
                            input[localIndex] = Color.red(color) / 255f
                            input[WINDOW_PIXELS + localIndex] = Color.green(color) / 255f
                            input[2 * WINDOW_PIXELS + localIndex] = Color.blue(color) / 255f
                            input[3 * WINDOW_PIXELS + localIndex] = sourceAgeValue
                            input[4 * WINDOW_PIXELS + localIndex] = targetAgeValue
                        }
                    }

                    val tensor = OnnxTensor.createTensor(
                        environment,
                        FloatBuffer.wrap(input),
                        longArrayOf(1, 5, WINDOW_SIZE.toLong(), WINDOW_SIZE.toLong())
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
                    // ONNX Runtime inference is not cooperatively cancellable while inside
                    // session.run(); stop immediately after it returns instead of blending
                    // another obsolete tile into the large accumulation buffers.
                    checkCancelled()

                    for (y in 0 until WINDOW_SIZE) {
                        if (y % 8 == 0) checkCancelled()
                        val globalY = originY + y
                        val wy = when {
                            tileY > 0 && y < STRIDE -> 0.5f - 0.5f * cos(PI.toFloat() * y / STRIDE)
                            tileY < 2 && y >= STRIDE -> 0.5f + 0.5f * cos(PI.toFloat() * (y - STRIDE) / STRIDE)
                            else -> 1f
                        }
                        for (x in 0 until WINDOW_SIZE) {
                            val globalX = originX + x
                            val wx = when {
                                tileX > 0 && x < STRIDE -> 0.5f - 0.5f * cos(PI.toFloat() * x / STRIDE)
                                tileX < 2 && x >= STRIDE -> 0.5f + 0.5f * cos(PI.toFloat() * (x - STRIDE) / STRIDE)
                                else -> 1f
                            }
                            val weight = wx * wy
                            val globalIndex = globalY * INPUT_SIZE + globalX
                            val localIndex = y * WINDOW_SIZE + x
                            weightSums[globalIndex] += weight
                            accumulated[globalIndex] += residual[localIndex] * weight
                            accumulated[INPUT_PIXELS + globalIndex] += residual[WINDOW_PIXELS + localIndex] * weight
                            accumulated[2 * INPUT_PIXELS + globalIndex] += residual[2 * WINDOW_PIXELS + localIndex] * weight
                        }
                    }
                }
            }

            checkCancelled()
            val editedPixels = IntArray(INPUT_PIXELS)
            // Derive the feathered oval from the detector's actual face box,
            // rather than masking almost the entire square crop.
            val radiusX = (bounds.width().toFloat() / side * 0.5f + 0.10f).coerceIn(0.28f, 0.46f)
            val radiusY = (bounds.height().toFloat() / side * 0.5f + 0.08f).coerceIn(0.34f, 0.47f)
            for (y in 0 until INPUT_SIZE) {
                if (y % 8 == 0) checkCancelled()
                val ny = (y - INPUT_SIZE * 0.5f) / (INPUT_SIZE * radiusY)
                for (x in 0 until INPUT_SIZE) {
                    if (x % 256 == 0) checkCancelled()
                    val nx = (x - INPUT_SIZE * 0.5f) / (INPUT_SIZE * radiusX)
                    val distance = sqrt(nx * nx + ny * ny)
                    val edge = ((1f - distance) / 0.12f).coerceIn(0f, 1f)
                    val mask = edge * edge * (3f - 2f * edge)
                    val i = y * INPUT_SIZE + x
                    val original = pixels[i]
                    val weight = weightSums[i].coerceAtLeast(0.0001f)
                    // The mask is carried by alpha and composited once over the source below.
                    // Do not multiply the RGB residual by it here as well, or feathered
                    // pixels would receive mask^2 and the age effect would fade too early.
                    val red = Color.red(original) / 255f + accumulated[i] / weight * amount
                    val green = Color.green(original) / 255f + accumulated[INPUT_PIXELS + i] / weight * amount
                    val blue = Color.blue(original) / 255f + accumulated[2 * INPUT_PIXELS + i] / weight * amount
                    // Keep the feathered face mask in alpha so pixels outside
                    // the edited region remain byte-for-byte from the source photo.
                    editedPixels[i] = Color.argb(
                        (mask * 255f).toInt().coerceIn(0, 255),
                        (red * 255f).takeIf { it.isFinite() }?.toInt()?.coerceIn(0, 255) ?: Color.red(original),
                        (green * 255f).takeIf { it.isFinite() }?.toInt()?.coerceIn(0, 255) ?: Color.green(original),
                        (blue * 255f).takeIf { it.isFinite() }?.toInt()?.coerceIn(0, 255) ?: Color.blue(original)
                    )
                }
            }

            checkCancelled()
            agedSmall = Bitmap.createBitmap(INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888)
            agedSmall.setPixels(editedPixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
            agedCrop = Bitmap.createScaledBitmap(agedSmall, side, side, true)
            val output = source.copy(Bitmap.Config.ARGB_8888, true)
                ?: error("Не удалось создать копию фотографии")
            try {
                Canvas(output).drawBitmap(agedCrop, left.toFloat(), top.toFloat(), null)
                return output
            } catch (error: Throwable) {
                // If compositing fails, release the newly allocated full-resolution bitmap.
                if (!output.isRecycled) output.recycle()
                throw error
            }
        } finally {
            agedCrop?.takeIf { it !== agedSmall && !it.isRecycled }?.recycle()
            agedSmall?.takeIf { !it.isRecycled }?.recycle()
            resized?.takeIf { it !== crop && !it.isRecycled }?.recycle()
            // Bitmap.createBitmap may return the input instance when the crop
            // covers the whole image. Never recycle the editor's source photo.
            if (crop !== source && !crop.isRecycled) crop.recycle()
        }
    }

    override fun close() {
        try {
            session.close()
        } finally {
            sessionOptions.close()
        }
    }

    private companion object {
        const val WINDOW_SIZE = 512
        const val STRIDE = 256
        const val WINDOW_PIXELS = WINDOW_SIZE * WINDOW_SIZE
        const val INPUT_SIZE = 1024
        const val INPUT_PIXELS = INPUT_SIZE * INPUT_SIZE
        const val MODEL_BYTES = 124_230_760L
    }
}

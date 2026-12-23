package com.example.aifacestudio

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.text.style.TextAlign
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicLong

private const val BITMAP_HISTORY_BUDGET_BYTES = 96L * 1024L * 1024L
private const val MAX_BITMAP_HISTORY_ENTRIES = 40

/** Keep newest immutable bitmap states within a bounded memory budget. */
private fun pushBitmapHistory(history: List<Bitmap>, bitmap: Bitmap): List<Bitmap> {
    val retained = ArrayDeque<Bitmap>()
    val seen = IdentityHashMap<Bitmap, Boolean>()
    var bytes = 0L
    for (item in (history + bitmap).asReversed()) {
        // Count each live immutable bitmap once, even when editor states alias it.
        if (item.isRecycled || seen.put(item, true) != null) continue
        val itemBytes = runCatching { item.allocationByteCount.toLong() }.getOrDefault(0L)
        if (itemBytes <= 0L) continue
        if (retained.isNotEmpty() && bytes + itemBytes > BITMAP_HISTORY_BUDGET_BYTES) break
        retained.addFirst(item)
        bytes += itemBytes
        if (bytes >= BITMAP_HISTORY_BUDGET_BYTES || retained.size >= MAX_BITMAP_HISTORY_ENTRIES) break
    }
    return retained.toList()
}

/** Enforce one shared memory ceiling across both directions of brush history. */
private fun trimBitmapHistoryPair(undo: List<Bitmap>, redo: List<Bitmap>): Pair<List<Bitmap>, List<Bitmap>> {
    var keptUndo = undo
    var keptRedo = redo
    while (true) {
        val seen = IdentityHashMap<Bitmap, Boolean>()
        var bytes = 0L
        var entries = 0
        (keptUndo + keptRedo).forEach { bitmap ->
            if (!bitmap.isRecycled && seen.put(bitmap, true) == null) {
                bytes += runCatching { bitmap.allocationByteCount.toLong() }.getOrDefault(0L)
                entries++
            }
        }
        if ((bytes <= BITMAP_HISTORY_BUDGET_BYTES && entries <= MAX_BITMAP_HISTORY_ENTRIES) || entries <= 1) {
            break
        }
        if (keptUndo.isNotEmpty() && (keptRedo.isEmpty() || keptUndo.size >= keptRedo.size)) {
            keptUndo = keptUndo.drop(1)
        } else {
            keptRedo = keptRedo.drop(1)
        }
    }
    return if (keptUndo === undo && keptRedo === redo) undo to redo else keptUndo to keptRedo
}

private enum class Preset(val title: String, val matrix: FloatArray?) {
    ORIGINAL("Оригинал", null),
    WARM("Тёплый", floatArrayOf(
        1.12f, 0f, 0f, 0f, 10f, 0f, 1.02f, 0f, 0f, 3f,
        0f, 0f, 0.88f, 0f, -4f, 0f, 0f, 0f, 1f, 0f
    )),
    MONO("Ч/Б", ColorMatrix().apply { setSaturation(0f) }.array),
    COOL("Холодный", floatArrayOf(
        0.94f, 0f, 0f, 0f, -2f, 0f, 1.01f, 0f, 0f, 0f,
        0f, 0f, 1.12f, 0f, 7f, 0f, 0f, 0f, 1f, 0f
    )),
    FADE("Мягкий", floatArrayOf(
        0.92f, 0f, 0f, 0f, 12f, 0f, 0.92f, 0f, 0f, 12f,
        0f, 0f, 0.92f, 0f, 12f, 0f, 0f, 0f, 1f, 0f
    )),
    GOLDEN("Золотой", floatArrayOf(
        1.16f, 0f, 0f, 0f, 12f, 0f, 1.04f, 0f, 0f, 4f,
        0f, 0f, 0.78f, 0f, -8f, 0f, 0f, 0f, 1f, 0f
    )),
    ROSE("Розовый", floatArrayOf(
        1.08f, 0f, 0f, 0f, 8f, 0f, 0.94f, 0f, 0f, 0f,
        0f, 0f, 1.02f, 0f, 8f, 0f, 0f, 0f, 1f, 0f
    )),
    VINTAGE("Винтаж", floatArrayOf(
        0.92f, 0.08f, 0f, 0f, 18f, 0.04f, 0.90f, 0.04f, 0f, 10f,
        0f, 0.06f, 0.78f, 0f, 2f, 0f, 0f, 0f, 1f, 0f
    )),
    VIVID("Яркий", floatArrayOf(
        1.18f, 0f, 0f, 0f, 2f, 0f, 1.12f, 0f, 0f, 2f,
        0f, 0f, 1.14f, 0f, 2f, 0f, 0f, 0f, 1f, 0f
    )),
    MATTE("Матовый", floatArrayOf(
        0.88f, 0f, 0f, 0f, 24f, 0f, 0.88f, 0f, 0f, 24f,
        0f, 0f, 0.88f, 0f, 24f, 0f, 0f, 0f, 1f, 0f
    )),
    DRAMA("Драма", floatArrayOf(
        1.24f, 0f, 0f, 0f, -10f, 0f, 1.12f, 0f, 0f, -6f,
        0f, 0f, 1.10f, 0f, -8f, 0f, 0f, 0f, 1f, 0f
    )),
    TEAL("Бирюза", floatArrayOf(
        0.88f, 0.04f, 0.02f, 0f, 0f, 0.02f, 1.02f, 0.04f, 0f, 2f,
        0.08f, 0.08f, 1.14f, 0f, 6f, 0f, 0f, 0f, 1f, 0f
    ))
}

private val VISIBLE_PRESETS = Preset.entries.filter { it != Preset.MONO && it != Preset.COOL }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(applicationContext)
        setContent { FaceStudioApp() }
    }
}

private data class PortraitMask(val confidence: FloatArray, val width: Int, val height: Int)
private data class HairMask(val categories: ByteArray, val width: Int, val height: Int)
private enum class RetouchMode { HEAL, ERASE }
private enum class SkinTool { HEAL, SMOOTH, EVEN, REDNESS, DODGE, BURN, SHARPEN }
private class SupersededPreviewException : RuntimeException()

private data class BrushPreviewWork(
    val sequence: Long,
    val bitmap: Bitmap,
    val points: List<Offset>,
    val radius: Float,
    val tab: EditorTab,
    val hairTool: HairTool,
    val skinTool: SkinTool,
    val strength: Float,
    val hairMask: HairMask?,
    val faceMask: FloatArray?,
    val retouchMode: RetouchMode,
    val originalBitmap: Bitmap?
)
private enum class HairTool(val title: String, val icon: String) {
    VOLUME("Добавить объём", "↗"), VOLUME_REDUCE("Уменьшить объём", "↘"), FLYAWAYS("Убрать волоски", "✂"), POLISH("Пригладить", "〰"), SHINE("Блеск", "✦"), TEXTURE("Текстура", "✧"), DENSITY("Плотность", "▥")
}
private val eyebrowColors = listOf(
    "Тёмный шатен" to android.graphics.Color.rgb(55, 36, 29),
    "Каштановый" to android.graphics.Color.rgb(91, 55, 39),
    "Натуральный" to android.graphics.Color.rgb(111, 76, 57),
    "Светло-коричневый" to android.graphics.Color.rgb(145, 105, 79),
    "Графит" to android.graphics.Color.rgb(65, 62, 60)
)

private val eyeShadowColors = listOf(
    "Нежный тауп" to android.graphics.Color.rgb(153, 126, 119),
    "Розовый нюд" to android.graphics.Color.rgb(186, 128, 145),
    "Бронзовый" to android.graphics.Color.rgb(151, 101, 68),
    "Сливовый" to android.graphics.Color.rgb(119, 77, 112),
    "Графит" to android.graphics.Color.rgb(93, 92, 104)
)

private val eyeLinerColors = listOf(
    "Мягкий коричневый" to android.graphics.Color.rgb(91, 65, 55),
    "Шоколадный" to android.graphics.Color.rgb(65, 42, 38),
    "Графитовый" to android.graphics.Color.rgb(55, 58, 65),
    "Чёрный" to android.graphics.Color.rgb(30, 28, 32),
    "Бордовый" to android.graphics.Color.rgb(105, 48, 62)
)

private val blushColors = listOf(
    "Персиковый" to android.graphics.Color.rgb(232, 142, 112),
    "Нежно-розовый" to android.graphics.Color.rgb(238, 153, 171),
    "Розовый" to android.graphics.Color.rgb(224, 112, 132),
    "Коралловый" to android.graphics.Color.rgb(226, 104, 91),
    "Ягодный" to android.graphics.Color.rgb(190, 82, 119)
)

private val lipLinerColors = listOf(
    "Нюд" to android.graphics.Color.rgb(151, 91, 84),
    "Розово-коричневый" to android.graphics.Color.rgb(125, 65, 68),
    "Классический" to android.graphics.Color.rgb(105, 35, 48),
    "Ягодный" to android.graphics.Color.rgb(91, 35, 61),
    "Шоколадный" to android.graphics.Color.rgb(75, 45, 39)
)

private val lipstickColors = listOf(
    "Нюд" to android.graphics.Color.rgb(181, 126, 111),
    "Розовый" to android.graphics.Color.rgb(218, 105, 135),
    "Классический красный" to android.graphics.Color.rgb(176, 48, 82),
    "Коралловый" to android.graphics.Color.rgb(222, 104, 83),
    "Ягодный" to android.graphics.Color.rgb(139, 45, 82),
    "Сливовый" to android.graphics.Color.rgb(112, 58, 91)
)

private val hairColors = listOf(
    "Брюнет" to android.graphics.Color.rgb(55, 31, 22),
    "Шоколад" to android.graphics.Color.rgb(105, 57, 35),
    "Каштан" to android.graphics.Color.rgb(145, 76, 42),
    "Блонд" to android.graphics.Color.rgb(220, 184, 105),
    "Рыжий" to android.graphics.Color.rgb(190, 72, 28),
    "Розовый" to android.graphics.Color.rgb(210, 88, 145),
    "Синий" to android.graphics.Color.rgb(45, 85, 175),
    "Фиолетовый" to android.graphics.Color.rgb(120, 70, 165)
)

private data class FaceEffectSettings(val smoothing: Float = 0f, val wrinkleReduction: Float = 0f, val blush: Float = 0f, val blushColor: Int = android.graphics.Color.rgb(224, 112, 132), val lipstick: Float = 0f, val lipstickColor: Int = android.graphics.Color.rgb(176, 48, 82), val eyeBrightening: Float = 0f, val smile: Float = 0f, val noseSlimming: Float = 0f, val noseTipLift: Float = 0f, val noseShortening: Float = 0f, val lipPlump: Float = 0f, val lipWidth: Float = 0f, val eyeSpacing: Float = 0f, val cheekLift: Float = 0f, val underEyeBrightening: Float = 0f, val rednessReduction: Float = 0f, val shineControl: Float = 0f, val eyeWhitesBrightening: Float = 0f, val teethWhitening: Float = 0f, val eyeLiner: Float = 0f, val eyeLinerColor: Int = android.graphics.Color.rgb(55, 42, 48), val eyeShadow: Float = 0f, val eyeShadowColor: Int = android.graphics.Color.rgb(132, 91, 115), val lipGloss: Float = 0f, val lipLiner: Float = 0f, val lipLinerColor: Int = android.graphics.Color.rgb(125, 65, 68), val lashEnhancement: Float = 0f, val eyebrowTint: Float = 0f, val eyebrowColor: Int = android.graphics.Color.rgb(75, 48, 38), val foundation: Float = 0f, val contour: Float = 0f, val highlight: Float = 0f, val tan: Float = 0f, val concealer: Float = 0f, val eyeClarity: Float = 0f, val lipSaturation: Float = 0f, val faceSlimming: Float = 0f, val faceWidening: Float = 0f, val jawSlimming: Float = 0f, val jawWidening: Float = 0f, val leftFaceSlimming: Float = 0f, val rightFaceSlimming: Float = 0f, val leftJawSlimming: Float = 0f, val rightJawSlimming: Float = 0f, val chinLength: Float = 0f, val eyeEnlarge: Float = 0f, val eyeWidth: Float = 0f, val eyeHeight: Float = 0f, val leftEyeEnlarge: Float = 0f, val rightEyeEnlarge: Float = 0f, val cheekVolume: Float = 0f, val foreheadHeight: Float = 0f, val glassesStyle: Int = -1)

private data class PhotoFinishingSettings(
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    val shadowLift: Float = 0f,
    val midtoneContrast: Float = 0f,
    val highlightRollOff: Float = 0f,
    val vibrance: Float = 0f,
    val tint: Float = 0f,
    val fade: Float = 0f,
    val vignette: Float = 0f,
    val grain: Float = 0f,
    val noiseReduction: Float = 0f,
    val chromaNoiseReduction: Float = 0f,
    val warmColorSaturation: Float = 0f,
    val greenSaturation: Float = 0f,
    val blueSaturation: Float = 0f,
    val redSaturation: Float = 0f,
    val cyanSaturation: Float = 0f,
    val purpleSaturation: Float = 0f,
    val clarity: Float = 0f,
    val sharpness: Float = 0f,
    val dehaze: Float = 0f,
    val splitTone: Float = 0f,
    val softGlow: Float = 0f,
    val warmHueShift: Float = 0f,
    val greenHueShift: Float = 0f,
    val blueHueShift: Float = 0f,
    val redHueShift: Float = 0f,
    val cyanHueShift: Float = 0f,
    val purpleHueShift: Float = 0f,
    val cyanRedBalance: Float = 0f,
    val magentaGreenBalance: Float = 0f,
    val yellowBlueBalance: Float = 0f,
    val autoLevels: Float = 0f,
    val autoWhiteBalance: Float = 0f,
    val radialLight: Float = 0f,
    val linearLight: Float = 0f,
    val centerColor: Float = 0f,
    val backgroundExposure: Float = 0f,
    val backgroundSaturation: Float = 0f,
    val backgroundWarmth: Float = 0f,
    val backgroundHueShift: Float = 0f,
    val backgroundContrast: Float = 0f,
    val vignetteCenterX: Float = 0f,
    val vignetteCenterY: Float = 0f,
    val vignetteRoundness: Float = 0f,
    val vignetteFeather: Float = 0.55f,
    val grainSize: Float = 1f,
    val grainChroma: Float = 0f,
    val warmLuminance: Float = 0f,
    val greenLuminance: Float = 0f,
    val blueLuminance: Float = 0f,
    val shadowWarmth: Float = 0f,
    val shadowTint: Float = 0f,
    val highlightWarmth: Float = 0f,
    val highlightTint: Float = 0f,
    val rotationDegrees: Float = 0f,
    val straightenDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropAspectRatio: Float = 0f,
    val cropZoom: Float = 1f,
    val cropOffsetX: Float = 0f,
    val cropOffsetY: Float = 0f,
    val frameBorder: Float = 0f,
    val framePadding: Float = 0f,
    val frameCorner: Float = 0f,
    val frameShadow: Float = 0f,
    val frameColor: Int = android.graphics.Color.WHITE,
    val frameBackgroundColor: Int = android.graphics.Color.WHITE
)

private data class EditorSnapshot(
    val preset: Preset,
    val brightness: Float,
    val saturation: Float,
    val warmth: Float,
    val photoFinish: PhotoFinishingSettings,
    val brushSize: Float,
    val brushStrength: Float,
    val faceSettings: List<FaceEffectSettings>,
    val faceSettingsBounds: List<FaceOrderBounds>,
    val selectedFaceIndex: Int,
    val portraitMask: PortraitMask?,
    val backgroundBlur: Float,
    val hairMask: HairMask?,
    val selectedHairColor: Int?,
    val selectedHairTool: HairTool,
    val hairSmoothness: Float,
    val hairShine: Float,
    val portraitDetail: Float,
    val manualEdits: Bitmap?
)

private const val SNAPSHOT_HISTORY_BUDGET_BYTES = 96L * 1024L * 1024L
private const val MAX_SNAPSHOT_HISTORY_ENTRIES = 40

private fun EditorSnapshot.estimatedHistoryBytes(seen: IdentityHashMap<Any, Boolean>): Long {
    var bytes = 0L
    manualEdits?.takeUnless { it.isRecycled }?.let { bitmap ->
        if (seen.put(bitmap, true) == null) bytes += runCatching { bitmap.allocationByteCount.toLong() }.getOrDefault(0L)
    }
    portraitMask?.confidence?.let { mask ->
        if (seen.put(mask, true) == null) bytes += mask.size.toLong() * 4L
    }
    hairMask?.categories?.let { mask ->
        if (seen.put(mask, true) == null) bytes += mask.size.toLong()
    }
    return bytes
}

/** Preserve a contiguous tail of the snapshot timeline within a conservative memory budget. */
private fun pushSnapshotHistory(history: List<EditorSnapshot>, snapshot: EditorSnapshot): List<EditorSnapshot> {
    val retained = ArrayDeque<EditorSnapshot>()
    val seenSnapshots = IdentityHashMap<EditorSnapshot, Boolean>()
    val seenResources = IdentityHashMap<Any, Boolean>()
    var bytes = 0L
    for (item in (history + snapshot).asReversed()) {
        // Avoid duplicate states and count shared bitmap/mask storage only once.
        if (seenSnapshots.put(item, true) != null) continue
        val itemBytes = item.estimatedHistoryBytes(seenResources)
        if (retained.isNotEmpty() && bytes + itemBytes > SNAPSHOT_HISTORY_BUDGET_BYTES) break
        retained.addFirst(item)
        bytes += itemBytes
        // Tiny/no-bitmap snapshots still consume objects and lists, so the byte
        // budget alone cannot bound an endless sequence of slider-only applies.
        if (bytes >= SNAPSHOT_HISTORY_BUDGET_BYTES || retained.size >= MAX_SNAPSHOT_HISTORY_ENTRIES) break
    }
    return retained.toList()
}

/** Enforce one shared memory ceiling across applied Undo and Redo snapshots. */
private fun trimSnapshotHistoryPair(
    undo: List<EditorSnapshot>,
    redo: List<EditorSnapshot>
): Pair<List<EditorSnapshot>, List<EditorSnapshot>> {
    var keptUndo = undo
    var keptRedo = redo
    while (true) {
        val seenSnapshots = IdentityHashMap<EditorSnapshot, Boolean>()
        val seenResources = IdentityHashMap<Any, Boolean>()
        var bytes = 0L
        var entries = 0
        (keptUndo + keptRedo).forEach { snapshot ->
            if (seenSnapshots.put(snapshot, true) == null) {
                bytes += snapshot.estimatedHistoryBytes(seenResources)
                entries++
            }
        }
        if ((bytes <= SNAPSHOT_HISTORY_BUDGET_BYTES && entries <= MAX_SNAPSHOT_HISTORY_ENTRIES) || entries <= 1) {
            break
        }
        if (keptUndo.isNotEmpty() && (keptRedo.isEmpty() || keptUndo.size >= keptRedo.size)) {
            keptUndo = keptUndo.drop(1)
        } else {
            keptRedo = keptRedo.drop(1)
        }
    }
    return if (keptUndo === undo && keptRedo === redo) undo to redo else keptUndo to keptRedo
}

private data class BeautyPreset(
    val title: String,
    val base: Preset,
    val brightness: Float,
    val saturation: Float,
    val warmth: Float,
    val smoothing: Float,
    val blush: Float,
    val lipstick: Float,
    val eyes: Float,
    val wrinkleReduction: Float = 0f,
    val shineControl: Float = 0f,
    val foundation: Float = 0f,
    val cheekLift: Float = 0f,
    val eyeClarity: Float = 0f
)

private val beautyPresets = listOf(
    BeautyPreset("Без изменений", Preset.ORIGINAL, 0f, 1f, 0f, 0f, 0f, 0f, 0f),
    BeautyPreset("Голливуд", Preset.ORIGINAL, 0f, 1f, 0f, 0.42f, 0.12f, 0.10f, 0.30f,
        wrinkleReduction = 0.16f, shineControl = 0.18f, foundation = 0.12f, cheekLift = 0.12f, eyeClarity = 0.22f),
    BeautyPreset("Естественный", Preset.ORIGINAL, 0f, 1f, 0f, 0.28f, 0.05f, 0.03f, 0.10f),
    BeautyPreset("Гладкая кожа", Preset.ORIGINAL, 0f, 1f, 0f, 0.78f, 0.02f, 0.02f, 0.08f),
    BeautyPreset("Свежесть", Preset.ORIGINAL, 0f, 1f, 0f, 0.36f, 0.20f, 0.08f, 0.24f),
    BeautyPreset("Мягкий макияж", Preset.ORIGINAL, 0f, 1f, 0f, 0.22f, 0.24f, 0.26f, 0.20f),
    BeautyPreset("Выразительный взгляд", Preset.ORIGINAL, 0f, 1f, 0f, 0.16f, 0.04f, 0.04f, 0.48f),
    BeautyPreset("Ровный тон", Preset.ORIGINAL, 0f, 1f, 0f, 0.58f, 0.10f, 0.05f, 0.12f),
    BeautyPreset("Нежный румянец", Preset.ORIGINAL, 0f, 1f, 0f, 0.20f, 0.34f, 0.08f, 0.12f)
)

@Composable
private fun BeautyPresetCard(
    photo: Bitmap?,
    preset: BeautyPreset,
    selected: Boolean,
    faces: List<Face>,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    // Preset thumbnails are generated off the UI thread. Building a dozen
    // scaled/filter bitmaps during composition made opening the Looks carousel
    // block touch and animation on mid-range phones.
    val previewState = produceState<Bitmap?>(initialValue = null, photo, preset, faces) {
        var generatedPreview: Bitmap? = null
        try {
            photo?.let { source ->
                withContext(Dispatchers.Default) {
                    val scale = minOf(1f, 240f / maxOf(source.width, source.height).toFloat())
                    val thumb = if (scale < 1f) Bitmap.createScaledBitmap(
                        source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true
                    ) else source
                    var presetBitmap: Bitmap? = null
                    var adjustedBitmap: Bitmap? = null
                    var faceEffectBitmap: Bitmap? = null
                    var ownedPreview: Bitmap? = null
                    try {
                        presetBitmap = applyPreset(thumb, preset.base)
                        val adjusted = applyAdjustments(presetBitmap, preset.brightness, preset.saturation, preset.warmth)
                        adjustedBitmap = adjusted
                        val previewFaceEffects = FaceEffectSettings(
                            smoothing = preset.smoothing,
                            blush = preset.blush,
                            lipstick = preset.lipstick,
                            eyeBrightening = preset.eyes,
                            wrinkleReduction = preset.wrinkleReduction,
                            shineControl = preset.shineControl,
                            foundation = preset.foundation,
                            cheekLift = preset.cheekLift,
                            eyeClarity = preset.eyeClarity
                        )
                        val effected = if (faces.isNotEmpty()) {
                            applyFaceEffects(
                                adjusted, faces, List(faces.size) { previewFaceEffects },
                                faceGeometryOverride = faces.map { FaceGeometry.from(it, scale) }
                            )
                        } else adjusted
                        faceEffectBitmap = effected
                        // Thumbnail previews use the same face-only renderer as the main photo.
                        // They never apply a whole-frame tint or color matrix.
                        ownedPreview = if (effected === source || effected === thumb || effected === presetBitmap || effected === adjusted) {
                            effected.copy(Bitmap.Config.ARGB_8888, false)
                        } else {
                            effected
                        }
                        generatedPreview = ownedPreview
                    } finally {
                        faceEffectBitmap?.let {
                            if (it !== ownedPreview && it !== adjustedBitmap && it !== source && it !== thumb && it !== presetBitmap && !it.isRecycled) it.recycle()
                        }
                        adjustedBitmap?.let {
                            if (it !== ownedPreview && it !== faceEffectBitmap && it !== source && it !== thumb && !it.isRecycled) it.recycle()
                        }
                        presetBitmap?.let {
                            if (it !== ownedPreview && it !== source && it !== thumb && !it.isRecycled) it.recycle()
                        }
                        if (thumb !== source && !thumb.isRecycled) thumb.recycle()
                    }
                }
            }
            value = generatedPreview
            generatedPreview = null
        } catch (_: OutOfMemoryError) {
            // Look thumbnails are optional; keep the carousel usable without
            // a generated preview when the device is short on memory.
            value = null
        } finally {
            generatedPreview?.takeIf { it !== photo && !it.isRecycled }?.recycle()
        }
    }
    // Compose's BitmapPainter may retain the native bitmap beyond a state change
    // until the previous frame is disposed. Do not recycle UI-published previews
    // from composition disposal; let the last ImageBitmap reference be collected.
    val preview = previewState.value
    Card(
        modifier = Modifier.width(104.dp).clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = if (selected) "Эффект ${preset.title}, выбран" else "Эффект ${preset.title}" },
        shape = RoundedCornerShape(14.dp),
        border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, Color(0xFF6B63D9)) else null,
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (preview != null) {
                Image(
                    bitmap = preview.asImageBitmap(),
                    contentDescription = preset.title,
                    modifier = Modifier.fillMaxWidth().height(78.dp),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(Modifier.fillMaxWidth().height(78.dp).background(Color(0xFFE9ECF4)), contentAlignment = Alignment.Center) {
                    Text("✦", color = Color(0xFFFFC46B), style = MaterialTheme.typography.headlineMedium)
                }
            }
            Spacer(Modifier.height(5.dp))
            Text(preset.title, style = MaterialTheme.typography.labelSmall, color = if (selected) Color(0xFF5148C8) else Color(0xFF596276), textAlign = TextAlign.Center, maxLines = 2)
        }
    }
}

private fun mapPreviewPoint(
    point: Offset, size: IntSize, bitmap: Bitmap,
    zoom: Float = 1f, panX: Float = 0f, panY: Float = 0f
): Offset? {
    if (size.width <= 14 || size.height <= 14 || !zoom.isFinite() || zoom <= 0f) return null
    val availableWidth = size.width - 14f
    val availableHeight = size.height - 14f
    val scale = minOf(availableWidth / bitmap.width, availableHeight / bitmap.height)
    if (scale <= 0f) return null
    val imageWidth = bitmap.width * scale
    val imageHeight = bitmap.height * scale
    val left = (size.width - imageWidth) / 2f
    val top = (size.height - imageHeight) / 2f
    // Reverse the image layer transform so brush strokes stay aligned after pinch zoom.
    val localX = (point.x - size.width * 0.5f - panX) / zoom + size.width * 0.5f
    val localY = (point.y - size.height * 0.5f - panY) / zoom + size.height * 0.5f
    val x = (localX - left) / scale
    val y = (localY - top) / scale
    return if (x in 0f..(bitmap.width - 1).toFloat() && y in 0f..(bitmap.height - 1).toFloat()) Offset(x, y) else null
}

// Primary categories follow the FaceApp-style editing flow. Technical tools stay at the end.
private enum class ExportFormat(val label: String, val extension: String, val mimeType: String, val compressFormat: Bitmap.CompressFormat) {
    JPEG("JPEG", "jpg", "image/jpeg", Bitmap.CompressFormat.JPEG),
    PNG("PNG", "png", "image/png", Bitmap.CompressFormat.PNG),
    WEBP("WebP", "webp", "image/webp", Bitmap.CompressFormat.WEBP)
}

private enum class EditorTab(val title: String, val icon: String) {
    LOOKS("Образы", "✧"),
    HAIR("Волосы", "⌁"),
    SHAPE("Лицо", "◉"),
    MAKEUP("Макияж", "✿"),
    SKIN("Кожа", "◌"),
    SMILES("Улыбка", "☺"),
    HAIR_COLOR("Цвет волос", "◒"),
    AGE("Возраст", "◷"),
    GLASSES("Очки", "◇"),
    RETOUCH("Кисть", "✎"),
    LIGHT("Свет", "☼"),
    COLOR("Цвет", "◐"),
    FILTERS("Фильтры", "▧"),
    AI("Фон", "▤"),
    FACE("Лицо", "◎"),
    TRANSFORM("Кадр", "⌗"),
    FRAME("Рамка", "▣")
}

@Composable
private fun EditorToolTile(item: EditorTab, selected: Boolean, enabled: Boolean = true, tileWidth: Dp = 72.dp, onClick: () -> Unit) {
    Card(
        modifier = Modifier.width(tileWidth).height(58.dp).clickable(enabled = enabled, onClick = onClick)
            .semantics {
                contentDescription = if (!enabled) "Категория ${item.title}, временно недоступна" else if (selected) "Категория ${item.title}, выбрана" else "Категория ${item.title}"
                this.selected = selected
            },
        shape = RoundedCornerShape(16.dp),
        border = if (selected) androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF756BE8)) else androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE8EAF1)),
        colors = CardDefaults.cardColors(containerColor = if (selected) Color(0xFFF0EFFF) else Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = if (selected) 2.dp else 0.dp)
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 2.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier.size(27.dp).background(
                    if (selected) Color(0xFFE2DFFF) else Color(0xFFF3F4F8),
                    CircleShape
                ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    item.icon,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) Color(0xFF5148C8) else Color(0xFF596276),
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                item.title,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                color = if (selected) Color(0xFF5148C8) else Color(0xFF596276),
                maxLines = 1,
                textAlign = TextAlign.Center
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FaceStudioApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var original by remember { mutableStateOf<Bitmap?>(null) }
    var selected by remember { mutableStateOf(Preset.ORIGINAL) }
    var tab by remember { mutableStateOf(EditorTab.LOOKS) }
    // Keep the main navigation focused on portrait editing. Technical photo controls
    // and disabled tools are kept out of the primary FaceApp-style category strip.
    val visibleTabs = remember {
        listOf(
            EditorTab.LOOKS, EditorTab.SKIN, EditorTab.HAIR, EditorTab.SHAPE,
            EditorTab.MAKEUP, EditorTab.SMILES, EditorTab.HAIR_COLOR,
            EditorTab.AGE, EditorTab.RETOUCH, EditorTab.AI,
            EditorTab.TRANSFORM, EditorTab.FRAME
        )
    }
    val categoryListState = rememberLazyListState()
    LaunchedEffect(tab) { categoryListState.animateScrollToItem(visibleTabs.indexOf(tab).coerceAtLeast(0)) }
    var previewZoom by remember { mutableFloatStateOf(1f) }
    var previewPanX by remember { mutableFloatStateOf(0f) }
    var previewPanY by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(original) {
        previewZoom = 1f
        previewPanX = 0f
        previewPanY = 0f
    }
    var brightness by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    var warmth by remember { mutableFloatStateOf(0f) }
    var photoFinish by remember { mutableStateOf(PhotoFinishingSettings()) }
    var showOriginal by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var lastSavedUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var detectedFaces by remember { mutableStateOf<List<Face>>(emptyList()) }
    var faceDetectionBusy by remember { mutableStateOf(false) }
    var faceDetectionError by remember { mutableStateOf<String?>(null) }
    var faceSettings by remember { mutableStateOf<List<FaceEffectSettings>>(emptyList()) }
    var selectedBeautyPreset by remember { mutableStateOf("Без изменений") }
    var faceSettingsBounds by remember { mutableStateOf<List<FaceOrderBounds>>(emptyList()) }
    var selectedFaceIndex by remember { mutableIntStateOf(-1) }
    var portraitMask by remember { mutableStateOf<PortraitMask?>(null) }
    var segmentationBusy by remember { mutableStateOf(false) }
    var portraitSegmentationJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var backgroundBlur by remember { mutableFloatStateOf(0.65f) }
    var hairMask by remember { mutableStateOf<HairMask?>(null) }
    var hairBusy by remember { mutableStateOf(false) }
    var hairSegmentationJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // MediaPipe IMAGE-mode segment() is synchronous and must not overlap on one native instance.
    // A cancelled call may finish after a new photo is selected, so serialize access until it exits.
    val hairSegmentationMutex = remember { Mutex() }
    var hairModelLoading by remember { mutableStateOf(false) }
    var hairSegmenter by remember { mutableStateOf<ImageSegmenter?>(null) }
    var selectedHairColor by remember { mutableStateOf<Int?>(null) }
    var brushSize by remember { mutableFloatStateOf(28f) }
    var brushStrength by remember { mutableFloatStateOf(0.55f) }
    var selectedHairTool by remember { mutableStateOf(HairTool.VOLUME) }
    // Each hair brush keeps its own radius and strength instead of inheriting
    // the last values from a different tool.
    var hairBrushSettings by remember {
        mutableStateOf(
            mapOf(
                HairTool.VOLUME to (28f to 0.55f),
                HairTool.VOLUME_REDUCE to (28f to 0.45f),
                HairTool.FLYAWAYS to (12f to 0.70f),
                HairTool.POLISH to (24f to 0.55f),
                HairTool.SHINE to (28f to 0.55f),
                HairTool.TEXTURE to (20f to 0.55f),
                HairTool.DENSITY to (22f to 0.30f)
            )
        )
    }
    LaunchedEffect(tab == EditorTab.HAIR || tab == EditorTab.HAIR_COLOR, selectedHairTool) {
        if (tab == EditorTab.HAIR || tab == EditorTab.HAIR_COLOR) {
            val settings = hairBrushSettings[selectedHairTool] ?: return@LaunchedEffect
            brushSize = settings.first
            brushStrength = settings.second
        }
    }
    fun updateHairBrushSettings(size: Float? = null, strength: Float? = null) {
        if (size != null) brushSize = size
        if (strength != null) brushStrength = strength
        hairBrushSettings = hairBrushSettings + (
            selectedHairTool to ((size ?: brushSize) to (strength ?: brushStrength))
        )
    }
    var hairSmoothness by remember { mutableFloatStateOf(0f) }
    var hairShine by remember { mutableFloatStateOf(0f) }
    val faceShapeMaskState = produceState<FloatArray?>(null, original, detectedFaces, selectedFaceIndex) {
        val photo = original
        val faces = detectedFaces
        val selectedIndex = selectedFaceIndex
        value = if (photo == null || faces.isEmpty()) {
            null
        } else {
            withContext(Dispatchers.Default) {
                val renderContext = currentCoroutineContext()
                createFaceShapeMask(photo, faces, selectedIndex) { renderContext.ensureActive() }
            }
        }
    }
    val faceShapeMask = faceShapeMaskState.value
    var portraitDetail by remember { mutableFloatStateOf(0f) }
    var exportFormat by remember { mutableStateOf(ExportFormat.JPEG) }
    var exportQuality by remember { mutableFloatStateOf(95f) }
    var exportMaxDimension by remember { mutableIntStateOf(0) }
    var ageProcessor by remember { mutableStateOf<FaceAgeProcessor?>(null) }
    var ageModelLoading by remember { mutableStateOf(false) }
    var ageBusy by remember { mutableStateOf(false) }
    // Track the long-running ONNX render so a photo switch cannot publish
    // an age-adjusted bitmap from the previous image.
    var ageRenderJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var sourceAge by remember { mutableFloatStateOf(30f) }
    var targetAge by remember { mutableFloatStateOf(65f) }
    var ageStrength by remember { mutableFloatStateOf(1f) }
    var retouchMode by remember { mutableStateOf(RetouchMode.HEAL) }
    var manualEdits by remember { mutableStateOf<Bitmap?>(null) }
    var livePreview by remember { mutableStateOf<Bitmap?>(null) }
    var brushBusy by remember { mutableStateOf(false) }
    // One shared gate keeps every editor control disabled while any image/model task owns the source bitmap.
    val editorControlsEnabled = !busy && !brushBusy && !faceDetectionBusy && !segmentationBusy && !hairBusy && !hairModelLoading && !ageBusy && !ageModelLoading
    // A finished pointer gesture renders in a composition-owned coroutine.
    // Track it explicitly so changing photos cannot let an old render overwrite
    // the edit state of the newly selected photo.
    var brushRenderJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var undoStack by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var redoStack by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var effectSnapshot by remember { mutableStateOf<EditorSnapshot?>(null) }
    var snapshotRefreshToken by remember { mutableIntStateOf(0) }
    var appliedUndo by remember { mutableStateOf<List<EditorSnapshot>>(emptyList()) }
    var appliedRedo by remember { mutableStateOf<List<EditorSnapshot>>(emptyList()) }
    // The two directions share one memory budget. Without this guard, Undo and
    // Redo could each retain the full allowance at the same time.
    LaunchedEffect(undoStack, redoStack) {
        val bounded = trimBitmapHistoryPair(undoStack, redoStack)
        if (bounded.first != undoStack || bounded.second != redoStack) {
            undoStack = bounded.first
            redoStack = bounded.second
        }
    }
    LaunchedEffect(appliedUndo, appliedRedo) {
        val bounded = trimSnapshotHistoryPair(appliedUndo, appliedRedo)
        if (bounded.first != appliedUndo || bounded.second != appliedRedo) {
            appliedUndo = bounded.first
            appliedRedo = bounded.second
        }
    }
    var selectedSkinTool by remember { mutableStateOf(SkinTool.HEAL) }
    // Keep independent brush tuning for every local-edit mode. Switching tools
    // must not silently change the user's carefully chosen radius or intensity.
    var skinBrushSettings by remember {
        mutableStateOf(
            mapOf(
                SkinTool.HEAL to (18f to 0.75f),
                SkinTool.SMOOTH to (30f to 0.45f),
                SkinTool.EVEN to (34f to 0.38f),
                SkinTool.REDNESS to (28f to 0.42f),
                SkinTool.DODGE to (24f to 0.35f),
                SkinTool.BURN to (24f to 0.35f),
                SkinTool.SHARPEN to (24f to 0.35f)
            )
        )
    }
    var retouchBrushSettings by remember {
        mutableStateOf(
            mapOf(
                RetouchMode.HEAL to (18f to 0.75f),
                RetouchMode.ERASE to (28f to 1f)
            )
        )
    }
    var faceShapeBrushSettings by remember { mutableStateOf(42f to 0.55f) }
    LaunchedEffect(tab == EditorTab.SHAPE) {
        if (tab == EditorTab.SHAPE) {
            brushSize = faceShapeBrushSettings.first
            brushStrength = faceShapeBrushSettings.second
        }
    }
    fun updateFaceShapeBrushSettings(size: Float? = null, strength: Float? = null) {
        if (size != null) brushSize = size
        if (strength != null) brushStrength = strength
        faceShapeBrushSettings = (size ?: brushSize) to (strength ?: brushStrength)
    }
    LaunchedEffect(tab == EditorTab.SKIN, selectedSkinTool) {
        if (tab == EditorTab.SKIN) {
            skinBrushSettings[selectedSkinTool]?.let { settings ->
                brushSize = settings.first
                brushStrength = settings.second
            }
        }
    }
    LaunchedEffect(tab == EditorTab.RETOUCH, retouchMode) {
        if (tab == EditorTab.RETOUCH) {
            retouchBrushSettings[retouchMode]?.let { settings ->
                brushSize = settings.first
                brushStrength = settings.second
            }
        }
    }
    fun updateSkinBrushSettings(size: Float? = null, strength: Float? = null) {
        if (size != null) brushSize = size
        if (strength != null) brushStrength = strength
        skinBrushSettings = skinBrushSettings + (
            selectedSkinTool to ((size ?: brushSize) to (strength ?: brushStrength))
        )
    }
    fun updateRetouchBrushSettings(size: Float? = null, strength: Float? = null) {
        if (size != null) brushSize = size
        if (strength != null) brushStrength = strength
        retouchBrushSettings = retouchBrushSettings + (
            retouchMode to ((size ?: brushSize) to (strength ?: brushStrength))
        )
    }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    var showCropGrid by remember { mutableStateOf(true) }
    var cropGuide by remember { mutableStateOf(PhotoCropGuide.THIRDS) }
    val latestPhotoFinish by rememberUpdatedState(photoFinish)
    LaunchedEffect(tab == EditorTab.HAIR || tab == EditorTab.HAIR_COLOR, context) {
        if ((tab == EditorTab.HAIR || tab == EditorTab.HAIR_COLOR) &&
            hairSegmenter == null && !hairModelLoading
        ) {
            hairModelLoading = true
            var createdSegmenter: ImageSegmenter? = null
            try {
                // Model initialization is synchronous. Finish it off the UI thread,
                // then close the result if the user has already left the hair tools.
                createdSegmenter = withContext(NonCancellable + Dispatchers.IO) {
                    val options = ImageSegmenter.ImageSegmenterOptions.builder()
                        .setBaseOptions(BaseOptions.builder().setModelAssetPath("hair_segmenter.tflite").build())
                        .setRunningMode(RunningMode.IMAGE)
                        .setOutputCategoryMask(true)
                        .setOutputConfidenceMasks(false)
                        .build()
                    ImageSegmenter.createFromOptions(context, options)
                }
                currentCoroutineContext().ensureActive()
                hairSegmenter = createdSegmenter
                createdSegmenter = null
            } catch (cancelled: CancellationException) {
                createdSegmenter?.close()
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(context, "Не удалось загрузить модель волос: ${error.localizedMessage ?: "ошибка"}", Toast.LENGTH_LONG).show()
            } finally {
                hairModelLoading = false
            }
        }
    }
    DisposableEffect(hairSegmenter) {
        val segmenterToClose = hairSegmenter
        onDispose {
            if (segmenterToClose != null) {
                // A synchronous MediaPipe call cannot be interrupted by coroutine cancellation.
                // Defer native close until the serialized call has returned, without blocking UI.
                scope.launch(NonCancellable + Dispatchers.IO) {
                    hairSegmentationMutex.withLock { segmenterToClose.close() }
                }
            }
        }
    }
    LaunchedEffect(tab, context) {
        if (tab == EditorTab.AGE && ageProcessor == null && !ageModelLoading) {
            ageModelLoading = true
            // ONNX sessions own native resources. Keep a reference across the
            // IO dispatcher boundary so cancellation cannot orphan a just-created session.
            var createdProcessor: FaceAgeProcessor? = null
            try {
                val processor = withContext(Dispatchers.IO) {
                    FaceAgeProcessor(context).also {
                        createdProcessor = it
                        currentCoroutineContext().ensureActive()
                    }
                }
                ageProcessor = processor
                createdProcessor = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(context, "Не удалось подготовить модель возраста: ${error.localizedMessage ?: "ошибка"}", Toast.LENGTH_LONG).show()
            } finally {
                createdProcessor?.close()
                ageModelLoading = false
            }
        }
    }
    DisposableEffect(ageProcessor) {
        val processor = ageProcessor
        onDispose { processor?.close() }
    }
    val segmenter = remember { Segmentation.getClient(SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build()) }
    DisposableEffect(segmenter) { onDispose { segmenter.close() } }
    fun startPortraitSegmentation(photo: Bitmap) {
        if (segmentationBusy || ageBusy || brushBusy || busy || hairBusy) return
        segmentationBusy = true
        portraitSegmentationJob = scope.launch {
            try {
                val mask = withContext(Dispatchers.Default) {
                    // ML Kit's default Task listeners may run on the main thread.
                    // Resume with the native mask only; validate and copy its full
                    // float buffer here on Dispatchers.Default.
                    val result = suspendCancellableCoroutine<com.google.mlkit.vision.segmentation.SegmentationMask> { continuation ->
                        segmenter.process(InputImage.fromBitmap(photo, 0))
                            .addOnSuccessListener { value ->
                                if (continuation.isActive) continuation.resume(value)
                            }
                            .addOnFailureListener { error ->
                                if (continuation.isActive) continuation.resumeWithException(error)
                            }
                    }
                    currentCoroutineContext().ensureActive()
                    val area = result.width.toLong() * result.height.toLong()
                    require(result.width > 0 && result.height > 0 && area in 1..Int.MAX_VALUE.toLong()) {
                        "Модель сегментации вернула некорректный размер маски"
                    }
                    val buffer = result.buffer.asFloatBuffer()
                    require(buffer.remaining().toLong() >= area) {
                        "Модель сегментации вернула неполную маску"
                    }
                    val values = FloatArray(area.toInt())
                    buffer.get(values)
                    currentCoroutineContext().ensureActive()
                    PortraitMask(values, result.width, result.height)
                }
                if (original === photo) {
                    portraitMask = mask
                    Toast.makeText(context, "Человек отделён от фона", Toast.LENGTH_SHORT).show()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(context, "Ошибка сегментации: ${error.localizedMessage ?: "неизвестно"}", Toast.LENGTH_LONG).show()
            } finally {
                val completedJob = currentCoroutineContext()[kotlinx.coroutines.Job]
                if (portraitSegmentationJob === completedJob) {
                    portraitSegmentationJob = null
                    segmentationBusy = false
                }
            }
        }
    }
    fun startHairSegmentation() {
        val photo = original ?: return
        val activeSegmenter = hairSegmenter
        if (activeSegmenter == null) {
            Toast.makeText(context, if (hairModelLoading) "Модель волос ещё загружается" else "Модель волос недоступна", Toast.LENGTH_SHORT).show()
            return
        }
        if (hairBusy || ageBusy || brushBusy || segmentationBusy || busy) return
        hairBusy = true
        hairSegmentationJob = scope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    val taskContext = currentCoroutineContext()
                    val mpImage = BitmapImageBuilder(photo).build()
                    try {
                        hairSegmentationMutex.withLock {
                            // A previous cancelled native call may still be unwinding.
                            // Do not enter the same MediaPipe instance until it has fully returned.
                            taskContext.ensureActive()
                            val segmentation = activeSegmenter.segment(mpImage)
                            // MediaPipe's synchronous IMAGE-mode call cannot be interrupted,
                            // but stale work is discarded before allocating/copying the mask.
                            taskContext.ensureActive()
                            val maskImage = segmentation.categoryMask().get()
                            try {
                                val buffer = ByteBufferExtractor.extract(maskImage)
                                buffer.rewind()
                                val area = maskImage.width.toLong() * maskImage.height.toLong()
                                require(maskImage.width > 0 && maskImage.height > 0 &&
                                    area in 1..Int.MAX_VALUE.toLong() && buffer.remaining().toLong() >= area) {
                                    "Модель волос вернула некорректную маску"
                                }
                                val categories = ByteArray(area.toInt())
                                buffer.get(categories)
                                taskContext.ensureActive()
                                HairMask(categories, maskImage.width, maskImage.height)
                            } finally {
                                // MediaPipe returns the category mask as a native-backed MPImage.
                                // Release it immediately after copying the compact category bytes.
                                maskImage.close()
                            }
                        }
                    } finally {
                        // The task does not take ownership of the input MPImage.
                        mpImage.close()
                    }
                }
                if (original === photo) {
                    hairMask = result
                    // Segmentation only prepares the mask; never recolor hair until the user chooses a shade.
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(context, "Не удалось распознать волосы: ${error.localizedMessage ?: "ошибка модели"}", Toast.LENGTH_LONG).show()
            } finally {
                val completedJob = currentCoroutineContext()[kotlinx.coroutines.Job]
                if (hairSegmentationJob === completedJob) {
                    hairSegmentationJob = null
                    hairBusy = false
                }
            }
        }
    }
    LaunchedEffect(original) {
        brushRenderJob?.cancel()
        brushRenderJob = null
        brushBusy = false
        ageRenderJob?.cancel()
        ageRenderJob = null
        ageBusy = false
        portraitSegmentationJob?.cancel()
        portraitSegmentationJob = null
        segmentationBusy = false
        hairSegmentationJob?.cancel()
        hairSegmentationJob = null
        hairBusy = false
        detectedFaces = emptyList()
        faceSettings = emptyList()
        faceSettingsBounds = emptyList()
        selectedFaceIndex = -1
        selected = Preset.ORIGINAL
        selectedBeautyPreset = "Без изменений"
        brightness = 0f
        saturation = 1f
        warmth = 0f
        photoFinish = PhotoFinishingSettings()
        portraitMask = null
        backgroundBlur = 0.65f
        hairMask = null
        selectedHairColor = null
        selectedHairTool = HairTool.VOLUME
        hairSmoothness = 0f
        hairShine = 0f
        portraitDetail = 0f
        manualEdits = null
        livePreview = null
        undoStack = emptyList()
        redoStack = emptyList()
        appliedUndo = emptyList()
        appliedRedo = emptyList()
        effectSnapshot = null
        showOriginal = false
    }
    LaunchedEffect(detectedFaces) {
        val nextBounds = detectedFaces.map { face ->
            val bounds = face.boundingBox
            FaceOrderBounds(bounds.left, bounds.top, bounds.right, bounds.bottom)
        }
        val association = associateFaceSettings(
            previousBounds = faceSettingsBounds,
            previousSettings = faceSettings,
            nextBounds = nextBounds,
            selectedPreviousIndex = selectedFaceIndex
        ) { FaceEffectSettings() }
        faceSettings = association.settings
        faceSettingsBounds = nextBounds
        selectedFaceIndex = association.selectedIndex
    }
    fun updateFaceSetting(change: (FaceEffectSettings) -> FaceEffectSettings) {
        faceSettings = faceSettings.mapIndexed { index, setting ->
            if (selectedFaceIndex == -1 || selectedFaceIndex == index) change(setting) else setting
        }
    }
    // Reset only the selected face, or all detected faces when "Все лица" is active.
    // Other editor settings (light, color, hair, background and manual brush edits) stay intact.
    fun resetSelectedFaceSettings() {
        faceSettings = faceSettings.mapIndexed { index, setting ->
            if (selectedFaceIndex == -1 || selectedFaceIndex == index) FaceEffectSettings() else setting
        }
    }
    val activeSettings = if (selectedFaceIndex in faceSettings.indices) faceSettings[selectedFaceIndex] else faceSettings.firstOrNull() ?: FaceEffectSettings()
    fun captureEditorSnapshot() = EditorSnapshot(
        preset = selected,
        brightness = brightness,
        saturation = saturation,
        warmth = warmth,
        photoFinish = photoFinish,
        brushSize = brushSize,
        brushStrength = brushStrength,
        faceSettings = faceSettings.toList(),
        faceSettingsBounds = faceSettingsBounds.toList(),
        selectedFaceIndex = selectedFaceIndex,
        portraitMask = portraitMask,
        backgroundBlur = backgroundBlur,
        hairMask = hairMask,
        selectedHairColor = selectedHairColor,
        selectedHairTool = selectedHairTool,
        hairSmoothness = hairSmoothness,
        hairShine = hairShine,
        portraitDetail = portraitDetail,
        manualEdits = manualEdits
    )
    fun restoreEditorSnapshot(snapshot: EditorSnapshot) {
        selected = snapshot.preset
        brightness = snapshot.brightness
        saturation = snapshot.saturation
        warmth = snapshot.warmth
        photoFinish = snapshot.photoFinish
        brushSize = snapshot.brushSize
        brushStrength = snapshot.brushStrength
        faceSettings = snapshot.faceSettings
        faceSettingsBounds = snapshot.faceSettingsBounds
        selectedFaceIndex = snapshot.selectedFaceIndex
        portraitMask = snapshot.portraitMask
        backgroundBlur = snapshot.backgroundBlur
        hairMask = snapshot.hairMask
        selectedHairColor = snapshot.selectedHairColor
        selectedHairTool = snapshot.selectedHairTool
        hairSmoothness = snapshot.hairSmoothness
        hairShine = snapshot.hairShine
        portraitDetail = snapshot.portraitDetail
        manualEdits = snapshot.manualEdits
        livePreview = null
        undoStack = emptyList()
        redoStack = emptyList()
    }
    val hasUnappliedChanges = effectSnapshot?.let { saved ->
        selected != saved.preset ||
        brightness != saved.brightness ||
        saturation != saved.saturation ||
        warmth != saved.warmth ||
        photoFinish != saved.photoFinish ||
        brushSize != saved.brushSize ||
        brushStrength != saved.brushStrength ||
        faceSettings != saved.faceSettings ||
        faceSettingsBounds != saved.faceSettingsBounds ||
        selectedFaceIndex != saved.selectedFaceIndex ||
        portraitMask !== saved.portraitMask ||
        backgroundBlur != saved.backgroundBlur ||
        hairMask !== saved.hairMask ||
        selectedHairColor != saved.selectedHairColor ||
        selectedHairTool != saved.selectedHairTool ||
        hairSmoothness != saved.hairSmoothness ||
        hairShine != saved.hairShine ||
        portraitDetail != saved.portraitDetail ||
        manualEdits !== saved.manualEdits
    } ?: false
    LaunchedEffect(original, snapshotRefreshToken) {
        effectSnapshot = captureEditorSnapshot()
    }
    val effectsDetector = remember {
        FaceDetection.getClient(FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .build())
    }
    DisposableEffect(effectsDetector) { onDispose { effectsDetector.close() } }
    LaunchedEffect(original, effectsDetector) {
        val photo = original
        faceDetectionBusy = photo != null
        faceDetectionError = null
        if (photo == null) {
            detectedFaces = emptyList()
            faceDetectionBusy = false
        } else try {
            val result = suspendCancellableCoroutine<List<Face>> { continuation ->
                effectsDetector.process(InputImage.fromBitmap(photo, 0))
                    .addOnSuccessListener { value -> if (continuation.isActive) continuation.resume(value) }
                    .addOnFailureListener { error -> if (continuation.isActive) continuation.resumeWithException(error) }
            }
            // The detector task itself cannot be stopped once submitted. Its callback
            // may still arrive after a photo switch, so publish only for the same source.
            if (original === photo) {
                // ML Kit does not promise a semantic face order. Normalize it before
                // indexing per-face settings so the selector and renderer use one
                // deterministic top-to-bottom, left-to-right order.
                val orderedFaces = orderFaceIndices(
                    result.map { face ->
                        val bounds = face.boundingBox
                        FaceOrderBounds(bounds.left, bounds.top, bounds.right, bounds.bottom)
                    }
                ).map(result::get)
                detectedFaces = orderedFaces
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (original === photo) {
                detectedFaces = emptyList()
                faceDetectionError = error.localizedMessage ?: "Не удалось распознать лицо"
            }
        } finally {
            // An older effect must not hide the loading state of the newer photo.
            if (original === photo) faceDetectionBusy = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            // Keep ownership of a decoded bitmap until it is installed as the new
            // editor source. If this coroutine is cancelled at a dispatcher boundary,
            // the not-yet-published bitmap is still released here.
            var decodedCandidate: Bitmap? = null
            try {
                val decodeContext = currentCoroutineContext()
                val decodedPhoto = withContext(Dispatchers.IO) {
                    decodePhotoForEditing(context, uri) { decodeContext.ensureActive() }
                        .also { decodedCandidate = it }
                }
                currentCoroutineContext().ensureActive()
                if (decodedPhoto == null) {
                    Toast.makeText(context, "Не удалось открыть фото", Toast.LENGTH_SHORT).show()
                } else {
                    // Invalidate every result derived from the previous photo before publishing the new one.
                    detectedFaces = emptyList()
                    faceSettings = emptyList()
                    selectedFaceIndex = -1
                    portraitMask = null
                    backgroundBlur = 0.65f
                    hairMask = null
                    selectedHairColor = null
                    selectedHairTool = HairTool.VOLUME
                    hairSmoothness = 0f
                    hairShine = 0f
                    portraitDetail = 0f
                    manualEdits = null
                    livePreview = null
                    undoStack = emptyList()
                    redoStack = emptyList()
                    appliedUndo = emptyList()
                    appliedRedo = emptyList()
                    effectSnapshot = null
                    showOriginal = false
                    lastSavedUri = null
                    original = decodedPhoto
                    decodedCandidate = null
                    selected = Preset.ORIGINAL
                    brightness = 0f
                    saturation = 1f
                    warmth = 0f
                    photoFinish = PhotoFinishingSettings()
                    showOriginal = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(context, "Ошибка открытия фото: ${error.localizedMessage ?: "неизвестно"}", Toast.LENGTH_LONG).show()
            } finally {
                decodedCandidate?.takeIf { it !== original && !it.isRecycled }?.recycle()
                busy = false
            }
        }
    }

    MaterialTheme(colorScheme = lightColorScheme(
        primary = Color(0xFF6B63D9),
        secondary = Color(0xFFE58BA6),
        background = Color(0xFFF6F7FB),
        surface = Color.White,
        onPrimary = Color.White,
        onBackground = Color(0xFF202536),
        onSurface = Color(0xFF202536)
    )) {
        Scaffold(
            containerColor = Color(0xFFF6F7FB),
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("AI Face Studio", fontWeight = FontWeight.Bold)
                            Text("Фоторедактор", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    actions = {
                        Box(
                            modifier = Modifier.size(48.dp)
                                .semantics { contentDescription = "Удерживайте, чтобы сравнить с оригиналом" }
                                .pointerInput(original) {
                                detectTapGestures(
                                    onPress = {
                                        if (original != null) {
                                            showOriginal = true
                                            try {
                                                tryAwaitRelease()
                                            } finally {
                                                showOriginal = false
                                            }
                                        }
                                    }
                                )
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "◐",
                                color = if (original != null) Color(0xFFFFC46B) else Color(0xFF9AA3B2),
                                style = MaterialTheme.typography.headlineMedium
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFFF6F7FB))
                )
            }
        ) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val expandedLayout = maxWidth >= 600.dp
                // Give the portrait priority; the bottom editor remains compact and scrollable.
                val panelMaxHeight = maxHeight * 0.40f
                Column(
                    Modifier.fillMaxSize()
                        .padding(horizontal = if (expandedLayout) 18.dp else 8.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                Box(
                    Modifier.fillMaxWidth().weight(1f).padding(top = 2.dp, bottom = 6.dp)
                        .background(Color(0xFFE9ECF4), RoundedCornerShape(22.dp))
                        .onSizeChanged { previewSize = it }
                        .pointerInput(tab, editorControlsEnabled, previewSize) {
                            if (editorControlsEnabled) {
                                detectTransformGestures { _, pan, zoomChange, _ ->
                                    if (tab == EditorTab.TRANSFORM) {
                                        val update = updatePhotoCropGesture(
                                            latestPhotoFinish.cropZoom,
                                            latestPhotoFinish.cropOffsetX,
                                            latestPhotoFinish.cropOffsetY,
                                            pan.x,
                                            pan.y,
                                            previewSize.width.toFloat(),
                                            previewSize.height.toFloat(),
                                            zoomChange
                                        )
                                        photoFinish = latestPhotoFinish.copy(
                                            cropZoom = update.zoom,
                                            cropOffsetX = update.offsetX,
                                            cropOffsetY = update.offsetY
                                        )
                                    } else if (kotlin.math.abs(zoomChange - 1f) > 0.001f) {
                                        // Pinch zoom is available in every editor tool, including brush modes.
                                        previewZoom = (previewZoom * zoomChange).coerceIn(1f, 5f)
                                        previewPanX = (previewPanX + pan.x).coerceIn(-previewSize.width.toFloat() * 2f, previewSize.width.toFloat() * 2f)
                                        previewPanY = (previewPanY + pan.y).coerceIn(-previewSize.height.toFloat() * 2f, previewSize.height.toFloat() * 2f)
                                    }
                                }
                            }
                        }
                        .pointerInput(tab, original, brushSize, brushStrength, previewSize, manualEdits, undoStack, redoStack, selectedHairTool, selectedSkinTool, hairMask, portraitMask, faceShapeMask, busy, brushBusy, segmentationBusy, hairBusy, ageBusy, retouchMode) {
                            // The canvas must obey the same global operation lock as the editor controls.
                            // Keying pointerInput by each lock also cancels an in-flight gesture safely
                            // if export or model segmentation starts while the finger is still down.
                            if (editorControlsEnabled && (tab == EditorTab.RETOUCH || (tab == EditorTab.SKIN && faceShapeMask != null) || (tab == EditorTab.SHAPE && portraitMask != null && faceShapeMask != null) || (tab == EditorTab.HAIR && hairMask != null && (selectedHairTool == HairTool.VOLUME || selectedHairTool == HairTool.VOLUME_REDUCE || selectedHairTool == HairTool.FLYAWAYS || selectedHairTool == HairTool.POLISH || selectedHairTool == HairTool.SHINE || selectedHairTool == HairTool.TEXTURE || selectedHairTool == HairTool.DENSITY)))) {
                                val path = mutableListOf<Offset>()
                                var strokeBase: Bitmap? = null
                                var previewBase: Bitmap? = null
                                var previewOriginal: Bitmap? = null
                                var previewFactor = 1f
                                var previewJob: kotlinx.coroutines.Job? = null
                                var previewSetupJob: kotlinx.coroutines.Job? = null
                                var pendingPreview: BrushPreviewWork? = null
                                val previewSequence = AtomicLong(0L)
                                detectDragGestures(
                                    onDragStart = { point ->
                                        path.clear()
                                        path.add(point)
                                        strokeBase = manualEdits ?: original
                                        livePreview = null
                                        previewSetupJob?.cancel()
                                        previewSetupJob = null
                                        previewBase = null
                                        previewOriginal = null
                                        val base = strokeBase
                                        if (base != null) {
                                            // Keep interactive brush previews lightweight on mid-range phones/tablets.
                                            // Scaling a multi-megapixel photo is asynchronous so the first touch
                                            // never stalls the UI thread. Final rendering still uses full resolution.
                                            previewFactor = minOf(1f, 720f / maxOf(base.width, base.height).toFloat())
                                            val untouched = original
                                            if (previewFactor < 1f) {
                                                val targetWidth = (base.width * previewFactor).toInt().coerceAtLeast(1)
                                                val targetHeight = (base.height * previewFactor).toInt().coerceAtLeast(1)
                                                previewSetupJob = scope.launch {
                                                    var scaledBase: Bitmap? = null
                                                    var scaledOriginal: Bitmap? = null
                                                    try {
                                                        try {
                                                            withContext(Dispatchers.Default) {
                                                                scaledBase = Bitmap.createScaledBitmap(base, targetWidth, targetHeight, true)
                                                                currentCoroutineContext().ensureActive()
                                                                // When editing the untouched photo, both preview layers are
                                                                // identical. Reuse one scaled bitmap instead of allocating two.
                                                                scaledOriginal = if (untouched === base) {
                                                                    scaledBase
                                                                } else {
                                                                    untouched?.takeUnless { it.isRecycled }?.let {
                                                                        Bitmap.createScaledBitmap(it, targetWidth, targetHeight, true)
                                                                    }
                                                                }
                                                            }
                                                            // A new gesture/photo may supersede setup before the worker returns.
                                                            if (strokeBase === base && path.isNotEmpty()) {
                                                                previewBase = scaledBase
                                                                previewOriginal = scaledOriginal ?: untouched
                                                                scaledBase = null
                                                                scaledOriginal = null
                                                            }
                                                        } catch (_: OutOfMemoryError) {
                                                            // Preview downscaling is optional. If the device cannot allocate
                                                            // the temporary preview layers, keep the editor alive and let the
                                                            // final stroke use the normal full-resolution path.
                                                            previewBase = null
                                                            previewOriginal = null
                                                        }
                                                    } finally {
                                                        scaledBase?.takeIf { it !== base && !it.isRecycled }?.recycle()
                                                        scaledOriginal?.takeIf { it !== untouched && it !== scaledBase && !it.isRecycled }?.recycle()
                                                    }
                                                }
                                            } else {
                                                previewBase = base
                                                previewOriginal = untouched
                                            }
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        path.add(change.position)
                                        // Keep very long brush gestures bounded in memory. Preserve the
                                        // first and latest samples while thinning intermediate pointer events.
                                        if (path.size > 8192) {
                                            val stride = kotlin.math.ceil(path.size / 4096f).toInt()
                                            val compacted = ArrayList<Offset>(4097)
                                            for (index in path.indices step stride) compacted.add(path[index])
                                            if (compacted.lastOrNull() != path.last()) compacted.add(path.last())
                                            path.clear()
                                            path.addAll(compacted)
                                        }
                                        val photo = original
                                        val base = previewBase
                                        if (photo != null && base != null) {
                                            // Downsample and map pointer samples in one pass. Avoid creating
                                            // a temporary filtered path list on every pointer event.
                                            val stride = if (path.size > 96) kotlin.math.ceil(path.size / 96f).toInt() else 1
                                            val previewPoints = ArrayList<Offset>((path.size + stride - 1) / stride + 1)
                                            for (index in path.indices step stride) {
                                                val mapped = mapPreviewPoint(path[index], previewSize, photo, previewZoom, previewPanX, previewPanY) ?: continue
                                                previewPoints.add(Offset(mapped.x * previewFactor, mapped.y * previewFactor))
                                            }
                                            // Preserve the exact finger endpoint when the stride does not land on it.
                                            if (path.isNotEmpty() && path.lastIndex % stride != 0) {
                                                val mapped = mapPreviewPoint(path.last(), previewSize, photo, previewZoom, previewPanX, previewPanY)
                                                if (mapped != null) previewPoints.add(Offset(mapped.x * previewFactor, mapped.y * previewFactor))
                                            }
                                            if (previewPoints.isNotEmpty()) {
                                                val displayScale = minOf((previewSize.width - 14f) / photo.width, (previewSize.height - 14f) / photo.height).coerceAtLeast(0.001f)
                                                val radius = (brushSize / displayScale * previewFactor).coerceIn(3f, base.width * 0.22f)
                                                val activeTab = tab
                                                val activeHairTool = selectedHairTool
                                                val activeSkinTool = selectedSkinTool
                                                val activeStrength = brushStrength
                                                val activeHairMask = hairMask
                                                                                                val activeFaceMask = faceShapeMask
                                                val activeRetouchMode = retouchMode
                                                val activeOriginal = previewOriginal
                                                val request = previewSequence.incrementAndGet()
                                                // Coalesce pointer events: one CPU render runs while only the newest
                                                // pending finger position is retained for the next render.
                                                pendingPreview = BrushPreviewWork(
                                                    request, base, previewPoints,
                                                    if (activeTab == EditorTab.RETOUCH || activeTab == EditorTab.SKIN || (activeTab == EditorTab.HAIR && activeHairTool == HairTool.FLYAWAYS))
                                                        radius.coerceAtMost(24f / displayScale * previewFactor)
                                                    else if (activeTab == EditorTab.HAIR && (activeHairTool == HairTool.POLISH || activeHairTool == HairTool.SHINE || activeHairTool == HairTool.TEXTURE || activeHairTool == HairTool.DENSITY)) radius
                                                    else radius * 2.4f,
                                                    activeTab, activeHairTool, activeSkinTool, activeStrength,
                                                    activeHairMask, activeFaceMask,
                                                    activeRetouchMode, activeOriginal
                                                )
                                                if (previewJob?.isActive != true) {
                                                    previewJob = scope.launch {
                                                        while (true) {
                                                            val work = pendingPreview ?: break
                                                            pendingPreview = null
                                                            var generatedPreview: Bitmap? = null
                                                            try {
                                                                withContext(Dispatchers.Default) {
                                                                    val renderContext = currentCoroutineContext()
                                                                    val checkPreviewActive = {
                                                                        renderContext.ensureActive()
                                                                        if (work.sequence != previewSequence.get()) throw SupersededPreviewException()
                                                                    }
                                                                    generatedPreview = when {
                                                                        work.tab == EditorTab.RETOUCH && work.retouchMode == RetouchMode.ERASE ->
                                                                            restoreStroke(work.bitmap, work.originalBitmap ?: work.bitmap, work.points, work.radius, work.strength, checkCancelled = checkPreviewActive)
                                                                        work.tab == EditorTab.RETOUCH ->
                                                                            healStroke(work.bitmap, work.points, work.radius, checkCancelled = checkPreviewActive, strength = work.strength)
                                                                        work.tab == EditorTab.SKIN && work.skinTool == SkinTool.SHARPEN && work.faceMask != null ->
                                                                             skinTextureStroke(work.bitmap, work.faceMask, 256, 256, work.points, work.radius, work.strength, checkCancelled = checkPreviewActive)
                                                                         work.tab == EditorTab.SKIN && work.skinTool == SkinTool.EVEN && work.faceMask != null ->
                                                                             evenSkinToneStroke(work.bitmap, work.faceMask, 256, 256, work.points, work.radius, work.strength, checkCancelled = checkPreviewActive)
                                                                         work.tab == EditorTab.SKIN && work.skinTool == SkinTool.REDNESS && work.faceMask != null ->
                                                                             reduceSkinRednessStroke(work.bitmap, work.faceMask, 256, 256, work.points, work.radius, work.strength, checkCancelled = checkPreviewActive)
                                                                         work.tab == EditorTab.SKIN && work.skinTool == SkinTool.DODGE && work.faceMask != null ->
                                                                             skinDodgeBurnStroke(work.bitmap, work.faceMask, 256, 256, work.points, work.radius, work.strength, brighten = true, checkCancelled = checkPreviewActive)
                                                                         work.tab == EditorTab.SKIN && work.skinTool == SkinTool.BURN && work.faceMask != null ->
                                                                             skinDodgeBurnStroke(work.bitmap, work.faceMask, 256, 256, work.points, work.radius, work.strength, brighten = false, checkCancelled = checkPreviewActive)
                                                                         work.tab == EditorTab.SKIN && work.skinTool == SkinTool.SMOOTH && work.faceMask != null ->
                                                                            smoothSkinStroke(work.bitmap, work.faceMask, 256, 256, work.points, work.radius, work.strength, checkCancelled = checkPreviewActive)
                                                                        work.tab == EditorTab.SKIN ->
                                                                            healStroke(work.bitmap, work.points, work.radius, checkCancelled = checkPreviewActive, faceProtectionMask = work.faceMask, faceMaskWidth = 256, faceMaskHeight = 256, strength = work.strength)
                                                                        // Never allow a hair brush to fall back to an unmasked whole-image edit.
                                                                        // Wait for valid segmentation so skin and background remain protected.
                                                                        work.tab == EditorTab.HAIR && work.hairMask == null ->
                                                                            work.bitmap
                                                                        work.tab == EditorTab.HAIR && work.hairTool == HairTool.FLYAWAYS ->
                                                                            healStroke(work.bitmap, work.points, work.radius, checkCancelled = checkPreviewActive, hairCategories = work.hairMask!!.categories, hairMaskWidth = work.hairMask!!.width, hairMaskHeight = work.hairMask!!.height, faceProtectionMask = work.faceMask, faceMaskWidth = 256, faceMaskHeight = 256, strength = work.strength)
                                                                        work.tab == EditorTab.HAIR && work.hairTool == HairTool.VOLUME ->
                                                                            liquifyStroke(work.bitmap, work.points, work.radius, work.strength, maskWidth = work.hairMask!!.width, maskHeight = work.hairMask!!.height, checkCancelled = checkPreviewActive, hairCategories = work.hairMask!!.categories, reverseDirection = false)
                                                                        work.tab == EditorTab.HAIR && work.hairTool == HairTool.VOLUME_REDUCE ->
                                                                            liquifyStroke(work.bitmap, work.points, work.radius, work.strength, maskWidth = work.hairMask!!.width, maskHeight = work.hairMask!!.height, checkCancelled = checkPreviewActive, hairCategories = work.hairMask!!.categories, reverseDirection = true)
                                                                        work.tab == EditorTab.HAIR && work.hairTool == HairTool.POLISH ->
                                                                            polishHairStroke(work.bitmap, work.hairMask!!.categories, work.hairMask!!.width, work.hairMask!!.height, work.points, work.radius, work.strength, checkCancelled = checkPreviewActive)
                                                                        work.tab == EditorTab.HAIR && work.hairTool == HairTool.SHINE ->
                                                                            hairShineStroke(work.bitmap, work.hairMask!!.categories, work.hairMask!!.width, work.hairMask!!.height, work.points, work.radius, work.strength, checkCancelled = checkPreviewActive)
                                                                        work.tab == EditorTab.HAIR && work.hairTool == HairTool.TEXTURE ->
                                                                            hairTextureStroke(work.bitmap, work.hairMask!!.categories, work.hairMask!!.width, work.hairMask!!.height, work.points, work.radius, work.strength, checkCancelled = checkPreviewActive)
                                                                        work.tab == EditorTab.HAIR && work.hairTool == HairTool.DENSITY ->
                                                                            hairDensityStroke(work.bitmap, work.hairMask!!.categories, work.hairMask!!.width, work.hairMask!!.height, work.points, work.radius, work.strength, checkCancelled = checkPreviewActive)
                                                                        work.tab == EditorTab.HAIR ->
                                                                            work.bitmap
                                                                        else ->
                                                                            liquifyStroke(work.bitmap, work.points, work.radius, work.strength, work.faceMask, 256, 256, checkCancelled = checkPreviewActive)
                                                                    }
                                                                }
                                                                val result = generatedPreview
                                                                if (result != null && work.sequence == previewSequence.get()) {
                                                                    livePreview = result
                                                                    generatedPreview = null
                                                                }
                                                            } catch (_: SupersededPreviewException) {
                                                                // The render is stale, but the worker itself remains active and can
                                                                // immediately consume the newest pending pointer sample.
                                                            } catch (cancelled: CancellationException) {
                                                                currentCoroutineContext().ensureActive()
                                                            } finally {
                                                                generatedPreview?.takeIf { it !== work.bitmap && !it.isRecycled }?.recycle()
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        val previewToJoin = previewJob
                                        val setupToJoin = previewSetupJob
                                        previewSetupJob = null
                                        pendingPreview = null
                                        previewJob?.cancel()
                                        previewSequence.incrementAndGet()
                                        val photo = original
                                        val base = strokeBase
                                        val points = if (photo != null) {
                                            val mappedPoints = ArrayList<Offset>(path.size)
                                            for (point in path) {
                                                mapPreviewPoint(point, previewSize, photo, previewZoom, previewPanX, previewPanY)?.let(mappedPoints::add)
                                            }
                                            mappedPoints
                                        } else emptyList()
                                        if (photo != null && base != null && points.isNotEmpty()) {
                                            brushBusy = true
                                            val activeTab = tab
                                            val activeHairTool = selectedHairTool
                                            val activeSkinTool = selectedSkinTool
                                            val activeRetouchMode = retouchMode
                                            val activeBrushSize = brushSize
                                            val activeBrushStrength = brushStrength
                                            val activeHairMask = hairMask
                                            val activePortraitMask = portraitMask
                                            val activeFaceShapeMask = faceShapeMask
                                            val displayScale = minOf((previewSize.width - 14f) / photo.width, (previewSize.height - 14f) / photo.height).coerceAtLeast(0.001f)
                                            val radius = (activeBrushSize / displayScale).coerceIn(5f, photo.width * 0.22f)
                                            brushRenderJob = scope.launch {
                                                val thisJob = currentCoroutineContext()[kotlinx.coroutines.Job]
                                                var previewBitmapToRelease: Bitmap? = null
                                                var previewOriginalToRelease: Bitmap? = null
                                                var renderedResult: Bitmap? = null
                                                try {
                                                    setupToJoin?.join()
                                                    // A cancelled stroke may resume after a new photo/gesture has
                                                    // installed different preview resources. Capture only resources
                                                    // that still belong to this exact stroke.
                                                    if (strokeBase === base) {
                                                        previewBitmapToRelease = previewBase
                                                        previewOriginalToRelease = previewOriginal
                                                    }
                                                    previewToJoin?.join()
                                                    withContext(Dispatchers.Default) {
                                                        val renderContext = currentCoroutineContext()
                                                        // Store ownership before returning across the cancellable dispatcher
                                                        // boundary, so finally can recycle the bitmap even if resumption is cancelled.
                                                        renderedResult = when {
                                                            activeTab == EditorTab.RETOUCH && activeRetouchMode == RetouchMode.ERASE ->
                                                                restoreStroke(base, photo, points, radius.coerceAtMost(24f / displayScale), activeBrushStrength, checkCancelled = { renderContext.ensureActive() })
                                                            activeTab == EditorTab.RETOUCH ->
                                                                healStroke(base, points, radius.coerceAtMost(24f / displayScale), checkCancelled = { renderContext.ensureActive() }, strength = activeBrushStrength)
                                                            activeTab == EditorTab.SKIN && activeSkinTool == SkinTool.SHARPEN && activeFaceShapeMask != null ->
                                                                 skinTextureStroke(base, activeFaceShapeMask, 256, 256, points, radius, activeBrushStrength, checkCancelled = { renderContext.ensureActive() })
                                                             activeTab == EditorTab.SKIN && activeSkinTool == SkinTool.EVEN && activeFaceShapeMask != null ->
                                                                 evenSkinToneStroke(base, activeFaceShapeMask, 256, 256, points, radius, activeBrushStrength, checkCancelled = { renderContext.ensureActive() })
                                                             activeTab == EditorTab.SKIN && activeSkinTool == SkinTool.REDNESS && activeFaceShapeMask != null ->
                                                                 reduceSkinRednessStroke(base, activeFaceShapeMask, 256, 256, points, radius, activeBrushStrength, checkCancelled = { renderContext.ensureActive() })
                                                             activeTab == EditorTab.SKIN && activeSkinTool == SkinTool.DODGE && activeFaceShapeMask != null ->
                                                                 skinDodgeBurnStroke(base, activeFaceShapeMask, 256, 256, points, radius, activeBrushStrength, brighten = true, checkCancelled = { renderContext.ensureActive() })
                                                             activeTab == EditorTab.SKIN && activeSkinTool == SkinTool.BURN && activeFaceShapeMask != null ->
                                                                 skinDodgeBurnStroke(base, activeFaceShapeMask, 256, 256, points, radius, activeBrushStrength, brighten = false, checkCancelled = { renderContext.ensureActive() })
                                                             activeTab == EditorTab.SKIN && activeSkinTool == SkinTool.SMOOTH && activeFaceShapeMask != null ->
                                                                smoothSkinStroke(base, activeFaceShapeMask, 256, 256, points, radius, activeBrushStrength, checkCancelled = { renderContext.ensureActive() })
                                                            activeTab == EditorTab.SKIN ->
                                                                healStroke(base, points, radius.coerceAtMost(24f / displayScale), checkCancelled = { renderContext.ensureActive() }, faceProtectionMask = activeFaceShapeMask, faceMaskWidth = 256, faceMaskHeight = 256, strength = activeBrushStrength)
                                                            activeTab == EditorTab.HAIR && activeHairTool == HairTool.FLYAWAYS && activeHairMask != null ->
                                                                healStroke(base, points, radius.coerceAtMost(24f / displayScale), checkCancelled = { renderContext.ensureActive() }, hairCategories = activeHairMask?.categories, hairMaskWidth = activeHairMask?.width ?: 0, hairMaskHeight = activeHairMask?.height ?: 0, faceProtectionMask = activeFaceShapeMask, faceMaskWidth = 256, faceMaskHeight = 256, strength = activeBrushStrength)
                                                            activeTab == EditorTab.HAIR && activeHairTool == HairTool.VOLUME && activeHairMask != null ->
                                                                liquifyStroke(base, points, radius * 2.4f, activeBrushStrength, maskWidth = activeHairMask.width, maskHeight = activeHairMask.height, checkCancelled = { renderContext.ensureActive() }, hairCategories = activeHairMask.categories, reverseDirection = false)
                                                            activeTab == EditorTab.HAIR && activeHairTool == HairTool.VOLUME_REDUCE && activeHairMask != null ->
                                                                liquifyStroke(base, points, radius * 2.4f, activeBrushStrength, maskWidth = activeHairMask?.width ?: 0, maskHeight = activeHairMask?.height ?: 0, checkCancelled = { renderContext.ensureActive() }, hairCategories = activeHairMask?.categories, reverseDirection = true)
                                                            activeTab == EditorTab.HAIR && activeHairTool == HairTool.POLISH && activeHairMask != null ->
                                                                polishHairStroke(base, activeHairMask.categories, activeHairMask.width, activeHairMask.height, points, radius, activeBrushStrength, checkCancelled = { renderContext.ensureActive() })
                                                            activeTab == EditorTab.HAIR && activeHairTool == HairTool.SHINE && activeHairMask != null ->
                                                                 hairShineStroke(base, activeHairMask.categories, activeHairMask.width, activeHairMask.height, points, radius, activeBrushStrength, checkCancelled = { renderContext.ensureActive() })
                                                             activeTab == EditorTab.HAIR && activeHairTool == HairTool.TEXTURE && activeHairMask != null ->
                                                                 hairTextureStroke(base, activeHairMask.categories, activeHairMask.width, activeHairMask.height, points, radius, activeBrushStrength, checkCancelled = { renderContext.ensureActive() })
                                                            activeTab == EditorTab.HAIR && activeHairTool == HairTool.DENSITY && activeHairMask != null ->
                                                                hairDensityStroke(base, activeHairMask.categories, activeHairMask.width, activeHairMask.height, points, radius, activeBrushStrength, checkCancelled = { renderContext.ensureActive() })
                                                             activeTab == EditorTab.HAIR -> base
                                                            else -> {
                                                                liquifyStroke(base, points, radius * 2.4f, activeBrushStrength, activeFaceShapeMask, 256, 256, checkCancelled = { renderContext.ensureActive() })
                                                            }
                                                        }
                                                    }
                                                    currentCoroutineContext().ensureActive()
                                                    // A completed stroke belongs only to the photo it started on.
                                                    // Never let an obsolete result overwrite a newly selected image.
                                                    if (original === photo && strokeBase === base) {
                                                        undoStack = pushBitmapHistory(undoStack, base)
                                                        redoStack = emptyList()
                                                        manualEdits = renderedResult
                                                        renderedResult = null
                                                    }
                                                } catch (cancelled: CancellationException) {
                                                    throw cancelled
                                                } catch (error: OutOfMemoryError) {
                                                    Toast.makeText(context, "Недостаточно памяти для ретуши. Уменьши размер фото или закрой другие приложения.", Toast.LENGTH_LONG).show()
                                                } catch (error: Exception) {
                                                    Toast.makeText(context, "Ошибка обработки кисти: ${error.localizedMessage ?: "неизвестно"}", Toast.LENGTH_LONG).show()
                                                } finally {
                                                    renderedResult?.takeIf { it !== base && it !== photo && !it.isRecycled }?.recycle()
                                                    if (previewBitmapToRelease != null && previewBitmapToRelease !== base && !previewBitmapToRelease.isRecycled) previewBitmapToRelease.recycle()
                                                    if (previewOriginalToRelease != null && previewOriginalToRelease !== photo && previewOriginalToRelease !== previewBitmapToRelease && !previewOriginalToRelease.isRecycled) previewOriginalToRelease.recycle()
                                                    // Shared stroke references are cleared only by their owner.
                                                    // An obsolete job must never erase a newer gesture's resources.
                                                    if (strokeBase === base) {
                                                        if (previewBase === previewBitmapToRelease) previewBase = null
                                                        if (previewOriginal === previewOriginalToRelease) previewOriginal = null
                                                        strokeBase = null
                                                    }
                                                    if (brushRenderJob === thisJob) {
                                                        livePreview = null
                                                        brushRenderJob = null
                                                        brushBusy = false
                                                    }
                                                }
                                            }
                                        } else {
                                            livePreview = null
                                            // Even a gesture that maps outside the photo must wait for
                                            // asynchronous preview setup to release any temporary bitmaps.
                                            setupToJoin?.cancel()
                                            previewToJoin?.cancel()
                                            // Capture the cancelled gesture's identity before suspending.
                                            // Reading strokeBase after join could accidentally adopt a newer stroke.
                                            val sourceBitmap = strokeBase
                                            val untouchedBitmap = original
                                            // Retain this gesture's preview references before another gesture
                                            // can replace the shared fields while cleanup is waiting for jobs.
                                            val previewBitmapToRelease = previewBase
                                            val previewOriginalToRelease = previewOriginal
                                            scope.launch {
                                                previewToJoin?.join()
                                                setupToJoin?.join()
                                                if (previewBitmapToRelease != null && previewBitmapToRelease !== sourceBitmap && !previewBitmapToRelease.isRecycled) previewBitmapToRelease.recycle()
                                                if (previewOriginalToRelease != null && previewOriginalToRelease !== untouchedBitmap && previewOriginalToRelease !== previewBitmapToRelease && !previewOriginalToRelease.isRecycled) previewOriginalToRelease.recycle()
                                                if (sourceBitmap != null && strokeBase === sourceBitmap) {
                                                    if (previewBase === previewBitmapToRelease) previewBase = null
                                                    if (previewOriginal === previewOriginalToRelease) previewOriginal = null
                                                    strokeBase = null
                                                }
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        pendingPreview = null
                                        val cancelledPreviewJob = previewJob
                                        cancelledPreviewJob?.cancel()
                                        val cancelledSetupJob = previewSetupJob
                                        cancelledSetupJob?.cancel()
                                        previewSetupJob = null
                                        previewSequence.incrementAndGet()
                                        val sourceBitmap = strokeBase
                                        val untouchedBitmap = original
                                        // Capture before suspension: a following gesture may replace
                                        // the shared preview fields, but these bitmaps still belong here.
                                        val previewBitmapToRelease = previewBase
                                        val previewOriginalToRelease = previewOriginal
                                        scope.launch {
                                            cancelledPreviewJob?.join()
                                            cancelledSetupJob?.join()
                                            if (previewBitmapToRelease != null && previewBitmapToRelease !== sourceBitmap && !previewBitmapToRelease.isRecycled) previewBitmapToRelease.recycle()
                                            if (previewOriginalToRelease != null && previewOriginalToRelease !== untouchedBitmap && previewOriginalToRelease !== previewBitmapToRelease && !previewOriginalToRelease.isRecycled) previewOriginalToRelease.recycle()
                                            if (sourceBitmap != null && strokeBase === sourceBitmap) {
                                                if (previewBase === previewBitmapToRelease) previewBase = null
                                                if (previewOriginal === previewOriginalToRelease) previewOriginal = null
                                                livePreview = null
                                                strokeBase = null
                                            }
                                        }
                                    }
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val photo = original
                    if (photo == null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("✦", color = Color(0xFFFFC46B), style = MaterialTheme.typography.displayLarge)
                            Text("Твоя фотография", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Выбери снимок, чтобы начать редактирование", color = Color(0xFF687386), textAlign = TextAlign.Center)
                            Spacer(Modifier.height(18.dp))
                            Button(onClick = { picker.launch("image/*") }, enabled = editorControlsEnabled) { Text("Выбрать фото") }
                        }
                    } else {
                        val renderSource = livePreview ?: manualEdits ?: photo
                        val renderFaces = if (livePreview == null) detectedFaces else emptyList()
                        var rendered by remember { mutableStateOf<Bitmap?>(null) }
                        var renderedForPhoto by remember { mutableStateOf<Bitmap?>(null) }
                        var renderedForSource by remember { mutableStateOf<Bitmap?>(null) }
                        LaunchedEffect(photo, renderSource, selected, brightness, saturation, warmth, photoFinish, showOriginal, faceSettings, renderFaces, portraitMask, backgroundBlur, hairMask, selectedHairColor, portraitDetail, hairSmoothness, hairShine) {
                            // A previous preview is recycled when its source bitmap changes.
                            // Switch the displayed reference to the new source first, otherwise
                            // Compose can briefly try to draw that already-recycled preview.
                            if (renderedForPhoto !== photo || renderedForSource !== renderSource) {
                                rendered = renderSource
                                renderedForPhoto = photo
                                renderedForSource = renderSource
                            }
                            // Coalesce rapid slider updates into the next display frame.
                            // LaunchedEffect cancellation then discards superseded renders before CPU work starts.
                            withFrameNanos { }
                            if (showOriginal) {
                                rendered = photo
                            } else {
                                var pendingBitmap: Bitmap? = null
                                try {
                                    val result = withContext(Dispatchers.Default) {
                                        val renderContext = currentCoroutineContext()
                                        renderPreviewBitmap(
                                            renderSource, selected, brightness, saturation, warmth, photoFinish,
                                            renderFaces, faceSettings, portraitMask, backgroundBlur, hairMask,
                                            selectedHairColor, hairSmoothness, hairShine, portraitDetail
                                        ) { renderContext.ensureActive() }.also { pendingBitmap = it }
                                    }
                                    currentCoroutineContext().ensureActive()
                                    rendered = result
                                    pendingBitmap = null
                                } catch (_: OutOfMemoryError) {
                                    // Keep the editor alive if an effect preview cannot be allocated.
                                    rendered = renderSource
                                    Toast.makeText(context, "Недостаточно памяти для предпросмотра. Фото оставлено без эффекта.", Toast.LENGTH_LONG).show()
                                } finally {
                                    pendingBitmap?.let {
                                        if (it !== photo && it !== renderSource && !it.isRecycled) it.recycle()
                                    }
                                }
                            }
                        }
                        // A Bitmap handed to Compose belongs to the displayed frame.
                        // Explicit recycle here races BitmapPainter during recomposition.
                        val previewBitmap = rendered ?: photo
                        if (previewBitmap != null) Image(
                            bitmap = previewBitmap.asImageBitmap(),
                            contentDescription = "Предпросмотр фотографии",
                            modifier = Modifier.fillMaxSize().padding(7.dp).graphicsLayer {
                                scaleX = if (tab == EditorTab.TRANSFORM) photoFinish.cropZoom else previewZoom
                                scaleY = if (tab == EditorTab.TRANSFORM) photoFinish.cropZoom else previewZoom
                                translationX = if (tab == EditorTab.TRANSFORM) photoFinish.cropOffsetX else previewPanX
                                translationY = if (tab == EditorTab.TRANSFORM) photoFinish.cropOffsetY else previewPanY
                            },
                            contentScale = ContentScale.Fit
                        )
                        if (tab == EditorTab.TRANSFORM && showCropGrid && !showOriginal && previewBitmap != null) {
                            Canvas(Modifier.fillMaxSize().padding(7.dp)) {
                                val image = previewBitmap
                                if (image != null && image.width > 0 && image.height > 0) {
                                    // Match ContentScale.Fit: guides must follow the actual photo,
                                    // not the empty letterbox area around it.
                                    val fit = minOf(size.width / image.width, size.height / image.height)
                                    val photoWidth = image.width * fit
                                    val photoHeight = image.height * fit
                                    val left = (size.width - photoWidth) * 0.5f
                                    val top = (size.height - photoHeight) * 0.5f
                                    val right = left + photoWidth
                                    val bottom = top + photoHeight
                                    val guide = Color.White.copy(alpha = 0.82f)
                                    val shadow = Color.Black.copy(alpha = 0.38f)
                                    cropGuide.fractions.forEach { fraction ->
                                        val x = left + photoWidth * fraction
                                        val y = top + photoHeight * fraction
                                        drawLine(shadow, Offset(x + 1f, top), Offset(x + 1f, bottom), strokeWidth = 2.5f)
                                        drawLine(shadow, Offset(left, y + 1f), Offset(right, y + 1f), strokeWidth = 2.5f)
                                        drawLine(guide, Offset(x, top), Offset(x, bottom), strokeWidth = 1f)
                                        drawLine(guide, Offset(left, y), Offset(right, y), strokeWidth = 1f)
                                    }
                                    if (cropGuide.diagonal) {
                                        drawLine(shadow, Offset(left + 1f, top + 1f), Offset(right + 1f, bottom + 1f), strokeWidth = 2.5f)
                                        drawLine(shadow, Offset(right + 1f, top + 1f), Offset(left + 1f, bottom + 1f), strokeWidth = 2.5f)
                                        drawLine(guide, Offset(left, top), Offset(right, bottom), strokeWidth = 1f)
                                        drawLine(guide, Offset(right, top), Offset(left, bottom), strokeWidth = 1f)
                                    }
                                }
                            }
                        }
                        if (showOriginal) {
                            Surface(
                                Modifier.align(Alignment.TopStart).padding(12.dp),
                                color = Color(0xCCFFFFFF), shape = RoundedCornerShape(8.dp)
                            ) { Text("ОРИГИНАЛ", Modifier.padding(horizontal = 10.dp, vertical = 5.dp), color = Color(0xFF202536), style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                    if (busy || brushBusy || ageBusy) {
                        CircularProgressIndicator(
                            Modifier.align(Alignment.Center),
                            color = Color(0xFFFFC46B)
                        )
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth().heightIn(max = panelMaxHeight),
                    color = Color(0xFFF7F8FC),
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    shadowElevation = 10.dp,
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5E7EF))
                ) {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(tab.title.uppercase(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text(
                                if (tab == EditorTab.LOOKS) "Выбери образ" else "Проведи пальцем по фото или выбери эффект",
                                color = Color(0xFF687386),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        LazyRow(
                            state = categoryListState,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(visibleTabs, key = { it.name }) { item ->
                                EditorToolTile(item = item, selected = tab == item, enabled = editorControlsEnabled,
                                    tileWidth = if (expandedLayout) 72.dp else 62.dp) { tab = item }
                            }
                        }
                        Divider(color = Color(0xFFE5E7EF), modifier = Modifier.padding(top = 6.dp))
                        Column(
                            Modifier.fillMaxWidth()
                                .heightIn(max = (panelMaxHeight - 48.dp).coerceAtLeast(100.dp))
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                    when (tab) {
                        EditorTab.LOOKS -> {
                            Text("ГОТОВЫЕ ОБРАЗЫ", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            // Compose only visible look cards. Each card builds a filtered
                            // thumbnail asynchronously, so eagerly composing all twelve
                            // caused needless image scaling and CPU spikes on tab entry.
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(beautyPresets, key = { it.title }) { look ->
                                    BeautyPresetCard(
                                        photo = original,
                                        preset = look,
                                        selected = selectedBeautyPreset == look.title,
                                        faces = detectedFaces,
                                        enabled = editorControlsEnabled
                                    ) {
                                        if (detectedFaces.isEmpty()) {
                                            Toast.makeText(context, "Лицо не распознано. Готовый образ не применён.", Toast.LENGTH_LONG).show()
                                            return@BeautyPresetCard
                                        }
                                        selected = Preset.ORIGINAL
                                        brightness = 0f
                                        saturation = 1f
                                        warmth = 0f
                                        selectedBeautyPreset = look.title
                                        // Every preset is a stack of local facial effects.
                                        // No brightness, temperature or saturation change is applied to the photo.
                                        faceSettings = List(detectedFaces.size) {
                                            FaceEffectSettings(
                                                smoothing = look.smoothing,
                                                blush = look.blush,
                                                lipstick = look.lipstick,
                                                eyeBrightening = look.eyes,
                                                wrinkleReduction = look.wrinkleReduction,
                                                shineControl = look.shineControl,
                                                foundation = look.foundation,
                                                cheekLift = look.cheekLift,
                                                eyeClarity = look.eyeClarity
                                            )
                                        }
                                        selectedFaceIndex = -1
                                    }
                                }
                            }
                        }
                        EditorTab.FILTERS -> {
                            Text("ЦВЕТОВЫЕ ФИЛЬТРЫ", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                VISIBLE_PRESETS.forEach { preset ->
                                    FilterChip(selected = selected == preset, onClick = { selected = preset }, label = { Text(preset.title) }, enabled = editorControlsEnabled)
                                }
                            }
                        }
                        EditorTab.HAIR -> {
                            Text("ИНСТРУМЕНТЫ ДЛЯ ВОЛОС", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            if (hairMask == null) {
                                Text("Сначала распознаём волосы, затем выбираем цвет. Фото остаётся сверху.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                Button(
                                    onClick = { startHairSegmentation() },
                                    enabled = original != null && editorControlsEnabled && hairSegmenter != null
                                ) {
                                    if (hairBusy || hairModelLoading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    else Text("Распознать волосы")
                                }
                            } else {
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    HairTool.entries.forEach { tool ->
                                        Card(
                                            modifier = Modifier.width(94.dp).height(76.dp).clickable(enabled = editorControlsEnabled) { selectedHairTool = tool }
                                                .semantics {
                                                    contentDescription = "Инструмент для волос: ${tool.title}"
                                                    this.selected = selectedHairTool == tool
                                                },
                                            shape = RoundedCornerShape(14.dp),
                                            border = if (selectedHairTool == tool) androidx.compose.foundation.BorderStroke(2.dp, Color(0xFF6B63D9)) else androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5E8F0)),
                                            colors = CardDefaults.cardColors(containerColor = if (selectedHairTool == tool) Color(0xFFECEBFF) else Color.White)
                                        ) {
                                            Column(Modifier.fillMaxSize().padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                                Text(tool.icon, style = MaterialTheme.typography.titleLarge, color = Color(0xFF5148C8))
                                                Text(tool.title, style = MaterialTheme.typography.labelSmall, color = Color(0xFF596276), textAlign = TextAlign.Center, maxLines = 2)
                                            }
                                        }
                                    }
                                }
                                when (selectedHairTool) {
                                    HairTool.VOLUME -> {
                                        Text("Проведи по корням в направлении, куда нужно добавить объём. Изменения ограничены распознанной областью волос.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                        AdjustmentSlider("Сила увеличения", brushStrength, 0.10f..0.75f, enabled = editorControlsEnabled) { updateHairBrushSettings(strength = it) }
                                        AdjustmentSlider("Размер области", brushSize, 12f..72f, enabled = editorControlsEnabled) { updateHairBrushSettings(size = it) }
                                    }
                                    HairTool.VOLUME_REDUCE -> {
                                        Text("Начинай штрих с внешнего края пышного участка и веди внутрь причёски. Инструмент уменьшает объём в пределах маски волос.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                        AdjustmentSlider("Сила уменьшения", brushStrength, 0.10f..0.75f, enabled = editorControlsEnabled) { updateHairBrushSettings(strength = it) }
                                        AdjustmentSlider("Размер области", brushSize, 12f..72f, enabled = editorControlsEnabled) { updateHairBrushSettings(size = it) }
                                    }
                                    HairTool.FLYAWAYS -> {
                                        Text("Проводи кистью по отдельным торчащим волоскам. Инструмент заменяет их текстурой рядом; лучше работать короткими штрихами.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                        AdjustmentSlider("Сила удаления", brushStrength, 0.15f..1f, enabled = editorControlsEnabled) { updateHairBrushSettings(strength = it) }
                                        AdjustmentSlider("Размер кисти", brushSize, 5f..28f, enabled = editorControlsEnabled) { updateHairBrushSettings(size = it) }
                                    }
                                    HairTool.POLISH -> {
                                        Text("Проводи кистью по участкам волос, которые нужно слегка пригладить. Кожа и фон за пределами маски не затрагиваются.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                        AdjustmentSlider("Сила приглаживания", brushStrength, 0.10f..0.85f, enabled = editorControlsEnabled) { updateHairBrushSettings(strength = it) }
                                        AdjustmentSlider("Размер кисти", brushSize, 8f..56f, enabled = editorControlsEnabled) { updateHairBrushSettings(size = it) }
                                        Text("Общая мягкая обработка всей маски волос. Настройка применяется ко всей распознанной причёске", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                        AdjustmentSlider("Общее сглаживание волос", hairSmoothness, 0f..1f, enabled = editorControlsEnabled) { hairSmoothness = it }
                                    }
                                    HairTool.SHINE -> {
                                        Text("Общий блеск всей маски волос и локальная кисть для отдельных прядей. Кисть не выходит за распознанные волосы.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                        AdjustmentSlider("Общий блеск", hairShine, 0f..1f, enabled = editorControlsEnabled) { hairShine = it }
                                        AdjustmentSlider("Сила кисти блеска", brushStrength, 0.10f..0.75f, enabled = editorControlsEnabled) { updateHairBrushSettings(strength = it) }
                                        AdjustmentSlider("Размер кисти блеска", brushSize, 8f..56f, enabled = editorControlsEnabled) { updateHairBrushSettings(size = it) }
                                    }
                                    HairTool.TEXTURE -> {
                                        Text("Локально подчёркивает естественные пряди и микроконтраст волос. Кожа и фон защищены сегментацией.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                        AdjustmentSlider("Сила текстуры", brushStrength, 0.10f..0.80f, enabled = editorControlsEnabled) { updateHairBrushSettings(strength = it) }
                                        AdjustmentSlider("Размер кисти текстуры", brushSize, 6f..48f, enabled = editorControlsEnabled) { updateHairBrushSettings(size = it) }
                                    }
                                    HairTool.DENSITY -> {
                                        Text("Мягко уплотняет визуально редкие участки и корни, сохраняя яркие блики отдельных прядей. Работает только внутри маски волос.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                        AdjustmentSlider("Сила плотности", brushStrength, 0.05f..0.45f, enabled = editorControlsEnabled) { updateHairBrushSettings(strength = it) }
                                        AdjustmentSlider("Размер кисти плотности", brushSize, 8f..52f, enabled = editorControlsEnabled) { updateHairBrushSettings(size = it) }
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        val defaults = when (selectedHairTool) {
                                            HairTool.VOLUME -> 28f to 0.55f
                                            HairTool.VOLUME_REDUCE -> 28f to 0.45f
                                            HairTool.FLYAWAYS -> 12f to 0.70f
                                            HairTool.POLISH -> 24f to 0.55f
                                            HairTool.SHINE -> 28f to 0.55f
                                            HairTool.TEXTURE -> 20f to 0.55f
                                            HairTool.DENSITY -> 22f to 0.30f
                                        }
                                        brushSize = defaults.first
                                        brushStrength = defaults.second
                                        hairBrushSettings = hairBrushSettings + (selectedHairTool to defaults)
                                    },
                                    enabled = editorControlsEnabled,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Сбросить настройки этой кисти") }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { hairSmoothness = 0f; hairShine = 0f },
                                        enabled = editorControlsEnabled,
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Сбросить общие эффекты") }
                                    OutlinedButton(
                                        onClick = { hairMask = null; selectedHairColor = null; hairSmoothness = 0f; hairShine = 0f },
                                        enabled = editorControlsEnabled,
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Перераспознать волосы") }
                                }
                                Text("Окрашивание вынесено в отдельный раздел, чтобы инструменты формы и цвета не смешивались.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                OutlinedButton(onClick = { tab = EditorTab.HAIR_COLOR }, enabled = editorControlsEnabled) { Text("Перейти к цвету волос") }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = pushBitmapHistory(redoStack, manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = editorControlsEnabled && undoStack.isNotEmpty()) { Text("↶ Отменить") }
                                    OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = pushBitmapHistory(undoStack, manualEdits ?: original!!); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = editorControlsEnabled && redoStack.isNotEmpty()) { Text("↷ Повторить") }
                                    TextButton(onClick = { hairSmoothness = 0f; hairShine = 0f; manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }, enabled = editorControlsEnabled) { Text("Сбросить все локальные правки") }
                                }
                                Text("Объём, приглаживание и ретушь отдельных волосков работают по распознанной области или кисти. Окрашивание находится в отдельном разделе. Новая форма причёски не подменяется фальшивым эффектом.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        EditorTab.HAIR_COLOR -> {
                            Text("ЦВЕТ ВОЛОС", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            if (hairMask == null) {
                                Text("Сначала отделим волосы от фона, чтобы окрашивание не затронуло лицо и одежду.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                Button(
                                    onClick = { startHairSegmentation() },
                                    enabled = original != null && editorControlsEnabled
                                ) {
                                    if (hairBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    else Text("Распознать волосы")
                                }
                            } else {
                                Text("Выбери оттенок. Маска ограничивает окрашивание распознанными волосами.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    hairColors.forEach { (name, color) ->
                                        Column(
                                            Modifier.width(72.dp)
                                                .clickable(enabled = editorControlsEnabled) { selectedHairColor = color }
                                                .semantics {
                                                    contentDescription = "Оттенок волос: $name"
                                                    this.selected = selectedHairColor == color
                                                },
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Box(Modifier.size(48.dp).background(Color(color), CircleShape), contentAlignment = Alignment.Center) {
                                                if (selectedHairColor == color) Text("✓", color = Color(0xFF202536), fontWeight = FontWeight.Bold)
                                            }
                                            Text(name, color = Color(0xFF596276), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                        }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { selectedHairColor = null }, enabled = editorControlsEnabled) { Text("Оригинальный цвет") }
                                    TextButton(onClick = { hairMask = null; selectedHairColor = null }, enabled = editorControlsEnabled) { Text("Сбросить маску") }
                                }
                            }
                        }
                        EditorTab.RETOUCH -> {
                            Text("РЕТУШЬ И ВОССТАНОВЛЕНИЕ", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = retouchMode == RetouchMode.HEAL, onClick = { retouchMode = RetouchMode.HEAL }, label = { Text("Лечение дефектов") }, enabled = editorControlsEnabled)
                                FilterChip(selected = retouchMode == RetouchMode.ERASE, onClick = { retouchMode = RetouchMode.ERASE }, label = { Text("Стереть правки") }, enabled = editorControlsEnabled)
                            }
                            Text(
                                if (retouchMode == RetouchMode.HEAL) "Проводи по прыщикам и небольшим пятнам. Кисть берёт текстуру рядом и мягко перекрывает дефект."
                                else "Возвращает исходные пиксели под кистью, отменяя локальные изменения, включая ретушь, деформацию и эффект возраста. Общие фильтры, макияж и настройки лица сохраняются.",
                                color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall
                            )
                            AdjustmentSlider("Размер кисти", brushSize, 8f..64f, enabled = editorControlsEnabled) { updateRetouchBrushSettings(size = it) }
                            if (retouchMode == RetouchMode.ERASE) {
                                AdjustmentSlider("Сила восстановления", brushStrength, 0.1f..1f, enabled = editorControlsEnabled) { updateRetouchBrushSettings(strength = it) }
                            } else {
                                AdjustmentSlider("Сила ретуши", brushStrength, 0.15f..1f, enabled = editorControlsEnabled) { updateRetouchBrushSettings(strength = it) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = pushBitmapHistory(redoStack, manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = editorControlsEnabled && undoStack.isNotEmpty()) { Text("↶ Отменить") }
                                OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = pushBitmapHistory(undoStack, manualEdits ?: original!!); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = editorControlsEnabled && redoStack.isNotEmpty()) { Text("↷ Повторить") }
                                TextButton(onClick = { manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }, enabled = editorControlsEnabled) { Text("Сбросить все локальные правки") }
                            }
                        }
                        EditorTab.LIGHT -> {
                            AdjustmentSlider("Яркость", brightness, -0.35f..0.35f, enabled = editorControlsEnabled) { brightness = it }
                            AdjustmentSlider("Контраст", photoFinish.contrast, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(contrast = it) }
                            AdjustmentSlider("Света", photoFinish.highlights, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(highlights = it) }
                            AdjustmentSlider("Тени", photoFinish.shadows, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(shadows = it) }
                            AdjustmentSlider("Белые", photoFinish.whites, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(whites = it) }
                            AdjustmentSlider("Чёрные", photoFinish.blacks, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(blacks = it) }
                            Divider(color = Color(0xFFE8EAF1))
                            Text("ТОНОВАЯ КРИВАЯ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            AdjustmentSlider("Поднять / углубить тени", photoFinish.shadowLift, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(shadowLift = it) }
                            AdjustmentSlider("Контраст средних тонов", photoFinish.midtoneContrast, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(midtoneContrast = it) }
                            AdjustmentSlider("Сжать / раскрыть света", photoFinish.highlightRollOff, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(highlightRollOff = it) }
                            Divider(color = Color(0xFFE8EAF1))
                            Text("ФИНИШ ФОТОГРАФИИ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            AdjustmentSlider("Виньетка", photoFinish.vignette, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(vignette = it) }
                            AdjustmentSlider("Центр виньетки по горизонтали", photoFinish.vignetteCenterX, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(vignetteCenterX = it) }
                            AdjustmentSlider("Центр виньетки по вертикали", photoFinish.vignetteCenterY, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(vignetteCenterY = it) }
                            AdjustmentSlider("Форма виньетки", photoFinish.vignetteRoundness, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(vignetteRoundness = it) }
                            AdjustmentSlider("Растушёвка виньетки", photoFinish.vignetteFeather, 0.15f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(vignetteFeather = it) }
                            AdjustmentSlider("Плёночное зерно", photoFinish.grain, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(grain = it) }
                            AdjustmentSlider("Размер зерна", photoFinish.grainSize, 1f..4f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(grainSize = it) }
                            AdjustmentSlider("Цветное зерно", photoFinish.grainChroma, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(grainChroma = it) }
                            AdjustmentSlider("Уменьшить яркостный шум", photoFinish.noiseReduction, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(noiseReduction = it) }
                            AdjustmentSlider("Уменьшить цветной шум", photoFinish.chromaNoiseReduction, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(chromaNoiseReduction = it) }
                            Divider(color = Color(0xFFE8EAF1))
                            Text("ДЕТАЛИ И РЕЗКОСТЬ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            AdjustmentSlider("Чёткость", photoFinish.clarity, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(clarity = it) }
                            AdjustmentSlider("Резкость", photoFinish.sharpness, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(sharpness = it) }
                            AdjustmentSlider("Убрать дымку", photoFinish.dehaze, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(dehaze = it) }
                            AdjustmentSlider("Мягкое свечение", photoFinish.softGlow, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(softGlow = it) }
                            Divider(color = Color(0xFFE8EAF1))
                            Text("СВЕТОВЫЕ ГРАДИЕНТЫ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            AdjustmentSlider("Радиальный свет", photoFinish.radialLight, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(radialLight = it) }
                            AdjustmentSlider("Линейный градиент", photoFinish.linearLight, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(linearLight = it) }
                            AdjustmentSlider("Цветовой акцент в центре", photoFinish.centerColor, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(centerColor = it) }
                            AdjustmentSlider("Автоуровни", photoFinish.autoLevels, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(autoLevels = it) }
                        }
                        EditorTab.COLOR -> {
                            AdjustmentSlider("Насыщенность", saturation, 0f..2f, enabled = editorControlsEnabled) { saturation = it }
                            AdjustmentSlider("Теплота", warmth, -0.5f..0.5f, enabled = editorControlsEnabled) { warmth = it }
                            AdjustmentSlider("Автобаланс белого", photoFinish.autoWhiteBalance, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(autoWhiteBalance = it) }
                            AdjustmentSlider("Сочность цвета", photoFinish.vibrance, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(vibrance = it) }
                            AdjustmentSlider("Зелёный ↔ пурпурный", photoFinish.tint, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(tint = it) }
                            AdjustmentSlider("Матовость", photoFinish.fade, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(fade = it) }
                            Divider(color = Color(0xFFE8EAF1))
                            Text("ВЫБОРОЧНЫЙ ЦВЕТ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            AdjustmentSlider("Тёплые оттенки и кожа", photoFinish.warmColorSaturation, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(warmColorSaturation = it) }
                            AdjustmentSlider("Зелёные оттенки", photoFinish.greenSaturation, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(greenSaturation = it) }
                            AdjustmentSlider("Синие оттенки", photoFinish.blueSaturation, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(blueSaturation = it) }
                            AdjustmentSlider("Красные оттенки", photoFinish.redSaturation, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(redSaturation = it) }
                            AdjustmentSlider("Бирюзовые оттенки", photoFinish.cyanSaturation, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(cyanSaturation = it) }
                            AdjustmentSlider("Фиолетовые оттенки", photoFinish.purpleSaturation, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(purpleSaturation = it) }
                            Divider(color = Color(0xFFE8EAF1))
                            Text("СДВИГ ОТТЕНКОВ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            AdjustmentSlider("Тёплые оттенки", photoFinish.warmHueShift, -35f..35f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(warmHueShift = it) }
                            AdjustmentSlider("Зелёные оттенки", photoFinish.greenHueShift, -45f..45f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(greenHueShift = it) }
                            AdjustmentSlider("Синие оттенки", photoFinish.blueHueShift, -45f..45f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(blueHueShift = it) }
                            AdjustmentSlider("Красные оттенки", photoFinish.redHueShift, -35f..35f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(redHueShift = it) }
                            AdjustmentSlider("Бирюзовые оттенки", photoFinish.cyanHueShift, -45f..45f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(cyanHueShift = it) }
                            AdjustmentSlider("Фиолетовые оттенки", photoFinish.purpleHueShift, -45f..45f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(purpleHueShift = it) }
                            Divider(color = Color(0xFFE8EAF1))
                            Text("ЦВЕТОВОЙ БАЛАНС", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            AdjustmentSlider("Бирюзовый ↔ красный", photoFinish.cyanRedBalance, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(cyanRedBalance = it) }
                            AdjustmentSlider("Пурпурный ↔ зелёный", photoFinish.magentaGreenBalance, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(magentaGreenBalance = it) }
                            AdjustmentSlider("Жёлтый ↔ синий", photoFinish.yellowBlueBalance, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(yellowBlueBalance = it) }
                            Divider(color = Color(0xFFE8EAF1))
                            Text("КИНОТОНИРОВАНИЕ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            AdjustmentSlider("Холодные тени ↔ тёплые света", photoFinish.splitTone, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(splitTone = it) }
                            Divider(color = Color(0xFFE8EAF1))
                            Text("ОТДЕЛЬНАЯ ТОНАЛЬНАЯ КОРРЕКЦИЯ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            AdjustmentSlider("Теплота теней", photoFinish.shadowWarmth, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(shadowWarmth = it) }
                            AdjustmentSlider("Зелёный ↔ пурпурный в тенях", photoFinish.shadowTint, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(shadowTint = it) }
                            AdjustmentSlider("Теплота светов", photoFinish.highlightWarmth, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(highlightWarmth = it) }
                            AdjustmentSlider("Зелёный ↔ пурпурный в светах", photoFinish.highlightTint, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(highlightTint = it) }
                            Divider(color = Color(0xFFE8EAF1))
                            Text("СВЕТЛОТА ОТДЕЛЬНЫХ ЦВЕТОВ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            AdjustmentSlider("Светлота кожи и тёплых оттенков", photoFinish.warmLuminance, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(warmLuminance = it) }
                            AdjustmentSlider("Светлота зелёных оттенков", photoFinish.greenLuminance, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(greenLuminance = it) }
                            AdjustmentSlider("Светлота синих оттенков", photoFinish.blueLuminance, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(blueLuminance = it) }
                        }
                        EditorTab.SKIN -> {
                            FaceSelector(original, detectedFaces, selectedFaceIndex, enabled = editorControlsEnabled, onReset = { resetSelectedFaceSettings() }) { selectedFaceIndex = it }
                            if (detectedFaces.isEmpty()) {
                                Text("Сначала выбери фотографию, на которой хорошо видно лицо. После распознавания станут доступны настройки кожи.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            } else {
                                AdjustmentSlider("Сглаживание кожи", activeSettings.smoothing, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(smoothing = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Смягчить мелкие морщины", activeSettings.wrinkleReduction, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(wrinkleReduction = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Осветлить область под глазами", activeSettings.underEyeBrightening, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(underEyeBrightening = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Уменьшить покраснения", activeSettings.rednessReduction, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(rednessReduction = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Убрать жирный блеск", activeSettings.shineControl, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(shineControl = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Осветлить белки глаз", activeSettings.eyeWhitesBrightening, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(eyeWhitesBrightening = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Чёткость глаз", activeSettings.eyeClarity, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(eyeClarity = value.coerceIn(0f, 1f)) }
                                }
                                Text(if (selectedFaceIndex == -1) "Настройка применяется ко всем найденным лицам." else "Настройка применяется только к лицу ${selectedFaceIndex + 1}.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                Divider(color = Color(0xFFE8EAF1))
                                Text("Локальная кисть", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(selected = selectedSkinTool == SkinTool.HEAL, onClick = { selectedSkinTool = SkinTool.HEAL }, label = { Text("Удалить дефекты") }, enabled = editorControlsEnabled)
                                    FilterChip(selected = selectedSkinTool == SkinTool.SMOOTH, onClick = { selectedSkinTool = SkinTool.SMOOTH }, label = { Text("Сгладить текстуру") }, enabled = editorControlsEnabled)
                                    FilterChip(selected = selectedSkinTool == SkinTool.EVEN, onClick = { selectedSkinTool = SkinTool.EVEN }, label = { Text("Выровнять тон") }, enabled = editorControlsEnabled)
                                    FilterChip(selected = selectedSkinTool == SkinTool.REDNESS, onClick = { selectedSkinTool = SkinTool.REDNESS }, label = { Text("Убрать красноту") }, enabled = editorControlsEnabled)
                                    FilterChip(selected = selectedSkinTool == SkinTool.DODGE, onClick = { selectedSkinTool = SkinTool.DODGE }, label = { Text("Осветлить") }, enabled = editorControlsEnabled)
                                    FilterChip(selected = selectedSkinTool == SkinTool.BURN, onClick = { selectedSkinTool = SkinTool.BURN }, label = { Text("Затемнить") }, enabled = editorControlsEnabled)
                                    FilterChip(selected = selectedSkinTool == SkinTool.SHARPEN, onClick = { selectedSkinTool = SkinTool.SHARPEN }, label = { Text("Вернуть текстуру") }, enabled = editorControlsEnabled)
                                }
                                Text(when (selectedSkinTool) {
                                    SkinTool.SMOOTH -> "Мягко сглаживай мелкую текстуру кожи. Кисть ограничена маской лица и сохраняет естественный цвет."
                                    SkinTool.EVEN -> "Локально выравнивай пятнистый тон кожи. Билатеральное смешивание сохраняет контуры и не затрагивает области вне маски лица."
                                    SkinTool.REDNESS -> "Убирай избыточную красноту точечно, сохраняя яркость и естественный оттенок. Коррекция работает только внутри маски лица."
                                    SkinTool.DODGE -> "Локально осветляй выбранные участки кожи. Яркость плавно затухает к краям кисти, фон не затрагивается."
                                    SkinTool.BURN -> "Локально затемняй участки кожи для мягкой ручной проработки света и теней. Обработка ограничена маской лица."
                                    SkinTool.SHARPEN -> "Верни мелкие детали и микроконтраст на выбранных участках после сильного сглаживания. Кисть не выходит за маску лица."
                                    else -> "Проводи по небольшим прыщикам и пятнам. Область обработки ограничена зоной распознанного лица."
                                }, color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                AdjustmentSlider("Размер кисти", brushSize, 8f..64f, enabled = editorControlsEnabled) { updateSkinBrushSettings(size = it) }
                                AdjustmentSlider(when (selectedSkinTool) {
                                    SkinTool.SMOOTH -> "Сила сглаживания"
                                    SkinTool.EVEN -> "Сила выравнивания тона"
                                    SkinTool.REDNESS -> "Сила коррекции красноты"
                                    SkinTool.DODGE -> "Сила осветления"
                                    SkinTool.BURN -> "Сила затемнения"
                                    SkinTool.SHARPEN -> "Сила восстановления текстуры"
                                    else -> "Сила удаления дефектов"
                                }, brushStrength, 0.15f..1f, enabled = editorControlsEnabled) { updateSkinBrushSettings(strength = it) }
                                OutlinedButton(
                                    onClick = {
                                        val defaults = when (selectedSkinTool) {
                                            SkinTool.HEAL -> 18f to 0.75f
                                            SkinTool.SMOOTH -> 30f to 0.45f
                                            SkinTool.EVEN -> 34f to 0.38f
                                            SkinTool.REDNESS -> 28f to 0.42f
                                            SkinTool.DODGE -> 24f to 0.35f
                                            SkinTool.BURN -> 24f to 0.35f
                                            SkinTool.SHARPEN -> 24f to 0.35f
                                        }
                                        brushSize = defaults.first
                                        brushStrength = defaults.second
                                        skinBrushSettings = skinBrushSettings + (selectedSkinTool to defaults)
                                    },
                                    enabled = editorControlsEnabled,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Сбросить настройки кисти кожи") }
                            }
                        }
                        EditorTab.MAKEUP -> {
                            FaceSelector(original, detectedFaces, selectedFaceIndex, enabled = editorControlsEnabled, onReset = { resetSelectedFaceSettings() }) { selectedFaceIndex = it }
                            if (detectedFaces.isEmpty()) {
                                Text("Сначала выбери фотографию, на которой хорошо видно лицо. Макияж появится после распознавания.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            } else {
                                AdjustmentSlider("Естественный загар", activeSettings.tan, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(tan = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Консилер под глазами", activeSettings.concealer, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(concealer = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Тональная основа", activeSettings.foundation, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(foundation = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Контуринг скул", activeSettings.contour, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(contour = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Хайлайтер", activeSettings.highlight, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(highlight = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Румяна", activeSettings.blush, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(blush = value.coerceIn(0f, 1f)) }
                                }
                                Text("Оттенок румян", color = Color(0xFF687386), style = MaterialTheme.typography.labelMedium)
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    blushColors.forEach { (name, color) ->
                                        FilterChip(
                                            selected = activeSettings.blushColor == color,
                                            onClick = { updateFaceSetting { it.copy(blushColor = color) } },
                                            enabled = editorControlsEnabled,
                                            label = { Text(name, maxLines = 1) }
                                        )
                                    }
                                }
                                AdjustmentSlider("Помада", activeSettings.lipstick, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(lipstick = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Насыщенность губ", activeSettings.lipSaturation, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(lipSaturation = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Блеск губ", activeSettings.lipGloss, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(lipGloss = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Контур губ", activeSettings.lipLiner, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(lipLiner = value.coerceIn(0f, 1f)) }
                                }
                                Text("Цвет контура губ", color = Color(0xFF687386), style = MaterialTheme.typography.labelMedium)
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    lipLinerColors.forEach { (name, color) ->
                                        FilterChip(selected = activeSettings.lipLinerColor == color, onClick = { updateFaceSetting { it.copy(lipLinerColor = color) } }, enabled = editorControlsEnabled, label = { Text(name, maxLines = 1) })
                                    }
                                }
                                AdjustmentSlider("Густота ресниц", activeSettings.lashEnhancement, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(lashEnhancement = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Тонировка бровей", activeSettings.eyebrowTint, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(eyebrowTint = value.coerceIn(0f, 1f)) }
                                }
                                Text("Оттенок бровей", color = Color(0xFF687386), style = MaterialTheme.typography.labelMedium)
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    eyebrowColors.forEach { (name, color) ->
                                        FilterChip(
                                            selected = activeSettings.eyebrowColor == color,
                                            onClick = { updateFaceSetting { it.copy(eyebrowColor = color) } },
                                            enabled = editorControlsEnabled,
                                            label = { Text(name, maxLines = 1) }
                                        )
                                    }
                                }
                                Text("Оттенок помады", color = Color(0xFF687386), style = MaterialTheme.typography.labelMedium)
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    lipstickColors.forEach { (name, color) ->
                                        FilterChip(
                                            selected = activeSettings.lipstickColor == color,
                                            onClick = { updateFaceSetting { it.copy(lipstickColor = color) } },
                                            enabled = editorControlsEnabled,
                                            label = { Text(name, maxLines = 1) }
                                        )
                                    }
                                }
                                AdjustmentSlider("Осветление глаз", activeSettings.eyeBrightening, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(eyeBrightening = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Отбеливание зубов", activeSettings.teethWhitening, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(teethWhitening = value.coerceIn(0f, 1f)) }
                                }
                                Text("Осветляются только светлые нейтральные участки внутри контура рта. Если зубы не видны или контур не распознан, эффект не применяется.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                AdjustmentSlider("Подводка верхнего века", activeSettings.eyeLiner, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(eyeLiner = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Тени для век", activeSettings.eyeShadow, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(eyeShadow = value.coerceIn(0f, 1f)) }
                                }
                                Text("Оттенок теней", color = Color(0xFF687386), style = MaterialTheme.typography.labelMedium)
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    eyeShadowColors.forEach { (name, color) ->
                                        FilterChip(
                                            selected = activeSettings.eyeShadowColor == color,
                                            onClick = { updateFaceSetting { it.copy(eyeShadowColor = color) } },
                                            enabled = editorControlsEnabled,
                                            label = { Text(name, maxLines = 1) }
                                        )
                                    }
                                }
                                Text("Цвет подводки", color = Color(0xFF687386), style = MaterialTheme.typography.labelMedium)
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    eyeLinerColors.forEach { (name, color) ->
                                        FilterChip(
                                            selected = activeSettings.eyeLinerColor == color,
                                            onClick = { updateFaceSetting { it.copy(eyeLinerColor = color) } },
                                            enabled = editorControlsEnabled,
                                            label = { Text(name, maxLines = 1) }
                                        )
                                    }
                                }
                                Text(if (selectedFaceIndex == -1) "Макияж применяется ко всем лицам." else "Макияж применяется только к лицу ${selectedFaceIndex + 1}.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        EditorTab.SMILES -> {
                            FaceSelector(original, detectedFaces, selectedFaceIndex, enabled = editorControlsEnabled, onReset = { resetSelectedFaceSettings() }) { selectedFaceIndex = it }
                            if (detectedFaces.isEmpty()) {
                                Text("Для коррекции улыбки нужно распознанное лицо с видимым ртом.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            } else {
                                AdjustmentSlider("Выразительность улыбки", activeSettings.smile, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(smile = value.coerceIn(0f, 1f)) }
                                }
                                Text("Мягко приподнимает уголки рта и немного расширяет область улыбки. Результат зависит от качества распознавания губ.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        EditorTab.FACE -> {
                            if (original != null) FaceDetectionPanel(
                                original!!, detectedFaces, faceDetectionBusy, faceDetectionError
                            ) else Text("Сначала выбери фотографию", color = Color(0xFF687386))
                        }
                        EditorTab.TRANSFORM -> {
                            Text("КОМПОЗИЦИЯ И КАДРИРОВАНИЕ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text("Поворот, выравнивание и обрезка применяются к итоговому кадру после локальной обработки лица и волос. Исходное фото не перезаписывается.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { photoFinish = photoFinish.copy(rotationDegrees = normalizePhotoRotation(photoFinish.rotationDegrees - 90f)) }, enabled = editorControlsEnabled, modifier = Modifier.weight(1f)) { Text("↶ 90°") }
                                OutlinedButton(onClick = { photoFinish = photoFinish.copy(rotationDegrees = normalizePhotoRotation(photoFinish.rotationDegrees + 90f)) }, enabled = editorControlsEnabled, modifier = Modifier.weight(1f)) { Text("90° ↷") }
                                OutlinedButton(onClick = { photoFinish = photoFinish.copy(rotationDegrees = normalizePhotoRotation(photoFinish.rotationDegrees + 180f)) }, enabled = editorControlsEnabled, modifier = Modifier.weight(1f)) { Text("180°") }
                            }
                            AdjustmentSlider("Поворот", photoFinish.rotationDegrees, -180f..180f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(rotationDegrees = it) }
                            AdjustmentSlider("Выравнивание горизонта", photoFinish.straightenDegrees, -15f..15f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(straightenDegrees = it) }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                OutlinedButton(onClick = { photoFinish = photoFinish.copy(straightenDegrees = adjustPhotoStraighten(photoFinish.straightenDegrees, -0.5f)) }, enabled = editorControlsEnabled, modifier = Modifier.weight(1f)) { Text("−0,5°") }
                                OutlinedButton(onClick = { photoFinish = photoFinish.copy(straightenDegrees = 0f) }, enabled = editorControlsEnabled, modifier = Modifier.weight(1f)) { Text("Горизонт 0°") }
                                OutlinedButton(onClick = { photoFinish = photoFinish.copy(straightenDegrees = adjustPhotoStraighten(photoFinish.straightenDegrees, 0.5f)) }, enabled = editorControlsEnabled, modifier = Modifier.weight(1f)) { Text("+0,5°") }
                            }
                            OutlinedButton(
                                onClick = {
                                    val reset = defaultPhotoTransformReset()
                                    photoFinish = photoFinish.copy(
                                        rotationDegrees = reset.rotationDegrees,
                                        straightenDegrees = reset.straightenDegrees,
                                        flipHorizontal = reset.flipHorizontal,
                                        flipVertical = reset.flipVertical,
                                        cropAspectRatio = reset.cropAspectRatio,
                                        cropZoom = reset.cropZoom,
                                        cropOffsetX = reset.cropOffsetX,
                                        cropOffsetY = reset.cropOffsetY
                                    )
                                },
                                enabled = editorControlsEnabled,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Сбросить поворот и кадрирование") }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = photoFinish.flipHorizontal, onClick = { photoFinish = photoFinish.copy(flipHorizontal = !photoFinish.flipHorizontal) }, label = { Text("Отразить ↔") }, enabled = editorControlsEnabled)
                                FilterChip(selected = photoFinish.flipVertical, onClick = { photoFinish = photoFinish.copy(flipVertical = !photoFinish.flipVertical) }, label = { Text("Отразить ↕") }, enabled = editorControlsEnabled)
                            }
                            Divider(color = Color(0xFFE8EAF1))
                            Text("ФОРМАТ КАДРА", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                listOf(
                                    "Свободно" to 0f, "1:1" to 1f, "4:5" to 0.8f, "3:4" to 0.75f,
                                    "2:3" to (2f / 3f), "9:16" to (9f / 16f), "3:2" to 1.5f,
                                    "4:3" to (4f / 3f), "5:4" to 1.25f, "16:9" to (16f / 9f),
                                    "21:9" to (21f / 9f)
                                ).forEach { (label, ratio) ->
                                    FilterChip(
                                        selected = kotlin.math.abs(photoFinish.cropAspectRatio - ratio) < 0.001f,
                                        onClick = { photoFinish = photoFinish.copy(cropAspectRatio = ratio) },
                                        label = { Text(label) },
                                        enabled = editorControlsEnabled
                                    )
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                FilterChip(
                                    selected = showCropGrid,
                                    onClick = { showCropGrid = !showCropGrid },
                                    label = { Text(if (showCropGrid) "Сетка включена" else "Показать сетку") },
                                    enabled = editorControlsEnabled
                                )
                                FilterChip(
                                    selected = kotlin.math.abs(photoFinish.cropOffsetX) < 0.001f && kotlin.math.abs(photoFinish.cropOffsetY) < 0.001f,
                                    onClick = { val centered = centerPhotoCrop(photoFinish.cropZoom); photoFinish = photoFinish.copy(cropZoom = centered.zoom, cropOffsetX = centered.offsetX, cropOffsetY = centered.offsetY) },
                                    label = { Text("Центрировать") },
                                    enabled = editorControlsEnabled
                                )
                            }
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                PhotoCropGuide.entries.forEach { guide ->
                                    FilterChip(
                                        selected = cropGuide == guide,
                                        onClick = { cropGuide = guide },
                                        label = { Text(guide.title) },
                                        enabled = editorControlsEnabled
                                    )
                                }
                            }
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                PHOTO_CROP_ZOOM_PRESETS.forEach { zoomPreset ->
                                    FilterChip(
                                        selected = kotlin.math.abs(photoFinish.cropZoom - zoomPreset) < 0.015f,
                                        onClick = { photoFinish = photoFinish.copy(cropZoom = zoomPreset) },
                                        label = { Text(if (zoomPreset == 1f) "1×" else "${zoomPreset}×") },
                                        enabled = editorControlsEnabled
                                    )
                                }
                            }
                            AdjustmentSlider("Приближение кадра", photoFinish.cropZoom, 1f..2.2f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(cropZoom = it) }
                            AdjustmentSlider("Смещение по горизонтали", photoFinish.cropOffsetX, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(cropOffsetX = it) }
                            AdjustmentSlider("Смещение по вертикали", photoFinish.cropOffsetY, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(cropOffsetY = it) }
                            OutlinedButton(onClick = { photoFinish = photoFinish.copy(rotationDegrees = 0f, straightenDegrees = 0f, flipHorizontal = false, flipVertical = false, cropAspectRatio = 0f, cropZoom = 1f, cropOffsetX = 0f, cropOffsetY = 0f) }, enabled = editorControlsEnabled, modifier = Modifier.fillMaxWidth()) { Text("Сбросить поворот и кадрирование") }
                        }
                        EditorTab.FRAME -> {
                            Text("РАМКА И ОФОРМЛЕНИЕ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text("Готовые композиции можно применить одним касанием, а затем отдельно настроить толщину, поля, скругление и тень.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                val framePresets = listOf(
                                    "Чистая" to PhotoFinishingSettings(frameBorder = 0.018f, framePadding = 0.025f, frameColor = android.graphics.Color.WHITE, frameBackgroundColor = android.graphics.Color.WHITE),
                                    "Полароид" to PhotoFinishingSettings(frameBorder = 0.012f, framePadding = 0.10f, frameCorner = 0.015f, frameShadow = 0.45f, frameColor = android.graphics.Color.WHITE, frameBackgroundColor = android.graphics.Color.rgb(250, 248, 240)),
                                    "Карточка" to PhotoFinishingSettings(frameBorder = 0.012f, framePadding = 0.045f, frameCorner = 0.07f, frameShadow = 0.35f, frameColor = android.graphics.Color.WHITE, frameBackgroundColor = android.graphics.Color.rgb(245, 246, 250)),
                                    "Графит" to PhotoFinishingSettings(frameBorder = 0.025f, framePadding = 0.045f, frameCorner = 0.025f, frameShadow = 0.3f, frameColor = android.graphics.Color.rgb(65, 70, 82), frameBackgroundColor = android.graphics.Color.rgb(28, 31, 38)),
                                    "Мягкая" to PhotoFinishingSettings(frameBorder = 0.01f, framePadding = 0.035f, frameCorner = 0.16f, frameShadow = 0.5f, frameColor = android.graphics.Color.WHITE, frameBackgroundColor = android.graphics.Color.rgb(239, 235, 245))
                                )
                                framePresets.forEach { (name, preset) ->
                                    FilterChip(
                                        selected = photoFinish.frameBorder == preset.frameBorder &&
                                            photoFinish.framePadding == preset.framePadding &&
                                            photoFinish.frameCorner == preset.frameCorner &&
                                            photoFinish.frameShadow == preset.frameShadow &&
                                            photoFinish.frameColor == preset.frameColor &&
                                            photoFinish.frameBackgroundColor == preset.frameBackgroundColor,
                                        onClick = {
                                            photoFinish = photoFinish.copy(
                                                frameBorder = preset.frameBorder,
                                                framePadding = preset.framePadding,
                                                frameCorner = preset.frameCorner,
                                                frameShadow = preset.frameShadow,
                                                frameColor = preset.frameColor,
                                                frameBackgroundColor = preset.frameBackgroundColor
                                            )
                                        },
                                        label = { Text(name) },
                                        enabled = editorControlsEnabled
                                    )
                                }
                            }
                            AdjustmentSlider("Толщина рамки", photoFinish.frameBorder, 0f..0.08f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(frameBorder = it) }
                            AdjustmentSlider("Внешние поля", photoFinish.framePadding, 0f..0.12f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(framePadding = it) }
                            AdjustmentSlider("Скругление углов", photoFinish.frameCorner, 0f..0.20f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(frameCorner = it) }
                            OutlinedButton(
                                onClick = {
                                    photoFinish = photoFinish.copy(
                                        frameBorder = 0f, framePadding = 0f, frameCorner = 0f, frameShadow = 0f,
                                        frameColor = android.graphics.Color.WHITE,
                                        frameBackgroundColor = android.graphics.Color.WHITE
                                    )
                                },
                                enabled = editorControlsEnabled,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Сбросить оформление рамки") }
                            AdjustmentSlider("Мягкая тень", photoFinish.frameShadow, 0f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(frameShadow = it) }
                            Text("ЦВЕТ РАМКИ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                listOf("Белый" to android.graphics.Color.WHITE, "Чёрный" to android.graphics.Color.BLACK, "Графит" to android.graphics.Color.rgb(45, 49, 58), "Кремовый" to android.graphics.Color.rgb(239, 228, 205), "Розовый" to android.graphics.Color.rgb(238, 190, 202), "Лавандовый" to android.graphics.Color.rgb(195, 188, 235)).forEach { (label, color) ->
                                    FilterChip(selected = photoFinish.frameColor == color, onClick = { photoFinish = photoFinish.copy(frameColor = color) }, label = { Text(label) }, enabled = editorControlsEnabled)
                                }
                            }
                            Text("ЦВЕТ ВНЕШНИХ ПОЛЕЙ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                listOf("Белый" to android.graphics.Color.WHITE, "Чёрный" to android.graphics.Color.BLACK, "Графит" to android.graphics.Color.rgb(45, 49, 58), "Кремовый" to android.graphics.Color.rgb(239, 228, 205), "Розовый" to android.graphics.Color.rgb(238, 190, 202), "Лавандовый" to android.graphics.Color.rgb(195, 188, 235)).forEach { (label, color) ->
                                    FilterChip(selected = photoFinish.frameBackgroundColor == color, onClick = { photoFinish = photoFinish.copy(frameBackgroundColor = color) }, label = { Text(label) }, enabled = editorControlsEnabled)
                                }
                            }
                            OutlinedButton(onClick = { photoFinish = photoFinish.copy(frameBorder = 0f, framePadding = 0f, frameCorner = 0f, frameShadow = 0f, frameColor = android.graphics.Color.WHITE, frameBackgroundColor = android.graphics.Color.WHITE) }, enabled = editorControlsEnabled, modifier = Modifier.fillMaxWidth()) { Text("Убрать оформление") }
                        }
                        EditorTab.GLASSES -> {
                            Text("Примерка оправ временно отключена.", color = Color(0xFF596276), style = MaterialTheme.typography.titleSmall)
                            Text("Текущий вариант рисует контуры поверх глаз и не выглядит как настоящие очки. Инструмент вернётся после реализации реалистичной посадки оправы с учётом перспективы и переносицы.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                        }
                        EditorTab.AGE -> {
                            FaceSelector(original, detectedFaces, selectedFaceIndex, enabled = editorControlsEnabled, onReset = { resetSelectedFaceSettings() }) { selectedFaceIndex = it }
                            if (detectedFaces.isEmpty()) {
                                Text("Для изменения возраста нужно распознанное лицо на фото.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            } else {
                                AdjustmentSlider("Возраст на фото: ${sourceAge.toInt()} лет", sourceAge, 5f..90f, enabled = editorControlsEnabled) { sourceAge = it }
                                AdjustmentSlider("Новый возраст: ${targetAge.toInt()} лет", targetAge, 5f..90f, enabled = editorControlsEnabled) { targetAge = it }
                                AdjustmentSlider("Сила эффекта", ageStrength, 0.25f..1.5f, enabled = editorControlsEnabled) { ageStrength = it }
                                if (ageModelLoading) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                        Text("Подготавливаем встроенную модель возраста…", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                    }
                                } else if (ageProcessor == null) {
                                    Text("Модель FRAN уже встроена в APK. При первом открытии раздела она копируется в хранилище приложения.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                } else {
                                    Button(
                                        onClick = {
                                            val processor = ageProcessor
                                            val sourcePhoto = original
                                            val photo = manualEdits ?: sourcePhoto
                                            val faces = if (selectedFaceIndex in detectedFaces.indices) listOf(detectedFaces[selectedFaceIndex]) else detectedFaces
                                            val inputSourceAge = sourceAge.toInt()
                                            val inputTargetAge = targetAge.toInt()
                                            val inputStrength = ageStrength
                                            if (processor != null && photo != null && faces.isNotEmpty() && !ageBusy && !busy && !brushBusy && !segmentationBusy && !hairBusy) {
                                                ageBusy = true
                                                ageRenderJob = scope.launch {
                                                    val thisJob = currentCoroutineContext()[kotlinx.coroutines.Job]
                                                    val base: Bitmap = photo!!
                                                    var renderedResult: Bitmap? = null
                                                    try {
                                                        withContext(Dispatchers.Default) {
                                                            val renderContext = currentCoroutineContext()
                                                            var edited = base
                                                            try {
                                                                faces.forEach { face ->
                                                                    renderContext.ensureActive()
                                                                    val next = processor.apply(
                                                                        edited, face, inputSourceAge, inputTargetAge, inputStrength
                                                                    ) { renderContext.ensureActive() }
                                                                    if (edited !== base && edited !== next && !edited.isRecycled) edited.recycle()
                                                                    edited = next
                                                                }
                                                                renderContext.ensureActive()
                                                                // Retain ownership before crossing the cancellable dispatcher boundary.
                                                                renderedResult = edited
                                                            } catch (error: Throwable) {
                                                                if (edited !== base && !edited.isRecycled) edited.recycle()
                                                                throw error
                                                            }
                                                        }
                                                        currentCoroutineContext().ensureActive()
                                                        val stillEditingSameSource = original === sourcePhoto &&
                                                            ((manualEdits == null && sourcePhoto === photo) || manualEdits === photo)
                                                        if (stillEditingSameSource) {
                                                            val result = renderedResult ?: base
                                                            undoStack = pushBitmapHistory(undoStack, base)
                                                            redoStack = emptyList()
                                                            manualEdits = result
                                                            renderedResult = null
                                                        }
                                                    } catch (cancelled: CancellationException) {
                                                        throw cancelled
                                                    } catch (error: Exception) {
                                                        if (original === sourcePhoto) {
                                                            Toast.makeText(context, "Не удалось изменить возраст: ${error.localizedMessage ?: "ошибка модели"}", Toast.LENGTH_LONG).show()
                                                        }
                                                    } finally {
                                                        renderedResult?.takeIf { it !== base && it !== photo && !it.isRecycled }?.recycle()
                                                        if (ageRenderJob === thisJob) {
                                                            ageRenderJob = null
                                                            ageBusy = false
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                        enabled = ageProcessor != null && editorControlsEnabled && sourceAge.toInt() != targetAge.toInt(),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (ageBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                        else Text("Применить изменение возраста")
                                    }
                                    Text("Обработка выполняется на устройстве. Один выбранный человек или все найденные лица.", color = Color(0xFF39835C), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        EditorTab.SHAPE -> {
                            Text("КОРРЕКЦИЯ ФОРМЫ", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            FaceSelector(original, detectedFaces, selectedFaceIndex, enabled = editorControlsEnabled, onReset = { resetSelectedFaceSettings() }) { selectedFaceIndex = it }
                            if (detectedFaces.isNotEmpty()) {
                                AdjustmentSlider("Сузить лицо", activeSettings.faceSlimming, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(faceSlimming = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Расширить лицо", activeSettings.faceWidening, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(faceWidening = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Сузить линию челюсти", activeSettings.jawSlimming, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(jawSlimming = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Расширить челюсть", activeSettings.jawWidening, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(jawWidening = value.coerceIn(0f, 1f)) }
                                }
                                Text("АСИММЕТРИЯ И КОРРЕКЦИЯ СТОРОН", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                AdjustmentSlider("Сузить левую сторону лица", activeSettings.leftFaceSlimming, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(leftFaceSlimming = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Сузить правую сторону лица", activeSettings.rightFaceSlimming, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(rightFaceSlimming = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Сузить левую сторону челюсти", activeSettings.leftJawSlimming, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(leftJawSlimming = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Сузить правую сторону челюсти", activeSettings.rightJawSlimming, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(rightJawSlimming = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Удлинить подбородок", activeSettings.chinLength, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(chinLength = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Увеличить глаза", activeSettings.eyeEnlarge, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(eyeEnlarge = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Расширить глаза", activeSettings.eyeWidth, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(eyeWidth = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Увеличить высоту глаз", activeSettings.eyeHeight, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(eyeHeight = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Увеличить левый глаз", activeSettings.leftEyeEnlarge, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(leftEyeEnlarge = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Увеличить правый глаз", activeSettings.rightEyeEnlarge, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(rightEyeEnlarge = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Расстояние между глазами", activeSettings.eyeSpacing, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(eyeSpacing = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Высота лба", activeSettings.foreheadHeight, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(foreheadHeight = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Объём щёк", activeSettings.cheekVolume, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(cheekVolume = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Сузить нос", activeSettings.noseSlimming, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(noseSlimming = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Приподнять кончик носа", activeSettings.noseTipLift, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(noseTipLift = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Укоротить нос", activeSettings.noseShortening, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(noseShortening = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Объём губ", activeSettings.lipPlump, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(lipPlump = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Ширина губ", activeSettings.lipWidth, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(lipWidth = value.coerceIn(0f, 1f)) }
                                }
                                AdjustmentSlider("Поднять скулы", activeSettings.cheekLift, 0f..1f, enabled = editorControlsEnabled) { value ->
                                    updateFaceSetting { settings -> settings.copy(cheekLift = value.coerceIn(0f, 1f)) }
                                }
                            }
                            Text("Автокоррекция носа и губ работает по контурам лица. Кисть формы ограничена маской выбранного лица.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            if (portraitMask == null || faceShapeMask == null) {
                                if (detectedFaces.isEmpty()) Text("Сначала дождись распознавания лица на фотографии.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                Button(
                                    onClick = { original?.let { startPortraitSegmentation(it) } },
                                    enabled = original != null && editorControlsEnabled && portraitMask == null
                                ) {
                                    if (segmentationBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    else Text(if (portraitMask == null) "Защитить фон и включить форму" else "Ожидаем распознавание лица")
                                }
                            } else {
                                Text("Маска лица активна. Деформация ограничена лицом, фон защищён.", color = Color(0xFF39835C), style = MaterialTheme.typography.bodySmall)
                                AdjustmentSlider("Размер области", brushSize, 18f..110f, enabled = editorControlsEnabled) { updateFaceShapeBrushSettings(size = it) }
                                AdjustmentSlider("Сила деформации", brushStrength, 0.1f..1f, enabled = editorControlsEnabled) { updateFaceShapeBrushSettings(strength = it) }
                                TextButton(onClick = { portraitMask = null }, enabled = editorControlsEnabled) { Text("Сбросить маску защиты") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = pushBitmapHistory(redoStack, manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = editorControlsEnabled && undoStack.isNotEmpty()) { Text("↶ Отменить") }
                                OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = pushBitmapHistory(undoStack, manualEdits ?: original!!); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = editorControlsEnabled && redoStack.isNotEmpty()) { Text("↷ Повторить") }
                                TextButton(onClick = { manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }, enabled = editorControlsEnabled) { Text("Сброс") }
                            }
                        }
                        EditorTab.AI -> {
                            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("AI-ИНСТРУМЕНТЫ", color = Color(0xFFB07A24), fontWeight = FontWeight.Bold)
                                    Text("Детализация портрета", color = Color(0xFF687386), style = MaterialTheme.typography.labelMedium)
                                    AdjustmentSlider("Локальная резкость", portraitDetail, 0f..1f, enabled = editorControlsEnabled) { portraitDetail = it }
                                    Text("Это классическое улучшение деталей, не генеративная нейросеть. Оно не меняет черты лица.", color = Color(0xFF8A6427), style = MaterialTheme.typography.bodySmall)
                                    Text("Портретная сегментация работает локально: модель отделяет человека от фона прямо на телефоне.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                    Button(
                                        onClick = { original?.let { startPortraitSegmentation(it) } },
                                        enabled = original != null && editorControlsEnabled,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (segmentationBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                        else Text(if (portraitMask == null) "Распознать человека и фон" else "Перераспознать фон")
                                    }
                                    if (portraitMask != null) {
                                        AdjustmentSlider("Сила размытия фона", backgroundBlur, 0f..1f, enabled = editorControlsEnabled) { backgroundBlur = it }
                                        Divider(color = Color(0xFFE8EAF1))
                                        Text("КОРРЕКЦИЯ ФОНА", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        AdjustmentSlider("Яркость фона", photoFinish.backgroundExposure, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(backgroundExposure = it) }
                                        AdjustmentSlider("Насыщенность фона", photoFinish.backgroundSaturation, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(backgroundSaturation = it) }
                                        AdjustmentSlider("Теплота фона", photoFinish.backgroundWarmth, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(backgroundWarmth = it) }
                                        AdjustmentSlider("Оттенок фона", photoFinish.backgroundHueShift, -45f..45f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(backgroundHueShift = it) }
                                        AdjustmentSlider("Контраст фона", photoFinish.backgroundContrast, -1f..1f, enabled = editorControlsEnabled) { photoFinish = photoFinish.copy(backgroundContrast = it) }
                                        OutlinedButton(onClick = { portraitMask = null }, modifier = Modifier.fillMaxWidth(), enabled = editorControlsEnabled) { Text("Сбросить сегментацию") }
                                    }
    
                                    Text("Обработка выполняется на устройстве. Интернет нужен только для первоначальной установки приложения.", color = Color(0xFF39835C), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
    
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { effectSnapshot?.let { restoreEditorSnapshot(it) } },
                            modifier = Modifier.weight(1f),
                            enabled = original != null && effectSnapshot != null && editorControlsEnabled
                        ) { Text("Отменить эффект") }
                        Button(
                            onClick = {
                                effectSnapshot?.let { previous ->
                                    appliedUndo = pushSnapshotHistory(appliedUndo, previous)
                                    appliedRedo = emptyList()
                                }
                                effectSnapshot = captureEditorSnapshot()
                            },
                            modifier = Modifier.weight(1f),
                            enabled = original != null && hasUnappliedChanges && editorControlsEnabled
                        ) { Text("Применить") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (hasUnappliedChanges) {
                                    effectSnapshot?.let { restoreEditorSnapshot(it) }
                                } else {
                                    val target = appliedUndo.lastOrNull()
                                    if (target != null) {
                                        appliedRedo = pushSnapshotHistory(appliedRedo, captureEditorSnapshot())
                                        appliedUndo = appliedUndo.dropLast(1)
                                        restoreEditorSnapshot(target)
                                        effectSnapshot = target
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = (hasUnappliedChanges || appliedUndo.isNotEmpty()) && editorControlsEnabled
                        ) { Text(if (hasUnappliedChanges) "↶ Отменить правки" else "↶ История") }
                        OutlinedButton(
                            onClick = {
                                val target = appliedRedo.lastOrNull()
                                if (target != null) {
                                    appliedUndo = pushSnapshotHistory(appliedUndo, captureEditorSnapshot())
                                    appliedRedo = appliedRedo.dropLast(1)
                                    restoreEditorSnapshot(target)
                                    effectSnapshot = target
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !hasUnappliedChanges && appliedRedo.isNotEmpty() && editorControlsEnabled
                        ) { Text("↷ Повторить") }
                    }
                    Spacer(Modifier.height(10.dp))
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("ПАРАМЕТРЫ ЭКСПОРТА", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                ExportFormat.entries.forEach { format -> FilterChip(selected = exportFormat == format, onClick = { exportFormat = format }, label = { Text(format.label) }, enabled = editorControlsEnabled) }
                            }
                            if (exportFormat != ExportFormat.PNG) {
                                AdjustmentSlider(
                                    if (exportFormat == ExportFormat.WEBP) "Качество WebP" else "Качество JPEG",
                                    exportQuality, 60f..100f, enabled = editorControlsEnabled
                                ) { exportQuality = it }
                            } else {
                                Text("PNG сохраняет изображение без потерь; настройка качества не применяется.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            }
                            Text("РАЗМЕР СОХРАНЕНИЯ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                PHOTO_EXPORT_SIZE_PRESETS.forEach { preset ->
                                    FilterChip(
                                        selected = exportMaxDimension == preset.maxDimension,
                                        onClick = { exportMaxDimension = preset.maxDimension },
                                        label = { Text(preset.label) },
                                        enabled = editorControlsEnabled
                                    )
                                }
                            }
                            Text("Уменьшается только сохраняемая копия. Рабочее фото и история правок не меняются.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(
                                onClick = {
                                    exportFormat = ExportFormat.JPEG
                                    exportQuality = 95f
                                    exportMaxDimension = 0
                                },
                                enabled = editorControlsEnabled,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Сбросить параметры экспорта") }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                selected = Preset.ORIGINAL
                                brightness = 0f
                                saturation = 1f
                                warmth = 0f
                                photoFinish = PhotoFinishingSettings()
                                tab = EditorTab.LOOKS
                                faceSettings = List(detectedFaces.size) { FaceEffectSettings() }
                                selectedFaceIndex = -1
                                portraitMask = null
                                backgroundBlur = 0.65f
                                hairMask = null
                                selectedHairColor = null
                                hairSmoothness = 0f
                                hairShine = 0f
                                selectedHairTool = HairTool.VOLUME
                                portraitDetail = 0f
                                manualEdits = null
                                livePreview = null
                                undoStack = emptyList()
                                redoStack = emptyList()
                                appliedUndo = emptyList()
                                appliedRedo = emptyList()
                                snapshotRefreshToken++
                                showOriginal = false
                            },
                            Modifier.weight(1f),
                            enabled = original != null && editorControlsEnabled
                        ) { Text("Отменить всё") }
                        OutlinedButton(onClick = { picker.launch("image/*") }, Modifier.weight(1f), enabled = editorControlsEnabled) { Text("Открыть фото") }
                        Button(
                            onClick = {
                                val photo = original
                                if (photo != null && !busy) {
                                    // A failed new export must not leave the previous image
                                    // accidentally available behind the Share action.
                                    lastSavedUri = null
                                    busy = true
                                    val sourcePhoto = manualEdits ?: photo
                                    val exportPreset = selected
                                    val exportBrightness = brightness
                                    val exportSaturation = saturation
                                    val exportWarmth = warmth
                                    val exportPhotoFinish = photoFinish
                                    val exportFaces = detectedFaces
                                    val exportFaceSettings = faceSettings
                                    val exportMask = portraitMask
                                    val exportBlur = backgroundBlur
                                    val exportHairMask = hairMask
                                    val exportHairColor = selectedHairColor
                                    val exportHairSmoothness = hairSmoothness
                                    val exportHairShine = hairShine
                                    val exportDetail = portraitDetail
                                    val selectedExportFormat = exportFormat
                                    val selectedExportQuality = normalizePhotoExportQuality(exportQuality.toInt())
                                    val selectedExportMaxDimension = exportMaxDimension
                                    scope.launch {
                                        // renderExportBitmap may finish just as its withContext caller is
                                        // cancelled. Keep ownership outside the dispatcher so that result
                                        // cannot become an unreachable full-resolution bitmap.
                                        var exportResult: Bitmap? = null
                                        try {
                                            val result = withContext(Dispatchers.Default) {
                                                val renderContext = currentCoroutineContext()
                                                renderExportBitmap(
                                                    sourcePhoto, exportPreset, exportBrightness, exportSaturation, exportWarmth, exportPhotoFinish,
                                                    exportFaces, exportFaceSettings, exportMask, exportBlur, exportHairMask,
                                                    exportHairColor, exportHairSmoothness, exportHairShine, exportDetail,
                                                    checkCancelled = { renderContext.ensureActive() }
                                                ).also { exportResult = it }
                                            }
                                            currentCoroutineContext().ensureActive()
                                            val savedUri = try {
                                                withContext(Dispatchers.IO) { saveBitmap(context, result, selectedExportFormat, selectedExportQuality, selectedExportMaxDimension) }
                                            } finally {
                                                if (result !== sourcePhoto && !result.isRecycled) result.recycle()
                                                exportResult = null
                                            }
                                            lastSavedUri = savedUri
                                            Toast.makeText(context, if (savedUri != null) "Фото сохранено в галерею" else "Не удалось сохранить фото", Toast.LENGTH_LONG).show()
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (error: Exception) {
                                            Toast.makeText(context, "Не удалось обработать фото: ${error.localizedMessage ?: "ошибка"}", Toast.LENGTH_LONG).show()
                                        } finally {
                                            exportResult?.takeIf { it !== sourcePhoto && !it.isRecycled }?.recycle()
                                            busy = false
                                        }
                                    }
                                }
                            },
                            Modifier.weight(1f),
                            enabled = original != null && editorControlsEnabled
                        ) { Text("Сохранить") }
                    }
                    OutlinedButton(
                        onClick = {
                            val uri = lastSavedUri
                            if (uri != null) {
                                runCatching {
                                    context.startActivity(
                                        Intent.createChooser(createPhotoShareIntent(context, uri), "Поделиться фото")
                                    )
                                }.onFailure {
                                    Toast.makeText(context, "Не удалось открыть меню отправки", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        Modifier.fillMaxWidth(),
                        enabled = lastSavedUri != null && !busy
                    ) { Text("Поделиться сохранённым фото") }
                    Spacer(Modifier.height(12.dp))
                        }
                    }
                }

                }
            }
        }
    }
}

@Composable
private fun AdjustmentSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, enabled: Boolean = true, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(String.format(java.util.Locale.US, "%.2f", value), style = MaterialTheme.typography.bodySmall, color = Color(0xFF687386))
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = label }
        )
    }
}


private fun createFaceShapeMask(
    bitmap: Bitmap?,
    faces: List<Face>,
    selectedFaceIndex: Int,
    maskSize: Int = 256,
    checkCancelled: () -> Unit = {}
): FloatArray? {
    if (bitmap == null || faces.isEmpty() || bitmap.width <= 0 || bitmap.height <= 0 ||
        maskSize <= 0 || maskSize > 1024) return null
    val maskArea = maskSize.toLong() * maskSize.toLong()
    if (maskArea <= 0L || maskArea > 1_048_576L) return null
    val firstFace = if (selectedFaceIndex in faces.indices) selectedFaceIndex else 0
    val lastFace = if (selectedFaceIndex in faces.indices) selectedFaceIndex + 1 else faces.size
    val mask = FloatArray(maskArea.toInt())
    val scaleX = bitmap.width.toFloat() / maskSize
    val scaleY = bitmap.height.toFloat() / maskSize
    val subpixelOffsets = floatArrayOf(0.25f, 0.75f)

    for (faceIndex in firstFace until lastFace) {
        checkCancelled()
        val face = faces[faceIndex]
        val bounds = face.boundingBox
        val oval = face.getContour(FaceContour.FACE)?.points.orEmpty()
        val hasOval = oval.size >= 8
        val eyePolygons = listOf(FaceContour.LEFT_EYE, FaceContour.RIGHT_EYE)
            .map { face.getContour(it)?.points.orEmpty() }
            .filter { it.size >= 4 }
        val upperLip = face.getContour(FaceContour.UPPER_LIP_TOP)?.points.orEmpty()
        val lowerLip = face.getContour(FaceContour.LOWER_LIP_BOTTOM)?.points.orEmpty()
        val lipPolygon = if (upperLip.size >= 3 && lowerLip.size >= 3) upperLip + lowerLip.asReversed() else emptyList()
        val nosePoints = face.getContour(FaceContour.NOSE_BRIDGE)?.points.orEmpty() +
            face.getContour(FaceContour.NOSE_BOTTOM)?.points.orEmpty()
        val noseX = if (nosePoints.isNotEmpty()) nosePoints.map { it.x }.average().toFloat() else (bounds.left + bounds.right) / 2f
        val noseY = if (nosePoints.isNotEmpty()) nosePoints.map { it.y }.average().toFloat() else bounds.top + bounds.height() * 0.56f
        val noseRadiusX = bounds.width() * 0.055f
        val noseRadiusY = bounds.height() * 0.075f
        val centerX = (bounds.left + bounds.right) / 2f
        val centerY = (bounds.top + bounds.bottom) / 2f
        val radiusX = (bounds.width() * 0.54f).coerceAtLeast(1f)
        val radiusY = (bounds.height() * 0.54f).coerceAtLeast(1f)

        val minX = ((bounds.left - bounds.width() * 0.08f) / scaleX).toInt().coerceIn(0, maskSize - 1)
        val maxX = ((bounds.right + bounds.width() * 0.08f) / scaleX).toInt().coerceIn(0, maskSize - 1)
        val minY = ((bounds.top - bounds.height() * 0.08f) / scaleY).toInt().coerceIn(0, maskSize - 1)
        val maxY = ((bounds.bottom + bounds.height() * 0.08f) / scaleY).toInt().coerceIn(0, maskSize - 1)

        for (y in minY..maxY) {
            if (y % 8 == 0) checkCancelled()
            for (x in minX..maxX) {
                var coverage = 0
                for (oy in subpixelOffsets) for (ox in subpixelOffsets) {
                    val sourceX = (x + ox) * scaleX
                    val sourceY = (y + oy) * scaleY
                    val inside = if (hasOval) {
                        pointInsidePolygon(sourceX, sourceY, oval)
                    } else {
                        val nx = (sourceX - centerX) / radiusX
                        val ny = (sourceY - centerY) / radiusY
                        nx * nx + ny * ny <= 1f
                    }
                    if (!inside) continue

                    // Keep the eyes, lips and central nose details untouched by skin brushes.
                    val insideEye = eyePolygons.any { pointInsidePolygon(sourceX, sourceY, it) }
                    val insideLips = lipPolygon.isNotEmpty() && pointInsidePolygon(sourceX, sourceY, lipPolygon)
                    val nx = (sourceX - noseX) / noseRadiusX.coerceAtLeast(1f)
                    val ny = (sourceY - noseY) / noseRadiusY.coerceAtLeast(1f)
                    val insideNose = nx * nx + ny * ny <= 1f
                    if (!insideEye && !insideLips && !insideNose) coverage++
                }
                val index = y * maskSize + x
                mask[index] = maxOf(mask[index], coverage / 4f)
            }
        }
    }
    return mask
}

private fun sampleBilinearPixel(pixels: IntArray, width: Int, height: Int, x: Float, y: Float): Int {
    val fx = x.coerceIn(0f, (width - 1).toFloat())
    val fy = y.coerceIn(0f, (height - 1).toFloat())
    val x0 = fx.toInt()
    val y0 = fy.toInt()
    val x1 = (x0 + 1).coerceAtMost(width - 1)
    val y1 = (y0 + 1).coerceAtMost(height - 1)
    val tx = fx - x0
    val ty = fy - y0
    val c00 = pixels[y0 * width + x0]
    val c10 = pixels[y0 * width + x1]
    val c01 = pixels[y1 * width + x0]
    val c11 = pixels[y1 * width + x1]
    // Direct channel interpolation avoids allocating a capturing lambda for
    // every warped pixel, which matters when several facial features are active.
    val invTx = 1f - tx
    val invTy = 1f - ty
    val aA = (c00 ushr 24) and 0xFF
    val aB = (c10 ushr 24) and 0xFF
    val aC = (c01 ushr 24) and 0xFF
    val aD = (c11 ushr 24) and 0xFF
    val rA = (c00 ushr 16) and 0xFF
    val rB = (c10 ushr 16) and 0xFF
    val rC = (c01 ushr 16) and 0xFF
    val rD = (c11 ushr 16) and 0xFF
    val gA = (c00 ushr 8) and 0xFF
    val gB = (c10 ushr 8) and 0xFF
    val gC = (c01 ushr 8) and 0xFF
    val gD = (c11 ushr 8) and 0xFF
    val bA = c00 and 0xFF
    val bB = c10 and 0xFF
    val bC = c01 and 0xFF
    val bD = c11 and 0xFF
    val alphaTop = aA * invTx + aB * tx
    val alphaBottom = aC * invTx + aD * tx
    val redTop = rA * invTx + rB * tx
    val redBottom = rC * invTx + rD * tx
    val greenTop = gA * invTx + gB * tx
    val greenBottom = gC * invTx + gD * tx
    val blueTop = bA * invTx + bB * tx
    val blueBottom = bC * invTx + bD * tx
    val alpha = (alphaTop * invTy + alphaBottom * ty).toInt().coerceIn(0, 255)
    val red = (redTop * invTy + redBottom * ty).toInt().coerceIn(0, 255)
    val green = (greenTop * invTy + greenBottom * ty).toInt().coerceIn(0, 255)
    val blue = (blueTop * invTy + blueBottom * ty).toInt().coerceIn(0, 255)
    return android.graphics.Color.argb(alpha, red, green, blue)
}

private fun pointInsidePolygon(x: Float, y: Float, polygon: List<android.graphics.PointF>): Boolean {
    if (polygon.size < 3) return false
    var inside = false
    var j = polygon.lastIndex
    for (i in polygon.indices) {
        val a = polygon[i]
        val b = polygon[j]
        val crosses = (a.y > y) != (b.y > y) &&
            x < (b.x - a.x) * (y - a.y) / ((b.y - a.y).let { if (kotlin.math.abs(it) < 0.0001f) 0.0001f else it }) + a.x
        if (crosses) inside = !inside
        j = i
    }
    return inside
}

private fun blendOverlay(base: Int, overlay: Int, amount: Float): Int {
    val alpha = amount.coerceIn(0f, 1f)
    val inverse = 1f - alpha
    return android.graphics.Color.rgb(
        (android.graphics.Color.red(base) * inverse + android.graphics.Color.red(overlay) * alpha).toInt().coerceIn(0, 255),
        (android.graphics.Color.green(base) * inverse + android.graphics.Color.green(overlay) * alpha).toInt().coerceIn(0, 255),
        (android.graphics.Color.blue(base) * inverse + android.graphics.Color.blue(overlay) * alpha).toInt().coerceIn(0, 255)
    )
}

private fun warpFaceFeature(
    pixels: IntArray,
    width: Int,
    height: Int,
    centerX: Float,
    centerY: Float,
    radiusX: Float,
    radiusY: Float,
    scaleX: Float,
    scaleY: Float,
    offsetY: Float = 0f,
    offsetX: Float = 0f,
    ownershipBounds: List<FaceOrderBounds>? = null,
    ownerFaceIndex: Int = -1,
    checkCancelled: () -> Unit = {}
) {
    val rx = radiusX.coerceAtLeast(4f)
    val ry = radiusY.coerceAtLeast(4f)
    val x0 = (centerX - rx).toInt().coerceIn(1, width - 2)
    val x1 = (centerX + rx).toInt().coerceIn(1, width - 2)
    val y0 = (centerY - ry).toInt().coerceIn(1, height - 2)
    val y1 = (centerY + ry).toInt().coerceIn(1, height - 2)
    val padX = kotlin.math.ceil(rx * kotlin.math.abs(scaleX - 1f) + kotlin.math.abs(offsetX)).toInt() + 2
    val padY = kotlin.math.ceil(ry * kotlin.math.abs(scaleY - 1f) + kotlin.math.abs(offsetY)).toInt() + 2
    val patchLeft = (x0 - padX).coerceAtLeast(0)
    val patchTop = (y0 - padY).coerceAtLeast(0)
    val patchRight = (x1 + padX).coerceAtMost(width - 1)
    val patchBottom = (y1 + padY).coerceAtMost(height - 1)
    val patchWidth = patchRight - patchLeft + 1
    val patchHeight = patchBottom - patchTop + 1
    val patch = IntArray(patchWidth * patchHeight)
    for (row in 0 until patchHeight) {
        if (row % 8 == 0) checkCancelled()
        System.arraycopy(pixels, (patchTop + row) * width + patchLeft, patch, row * patchWidth, patchWidth)
    }
    for (y in y0..y1) {
        if ((y - y0) % 8 == 0) checkCancelled()
        for (x in x0..x1) {
        if (ownershipBounds != null && !faceOwnsPixel(ownershipBounds, ownerFaceIndex, x, y)) continue
        val nx = (x - centerX) / rx
        val ny = (y - centerY) / ry
        val distance = nx * nx + ny * ny
        if (distance >= 1f) continue
        val weight = (1f - distance) * (1f - distance)
        val sourceX = centerX + (x - centerX) * (1f + (scaleX - 1f) * weight) + offsetX * weight
        val sourceY = centerY + (y - centerY) * (1f + (scaleY - 1f) * weight) + offsetY * weight
        pixels[y * width + x] = sampleBilinearPixel(patch, patchWidth, patchHeight, sourceX - patchLeft, sourceY - patchTop)
        }
    }
}

private fun averagePointX(points: List<android.graphics.PointF>): Float {
    if (points.isEmpty()) return 0f
    var total = 0f
    for (point in points) total += point.x
    return total / points.size
}

private fun averagePointY(points: List<android.graphics.PointF>): Float {
    if (points.isEmpty()) return 0f
    var total = 0f
    for (point in points) total += point.y
    return total / points.size
}

/**
 * Brightens only neutral, already-bright pixels inside the detected eye polygons.
 * Dark iris/pupil pixels and saturated makeup are gated out to avoid bleaching the eyes.
 */
/**
 * Adds restrained local micro-contrast inside detected eye polygons only.
 * The immutable source buffer supplies neighbourhood samples so the result
 * does not sharpen repeatedly as the loop advances.
 */
/**
 * Boosts the existing lip colour inside the detected lip polygon without
 * adding a lipstick shade. Dark inner-mouth pixels are excluded.
 */
private fun applyLipSaturation(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    amount: Float,
    checkCancelled: () -> Unit = {}
) {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f || width < 1 || height < 1) return
    val upper = face.getContour(FaceContour.UPPER_LIP_TOP) ?: return
    val lower = face.getContour(FaceContour.LOWER_LIP_BOTTOM) ?: return
    val points = upper + lower.reversed()
    if (points.size < 6) return
    val left = points.minOf { it.x }.toInt().coerceIn(0, width - 1)
    val right = points.maxOf { it.x }.toInt().coerceIn(0, width - 1)
    val top = points.minOf { it.y }.toInt().coerceIn(0, height - 1)
    val bottom = points.maxOf { it.y }.toInt().coerceIn(0, height - 1)
    if (right <= left || bottom <= top) return
    val hsv = FloatArray(3)
    for (y in top..bottom) {
        if ((y - top) % 4 == 0) checkCancelled()
        for (x in left..right) {
            if (!face.ownsPixel(x, y)) continue
            if ((x - left) % 96 == 0) checkCancelled()
            if (!pointInsidePolygon(x + 0.5f, y + 0.5f, points)) continue
            val index = y * width + x
            val color = pixels[index]
            val red = android.graphics.Color.red(color).toFloat()
            val green = android.graphics.Color.green(color).toFloat()
            val blue = android.graphics.Color.blue(color).toFloat()
            val luminance = 0.299f * red + 0.587f * green + 0.114f * blue
            if (luminance !in 38f..210f) continue
            val chroma = maxOf(red, green, blue) - minOf(red, green, blue)
            val lipGate = ((chroma - 5f) / 42f).coerceIn(0.18f, 1f)
            android.graphics.Color.colorToHSV(color, hsv)
            hsv[1] = (hsv[1] * (1f + strength * 0.58f * lipGate)).coerceIn(0f, 1f)
            pixels[index] = android.graphics.Color.HSVToColor(android.graphics.Color.alpha(color), hsv)
        }
    }
}

private fun applyEyeClarity(
    pixels: IntArray,
    sourcePixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    amount: Float,
    checkCancelled: () -> Unit = {}
) {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f || width < 3 || height < 3 || pixels.size != sourcePixels.size) return
    for (eyeType in listOf(FaceContour.LEFT_EYE, FaceContour.RIGHT_EYE)) {
        checkCancelled()
        val polygon = face.getContour(eyeType) ?: continue
        if (polygon.size < 5) continue
        val left = (polygon.minOf { it.x }.toInt() - 1).coerceIn(1, width - 2)
        val right = (polygon.maxOf { it.x }.toInt() + 1).coerceIn(1, width - 2)
        val top = (polygon.minOf { it.y }.toInt() - 1).coerceIn(1, height - 2)
        val bottom = (polygon.maxOf { it.y }.toInt() + 1).coerceIn(1, height - 2)
        if (right <= left || bottom <= top) continue
        for (y in top..bottom) {
            if ((y - top) % 4 == 0) checkCancelled()
            for (x in left..right) {
                if (!face.ownsPixel(x, y)) continue
                if ((x - left) % 96 == 0) checkCancelled()
                if (!pointInsidePolygon(x + 0.5f, y + 0.5f, polygon)) continue
                val index = y * width + x
                val center = sourcePixels[index]
                val cr = android.graphics.Color.red(center).toFloat()
                val cg = android.graphics.Color.green(center).toFloat()
                val cb = android.graphics.Color.blue(center).toFloat()
                val centerLuma = 0.299f * cr + 0.587f * cg + 0.114f * cb
                var sum = 0f
                var weight = 0f
                for (dy in -1..1) for (dx in -1..1) {
                    val sampleX = x + dx
                    val sampleY = y + dy
                    if (!face.ownsPixel(sampleX, sampleY)) continue
                    val sample = sourcePixels[sampleY * width + sampleX]
                    val luma = 0.299f * android.graphics.Color.red(sample) +
                        0.587f * android.graphics.Color.green(sample) +
                        0.114f * android.graphics.Color.blue(sample)
                    val spatial = if (dx == 0 && dy == 0) 2f else 1f
                    sum += luma * spatial
                    weight += spatial
                }
                val localAverage = sum / weight.coerceAtLeast(1f)
                val detail = (centerLuma - localAverage) * strength * 0.32f
                // Avoid amplifying sensor noise in very dark eye regions.
                if (centerLuma < 24f || centerLuma > 242f) continue
                pixels[index] = android.graphics.Color.rgb(
                    (cr + detail).toInt().coerceIn(0, 255),
                    (cg + detail).toInt().coerceIn(0, 255),
                    (cb + detail).toInt().coerceIn(0, 255)
                )
            }
        }
    }
}

private fun applyEyeWhitesBrightening(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    amount: Float,
    checkCancelled: () -> Unit = {}
) {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f) return
    for (eyeType in listOf(FaceContour.LEFT_EYE, FaceContour.RIGHT_EYE)) {
        checkCancelled()
        val polygon = face.getContour(eyeType) ?: continue
        if (polygon.size < 5) continue
        val left = polygon.minOf { it.x }.toInt().coerceIn(0, width - 1)
        val right = polygon.maxOf { it.x }.toInt().coerceIn(0, width - 1)
        val top = polygon.minOf { it.y }.toInt().coerceIn(0, height - 1)
        val bottom = polygon.maxOf { it.y }.toInt().coerceIn(0, height - 1)
        if (right <= left || bottom <= top) continue
        for (y in top..bottom) {
            if ((y - top) % 3 == 0) checkCancelled()
            for (x in left..right) {
                if (!face.ownsPixel(x, y)) continue
                if ((x - left) % 64 == 0) checkCancelled()
                if (!pointInsidePolygon(x + 0.5f, y + 0.5f, polygon)) continue
                val offset = y * width + x
                val color = pixels[offset]
                val red = android.graphics.Color.red(color).toFloat()
                val green = android.graphics.Color.green(color).toFloat()
                val blue = android.graphics.Color.blue(color).toFloat()
                val luminance = 0.299f * red + 0.587f * green + 0.114f * blue
                val chroma = maxOf(red, green, blue) - minOf(red, green, blue)
                val whiteGate = ((luminance - 72f) / 105f).coerceIn(0f, 1f) *
                    (1f - ((chroma - 24f) / 76f).coerceIn(0f, 1f))
                if (whiteGate <= 0.01f) continue
                val lift = strength * 0.22f * whiteGate
                val neutral = (red + green + blue) / 3f
                val r = red + (255f - red) * lift
                val g = green + (255f - green) * lift
                val b = blue + (255f - blue) * lift
                // Slightly reduce colour cast without flattening the original texture.
                val mix = strength * 0.08f * whiteGate
                pixels[offset] = android.graphics.Color.rgb(
                    (r + (neutral - r) * mix).toInt().coerceIn(0, 255),
                    (g + (neutral - g) * mix).toInt().coerceIn(0, 255),
                    (b + (neutral - b) * mix).toInt().coerceIn(0, 255)
                )
            }
        }
    }
}

private fun applyUnderEyeBrightening(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    eyeX: Float,
    eyeY: Float,
    amount: Float,
    eyeContour: List<android.graphics.PointF> = emptyList(),
    checkCancelled: () -> Unit = {}
) {
    val bounds = face.bounds
    val centerY = eyeY + bounds.height() * 0.045f
    val radiusX = (bounds.width() * 0.105f).coerceAtLeast(3f)
    val radiusY = (bounds.height() * 0.045f).coerceAtLeast(3f)
    val x0 = (eyeX - radiusX).toInt().coerceIn(0, width - 1)
    val x1 = (eyeX + radiusX).toInt().coerceIn(0, width - 1)
    val y0 = (centerY - radiusY).toInt().coerceIn(0, height - 1)
    val y1 = (centerY + radiusY).toInt().coerceIn(0, height - 1)
    for (y in y0..y1) {
        if ((y - y0) % 8 == 0) checkCancelled()
        for (x in x0..x1) {
            if (!face.ownsPixel(x, y)) continue
            if ((x - x0) % 128 == 0) checkCancelled()
            val nx = (x - eyeX) / radiusX
            val ny = (y - centerY) / radiusY
            val distance = nx * nx + ny * ny
            if (distance >= 1f) continue
            // Never brighten the eye itself, eyelid or lash line. The contour
            // is model-detected, so this follows the actual eye shape.
            if (eyeContour.size >= 4 && pointInsidePolygon(x.toFloat(), y.toFloat(), eyeContour)) continue
            val falloff = 1f - distance
            // Brighten the existing skin tone instead of painting a fixed peach
            // overlay. This preserves the person's natural hue and avoids a
            // visible warm patch under the eyes.
            val factor = 1f + amount.coerceIn(0f, 0.32f) * falloff * falloff * 0.72f
            val offset = y * width + x
            val color = pixels[offset]
            pixels[offset] = android.graphics.Color.rgb(
                (android.graphics.Color.red(color) * factor).toInt().coerceIn(0, 255),
                (android.graphics.Color.green(color) * factor).toInt().coerceIn(0, 255),
                (android.graphics.Color.blue(color) * factor).toInt().coerceIn(0, 255)
            )
        }
    }
}

/**
 * Gently brightens only neutral, already-bright pixels inside the detected inner-lip
 * polygon. Dark mouth areas, lips and skin are left untouched to avoid a painted smile.
 */
/**
 * Draws a restrained liner along the upper eyelid contour. The lower eye contour
 * and eye interior are deliberately excluded so the effect does not paint over
 * the iris or turn the whole eye into a dark patch.
 */
/**
 * Adds a soft eyeshadow band immediately above the detected upper eyelid contour.
 * The band tapers at both corners and fades upward, leaving the eye interior alone.
 */
private fun applyEyeShadow(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    amount: Float,
    color: Int,
    checkCancelled: () -> Unit = {}
) {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f || width < 3 || height < 3) return
    val bandHeight = (face.bounds.height() * 0.032f).coerceIn(3f, 18f)
    for (eyeType in listOf(FaceContour.LEFT_EYE, FaceContour.RIGHT_EYE)) {
        checkCancelled()
        val contour = face.getContour(eyeType) ?: emptyList<android.graphics.PointF>()
        if (contour.size < 6) continue
        val centerY = averagePointY(contour)
        val upperArc = contour.filter { it.y <= centerY }.sortedBy { it.x }
        if (upperArc.size < 3) continue
        val minX = upperArc.first().x.toInt().coerceIn(0, width - 1)
        val maxX = upperArc.last().x.toInt().coerceIn(0, width - 1)
        if (maxX <= minX) continue
        var segment = 0
        for (x in minX..maxX) {
            if ((x - minX) % 16 == 0) checkCancelled()
            val px = x + 0.5f
            while (segment < upperArc.lastIndex - 1 && px > upperArc[segment + 1].x) segment++
            val a = upperArc[segment]
            val b = upperArc[(segment + 1).coerceAtMost(upperArc.lastIndex)]
            val dx = b.x - a.x
            val t = if (kotlin.math.abs(dx) < 0.0001f) 0f else ((px - a.x) / dx).coerceIn(0f, 1f)
            val lidY = a.y + (b.y - a.y) * t
            val topY = (lidY - bandHeight).coerceAtLeast(0f)
            val startY = topY.toInt().coerceIn(0, height - 1)
            val endY = lidY.toInt().coerceIn(0, height - 1)
            val edgeFade = ((x - minX).toFloat() / (bandHeight * 0.8f)).coerceIn(0f, 1f) *
                ((maxX - x).toFloat() / (bandHeight * 0.8f)).coerceIn(0f, 1f)
            for (y in startY..endY) {
                if (!face.ownsPixel(x, y)) continue
                val upwardDistance = (lidY - (y + 0.5f)).coerceAtLeast(0f)
                val verticalFade = (1f - upwardDistance / bandHeight).coerceIn(0f, 1f)
                val alpha = strength * 0.30f * verticalFade * edgeFade
                if (alpha <= 0.004f) continue
                val offset = y * width + x
                pixels[offset] = blendOverlay(pixels[offset], color, alpha)
            }
        }
    }
}

private fun applyEyeLiner(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    amount: Float,
    color: Int,
    checkCancelled: () -> Unit = {}
) {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f || width < 3 || height < 3) return
    val bounds = face.bounds
    val lineRadius = (bounds.height() * 0.009f).coerceIn(1.2f, 5f)
    val overlayColor = color
    for (eyeType in listOf(FaceContour.LEFT_EYE, FaceContour.RIGHT_EYE)) {
        checkCancelled()
        val contour = face.getContour(eyeType) ?: emptyList<android.graphics.PointF>()
        if (contour.size < 6) continue
        val centerY = averagePointY(contour)
        val upperArc = contour.filter { it.y <= centerY }.sortedBy { it.x }
        if (upperArc.size < 3) continue
        val minX = (upperArc.minOf { it.x } - lineRadius * 1.8f).toInt().coerceIn(0, width - 1)
        val maxX = (upperArc.maxOf { it.x } + lineRadius * 1.8f).toInt().coerceIn(0, width - 1)
        val minY = (upperArc.minOf { it.y } - lineRadius * 2.2f).toInt().coerceIn(0, height - 1)
        val maxY = (upperArc.maxOf { it.y } + lineRadius * 1.2f).toInt().coerceIn(0, height - 1)
        if (maxX <= minX || maxY <= minY) continue
        val segmentStarts = upperArc.dropLast(1)
        val segmentEnds = upperArc.drop(1)
        for (y in minY..maxY) {
            if ((y - minY) % 4 == 0) checkCancelled()
            for (x in minX..maxX) {
                if (!face.ownsPixel(x, y)) continue
                if ((x - minX) % 96 == 0) checkCancelled()
                val px = x + 0.5f
                val py = y + 0.5f
                var nearestSquared = Float.MAX_VALUE
                for (segment in segmentStarts.indices) {
                    val a = segmentStarts[segment]
                    val b = segmentEnds[segment]
                    val dx = b.x - a.x
                    val dy = b.y - a.y
                    val lengthSquared = dx * dx + dy * dy
                    val t = if (lengthSquared <= 0.0001f) 0f else
                        (((px - a.x) * dx + (py - a.y) * dy) / lengthSquared).coerceIn(0f, 1f)
                    val nearestX = a.x + dx * t
                    val nearestY = a.y + dy * t
                    val distanceX = px - nearestX
                    val distanceY = py - nearestY
                    nearestSquared = minOf(nearestSquared, distanceX * distanceX + distanceY * distanceY)
                }
                if (nearestSquared > lineRadius * lineRadius) continue
                val falloff = (1f - kotlin.math.sqrt(nearestSquared) / lineRadius).coerceIn(0f, 1f)
                val alpha = strength * 0.72f * falloff
                if (alpha <= 0.005f) continue
                val offset = y * width + x
                pixels[offset] = blendOverlay(pixels[offset], overlayColor, alpha)
            }
        }
    }
}

/**
 * Adds a restrained specular sheen only inside the detected lip polygon.
 * Existing highlights receive a little lift; dark pixels are not painted white.
 */
/**
 * Tints only the narrow polygon enclosed by ML Kit's upper/lower eyebrow
 * contours. Missing or mismatched contours are skipped instead of guessing.
 */
private fun applyEyebrowTint(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    amount: Float,
    color: Int,
    checkCancelled: () -> Unit = {}
) {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f) return
    val pairs = listOf(
        FaceContour.LEFT_EYEBROW_TOP to FaceContour.LEFT_EYEBROW_BOTTOM,
        FaceContour.RIGHT_EYEBROW_TOP to FaceContour.RIGHT_EYEBROW_BOTTOM
    )
    for ((topType, bottomType) in pairs) {
        checkCancelled()
        val top = face.getContour(topType) ?: emptyList<android.graphics.PointF>()
        val bottom = face.getContour(bottomType) ?: emptyList<android.graphics.PointF>()
        if (top.size < 3 || bottom.size < 3) continue
        val polygon = top + bottom.asReversed()
        val minX = polygon.minOf { it.x }.toInt().coerceIn(0, width - 1)
        val maxX = polygon.maxOf { it.x }.toInt().coerceIn(0, width - 1)
        val minY = polygon.minOf { it.y }.toInt().coerceIn(0, height - 1)
        val maxY = polygon.maxOf { it.y }.toInt().coerceIn(0, height - 1)
        if (maxX <= minX || maxY <= minY) continue
        for (y in minY..maxY) {
            if ((y - minY) % 4 == 0) checkCancelled()
            for (x in minX..maxX) {
                if (!face.ownsPixel(x, y)) continue
                if ((x - minX) % 96 == 0) checkCancelled()
                if (!pointInsidePolygon(x + 0.5f, y + 0.5f, polygon)) continue
                val offset = y * width + x
                val base = pixels[offset]
                val luminance = 0.299f * android.graphics.Color.red(base) +
                    0.587f * android.graphics.Color.green(base) +
                    0.114f * android.graphics.Color.blue(base)
                val hairGate = ((luminance - 18f) / 100f).coerceIn(0.12f, 1f)
                pixels[offset] = blendOverlay(base, color, strength * 0.58f * hairGate)
            }
        }
    }
}

/**
 * Adds a soft lash-density effect along the upper eyelid arc only.
 * The narrow stroke follows detected eye geometry and never fills the eye interior.
 */
private fun applyLashEnhancement(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    amount: Float,
    checkCancelled: () -> Unit = {}
) {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f || width < 3 || height < 3) return
    val radius = (face.bounds.height() * 0.0065f).coerceIn(1f, 3.5f)
    val radiusSquared = radius * radius
    val lashColor = android.graphics.Color.rgb(38, 29, 31)
    for (eyeType in listOf(FaceContour.LEFT_EYE, FaceContour.RIGHT_EYE)) {
        checkCancelled()
        val contour = face.getContour(eyeType) ?: continue
        if (contour.size < 6) continue
        val centerY = averagePointY(contour)
        val upperArc = contour.filter { it.y <= centerY }.sortedBy { it.x }
        if (upperArc.size < 3) continue
        val starts = upperArc.dropLast(1)
        val ends = upperArc.drop(1)
        val minX = (upperArc.minOf { it.x } - radius - 1f).toInt().coerceIn(0, width - 1)
        val maxX = (upperArc.maxOf { it.x } + radius + 1f).toInt().coerceIn(0, width - 1)
        val minY = (upperArc.minOf { it.y } - radius - 1f).toInt().coerceIn(0, height - 1)
        val maxY = (upperArc.maxOf { it.y } + radius + 1f).toInt().coerceIn(0, height - 1)
        for (y in minY..maxY) {
            if ((y - minY) % 4 == 0) checkCancelled()
            for (x in minX..maxX) {
                if (!face.ownsPixel(x, y)) continue
                if ((x - minX) % 96 == 0) checkCancelled()
                val px = x + 0.5f
                val py = y + 0.5f
                var nearestSquared = Float.MAX_VALUE
                for (segment in starts.indices) {
                    val a = starts[segment]
                    val b = ends[segment]
                    val dx = b.x - a.x
                    val dy = b.y - a.y
                    val lengthSquared = dx * dx + dy * dy
                    val t = if (lengthSquared <= 0.0001f) 0f else
                        (((px - a.x) * dx + (py - a.y) * dy) / lengthSquared).coerceIn(0f, 1f)
                    val nx = a.x + dx * t
                    val ny = a.y + dy * t
                    val ddx = px - nx
                    val ddy = py - ny
                    nearestSquared = minOf(nearestSquared, ddx * ddx + ddy * ddy)
                }
                if (nearestSquared >= radiusSquared) continue
                val falloff = (1f - kotlin.math.sqrt(nearestSquared) / radius).coerceIn(0f, 1f)
                val alpha = strength * 0.58f * falloff * falloff
                if (alpha > 0.003f) {
                    val offset = y * width + x
                    pixels[offset] = blendOverlay(pixels[offset], lashColor, alpha)
                }
            }
        }
    }
}

/**
 * Defines the lip edge with a feathered stroke on the two detected outer lip arcs.
 * Missing contours are a no-op; the inner mouth and surrounding skin are not filled.
 */
private fun applyLipLiner(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    amount: Float,
    color: Int,
    checkCancelled: () -> Unit = {}
) {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f || width < 3 || height < 3) return
    val upper = face.getContour(FaceContour.UPPER_LIP_TOP) ?: return
    val lower = face.getContour(FaceContour.LOWER_LIP_BOTTOM) ?: return
    if (upper.size < 3 || lower.size < 3) return
    val radius = (face.bounds.height() * 0.0045f).coerceIn(1f, 3f)
    val radiusSquared = radius * radius
    for (arc in listOf(upper, lower)) {
        checkCancelled()
        val starts = arc.dropLast(1)
        val ends = arc.drop(1)
        if (starts.isEmpty()) continue
        val minX = (arc.minOf { it.x } - radius - 1f).toInt().coerceIn(0, width - 1)
        val maxX = (arc.maxOf { it.x } + radius + 1f).toInt().coerceIn(0, width - 1)
        val minY = (arc.minOf { it.y } - radius - 1f).toInt().coerceIn(0, height - 1)
        val maxY = (arc.maxOf { it.y } + radius + 1f).toInt().coerceIn(0, height - 1)
        for (y in minY..maxY) {
            if ((y - minY) % 3 == 0) checkCancelled()
            for (x in minX..maxX) {
                if (!face.ownsPixel(x, y)) continue
                if ((x - minX) % 64 == 0) checkCancelled()
                val px = x + 0.5f
                val py = y + 0.5f
                var nearestSquared = Float.MAX_VALUE
                for (segment in starts.indices) {
                    val a = starts[segment]
                    val b = ends[segment]
                    val dx = b.x - a.x
                    val dy = b.y - a.y
                    val lengthSquared = dx * dx + dy * dy
                    val t = if (lengthSquared <= 0.0001f) 0f else
                        (((px - a.x) * dx + (py - a.y) * dy) / lengthSquared).coerceIn(0f, 1f)
                    val nx = a.x + dx * t
                    val ny = a.y + dy * t
                    val ddx = px - nx
                    val ddy = py - ny
                    nearestSquared = minOf(nearestSquared, ddx * ddx + ddy * ddy)
                }
                if (nearestSquared >= radiusSquared) continue
                val falloff = (1f - kotlin.math.sqrt(nearestSquared) / radius).coerceIn(0f, 1f)
                val alpha = strength * 0.52f * falloff
                if (alpha > 0.003f) {
                    val offset = y * width + x
                    pixels[offset] = blendOverlay(pixels[offset], color, alpha)
                }
            }
        }
    }
}

private fun applyLipGloss(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    amount: Float,
    checkCancelled: () -> Unit = {}
) {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f) return
    val upper = face.getContour(FaceContour.UPPER_LIP_TOP) ?: emptyList<android.graphics.PointF>()
    val lower = face.getContour(FaceContour.LOWER_LIP_BOTTOM) ?: emptyList<android.graphics.PointF>()
    if (upper.size < 3 || lower.size < 3) return
    val polygon = upper + lower.asReversed()
    val minX = polygon.minOf { it.x }.toInt().coerceIn(0, width - 1)
    val maxX = polygon.maxOf { it.x }.toInt().coerceIn(0, width - 1)
    val minY = polygon.minOf { it.y }.toInt().coerceIn(0, height - 1)
    val maxY = polygon.maxOf { it.y }.toInt().coerceIn(0, height - 1)
    if (maxX <= minX || maxY <= minY) return
    val centerX = averagePointX(polygon)
    val centerY = averagePointY(polygon)
    val radiusX = ((maxX - minX) * 0.55f).coerceAtLeast(1f)
    val radiusY = ((maxY - minY) * 0.65f).coerceAtLeast(1f)
    for (y in minY..maxY) {
        if ((y - minY) % 4 == 0) checkCancelled()
        for (x in minX..maxX) {
            if (!face.ownsPixel(x, y)) continue
            if ((x - minX) % 64 == 0) checkCancelled()
            if (!pointInsidePolygon(x + 0.5f, y + 0.5f, polygon)) continue
            val nx = (x - centerX) / radiusX
            val ny = (y - centerY) / radiusY
            val highlightShape = (1f - nx * nx).coerceIn(0f, 1f) *
                (1f - kotlin.math.abs(ny) * 0.75f).coerceIn(0f, 1f)
            if (highlightShape <= 0.01f) continue
            val offset = y * width + x
            val base = pixels[offset]
            val red = android.graphics.Color.red(base).toFloat()
            val green = android.graphics.Color.green(base).toFloat()
            val blue = android.graphics.Color.blue(base).toFloat()
            val luminance = 0.299f * red + 0.587f * green + 0.114f * blue
            val brightnessGate = ((luminance - 48f) / 150f).coerceIn(0f, 1f)
            val alpha = strength * 0.24f * highlightShape * brightnessGate
            if (alpha <= 0.003f) continue
            pixels[offset] = blendOverlay(base, android.graphics.Color.rgb(255, 246, 246), alpha)
        }
    }
}

private fun applyTeethWhitening(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    amount: Float,
    checkCancelled: () -> Unit = {}
) {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f) return
    val upperInner = face.getContour(FaceContour.UPPER_LIP_BOTTOM) ?: emptyList<android.graphics.PointF>()
    val lowerInner = face.getContour(FaceContour.LOWER_LIP_TOP) ?: emptyList<android.graphics.PointF>()
    if (upperInner.size < 3 || lowerInner.size < 3) return
    val mouthPolygon = upperInner + lowerInner.asReversed()
    val minX = mouthPolygon.minOf { it.x }.toInt().coerceIn(0, width - 1)
    val maxX = mouthPolygon.maxOf { it.x }.toInt().coerceIn(0, width - 1)
    val minY = mouthPolygon.minOf { it.y }.toInt().coerceIn(0, height - 1)
    val maxY = mouthPolygon.maxOf { it.y }.toInt().coerceIn(0, height - 1)
    if (maxX <= minX || maxY <= minY) return

    for (y in minY..maxY) {
        if ((y - minY) % 4 == 0) checkCancelled()
        for (x in minX..maxX) {
            if (!face.ownsPixel(x, y)) continue
            if ((x - minX) % 64 == 0) checkCancelled()
            if (!pointInsidePolygon(x.toFloat() + 0.5f, y.toFloat() + 0.5f, mouthPolygon)) continue
            val offset = y * width + x
            val color = pixels[offset]
            val red = android.graphics.Color.red(color).toFloat()
            val green = android.graphics.Color.green(color).toFloat()
            val blue = android.graphics.Color.blue(color).toFloat()
            val luminance = 0.299f * red + 0.587f * green + 0.114f * blue
            val chroma = maxOf(red, green, blue) - minOf(red, green, blue)
            // Teeth tend to be both brighter and less saturated than gums, lips and the
            // dark oral cavity. Fade the operation out rather than hard-thresholding.
            val brightnessGate = ((luminance - 88f) / 105f).coerceIn(0f, 1f)
            val neutralGate = (1f - chroma / 105f).coerceIn(0f, 1f)
            val alpha = strength * 0.52f * brightnessGate * neutralGate
            if (alpha <= 0.004f) continue
            val targetLuminance = luminance + (255f - luminance) * 0.24f
            pixels[offset] = android.graphics.Color.rgb(
                (red + (targetLuminance - red) * alpha).toInt().coerceIn(0, 255),
                (green + (targetLuminance - green) * alpha).toInt().coerceIn(0, 255),
                (blue + (targetLuminance - blue) * alpha).toInt().coerceIn(0, 255)
            )
        }
    }
}

/**
 * Applies cheek contour and highlight from detected cheek contours rather than
 * fixed face-box coordinates. The face oval and facial-detail polygons act as
 * hard guards so makeup does not spill onto eyes, lips or the background.
 */
private fun applyCheekSculpt(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    bounds: android.graphics.Rect,
    contourAmount: Float,
    highlightAmount: Float,
    checkCancelled: () -> Unit = {}
) {
    val contourStrength = contourAmount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val highlightStrength = highlightAmount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (contourStrength <= 0.001f && highlightStrength <= 0.001f) return
    val faceOval = face.getContour(FaceContour.FACE).orEmpty()
    val protected = listOf(FaceContour.LEFT_EYE, FaceContour.RIGHT_EYE,
        FaceContour.UPPER_LIP_TOP, FaceContour.LOWER_LIP_BOTTOM)
        .mapNotNull { face.getContour(it)?.takeIf { points -> points.size >= 4 } }
    val contourColor = android.graphics.Color.rgb(104, 70, 57)
    val highlightColor = android.graphics.Color.rgb(255, 224, 202)
    for (cheekType in listOf(FaceContour.LEFT_CHEEK, FaceContour.RIGHT_CHEEK)) {
        checkCancelled()
        val cheek = face.getContour(cheekType) ?: continue
        if (cheek.size < 3) continue
        val centerX = averagePointX(cheek)
        val centerY = averagePointY(cheek)
        val radiusX = (bounds.width() * 0.135f).coerceAtLeast(3f)
        val radiusY = (bounds.height() * 0.075f).coerceAtLeast(3f)
        val x0 = (centerX - radiusX).toInt().coerceIn(0, width - 1)
        val x1 = (centerX + radiusX).toInt().coerceIn(0, width - 1)
        val y0 = (centerY - radiusY * 0.65f).toInt().coerceIn(0, height - 1)
        val y1 = (centerY + radiusY * 1.35f).toInt().coerceIn(0, height - 1)
        if (x1 <= x0 || y1 <= y0) continue
        for (y in y0..y1) {
            if ((y - y0) % 6 == 0) checkCancelled()
            for (x in x0..x1) {
                if (!face.ownsPixel(x, y)) continue
                if ((x - x0) % 128 == 0) checkCancelled()
                if (faceOval.size >= 8 && !pointInsidePolygon(x + 0.5f, y + 0.5f, faceOval)) continue
                if (protected.any { pointInsidePolygon(x + 0.5f, y + 0.5f, it) }) continue
                val nx = (x - centerX) / radiusX
                val ny = (y - centerY) / radiusY
                val distance = nx * nx + ny * ny
                if (distance >= 1f) continue
                val falloff = (1f - distance) * (1f - distance)
                val offset = y * width + x
                if (contourStrength > 0f && ny > -0.15f) {
                    val alpha = contourStrength * 0.17f * falloff * ((ny + 0.15f) / 1.15f).coerceIn(0f, 1f)
                    pixels[offset] = blendOverlay(pixels[offset], contourColor, alpha)
                }
                if (highlightStrength > 0f && ny < 0.35f) {
                    val alpha = highlightStrength * 0.15f * falloff * (1f - ((ny - 0.35f) / -1.35f).coerceIn(0f, 1f))
                    pixels[offset] = blendOverlay(pixels[offset], highlightColor, alpha)
                }
            }
        }
    }
}

private fun applyCheekBlush(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    contour: Int,
    bounds: android.graphics.Rect,
    amount: Float,
    color: Int,
    checkCancelled: () -> Unit = {}
) {
    val points = face.getContour(contour) ?: return
    if (points.size < 3) return
    val centerX = averagePointX(points)
    val centerY = averagePointY(points)
    val radiusX = (bounds.width() * 0.14f).coerceAtLeast(3f)
    val radiusY = (bounds.height() * 0.075f).coerceAtLeast(3f)
    val x0 = (centerX - radiusX).toInt().coerceIn(0, width - 1)
    val x1 = (centerX + radiusX).toInt().coerceIn(0, width - 1)
    val y0 = (centerY - radiusY).toInt().coerceIn(0, height - 1)
    val y1 = (centerY + radiusY).toInt().coerceIn(0, height - 1)
    val blushColor = color
    for (y in y0..y1) {
        if ((y - y0) % 8 == 0) checkCancelled()
        for (x in x0..x1) {
            if (!face.ownsPixel(x, y)) continue
        if ((x - x0) % 128 == 0) checkCancelled()
        val nx = (x - centerX) / radiusX
        val ny = (y - centerY) / radiusY
        val distance = nx * nx + ny * ny
        if (distance >= 1f) continue
        val alpha = amount * (1f - distance) * (1f - distance)
        val offset = y * width + x
        pixels[offset] = blendOverlay(pixels[offset], blushColor, alpha)
        }
    }
}

private fun applyCheekLift(
    pixels: IntArray,
    width: Int,
    height: Int,
    face: FaceGeometry,
    contour: Int,
    bounds: android.graphics.Rect,
    amount: Float,
    ownershipBounds: List<FaceOrderBounds>? = null,
    ownerFaceIndex: Int = -1,
    checkCancelled: () -> Unit = {}
) {
    val points = face.getContour(contour) ?: return
    if (points.size < 3) return
    warpFaceFeature(
        pixels, width, height, averagePointX(points), averagePointY(points),
        bounds.width() * 0.17f, bounds.height() * 0.12f,
        1f, 1f, bounds.height() * 0.025f * amount.coerceIn(0f, 1f),
        ownershipBounds = ownershipBounds,
        ownerFaceIndex = ownerFaceIndex,
        checkCancelled = checkCancelled
    )
}

/**
 * Immutable face geometry detached from ML Kit's original image coordinate space.
 * Preview rendering can scale every landmark and contour together with its bitmap,
 * while export continues to use the original full-resolution detector coordinates.
 */
private data class FaceGeometry(
    val bounds: android.graphics.Rect,
    private val landmarks: Map<Int, android.graphics.PointF>,
    private val contours: Map<Int, List<android.graphics.PointF>>,
    private val ownershipBounds: List<FaceOrderBounds>? = null,
    private val ownerIndex: Int = -1
) {
    fun getLandmark(type: Int): android.graphics.PointF? = landmarks[type]
    fun getContour(type: Int): List<android.graphics.PointF>? = contours[type]
    fun ownsPixel(x: Int, y: Int): Boolean =
        ownershipBounds?.let { faceOwnsPixel(it, ownerIndex, x, y) } ?: true

    companion object {
        private val landmarkTypes = listOf(
            com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE,
            com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE,
            com.google.mlkit.vision.face.FaceLandmark.MOUTH_LEFT,
            com.google.mlkit.vision.face.FaceLandmark.MOUTH_RIGHT
        )
        private val contourTypes = listOf(
            FaceContour.FACE,
            FaceContour.LEFT_CHEEK,
            FaceContour.RIGHT_CHEEK,
            FaceContour.LEFT_EYE,
            FaceContour.RIGHT_EYE,
            FaceContour.LEFT_EYEBROW_TOP,
            FaceContour.LEFT_EYEBROW_BOTTOM,
            FaceContour.RIGHT_EYEBROW_TOP,
            FaceContour.RIGHT_EYEBROW_BOTTOM,
            FaceContour.UPPER_LIP_TOP,
            FaceContour.UPPER_LIP_BOTTOM,
            FaceContour.LOWER_LIP_TOP,
            FaceContour.LOWER_LIP_BOTTOM,
            FaceContour.NOSE_BRIDGE,
            FaceContour.NOSE_BOTTOM
        )

        fun from(face: Face, scale: Float = 1f): FaceGeometry {
            val safeScale = scale.takeIf { it.isFinite() && it > 0f } ?: 1f
            val sourceBounds = face.boundingBox
            val scaledBounds = android.graphics.Rect(
                (sourceBounds.left * safeScale).toInt(),
                (sourceBounds.top * safeScale).toInt(),
                (sourceBounds.right * safeScale).toInt().coerceAtLeast((sourceBounds.left * safeScale).toInt() + 1),
                (sourceBounds.bottom * safeScale).toInt().coerceAtLeast((sourceBounds.top * safeScale).toInt() + 1)
            )
            val scaledLandmarks = landmarkTypes.mapNotNull { type ->
                face.getLandmark(type)?.position?.let { point ->
                    type to android.graphics.PointF(point.x * safeScale, point.y * safeScale)
                }
            }.toMap()
            val scaledContours = contourTypes.mapNotNull { type ->
                face.getContour(type)?.points?.takeIf { it.isNotEmpty() }?.let { points ->
                    type to points.map { point ->
                        android.graphics.PointF(point.x * safeScale, point.y * safeScale)
                    }
                }
            }.toMap()
            return FaceGeometry(scaledBounds, scaledLandmarks, scaledContours)
        }
    }
}

private fun applyFaceEffects(
    source: Bitmap,
    faces: List<Face>,
    settings: List<FaceEffectSettings>,
    checkCancelled: () -> Unit = {},
    faceGeometryOverride: List<FaceGeometry>? = null
): Bitmap {
    val rawFaceGeometries = faceGeometryOverride ?: faces.map { FaceGeometry.from(it) }
    if (rawFaceGeometries.isEmpty()) return source
    val ownershipBounds = rawFaceGeometries.map { geometry ->
        val bounds = geometry.bounds
        FaceOrderBounds(bounds.left, bounds.top, bounds.right, bounds.bottom)
    }
    val faceGeometries = rawFaceGeometries.mapIndexed { index, geometry ->
        geometry.copy(ownershipBounds = ownershipBounds, ownerIndex = index)
    }
    val width = source.width
    val height = source.height
    if (width < 3 || height < 3) return source
    val pixelCount = width.toLong() * height.toLong()
    if (pixelCount <= 0L || pixelCount > Int.MAX_VALUE.toLong()) return source
    // Effect settings can be restored from snapshots as well as changed by sliders.
    // Normalize every float once so NaN/Infinity cannot bypass comparisons or poison pixel math.
    fun safeAmount(value: Float): Float = value.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val safeSettings = settings.map { effect ->
        effect.copy(
            smoothing = safeAmount(effect.smoothing),
            wrinkleReduction = safeAmount(effect.wrinkleReduction),
            blush = safeAmount(effect.blush),
            lipstick = safeAmount(effect.lipstick),
            eyeBrightening = safeAmount(effect.eyeBrightening),
            smile = safeAmount(effect.smile),
            noseSlimming = safeAmount(effect.noseSlimming),
            noseTipLift = safeAmount(effect.noseTipLift),
            noseShortening = safeAmount(effect.noseShortening),
            eyeSpacing = safeAmount(effect.eyeSpacing),
            lipWidth = safeAmount(effect.lipWidth),
            lipPlump = safeAmount(effect.lipPlump),
            cheekLift = safeAmount(effect.cheekLift),
            underEyeBrightening = safeAmount(effect.underEyeBrightening),
            rednessReduction = safeAmount(effect.rednessReduction),
            shineControl = safeAmount(effect.shineControl),
            eyeWhitesBrightening = safeAmount(effect.eyeWhitesBrightening),
            teethWhitening = safeAmount(effect.teethWhitening),
            eyeLiner = safeAmount(effect.eyeLiner),
            eyeShadow = safeAmount(effect.eyeShadow),
            lipGloss = safeAmount(effect.lipGloss),
            lipLiner = safeAmount(effect.lipLiner),
            lashEnhancement = safeAmount(effect.lashEnhancement),
            eyebrowTint = safeAmount(effect.eyebrowTint),
            foundation = safeAmount(effect.foundation),
            contour = safeAmount(effect.contour),
            highlight = safeAmount(effect.highlight),
            tan = safeAmount(effect.tan),
            concealer = safeAmount(effect.concealer),
            eyeClarity = safeAmount(effect.eyeClarity),
            lipSaturation = safeAmount(effect.lipSaturation),
            faceSlimming = safeAmount(effect.faceSlimming),
            faceWidening = safeAmount(effect.faceWidening),
            jawSlimming = safeAmount(effect.jawSlimming),
            jawWidening = safeAmount(effect.jawWidening),
            leftFaceSlimming = safeAmount(effect.leftFaceSlimming),
            rightFaceSlimming = safeAmount(effect.rightFaceSlimming),
            leftJawSlimming = safeAmount(effect.leftJawSlimming),
            rightJawSlimming = safeAmount(effect.rightJawSlimming),
            chinLength = safeAmount(effect.chinLength),
            eyeEnlarge = safeAmount(effect.eyeEnlarge),
            eyeWidth = safeAmount(effect.eyeWidth),
            eyeHeight = safeAmount(effect.eyeHeight),
            leftEyeEnlarge = safeAmount(effect.leftEyeEnlarge),
            rightEyeEnlarge = safeAmount(effect.rightEyeEnlarge),
            cheekVolume = safeAmount(effect.cheekVolume),
            foreheadHeight = safeAmount(effect.foreheadHeight)
        )
    }
    if (safeSettings.none { it.smoothing > 0f || it.wrinkleReduction > 0f || it.blush > 0f || it.lipstick > 0f || it.eyeBrightening > 0f || it.smile > 0f || it.noseSlimming > 0f || it.noseTipLift > 0f || it.noseShortening > 0f || it.eyeSpacing > 0f || it.lipPlump > 0f || it.lipWidth > 0f || it.cheekLift > 0f || it.underEyeBrightening > 0f || it.rednessReduction > 0f || it.shineControl > 0f || it.eyeWhitesBrightening > 0f || it.teethWhitening > 0f || it.eyeLiner > 0f || it.eyeShadow > 0f || it.lipGloss > 0f || it.lipLiner > 0f || it.lashEnhancement > 0f || it.eyebrowTint > 0f || it.foundation > 0f || it.contour > 0f || it.highlight > 0f || it.tan > 0f || it.concealer > 0f || it.eyeClarity > 0f || it.lipSaturation > 0f || it.faceSlimming > 0f || it.faceWidening > 0f || it.jawSlimming > 0f || it.jawWidening > 0f || it.leftFaceSlimming > 0f || it.rightFaceSlimming > 0f || it.leftJawSlimming > 0f || it.rightJawSlimming > 0f || it.chinLength > 0f || it.eyeEnlarge > 0f || it.eyeWidth > 0f || it.eyeHeight > 0f || it.leftEyeEnlarge > 0f || it.rightEyeEnlarge > 0f || it.cheekVolume > 0f || it.foreheadHeight > 0f || it.glassesStyle >= 0 }) return source
    val needsImmutableSourcePixels = safeSettings.any { it.smoothing > 0f || it.wrinkleReduction > 0f || it.eyeBrightening > 0f || it.eyeClarity > 0f }
    val pixels = IntArray(pixelCount.toInt())
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    // Smoothing, wrinkle reduction and eye brightening read neighboring pixels
    // from an immutable source buffer. Other effects can safely modify the result array.
    val result = if (needsImmutableSourcePixels) pixels.copyOf() else pixels

    faceGeometries.forEachIndexed { index, face ->
        checkCancelled()
        val effect = safeSettings.getOrNull(index) ?: FaceEffectSettings()
        val bounds = face.bounds
        val left = bounds.left.coerceIn(1, width - 2)
        val right = bounds.right.coerceIn(1, width - 2)
        val top = bounds.top.coerceIn(1, height - 2)
        val bottom = bounds.bottom.coerceIn(1, height - 2)
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f
        val rx = ((right - left) * 0.48f).coerceAtLeast(1f)
        val ry = ((bottom - top) * 0.48f).coerceAtLeast(1f)
        val faceOvalPoints = face.getContour(FaceContour.FACE).orEmpty()
        val faceOvalSpans = if (faceOvalPoints.size >= 8) {
            createPolygonScanlineBounds(faceOvalPoints.map { it.x to it.y }, top, bottom, width)
        } else null
        val smoothAmount = effect.smoothing.coerceIn(0f, 1f) * 0.48f
        val wrinkleAmount = effect.wrinkleReduction.coerceIn(0f, 1f) * 0.24f
        val eyeAmount = effect.eyeBrightening.coerceIn(0f, 1f) * 0.28f

        if (smoothAmount > 0f || wrinkleAmount > 0f || eyeAmount > 0f || effect.rednessReduction > 0f || effect.shineControl > 0f || effect.foundation > 0f || effect.contour > 0f || effect.highlight > 0f || effect.tan > 0f || effect.concealer > 0f) {
            val leftEye = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE)
            val rightEye = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE)
            val mouthLeft = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_LEFT)
            val mouthRight = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_RIGHT)
            val eyeRadius2 = (rx * 0.13f) * (rx * 0.13f)
            val mouthRadius2 = (rx * 0.17f) * (rx * 0.17f)
            val leftEyeX = leftEye?.x ?: Float.NaN
            val leftEyeY = leftEye?.y ?: Float.NaN
            val rightEyeX = rightEye?.x ?: Float.NaN
            val rightEyeY = rightEye?.y ?: Float.NaN
            val mouthLeftX = mouthLeft?.x ?: Float.NaN
            val mouthLeftY = mouthLeft?.y ?: Float.NaN
            val mouthRightX = mouthRight?.x ?: Float.NaN
            val mouthRightY = mouthRight?.y ?: Float.NaN
            val hasLeftEye = leftEye != null
            val hasRightEye = rightEye != null
            val hasMouthLeft = mouthLeft != null
            val hasMouthRight = mouthRight != null
            val hasEyeLandmarks = hasLeftEye || hasRightEye
            val hasMouthLandmarks = hasMouthLeft || hasMouthRight
            // Face bounds stay fixed during this render. Precompute normalized
            // coordinates once per axis instead of dividing for every pixel.
            val normalizedX = FloatArray(right - left + 1) { offset -> (left + offset - cx) / rx }
            val normalizedY = FloatArray(bottom - top + 1) { offset -> (top + offset - cy) / ry }
            for (y in top..bottom) {
                if ((y - top) % 8 == 0) checkCancelled()
                val ny = normalizedY[y - top]
                val nySquared = ny * ny
                for (x in left..right) {
                if ((x - left) % 256 == 0) checkCancelled()
                val nx = normalizedX[x - left]
                if (nx * nx + nySquared > 1f) continue
                if (!faceOwnsPixel(ownershipBounds, index, x, y)) continue
                if (faceOvalSpans != null && !faceOvalSpans.contains(x, y)) continue
                val nearEye = hasEyeLandmarks && (
                    (hasLeftEye && (x - leftEyeX) * (x - leftEyeX) + (y - leftEyeY) * (y - leftEyeY) < eyeRadius2) ||
                        (hasRightEye && (x - rightEyeX) * (x - rightEyeX) + (y - rightEyeY) * (y - rightEyeY) < eyeRadius2)
                    )
                val nearMouth = hasMouthLandmarks && (
                    (hasMouthLeft && (x - mouthLeftX) * (x - mouthLeftX) + (y - mouthLeftY) * (y - mouthLeftY) < mouthRadius2) ||
                        (hasMouthRight && (x - mouthRightX) * (x - mouthRightX) + (y - mouthRightY) * (y - mouthRightY) < mouthRadius2)
                    )
                if (nearMouth) continue
                val original = pixels[y * width + x]
                val originalR = android.graphics.Color.red(original).toFloat()
                val originalG = android.graphics.Color.green(original).toFloat()
                val originalB = android.graphics.Color.blue(original).toFloat()
                var r = originalR
                var g = originalG
                var b = originalB

                // Keep eyes and brows crisp: skin smoothing must not wash out facial details.
                if (smoothAmount > 0f && !nearEye) {
                    var sumR = 0f; var sumG = 0f; var sumB = 0f; var totalWeight = 0f
                    for (dy in -1..1) for (dx in -1..1) {
                        val neighborX = (x + dx).coerceIn(0, width - 1)
                        val neighborY = (y + dy).coerceIn(0, height - 1)
                        if (!faceOwnsPixel(ownershipBounds, index, neighborX, neighborY)) continue
                        val neighbor = pixels[neighborY * width + neighborX]
                        val nr = android.graphics.Color.red(neighbor).toFloat()
                        val ng = android.graphics.Color.green(neighbor).toFloat()
                        val nb = android.graphics.Color.blue(neighbor).toFloat()
                        val dr = nr - originalR
                        val dg = ng - originalG
                        val db = nb - originalB
                        val colorDistance = dr * dr + dg * dg + db * db
                        val spatialWeight = if (dx == 0 && dy == 0) 4f else if (dx == 0 || dy == 0) 2f else 1f
                        val edgeWeight = 1f / (1f + colorDistance / 1800f)
                        val weight = spatialWeight * edgeWeight
                        sumR += nr * weight
                        sumG += ng * weight
                        sumB += nb * weight
                        totalWeight += weight
                    }
                    if (totalWeight > 0f) {
                        val blurR = sumR / totalWeight
                        val blurG = sumG / totalWeight
                        val blurB = sumB / totalWeight
                        r = originalR + (blurR - originalR) * smoothAmount
                        g = originalG + (blurG - originalG) * smoothAmount
                        b = originalB + (blurB - originalB) * smoothAmount
                    }
                }
                // Low-strength bilateral pass reduces fine crease contrast while preserving stronger edges.
                if (wrinkleAmount > 0f && !nearEye) {
                    var creaseR = 0f; var creaseG = 0f; var creaseB = 0f; var creaseWeight = 0f
                    for (dy in -2..2) for (dx in -2..2) {
                        val neighborX = (x + dx).coerceIn(0, width - 1)
                        val neighborY = (y + dy).coerceIn(0, height - 1)
                        if (!faceOwnsPixel(ownershipBounds, index, neighborX, neighborY)) continue
                        val neighbor = pixels[neighborY * width + neighborX]
                        val nr = android.graphics.Color.red(neighbor).toFloat()
                        val ng = android.graphics.Color.green(neighbor).toFloat()
                        val nb = android.graphics.Color.blue(neighbor).toFloat()
                        val dr = nr - originalR; val dg = ng - originalG; val db = nb - originalB
                        val distance = dr * dr + dg * dg + db * db
                        val spatial = 1f / (1f + (dx * dx + dy * dy) * 0.35f)
                        val weight = spatial / (1f + distance / 1250f)
                        creaseR += nr * weight; creaseG += ng * weight; creaseB += nb * weight
                        creaseWeight += weight
                    }
                    if (creaseWeight > 0f) {
                        r += (creaseR / creaseWeight - r) * wrinkleAmount
                        g += (creaseG / creaseWeight - g) * wrinkleAmount
                        b += (creaseB / creaseWeight - b) * wrinkleAmount
                    }
                }
                if (!nearEye && !nearMouth) {
                    val faceWidth = bounds.width().toFloat().coerceAtLeast(1f)
                    val faceHeight = bounds.height().toFloat().coerceAtLeast(1f)
                    val nx = (x - bounds.left) / faceWidth
                    val ny = (y - bounds.top) / faceHeight
                    val luminance = 0.299f * originalR + 0.587f * originalG + 0.114f * originalB
                    val tan = effect.tan.coerceIn(0f, 1f) * 0.18f
                    if (tan > 0f && luminance in 36f..224f) {
                        val tanGate = (1f - ((luminance - 205f) / 65f).coerceIn(0f, 1f))
                        r += 16f * tan * tanGate
                        g += 7f * tan * tanGate
                        b -= 5f * tan * tanGate
                    }
                    // Concealer follows each detected eye independently. A generic horizontal
                    // band can paint the nose bridge or upper cheeks on unusual face poses.
                    val leftUnderEye = if (hasLeftEye) {
                        underEyeCoverage(x.toFloat(), y.toFloat(), leftEyeX, leftEyeY, faceWidth, faceHeight)
                    } else 0f
                    val rightUnderEye = if (hasRightEye) {
                        underEyeCoverage(x.toFloat(), y.toFloat(), rightEyeX, rightEyeY, faceWidth, faceHeight)
                    } else 0f
                    val underEyeBand = maxOf(leftUnderEye, rightUnderEye)
                    val concealer = effect.concealer.coerceIn(0f, 1f) * underEyeBand * 0.15f
                    if (concealer > 0f && luminance < 210f) {
                        r += (230f - r).coerceAtLeast(0f) * concealer
                        g += (224f - g).coerceAtLeast(0f) * concealer
                        b += (218f - b).coerceAtLeast(0f) * concealer
                    }
                    val foundation = effect.foundation.coerceIn(0f, 1f) * 0.16f
                    if (foundation > 0f && luminance in 42f..224f) {
                        val neutral = (r + g + b) / 3f
                        r += (neutral - r) * foundation
                        g += (neutral - g) * foundation * 0.82f
                        b += (neutral - b) * foundation * 0.72f
                    }
                    val redness = effect.rednessReduction.coerceIn(0f, 1f)
                    if (redness > 0f && luminance in 48f..218f) {
                        val redExcess = originalR - maxOf(originalG, originalB)
                        val rednessGate = ((redExcess - 7f) / 52f).coerceIn(0f, 1f)
                        val correction = redExcess.coerceAtLeast(0f) * redness * rednessGate * 0.22f
                        r -= correction
                        g += correction * 0.10f
                    }
                    val shine = effect.shineControl.coerceIn(0f, 1f)
                    if (shine > 0f && luminance > 168f) {
                        val highlightGate = ((luminance - 168f) / 87f).coerceIn(0f, 1f)
                        val scale = 1f - shine * highlightGate * 0.13f
                        r *= scale
                        g *= scale
                        b *= scale
                    }
                }
                if (nearEye && eyeAmount > 0f) {
                    r += (255f - r) * eyeAmount
                    g += (255f - g) * eyeAmount
                    b += (255f - b) * eyeAmount
                }
                result[y * width + x] = android.graphics.Color.rgb(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
                }
            }
        }
    }

    // The immutable source pixel buffer is no longer needed after skin and eye processing.

    faceGeometries.forEachIndexed { index, face ->
        checkCancelled()
        val effect = safeSettings.getOrNull(index) ?: FaceEffectSettings()
        val bounds = face.bounds
        val contourAmount = effect.contour.coerceIn(0f, 1f)
        val highlightAmount = effect.highlight.coerceIn(0f, 1f)
        if (contourAmount > 0f || highlightAmount > 0f) {
            applyCheekSculpt(result, width, height, face, bounds, contourAmount, highlightAmount, checkCancelled)
        }
        val blushAmount = effect.blush.coerceIn(0f, 1f) * 0.34f
        if (blushAmount > 0f) {
            applyCheekBlush(result, width, height, face, FaceContour.LEFT_CHEEK, bounds, blushAmount, effect.blushColor, checkCancelled)
            applyCheekBlush(result, width, height, face, FaceContour.RIGHT_CHEEK, bounds, blushAmount, effect.blushColor, checkCancelled)
        }
        val eyeClarityAmount = effect.eyeClarity.coerceIn(0f, 1f)
        if (eyeClarityAmount > 0f) {
            applyEyeClarity(result, pixels, width, height, face, eyeClarityAmount, checkCancelled)
        }
        val eyeWhitesAmount = effect.eyeWhitesBrightening.coerceIn(0f, 1f)
        if (eyeWhitesAmount > 0f) {
            applyEyeWhitesBrightening(result, width, height, face, eyeWhitesAmount, checkCancelled)
        }
        val underEyeAmount = effect.underEyeBrightening.coerceIn(0f, 1f) * 0.32f
        if (underEyeAmount > 0f) {
            val leftEye = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE)
            if (leftEye != null) {
                applyUnderEyeBrightening(
                    result, width, height, face, leftEye.x, leftEye.y, underEyeAmount,
                    face.getContour(FaceContour.LEFT_EYE).orEmpty(), checkCancelled
                )
            }
            val rightEye = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE)
            if (rightEye != null) {
                applyUnderEyeBrightening(
                    result, width, height, face, rightEye.x, rightEye.y, underEyeAmount,
                    face.getContour(FaceContour.RIGHT_EYE).orEmpty(), checkCancelled
                )
            }
        }
        val lipstickAmount = effect.lipstick.coerceIn(0f, 1f) * 0.58f
        if (lipstickAmount > 0f) {
            val upperLip = face.getContour(FaceContour.UPPER_LIP_TOP).orEmpty()
            val lowerLip = face.getContour(FaceContour.LOWER_LIP_BOTTOM).orEmpty()
            val lipPolygon = upperLip + lowerLip.asReversed()
            if (lipPolygon.size >= 6) {
                val minX = lipPolygon.minOf { it.x }.toInt().coerceIn(0, width - 1)
                val maxX = lipPolygon.maxOf { it.x }.toInt().coerceIn(0, width - 1)
                val minY = lipPolygon.minOf { it.y }.toInt().coerceIn(0, height - 1)
                val maxY = lipPolygon.maxOf { it.y }.toInt().coerceIn(0, height - 1)
                for (y in minY..maxY) {
                    if ((y - minY) % 8 == 0) checkCancelled()
                    for (x in minX..maxX) {
                    if (!face.ownsPixel(x, y)) continue
                    if (!pointInsidePolygon(x + 0.5f, y + 0.5f, lipPolygon)) continue
                    val offset = y * width + x
                    result[offset] = blendOverlay(result[offset], effect.lipstickColor, lipstickAmount)
                    }
                }
            }
        }
        if (effect.faceSlimming > 0f || effect.faceWidening > 0f) {
            val faceOval = face.getContour(FaceContour.FACE).orEmpty()
            if (faceOval.size >= 8) {
                warpFaceFeature(
                    result, width, height, averagePointX(faceOval), averagePointY(faceOval),
                    bounds.width() * 0.47f, bounds.height() * 0.47f,
                    1f + effect.faceSlimming.coerceIn(0f, 1f) * 0.14f - effect.faceWidening.coerceIn(0f, 1f) * 0.12f, 1f,
                    ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
        }
        if (effect.jawSlimming > 0f || effect.jawWidening > 0f) {
            val lowerFacePoints = face.getContour(FaceContour.FACE).orEmpty()
                .filter { it.y >= bounds.top + bounds.height() * 0.56f }
            if (lowerFacePoints.size >= 4) {
                warpFaceFeature(
                    result, width, height, averagePointX(lowerFacePoints), averagePointY(lowerFacePoints),
                    bounds.width() * 0.36f, bounds.height() * 0.22f,
                    1f + effect.jawSlimming.coerceIn(0f, 1f) * 0.12f - effect.jawWidening.coerceIn(0f, 1f) * 0.10f, 1f,
                    ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
        }
        // Independent left/right shaping is applied after global slimming so users
        // can correct natural asymmetry without forcing the opposite side to match.
        val faceSideContour = face.getContour(FaceContour.FACE).orEmpty()
        if (faceSideContour.size >= 8) {
            val faceCenterX = averagePointX(faceSideContour)
            val upperSideY = bounds.top + bounds.height() * 0.28f
            val lowerSideY = bounds.top + bounds.height() * 0.88f
            val leftSide = faceSideContour.filter { it.x < faceCenterX && it.y in upperSideY..lowerSideY }
            val rightSide = faceSideContour.filter { it.x >= faceCenterX && it.y in upperSideY..lowerSideY }
            fun applySideSlimming(points: List<android.graphics.PointF>, amount: Float, verticalRadius: Float, horizontalRadius: Float) {
                val strength = amount.coerceIn(0f, 1f)
                if (points.size < 3 || strength <= 0f) return
                warpFaceFeature(
                    result, width, height, averagePointX(points), averagePointY(points),
                    horizontalRadius, verticalRadius, 1f + strength * 0.11f, 1f,
                    ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
            applySideSlimming(leftSide, effect.leftFaceSlimming, bounds.height() * 0.29f, bounds.width() * 0.22f)
            applySideSlimming(rightSide, effect.rightFaceSlimming, bounds.height() * 0.29f, bounds.width() * 0.22f)
            val lowerLeft = leftSide.filter { it.y >= bounds.top + bounds.height() * 0.55f }
            val lowerRight = rightSide.filter { it.y >= bounds.top + bounds.height() * 0.55f }
            applySideSlimming(lowerLeft, effect.leftJawSlimming, bounds.height() * 0.17f, bounds.width() * 0.19f)
            applySideSlimming(lowerRight, effect.rightJawSlimming, bounds.height() * 0.17f, bounds.width() * 0.19f)
        }
        if (effect.chinLength > 0f) {
            val faceOval = face.getContour(FaceContour.FACE).orEmpty()
            val chinPoints = faceOval.filter { it.y >= bounds.top + bounds.height() * 0.72f }
            if (chinPoints.size >= 3) {
                warpFaceFeature(
                    result, width, height, averagePointX(chinPoints), averagePointY(chinPoints),
                    bounds.width() * 0.22f, bounds.height() * 0.13f,
                    1f, 1f - effect.chinLength.coerceIn(0f, 1f) * 0.12f,
                    offsetY = -bounds.height() * 0.012f * effect.chinLength.coerceIn(0f, 1f),
                    ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
        }
        if (effect.eyeSpacing > 0f) {
            val leftEye = face.getContour(FaceContour.LEFT_EYE).orEmpty()
            val rightEye = face.getContour(FaceContour.RIGHT_EYE).orEmpty()
            if (leftEye.size >= 4 && rightEye.size >= 4) {
                val shift = bounds.width() * 0.025f * effect.eyeSpacing.coerceIn(0f, 1f)
                warpFaceFeature(
                    result, width, height, averagePointX(leftEye), averagePointY(leftEye),
                    bounds.width() * 0.105f, bounds.height() * 0.065f,
                    1f, 1f, offsetX = shift, ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
                warpFaceFeature(
                    result, width, height, averagePointX(rightEye), averagePointY(rightEye),
                    bounds.width() * 0.105f, bounds.height() * 0.065f,
                    1f, 1f, offsetX = -shift, ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
        }
        if (effect.eyeEnlarge > 0f) {
            val eyeScale = 1f - effect.eyeEnlarge.coerceIn(0f, 1f) * 0.13f
            listOf(FaceContour.LEFT_EYE, FaceContour.RIGHT_EYE).forEach { eyeContour ->
                val eyePoints = face.getContour(eyeContour).orEmpty()
                if (eyePoints.size >= 4) {
                    warpFaceFeature(
                        result, width, height, averagePointX(eyePoints), averagePointY(eyePoints),
                        bounds.width() * 0.105f, bounds.height() * 0.065f,
                        eyeScale, eyeScale,
                        ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                    )
                }
            }
        }
        // Independent width and height controls reshape the eye opening without
        // forcing both dimensions to scale together.
        if (effect.eyeWidth > 0f || effect.eyeHeight > 0f) {
            val scaleX = 1f - effect.eyeWidth.coerceIn(0f, 1f) * 0.10f
            val scaleY = 1f - effect.eyeHeight.coerceIn(0f, 1f) * 0.10f
            listOf(FaceContour.LEFT_EYE, FaceContour.RIGHT_EYE).forEach { eyeContour ->
                val eyePoints = face.getContour(eyeContour).orEmpty()
                if (eyePoints.size >= 4) {
                    warpFaceFeature(
                        result, width, height, averagePointX(eyePoints), averagePointY(eyePoints),
                        bounds.width() * 0.105f, bounds.height() * 0.065f,
                        scaleX, scaleY, ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                    )
                }
            }
        }
        // Side-specific eye scaling complements the symmetric control and
        // allows subtle correction when the eyes are naturally different in size.
        listOf(
            FaceContour.LEFT_EYE to effect.leftEyeEnlarge,
            FaceContour.RIGHT_EYE to effect.rightEyeEnlarge
        ).forEach { (eyeContour, amount) ->
            val strength = amount.coerceIn(0f, 1f)
            val eyePoints = face.getContour(eyeContour).orEmpty()
            if (strength > 0f && eyePoints.size >= 4) {
                val eyeScale = 1f - strength * 0.13f
                warpFaceFeature(
                    result, width, height, averagePointX(eyePoints), averagePointY(eyePoints),
                    bounds.width() * 0.105f, bounds.height() * 0.065f,
                    eyeScale, eyeScale, ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
        }
        if (effect.foreheadHeight > 0f) {
            val upperFacePoints = face.getContour(FaceContour.FACE).orEmpty()
                .filter { it.y <= bounds.top + bounds.height() * 0.43f }
            if (upperFacePoints.size >= 3) {
                warpFaceFeature(
                    result, width, height, averagePointX(upperFacePoints), averagePointY(upperFacePoints),
                    bounds.width() * 0.30f, bounds.height() * 0.17f,
                    1f, 1f - effect.foreheadHeight.coerceIn(0f, 1f) * 0.08f,
                    ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
        }
        if (effect.cheekVolume > 0f) {
            val cheekScale = 1f - effect.cheekVolume.coerceIn(0f, 1f) * 0.09f
            listOf(FaceContour.LEFT_CHEEK, FaceContour.RIGHT_CHEEK).forEach { cheekContour ->
                val cheekPoints = face.getContour(cheekContour).orEmpty()
                if (cheekPoints.size >= 3) {
                    warpFaceFeature(
                        result, width, height, averagePointX(cheekPoints), averagePointY(cheekPoints),
                        bounds.width() * 0.15f, bounds.height() * 0.10f,
                        cheekScale, cheekScale,
                        ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                    )
                }
            }
        }
        if (effect.noseTipLift > 0f) {
            val tipPoints = face.getContour(FaceContour.NOSE_BOTTOM).orEmpty()
            if (tipPoints.size >= 3) {
                warpFaceFeature(
                    result, width, height, averagePointX(tipPoints), averagePointY(tipPoints),
                    bounds.width() * 0.085f, bounds.height() * 0.065f,
                    1f, 1f,
                    offsetY = -bounds.height() * 0.025f * effect.noseTipLift.coerceIn(0f, 1f),
                    ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
        }
        if (effect.noseShortening > 0f) {
            val nosePoints = face.getContour(FaceContour.NOSE_BRIDGE).orEmpty() +
                face.getContour(FaceContour.NOSE_BOTTOM).orEmpty()
            if (nosePoints.size >= 4) {
                warpFaceFeature(
                    result, width, height, averagePointX(nosePoints), averagePointY(nosePoints),
                    bounds.width() * 0.13f, bounds.height() * 0.17f,
                    1f, 1f + effect.noseShortening.coerceIn(0f, 1f) * 0.12f,
                    ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
        }
        if (effect.noseSlimming > 0f) {
            val nosePoints = face.getContour(FaceContour.NOSE_BRIDGE).orEmpty() +
                face.getContour(FaceContour.NOSE_BOTTOM).orEmpty()
            if (nosePoints.size >= 2) {
                val centerX = averagePointX(nosePoints)
                val centerY = averagePointY(nosePoints)
                warpFaceFeature(
                    result, width, height, centerX, centerY,
                    bounds.width() * 0.15f, bounds.height() * 0.18f,
                    1f + effect.noseSlimming.coerceIn(0f, 1f) * 0.16f, 1.01f,
                    ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
        }
        if (effect.lipPlump > 0f) {
            val lipPoints = face.getContour(FaceContour.UPPER_LIP_TOP).orEmpty() +
                face.getContour(FaceContour.LOWER_LIP_BOTTOM).orEmpty()
            if (lipPoints.size >= 4) {
                val centerX = averagePointX(lipPoints)
                val centerY = averagePointY(lipPoints)
                val leftX = lipPoints.minOf { it.x }
                val rightX = lipPoints.maxOf { it.x }
                warpFaceFeature(
                    result, width, height, centerX, centerY,
                    (rightX - leftX) * 0.78f, bounds.height() * 0.095f,
                    1f - effect.lipPlump.coerceIn(0f, 1f) * 0.06f,
                    1f - effect.lipPlump.coerceIn(0f, 1f) * 0.18f,
                    ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
        }
        if (effect.lipWidth > 0f) {
            val lipPoints = face.getContour(FaceContour.UPPER_LIP_TOP).orEmpty() +
                face.getContour(FaceContour.LOWER_LIP_BOTTOM).orEmpty()
            if (lipPoints.size >= 6) {
                val minX = lipPoints.minOf { it.x }
                val maxX = lipPoints.maxOf { it.x }
                warpFaceFeature(
                    result, width, height, averagePointX(lipPoints), averagePointY(lipPoints),
                    (maxX - minX) * 0.62f, bounds.height() * 0.09f,
                    1f - effect.lipWidth.coerceIn(0f, 1f) * 0.10f, 1f,
                    ownershipBounds = ownershipBounds, ownerFaceIndex = index, checkCancelled = checkCancelled
                )
            }
        }
        if (effect.cheekLift > 0f) {
            applyCheekLift(result, width, height, face, FaceContour.LEFT_CHEEK, bounds, effect.cheekLift, ownershipBounds, index, checkCancelled)
            applyCheekLift(result, width, height, face, FaceContour.RIGHT_CHEEK, bounds, effect.cheekLift, ownershipBounds, index, checkCancelled)
        }
        if (effect.teethWhitening > 0f) {
            applyTeethWhitening(result, width, height, face, effect.teethWhitening, checkCancelled)
        }
        if (effect.lipSaturation > 0f) {
            applyLipSaturation(result, width, height, face, effect.lipSaturation, checkCancelled)
        }
        if (effect.lipGloss > 0f) {
            applyLipGloss(result, width, height, face, effect.lipGloss, checkCancelled)
        }
        if (effect.lipLiner > 0f) {
            applyLipLiner(result, width, height, face, effect.lipLiner, effect.lipLinerColor, checkCancelled)
        }
        if (effect.lashEnhancement > 0f) {
            applyLashEnhancement(result, width, height, face, effect.lashEnhancement, checkCancelled)
        }
        if (effect.eyebrowTint > 0f) {
            applyEyebrowTint(result, width, height, face, effect.eyebrowTint, effect.eyebrowColor, checkCancelled)
        }
        if (effect.eyeLiner > 0f) {
            applyEyeLiner(result, width, height, face, effect.eyeLiner, effect.eyeLinerColor, checkCancelled)
        }
        if (effect.eyeShadow > 0f) {
            applyEyeShadow(result, width, height, face, effect.eyeShadow, effect.eyeShadowColor, checkCancelled)
        }
    }

    if (safeSettings.any { it.smile > 0f }) {
        faceGeometries.forEachIndexed { index, face ->
            checkCancelled()
            val amount = (safeSettings.getOrNull(index)?.smile ?: 0f).coerceIn(0f, 1f)
            if (amount <= 0f) return@forEachIndexed
            val upper = face.getContour(FaceContour.UPPER_LIP_TOP).orEmpty()
            val lower = face.getContour(FaceContour.LOWER_LIP_BOTTOM).orEmpty()
            val mouthPoints = upper + lower
            if (mouthPoints.size < 4) return@forEachIndexed
            val leftLandmark = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_LEFT)
            val rightLandmark = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_RIGHT)
            val leftX = (leftLandmark?.x ?: mouthPoints.minOf { it.x }).coerceIn(1f, (width - 2).toFloat())
            val rightX = (rightLandmark?.x ?: mouthPoints.maxOf { it.x }).coerceIn(1f, (width - 2).toFloat())
            if (rightX - leftX < 4f) return@forEachIndexed
            val centerX = (leftX + rightX) / 2f
            val centerY = averagePointY(mouthPoints)
            val bounds = face.bounds
            val radiusX = ((rightX - leftX) * 0.78f).coerceAtLeast(6f)
            val radiusY = (bounds.height() * 0.105f).coerceAtLeast(5f)
            val lift = bounds.height() * 0.045f * amount
            val x0 = (centerX - radiusX).toInt().coerceIn(1, width - 2)
            val x1 = (centerX + radiusX).toInt().coerceIn(1, width - 2)
            val y0 = (centerY - radiusY).toInt().coerceIn(1, height - 2)
            val y1 = (centerY + radiusY).toInt().coerceIn(1, height - 2)
            val patchPadX = kotlin.math.ceil(radiusX * 0.15f).toInt() + 2
            val patchPadY = kotlin.math.ceil(lift * 2f).toInt() + 2
            val patchLeft = (x0 - patchPadX).coerceAtLeast(0)
            val patchTop = (y0 - patchPadY).coerceAtLeast(0)
            val patchRight = (x1 + patchPadX).coerceAtMost(width - 1)
            val patchBottom = (y1 + patchPadY).coerceAtMost(height - 1)
            val patchWidth = patchRight - patchLeft + 1
            val patchHeight = patchBottom - patchTop + 1
            val mouthPatch = IntArray(patchWidth * patchHeight)
            for (row in 0 until patchHeight) {
                if (row % 8 == 0) checkCancelled()
                System.arraycopy(result, (patchTop + row) * width + patchLeft, mouthPatch, row * patchWidth, patchWidth)
            }
            for (y in y0..y1) {
                if ((y - y0) % 8 == 0) checkCancelled()
                for (x in x0..x1) {
                val nx = (x - centerX) / radiusX
                val ny = (y - centerY) / radiusY
                val distance = nx * nx + ny * ny
                if (distance >= 1f) continue
                if (!faceOwnsPixel(ownershipBounds, index, x, y)) continue
                val weight = (1f - distance) * (1f - distance)
                val sourceX = centerX + (x - centerX) / (1f + 0.12f * amount * weight)
                val sourceY = y + nx * nx * lift * weight * 2f
                result[y * width + x] = sampleBilinearPixel(mouthPatch, patchWidth, patchHeight, sourceX - patchLeft, sourceY - patchTop)
                }
            }
        }
    }
    // Upload the fully composed pixel buffer once. Smile warping operates on
    // the same array, so creating the bitmap earlier caused a redundant full-frame upload.
    checkCancelled()
    val output = try {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        output.setPixels(result, 0, width, 0, 0, width, height)
        // Glasses are not rasterized until perspective-aware fitting is implemented.
        return output
    } catch (_: OutOfMemoryError) {
        if (!output.isRecycled) output.recycle()
        return source
    } catch (error: Throwable) {
        // Cancellation can happen during the final overlay pass. Do not retain
        // a full-resolution bitmap that will never be handed to the preview.
        if (!output.isRecycled) output.recycle()
        throw error
    }
}

private fun drawGlassesOverlay(
    output: Bitmap,
    faces: List<FaceGeometry>,
    settings: List<FaceEffectSettings>,
    checkCancelled: () -> Unit = {}
) {
    val canvas = android.graphics.Canvas(output)
    faces.forEachIndexed { index, face ->
        checkCancelled()
        val style = settings.getOrNull(index)?.glassesStyle ?: -1
        if (style !in 0..3) return@forEachIndexed
        val leftEye = face.getContour(FaceContour.LEFT_EYE).orEmpty()
        val rightEye = face.getContour(FaceContour.RIGHT_EYE).orEmpty()
        if (leftEye.size < 5 || rightEye.size < 5) return@forEachIndexed

        val bounds = face.bounds
        canvas.save()
        val faceOutline = face.getContour(FaceContour.FACE).orEmpty()
        if (faceOutline.size >= 8) {
            val clipPath = android.graphics.Path().apply {
                moveTo(faceOutline.first().x, faceOutline.first().y)
                faceOutline.drop(1).forEach { lineTo(it.x, it.y) }
                close()
            }
            canvas.clipPath(clipPath)
        } else {
            canvas.clipRect(bounds)
        }
        val scale = bounds.width().coerceAtLeast(1).toFloat()
        val strokeWidth = when (style) {
            0 -> scale * 0.026f
            1 -> scale * 0.030f
            2 -> scale * 0.010f
            else -> scale * 0.023f
        }.coerceAtLeast(1.5f)
        val frameColor = when (style) {
            2 -> android.graphics.Color.rgb(170, 135, 75)
            else -> android.graphics.Color.rgb(28, 31, 39)
        }
        val frame = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = frameColor
            this.style = android.graphics.Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        val lensFill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(118, 35, 48, 68)
            this.style = android.graphics.Paint.Style.FILL
        }

        fun eyeCenter(points: List<android.graphics.PointF>) =
            android.graphics.PointF(averagePointX(points), averagePointY(points))

        fun lensPath(points: List<android.graphics.PointF>): android.graphics.Path {
            val center = eyeCenter(points)
            val path = android.graphics.Path()
            points.forEachIndexed { pointIndex, point ->
                val x = center.x + (point.x - center.x) * 1.13f
                val y = center.y + (point.y - center.y) * 1.20f
                if (pointIndex == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            return path
        }

        val leftPath = lensPath(leftEye)
        val rightPath = lensPath(rightEye)
        val leftCenter = eyeCenter(leftEye)
        val rightCenter = eyeCenter(rightEye)
        val eyeAngle = Math.toDegrees(kotlin.math.atan2(
            (rightCenter.y - leftCenter.y).toDouble(),
            (rightCenter.x - leftCenter.x).toDouble()
        )).toFloat()

        fun drawLens(points: List<android.graphics.PointF>, center: android.graphics.PointF, path: android.graphics.Path) {
            if (style == 3) {
                val marginX = scale * 0.018f
                val marginY = scale * 0.012f
                val rect = android.graphics.RectF(
                    points.minOf { it.x } - marginX,
                    points.minOf { it.y } - marginY,
                    points.maxOf { it.x } + marginX,
                    points.maxOf { it.y } + marginY
                )
                canvas.save()
                canvas.rotate(eyeAngle, center.x, center.y)
                canvas.drawOval(rect, frame)
                canvas.restore()
            } else {
                if (style == 1) canvas.drawPath(path, lensFill)
                canvas.drawPath(path, frame)
            }
        }
        drawLens(leftEye, leftCenter, leftPath)
        drawLens(rightEye, rightCenter, rightPath)

        val dx = rightCenter.x - leftCenter.x
        val dy = rightCenter.y - leftCenter.y
        val bridge = android.graphics.Path().apply {
            moveTo(leftCenter.x + dx * 0.40f, leftCenter.y + dy * 0.40f)
            quadTo(
                (leftCenter.x + rightCenter.x) * 0.5f,
                (leftCenter.y + rightCenter.y) * 0.5f - scale * 0.025f,
                leftCenter.x + dx * 0.60f,
                leftCenter.y + dy * 0.60f
            )
        }
        canvas.drawPath(bridge, frame)

        val faceCenterX = (bounds.left + bounds.right) * 0.5f
        val templePaint = android.graphics.Paint(frame).apply { this.strokeWidth = strokeWidth * 0.78f }
        listOf(leftEye to leftCenter, rightEye to rightCenter).forEach { (eyePoints, center) ->
            val towardImageLeft = center.x < faceCenterX
            val outerPoint = if (towardImageLeft) eyePoints.minByOrNull { it.x } else eyePoints.maxByOrNull { it.x }
            outerPoint?.let {
                val templeX = if (towardImageLeft) bounds.left.toFloat() else bounds.right.toFloat()
                canvas.drawLine(it.x, it.y, templeX, it.y - scale * 0.025f, templePaint)
            }
        }
        canvas.restore()
    }
}

@Composable
private fun FaceSelector(
    bitmap: Bitmap?,
    faces: List<Face>,
    selectedIndex: Int,
    enabled: Boolean = true,
    onReset: (() -> Unit)? = null,
    onSelect: (Int) -> Unit
) {
    if (faces.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("КОГО РЕДАКТИРУЕМ", color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            if (onReset != null) {
                TextButton(onClick = onReset, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Text("Сбросить", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "all-faces") {
                FilterChip(
                    selected = selectedIndex == -1,
                    onClick = { onSelect(-1) },
                    enabled = enabled,
                    modifier = Modifier.semantics {
                        contentDescription = if (selectedIndex == -1) "Все лица, выбрано" else "Все лица"
                    },
                    label = { Text("Все лица") }
                )
            }
            // Only visible face chips create thumbnails. Portraits with many
            // detected faces no longer start one crop job per face at once.
            items(count = faces.size, key = { it }) { index ->
                val face = faces[index]
                val thumbnailState = produceState<Bitmap?>(initialValue = null, bitmap, face) {
                    var generatedThumbnail: Bitmap? = null
                    try {
                        bitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.let { source ->
                            withContext(Dispatchers.Default) {
                                if (!source.isRecycled) {
                                    val bounds = face.boundingBox
                                    val left = bounds.left.coerceIn(0, source.width - 1)
                                    val top = bounds.top.coerceIn(0, source.height - 1)
                                    val right = bounds.right.coerceIn(left + 1, source.width)
                                    val bottom = bounds.bottom.coerceIn(top + 1, source.height)
                                    val cropWidth = right - left
                                    val cropHeight = bottom - top
                                    val scale = minOf(96f / cropWidth, 96f / cropHeight, 1f)
                                    val targetWidth = (cropWidth * scale).toInt().coerceAtLeast(1)
                                    val targetHeight = (cropHeight * scale).toInt().coerceAtLeast(1)
                                    generatedThumbnail = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888).also { preview ->
                                        val sourceRect = android.graphics.Rect(left, top, right, bottom)
                                        val targetRect = android.graphics.Rect(0, 0, targetWidth, targetHeight)
                                        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                                        AndroidCanvas(preview).drawBitmap(source, sourceRect, targetRect, paint)
                                    }
                                }
                            }
                        }
                        value = generatedThumbnail
                        generatedThumbnail = null
                    } catch (_: OutOfMemoryError) {
                        // Face chips are optional UI decoration. Skip the
                        // thumbnail instead of failing the editor coroutine.
                        value = null
                    } finally {
                        generatedThumbnail?.takeIf { it !== bitmap && !it.isRecycled }?.recycle()
                    }
                }
                // The thumbnail is exposed to Compose's BitmapPainter. Let GC
                // reclaim it after the painter and its ImageBitmap are unreachable.
                val thumbnail = thumbnailState.value
                FilterChip(
                    selected = selectedIndex == index,
                    onClick = { onSelect(index) },
                    enabled = enabled,
                    modifier = Modifier.semantics {
                        contentDescription = if (selectedIndex == index) "Лицо ${index + 1}, выбрано" else "Лицо ${index + 1}"
                    },
                    label = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (thumbnail != null) Image(
                                bitmap = thumbnail.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.size(30.dp),
                                contentScale = ContentScale.Crop
                            )
                            Text("Лицо ${index + 1}")
                        }
                    }
                )
            }
        }
    }
}

private fun applyAdjustments(
    source: Bitmap,
    brightness: Float,
    saturation: Float,
    warmth: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    // Avoid a full-resolution identity copy on every preview render when the
    // user has not changed the light/color controls.
    checkCancelled()
    if (brightness == 0f && saturation == 1f && warmth == 0f) return source
    val output = try {
        Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    val b = brightness * 255f
    val r = 1f + warmth
    val blue = 1f - warmth
    val matrix = ColorMatrix().apply {
        setSaturation(saturation)
        postConcat(ColorMatrix(floatArrayOf(
            r, 0f, 0f, 0f, b,
            0f, 1f, 0f, 0f, b,
            0f, 0f, blue, 0f, b,
            0f, 0f, 0f, 1f, 0f
        )))
    }
    try {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix) }
        AndroidCanvas(output).drawBitmap(source, 0f, 0f, paint)
        checkCancelled()
        return output
    } catch (_: OutOfMemoryError) {
        if (!output.isRecycled) output.recycle()
        return source
    } catch (error: Throwable) {
        // Cancellation is expected during rapid slider movement. Release the
        // abandoned render instead of leaking a full-resolution bitmap.
        if (!output.isRecycled) output.recycle()
        throw error
    }
}

private fun applyPreset(
    source: Bitmap,
    preset: Preset,
    checkCancelled: () -> Unit = {}
): Bitmap {
    checkCancelled()
    val matrix = preset.matrix ?: return source
    val output = try {
        Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(matrix))
        }
        AndroidCanvas(output).drawBitmap(source, 0f, 0f, paint)
        checkCancelled()
        return output
    } catch (_: OutOfMemoryError) {
        if (!output.isRecycled) output.recycle()
        return source
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}

/**
 * Render the editor preview at a bounded resolution. Face landmarks and contours
 * are transformed into the same preview coordinate space; export retains the
 * original ML Kit geometry and full-resolution renderer.
 */
private fun renderPreviewBitmap(
    source: Bitmap,
    preset: Preset,
    brightness: Float,
    saturation: Float,
    warmth: Float,
    photoFinish: PhotoFinishingSettings,
    faces: List<Face>,
    faceSettings: List<FaceEffectSettings>,
    portraitMask: PortraitMask?,
    backgroundBlur: Float,
    hairMask: HairMask?,
    hairColor: Int?,
    hairSmoothness: Float,
    hairShine: Float,
    detail: Float,
    checkCancelled: () -> Unit = {}
): Bitmap {
    val previewDimensions = calculatePreviewDimensions(source.width, source.height)
    if (previewDimensions.width == source.width && previewDimensions.height == source.height) {
        return renderExportBitmap(
            source, preset, brightness, saturation, warmth, photoFinish, faces, faceSettings,
            portraitMask, backgroundBlur, hairMask, hairColor, hairSmoothness, hairShine,
            detail, checkCancelled
        )
    }

    checkCancelled()
    val scale = previewDimensions.width.toFloat() / source.width.toFloat()
    val previewSource = try {
        Bitmap.createScaledBitmap(
            source,
            previewDimensions.width,
            previewDimensions.height,
            true
        )
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val result = renderExportBitmap(
            previewSource, preset, brightness, saturation, warmth, photoFinish, emptyList(), faceSettings,
            portraitMask, backgroundBlur, hairMask, hairColor, hairSmoothness, hairShine,
            detail, checkCancelled,
            faceGeometryOverride = faces.map { face ->
                checkCancelled()
                FaceGeometry.from(face, scale)
            }
        )
        if (result !== previewSource && !previewSource.isRecycled) previewSource.recycle()
        return result
    } catch (_: OutOfMemoryError) {
        if (!previewSource.isRecycled) previewSource.recycle()
        return source
    } catch (error: Throwable) {
        if (!previewSource.isRecycled) previewSource.recycle()
        throw error
    }
}

/** Render export stages while retaining only the current working bitmap. */
private fun renderExportBitmap(
    source: Bitmap,
    preset: Preset,
    brightness: Float,
    saturation: Float,
    warmth: Float,
    photoFinish: PhotoFinishingSettings,
    faces: List<Face>,
    faceSettings: List<FaceEffectSettings>,
    portraitMask: PortraitMask?,
    backgroundBlur: Float,
    hairMask: HairMask?,
    hairColor: Int?,
    hairSmoothness: Float,
    hairShine: Float,
    detail: Float,
    checkCancelled: () -> Unit = {},
    faceGeometryOverride: List<FaceGeometry>? = null
): Bitmap {
    var current = source
    fun advance(next: Bitmap) {
        if (next !== current) {
            if (current !== source && !current.isRecycled) current.recycle()
            current = next
        }
    }
    try {
        checkCancelled()
        advance(applyPreset(current, preset, checkCancelled))
        checkCancelled()
        advance(applyPhotoAutoWhiteBalance(current, photoFinish.autoWhiteBalance, checkCancelled))
        checkCancelled()
        advance(applyAdjustments(current, brightness, saturation, warmth, checkCancelled))
        checkCancelled()
        advance(applyPhotoNoiseReduction(current, photoFinish.noiseReduction, checkCancelled))
        checkCancelled()
        advance(applyChromaNoiseReduction(current, photoFinish.chromaNoiseReduction, checkCancelled))
        checkCancelled()
        advance(applyPhotoTone(current, photoFinish.contrast, photoFinish.highlights, photoFinish.shadows, photoFinish.whites, photoFinish.blacks, checkCancelled))
        checkCancelled()
        advance(applyPortraitToneCurve(current, photoFinish.shadowLift, photoFinish.midtoneContrast, photoFinish.highlightRollOff, checkCancelled))
        checkCancelled()
        advance(applyPhotoAutoLevels(current, photoFinish.autoLevels, checkCancelled))
        checkCancelled()
        advance(applyPhotoColor(current, photoFinish.vibrance, photoFinish.tint, photoFinish.fade, checkCancelled))
        checkCancelled()
        advance(applySelectiveColor(current, photoFinish.warmColorSaturation, photoFinish.greenSaturation, photoFinish.blueSaturation, checkCancelled,
            redAmount = photoFinish.redSaturation, cyanAmount = photoFinish.cyanSaturation, purpleAmount = photoFinish.purpleSaturation))
        checkCancelled()
        advance(applySelectiveHueShift(current, photoFinish.warmHueShift, photoFinish.greenHueShift, photoFinish.blueHueShift, checkCancelled,
            redDegrees = photoFinish.redHueShift, cyanDegrees = photoFinish.cyanHueShift, purpleDegrees = photoFinish.purpleHueShift))
        checkCancelled()
        advance(applyPhotoColorBalance(current, photoFinish.cyanRedBalance, photoFinish.magentaGreenBalance, photoFinish.yellowBlueBalance, checkCancelled))
        checkCancelled()
        advance(applyPhotoSplitTone(current, photoFinish.splitTone, checkCancelled))
        checkCancelled()
        advance(applyTonalColorGrading(
            current, photoFinish.shadowWarmth, photoFinish.shadowTint,
            photoFinish.highlightWarmth, photoFinish.highlightTint, checkCancelled
        ))
        checkCancelled()
        advance(applySelectiveLuminance(
            current, photoFinish.warmLuminance, photoFinish.greenLuminance,
            photoFinish.blueLuminance, checkCancelled
        ))
        checkCancelled()
        advance(applyPhotoClarity(current, photoFinish.clarity, photoFinish.sharpness, photoFinish.dehaze, checkCancelled))
        checkCancelled()
        advance(applyPhotoSoftGlow(current, photoFinish.softGlow, checkCancelled))
        checkCancelled()
        advance(applyPhotoGradients(current, photoFinish.radialLight, photoFinish.linearLight, photoFinish.centerColor, checkCancelled))
        checkCancelled()
        advance(applyPhotoFinish(
            current, photoFinish.vignette, photoFinish.grain, checkCancelled,
            photoFinish.vignetteCenterX, photoFinish.vignetteCenterY,
            photoFinish.vignetteRoundness, photoFinish.vignetteFeather,
            photoFinish.grainSize, photoFinish.grainChroma
        ))
        checkCancelled()
        advance(applyFaceEffects(current, faces, faceSettings, checkCancelled, faceGeometryOverride))
        checkCancelled()
        if (portraitMask != null) {
            if (backgroundBlur > 0f) {
                advance(applyPortraitBlur(current, portraitMask, backgroundBlur, checkCancelled))
            }
            advance(applyPortraitBackgroundFinish(
                current, portraitMask.confidence, portraitMask.width, portraitMask.height,
                photoFinish.backgroundExposure, photoFinish.backgroundSaturation,
                photoFinish.backgroundWarmth, checkCancelled,
                photoFinish.backgroundHueShift, photoFinish.backgroundContrast
            ))
        }
        checkCancelled()
        if (hairMask != null) {
            if (hairColor != null) advance(applyHairColor(current, hairMask, hairColor, checkCancelled))
            advance(applyHairFinish(current, hairMask.categories, hairMask.width, hairMask.height, hairSmoothness, hairShine, checkCancelled))
        }
        checkCancelled()
        advance(applyDetailEnhancement(current, detail, checkCancelled))
        checkCancelled()
        advance(applyPhotoTransform(current, photoFinish.rotationDegrees, photoFinish.straightenDegrees, photoFinish.flipHorizontal, photoFinish.flipVertical, photoFinish.cropAspectRatio, photoFinish.cropZoom, photoFinish.cropOffsetX, photoFinish.cropOffsetY, checkCancelled))
        checkCancelled()
        advance(applyPhotoFrame(current, photoFinish.frameBorder, photoFinish.framePadding, photoFinish.frameCorner, photoFinish.frameShadow, photoFinish.frameColor, photoFinish.frameBackgroundColor, checkCancelled))
        checkCancelled()
        return current
    } catch (error: Throwable) {
        if (current !== source && !current.isRecycled) current.recycle()
        throw error
    }
}

private fun saveBitmap(context: android.content.Context, bitmap: Bitmap, format: ExportFormat = ExportFormat.JPEG, quality: Int = 95, maxDimension: Int = 0): android.net.Uri? {
    var outputUri: android.net.Uri? = null
    val modernMediaStore = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
    val nowMillis = System.currentTimeMillis()
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "AIFaceStudio_$nowMillis.${format.extension}")
            put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
            put(MediaStore.Images.Media.DATE_ADDED, nowMillis / 1000L)
            put(MediaStore.Images.Media.DATE_MODIFIED, nowMillis / 1000L)
            put(MediaStore.Images.Media.DATE_TAKEN, nowMillis)
            // Relative paths and pending publication are supported on Android 10+.
            if (modernMediaStore) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AI Face Studio")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        outputUri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return null
        val targetSize = calculatePhotoExportSize(bitmap.width, bitmap.height, maxDimension)
        val outputBitmap = if (targetSize.first != bitmap.width || targetSize.second != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, targetSize.first, targetSize.second, true)
        } else bitmap
        val written = try {
            context.contentResolver.openOutputStream(outputUri, "w")?.use { stream ->
                val compressed = outputBitmap.compress(format.compressFormat, quality.coerceIn(1, 100), stream)
                stream.flush()
                compressed
            } ?: false
        } finally {
            if (outputBitmap !== bitmap && !outputBitmap.isRecycled) outputBitmap.recycle()
        }
        if (!written) {
            context.contentResolver.delete(outputUri, null, null)
            return null
        }
        if (modernMediaStore) {
            val publish = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            if (context.contentResolver.update(outputUri, publish, null, null) <= 0) {
                context.contentResolver.delete(outputUri, null, null)
                return null
            }
        }
        outputUri
    } catch (_: OutOfMemoryError) {
        outputUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        null
    } catch (_: Exception) {
        outputUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        null
    }
}

private const val MAX_EDIT_PIXELS = 4_000_000L
private const val MAX_EDIT_DIMENSION = 3072

/** Decode large gallery images with bounded resolution and cancellation-aware bitmap ownership. */
private fun decodePhotoForEditing(
    context: android.content.Context,
    uri: android.net.Uri,
    checkCancelled: () -> Unit = {}
): Bitmap? {
    checkCancelled()
    val resolver = context.contentResolver

    // Android's ImageDecoder handles modern gallery formats (including HEIC/AVIF
    // where supported by the device) and applies embedded orientation metadata.
    // Keep the bounded sample size so large camera photos do not exhaust memory.
    if (android.os.Build.VERSION.SDK_INT >= 28) {
        var modernDecoded: Bitmap? = null
        try {
            val source = android.graphics.ImageDecoder.createSource(resolver, uri)
            modernDecoded = android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                var sample = 1
                while (
                    (info.size.width.toLong() / sample) * (info.size.height.toLong() / sample) > MAX_EDIT_PIXELS ||
                    maxOf(info.size.width, info.size.height) / sample > MAX_EDIT_DIMENSION
                ) {
                    checkCancelled()
                    sample *= 2
                }
                decoder.setTargetSampleSize(sample)
            }
            checkCancelled()
            if (modernDecoded.width > 0 && modernDecoded.height > 0) {
                return modernDecoded
            }
            modernDecoded.recycle()
            modernDecoded = null
        } catch (cancelled: CancellationException) {
            modernDecoded?.takeIf { !it.isRecycled }?.recycle()
            throw cancelled
        } catch (_: Exception) {
            modernDecoded?.takeIf { !it.isRecycled }?.recycle()
            // Fall through to BitmapFactory for providers/formats ImageDecoder cannot read.
        } catch (_: OutOfMemoryError) {
            modernDecoded?.takeIf { !it.isRecycled }?.recycle()
            return null
        }
    }

    val orientation = runCatching {
        resolver.openInputStream(uri)?.use { stream ->
            android.media.ExifInterface(stream).getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL
            )
        } ?: android.media.ExifInterface.ORIENTATION_NORMAL
    }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)
    checkCancelled()

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    try {
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
    } catch (_: OutOfMemoryError) {
        return null
    }
    checkCancelled()
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (
        (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > MAX_EDIT_PIXELS ||
        maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_EDIT_DIMENSION
    ) {
        checkCancelled()
        sample *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = try {
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
    } catch (_: OutOfMemoryError) {
        return null
    }
    var transformed: Bitmap? = null
    var keepResult = false
    try {
        checkCancelled()
        val transform = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1f, -1f)
            android.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
                transform.setRotate(90f)
                transform.postScale(-1f, 1f)
            }
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90f)
            android.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
                transform.setRotate(-90f)
                transform.postScale(-1f, 1f)
            }
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(-90f)
            else -> {
                keepResult = true
                return decoded
            }
        }
        transformed = try {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, transform, true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
        checkCancelled()
        val result = transformed ?: decoded
        if (result !== decoded && !decoded.isRecycled) decoded.recycle()
        keepResult = true
        return result
    } finally {
        if (!keepResult) {
            transformed?.takeIf { it !== decoded && !it.isRecycled }?.recycle()
            if (!decoded.isRecycled) decoded.recycle()
        }
    }
}


private fun drawFaceMap(
    source: Bitmap,
    faces: List<Face>,
    checkCancelled: () -> Unit = {}
): Bitmap {
    checkCancelled()
    val scale = minOf(1f, 960f / maxOf(source.width, source.height).toFloat())
    val targetWidth = (source.width * scale).toInt().coerceAtLeast(1)
    val targetHeight = (source.height * scale).toInt().coerceAtLeast(1)
    val output = try {
        Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return source
    }
    try {
        val canvas = AndroidCanvas(output)
        val basePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(
            source,
            null,
            android.graphics.Rect(0, 0, targetWidth, targetHeight),
            basePaint
        )
        // Face coordinates remain in source-image space; scale the canvas once.
        canvas.scale(scale, scale)
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(90, 230, 190)
            style = Paint.Style.STROKE
            strokeWidth = (source.width.coerceAtMost(source.height) * 0.006f).coerceAtLeast(3f)
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(255, 210, 80)
            style = Paint.Style.FILL
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(80, 210, 255)
            style = Paint.Style.STROKE
            strokeWidth = (source.width.coerceAtMost(source.height) * 0.0035f).coerceAtLeast(2f)
        }
        val radius = (source.width.coerceAtMost(source.height) * 0.009f).coerceAtLeast(5f)

        faces.forEach { face ->
            checkCancelled()
            val bounds = face.boundingBox
            canvas.drawRect(bounds, boxPaint)

            val leftEye = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE)?.position
            val rightEye = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE)?.position
            val nose = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.NOSE_BASE)?.position
            val mouthLeft = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_LEFT)?.position
            val mouthRight = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_RIGHT)?.position
            val mouthBottom = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_BOTTOM)?.position

            if (leftEye != null && rightEye != null) canvas.drawLine(leftEye.x, leftEye.y, rightEye.x, rightEye.y, linePaint)
            if (leftEye != null && nose != null) canvas.drawLine(leftEye.x, leftEye.y, nose.x, nose.y, linePaint)
            if (rightEye != null && nose != null) canvas.drawLine(rightEye.x, rightEye.y, nose.x, nose.y, linePaint)
            if (nose != null && mouthLeft != null) canvas.drawLine(nose.x, nose.y, mouthLeft.x, mouthLeft.y, linePaint)
            if (nose != null && mouthRight != null) canvas.drawLine(nose.x, nose.y, mouthRight.x, mouthRight.y, linePaint)
            if (mouthLeft != null && mouthRight != null) canvas.drawLine(mouthLeft.x, mouthLeft.y, mouthRight.x, mouthRight.y, linePaint)
            if (mouthBottom != null && mouthLeft != null) canvas.drawLine(mouthBottom.x, mouthBottom.y, mouthLeft.x, mouthLeft.y, linePaint)
            if (mouthBottom != null && mouthRight != null) canvas.drawLine(mouthBottom.x, mouthBottom.y, mouthRight.x, mouthRight.y, linePaint)

            face.allLandmarks.forEach { landmark ->
                checkCancelled()
                canvas.drawCircle(landmark.position.x, landmark.position.y, radius, dotPaint)
            }
        }
        checkCancelled()
        return output
    } catch (error: Throwable) {
        if (!output.isRecycled) output.recycle()
        throw error
    }
}


@Composable
private fun FaceDetectionPanel(
    bitmap: Bitmap,
    faces: List<Face>,
    scanning: Boolean,
    error: String?
) {
    // Reuse the editor's detected faces instead of running a second ML Kit
    // inference pass whenever the diagnostic panel is opened.

    // The face map is a disposable preview, not an export. Render it off the
    // UI thread and cap its long edge so a 16 MP photo never creates another
    // full-resolution working copy just to show a 220 dp diagnostic panel.
    val mappedBitmapState = produceState<Bitmap?>(initialValue = null, bitmap, faces) {
        var generated: Bitmap? = null
        try {
            if (faces.isNotEmpty() && !bitmap.isRecycled) {
                withContext(Dispatchers.Default) {
                    val renderContext = currentCoroutineContext()
                    generated = drawFaceMap(bitmap, faces) { renderContext.ensureActive() }
                }
            }
            value = generated
            generated = null
        } finally {
            generated?.takeIf { it !== bitmap && !it.isRecycled }?.recycle()
        }
    }
    // This bitmap is rendered by Compose. Do not recycle it from DisposableEffect:
    // the previous frame's painter can still be drawing during disposal.
    val mappedBitmap = mappedBitmapState.value

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A22))
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("КАРТА ЛИЦА", style = MaterialTheme.typography.labelMedium, color = Color.LightGray)
            Spacer(Modifier.height(6.dp))
            if (mappedBitmap != null) {
                Image(
                    bitmap = mappedBitmap.asImageBitmap(),
                    contentDescription = "Карта ориентиров лица",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                    contentScale = ContentScale.Fit
                )
                Spacer(Modifier.height(8.dp))
            }
            when {
                scanning -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Анализируем фотографию…")
                }
                error != null -> Text("Ошибка анализа: $error", color = MaterialTheme.colorScheme.error)
                faces.isEmpty() -> Text("Лицо не найдено. Попробуй фото анфас при хорошем освещении.")
                else -> {
                    Text("Найдено лиц: ${faces.size}", color = Color(0xFF9AD9D0), fontWeight = FontWeight.Bold)
                    faces.forEachIndexed { index, face ->
                        Spacer(Modifier.height(6.dp))
                        Text("Лицо ${index + 1}: глаза/нос/рот и другие ориентиры: ${face.allLandmarks.size}")
                        Text(
                            "Границы: ${face.boundingBox.width()} × ${face.boundingBox.height()} px",
                            color = Color.LightGray,
                            style = MaterialTheme.typography.bodySmall
                        )
                        val smile = face.smilingProbability
                        if (smile != null) {
                            Text("Вероятность улыбки: ${(smile * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}


private fun applyDetailEnhancement(source: Bitmap, amount: Float, checkCancelled: () -> Unit = {}): Bitmap {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0.001f || source.width < 3 || source.height < 3) return source
    val width = source.width
    val height = source.height
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    var keepOutput = false
    try {
    val above = IntArray(width)
    val current = IntArray(width)
    val below = IntArray(width)
    val outputRow = IntArray(width)
    val mix = strength * 0.72f
    for (y in 1 until height - 1) {
        if (y % 4 == 0) checkCancelled()
        source.getPixels(above, 0, width, 0, y - 1, width, 1)
        source.getPixels(current, 0, width, 0, y, width, 1)
        source.getPixels(below, 0, width, 0, y + 1, width, 1)
        current.copyInto(outputRow)
        for (x in 1 until width - 1) {
            if (x % 256 == 0) checkCancelled()
            val center = current[x]
            val cR = android.graphics.Color.red(center)
            val cG = android.graphics.Color.green(center)
            val cB = android.graphics.Color.blue(center)
            val leftX = x - 1
            val rightX = x + 1
            val p00 = above[leftX]
            val p01 = above[x]
            val p02 = above[rightX]
            val p10 = current[leftX]
            val p11 = current[x]
            val p12 = current[rightX]
            val p20 = below[leftX]
            val p21 = below[x]
            val p22 = below[rightX]
            val sumR = android.graphics.Color.red(p00) + android.graphics.Color.red(p01) + android.graphics.Color.red(p02) +
                android.graphics.Color.red(p10) + android.graphics.Color.red(p11) + android.graphics.Color.red(p12) +
                android.graphics.Color.red(p20) + android.graphics.Color.red(p21) + android.graphics.Color.red(p22)
            val sumG = android.graphics.Color.green(p00) + android.graphics.Color.green(p01) + android.graphics.Color.green(p02) +
                android.graphics.Color.green(p10) + android.graphics.Color.green(p11) + android.graphics.Color.green(p12) +
                android.graphics.Color.green(p20) + android.graphics.Color.green(p21) + android.graphics.Color.green(p22)
            val sumB = android.graphics.Color.blue(p00) + android.graphics.Color.blue(p01) + android.graphics.Color.blue(p02) +
                android.graphics.Color.blue(p10) + android.graphics.Color.blue(p11) + android.graphics.Color.blue(p12) +
                android.graphics.Color.blue(p20) + android.graphics.Color.blue(p21) + android.graphics.Color.blue(p22)
            val blurR = sumR / 9f
            val blurG = sumG / 9f
            val blurB = sumB / 9f
            outputRow[x] = android.graphics.Color.rgb(
                (cR + (cR - blurR) * mix).toInt().coerceIn(0, 255),
                (cG + (cG - blurG) * mix).toInt().coerceIn(0, 255),
                (cB + (cB - blurB) * mix).toInt().coerceIn(0, 255)
            )
        }
        output.setPixels(outputRow, 0, width, 0, y, width, 1)
    }
        keepOutput = true
        return output
    } catch (_: OutOfMemoryError) {
        return source
    } finally {
        if (!keepOutput && !output.isRecycled) output.recycle()
    }
}

private fun applyHairColor(source: Bitmap, mask: HairMask, tint: Int, checkCancelled: () -> Unit = {}): Bitmap {
    // Segmentation output is model data. Reject an incomplete grid before
    // any pixel loop indexes it, rather than crashing the editor on a malformed mask.
    if (mask.width <= 0 || mask.height <= 0 || mask.categories.isEmpty() ||
        mask.categories.size.toLong() < mask.width.toLong() * mask.height.toLong()) return source
    val width = source.width
    val height = source.height
    if (width < 3 || height < 3) return source
    val output = try {
        source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
    } catch (_: OutOfMemoryError) {
        return source
    }
    var keepOutput = false
    try {
    val tintR = android.graphics.Color.red(tint).toFloat()
    val tintG = android.graphics.Color.green(tint).toFloat()
    val tintB = android.graphics.Color.blue(tint).toFloat()
    val tintLuma = (0.299f * tintR + 0.587f * tintG + 0.114f * tintB).coerceAtLeast(1f)
    val row = IntArray(width)
    // Map source coordinates to the segmentation grid once, not nine times per pixel.
    val maskX = IntArray(width) { x -> (x.toLong() * mask.width / width).toInt().coerceIn(0, mask.width - 1) }
    val maskY = IntArray(height) { y -> (y.toLong() * mask.height / height).toInt().coerceIn(0, mask.height - 1) }
    for (y in 1 until height - 1) {
        if (y % 4 == 0) checkCancelled()
        source.getPixels(row, 0, width, 0, y, width, 1)
        val maskRowAbove = (maskY[y - 1]) * mask.width
        val maskRow = maskY[y] * mask.width
        val maskRowBelow = (maskY[y + 1]) * mask.width
        for (x in 1 until width - 1) {
            if (x % 256 == 0) checkCancelled()
            var hairVotes = 0
            val mx = maskX[x]
            // The center pixel must itself belong to hair. Neighbour votes
            // only feather the tint inside the silhouette; they must never
            // allow nearby skin/background pixels to be coloured.
            if ((mask.categories[maskRow + mx].toInt() and 0xFF) != 1) continue
            if ((mask.categories[maskRowAbove + maskX[x - 1]].toInt() and 0xFF) == 1) hairVotes++
            if ((mask.categories[maskRowAbove + mx].toInt() and 0xFF) == 1) hairVotes++
            if ((mask.categories[maskRowAbove + maskX[x + 1]].toInt() and 0xFF) == 1) hairVotes++
            if ((mask.categories[maskRow + maskX[x - 1]].toInt() and 0xFF) == 1) hairVotes++
            if ((mask.categories[maskRow + mx].toInt() and 0xFF) == 1) hairVotes++
            if ((mask.categories[maskRow + maskX[x + 1]].toInt() and 0xFF) == 1) hairVotes++
            if ((mask.categories[maskRowBelow + maskX[x - 1]].toInt() and 0xFF) == 1) hairVotes++
            if ((mask.categories[maskRowBelow + mx].toInt() and 0xFF) == 1) hairVotes++
            if ((mask.categories[maskRowBelow + maskX[x + 1]].toInt() and 0xFF) == 1) hairVotes++
            val original = row[x]
            val red = android.graphics.Color.red(original).toFloat()
            val green = android.graphics.Color.green(original).toFloat()
            val blue = android.graphics.Color.blue(original).toFloat()
            val luma = 0.299f * red + 0.587f * green + 0.114f * blue
            val scale = (luma / tintLuma).coerceIn(0.35f, 1.8f)
            // Smooth the 3x3 neighbourhood vote instead of using a hard
            // four-vote cutoff. This feathers colour within the hair edge
            // while the strict center-pixel gate above protects skin.
            val edgeProgress = ((hairVotes / 9f - (1f / 9f)) / (7f / 9f)).coerceIn(0f, 1f)
            val smoothCoverage = edgeProgress * edgeProgress * (3f - 2f * edgeProgress)
            val alpha = smoothCoverage * 0.72f
            if (alpha <= 0.001f) continue
            row[x] = android.graphics.Color.rgb(
                (red * (1f - alpha) + (tintR * scale).coerceIn(0f, 255f) * alpha).toInt().coerceIn(0, 255),
                (green * (1f - alpha) + (tintG * scale).coerceIn(0f, 255f) * alpha).toInt().coerceIn(0, 255),
                (blue * (1f - alpha) + (tintB * scale).coerceIn(0f, 255f) * alpha).toInt().coerceIn(0, 255)
            )
        }
        output.setPixels(row, 0, width, 0, y, width, 1)
    }
        keepOutput = true
        return output
    } catch (_: OutOfMemoryError) {
        return source
    } finally {
        if (!keepOutput && !output.isRecycled) output.recycle()
    }
}

private fun applyPortraitBlur(source: Bitmap, mask: PortraitMask, amount: Float, checkCancelled: () -> Unit = {}): Bitmap {
    val strength = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    if (strength <= 0f || mask.width <= 0 || mask.height <= 0 ||
        mask.confidence.size.toLong() < mask.width.toLong() * mask.height.toLong()) return source
    val width = source.width
    val height = source.height
    if (width <= 0 || height <= 0) return source
    val sourceArea = width.toLong() * height.toLong()
    if (sourceArea <= 0L || sourceArea > Int.MAX_VALUE.toLong()) return source
    // The blur blend is exactly zero when all valid foreground confidences
    // are at least 0.70. Avoid allocating reduced/full-frame bitmaps for
    // portraits whose segmentation contains no editable background.
    val maskArea = mask.width.toLong() * mask.height.toLong()
    var hasEditableBackground = false
    for (index in 0 until maskArea.toInt()) {
        val confidence = mask.confidence[index]
        if (confidence.isFinite() && confidence < 0.70f) {
            hasEditableBackground = true
            break
        }
    }
    if (!hasEditableBackground) return source
    // Scale blur radius with the requested strength instead of changing only
    // opacity. Weak settings retain more background detail; strong settings
    // produce a visibly deeper portrait separation.
    val blurDownsample = (5f + strength * 13f).toInt().coerceIn(5, 18)
    val smallWidth = (width / blurDownsample).coerceAtLeast(1)
    val smallHeight = (height / blurDownsample).coerceAtLeast(1)
    val smallArea = smallWidth.toLong() * smallHeight.toLong()
    if (smallArea <= 0L || smallArea > Int.MAX_VALUE.toLong()) return source
    val tiny = try {
        Bitmap.createScaledBitmap(source, smallWidth, smallHeight, true)
    } catch (_: OutOfMemoryError) {
        return source
    }
    var outputBitmap: Bitmap? = null
    var keepOutput = false
    try {
        val scaledPixels = IntArray(smallArea.toInt())
        tiny.getPixels(scaledPixels, 0, smallWidth, 0, 0, smallWidth, smallHeight)

        // Downsampling alone creates a soft but visibly pixelated background.
        // Apply a separable 5-tap Gaussian approximation on the small image,
        // keeping the extra memory bounded to the reduced-resolution buffers.
        val horizontalPixels = IntArray(scaledPixels.size)
        val tinyPixels = IntArray(scaledPixels.size)
        val kernel = intArrayOf(1, 4, 6, 4, 1)
        for (y in 0 until smallHeight) {
            if (y % 8 == 0) checkCancelled()
            val rowOffset = y * smallWidth
            for (x in 0 until smallWidth) {
                if (x % 256 == 0) checkCancelled()
                var red = 0
                var green = 0
                var blue = 0
                for (k in -2..2) {
                    val pixel = scaledPixels[rowOffset + (x + k).coerceIn(0, smallWidth - 1)]
                    val weight = kernel[k + 2]
                    red += android.graphics.Color.red(pixel) * weight
                    green += android.graphics.Color.green(pixel) * weight
                    blue += android.graphics.Color.blue(pixel) * weight
                }
                horizontalPixels[rowOffset + x] = android.graphics.Color.rgb(red / 16, green / 16, blue / 16)
            }
        }
        for (y in 0 until smallHeight) {
            if (y % 8 == 0) checkCancelled()
            for (x in 0 until smallWidth) {
                if (x % 256 == 0) checkCancelled()
                var red = 0
                var green = 0
                var blue = 0
                for (k in -2..2) {
                    val sampleY = (y + k).coerceIn(0, smallHeight - 1)
                    val pixel = horizontalPixels[sampleY * smallWidth + x]
                    val weight = kernel[k + 2]
                    red += android.graphics.Color.red(pixel) * weight
                    green += android.graphics.Color.green(pixel) * weight
                    blue += android.graphics.Color.blue(pixel) * weight
                }
                tinyPixels[y * smallWidth + x] = android.graphics.Color.rgb(red / 16, green / 16, blue / 16)
            }
        }
        val output = try {
            source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
        } catch (_: OutOfMemoryError) {
            return source
        }
        outputBitmap = output
        val originalRow = IntArray(width)
        val outputRow = IntArray(width)
        // Coordinates are constant along each axis, so calculate them once for the whole image.
        // Use pixel-centre coordinates for a bilinear portrait-mask sample.
        // Nearest-neighbour mask expansion creates stair-step blur halos around
        // hair and shoulders, especially when a low-resolution mask is enlarged.
        // Precompute integer taps and interpolation fractions for both masks
        // and the reduced blur image. The full-resolution loop then performs
        // only array reads instead of repeated floor/clamp calculations.
        val maskX0 = IntArray(width)
        val maskX1 = IntArray(width)
        val maskFx = FloatArray(width)
        val sampleX0 = IntArray(width)
        val sampleX1 = IntArray(width)
        val sampleFx = FloatArray(width)
        for (x in 0 until width) {
            val maskPosition = ((x + 0.5f) * mask.width / width - 0.5f).coerceIn(0f, (mask.width - 1).toFloat())
            val maskLower = maskPosition.toInt()
            maskX0[x] = maskLower
            maskX1[x] = (maskLower + 1).coerceAtMost(mask.width - 1)
            maskFx[x] = maskPosition - maskLower
            val samplePosition = ((x + 0.5f) * smallWidth / width - 0.5f).coerceIn(0f, (smallWidth - 1).toFloat())
            val sampleLower = samplePosition.toInt()
            sampleX0[x] = sampleLower
            sampleX1[x] = (sampleLower + 1).coerceAtMost(smallWidth - 1)
            sampleFx[x] = samplePosition - sampleLower
        }
        val maskY0 = IntArray(height)
        val maskY1 = IntArray(height)
        val maskFy = FloatArray(height)
        val sampleY0 = IntArray(height)
        val sampleY1 = IntArray(height)
        val sampleFy = FloatArray(height)
        for (y in 0 until height) {
            val maskPosition = ((y + 0.5f) * mask.height / height - 0.5f).coerceIn(0f, (mask.height - 1).toFloat())
            val maskLower = maskPosition.toInt()
            maskY0[y] = maskLower
            maskY1[y] = (maskLower + 1).coerceAtMost(mask.height - 1)
            maskFy[y] = maskPosition - maskLower
            val samplePosition = ((y + 0.5f) * smallHeight / height - 0.5f).coerceIn(0f, (smallHeight - 1).toFloat())
            val sampleLower = samplePosition.toInt()
            sampleY0[y] = sampleLower
            sampleY1[y] = (sampleLower + 1).coerceAtMost(smallHeight - 1)
            sampleFy[y] = samplePosition - sampleLower
        }

        for (y in 0 until height) {
            if (y % 4 == 0) checkCancelled()
            source.getPixels(originalRow, 0, width, 0, y, width, 1)
            originalRow.copyInto(outputRow)
            val my0 = maskY0[y]
            val my1 = maskY1[y]
            val fyMask = maskFy[y]
            val sy0 = sampleY0[y]
            val sy1 = sampleY1[y]
            val fySample = sampleFy[y]
            for (x in 0 until width) {
                if (x % 256 == 0) checkCancelled()
                val mx0 = maskX0[x]
                val mx1 = maskX1[x]
                val fxMask = maskFx[x]
                val c00 = mask.confidence[my0 * mask.width + mx0]
                val c10 = mask.confidence[my0 * mask.width + mx1]
                val c01 = mask.confidence[my1 * mask.width + mx0]
                val c11 = mask.confidence[my1 * mask.width + mx1]
                // A malformed sample is treated as foreground for safety. This
                // prevents a broken model value from exposing the subject to blur.
                val confidence = if (c00.isFinite() && c10.isFinite() && c01.isFinite() && c11.isFinite()) {
                    val upper = c00.coerceIn(0f, 1f) * (1f - fxMask) + c10.coerceIn(0f, 1f) * fxMask
                    val lower = c01.coerceIn(0f, 1f) * (1f - fxMask) + c11.coerceIn(0f, 1f) * fxMask
                    (upper * (1f - fyMask) + lower * fyMask).coerceIn(0f, 1f)
                } else 1f
                // Smoothstep the foreground boundary to avoid a visible hard
                // transition while keeping the person protected from background blur.
                val rawForeground = ((confidence - 0.28f) / 0.42f).coerceIn(0f, 1f)
                val foreground = rawForeground * rawForeground * (3f - 2f * rawForeground)
                val blurMix = (1f - foreground) * strength
                if (blurMix <= 0.001f) continue
                val x0 = sampleX0[x]
                val y0 = sy0
                val x1 = sampleX1[x]
                val y1 = sy1
                val fxSample = sampleFx[x]
                val fySample = sampleFy[y]
                val topLeft = tinyPixels[y0 * smallWidth + x0]
                val topRight = tinyPixels[y0 * smallWidth + x1]
                val bottomLeft = tinyPixels[y1 * smallWidth + x0]
                val bottomRight = tinyPixels[y1 * smallWidth + x1]
                val invX = 1f - fxSample
                val invY = 1f - fySample
                val originalPixel = originalRow[x]
                val originalRed = android.graphics.Color.red(originalPixel)
                val originalGreen = android.graphics.Color.green(originalPixel)
                val originalBlue = android.graphics.Color.blue(originalPixel)
                val blurredRed = (
                    (android.graphics.Color.red(topLeft) * invX + android.graphics.Color.red(topRight) * fxSample) * invY +
                        (android.graphics.Color.red(bottomLeft) * invX + android.graphics.Color.red(bottomRight) * fxSample) * fySample
                    ).toInt().coerceIn(0, 255)
                val blurredGreen = (
                    (android.graphics.Color.green(topLeft) * invX + android.graphics.Color.green(topRight) * fxSample) * invY +
                        (android.graphics.Color.green(bottomLeft) * invX + android.graphics.Color.green(bottomRight) * fxSample) * fySample
                    ).toInt().coerceIn(0, 255)
                val blurredBlue = (
                    (android.graphics.Color.blue(topLeft) * invX + android.graphics.Color.blue(topRight) * fxSample) * invY +
                        (android.graphics.Color.blue(bottomLeft) * invX + android.graphics.Color.blue(bottomRight) * fxSample) * fySample
                    ).toInt().coerceIn(0, 255)
                outputRow[x] = android.graphics.Color.rgb(
                    (originalRed * (1f - blurMix) + blurredRed * blurMix).toInt().coerceIn(0, 255),
                    (originalGreen * (1f - blurMix) + blurredGreen * blurMix).toInt().coerceIn(0, 255),
                    (originalBlue * (1f - blurMix) + blurredBlue * blurMix).toInt().coerceIn(0, 255)
                )
            }
            output.setPixels(outputRow, 0, width, 0, y, width, 1)
        }
        keepOutput = true
        return output
    } catch (_: OutOfMemoryError) {
        return source
    } finally {
        if (!keepOutput) outputBitmap?.let { if (!it.isRecycled) it.recycle() }
        if (tiny !== source && !tiny.isRecycled) tiny.recycle()
    }
}

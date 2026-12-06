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
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.style.TextAlign
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    ))
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { FaceStudioApp() }
    }
}

private enum class EditorTab(val title: String) {
    FILTERS("Фильтры"), LIGHT("Свет"), COLOR("Цвет"), SKIN("Кожа"), MAKEUP("Макияж"), FACE("Лицо"), AI("AI")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FaceStudioApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var original by remember { mutableStateOf<Bitmap?>(null) }
    var selected by remember { mutableStateOf(Preset.ORIGINAL) }
    var tab by remember { mutableStateOf(EditorTab.FILTERS) }
    var brightness by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    var warmth by remember { mutableFloatStateOf(0f) }
    var showOriginal by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var skinSmooth by remember { mutableFloatStateOf(0f) }
    var blush by remember { mutableFloatStateOf(0f) }
    var lipstick by remember { mutableFloatStateOf(0f) }
    var detectedFaces by remember { mutableStateOf<List<Face>>(emptyList()) }
    val effectsDetector = remember {
        FaceDetection.getClient(FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
            .build())
    }
    DisposableEffect(effectsDetector) { onDispose { effectsDetector.close() } }
    LaunchedEffect(original, effectsDetector) {
        val photo = original
        if (photo == null) detectedFaces = emptyList() else try {
            detectedFaces = suspendCancellableCoroutine { continuation ->
                effectsDetector.process(InputImage.fromBitmap(photo, 0))
                    .addOnSuccessListener { result -> if (continuation.isActive) continuation.resume(result) }
                    .addOnFailureListener { error -> if (continuation.isActive) continuation.resumeWithException(error) }
            }
        } catch (_: Exception) { detectedFaces = emptyList() }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            original = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            }
            selected = Preset.ORIGINAL
            brightness = 0f
            saturation = 1f
            warmth = 0f
            skinSmooth = 0f
            blush = 0f
            lipstick = 0f
            showOriginal = false
            busy = false
            if (original == null) Toast.makeText(context, "Не удалось открыть фото", Toast.LENGTH_SHORT).show()
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFFFFC46B),
        secondary = Color(0xFFE9A7B0),
        background = Color(0xFF09090B),
        surface = Color(0xFF19191E)
    )) {
        Scaffold(
            containerColor = Color(0xFF09090B),
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("AI Face Studio", fontWeight = FontWeight.Bold)
                            Text("Фоторедактор", color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    actions = {
                        TextButton(onClick = { showOriginal = !showOriginal }, enabled = original != null) {
                            Text(if (showOriginal) "Результат" else "До / после", color = Color(0xFFFFC46B))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF09090B))
                )
            }
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp, bottom = 10.dp)
                        .background(Color(0xFF17171C), RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    val photo = original
                    if (photo == null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("✦", color = Color(0xFFFFC46B), style = MaterialTheme.typography.displayLarge)
                            Text("Твоя фотография", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text("Выбери снимок, чтобы начать редактирование", color = Color.LightGray, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(18.dp))
                            Button(onClick = { picker.launch("image/*") }) { Text("Выбрать фото") }
                        }
                    } else {
                        val rendered = remember(photo, selected, brightness, saturation, warmth, showOriginal) {
                            if (showOriginal) photo else applyFaceEffects(
                                applyAdjustments(applyPreset(photo, selected), brightness, saturation, warmth),
                                detectedFaces, skinSmooth, blush, lipstick
                            )
                        }
                        Image(
                            bitmap = rendered.asImageBitmap(),
                            contentDescription = "Предпросмотр фотографии",
                            modifier = Modifier.fillMaxSize().padding(7.dp),
                            contentScale = ContentScale.Fit
                        )
                        if (showOriginal) {
                            Surface(
                                Modifier.align(Alignment.TopStart).padding(12.dp),
                                color = Color(0xCC111116), shape = RoundedCornerShape(8.dp)
                            ) { Text("ОРИГИНАЛ", Modifier.padding(horizontal = 10.dp, vertical = 5.dp), color = Color.White, style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                    if (busy) CircularProgressIndicator(color = Color(0xFFFFC46B))
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("ИНСТРУМЕНТЫ", color = Color.LightGray, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    Text("Локальная обработка", color = Color(0xFF9AD9B0), style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EditorTab.entries.forEach { item ->
                        FilterChip(
                            selected = tab == item,
                            onClick = { tab = item },
                            label = { Text(item.title) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFFFFC46B),
                                selectedLabelColor = Color(0xFF19130A)
                            )
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))

                when (tab) {
                    EditorTab.FILTERS -> {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Preset.entries.forEach { preset ->
                                FilterChip(selected = selected == preset, onClick = { selected = preset }, label = { Text(preset.title) })
                            }
                        }
                    }
                    EditorTab.LIGHT -> {
                        AdjustmentSlider("Яркость", brightness, -0.35f..0.35f) { brightness = it }
                    }
                    EditorTab.COLOR -> {
                        AdjustmentSlider("Насыщенность", saturation, 0f..2f) { saturation = it }
                        AdjustmentSlider("Теплота", warmth, -0.5f..0.5f) { warmth = it }
                    }
                    EditorTab.SKIN -> {
                        if (original != null && detectedFaces.isEmpty()) Text("Лицо пока не найдено. Выбери портрет анфас.", color = Color.LightGray)
                        AdjustmentSlider("Сглаживание кожи", skinSmooth, 0f..1f) { skinSmooth = it }
                        Text("Обработка локальная. Область глаз и губ исключается из сглаживания.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    EditorTab.MAKEUP -> {
                        AdjustmentSlider("Румяна", blush, 0f..1f) { blush = it }
                        AdjustmentSlider("Помада", lipstick, 0f..1f) { lipstick = it }
                        Text("Макияж наносится по распознанным ориентирам лица.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    EditorTab.FACE -> {
                        if (original != null) FaceDetectionPanel(original!!)
                        else Text("Сначала выбери фотографию", color = Color.LightGray)
                    }
                    EditorTab.AI -> {
                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF201D20))) {
                            Column(Modifier.padding(14.dp)) {
                                Text("AI-ИНСТРУМЕНТЫ", color = Color(0xFFFFC46B), fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(5.dp))
                                Text("Следующий этап: локальная ретушь, возраст, причёски, макияж и генеративные эффекты. Здесь появятся только реально подключённые инструменты.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                Spacer(Modifier.height(8.dp))
                                Text("Автономно: базовые функции работают без сети. Облако: будет дополнительным режимом без аккаунта, только по твоему выбору.", color = Color(0xFF9AD9B0), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { picker.launch("image/*") }, Modifier.weight(1f)) { Text("Открыть фото") }
                    Button(
                        onClick = {
                            val photo = original
                            if (photo != null && !busy) {
                                busy = true
                                scope.launch {
                                    val result = withContext(Dispatchers.Default) {
                                        applyFaceEffects(
                                            applyAdjustments(applyPreset(photo, selected), brightness, saturation, warmth),
                                            detectedFaces, skinSmooth, blush, lipstick
                                        )
                                    }
                                    val saved = withContext(Dispatchers.IO) { saveBitmap(context, result) }
                                    busy = false
                                    Toast.makeText(context, if (saved) "Фото сохранено в галерею" else "Не удалось сохранить фото", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        Modifier.weight(1f),
                        enabled = original != null && !busy
                    ) { Text("Сохранить") }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun AdjustmentSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(String.format(java.util.Locale.US, "%.2f", value), style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}


private fun applyFaceEffects(
    source: Bitmap,
    faces: List<Face>,
    smoothing: Float,
    blush: Float,
    lipstick: Float
): Bitmap {
    if (faces.isEmpty() || (smoothing <= 0f && blush <= 0f && lipstick <= 0f)) return source
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val result = pixels.copyOf()
    val smoothAmount = smoothing.coerceIn(0f, 1f) * 0.48f

    if (smoothAmount > 0f) {
        faces.forEach { face ->
            val bounds = face.boundingBox
            val left = bounds.left.coerceIn(1, width - 2)
            val right = bounds.right.coerceIn(1, width - 2)
            val top = bounds.top.coerceIn(1, height - 2)
            val bottom = bounds.bottom.coerceIn(1, height - 2)
            val cx = (left + right) / 2f
            val cy = (top + bottom) / 2f
            val rx = ((right - left) * 0.48f).coerceAtLeast(1f)
            val ry = ((bottom - top) * 0.48f).coerceAtLeast(1f)
            val protected = mutableListOf<Pair<Float, Float>>()
            face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE)?.position?.let { protected.add(it.x to it.y) }
            face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE)?.position?.let { protected.add(it.x to it.y) }
            face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_LEFT)?.position?.let { protected.add(it.x to it.y) }
            face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_RIGHT)?.position?.let { protected.add(it.x to it.y) }
            val eyeRadius2 = (rx * 0.13f) * (rx * 0.13f)
            val mouthRadius2 = (rx * 0.17f) * (rx * 0.17f)
            for (y in top..bottom) {
                for (x in left..right) {
                    val nx = (x - cx) / rx
                    val ny = (y - cy) / ry
                    if (nx * nx + ny * ny > 1f) continue
                    val eyeCount = protected.take(2).count { (px, py) -> (x - px) * (x - px) + (y - py) * (y - py) < eyeRadius2 }
                    val mouthCount = protected.drop(2).any { (px, py) -> (x - px) * (x - px) + (y - py) * (y - py) < mouthRadius2 }
                    if (eyeCount > 0 || mouthCount) continue
                    var ar = 0; var ag = 0; var ab = 0; var count = 0
                    for (dy in -1..1) for (dx in -1..1) {
                        val color = pixels[(y + dy) * width + x + dx]
                        ar += android.graphics.Color.red(color)
                        ag += android.graphics.Color.green(color)
                        ab += android.graphics.Color.blue(color)
                        count++
                    }
                    val original = pixels[y * width + x]
                    val blurR = ar / count; val blurG = ag / count; val blurB = ab / count
                    val r = (android.graphics.Color.red(original) * (1f - smoothAmount) + blurR * smoothAmount).toInt()
                    val g = (android.graphics.Color.green(original) * (1f - smoothAmount) + blurG * smoothAmount).toInt()
                    val b = (android.graphics.Color.blue(original) * (1f - smoothAmount) + blurB * smoothAmount).toInt()
                    result[y * width + x] = android.graphics.Color.rgb(r, g, b)
                }
            }
        }
    }

    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    output.setPixels(result, 0, width, 0, 0, width, height)
    if (blush <= 0f && lipstick <= 0f) return output
    val canvas = AndroidCanvas(output)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    faces.forEach { face ->
        val bounds = face.boundingBox
        if (blush > 0f) {
            val cheekContours = listOf(FaceContour.LEFT_CHEEK, FaceContour.RIGHT_CHEEK)
            cheekContours.forEach { type ->
                val points = face.getContour(type)?.points.orEmpty()
                if (points.isNotEmpty()) {
                    val x = points.map { it.x }.average().toFloat()
                    val y = points.map { it.y }.average().toFloat()
                    val radius = (bounds.width() * 0.105f).coerceAtLeast(8f)
                    val alpha = (blush * 85f).toInt().coerceIn(0, 85)
                    paint.shader = RadialGradient(
                        x, y, radius,
                        intArrayOf(android.graphics.Color.argb(alpha, 220, 92, 120), android.graphics.Color.TRANSPARENT),
                        floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(x, y, radius, paint)
                    paint.shader = null
                }
            }
        }
        if (lipstick > 0f) {
            val upper = face.getContour(FaceContour.UPPER_LIP_TOP)?.points.orEmpty()
            val lower = face.getContour(FaceContour.LOWER_LIP_BOTTOM)?.points.orEmpty()
            if (upper.size > 2 && lower.size > 2) {
                val path = Path().apply {
                    moveTo(upper.first().x, upper.first().y)
                    upper.drop(1).forEach { lineTo(it.x, it.y) }
                    lower.asReversed().forEach { lineTo(it.x, it.y) }
                    close()
                }
                paint.color = android.graphics.Color.argb((lipstick * 145f).toInt().coerceIn(0, 145), 190, 38, 78)
                paint.style = Paint.Style.FILL
                canvas.drawPath(path, paint)
            }
        }
    }
    return output
}

private fun applyAdjustments(source: Bitmap, brightness: Float, saturation: Float, warmth: Float): Bitmap {
    val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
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
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix) }
    AndroidCanvas(output).drawBitmap(source, 0f, 0f, paint)
    return output
}

private fun applyPreset(source: Bitmap, preset: Preset): Bitmap {
    val matrix = preset.matrix ?: return source
    val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix(matrix))
    }
    AndroidCanvas(output).drawBitmap(source, 0f, 0f, paint)
    return output
}

private fun saveBitmap(context: android.content.Context, bitmap: Bitmap): Boolean {
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "AIFaceStudio_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AI Face Studio")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        context.contentResolver.openOutputStream(uri)?.use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)
        } ?: return false
        true
    } catch (_: Exception) {
        false
    }
}


private fun drawFaceMap(source: Bitmap, faces: List<Face>): Bitmap {
    val output = source.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = AndroidCanvas(output)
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
        val bounds = face.boundingBox
        canvas.drawRect(bounds, boxPaint)

        val leftEye = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE)?.position
        val rightEye = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE)?.position
        val nose = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.NOSE_BASE)?.position
        val mouthLeft = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_LEFT)?.position
        val mouthRight = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_RIGHT)?.position
        val mouthBottom = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.MOUTH_BOTTOM)?.position

        if (leftEye != null && rightEye != null) {
            canvas.drawLine(leftEye.x, leftEye.y, rightEye.x, rightEye.y, linePaint)
        }
        if (leftEye != null && nose != null) canvas.drawLine(leftEye.x, leftEye.y, nose.x, nose.y, linePaint)
        if (rightEye != null && nose != null) canvas.drawLine(rightEye.x, rightEye.y, nose.x, nose.y, linePaint)
        if (nose != null && mouthLeft != null) canvas.drawLine(nose.x, nose.y, mouthLeft.x, mouthLeft.y, linePaint)
        if (nose != null && mouthRight != null) canvas.drawLine(nose.x, nose.y, mouthRight.x, mouthRight.y, linePaint)
        if (mouthLeft != null && mouthRight != null) canvas.drawLine(mouthLeft.x, mouthLeft.y, mouthRight.x, mouthRight.y, linePaint)
        if (mouthBottom != null && mouthLeft != null) canvas.drawLine(mouthBottom.x, mouthBottom.y, mouthLeft.x, mouthLeft.y, linePaint)
        if (mouthBottom != null && mouthRight != null) canvas.drawLine(mouthBottom.x, mouthBottom.y, mouthRight.x, mouthRight.y, linePaint)

        face.allLandmarks.forEach { landmark ->
            canvas.drawCircle(landmark.position.x, landmark.position.y, radius, dotPaint)
        }
    }
    return output
}


@Composable
private fun FaceDetectionPanel(bitmap: Bitmap) {
    var faces by remember(bitmap) { mutableStateOf<List<Face>>(emptyList()) }
    var scanning by remember(bitmap) { mutableStateOf(true) }
    var error by remember(bitmap) { mutableStateOf<String?>(null) }

    val detector = remember {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .build()
        FaceDetection.getClient(options)
    }

    DisposableEffect(detector) {
        onDispose { detector.close() }
    }

    LaunchedEffect(bitmap, detector) {
        scanning = true
        error = null
        try {
            faces = suspendCancellableCoroutine { continuation ->
                detector.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { result ->
                        if (continuation.isActive) continuation.resume(result)
                    }
                    .addOnFailureListener { exception ->
                        if (continuation.isActive) continuation.resumeWithException(exception)
                    }
            }
        } catch (exception: Exception) {
            error = exception.localizedMessage ?: "Не удалось распознать лицо"
        } finally {
            scanning = false
        }
    }

    val mappedBitmap = remember(bitmap, faces) {
        if (faces.isNotEmpty()) drawFaceMap(bitmap, faces) else null
    }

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

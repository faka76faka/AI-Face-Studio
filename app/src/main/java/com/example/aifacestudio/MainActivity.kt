package com.example.aifacestudio

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FaceStudioApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var original by remember { mutableStateOf<Bitmap?>(null) }
    var selected by remember { mutableStateOf(Preset.ORIGINAL) }
    var brightness by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    var warmth by remember { mutableFloatStateOf(0f) }
    var busy by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                original = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it)
                    }
                }
                selected = Preset.ORIGINAL
                brightness = 0f
                saturation = 1f
                warmth = 0f
                busy = false
                if (original == null) Toast.makeText(context, "Не удалось открыть фото", Toast.LENGTH_SHORT).show()
            }
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFB7A2FF),
            secondary = Color(0xFF9AD9D0),
            background = Color(0xFF101014),
            surface = Color(0xFF1A1A22)
        )
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("AI Face Studio", fontWeight = FontWeight.Bold)
                            Text("Твоя фотолаборатория", style = MaterialTheme.typography.labelSmall, color = Color.LightGray)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF101014))
                )
            },
            containerColor = Color(0xFF101014)
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f)
                        .background(Color(0xFF20202A), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    val photo = original
                    if (photo == null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Добавь фотографию", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text("Начнём с базовых эффектов", color = Color.LightGray)
                            Spacer(Modifier.height(18.dp))
                            Button(onClick = { picker.launch("image/*") }) { Text("Выбрать фото") }
                        }
                    } else {
                        val filtered = remember(photo, selected, brightness, saturation, warmth) {
                            applyAdjustments(applyPreset(photo, selected), brightness, saturation, warmth)
                        }
                        Image(
                            bitmap = filtered.asImageBitmap(),
                            contentDescription = "Фото для редактирования",
                            modifier = Modifier.fillMaxSize().padding(8.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                    if (busy) CircularProgressIndicator()
                }
                if (original != null) FaceDetectionPanel(original!!)
                Spacer(Modifier.height(12.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF252238))
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text("РАСШИРЕННЫЙ AI-РЕДАКТОР", fontWeight = FontWeight.Bold, color = Color(0xFFB7A2FF))
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "Ретушь кожи, макияж, перекраска волос, изменение формы лица и другие инструменты FaceStudio. Обработка выполняется в браузере на устройстве; модели загружаются при первом запуске.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.LightGray
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://georgegach.github.io/facestudio/"))
                                context.startActivity(intent)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Открыть расширенный редактор") }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text("ЭФФЕКТЫ", modifier = Modifier.fillMaxWidth(), color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Preset.entries.forEach { preset ->
                        FilterChip(
                            selected = selected == preset,
                            onClick = { selected = preset },
                            label = { Text(preset.title) }
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text("ТОНКАЯ НАСТРОЙКА", modifier = Modifier.fillMaxWidth(), color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
                AdjustmentSlider("Яркость", brightness, -0.35f..0.35f) { brightness = it }
                AdjustmentSlider("Насыщенность", saturation, 0f..2f) { saturation = it }
                AdjustmentSlider("Теплота", warmth, -0.5f..0.5f) { warmth = it }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { picker.launch("image/*") },
                        modifier = Modifier.weight(1f)
                    ) { Text("Другое фото") }
                    Button(
                        onClick = {
                            val photo = original
                            if (photo != null && !busy) {
                                busy = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        applyAdjustments(applyPreset(photo, selected), brightness, saturation, warmth)
                                    }
                                    val saved = withContext(Dispatchers.IO) { saveBitmap(context, result) }
                                    busy = false
                                    Toast.makeText(
                                        context,
                                        if (saved) "Фото сохранено в галерею" else "Не удалось сохранить фото",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = original != null && !busy
                    ) { Text("Сохранить") }
                }
                Spacer(Modifier.height(18.dp))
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

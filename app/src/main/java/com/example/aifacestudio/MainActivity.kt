package com.example.aifacestudio

import android.content.ContentValues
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
                        val filtered = remember(photo, selected) { applyPreset(photo, selected) }
                        Image(
                            bitmap = filtered.asImageBitmap(),
                            contentDescription = "Фото для редактирования",
                            modifier = Modifier.fillMaxSize().padding(8.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                    if (busy) CircularProgressIndicator()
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
                                    val result = withContext(Dispatchers.IO) { applyPreset(photo, selected) }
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

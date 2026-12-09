                                onClick = {
                                    val photo = original
                                    if (photo != null && !hairBusy) {
                                        hairBusy = true
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.Default) {
                                                    val mpImage = BitmapImageBuilder(photo).build()
                                                    val segmentation = hairSegmenter.segment(mpImage)
                                                    val maskImage = segmentation.categoryMask().get()
                                                    val buffer = ByteBufferExtractor.extract(maskImage)
                                                    buffer.rewind()
                                                    val categories = ByteArray(buffer.remaining())
                                                    buffer.get(categories)
                                                    HairMask(categories, maskImage.width, maskImage.height)
                                                }
                                                hairMask = result
                                            } catch (error: Exception) {
                                                Toast.makeText(context, "Не удалось распознать волосы: ${error.localizedMessage ?: "ошибка модели"}", Toast.LENGTH_LONG).show()
                                            } finally { hairBusy = false }
                                        }
                                    }
                                },
                                enabled = original != null && !hairBusy
                            ) {
                                if (hairBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text("Распознать волосы")
                            }
                        } else {
                            Text("Выбери оттенок. Маска ограничивает окрашивание распознанными волосами.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                hairColors.forEach { (name, color) ->
                                    Column(Modifier.width(72.dp).clickable { selectedHairColor = color }, horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box(Modifier.size(48.dp).background(Color(color), CircleShape), contentAlignment = Alignment.Center) {
                                            if (selectedHairColor == color) Text("✓", color = Color(0xFF202536), fontWeight = FontWeight.Bold)
                                        }
                                        Text(name, color = Color(0xFF596276), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { selectedHairColor = null }) { Text("Оригинальный цвет") }
                                TextButton(onClick = { hairMask = null; selectedHairColor = null }) { Text("Сбросить маску") }
                            }
                        }
                    }
                    EditorTab.RETOUCH -> {
                        Text("УДАЛЕНИЕ МЕЛКИХ ДЕФЕКТОВ", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text("Проводи пальцем по прыщикам и небольшим пятнам на фото. Кисть берёт текстуру рядом и мягко перекрывает дефект.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                        AdjustmentSlider("Размер кисти", brushSize, 8f..64f) { brushSize = it }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = redoStack + listOf(manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = undoStack.isNotEmpty()) { Text("↶ Отменить") }
                            OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = undoStack + listOf((manualEdits ?: original!!).copy(Bitmap.Config.ARGB_8888, true)); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = redoStack.isNotEmpty()) { Text("↷ Повторить") }
                            TextButton(onClick = { manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }) { Text("Сброс") }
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
                        FaceSelector(original, detectedFaces, selectedFaceIndex) { selectedFaceIndex = it }
                        if (detectedFaces.isEmpty()) Text("Лицо пока не найдено. Выбери фотографию, где лица хорошо видны.", color = Color.LightGray)
                        AdjustmentSlider("Сглаживание кожи", activeSettings.smoothing, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(smoothing = value.coerceIn(0f, 1f)) }
                        }
                        Text(if (selectedFaceIndex == -1) "Настройка применяется ко всем найденным лицам." else "Настройка применяется только к лицу ${selectedFaceIndex + 1}.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    EditorTab.MAKEUP -> {
                        FaceSelector(original, detectedFaces, selectedFaceIndex) { selectedFaceIndex = it }
                        AdjustmentSlider("Румяна", activeSettings.blush, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(blush = value.coerceIn(0f, 1f)) }
                        }
                        AdjustmentSlider("Помада", activeSettings.lipstick, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(lipstick = value.coerceIn(0f, 1f)) }
                        }
                        AdjustmentSlider("Осветление глаз", activeSettings.eyeBrightening, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(eyeBrightening = value.coerceIn(0f, 1f)) }
                        }
                        Text(if (selectedFaceIndex == -1) "Макияж применяется ко всем лицам." else "Макияж применяется только к лицу ${selectedFaceIndex + 1}.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    EditorTab.FACE -> {
                        if (original != null) FaceDetectionPanel(original!!)
                        else Text("Снача                                onClick = { startHairSegmentation() },
ull) { redoStack = redoStack + listOf(manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = undoStack.isNotEmpty()) { Text("↶ Отменить") }
                            OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = undoStack + listOf((manualEdits ?: original!!).copy(Bitmap.Config.ARGB_8888, true)); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = redoStack.isNotEmpty()) { Text("↷ Повторить") }
                            TextButton(onClick = { manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }) { Text("Сброс") }
                        }
                    }
                    EditorTab.AI -> {
                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("AI-ИНСТРУМЕНТЫ", color = Color(0xFFFFC46B), fontWeight = FontWeight.Bold)
                                Text("Детализация портрета", color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
                                AdjustmentSlider("Локальная резкость", portraitDetail, 0f..1f) { portraitDetail = it }
                                Text("Это классическое улучшение деталей, не генеративная нейросеть. Оно не меняет черты лица.", color = Color(0xFFFFD18A), style = MaterialTheme.typography.bodySmall)
                                Text("Портретная сегментация работает локально: модель отделяет человека от фона прямо на телефоне.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                Button(
                                    onClick = { original?.let { startPortraitSegmentation(it) } },
                                    enabled = original != null && !segmentationBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (segmentationBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    else Text(if (portraitMask == null) "Распознать человека и фон" else "Перераспознать фон")
                                }
                                if (portraitMask != null) {
                                    AdjustmentSlider("Сила размытия фона", backgroundBlur, 0f..1f) { backgroundBlur = it }
                                    OutlinedButton(onClick = { portraitMask = null }, modifier = Modifier.fillMaxWidth()) { Text("Сбросить сегментацию") }
                                }

                                Text("Обработка выполняется на устройстве. Интернет нужен только для первоначальной установки приложения.", color = Color(0xFF39835C), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            selected = Preset.ORIGINAL
                            brightness = 0f
                            saturation = 1f
                            warmth = 0f
                            faceSettings = List(detectedFaces.size) { FaceEffectSettings() }
                            selectedFaceIndex = -1
                            portraitMask = null
                            backgroundBlur = 0.65f
                            hairMask = null
                            selectedHairColor = null
                            hairSmoothness = 0f
                            hairShine = 0f
                            portraitDetail = 0f
                            manualEdits = null
                            livePreview = null
                            undoStack = emptyList()
                            redoStack = emptyList()
                            showOriginal = false
                        },
                        Modifier.weight(1f),
                        enabled = original != null && !busy && !brushBusy
                    ) { Text("Отменить всё") }
                    OutlinedButton(onClick = { picker.launch("image/*") }, Modifier.weight(1f), enabled = !busy && !brushBusy) { Text("Открыть фото") }
                    Button(
                        onClick = {
                            val photo = original
                            if (photo != null && !busy) {
                                busy = true
                                val sourcePhoto = manualEdits ?: photo
                                val exportPreset = selected
                                val exportBrightness = brightness
                                val exportSaturation = saturation
                                val exportWarmth = warmth
                                val exportFaces = detectedFaces
                                val exportFaceSettings = faceSettings
                                val exportMask = portraitMask
                                val exportBlur = backgroundBlur
                                val exportHairMask = hairMask
                                val exportHairColor = selectedHairColor
                                val exportHairSmoothness = hairSmoothness
                                val exportHairShine = hairShine
                                val exportDetail = portraitDetail
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.Default) {
                                            val edited = applyFaceEffects(
                                                applyAdjustments(applyPreset(sourcePhoto, exportPreset), exportBrightness, exportSaturation, exportWarmth),
                                                exportFaces, exportFaceSettings
                                            )
                                            val withBackground = if (exportMask != null && exportBlur > 0f) applyPortraitBlur(edited, exportMask, exportBlur) else edited
                                            val finishedHair = if (exportHairMask != null) {
                                                applyHairFinish(
                                                    if (exportHairColor != null) applyHairColor(withBackground, exportHairMask, exportHairColor) else withBackground,
                                                    exportHairMask.categories, exportHairMask.width, exportHairMask.height, exportHairSmoothness, exportHairShine
                                                )
                                            } else withBackground
                                            applyDetailEnhancement(finishedHair, exportDetail)
                                        }
                                        val saved = withContext(Dispatchers.IO) { saveBitmap(context, result) }
                                        Toast.makeText(context, if (saved) "Фото сохранено в галерею" else "Не удалось сохранить фото", Toast.LENGTH_LONG).show()
                                    } catch (error: Exception) {
                                        Toast.makeText(context, "Не удалось обработать фото: ${error.localizedMessage ?: "ошибка"}", Toast.LENGTH_LONG).show()
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        Modifier.weight(1f),
                        enabled = original != null && !busy && !brushBusy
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
    settings: List<FaceEffectSettings>
): Bitmap {
    if (faces.isEmpty() || settings.none { it.smoothing > 0f || it.blush > 0f || it.lipstick > 0f || it.eyeBrightening > 0f }) return source
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val result = pixels.copyOf()

    faces.forEachIndexed { index, face ->
        val effect = settings.getOrNull(index) ?: FaceEffectSettings()
        val bounds = face.boundingBox
        val left = bounds.left.coerceIn(1, width - 2)
        val right = bounds.right.coerceIn(1, width - 2)
        val top = bounds.top.coerceIn(1, height - 2)
        val bottom = bounds.bottom.coerceIn(1, height - 2)
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f
        val rx = ((right - left) * 0.48f).coerceAtLeast(1f)
        val ry = ((bottom - top) * 0.48f).coerceAtLeast(1f)
        val smoothAmount = effect.smoothing.coerceIn(0f, 1f) * 0.48f
        val eyeAmount = effect.eyeBrightening.coerceIn(0f, 1f) * 0.28f

        if (smoothAmount > 0f || eyeAmount > 0f) {
            val eyePoints = listOf(
                com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE,
                com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE
            ).mapNotNull { face.getLandmark(it)?.position }
            val mouthPoints = listOf(
                com.google.mlkit.vision.face.FaceLandmark.MOUTH_LEFT,
                com.google.mlkit.vision.face.FaceLandmark.MOUTH_RIGHT
            ).mapNotNull { face.getLandmark(it)?.position }
            val eyeRadius2 = (rx * 0.13f) * (rx * 0.13f)
            val mouthRadius2 = (rx * 0.17f) * (rx * 0.17f)
            for (y in top..bottom) for (x in left..right) {
                val nx = (x - cx) / rx
                val ny = (y - cy) / ry
                if (nx * nx + ny * ny > 1f) continue
                val nearEye = eyePoints.any { (x - it.x) * (x - it.x) + (y - it.y) * (y - it.y) < eyeRadius2 }
                if (mouthPoints.any { (x - it.x) * (x - it.x) + (y - it.y) * (y - it.y) < mouthRadius2 }) continue
                var ar = 0; var ag = 0; var ab = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val color = pixels[(y + dy) * width + x + dx]
                    ar += android.graphics.Color.red(color)
                    ag += android.graphics.Color.green(color)
                    ab += android.graphics.Color.blue(color)
                }
                val original = pixels[y * width + x]
                var r = android.graphics.Color.red(original) * (1f - smoothAmount) + (ar / 9) * smoothAmount
                var g = android.graphics.Color.green(original) * (1f - smoothAmount) + (ag / 9) * smoothAmount
                var b = android.graphics.Color.blue(original) * (1f - smoothAmount) + (ab / 9) * smoothAmount
                if (nearEye && eyeAmount > 0f) {
                    r += (255f - r) * eyeAmount
                    g += (255f - g) * eyeAmount
                    b += (255f - b) * eyeAmount
                }
                result[y * width + x] = android.graphics.Color.rgb(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
            }
        }
    }

    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    output.setPixels(result, 0, width, 0, 0, width, height)
    if (settings.none { it.blush > 0f || it.lipstick > 0f }) return output
    val canvas = AndroidCanvas(output)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    faces.forEachIndexed { index, face ->
        val effect = settings.getOrNull(index) ?: FaceEffectSettings()
        val bounds = face.boundingBox
        if (effect.blush > 0f) {
            listOf(FaceContour.LEFT_CHEEK, FaceContour.RIGHT_CHEEK).forEach { type ->
                val points = face.getContour(type)?.points.orEmpty()
                if (points.isNotEmpty()) {
                    val x = points.map { it.x }.average().toFloat()
                    val y = points.map { it.y }.average().toFloat()
                    val radius = (bounds.width() * 0.105f).coerceAtLeast(8f)
                    val alpha = (effect.blush * 85f).toInt().coerceIn(0, 85)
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
        if (effect.lipstick > 0f) {
            val upper = face.getContour(FaceContour.UPPER_LIP_TOP)?.points.orEmpty()
            val lower = face.getContour(FaceContour.LOWER_LIP_BOTTOM)?.points.orEmpty()
            if (upper.size > 2 && lower.size > 2) {
                val path = Path().apply {
                    moveTo(upper.first().x, upper.first().y)
                    upper.drop(1).forEach { lineTo(it.x, it.y) }
                    lower.asReversed().forEach { lineTo(it.x, it.y) }
                    close()
                }
                paint.color = android.graphics.Color.argb((effect.lipstick * 145f).toInt().coerceIn(0, 145), 190, 38, 78)
                paint.style = Paint.Style.FILL
                canvas.drawPath(path, paint)
            }
        }
    }
    return output
}

@Composable
private fun FaceSelector(bitmap: Bitmap?, faces: List<Face>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    if (faces.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Text("КОГО РЕДАКТИРУЕМ", color = Color.LightGray, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = selectedIndex == -1, onClick = { onSelect(-1) }, label = { Text("Все лица") })
            faces.forEachIndexed { index, face ->
                val thumbnail = remember(bitmap, face) {
                    if (bitmap == null) null else {
                        val bounds = face.boundingBox
                        val left = bounds.left.coerceIn(0, bitmap.width - 1)
                        val top = bounds.top.coerceIn(0, bitmap.height - 1)
                        val right = bounds.right.coerceIn(left + 1, bitmap.width)
                        val bottom = bounds.bottom.coerceIn(top + 1, bitmap.height)
                        Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
                    }
                }
                FilterChip(
                    selected = selectedIndex == index,
                    onClick = { onSelect(index) },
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

    val detector =                                onClick = { startHairSegmentation() },
= Modifier.fillMaxWidth().heightIn(max = 220.dp),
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


private fun applyDetailEnhancement(source: Bitmap, amount: Float): Bitmap {
    val strength = amount.coerceIn(0f, 1f)
    if (strength <= 0.001f || source.width < 3 || source.height < 3) return source
    val width = source.width
    val height = source.height
    val input = IntArray(width * height)
    source.getPixels(input, 0, width, 0, 0, width, height)
    val output = input.copyOf()
    val mix = strength * 0.72f
    for (y in 1 until height - 1) {
        for (x in 1 until width - 1) {
            val i = y * width + x
            val center = input[i]
            val cR = android.graphics.Color.red(center)
            val cG = android.graphics.Color.green(center)
            val cB = android.graphics.Color.blue(center)
            var sumR = 0; var sumG = 0; var sumB = 0
            for (dy in -1..1) for (dx in -1..1) {
                val p = input[(y + dy) * width + x + dx]
                sumR += android.graphics.Color.red(p)
                sumG += android.graphics.Color.green(p)
                sumB += android.graphics.Color.blue(p)
            }
            val blurR = sumR / 9f
            val blurG = sumG / 9f
            val blurB = sumB / 9f
            val r = (cR + (cR - blurR) * mix).toInt().coerceIn(0, 255)
            val g = (cG + (cG - blurG) * mix).toInt().coerceIn(0, 255)
            val b = (cB + (cB - blurB) * mix).toInt().coerceIn(0, 255)
            output[i] = android.graphics.Color.rgb(r, g, b)
        }
    }
    return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888)
}

private fun applyHairColor(source: Bitmap, mask: HairMask, tint: Int): Bitmap {
    if (mask.width <= 0 || mask.height <= 0 || mask.categories.isEmpty()) return source
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val tintR = android.graphics.Color.red(tint).toFloat()
    val tintG = android.graphics.Color.green(tint).toFloat()
    val tintB = android.graphics.Color.blue(tint).toFloat()
    val tintLuma = (0.299f * tintR + 0.587f * tintG + 0.114f * tintB).coerceAtLeast(1f)
    val output = pixels.copyOf()
    for (y in 1 until height - 1) {
        val my = (y.toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
        for (x in 1 until width - 1) {
            val mx = (x.toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
            var hairVotes = 0
            for (dy in -1..1) for (dx in -1..1) {
                val sx = ((x + dx).toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
                val sy = ((y + dy).toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
                if ((mask.categories[sy * mask.width + sx].toInt() and 0xFF) == 1) hairVotes++
            }
            if (hairVotes < 4) continue
            val index = y * width + x
            val original = pixels[index]
            val r = android.graphics.Color.red(original).toFloat()
            val g = android.graphics.Color.green(original).toFloat()
            val b = android.graphics.Color.blue(original).toFloat()
            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            val scale = (luma / tintLuma).coerceIn(0.35f, 1.8f)
            val alpha = (hairVotes / 9f * 0.72f).coerceIn(0f, 0.72f)
            val nr = r * (1f - alpha) + (tintR * scale).coerceIn(0f, 255f) * alpha
            val ng = g * (1f - alpha) + (tintG * scale).coerceIn(0f, 255f) * alpha
            val nb = b * (1f - alpha) + (tintB * scale).coerceIn(0f, 255f) * alpha
            output[index] = android.graphics.Color.rgb(nr.toInt().coerceIn(0, 255), ng.toInt().coerceIn(0, 255), nb.toInt().coerceIn(0, 255))
        }
    }
    return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888)
}

private fun applyPortraitBlur(source: Bitmap, mask: PortraitMask, amount: Float): Bitmap {
    val strength = amount.coerceIn(0f, 1f)
    if (strength <= 0f || mask.width <= 0 || mask.height <= 0) return source
    val width = source.width
    val height = source.height
    val smallWidth = (width / 12).coerceAtLeast(1)
    val smallHeight = (height / 12).coerceAtLeast(1)
    val tiny = Bitmap.createScaledBitmap(source, smallWidth, smallHeight, true)
    val blurred = Bitmap.createScaledBitmap(tiny, width, height, true)
    if (tiny !== source && !tiny.isRecycled) tiny.recycle()
    val originalPixels = IntArray(width * height)
    val blurredPixels = IntArray(width * height)
    source.getPixels(originalPixels, 0, width, 0, 0, width, height)
    blurred.getPixels(blurredPixels, 0, width, 0, 0, width, height)
    val outputPixels = IntArray(width * height)
    for (y in 0 until height) {
        val my = (y.toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
        for (x in 0 until width) {
            val mx = (x.toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
            val confidence = mask.confidence[my * mask.width + mx].coerceIn(0f, 1f)
            val foreground = ((confidence - 0.32f) / 0.36f).coerceIn(0f, 1f)
            val blurMix = (1f - foreground) * strength
            val index = y * width + x
            val a = originalPixels[index]
            val b = blurredPixels[index]
            val red = (android.graphics.Color.red(a) * (1f - blurMix) + android.graphics.Color.red(b) * blurMix).toInt()
            val green = (android.graphics.Color.green(a) * (1f - blurMix) + android.graphics.Color.green(b) * blurMix).toInt()
            val blue = (android.graphics.Color.blue(a) * (1f - blurMix) + android.graphics.Color.blue(b) * blurMix).toInt()
            outputPixels[index] = android.graphics.Color.rgb(red.coerceIn(0, 255), green.coerceIn(0, 255), blue.coerceIn(0, 255))
        }
    }
    blurred.recycle()
    return Bitmap.createBitmap(outputPixels, width, height, Bitmap.Config.ARGB_8888)
}
                                onClick = {
                                    val photo = original
                                    if (photo != null && !hairBusy) {
                                        hairBusy = true
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.Default) {
                                                    val mpImage = BitmapImageBuilder(photo).build()
                                                    val segmentation = hairSegmenter.segment(mpImage)
                                                    val maskImage = segmentation.categoryMask().get()
                                                    val buffer = ByteBufferExtractor.extract(maskImage)
                                                    buffer.rewind()
                                                    val categories = ByteArray(buffer.remaining())
                                                    buffer.get(categories)
                                                    HairMask(categories, maskImage.width, maskImage.height)
                                                }
                                                hairMask = result
                                                if (selectedHairColor == null) selectedHairColor = hairColors.first().second
                                            } catch (error: Exception) {
                                                Toast.makeText(context, "Не удалось распознать волосы: ${error.localizedMessage ?: "ошибка модели"}", Toast.LENGTH_LONG).show()
                                            } finally { hairBusy = false }
                                        }
                                    }
                                },
                                enabled = original != null && !hairBusy
                            ) {
                                if (hairBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text("Распознать волосы")
                            }
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                HairTool.entries.forEach { tool ->
                                    Card(
                                        modifier = Modifier.width(94.dp).height(76.dp).clickable { selectedHairTool = tool },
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
                                    Text("Проведи по корням и слегка потяни наружу. Деформация ограничена маской волос.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                    AdjustmentSlider("Сила объёма", brushStrength, 0.10f..0.75f) { brushStrength = it }
                                    AdjustmentSlider("Размер области", brushSize, 12f..72f) { brushSize = it }
                                }
                                HairTool.FLYAWAYS -> {
                                    Text("Проводи кистью по отдельным торчащим волоскам. Инструмент заменяет их текстурой рядом; лучше работать короткими штрихами.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                    AdjustmentSlider("Размер кисти", brushSize, 5f..28f) { brushSize = it }
                                }
                                HairTool.POLISH -> {
                                    Text("Мягко сглаживает мелкую пушистость внутри распознанной области волос.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                    AdjustmentSlider("Приглаживание", hairSmoothness, 0f..1f) { hairSmoothness = it }
                                }
                                HairTool.SHINE -> {
                                    Text("Добавляет деликатное осветление естественных бликов на волосах.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                    AdjustmentSlider("Блеск", hairShine, 0f..1f) { hairShine = it }
                                }
                            }
                            Text("Окрашивание вынесено в отдельный раздел, чтобы инструменты формы и цвета не смешивались.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = { tab = EditorTab.HAIR_COLOR }) { Text("Перейти к цвету волос") }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = redoStack + listOf(manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = undoStack.isNotEmpty()) { Text("↶ Отменить") }
                                OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = undoStack + listOf((manualEdits ?: original!!).copy(Bitmap.Config.ARGB_8888, true)); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = redoStack.isNotEmpty()) { Text("↷ Повторить") }
                                TextButton(onClick = { hairSmoothness = 0f; hairShine = 0f; manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }) { Text("Сброс") }
                            }
                            Text("Цвет, объём, приглаживание и ретушь отдельных волосков работают по распознанной области или кисти. Новая форма причёски не подменяется фальшивым эффектом.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    EditorTab.HAIR_COLOR -> {
                        Text("ЦВЕТ ВОЛОС", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        if (hairMask == null) {
                            Text("Сначала отделим волосы от фона, чтобы окрашивание не затронуло лицо и одежду.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            Button(
                                onClick = {
                                    val photo = original
                                    if (photo != null && !hairBusy) {
                                        hairBusy = true
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.Default) {
                                                    val mpImage = BitmapImageBuilder(photo).build()
                                                    val segmentation = hairSegmenter.segment(mpImage)
                                                    val maskImage = segmentation.categoryMask().get()
                                                    val buffer = ByteBufferExtractor.extract(maskImage)
                                                    buffer.rewind()
                                                    val categories = ByteArray(buffer.remaining())
                                                    buffer.get(categories)
                                                    HairMask(categories, maskImage.width, maskImage.height)
                                                }
                                                hairMask = result
                                            } catch (error: Exception) {
                                                Toast.makeText(context, "Не удалось распознать волосы: ${error.localizedMessage ?: "ошибка модели"}", Toast.LENGTH_LONG).show()
                                            } finally { hairBusy = false }
                                        }
                                    }
                                },
                                enabled = original != null && !hairBusy
                            ) {
                                if (hairBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text("Распознать волосы")
                            }
                        } else {
                            Text("Выбери оттенок. Маска ограничивает окрашивание распознанными волосами.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                hairColors.forEach { (name, color) ->
                                    Column(Modifier.width(72.dp).clickable { selectedHairColor = color }, horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box(Modifier.size(48.dp).background(Color(color), CircleShape), contentAlignment = Alignment.Center) {
                                            if (selectedHairColor == color) Text("✓", color = Color(0xFF202536), fontWeight = FontWeight.Bold)
                                        }
                                        Text(name, color = Color(0xFF596276), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { selectedHairColor = null }) { Text("Оригинальный цвет") }
                                TextButton(onClick = { hairMask = null; selectedHairColor = null }) { Text("Сбросить маску") }
                            }
                        }
                    }
                    EditorTab.RETOUCH -> {
                        Text("УДАЛЕНИЕ МЕЛКИХ ДЕФЕКТОВ", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text("Проводи пальцем по прыщикам и небольшим пятнам на фото. Кисть берёт текстуру рядом и мягко перекрывает дефект.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                        AdjustmentSlider("Размер кисти", brushSize, 8f..64f) { brushSize = it }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = redoStack + listOf(manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = undoStack.isNotEmpty()) { Text("↶ Отменить") }
                            OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = undoStack + listOf((manualEdits ?: original!!).copy(Bitmap.Config.ARGB_8888, true)); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = redoStack.isNotEmpty()) { Text("↷ Повторить") }
                            TextButton(onClick = { manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }) { Text("Сброс") }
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
                        FaceSelector(original, detectedFaces, selectedFaceIndex) { selectedFaceIndex = it }
                        if (detectedFaces.isEmpty()) Text("Лицо пока не найдено. Выбери фотографию, где лица хорошо видны.", color = Color.LightGray)
                        AdjustmentSlider("Сглаживание кожи", activeSettings.smoothing, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(smoothing = value.coerceIn(0f, 1f)) }
                        }
                        Text(if (selectedFaceIndex == -1) "Настройка применяется ко всем найденным лицам." else "Настройка применяется только к лицу ${selectedFaceIndex + 1}.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    EditorTab.MAKEUP -> {
                        FaceSelector(original, detectedFaces, selectedFaceIndex) { selectedFaceIndex = it }
                        AdjustmentSlider("Румяна", activeSettings.blush, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(blush = value.coerceIn(0f, 1f)) }
                        }
                        AdjustmentSlider("Помада", activeSettings.lipstick, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(lipstick = value.coerceIn(0f, 1f)) }
                        }
                        AdjustmentSlider("Осветление глаз", activeSettings.eyeBrightening, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(eyeBrightening = value.coerceIn(0f, 1f)) }
                        }
                        Text(if (selectedFaceIndex == -1) "Макияж применяется ко всем лицам." else "Макияж применяется только к лицу ${selectedFaceIndex + 1}.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    EditorTab.FACE -> {
                        if (original != null) FaceDetectionPanel(original!!)
                        else Text("Сначала выбери фотографию", color = Color.LightGray)
                    }
                    EditorTab.SHAPE -> {
                        Text("КОРРЕКЦИЯ ФОРМЫ", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text("Деформация включается после отделения человека от фона. Это защищает окружающую сцену от случайного растягивания.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                        if (portraitMask == null) {
                            Button(
                                onClick = { original?.let { startPortraitSegmentation(it) } },
                                enabled = original != null && !segmentationBusy
                            ) {
                                if (segmentationBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text("Распознать человека для защиты фона")
                            }
                        } else {
                            Text("Маска человека активна. Фон защищён.", color = Color(0xFF39835C), style = MaterialTheme.typography.bodySmall)
                            AdjustmentSlider("Размер области", brushSize, 18f..110f) { brushSize = it }
                            AdjustmentSlider("Сила деформации", brushStrength, 0.1f..1f) { brushStrength = it }
                            TextButton(onClick = { portraitMask = null }) { Text("Сбросить маску защиты") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = redoStack + listOf(manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = undoStack.isNotEmpty()) { Text("↶ Отменить") }
                            OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = undoStack + listOf((manualEdits ?: original!!).copy(Bitmap.Config.ARGB_8888, true)); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = redoStack.isNotEmpty()) { Text("↷ Повторить") }
                            TextButton(onClick = { manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }) { Text("Сброс") }
                        }
                    }
                    EditorTab.AI -> {
                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("AI-ИНСТРУМЕНТЫ", color = Color(0xFFFFC46B), fontWeight = FontWeight.Bold)
                                Text("Детализация портрета", color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
                                AdjustmentSlider("Локальная резкость", portraitDetail, 0f..1f) { portraitDetail = it }
                                Text("Это классическое улучшение деталей, не генеративная нейросеть. Оно не меняет черты лица.", color = Color(0xFFFFD18A), style = MaterialTheme.typography.bodySmall)
                                Text("Портретная сегментация работает локально: модель отделяет человека от фона прямо на телефоне.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                Button(
                                    onClick = { original?.let { startPortraitSegmentation(it) } },
                                    enabled = original != null && !segmentationBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (segmentationBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    else Text(if (portraitMask == null) "Распознать человека и фон" else "Перераспознать фон")
                                }
                                if (portraitMask != null) {
                                    AdjustmentSlider("Сила размытия фона", backgroundBlur, 0f..1f) { backgroundBlur = it }
                                    OutlinedButton(onClick = { portraitMask = null }, modifier = Modifier.fillMaxWidth()) { Text("Сбросить сегментацию") }
                                }

                                Text("Обработка выполняется на устройстве. Интернет нужен только для первоначальной установки приложения.", color = Color(0xFF39835C), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            selected = Preset.ORIGINAL
                            brightness = 0f
                            saturation = 1f
                            warmth = 0f
                            faceSettings = List(detectedFaces.size) { FaceEffectSettings() }
                            selectedFaceIndex = -1
                            portraitMask = null
                            backgroundBlur = 0.65f
                            hairMask = null
                            selectedHairColor = null
                            hairSmoothness = 0f
                            hairShine = 0f
                            portraitDetail = 0f
                            manualEdits = null
                            livePreview = null
                            undoStack = emptyList()
                            redoStack = emptyList()
                            showOriginal = false
                        },
                        Modifier.weight(1f),
                        enabled = original != null && !busy && !brushBusy
                    ) { Text("Отменить всё") }
                    OutlinedButton(onClick = { picker.launch("image/*") }, Modifier.weight(1f), enabled = !busy && !brushBusy) { Text("Открыть фото") }
                    Button(
                        onClick = {
                            val photo = original
                            if (photo != null && !busy) {
                                busy = true
                                val sourcePhoto = manualEdits ?: photo
                                val exportPreset = selected
                                val exportBrightness = brightness
                                val exportSaturation = saturation
                                val exportWarmth = warmth
                                val exportFaces = detectedFaces
                                val exportFaceSettings = faceSettings
                                val exportMask = portraitMask
                                val exportBlur = backgroundBlur
                                val exportHairMask = hairMask
                                val exportHairColor = selectedHairColor
                                val exportHairSmoothness = hairSmoothness
                                val exportHairShine = hairShine
                                val exportDetail = portraitDetail
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.Default) {
                                            val edited = applyFaceEffects(
                                                applyAdjustments(applyPreset(sourcePhoto, exportPreset), exportBrightness, exportSaturation, exportWarmth),
                                                exportFaces, exportFaceSettings
                                            )
                                            val withBackground = if (exportMask != null && exportBlur > 0f) applyPortraitBlur(edited, exportMask, exportBlur) else edited
                                            val finishedHair = if (exportHairMask != null) {
                                                applyHairFinish(
                                                    if (exportHairColor != null) applyHairColor(withBackground, exportHairMask, exportHairColor) else withBackground,
                                                    exportHairMask.categories, exportHairMask.width, exportHairMask.height, exportHairSmoothness, exportHairShine
                                                )
                                            } else withBackground
                                            applyDetailEnhancement(finishedHair, exportDetail)
                                        }
                                        val saved = withContext(Dispatchers.IO) { saveBitmap(context, result) }
                                        Toast.makeText(context, if (saved) "Фото сохранено в галерею" else "Не удалось сохранить фото", Toast.LENGTH_LONG).show()
                                    } catch (error: Exception) {
                                        Toast.makeText(context, "Не удалось обработать фото: ${error.localizedMessage ?: "ошибка"}", Toast.LENGTH_LONG).show()
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        Modifier.weight(1f),
                        enabled = original != null && !busy && !brushBusy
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
    settings: List<FaceEffectSettings>
): Bitmap {
    if (faces.isEmpty() || settings.none { it.smoothing > 0f || it.blush > 0f || it.lipstick > 0f || it.eyeBrightening > 0f }) return source
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val result = pixels.copyOf()

    faces.forEachIndexed { index, face ->
        val effect = settings.getOrNull(index) ?: FaceEffectSettings()
        val bounds = face.boundingBox
        val left = bounds.left.coerceIn(1, width - 2)
        val right = bounds.right.coerceIn(1, width - 2)
        val top = bounds.top.coerceIn(1, height - 2)
        val bottom = bounds.bottom.coerceIn(1, height - 2)
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f
        val rx = ((right - left) * 0.48f).coerceAtLeast(1f)
        val ry = ((bottom - top) * 0.48f).coerceAtLeast(1f)
        val smoothAmount = effect.smoothing.coerceIn(0f, 1f) * 0.48f
        val eyeAmount = effect.eyeBrightening.coerceIn(0f, 1f) * 0.28f

        if (smoothAmount > 0f || eyeAmount > 0f) {
            val eyePoints = listOf(
                com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE,
                com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE
            ).mapNotNull { face.getLandmark(it)?.position }
            val mouthPoints = listOf(
                com.google.mlkit.vision.face.FaceLandmark.MOUTH_LEFT,
                com.google.mlkit.vision.face.FaceLandmark.MOUTH_RIGHT
            ).mapNotNull { face.getLandmark(it)?.position }
            val eyeRadius2 = (rx * 0.13f) * (rx * 0.13f)
            val mouthRadius2 = (rx * 0.17f) * (rx * 0.17f)
            for (y in top..bottom) for (x in left..right) {
                val nx = (x - cx) / rx
                val ny = (y - cy) / ry
                if (nx * nx + ny * ny > 1f) continue
                val nearEye = eyePoints.any { (x - it.x) * (x - it.x) + (y - it.y) * (y - it.y) < eyeRadius2 }
                if (mouthPoints.any { (x - it.x) * (x - it.x) + (y - it.y) * (y - it.y) < mouthRadius2 }) continue
                var ar = 0; var ag = 0; var ab = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val color = pixels[(y + dy) * width + x + dx]
                    ar += android.graphics.Color.red(color)
                    ag += android.graphics.Color.green(color)
                    ab += android.graphics.Color.blue(color)
                }
                val original = pixels[y * width + x]
                var r = android.graphics.Color.red(original) * (1f - smoothAmount) + (ar / 9) * smoothAmount
                var g = android.graphics.Color.green(original) * (1f - smoothAmount) + (ag / 9) * smoothAmount
                var b = android.graphics.Color.blue(original) * (1f - smoothAmount) + (ab / 9) * smoothAmount
                if (nearEye && eyeAmount > 0f) {
                    r += (255f - r) * eyeAmount
                    g += (255f - g) * eyeAmount
                    b += (255f - b) * eyeAmount
                }
                result[y * width + x] = android.graphics.Color.rgb(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
            }
        }
    }

    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    output.setPixels(result, 0, width, 0, 0, width, height)
    if (settings.none { it.blush > 0f || it.lipstick > 0f }) return output
    val canvas = AndroidCanvas(output)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    faces.forEachIndexed { index, face ->
        val effect = settings.getOrNull(index) ?: FaceEffectSettings()
        val bounds = face.boundingBox
        if (effect.blush > 0f) {
            listOf(FaceContour.LEFT_CHEEK, FaceContour.RIGHT_CHEEK).forEach { type ->
                val points = face.getContour(type)?.points.orEmpty()
                if (points.isNotEmpty()) {
                    val x = points.map { it.x }.average().toFloat()
                    val y = points.map { it.y }.average().toFloat()
                    val radius = (bounds.width() * 0.105f).coerceAtLeast(8f)
                    val alpha = (effect.blush * 85f).toInt().coerceIn(0, 85)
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
        if (effect.lipstick > 0f) {
            val upper = face.getContour(FaceContour.UPPER_LIP_TOP)?.points.orEmpty()
            val lower = face.getContour(FaceContour.LOWER_LIP_BOTTOM)?.points.orEmpty()
            if (upper.size > 2 && lower.size > 2) {
                val path = Path().apply {
                    moveTo(upper.first().x, upper.first().y)
                    upper.drop(1).forEach { lineTo(it.x, it.y) }
                    lower.asReversed().forEach { lineTo(it.x, it.y) }
                    close()
                }
                paint.color = android.graphics.Color.argb((effect.lipstick * 145f).toInt().coerceIn(0, 145), 190, 38, 78)
                paint.style = Paint.Style.FILL
                canvas.drawPath(path, paint)
            }
        }
    }
    return output
}

@Composable
private fun FaceSelector(bitmap: Bitmap?, faces: List<Face>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    if (faces.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Text("КОГО РЕДАКТИРУЕМ", color = Color.LightGray, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = selectedIndex == -1, onClick = { onSelect(-1) }, label = { Text("Все лица") })
            faces.forEachIndexed { index, face ->
                val thumbnail = remember(bitmap, face) {
                    if (bitmap == null) null else {
                        val bounds = face.boundingBox
                        val left = bounds.left.coerceIn(0, bitmap.width - 1)
                        val top = bounds.top.coerceIn(0, bitmap.height - 1)
                        val right = bounds.right.coerceIn(left + 1, bitmap.width)
                        val bottom = bounds.bottom.coerceIn(top + 1, bitmap.height)
                        Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
                    }
                }
                FilterChip(
                    selected = selectedIndex == index,
                    onClick = { onSelect(index) },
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


private fun applyDetailEnhancement(source: Bitmap, amount: Float): Bitmap {
    val strength = amount.coerceIn(0f, 1f)
    if (strength <= 0.001f || source.width < 3 || source.height < 3) return source
    val width = source.width
    val height = source.height
    val input = IntArray(width * height)
    source.getPixels(input, 0, width, 0, 0, width, height)
    val output = input.copyOf()
    val mix = strength * 0.72f
    for (y in 1 until height - 1) {
        for (x in 1 until width - 1) {
            val i = y * width + x
            val center = input[i]
            val cR = android.graphics.Color.red(center)
            val cG = android.graphics.Color.green(center)
            val cB = android.graphics.Color.blue(center)
            var sumR = 0; var sumG = 0; var sumB = 0
            for (dy in -1..1) for (dx in -1..1) {
                val p = input[(y + dy) * width + x + dx]
                sumR += android.graphics.Color.red(p)
                sumG += android.graphics.Color.green(p)
                sumB += android.graphics.Color.blue(p)
            }
            val blurR = sumR / 9f
            val blurG = sumG / 9f
            val blurB = sumB / 9f
            val r = (cR + (cR - blurR) * mix).toInt().coerceIn(0, 255)
            val g = (cG + (cG - blurG) * mix).toInt().coerceIn(0, 255)
            val b = (cB + (cB - blurB) * mix).toInt().coerceIn(0, 255)
            output[i] = android.graphics.Color.rgb(r, g, b)
        }
    }
    return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888)
}

private fun applyHairColor(source: Bitmap, mask: HairMask, tint: Int): Bitmap {
    if (mask.width <= 0 || mask.height <= 0 || mask.categories.isEmpty()) return source
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val tintR = android.graphics.Color.red(tint).toFloat()
    val tintG = android.graphics.Color.green(tint).toFloat()
    val tintB = android.graphics.Color.blue(tint).toFloat()
    val tintLuma = (0.299f * tintR + 0.587f * tintG + 0.114f * tintB).coerceAtLeast(1f)
    val output = pixels.copyOf()
    for (y in 1 until height - 1) {
        val my = (y.toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
        for (x in 1 until width - 1) {
            val mx = (x.toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
            var hairVotes = 0
            for (dy in -1..1) for (dx in -1..1) {
                val sx = ((x + dx).toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
                val sy = ((y + dy).toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
                if ((mask.categories[sy * mask.width + sx].toInt() and 0xFF) == 1) hairVotes++
            }
            if (hairVotes < 4) continue
            val index = y * width + x
            val original = pixels[index]
            val r = android.graphics.Color.red(original).toFloat()
            val g = android.graphics.Color.green(original).toFloat()
            val b = android.graphics.Color.blue(original).toFloat()
            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            val scale = (luma / tintLuma).coerceIn(0.35f, 1.8f)
            val alpha = (hairVotes / 9f * 0.72f).coerceIn(0f, 0.72f)
            val nr = r * (1f - alpha) + (tintR * scale).coerceIn(0f, 255f) * alpha
            val ng = g * (1f - alpha) + (tintG * scale).coerceIn(0f, 255f) * alpha
            val nb = b * (1f - alpha) + (tintB * scale).coerceIn(0f, 255f) * alpha
            output[index] = android.graphics.Color.rgb(nr.toInt().coerceIn(0, 255), ng.toInt().coerceIn(0, 255), nb.toInt().coerceIn(0, 255))
        }
    }
    return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888)
}

private fun applyPortraitBlur(source: Bitmap, mask: PortraitMask, amount: Float): Bitmap {
    val strength = amount.coerceIn(0f, 1f)
    if (strength <= 0f || mask.width <= 0 || mask.height <= 0) return source
    val width = source.width
    val height = source.height
    val smallWidth = (width / 12).coerceAtLeast(1)
    val smallHeight = (height / 12).coerceAtLeast(1)
    val tiny = Bitmap.createScaledBitmap(source, smallWidth, smallHeight, true)
    val blurred = Bitmap.createScaledBitmap(tiny, width, height, true)
    if (tiny !== source && !tiny.isRecycled) tiny.recycle()
    val originalPixels = IntArray(width * height)
    val blurredPixels = IntArray(width * height)
    source.getPixels(originalPixels, 0, width, 0, 0, width, height)
    blurred.getPixels(blurredPixels, 0, width, 0, 0, width, height)
    val outputPixels = IntArray(width * height)
    for (y in 0 until height) {
        val my = (y.toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
        for (x in 0 until width) {
            val mx = (x.toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
            val confidence = mask.confidence[my * mask.width + mx].coerceIn(0f, 1f)
            val foreground = ((confidence - 0.32f) / 0.36f).coerceIn(0f, 1f)
            val blurMix = (1f - foreground) * strength
            val index = y * width + x
            val a = originalPixels[index]
            val b = blurredPixels[index]
            val red = (android.graphics.Color.red(a) * (1f - blurMix) + android.graphics.Color.red(b) * blurMix).toInt()
            val green = (android.graphics.Color.green(a) * (1f - blurMix) + android.graphics.Color.green(b) * blurMix).toInt()
            val blue = (android.graphics.Color.blue(a) * (1f - blurMix) + android.graphics.Color.blue(b) * blurMix).toInt()
            outputPixels[index] = android.graphics.Color.rgb(red.coerceIn(0, 255), green.coerceIn(0, 255), blue.coerceIn(0, 255))
        }
    }
    blurred.recycle()
    return Bitmap.createBitmap(outputPixels, width, height, Bitmap.Config.ARGB_8888)
}
                                onClick = {
                                    val photo = original
                                    if (photo != null && !hairBusy) {
                                        hairBusy = true
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.Default) {
                                                    val mpImage = BitmapImageBuilder(photo).build()
                                                    val segmentation = hairSegmenter.segment(mpImage)
                                                    val maskImage = segmentation.categoryMask().get()
                                                    val buffer = ByteBufferExtractor.extract(maskImage)
                                                    buffer.rewind()
                                                    val categories = ByteArray(buffer.remaining())
                                                    buffer.get(categories)
                                                    HairMask(categories, maskImage.width, maskImage.height)
                                                }
                                                hairMask = result
                                            } catch (error: Exception) {
                                                Toast.makeText(context, "Не удалось распознать волосы: ${error.localizedMessage ?: "ошибка модели"}", Toast.LENGTH_LONG).show()
                                            } finally { hairBusy = false }
                                        }
                                    }
                                },
                                enabled = original != null && !hairBusy
                            ) {
                                if (hairBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text("Распознать волосы")
                            }
                        } else {
                            Text("Выбери оттенок. Маска ограничивает окрашивание распознанными волосами.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                hairColors.forEach { (name, color) ->
                                    Column(Modifier.width(72.dp).clickable { selectedHairColor = color }, horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box(Modifier.size(48.dp).background(Color(color), CircleShape), contentAlignment = Alignment.Center) {
                                            if (selectedHairColor == color) Text("✓", color = Color(0xFF202536), fontWeight = FontWeight.Bold)
                                        }
                                        Text(name, color = Color(0xFF596276), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { selectedHairColor = null }) { Text("Оригинальный цвет") }
                                TextButton(onClick = { hairMask = null; selectedHairColor = null }) { Text("Сбросить маску") }
                            }
                        }
                    }
                    EditorTab.RETOUCH -> {
                        Text("УДАЛЕНИЕ МЕЛКИХ ДЕФЕКТОВ", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text("Проводи пальцем по прыщикам и небольшим пятнам на фото. Кисть берёт текстуру рядом и мягко перекрывает дефект.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                        AdjustmentSlider("Размер кисти", brushSize, 8f..64f) { brushSize = it }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = redoStack + listOf(manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = undoStack.isNotEmpty()) { Text("↶ Отменить") }
                            OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = undoStack + listOf((manualEdits ?: original!!).copy(Bitmap.Config.ARGB_8888, true)); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = redoStack.isNotEmpty()) { Text("↷ Повторить") }
                            TextButton(onClick = { manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }) { Text("Сброс") }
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
                        FaceSelector(original, detectedFaces, selectedFaceIndex) { selectedFaceIndex = it }
                        if (detectedFaces.isEmpty()) Text("Лицо пока не найдено. Выбери фотографию, где лица хорошо видны.", color = Color.LightGray)
                        AdjustmentSlider("Сглаживание кожи", activeSettings.smoothing, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(smoothing = value.coerceIn(0f, 1f)) }
                        }
                        Text(if (selectedFaceIndex == -1) "Настройка применяется ко всем найденным лицам." else "Настройка применяется только к лицу ${selectedFaceIndex + 1}.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    EditorTab.MAKEUP -> {
                        FaceSelector(original, detectedFaces, selectedFaceIndex) { selectedFaceIndex = it }
                        AdjustmentSlider("Румяна", activeSettings.blush, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(blush = value.coerceIn(0f, 1f)) }
                        }
                        AdjustmentSlider("Помада", activeSettings.lipstick, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(lipstick = value.coerceIn(0f, 1f)) }
                        }
                        AdjustmentSlider("Осветление глаз", activeSettings.eyeBrightening, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(eyeBrightening = value.coerceIn(0f, 1f)) }
                        }
                        Text(if (selectedFaceIndex == -1) "Макияж применяется ко всем лицам." else "Макияж применяется только к лицу ${selectedFaceIndex + 1}.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    EditorTab.FACE -> {
                        if (original != null) FaceDetectionPanel(original!!)
                        else Text("Сначала выбери фотографию", color = Color.LightGray)
                    }
                    EditorTab.SHAPE -> {
                        Text("КОРРЕКЦИЯ ФОРМЫ", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text("Деформация включается после отделения человека от фона. Это защищает окружающую сцену от случайного растягивания.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                        if (portraitMask == null) {
                            Button(
                                onClick = { original?.let { startPortraitSegmentation(it) } },
                                enabled = original != null && !segmentationBusy
                            ) {
                                if (segmentationBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text("Распознать человека для защиты фона")
                            }
                        } else {
                            Text("Маска человека активна. Фон защищён.", color = Color(0xFF39835C), style = MaterialTheme.typography.bodySmall)
                            AdjustmentSlider("Размер области", brushSize, 18f..110f) { brushSize = it }
                            AdjustmentSlider("Сила деформации", brushStrength, 0.1f..1f) { brushStrength = it }
                            TextButton(onClick = { portraitMask = null }) { Text("Сбросить маску защиты") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = redoStack + listOf(manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = undoStack.isNotEmpty()) { Text("↶ Отменить") }
                            OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = undoStack + listOf((manualEdits ?: original!!).copy(Bitmap.Config.ARGB_8888, true)); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = redoStack.isNotEmpty()) { Text("↷ Повторить") }
                            TextButton(onClick = { manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }) { Text("Сброс") }
                        }
                    }
                    EditorTab.AI -> {
                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("AI-ИНСТРУМЕНТЫ", color = Color(0xFFFFC46B), fontWeight = FontWeight.Bold)
                                Text("Детализация портрета", color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
                                AdjustmentSlider("Локальная резкость", portraitDetail, 0f..1f) { portraitDetail = it }
                                Text("Это классическое улучшение деталей, не генеративная нейросеть. Оно не меняет черты лица.", color = Color(0xFFFFD18A), style = MaterialTheme.typography.bodySmall)
                                Text("Портретная сегментация работает локально: модель отделяет человека от фона прямо на телефоне.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                Button(
                                    onClick = { original?.let { startPortraitSegmentation(it) } },
                                    enabled = original != null && !segmentationBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (segmentationBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    else Text(if (portraitMask == null) "Распознать человека и фон" else "Перераспознать фон")
                                }
                                if (portraitMask != null) {
                                    AdjustmentSlider("Сила размытия фона", backgroundBlur, 0f..1f) { backgroundBlur = it }
                                    OutlinedButton(onClick = { portraitMask = null }, modifier = Modifier.fillMaxWidth()) { Text("Сбросить сегментацию") }
                                }

                                Text("Обработка выполняется на устройстве. Интернет нужен только для первоначальной установки приложения.", color = Color(0xFF39835C), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            selected = Preset.ORIGINAL
                            brightness = 0f
                            saturation = 1f
                            warmth = 0f
                            faceSettings = List(detectedFaces.size) { FaceEffectSettings() }
                            selectedFaceIndex = -1
                            portraitMask = null
                            backgroundBlur = 0.65f
                            hairMask = null
                            selectedHairColor = null
                            hairSmoothness = 0f
                            hairShine = 0f
                            portraitDetail = 0f
                            manualEdits = null
                            livePreview = null
                            undoStack = emptyList()
                            redoStack = emptyList()
                            showOriginal = false
                        },
                        Modifier.weight(1f),
                        enabled = original != null && !busy && !brushBusy
                    ) { Text("Отменить всё") }
                    OutlinedButton(onClick = { picker.launch("image/*") }, Modifier.weight(1f), enabled = !busy && !brushBusy) { Text("Открыть фото") }
                    Button(
                        onClick = {
                            val photo = original
                            if (photo != null && !busy) {
                                busy = true
                                val sourcePhoto = manualEdits ?: photo
                                val exportPreset = selected
                                val exportBrightness = brightness
                                val exportSaturation = saturation
                                val exportWarmth = warmth
                                val exportFaces = detectedFaces
                                val exportFaceSettings = faceSettings
                                val exportMask = portraitMask
                                val exportBlur = backgroundBlur
                                val exportHairMask = hairMask
                                val exportHairColor = selectedHairColor
                                val exportHairSmoothness = hairSmoothness
                                val exportHairShine = hairShine
                                val exportDetail = portraitDetail
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.Default) {
                                            val edited = applyFaceEffects(
                                                applyAdjustments(applyPreset(sourcePhoto, exportPreset), exportBrightness, exportSaturation, exportWarmth),
                                                exportFaces, exportFaceSettings
                                            )
                                            val withBackground = if (exportMask != null && exportBlur > 0f) applyPortraitBlur(edited, exportMask, exportBlur) else edited
                                            val finishedHair = if (exportHairMask != null) {
                                                applyHairFinish(
                                                    if (exportHairColor != null) applyHairColor(withBackground, exportHairMask, exportHairColor) else withBackground,
                                                    exportHairMask.categories, exportHairMask.width, exportHairMask.height, exportHairSmoothness, exportHairShine
                                                )
                                            } else withBackground
                                            applyDetailEnhancement(finishedHair, exportDetail)
                                        }
                                        val saved = withContext(Dispatchers.IO) { saveBitmap(context, result) }
                                        Toast.makeText(context, if (saved) "Фото сохранено в галерею" else "Не удалось сохранить фото", Toast.LENGTH_LONG).show()
                                    } catch (error: Exception) {
                                        Toast.makeText(context, "Не удалось обработать фото: ${error.localizedMessage ?: "ошибка"}", Toast.LENGTH_LONG).show()
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        Modifier.weight(1f),
                        enabled = original != null && !busy && !brushBusy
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
    settings: List<FaceEffectSettings>
): Bitmap {
    if (faces.isEmpty() || settings.none { it.smoothing > 0f || it.blush > 0f || it.lipstick > 0f || it.eyeBrightening > 0f }) return source
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val result = pixels.copyOf()

    faces.forEachIndexed { index, face ->
        val effect = settings.getOrNull(index) ?: FaceEffectSettings()
        val bounds = face.boundingBox
        val left = bounds.left.coerceIn(1, width - 2)
        val right = bounds.right.coerceIn(1, width - 2)
        val top = bounds.top.coerceIn(1, height - 2)
        val bottom = bounds.bottom.coerceIn(1, height - 2)
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f
        val rx = ((right - left) * 0.48f).coerceAtLeast(1f)
        val ry = ((bottom - top) * 0.48f).coerceAtLeast(1f)
        val smoothAmount = effect.smoothing.coerceIn(0f, 1f) * 0.48f
        val eyeAmount = effect.eyeBrightening.coerceIn(0f, 1f) * 0.28f

        if (smoothAmount > 0f || eyeAmount > 0f) {
            val eyePoints = listOf(
                com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE,
                com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE
            ).mapNotNull { face.getLandmark(it)?.position }
            val mouthPoints = listOf(
                com.google.mlkit.vision.face.FaceLandmark.MOUTH_LEFT,
                com.google.mlkit.vision.face.FaceLandmark.MOUTH_RIGHT
            ).mapNotNull { face.getLandmark(it)?.position }
            val eyeRadius2 = (rx * 0.13f) * (rx * 0.13f)
            val mouthRadius2 = (rx * 0.17f) * (rx * 0.17f)
            for (y in top..bottom) for (x in left..right) {
                val nx = (x - cx) / rx
                val ny = (y - cy) / ry
                if (nx * nx + ny * ny > 1f) continue
                val nearEye = eyePoints.any { (x - it.x) * (x - it.x) + (y - it.y) * (y - it.y) < eyeRadius2 }
                if (mouthPoints.any { (x - it.x) * (x - it.x) + (y - it.y) * (y - it.y) < mouthRadius2 }) continue
                var ar = 0; var ag = 0; var ab = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val color = pixels[(y + dy) * width + x + dx]
                    ar += android.graphics.Color.red(color)
                    ag += android.graphics.Color.green(color)
                    ab += android.graphics.Color.blue(color)
                }
                val original = pixels[y * width + x]
                var r = android.graphics.Color.red(original) * (1f - smoothAmount) + (ar / 9) * smoothAmount
                var g = android.graphics.Color.green(original) * (1f - smoothAmount) + (ag / 9) * smoothAmount
                var b = android.graphics.Color.blue(original) * (1f - smoothAmount) + (ab / 9) * smoothAmount
                if (nearEye && eyeAmount > 0f) {
                    r += (255f - r) * eyeAmount
                    g += (255f - g) * eyeAmount
                    b += (255f - b) * eyeAmount
                }
                result[y * width + x] = android.graphics.Color.rgb(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
            }
        }
    }

    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    output.setPixels(result, 0, width, 0, 0, width, height)
    if (settings.none { it.blush > 0f || it.lipstick > 0f }) return output
    val canvas = AndroidCanvas(output)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    faces.forEachIndexed { index, face ->
        val effect = settings.getOrNull(index) ?: FaceEffectSettings()
        val bounds = face.boundingBox
        if (effect.blush > 0f) {
            listOf(FaceContour.LEFT_CHEEK, FaceContour.RIGHT_CHEEK).forEach { type ->
                val points = face.getContour(type)?.points.orEmpty()
                if (points.isNotEmpty()) {
                    val x = points.map { it.x }.average().toFloat()
                    val y = points.map { it.y }.average().toFloat()
                    val radius = (bounds.width() * 0.105f).coerceAtLeast(8f)
                    val alpha = (effect.blush * 85f).toInt().coerceIn(0, 85)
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
        if (effect.lipstick > 0f) {
            val upper = face.getContour(FaceContour.UPPER_LIP_TOP)?.points.orEmpty()
            val lower = face.getContour(FaceContour.LOWER_LIP_BOTTOM)?.points.orEmpty()
            if (upper.size > 2 && lower.size > 2) {
                val path = Path().apply {
                    moveTo(upper.first().x, upper.first().y)
                    upper.drop(1).forEach { lineTo(it.x, it.y) }
                    lower.asReversed().forEach { lineTo(it.x, it.y) }
                    close()
                }
                paint.color = android.graphics.Color.argb((effect.lipstick * 145f).toInt().coerceIn(0, 145), 190, 38, 78)
                paint.style = Paint.Style.FILL
                canvas.drawPath(path, paint)
            }
        }
    }
    return output
}

@Composable
private fun FaceSelector(bitmap: Bitmap?, faces: List<Face>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    if (faces.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Text("КОГО РЕДАКТИРУЕМ", color = Color.LightGray, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = selectedIndex == -1, onClick = { onSelect(-1) }, label = { Text("Все лица") })
            faces.forEachIndexed { index, face ->
                val thumbnail = remember(bitmap, face) {
                    if (bitmap == null) null else {
                        val bounds = face.boundingBox
                        val left = bounds.left.coerceIn(0, bitmap.width - 1)
                        val top = bounds.top.coerceIn(0, bitmap.height - 1)
                        val right = bounds.right.coerceIn(left + 1, bitmap.width)
                        val bottom = bounds.bottom.coerceIn(top + 1, bitmap.height)
                        Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
                    }
                }
                FilterChip(
                    selected = selectedIndex == index,
                    onClick = { onSelect(index) },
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

    val detector =                                onClick = { startHairSegmentation() },
= Modifier.fillMaxWidth().heightIn(max = 220.dp),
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


private fun applyDetailEnhancement(source: Bitmap, amount: Float): Bitmap {
    val strength = amount.coerceIn(0f, 1f)
    if (strength <= 0.001f || source.width < 3 || source.height < 3) return source
    val width = source.width
    val height = source.height
    val input = IntArray(width * height)
    source.getPixels(input, 0, width, 0, 0, width, height)
    val output = input.copyOf()
    val mix = strength * 0.72f
    for (y in 1 until height - 1) {
        for (x in 1 until width - 1) {
            val i = y * width + x
            val center = input[i]
            val cR = android.graphics.Color.red(center)
            val cG = android.graphics.Color.green(center)
            val cB = android.graphics.Color.blue(center)
            var sumR = 0; var sumG = 0; var sumB = 0
            for (dy in -1..1) for (dx in -1..1) {
                val p = input[(y + dy) * width + x + dx]
                sumR += android.graphics.Color.red(p)
                sumG += android.graphics.Color.green(p)
                sumB += android.graphics.Color.blue(p)
            }
            val blurR = sumR / 9f
            val blurG = sumG / 9f
            val blurB = sumB / 9f
            val r = (cR + (cR - blurR) * mix).toInt().coerceIn(0, 255)
            val g = (cG + (cG - blurG) * mix).toInt().coerceIn(0, 255)
            val b = (cB + (cB - blurB) * mix).toInt().coerceIn(0, 255)
            output[i] = android.graphics.Color.rgb(r, g, b)
        }
    }
    return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888)
}

private fun applyHairColor(source: Bitmap, mask: HairMask, tint: Int): Bitmap {
    if (mask.width <= 0 || mask.height <= 0 || mask.categories.isEmpty()) return source
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val tintR = android.graphics.Color.red(tint).toFloat()
    val tintG = android.graphics.Color.green(tint).toFloat()
    val tintB = android.graphics.Color.blue(tint).toFloat()
    val tintLuma = (0.299f * tintR + 0.587f * tintG + 0.114f * tintB).coerceAtLeast(1f)
    val output = pixels.copyOf()
    for (y in 1 until height - 1) {
        val my = (y.toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
        for (x in 1 until width - 1) {
            val mx = (x.toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
            var hairVotes = 0
            for (dy in -1..1) for (dx in -1..1) {
                val sx = ((x + dx).toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
                val sy = ((y + dy).toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
                if ((mask.categories[sy * mask.width + sx].toInt() and 0xFF) == 1) hairVotes++
            }
            if (hairVotes < 4) continue
            val index = y * width + x
            val original = pixels[index]
            val r = android.graphics.Color.red(original).toFloat()
            val g = android.graphics.Color.green(original).toFloat()
            val b = android.graphics.Color.blue(original).toFloat()
            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            val scale = (luma / tintLuma).coerceIn(0.35f, 1.8f)
            val alpha = (hairVotes / 9f * 0.72f).coerceIn(0f, 0.72f)
            val nr = r * (1f - alpha) + (tintR * scale).coerceIn(0f, 255f) * alpha
            val ng = g * (1f - alpha) + (tintG * scale).coerceIn(0f, 255f) * alpha
            val nb = b * (1f - alpha) + (tintB * scale).coerceIn(0f, 255f) * alpha
            output[index] = android.graphics.Color.rgb(nr.toInt().coerceIn(0, 255), ng.toInt().coerceIn(0, 255), nb.toInt().coerceIn(0, 255))
        }
    }
    return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888)
}

private fun applyPortraitBlur(source: Bitmap, mask: PortraitMask, amount: Float): Bitmap {
    val strength = amount.coerceIn(0f, 1f)
    if (strength <= 0f || mask.width <= 0 || mask.height <= 0) return source
    val width = source.width
    val height = source.height
    val smallWidth = (width / 12).coerceAtLeast(1)
    val smallHeight = (height / 12).coerceAtLeast(1)
    val tiny = Bitmap.createScaledBitmap(source, smallWidth, smallHeight, true)
    val blurred = Bitmap.createScaledBitmap(tiny, width, height, true)
    if (tiny !== source && !tiny.isRecycled) tiny.recycle()
    val originalPixels = IntArray(width * height)
    val blurredPixels = IntArray(width * height)
    source.getPixels(originalPixels, 0, width, 0, 0, width, height)
    blurred.getPixels(blurredPixels, 0, width, 0, 0, width, height)
    val outputPixels = IntArray(width * height)
    for (y in 0 until height) {
        val my = (y.toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
        for (x in 0 until width) {
            val mx = (x.toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
            val confidence = mask.confidence[my * mask.width + mx].coerceIn(0f, 1f)
            val foreground = ((confidence - 0.32f) / 0.36f).coerceIn(0f, 1f)
            val blurMix = (1f - foreground) * strength
            val index = y * width + x
            val a = originalPixels[index]
            val b = blurredPixels[index]
            val red = (android.graphics.Color.red(a) * (1f - blurMix) + android.graphics.Color.red(b) * blurMix).toInt()
            val green = (android.graphics.Color.green(a) * (1f - blurMix) + android.graphics.Color.green(b) * blurMix).toInt()
            val blue = (android.graphics.Color.blue(a) * (1f - blurMix) + android.graphics.Color.blue(b) * blurMix).toInt()
            outputPixels[index] = android.graphics.Color.rgb(red.coerceIn(0, 255), green.coerceIn(0, 255), blue.coerceIn(0, 255))
        }
    }
    blurred.recycle()
    return Bitmap.createBitmap(outputPixels, width, height, Bitmap.Config.ARGB_8888)
}
                                onClick = {
                                    val photo = original
                                    if (photo != null && !hairBusy) {
                                        hairBusy = true
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.Default) {
                                                    val mpImage = BitmapImageBuilder(photo).build()
                                                    val segmentation = hairSegmenter.segment(mpImage)
                                                    val maskImage = segmentation.categoryMask().get()
                                                    val buffer = ByteBufferExtractor.extract(maskImage)
                                                    buffer.rewind()
                                                    val categories = ByteArray(buffer.remaining())
                                                    buffer.get(categories)
                                                    HairMask(categories, maskImage.width, maskImage.height)
                                                }
                                                hairMask = result
                                                if (selectedHairColor == null) selectedHairColor = hairColors.first().second
                                            } catch (error: Exception) {
                                                Toast.makeText(context, "Не удалось распознать волосы: ${error.localizedMessage ?: "ошибка модели"}", Toast.LENGTH_LONG).show()
                                            } finally { hairBusy = false }
                                        }
                                    }
                                },
                                enabled = original != null && !hairBusy
                            ) {
                                if (hairBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text("Распознать волосы")
                            }
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                HairTool.entries.forEach { tool ->
                                    Card(
                                        modifier = Modifier.width(94.dp).height(76.dp).clickable { selectedHairTool = tool },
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
                                    Text("Проведи по корням и слегка потяни наружу. Деформация ограничена маской волос.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                    AdjustmentSlider("Сила объёма", brushStrength, 0.10f..0.75f) { brushStrength = it }
                                    AdjustmentSlider("Размер области", brushSize, 12f..72f) { brushSize = it }
                                }
                                HairTool.FLYAWAYS -> {
                                    Text("Проводи кистью по отдельным торчащим волоскам. Инструмент заменяет их текстурой рядом; лучше работать короткими штрихами.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                    AdjustmentSlider("Размер кисти", brushSize, 5f..28f) { brushSize = it }
                                }
                                HairTool.POLISH -> {
                                    Text("Мягко сглаживает мелкую пушистость внутри распознанной области волос.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                    AdjustmentSlider("Приглаживание", hairSmoothness, 0f..1f) { hairSmoothness = it }
                                }
                                HairTool.SHINE -> {
                                    Text("Добавляет деликатное осветление естественных бликов на волосах.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                                    AdjustmentSlider("Блеск", hairShine, 0f..1f) { hairShine = it }
                                }
                            }
                            Text("Окрашивание вынесено в отдельный раздел, чтобы инструменты формы и цвета не смешивались.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = { tab = EditorTab.HAIR_COLOR }) { Text("Перейти к цвету волос") }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = redoStack + listOf(manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = undoStack.isNotEmpty()) { Text("↶ Отменить") }
                                OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = undoStack + listOf((manualEdits ?: original!!).copy(Bitmap.Config.ARGB_8888, true)); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = redoStack.isNotEmpty()) { Text("↷ Повторить") }
                                TextButton(onClick = { hairSmoothness = 0f; hairShine = 0f; manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }) { Text("Сброс") }
                            }
                            Text("Цвет, объём, приглаживание и ретушь отдельных волосков работают по распознанной области или кисти. Новая форма причёски не подменяется фальшивым эффектом.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    EditorTab.HAIR_COLOR -> {
                        Text("ЦВЕТ ВОЛОС", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        if (hairMask == null) {
                            Text("Сначала отделим волосы от фона, чтобы окрашивание не затронуло лицо и одежду.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            Button(
                                onClick = {
                                    val photo = original
                                    if (photo != null && !hairBusy) {
                                        hairBusy = true
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.Default) {
                                                    val mpImage = BitmapImageBuilder(photo).build()
                                                    val segmentation = hairSegmenter.segment(mpImage)
                                                    val maskImage = segmentation.categoryMask().get()
                                                    val buffer = ByteBufferExtractor.extract(maskImage)
                                                    buffer.rewind()
                                                    val categories = ByteArray(buffer.remaining())
                                                    buffer.get(categories)
                                                    HairMask(categories, maskImage.width, maskImage.height)
                                                }
                                                hairMask = result
                                            } catch (error: Exception) {
                                                Toast.makeText(context, "Не удалось распознать волосы: ${error.localizedMessage ?: "ошибка модели"}", Toast.LENGTH_LONG).show()
                                            } finally { hairBusy = false }
                                        }
                                    }
                                },
                                enabled = original != null && !hairBusy
                            ) {
                                if (hairBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text("Распознать волосы")
                            }
                        } else {
                            Text("Выбери оттенок. Маска ограничивает окрашивание распознанными волосами.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                hairColors.forEach { (name, color) ->
                                    Column(Modifier.width(72.dp).clickable { selectedHairColor = color }, horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box(Modifier.size(48.dp).background(Color(color), CircleShape), contentAlignment = Alignment.Center) {
                                            if (selectedHairColor == color) Text("✓", color = Color(0xFF202536), fontWeight = FontWeight.Bold)
                                        }
                                        Text(name, color = Color(0xFF596276), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { selectedHairColor = null }) { Text("Оригинальный цвет") }
                                TextButton(onClick = { hairMask = null; selectedHairColor = null }) { Text("Сбросить маску") }
                            }
                        }
                    }
                    EditorTab.RETOUCH -> {
                        Text("УДАЛЕНИЕ МЕЛКИХ ДЕФЕКТОВ", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text("Проводи пальцем по прыщикам и небольшим пятнам на фото. Кисть берёт текстуру рядом и мягко перекрывает дефект.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                        AdjustmentSlider("Размер кисти", brushSize, 8f..64f) { brushSize = it }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = redoStack + listOf(manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = undoStack.isNotEmpty()) { Text("↶ Отменить") }
                            OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = undoStack + listOf((manualEdits ?: original!!).copy(Bitmap.Config.ARGB_8888, true)); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = redoStack.isNotEmpty()) { Text("↷ Повторить") }
                            TextButton(onClick = { manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }) { Text("Сброс") }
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
                        FaceSelector(original, detectedFaces, selectedFaceIndex) { selectedFaceIndex = it }
                        if (detectedFaces.isEmpty()) Text("Лицо пока не найдено. Выбери фотографию, где лица хорошо видны.", color = Color.LightGray)
                        AdjustmentSlider("Сглаживание кожи", activeSettings.smoothing, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(smoothing = value.coerceIn(0f, 1f)) }
                        }
                        Text(if (selectedFaceIndex == -1) "Настройка применяется ко всем найденным лицам." else "Настройка применяется только к лицу ${selectedFaceIndex + 1}.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    EditorTab.MAKEUP -> {
                        FaceSelector(original, detectedFaces, selectedFaceIndex) { selectedFaceIndex = it }
                        AdjustmentSlider("Румяна", activeSettings.blush, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(blush = value.coerceIn(0f, 1f)) }
                        }
                        AdjustmentSlider("Помада", activeSettings.lipstick, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(lipstick = value.coerceIn(0f, 1f)) }
                        }
                        AdjustmentSlider("Осветление глаз", activeSettings.eyeBrightening, 0f..1f) { value ->
                            updateFaceSetting { settings -> settings.copy(eyeBrightening = value.coerceIn(0f, 1f)) }
                        }
                        Text(if (selectedFaceIndex == -1) "Макияж применяется ко всем лицам." else "Макияж применяется только к лицу ${selectedFaceIndex + 1}.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    EditorTab.FACE -> {
                        if (original != null) FaceDetectionPanel(original!!)
                        else Text("Сначала выбери фотографию", color = Color.LightGray)
                    }
                    EditorTab.SHAPE -> {
                        Text("КОРРЕКЦИЯ ФОРМЫ", Modifier.fillMaxWidth(), color = Color(0xFF687386), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text("Деформация включается после отделения человека от фона. Это защищает окружающую сцену от случайного растягивания.", color = Color(0xFF687386), style = MaterialTheme.typography.bodySmall)
                        if (portraitMask == null) {
                            Button(
                                onClick = { original?.let { startPortraitSegmentation(it) } },
                                enabled = original != null && !segmentationBusy
                            ) {
                                if (segmentationBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text("Распознать человека для защиты фона")
                            }
                        } else {
                            Text("Маска человека активна. Фон защищён.", color = Color(0xFF39835C), style = MaterialTheme.typography.bodySmall)
                            AdjustmentSlider("Размер области", brushSize, 18f..110f) { brushSize = it }
                            AdjustmentSlider("Сила деформации", brushStrength, 0.1f..1f) { brushStrength = it }
                            TextButton(onClick = { portraitMask = null }) { Text("Сбросить маску защиты") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { if (undoStack.isNotEmpty() && manualEdits != null) { redoStack = redoStack + listOf(manualEdits!!); manualEdits = undoStack.last(); undoStack = undoStack.dropLast(1) } }, enabled = undoStack.isNotEmpty()) { Text("↶ Отменить") }
                            OutlinedButton(onClick = { if (redoStack.isNotEmpty()) { undoStack = undoStack + listOf((manualEdits ?: original!!).copy(Bitmap.Config.ARGB_8888, true)); manualEdits = redoStack.last(); redoStack = redoStack.dropLast(1) } }, enabled = redoStack.isNotEmpty()) { Text("↷ Повторить") }
                            TextButton(onClick = { manualEdits = null; undoStack = emptyList(); redoStack = emptyList() }) { Text("Сброс") }
                        }
                    }
                    EditorTab.AI -> {
                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("AI-ИНСТРУМЕНТЫ", color = Color(0xFFFFC46B), fontWeight = FontWeight.Bold)
                                Text("Детализация портрета", color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
                                AdjustmentSlider("Локальная резкость", portraitDetail, 0f..1f) { portraitDetail = it }
                                Text("Это классическое улучшение деталей, не генеративная нейросеть. Оно не меняет черты лица.", color = Color(0xFFFFD18A), style = MaterialTheme.typography.bodySmall)
                                Text("Портретная сегментация работает локально: модель отделяет человека от фона прямо на телефоне.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                Button(
                                    onClick = { original?.let { startPortraitSegmentation(it) } },
                                    enabled = original != null && !segmentationBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (segmentationBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    else Text(if (portraitMask == null) "Распознать человека и фон" else "Перераспознать фон")
                                }
                                if (portraitMask != null) {
                                    AdjustmentSlider("Сила размытия фона", backgroundBlur, 0f..1f) { backgroundBlur = it }
                                    OutlinedButton(onClick = { portraitMask = null }, modifier = Modifier.fillMaxWidth()) { Text("Сбросить сегментацию") }
                                }

                                Text("Обработка выполняется на устройстве. Интернет нужен только для первоначальной установки приложения.", color = Color(0xFF39835C), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            selected = Preset.ORIGINAL
                            brightness = 0f
                            saturation = 1f
                            warmth = 0f
                            faceSettings = List(detectedFaces.size) { FaceEffectSettings() }
                            selectedFaceIndex = -1
                            portraitMask = null
                            backgroundBlur = 0.65f
                            hairMask = null
                            selectedHairColor = null
                            hairSmoothness = 0f
                            hairShine = 0f
                            portraitDetail = 0f
                            manualEdits = null
                            livePreview = null
                            undoStack = emptyList()
                            redoStack = emptyList()
                            showOriginal = false
                        },
                        Modifier.weight(1f),
                        enabled = original != null && !busy && !brushBusy
                    ) { Text("Отменить всё") }
                    OutlinedButton(onClick = { picker.launch("image/*") }, Modifier.weight(1f), enabled = !busy && !brushBusy) { Text("Открыть фото") }
                    Button(
                        onClick = {
                            val photo = original
                            if (photo != null && !busy) {
                                busy = true
                                val sourcePhoto = manualEdits ?: photo
                                val exportPreset = selected
                                val exportBrightness = brightness
                                val exportSaturation = saturation
                                val exportWarmth = warmth
                                val exportFaces = detectedFaces
                                val exportFaceSettings = faceSettings
                                val exportMask = portraitMask
                                val exportBlur = backgroundBlur
                                val exportHairMask = hairMask
                                val exportHairColor = selectedHairColor
                                val exportHairSmoothness = hairSmoothness
                                val exportHairShine = hairShine
                                val exportDetail = portraitDetail
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.Default) {
                                            val edited = applyFaceEffects(
                                                applyAdjustments(applyPreset(sourcePhoto, exportPreset), exportBrightness, exportSaturation, exportWarmth),
                                                exportFaces, exportFaceSettings
                                            )
                                            val withBackground = if (exportMask != null && exportBlur > 0f) applyPortraitBlur(edited, exportMask, exportBlur) else edited
                                            val finishedHair = if (exportHairMask != null) {
                                                applyHairFinish(
                                                    if (exportHairColor != null) applyHairColor(withBackground, exportHairMask, exportHairColor) else withBackground,
                                                    exportHairMask.categories, exportHairMask.width, exportHairMask.height, exportHairSmoothness, exportHairShine
                                                )
                                            } else withBackground
                                            applyDetailEnhancement(finishedHair, exportDetail)
                                        }
                                        val saved = withContext(Dispatchers.IO) { saveBitmap(context, result) }
                                        Toast.makeText(context, if (saved) "Фото сохранено в галерею" else "Не удалось сохранить фото", Toast.LENGTH_LONG).show()
                                    } catch (error: Exception) {
                                        Toast.makeText(context, "Не удалось обработать фото: ${error.localizedMessage ?: "ошибка"}", Toast.LENGTH_LONG).show()
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        Modifier.weight(1f),
                        enabled = original != null && !busy && !brushBusy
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
    settings: List<FaceEffectSettings>
): Bitmap {
    if (faces.isEmpty() || settings.none { it.smoothing > 0f || it.blush > 0f || it.lipstick > 0f || it.eyeBrightening > 0f }) return source
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val result = pixels.copyOf()

    faces.forEachIndexed { index, face ->
        val effect = settings.getOrNull(index) ?: FaceEffectSettings()
        val bounds = face.boundingBox
        val left = bounds.left.coerceIn(1, width - 2)
        val right = bounds.right.coerceIn(1, width - 2)
        val top = bounds.top.coerceIn(1, height - 2)
        val bottom = bounds.bottom.coerceIn(1, height - 2)
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f
        val rx = ((right - left) * 0.48f).coerceAtLeast(1f)
        val ry = ((bottom - top) * 0.48f).coerceAtLeast(1f)
        val smoothAmount = effect.smoothing.coerceIn(0f, 1f) * 0.48f
        val eyeAmount = effect.eyeBrightening.coerceIn(0f, 1f) * 0.28f

        if (smoothAmount > 0f || eyeAmount > 0f) {
            val eyePoints = listOf(
                com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE,
                com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE
            ).mapNotNull { face.getLandmark(it)?.position }
            val mouthPoints = listOf(
                com.google.mlkit.vision.face.FaceLandmark.MOUTH_LEFT,
                com.google.mlkit.vision.face.FaceLandmark.MOUTH_RIGHT
            ).mapNotNull { face.getLandmark(it)?.position }
            val eyeRadius2 = (rx * 0.13f) * (rx * 0.13f)
            val mouthRadius2 = (rx * 0.17f) * (rx * 0.17f)
            for (y in top..bottom) for (x in left..right) {
                val nx = (x - cx) / rx
                val ny = (y - cy) / ry
                if (nx * nx + ny * ny > 1f) continue
                val nearEye = eyePoints.any { (x - it.x) * (x - it.x) + (y - it.y) * (y - it.y) < eyeRadius2 }
                if (mouthPoints.any { (x - it.x) * (x - it.x) + (y - it.y) * (y - it.y) < mouthRadius2 }) continue
                var ar = 0; var ag = 0; var ab = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val color = pixels[(y + dy) * width + x + dx]
                    ar += android.graphics.Color.red(color)
                    ag += android.graphics.Color.green(color)
                    ab += android.graphics.Color.blue(color)
                }
                val original = pixels[y * width + x]
                var r = android.graphics.Color.red(original) * (1f - smoothAmount) + (ar / 9) * smoothAmount
                var g = android.graphics.Color.green(original) * (1f - smoothAmount) + (ag / 9) * smoothAmount
                var b = android.graphics.Color.blue(original) * (1f - smoothAmount) + (ab / 9) * smoothAmount
                if (nearEye && eyeAmount > 0f) {
                    r += (255f - r) * eyeAmount
                    g += (255f - g) * eyeAmount
                    b += (255f - b) * eyeAmount
                }
                result[y * width + x] = android.graphics.Color.rgb(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
            }
        }
    }

    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    output.setPixels(result, 0, width, 0, 0, width, height)
    if (settings.none { it.blush > 0f || it.lipstick > 0f }) return output
    val canvas = AndroidCanvas(output)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    faces.forEachIndexed { index, face ->
        val effect = settings.getOrNull(index) ?: FaceEffectSettings()
        val bounds = face.boundingBox
        if (effect.blush > 0f) {
            listOf(FaceContour.LEFT_CHEEK, FaceContour.RIGHT_CHEEK).forEach { type ->
                val points = face.getContour(type)?.points.orEmpty()
                if (points.isNotEmpty()) {
                    val x = points.map { it.x }.average().toFloat()
                    val y = points.map { it.y }.average().toFloat()
                    val radius = (bounds.width() * 0.105f).coerceAtLeast(8f)
                    val alpha = (effect.blush * 85f).toInt().coerceIn(0, 85)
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
        if (effect.lipstick > 0f) {
            val upper = face.getContour(FaceContour.UPPER_LIP_TOP)?.points.orEmpty()
            val lower = face.getContour(FaceContour.LOWER_LIP_BOTTOM)?.points.orEmpty()
            if (upper.size > 2 && lower.size > 2) {
                val path = Path().apply {
                    moveTo(upper.first().x, upper.first().y)
                    upper.drop(1).forEach { lineTo(it.x, it.y) }
                    lower.asReversed().forEach { lineTo(it.x, it.y) }
                    close()
                }
                paint.color = android.graphics.Color.argb((effect.lipstick * 145f).toInt().coerceIn(0, 145), 190, 38, 78)
                paint.style = Paint.Style.FILL
                canvas.drawPath(path, paint)
            }
        }
    }
    return output
}

@Composable
private fun FaceSelector(bitmap: Bitmap?, faces: List<Face>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    if (faces.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Text("КОГО РЕДАКТИРУЕМ", color = Color.LightGray, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = selectedIndex == -1, onClick = { onSelect(-1) }, label = { Text("Все лица") })
            faces.forEachIndexed { index, face ->
                val thumbnail = remember(bitmap, face) {
                    if (bitmap == null) null else {
                        val bounds = face.boundingBox
                        val left = bounds.left.coerceIn(0, bitmap.width - 1)
                        val top = bounds.top.coerceIn(0, bitmap.height - 1)
                        val right = bounds.right.coerceIn(left + 1, bitmap.width)
                        val bottom = bounds.bottom.coerceIn(top + 1, bitmap.height)
                        Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
                    }
                }
                FilterChip(
                    selected = selectedIndex == index,
                    onClick = { onSelect(index) },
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


private fun applyDetailEnhancement(source: Bitmap, amount: Float): Bitmap {
    val strength = amount.coerceIn(0f, 1f)
    if (strength <= 0.001f || source.width < 3 || source.height < 3) return source
    val width = source.width
    val height = source.height
    val input = IntArray(width * height)
    source.getPixels(input, 0, width, 0, 0, width, height)
    val output = input.copyOf()
    val mix = strength * 0.72f
    for (y in 1 until height - 1) {
        for (x in 1 until width - 1) {
            val i = y * width + x
            val center = input[i]
            val cR = android.graphics.Color.red(center)
            val cG = android.graphics.Color.green(center)
            val cB = android.graphics.Color.blue(center)
            var sumR = 0; var sumG = 0; var sumB = 0
            for (dy in -1..1) for (dx in -1..1) {
                val p = input[(y + dy) * width + x + dx]
                sumR += android.graphics.Color.red(p)
                sumG += android.graphics.Color.green(p)
                sumB += android.graphics.Color.blue(p)
            }
            val blurR = sumR / 9f
            val blurG = sumG / 9f
            val blurB = sumB / 9f
            val r = (cR + (cR - blurR) * mix).toInt().coerceIn(0, 255)
            val g = (cG + (cG - blurG) * mix).toInt().coerceIn(0, 255)
            val b = (cB + (cB - blurB) * mix).toInt().coerceIn(0, 255)
            output[i] = android.graphics.Color.rgb(r, g, b)
        }
    }
    return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888)
}

private fun applyHairColor(source: Bitmap, mask: HairMask, tint: Int): Bitmap {
    if (mask.width <= 0 || mask.height <= 0 || mask.categories.isEmpty()) return source
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val tintR = android.graphics.Color.red(tint).toFloat()
    val tintG = android.graphics.Color.green(tint).toFloat()
    val tintB = android.graphics.Color.blue(tint).toFloat()
    val tintLuma = (0.299f * tintR + 0.587f * tintG + 0.114f * tintB).coerceAtLeast(1f)
    val output = pixels.copyOf()
    for (y in 1 until height - 1) {
        val my = (y.toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
        for (x in 1 until width - 1) {
            val mx = (x.toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
            var hairVotes = 0
            for (dy in -1..1) for (dx in -1..1) {
                val sx = ((x + dx).toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
                val sy = ((y + dy).toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
                if ((mask.categories[sy * mask.width + sx].toInt() and 0xFF) == 1) hairVotes++
            }
            if (hairVotes < 4) continue
            val index = y * width + x
            val original = pixels[index]
            val r = android.graphics.Color.red(original).toFloat()
            val g = android.graphics.Color.green(original).toFloat()
            val b = android.graphics.Color.blue(original).toFloat()
            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            val scale = (luma / tintLuma).coerceIn(0.35f, 1.8f)
            val alpha = (hairVotes / 9f * 0.72f).coerceIn(0f, 0.72f)
            val nr = r * (1f - alpha) + (tintR * scale).coerceIn(0f, 255f) * alpha
            val ng = g * (1f - alpha) + (tintG * scale).coerceIn(0f, 255f) * alpha
            val nb = b * (1f - alpha) + (tintB * scale).coerceIn(0f, 255f) * alpha
            output[index] = android.graphics.Color.rgb(nr.toInt().coerceIn(0, 255), ng.toInt().coerceIn(0, 255), nb.toInt().coerceIn(0, 255))
        }
    }
    return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888)
}

private fun applyPortraitBlur(source: Bitmap, mask: PortraitMask, amount: Float): Bitmap {
    val strength = amount.coerceIn(0f, 1f)
    if (strength <= 0f || mask.width <= 0 || mask.height <= 0) return source
    val width = source.width
    val height = source.height
    val smallWidth = (width / 12).coerceAtLeast(1)
    val smallHeight = (height / 12).coerceAtLeast(1)
    val tiny = Bitmap.createScaledBitmap(source, smallWidth, smallHeight, true)
    val blurred = Bitmap.createScaledBitmap(tiny, width, height, true)
    if (tiny !== source && !tiny.isRecycled) tiny.recycle()
    val originalPixels = IntArray(width * height)
    val blurredPixels = IntArray(width * height)
    source.getPixels(originalPixels, 0, width, 0, 0, width, height)
    blurred.getPixels(blurredPixels, 0, width, 0, 0, width, height)
    val outputPixels = IntArray(width * height)
    for (y in 0 until height) {
        val my = (y.toFloat() / height * mask.height).toInt().coerceIn(0, mask.height - 1)
        for (x in 0 until width) {
            val mx = (x.toFloat() / width * mask.width).toInt().coerceIn(0, mask.width - 1)
            val confidence = mask.confidence[my * mask.width + mx].coerceIn(0f, 1f)
            val foreground = ((confidence - 0.32f) / 0.36f).coerceIn(0f, 1f)
            val blurMix = (1f - foreground) * strength
            val index = y * width + x
            val a = originalPixels[index]
            val b = blurredPixels[index]
            val red = (android.graphics.Color.red(a) * (1f - blurMix) + android.graphics.Color.red(b) * blurMix).toInt()
            val green = (android.graphics.Color.green(a) * (1f - blurMix) + android.graphics.Color.green(b) * blurMix).toInt()
            val blue = (android.graphics.Color.blue(a) * (1f - blurMix) + android.graphics.Color.blue(b) * blurMix).toInt()
            outputPixels[index] = android.graphics.Color.rgb(red.coerceIn(0, 255), green.coerceIn(0, 255), blue.coerceIn(0, 255))
        }
    }
    blurred.recycle()
    return Bitmap.createBitmap(outputPixels, width, height, Bitmap.Config.ARGB_8888)
}

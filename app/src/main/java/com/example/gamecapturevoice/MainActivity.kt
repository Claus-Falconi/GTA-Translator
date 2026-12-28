package com.example.gamecapturevoice

import android.graphics.Bitmap
import android.speech.tts.TextToSpeech
import android.view.TextureView
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.net.URL
import com.mikimn.droiduvc.compose.*
import kotlinx.coroutines.*
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF75A7FF),
                    background = Color(0xFF0D1219),
                    surface = Color(0xFF171F2B)
                )
            ) { CaptureScreen() }
        }
    }
}

@Composable
private fun CaptureScreen() {
    val devices by rememberUvcDevices()
    var selectedDeviceId by remember { mutableStateOf<String?>(null) }
    var previewView by remember { mutableStateOf<TextureView?>(null) }
    var reading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Подключи карту захвата") }
    var sourceText by remember { mutableStateOf("") }
    var translatedText by remember { mutableStateOf("") }
    var speechMode by remember { mutableStateOf("Последняя фраза") }
    var selectingArea by remember { mutableStateOf(false) }
    var selectionRect by remember { mutableStateOf(Rect(0.05f, 0.70f, 0.95f, 0.98f)) }
    var dragStart by remember { mutableStateOf(Offset.Zero) }
    val subtitleHistory = remember { mutableStateListOf<String>() }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var ocrConfidence by remember { mutableStateOf(0) }
    val currentSpeechMode by rememberUpdatedState(speechMode)
    val currentSelectionRect by rememberUpdatedState(selectionRect)
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", 0) }
    var speechRate by remember { mutableStateOf(prefs.getFloat("rate", 1.3f)) }
    var whiteFilter by remember { mutableStateOf(prefs.getBoolean("white", true)) }
    var stopOnHide by remember { mutableStateOf(prefs.getBoolean("stopOnHide", false)) }
    val currentWhiteFilter by rememberUpdatedState(whiteFilter)
    val currentStopOnHide by rememberUpdatedState(stopOnHide)
    val hostView = androidx.compose.ui.platform.LocalView.current
    SideEffect { hostView.keepScreenOn = reading }

    DisposableEffect(context) {
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { result ->
            if (result == TextToSpeech.SUCCESS) {
                val languageResult = engine.setLanguage(Locale("ru", "RU"))
                if (languageResult >= TextToSpeech.LANG_AVAILABLE) {
                    ttsReady = true
                    status = "Русский голос готов"
                } else {
                    ttsReady = false
                    status = "Русский голос недоступен. Установи русский голос в настройках TTS телефона."
                }
            } else {
                ttsReady = false
                status = "Не удалось запустить синтез речи"
            }
        }
        tts = engine
        onDispose {
            engine.stop()
            engine.shutdown()
            tts = null
            ttsReady = false
        }
    }
    LaunchedEffect(speechRate, ttsReady) { if (ttsReady) tts?.setSpeechRate(speechRate) }

    val device = devices.firstOrNull { it.deviceId.toString() == selectedDeviceId }
        ?: devices.firstOrNull()

    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0D1219))
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("🎮 Game Capture Voice", style = MaterialTheme.typography.headlineSmall, color = Color.White)
        Text("Распознавание русских субтитров и озвучка", color = Color(0xFFAFBED0))

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF171F2B))) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text("Подключённые UVC-устройства", color = Color.White)
                Spacer(Modifier.height(8.dp))
                if (devices.isEmpty()) {
                    Text("Карта не обнаружена. Подключи её через USB-C OTG.", color = Color(0xFFFFD27A))
                } else {
                    devices.forEach { usbDevice ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = device?.deviceId == usbDevice.deviceId,
                                onClick = { selectedDeviceId = usbDevice.deviceId.toString() }
                            )
                            Column(Modifier.weight(1f)) {
                                Text(usbDevice.productName ?: "USB UVC Capture", color = Color.White)
                                Text("VID ${usbDevice.vendorId} · PID ${usbDevice.productId}", color = Color(0xFFAFBED0), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }

        if (device != null) {
            val permission = rememberUsbPermission(device)
            if (!permission.granted) {
                Button(onClick = permission.request, modifier = Modifier.fillMaxWidth()) {
                    Text("Разрешить доступ к карте")
                }
            } else {
                when (val cameraState = rememberUvcCamera(device)) {
                    UvcCameraState.Opening -> {
                        CircularProgressIndicator()
                        Text("Открываю карту захвата…", color = Color.White)
                    }
                    is UvcCameraState.Failed -> Text("Ошибка UVC: ${cameraState.message}", color = Color(0xFFFF8A80))
                    is UvcCameraState.Ready -> {
                        Text("Видеопоток карты захвата", color = Color.White)
                        if (cameraState.modes.isEmpty()) {
                            Text("Нет поддерживаемых режимов видео.", color = Color(0xFFFF8A80))
                        } else {
                            BoxWithConstraints(
                                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                            ) {
                                UvcCameraPreview(
                                    camera = cameraState.camera,
                                    modifier = Modifier.fillMaxSize().background(Color.Black),
                                    requestedMode = cameraState.modes.first(),
                                    onError = { _, error -> status = "Ошибка видео: ${error.message ?: error.javaClass.simpleName}" },
                                    onTextureViewCreated = { view -> previewView = view }
                                )
                                Canvas(
                                    modifier = Modifier.fillMaxSize().pointerInput(selectingArea) {
                                        if (selectingArea) {
                                            detectDragGestures(
                                                onDragStart = { point ->
                                                    dragStart = Offset(
                                                        (point.x / size.width).coerceIn(0f, 1f),
                                                        (point.y / size.height).coerceIn(0f, 1f)
                                                    )
                                                    selectionRect = Rect(dragStart.x, dragStart.y, dragStart.x, dragStart.y)
                                                },
                                                onDrag = { change, _ ->
                                                    val x = (change.position.x / size.width).coerceIn(0f, 1f)
                                                    val y = (change.position.y / size.height).coerceIn(0f, 1f)
                                                    selectionRect = Rect(
                                                        minOf(dragStart.x, x), minOf(dragStart.y, y),
                                                        maxOf(dragStart.x, x), maxOf(dragStart.y, y)
                                                    )
                                                },
                                                onDragEnd = { selectingArea = false }
                                            )
                                        }
                                    }
                                ) {
                                    drawRect(
                                        color = if (selectingArea) Color.Yellow else Color(0xFF55E6A5),
                                        topLeft = Offset(selectionRect.left * size.width, selectionRect.top * size.height),
                                        size = Size(
                                            (selectionRect.right - selectionRect.left) * size.width,
                                            (selectionRect.bottom - selectionRect.top) * size.height
                                        ),
                                        style = Stroke(width = 4.dp.toPx())
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { selectingArea = true }) { Text("Выделить область") }
                                OutlinedButton(onClick = {
                                    selectionRect = Rect(0.05f, 0.70f, 0.95f, 0.98f)
                                    selectingArea = false
                                }) { Text("Сбросить") }
                            }
                            Text(
                                if (selectingArea) "Проведи пальцем по превью, чтобы выделить субтитры"
                                else "OCR читает только внутри зелёной рамки",
                                color = Color(0xFFAFBED0),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Button(
                            onClick = {
                                reading = !reading
                                if (reading) status = "Запускаю распознавание…"
                                else {
                                    status = "Остановлено"
                                    tts?.stop()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (reading) Color(0xFF9B3434) else Color(0xFF247A54)
                            )
                        ) { Text(if (reading) "ВЫКЛЮЧИТЬ ОЗВУЧКУ" else "ВКЛЮЧИТЬ ОЗВУЧКУ") }
                        Text("Состояние: $status", color = Color(0xFFAFBED0))
                        Text("Скорость чтения: ${"%.1f".format(speechRate)}×", color = Color.White)
                        Slider(
                            value = speechRate,
                            onValueChange = { speechRate = it },
                            onValueChangeFinished = { prefs.edit().putFloat("rate", speechRate).apply() },
                            valueRange = 0.8f..3.0f
                        )
                        Text("Режим озвучки", color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = speechMode == "Последняя фраза", onClick = { speechMode = "Последняя фраза" }, label = { Text("Последняя фраза") })
                            FilterChip(selected = speechMode == "По очереди", onClick = { speechMode = "По очереди" }, label = { Text("По очереди") })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Только белые субтитры (меньше мусора)", Modifier.weight(1f), color = Color.White)
                            Switch(checked = whiteFilter, onCheckedChange = { whiteFilter = it; prefs.edit().putBoolean("white", it).apply() })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Замолкать, когда субтитр исчез", Modifier.weight(1f), color = Color.White)
                            Switch(checked = stopOnHide, onCheckedChange = { stopOnHide = it; prefs.edit().putBoolean("stopOnHide", it).apply() })
                        }
                        if (sourceText.isNotBlank()) Text("Распознано: $sourceText", color = Color.White)
                        Text("Уверенность OCR: $ocrConfidence%", color = if (ocrConfidence >= 45) Color(0xFF9ED6B5) else Color(0xFFFFD27A), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("История", color = Color.White)
                            TextButton(onClick = { subtitleHistory.clear() }) { Text("Очистить") }
                        }
                        subtitleHistory.take(20).forEach { Text(it, color = Color(0xFFAFBED0), style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }

        Text("Русские субтитры распознаются напрямую, без перевода.", color = Color(0xFFAFBED0), style = MaterialTheme.typography.bodySmall)
    }

    LaunchedEffect(reading, previewView, ttsReady, device?.deviceId) {
        if (!reading || previewView == null || !ttsReady) {
            if (reading && !ttsReady) status = "Ожидаю русский голос TTS…"
            return@LaunchedEffect
        }
        var tess: TessBaseAPI? = null
        try {
            val root = File(context.filesDir, "tesseract")
            val data = File(root, "tessdata")
            data.mkdirs()
            val rus = File(data, "rus.traineddata")
            if (!rus.exists() || rus.length() < 1_000_000L) {
                status = "Загружаю русскую модель распознавания…"
                withContext(Dispatchers.IO) {
                    URL("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/rus.traineddata").openStream().use { input ->
                        rus.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            val api = TessBaseAPI()
            tess = api
            if (!api.init(root.absolutePath, "rus")) error("Не удалось загрузить русскую OCR-модель")
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
            status = "Распознаю русские субтитры"
            var candidate = ""
            var lastSpoken = ""
            var emptyFrames = 0
            var previousPixels: IntArray? = null
            var previousWords = ""
            fun acceptSubtitle(text: String) {
                lastSpoken = text
                translatedText = text
                subtitleHistory.add(0, text)
                if (subtitleHistory.size > 100) subtitleHistory.removeAt(subtitleHistory.lastIndex)
                // QUEUE_FLUSH обрывает старую фразу сразу, как появилась новая.
                val mode = if (currentSpeechMode == "Последняя фраза") TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                val result = tts?.speak(text, mode, null, "subtitle_${System.nanoTime()}")
                status = if (result == TextToSpeech.SUCCESS) "Озвучиваю" else "Не удалось запустить озвучку"
            }
            fun subtitleGone() {
                candidate = ""
                status = "Ищу субтитры…"
                // Два пустых кадра подряд: случайный сбой не обрывает речь.
                if (++emptyFrames == 2) {
                    lastSpoken = ""
                    if (currentStopOnHide) tts?.stop()
                }
            }

            while (reading) {
                val frame = previewView?.getBitmap(1280, 720)
                if (frame != null) {
                    try {
                        val roi = currentSelectionRect
                        val left = (roi.left * frame.width).toInt().coerceIn(0, frame.width - 1)
                        val top = (roi.top * frame.height).toInt().coerceIn(0, frame.height - 1)
                        val right = (roi.right * frame.width).toInt().coerceIn(left + 1, frame.width)
                        val bottom = (roi.bottom * frame.height).toInt().coerceIn(top + 1, frame.height)
                        val crop = Bitmap.createBitmap(frame, left, top, right - left, bottom - top)
                        val useFilter = currentWhiteFilter
                        val prepared = withContext(Dispatchers.Default) { prepareOcrBitmap(crop, useFilter) }
                        if (crop !== frame) crop.recycle()
                        if (prepared == null) {
                            // Белых букв в рамке нет: OCR не запускаем.
                            previousPixels = null
                            sourceText = ""
                            subtitleGone()
                        } else {
                            try {
                                val pixels = IntArray(prepared.width * prepared.height)
                                prepared.getPixels(pixels, 0, prepared.width, 0, 0, prepared.width, prepared.height)
                                var confidence = ocrConfidence
                                var text = previousWords
                                if (previousPixels?.contentEquals(pixels) != true) {
                                    previousPixels = pixels
                                    val result = withContext(Dispatchers.Default) {
                                        api.setImage(prepared)
                                        api.getUTF8Text()
                                        readWords(api) to api.meanConfidence()
                                    }
                                    text = result.first
                                    confidence = result.second
                                    previousWords = text
                                }
                                sourceText = text
                                ocrConfidence = confidence
                                if (isUsableSubtitle(text, confidence)) {
                                    emptyFrames = 0
                                    // Уверенный текст читаем сразу, сомнительный ждёт второго похожего кадра.
                                    val confirmed = confidence >= 75 || similarity(text, candidate) >= 0.8f
                                    candidate = text
                                    if (confirmed && similarity(text, lastSpoken) < 0.8f) acceptSubtitle(text)
                                } else if (text.isBlank()) {
                                    subtitleGone()
                                } else {
                                    candidate = ""
                                    status = "Текст сомнительный — пропускаю"
                                }
                            } finally {
                                prepared.recycle()
                            }
                        }
                    } finally {
                        frame.recycle()
                    }
                } else {
                    status = "Не удаётся получить кадр с камеры"
                }
                delay(60)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            status = "Ошибка обработки: ${error.message ?: error.javaClass.simpleName}"
            reading = false
        } finally {
            tess?.recycle()
        }
    }
}

private fun readWords(api: TessBaseAPI): String {
    val iterator = api.resultIterator ?: return ""
    val level = TessBaseAPI.PageIteratorLevel.RIL_WORD
    val words = mutableListOf<String>()
    try {
        iterator.begin()
        do {
            val word = iterator.getUTF8Text(level) ?: continue
            cleanWord(word, iterator.confidence(level))?.let { words.add(it) }
        } while (iterator.next(level))
    } finally {
        iterator.delete()
    }
    return words.joinToString(" ")
}

// PURE-START
private fun cleanWord(raw: String, confidence: Float): String? {
    if (raw.trim() in setOf("-", "–", "—")) return null
    val word = raw.filter { it.isLetterOrDigit() || it in ".,!?:;-—…«»\"'()%$" }
    val core = word.filter { it.isLetterOrDigit() }
    if (core.isEmpty()) return null
    val russian = core.any { isRussian(it) }
    // Латиницу и числа берём только при высокой уверенности.
    if (confidence < (if (russian) 50f else 75f)) return null
    if (russian && core.any { it in 'a'..'z' || it in 'A'..'Z' } && confidence < 75f) return null
    if (core.length == 1 && core[0].isLetter() && core.lowercase() !in setOf("а", "в", "и", "к", "о", "с", "у", "я")) return null
    return word
}

private fun isRussian(c: Char) = c in 'А'..'я' || c == 'Ё' || c == 'ё'

private fun isUsableSubtitle(text: String, confidence: Int): Boolean {
    if (confidence < 45) return false
    val letters = text.filter { it.isLetter() }
    if (letters.length < 2) return false
    return letters.count { isRussian(it) }.toFloat() / letters.length >= 0.7f
}

/** 1.0 — одинаковые строки (регистр и знаки не считаются), 0.0 — совсем разные. */
private fun similarity(first: String, second: String): Float {
    val a = first.lowercase().filter { it.isLetterOrDigit() }
    val b = second.lowercase().filter { it.isLetterOrDigit() }
    if (a.isEmpty() || b.isEmpty()) return 0f
    var row = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val next = IntArray(b.length + 1)
        next[0] = i
        for (j in 1..b.length) {
            val change = row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
            next[j] = minOf(change, row[j] + 1, next[j - 1] + 1)
        }
        row = next
    }
    return 1f - row[b.length].toFloat() / maxOf(a.length, b.length)
}
// PURE-END

/**
 * С фильтром: белые буквы становятся чёрными, весь фон белым.
 * null — в рамке нет ничего похожего на буквы.
 */
private fun prepareOcrBitmap(source: Bitmap, whiteFilter: Boolean): Bitmap? {
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    var textPixels = 0
    for (i in pixels.indices) {
        val pixel = pixels[i]
        val r = android.graphics.Color.red(pixel)
        val g = android.graphics.Color.green(pixel)
        val b = android.graphics.Color.blue(pixel)
        val value = if (whiteFilter) {
            val low = minOf(r, g, b)
            if (low > 175 && maxOf(r, g, b) - low < 45) { textPixels++; 0 } else 255
        } else {
            val gray = (r * 299 + g * 587 + b * 114) / 1000
            (((gray - 128) * 1.45f + 128).toInt()).coerceIn(0, 255)
        }
        pixels[i] = android.graphics.Color.rgb(value, value, value)
    }
    if (whiteFilter && textPixels < pixels.size / 400) return null
    val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    result.setPixels(pixels, 0, width, 0, 0, width, height)
    // Увеличиваем только мелкую рамку: лишние пиксели замедляют OCR.
    if (height >= 140) return result
    val scaled = Bitmap.createScaledBitmap(result, width * 2, height * 2, true)
    if (scaled !== result) result.recycle()
    return scaled
}

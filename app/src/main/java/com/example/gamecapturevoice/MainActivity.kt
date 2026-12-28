package com.example.gamecapturevoice

import android.graphics.Bitmap
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
    var speechMode by remember { mutableStateOf("По очереди") }
    var selectingArea by remember { mutableStateOf(false) }
    var selectionRect by remember { mutableStateOf(Rect(0.05f, 0.70f, 0.95f, 0.98f)) }
    var dragStart by remember { mutableStateOf(Offset.Zero) }
    val subtitleHistory = remember { mutableStateListOf<String>() }
    val pendingSpeech = remember { mutableStateListOf<String>() }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var activeUtteranceId by remember { mutableStateOf<String?>(null) }
    var ocrConfidence by remember { mutableStateOf(0) }
    val currentSpeechMode by rememberUpdatedState(speechMode)
    val currentSelectionRect by rememberUpdatedState(selectionRect)
    val context = androidx.compose.ui.platform.LocalContext.current

    DisposableEffect(context) {
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { result ->
            if (result == TextToSpeech.SUCCESS) {
                val languageResult = engine.setLanguage(Locale("ru", "RU"))
                if (languageResult >= TextToSpeech.LANG_AVAILABLE) {
                    engine.setSpeechRate(1.05f)
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) { }
                        override fun onDone(utteranceId: String?) {
                            if (activeUtteranceId == utteranceId) activeUtteranceId = null
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            if (activeUtteranceId == utteranceId) activeUtteranceId = null
                        }
                        override fun onError(utteranceId: String?, errorCode: Int) {
                            if (activeUtteranceId == utteranceId) activeUtteranceId = null
                            status = "Ошибка русского TTS (код $errorCode)"
                        }
                    })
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
            activeUtteranceId = null
        }
    }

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
                                Text("VID \${usbDevice.vendorId} · PID \${usbDevice.productId}", color = Color(0xFFAFBED0), style = MaterialTheme.typography.bodySmall)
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
                    is UvcCameraState.Failed -> Text("Ошибка UVC: \${cameraState.message}", color = Color(0xFFFF8A80))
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
                                    pendingSpeech.clear()
                                    activeUtteranceId = null
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (reading) Color(0xFF9B3434) else Color(0xFF247A54)
                            )
                        ) { Text(if (reading) "ВЫКЛЮЧИТЬ ОЗВУЧКУ" else "ВКЛЮЧИТЬ ОЗВУЧКУ") }
                        Text("Состояние: $status", color = Color(0xFFAFBED0))
                        Text("Режим озвучки", color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = speechMode == "По очереди", onClick = { speechMode = "По очереди" }, label = { Text("По очереди") })
                            FilterChip(selected = speechMode == "Последняя фраза", onClick = { speechMode = "Последняя фраза" }, label = { Text("Последняя фраза") })
                        }
                        if (sourceText.isNotBlank()) Text("Распознано: $sourceText", color = Color.White)
                        Text("Уверенность OCR: $ocrConfidence%", color = if (ocrConfidence >= 45) Color(0xFF9ED6B5) else Color(0xFFFFD27A), style = MaterialTheme.typography.bodySmall)
                        Text("Ожидают озвучки: ${pendingSpeech.size}", color = Color(0xFF9ED6B5))
                        pendingSpeech.forEach { Text("• $it", color = Color(0xFFAFBED0)) }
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
            var stable = 0
            var lastDetected = ""
            var previousRoiPixels: IntArray? = null
            fun acceptSubtitle(text: String) {
                translatedText = text
                if (subtitleHistory.lastOrNull() != text) {
                    subtitleHistory.add(0, text)
                    if (subtitleHistory.size > 100) subtitleHistory.removeAt(subtitleHistory.lastIndex)
                }
                if (currentSpeechMode == "Последняя фраза") pendingSpeech.clear()
                pendingSpeech.add(text)
                status = "Распознано — добавлено в очередь"
            }

            while (reading) {
                val frame = withContext(Dispatchers.Default) { previewView?.getBitmap(960, 540) }
                if (frame != null) {
                    try {
                        val roi = currentSelectionRect
                        val left = (roi.left * frame.width).toInt().coerceIn(0, frame.width - 1)
                        val top = (roi.top * frame.height).toInt().coerceIn(0, frame.height - 1)
                        val right = (roi.right * frame.width).toInt().coerceIn(left + 1, frame.width)
                        val bottom = (roi.bottom * frame.height).toInt().coerceIn(top + 1, frame.height)
                        val roiWidth = right - left
                        val roiHeight = bottom - top
                        val roiPixels = IntArray(roiWidth * roiHeight)
                        frame.getPixels(roiPixels, 0, roiWidth, left, top, roiWidth, roiHeight)
                        val unchanged = previousRoiPixels?.contentEquals(roiPixels) == true

                        if (unchanged) {
                            // Confirm a candidate across consecutive samples without rerunning OCR.
                            if (candidate.isNotBlank() && candidate != lastDetected) {
                                stable++
                                if (stable >= 2) {
                                    acceptSubtitle(candidate)
                                    lastDetected = candidate
                                }
                            }
                        } else {
                            previousRoiPixels = roiPixels
                            val crop = Bitmap.createBitmap(frame, left, top, roiWidth, roiHeight)
                            var prepared: Bitmap? = null
                            try {
                                val result = withContext(Dispatchers.Default) {
                                    val processed = prepareOcrBitmap(crop)
                                    prepared = processed
                                    api.setImage(processed)
                                    val recognized = api.getUTF8Text().orEmpty()
                                        .replace(Regex("\\s+"), " ").trim()
                                    recognized to api.meanConfidence()
                                }
                                val text = result.first
                                sourceText = text
                                ocrConfidence = result.second
                                if (isUsableSubtitle(text, result.second)) {
                                    if (text == candidate) stable++ else {
                                        candidate = text
                                        stable = 1
                                    }
                                    if (stable >= 2 && text != lastDetected) {
                                        acceptSubtitle(text)
                                        lastDetected = text
                                    }
                                } else {
                                    candidate = ""
                                    stable = 0
                                    if (text.isBlank()) {
                                        lastDetected = ""
                                        status = "Ищу субтитры…"
                                    } else {
                                        status = "Текст сомнительный — пропускаю"
                                    }
                                }
                            } finally {
                                prepared?.recycle()
                                crop.recycle()
                            }
                        }
                    } finally {
                        frame.recycle()
                    }
                } else {
                    status = "Не удаётся получить кадр с камеры"
                }

                // History is only a log; speech is driven by the independent queue.
                if (activeUtteranceId == null && pendingSpeech.isNotEmpty() && ttsReady) {
                    val next = pendingSpeech.removeAt(0)
                    val utteranceId = "subtitle_${System.nanoTime()}"
                    activeUtteranceId = utteranceId
                    val result = tts?.speak(next, TextToSpeech.QUEUE_ADD, null, utteranceId)
                    if (result == null || result == TextToSpeech.ERROR) {
                        activeUtteranceId = null
                        status = "Не удалось запустить озвучку"
                    } else {
                        status = "Отправлено на озвучку"
                    }
                }
                delay(250)
            }
        } catch (error: Exception) {
            status = "Ошибка обработки: ${error.message ?: error.javaClass.simpleName}"
            reading = false
        } finally {
            tess?.recycle()
        }
    }
}

private fun isUsableSubtitle(text: String, confidence: Int): Boolean {
    if (text.length < 3 || confidence < 30) return false
    val letters = text.filter { it.isLetter() }
    if (letters.length < 2) return false
    val russianLetters = letters.count { it in 'А'..'Я' || it == 'Ё' || it in 'а'..'я' || it == 'ё' }
    return russianLetters >= 2 && russianLetters.toFloat() / letters.length >= 0.55f
}

private fun prepareOcrBitmap(source: Bitmap): Bitmap {
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    for (i in pixels.indices) {
        val pixel = pixels[i]
        val r = android.graphics.Color.red(pixel)
        val g = android.graphics.Color.green(pixel)
        val b = android.graphics.Color.blue(pixel)
        val gray = ((r * 299 + g * 587 + b * 114) / 1000)
        val enhanced = (((gray - 128) * 1.45f + 128).toInt()).coerceIn(0, 255)
        pixels[i] = android.graphics.Color.rgb(enhanced, enhanced, enhanced)
    }
    val grayBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    grayBitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    val scaled = Bitmap.createScaledBitmap(grayBitmap, width * 2, height * 2, true)
    if (scaled !== grayBitmap) grayBitmap.recycle()
    return scaled
}

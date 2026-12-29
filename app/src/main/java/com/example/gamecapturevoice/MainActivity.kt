package com.example.gamecapturevoice

import android.graphics.Bitmap
import android.speech.tts.TextToSpeech
import android.view.TextureView
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
                    primary = Color(0xFFEDEDF0),
                    onPrimary = Color(0xFF111214),
                    secondaryContainer = Color(0xFF2A2C33),
                    onSecondaryContainer = Color.White,
                    background = Color(0xFF0E0F12),
                    surface = Color(0xFF17181C)
                )
            ) { AccessGate { CaptureScreen() } }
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
    var malePitch by remember { mutableStateOf(prefs.getFloat("male", 0.8f)) }
    var femalePitch by remember { mutableStateOf(prefs.getFloat("female", 1.3f)) }
    // Имя персонажа -> женский голос или нет.
    val speakers = remember {
        mutableStateMapOf<String, Boolean>().apply {
            prefs.all.forEach { (key, value) ->
                if (key.startsWith("voice_") && value is Boolean) put(key.removePrefix("voice_"), value)
            }
        }
    }
    var onlineVoices by remember { mutableStateOf(prefs.getBoolean("online", false)) }
    var maleVoice by remember { mutableStateOf(prefs.getString("maleVoice", null)) }
    var femaleVoice by remember { mutableStateOf(prefs.getString("femaleVoice", null)) }
    var maleNetVoice by remember { mutableStateOf(prefs.getString("maleNetVoice", null)) }
    var femaleNetVoice by remember { mutableStateOf(prefs.getString("femaleNetVoice", null)) }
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

    // Русские голоса выбранного в телефоне синтезатора: офлайн и онлайн.
    val allVoices = remember(ttsReady) {
        runCatching {
            tts?.voices.orEmpty()
                .filter { it.locale.language.startsWith("ru") }
                .sortedBy { it.name }
        }.getOrDefault(emptyList())
    }
    val offlineVoices = allVoices.filter { !it.isNetworkConnectionRequired }
    val networkVoices = allVoices.filter { it.isNetworkConnectionRequired }
    // Функции, а не значения: переключатель должен действовать и во время чтения.
    fun isOnline() = onlineVoices && networkVoices.isNotEmpty()
    fun currentVoices() = if (isOnline()) networkVoices else offlineVoices
    val voices = currentVoices()
    // id фразы -> как повторить её офлайн.
    val retries = remember { java.util.concurrent.ConcurrentHashMap<String, () -> Unit>() }
    fun selectedVoice(female: Boolean): String? =
        if (isOnline()) { if (female) femaleNetVoice else maleNetVoice }
        else { if (female) femaleVoice else maleVoice }
    fun speakWith(engine: TextToSpeech, female: Boolean?, text: String, mode: Int, id: String, list: List<android.speech.tts.Voice>, name: String?): Int {
        (list.firstOrNull { it.name == name } ?: list.firstOrNull())?.let { engine.setVoice(it) }
        engine.setPitch(if (female == null) 1.0f else if (female) femalePitch else malePitch)
        engine.setSpeechRate(speechRate)
        return engine.speak(text, mode, null, id)
    }
    fun speakAs(female: Boolean?, text: String, mode: Int): Int? {
        val engine = tts ?: return null
        val id = "subtitle_${System.nanoTime()}"
        // Если онлайн-голос не ответил (нет сети), повторяем ту же фразу офлайн.
        if (mode == TextToSpeech.QUEUE_FLUSH) retries.clear()
        if (isOnline()) {
            retries[id] = {
                speakWith(engine, female, text, TextToSpeech.QUEUE_ADD, "offline_$id",
                    offlineVoices, if (female == true) femaleVoice else maleVoice)
            }
        }
        engine.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { utteranceId?.let { retries.remove(it) } }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                val retry = utteranceId?.let { retries.remove(it) } ?: return
                hostView.post { retry() }
            }
        })
        return speakWith(engine, female, text, mode, id, currentVoices(), selectedVoice(female == true))
    }
    fun preview(female: Boolean) {
        val sample = if (female) "Привет, это женский голос. Поехали отсюда!"
            else "Привет, это мужской голос. Где наши деньги?"
        speakAs(female, sample, TextToSpeech.QUEUE_FLUSH)
    }

    val device = devices.firstOrNull { it.deviceId.toString() == selectedDeviceId }
        ?: devices.firstOrNull()

    val muted = Color(0xFF9A9CA5)
    var editFemale by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0E0F12)).safeDrawingPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "AURI", color = Color.White, style = MaterialTheme.typography.headlineMedium,
            fontStyle = FontStyle.Italic, fontWeight = FontWeight.Light, letterSpacing = 3.sp
        )

        if (device == null) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp)).background(Color(0xFF17181C)),
                contentAlignment = Alignment.Center
            ) { Text("Подключи карту захвата через USB-C", color = muted) }
            SubtitleCard(translatedText, false)
            StartButton(reading = false, enabled = false) { }
        } else {
            if (devices.size > 1) {
                Panel {
                    devices.forEach { usbDevice ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = device.deviceId == usbDevice.deviceId,
                                onClick = { selectedDeviceId = usbDevice.deviceId.toString() }
                            )
                            Text(usbDevice.productName ?: "USB UVC Capture", color = Color.White)
                        }
                    }
                }
            }
            val permission = rememberUsbPermission(device)
            if (!permission.granted) {
                Button(onClick = permission.request, modifier = Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(18.dp)) {
                    Text("Разрешить доступ к карте")
                }
            } else {
                when (val cameraState = rememberUvcCamera(device)) {
                    UvcCameraState.Opening -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator()
                            Text("Открываю карту захвата…", color = Color.White)
                        }
                    }
                    is UvcCameraState.Failed -> Text("Ошибка UVC: ${cameraState.message}", color = Color(0xFFFF8A80))
                    is UvcCameraState.Ready -> {
                        if (cameraState.modes.isEmpty()) {
                            Text("Нет поддерживаемых режимов видео.", color = Color(0xFFFF8A80))
                        } else {
                            BoxWithConstraints(
                                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp))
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
                            SubtitleCard(translatedText, reading)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = { selectingArea = true }, modifier = Modifier.weight(1f)) { Text("Выделить субтитры") }
                                OutlinedButton(onClick = {
                                    selectionRect = Rect(0.05f, 0.70f, 0.95f, 0.98f)
                                    selectingArea = false
                                }) { Text("Сбросить") }
                            }
                            if (selectingArea) Text("Проведи пальцем по картинке вокруг субтитров", color = Color(0xFFFFD27A))
                        }
                        StartButton(reading, enabled = true) {
                            reading = !reading
                            if (reading) status = "Запускаю распознавание…"
                            else {
                                status = "Остановлено"
                                tts?.stop()
                            }
                        }
                    }
                }
            }
        }

        Text(
            "●  $status", color = muted, style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
        )

        Panel {
            Text("Голоса", color = Color.White, style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Скорость  ${"%.2f".format(speechRate)}×", color = muted)
                    Slider(
                        value = speechRate,
                        onValueChange = { speechRate = it },
                        onValueChangeFinished = { prefs.edit().putFloat("rate", speechRate).apply() },
                        valueRange = 0.8f..3.0f
                    )
                    Text("Тон  ${"%.2f".format(if (editFemale) femalePitch else malePitch)}", color = muted)
                    Slider(
                        value = if (editFemale) femalePitch else malePitch,
                        onValueChange = { value -> if (editFemale) { femalePitch = value } else { malePitch = value } },
                        onValueChangeFinished = {
                            prefs.edit().putFloat("male", malePitch).putFloat("female", femalePitch).apply()
                        },
                        valueRange = if (editFemale) 0.9f..1.8f else 0.5f..1.1f
                    )
                }
                Column(Modifier.width(130.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GenderButton("♂  Мужской", !editFemale) { editFemale = false }
                    GenderButton("♀  Женский", editFemale) { editFemale = true }
                }
            }
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(
                    "Ваш номер: " + android.provider.Settings.Secure.getString(
                        hostView.context.contentResolver, android.provider.Settings.Secure.ANDROID_ID),
                    color = muted
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Онлайн-голоса (нужен интернет)", Modifier.weight(1f), color = Color.White)
                Switch(checked = onlineVoices, onCheckedChange = {
                    tts?.stop()
                    onlineVoices = it
                    prefs.edit().putBoolean("online", it).apply()
                })
            }
            if (onlineVoices && ttsReady && networkVoices.isEmpty()) {
                Text("Онлайн-голосов не найдено. Выбери в телефоне синтезатор Google.", color = muted)
            }
            if (voices.size > 1) {
                val index = voices.indexOfFirst { it.name == selectedVoice(editFemale) }.coerceAtLeast(0)
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                    val name = voices[(index + 1) % voices.size].name
                    val key = when {
                        isOnline() && editFemale -> { femaleNetVoice = name; "femaleNetVoice" }
                        isOnline() -> { maleNetVoice = name; "maleNetVoice" }
                        editFemale -> { femaleVoice = name; "femaleVoice" }
                        else -> { maleVoice = name; "maleVoice" }
                    }
                    prefs.edit().putString(key, name).apply()
                    preview(editFemale)
                }) { Text("Голос ${index + 1} из ${voices.size} ▸") }
            }
            FilledTonalButton(onClick = { preview(editFemale) }, enabled = ttsReady, modifier = Modifier.fillMaxWidth()) {
                Text(if (ttsReady) "▶  Прослушать" else "Голос загружается…")
            }
        }

        Section("⚙", "Настройки") {
            Text("Режим озвучки", color = Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = speechMode == "Последняя фраза", onClick = { speechMode = "Последняя фраза" }, label = { Text("Последняя фраза") })
                FilterChip(selected = speechMode == "По очереди", onClick = { speechMode = "По очереди" }, label = { Text("По очереди") })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Только белые субтитры", Modifier.weight(1f), color = Color.White)
                Switch(checked = whiteFilter, onCheckedChange = { whiteFilter = it; prefs.edit().putBoolean("white", it).apply() })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Замолкать, когда субтитр исчез", Modifier.weight(1f), color = Color.White)
                Switch(checked = stopOnHide, onCheckedChange = { stopOnHide = it; prefs.edit().putBoolean("stopOnHide", it).apply() })
            }
        }

        Section("☻", "Персонажи") {
            if (speakers.isEmpty()) Text("Появятся, когда в субтитрах будут имена", color = muted)
            speakers.keys.sorted().forEach { name ->
                val female = speakers[name] == true
                FilledTonalButton(
                    onClick = {
                        speakers[name] = !female
                        prefs.edit().putBoolean("voice_$name", !female).apply()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("$name — ${if (female) "женский" else "мужской"}") }
            }
        }

        Section("◷", "История") {
            TextButton(onClick = { subtitleHistory.clear() }) { Text("Очистить") }
            subtitleHistory.take(20).forEach { Text(it, color = muted, style = MaterialTheme.typography.bodySmall) }
        }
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
            // Что и когда озвучено: чтобы не повторять мигающее слово.
            val spokenAt = LinkedHashMap<String, Long>()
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
                // Имя персонажа вслух не читаем, по нему выбираем голос.
                val (rawName, line) = splitSpeaker(text)
                val female = rawName?.let {
                    // Мелкие ошибки распознавания не должны плодить новых персонажей.
                    val name = speakers.keys.firstOrNull { known -> similarity(known, it) >= 0.75f } ?: it
                    speakers.getOrPut(name) { isFemaleName(name) }
                }
                val result = speakAs(female, line, mode)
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
                                    // Короткому слову нужны два похожих кадра подряд.
                                    val short = text.count { it.isLetter() } < 8
                                    val confirmed = (!short && confidence >= 75) || similarity(text, candidate) >= 0.7f
                                    candidate = text
                                    if (confirmed) {
                                        val now = android.os.SystemClock.elapsedRealtime()
                                        spokenAt.values.removeAll { now - it > 10_000 }
                                        val limit = if (short) 0.6f else 0.8f
                                        val old = spokenAt.keys.firstOrNull { similarity(text, it) >= limit }
                                        if (old != null) spokenAt[old] = now
                                        else if (similarity(text, lastSpoken) < 0.8f) {
                                            spokenAt[text] = now
                                            acceptSubtitle(text)
                                        }
                                    }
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

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF17181C)),
        border = BorderStroke(1.dp, Color(0x1FFFFFFF))
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun Section(icon: String, title: String, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Panel {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Text(icon, Modifier.width(36.dp), color = Color.White, style = MaterialTheme.typography.titleLarge)
            Text(title, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleMedium)
            Text(if (open) "⌄" else "›", color = Color(0xFF9A9CA5), style = MaterialTheme.typography.titleLarge)
        }
        if (open) content()
    }
}

@Composable
private fun SubtitleCard(text: String, active: Boolean) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text.ifBlank { "Здесь появятся субтитры" }, Modifier.weight(1f),
                color = if (text.isBlank()) Color(0xFF9A9CA5) else Color.White
            )
            Canvas(Modifier.padding(start = 12.dp).size(28.dp)) {
                listOf(0.3f, 0.7f, 1f, 0.55f, 0.35f).forEachIndexed { i, level ->
                    val x = size.width * (i + 0.5f) / 5
                    val half = size.height * level / 2
                    drawLine(
                        if (active) Color.White else Color(0xFF55575F),
                        Offset(x, size.height / 2 - half), Offset(x, size.height / 2 + half),
                        strokeWidth = 2.dp.toPx()
                    )
                }
            }
        }
    }
}

@Composable
private fun StartButton(reading: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(64.dp),
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (reading) Color(0xFFB23B3B) else Color(0xFFEDEDF0),
            contentColor = if (reading) Color.White else Color(0xFF111214)
        )
    ) { Text(if (reading) "■  Остановить" else "🎙  Начать озвучку", style = MaterialTheme.typography.titleMedium) }
}

@Composable
private fun GenderButton(label: String, selected: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 8.dp),
        border = BorderStroke(1.dp, if (selected) Color.White else Color(0x33FFFFFF)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected) Color(0xFF2A2C33) else Color.Transparent,
            contentColor = Color.White
        )
    ) { Text(label) }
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
private val speakerPattern =
    Regex("^[-–— ]*([А-ЯЁA-Z][а-яёa-zА-ЯЁA-Z]{1,15}(?: [А-ЯЁA-Z][а-яёa-zА-ЯЁA-Z]{1,15})?) ?: *(.{2,})$")

/** "Люсия: Поехали" -> ("Люсия", "Поехали"); без имени -> (null, текст). */
private fun splitSpeaker(text: String): Pair<String?, String> {
    val match = speakerPattern.find(text) ?: return null to text
    val name = match.groupValues[1].lowercase().split(" ")
        .joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }
    return name to match.groupValues[2]
}

/** Только первая догадка, в приложении голос можно поменять кнопкой. */
private fun isFemaleName(name: String): Boolean {
    val first = name.substringBefore(" ").lowercase()
    if (first in setOf("люсия", "lucia", "женщина", "девушка")) return true
    if (first in setOf("никита", "илья", "саша", "миша", "паша")) return false
    return first.endsWith("а") || first.endsWith("я")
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

package com.example.gamecapturevoice

import android.graphics.Bitmap
import android.speech.tts.TextToSpeech
import android.view.TextureView
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
    val subtitleHistory = remember { mutableStateListOf<String>() }
    val pendingSpeech = remember { mutableStateListOf<String>() }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current

    DisposableEffect(context) {
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { result ->
            ttsReady = result == TextToSpeech.SUCCESS
            if (result == TextToSpeech.SUCCESS) {
                engine.language = Locale("ru", "RU")
                engine.setSpeechRate(1.05f)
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
                            UvcCameraPreview(
                                camera = cameraState.camera,
                                modifier = Modifier.fillMaxWidth().background(Color.Black),
                                requestedMode = cameraState.modes.first(),
                                onError = { _, error -> status = "Ошибка видео: \${error.message ?: error.javaClass.simpleName}" },
                                onTextureViewCreated = { view -> previewView = view }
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
                        Text("Режим озвучки", color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = speechMode == "По очереди", onClick = { speechMode = "По очереди" }, label = { Text("По очереди") })
                            FilterChip(selected = speechMode == "Последняя фраза", onClick = { speechMode = "Последняя фраза" }, label = { Text("Последняя фраза") })
                        }
                        if (sourceText.isNotBlank()) Text("Распознано: $sourceText", color = Color.White)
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
            if (reading && !ttsReady) status = "Ожидаю готовности русского голоса…"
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
            var lastSpoken = ""
            while (reading) {
                val frame = withContext(Dispatchers.Default) { previewView?.getBitmap(960, 540) }
                if (frame != null) {
                    val top = (frame.height * 0.30f).toInt()
                    val crop = Bitmap.createBitmap(frame, 0, top, frame.width, (frame.height-top).coerceAtLeast(1))
                    frame.recycle()
                    try {
                        val text = withContext(Dispatchers.Default) {
                            api.setImage(crop)
                            api.getUTF8Text().orEmpty().replace(Regex("\\s+"), " ").trim()
                        }
                        sourceText = text
                        if (text.length >= 2) {
                            if (text == candidate) stable++ else { candidate = text; stable = 1 }
                            if (stable >= 2 && text != lastSpoken) {
                                translatedText = text
                                tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "subtitle_\${System.currentTimeMillis()}")
                                lastSpoken = text
                                status = "Озвучиваю русские субтитры"
                            }
                        } else {
                            candidate = ""
                            stable = 0
                            sourceText = ""
                            status = "Ищу субтитры…"
                        }
                    } finally { crop.recycle() }
                } else status = "Не удаётся получить кадр с камеры"
                if (pendingSpeech.isNotEmpty() && tts?.isSpeaking != true) {
                    val next = pendingSpeech.removeAt(0)
                    tts?.speak(next, TextToSpeech.QUEUE_FLUSH, null, "subtitle_${System.currentTimeMillis()}")
                    status = "Озвучиваю русские субтитры"
                }
                delay(250)
            }
        } catch (error: Exception) {
            status = "Ошибка обработки: \${error.message ?: error.javaClass.simpleName}"
            reading = false
        } finally {
            tess?.recycle()
        }
    }
}

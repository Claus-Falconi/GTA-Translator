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
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.mikimn.droiduvc.compose.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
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
        Text("Захват игровых субтитров → перевод → русская озвучка", color = Color(0xFFAFBED0))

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
                        if (sourceText.isNotBlank()) Text("Английский: $sourceText", color = Color.White)
                        if (translatedText.isNotBlank()) Text("Русский: $translatedText", color = Color(0xFF9ED6B5))
                    }
                }
            }
        }

        Text(
            "При первом запуске нужен интернет для загрузки языковой модели перевода. После загрузки перевод работает на устройстве.",
            color = Color(0xFFAFBED0), style = MaterialTheme.typography.bodySmall
        )
    }

    LaunchedEffect(reading, previewView, ttsReady, device?.deviceId) {
        if (!reading || previewView == null || !ttsReady) {
            if (reading && !ttsReady) status = "Ожидаю готовности русского голоса…"
            return@LaunchedEffect
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val translatorOptions = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.RUSSIAN).build()
        val translator: Translator = Translation.getClient(translatorOptions)
        var lastSpoken = ""
        var candidate = ""
        var stableFrames = 0
        try {
            status = "Загружаю модель перевода…"
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            status = "Слушаю субтитры"
            while (reading) {
                val frame = previewView?.getBitmap(960, 540)
                if (frame != null) {
                    val top = (frame.height * 0.30f).toInt()
                    val subtitleFrame = Bitmap.createBitmap(
                        frame, 0, top, frame.width, (frame.height - top).coerceAtLeast(1)
                    )
                    frame.recycle()
                    try {
                        val result = recognizer.process(InputImage.fromBitmap(subtitleFrame, 0)).await()
                        val text = result.textBlocks.joinToString(" ") { it.text }
                            .replace(Regex("\\s+"), " ").trim()
                        if (text.length >= 3) {
                            if (text == candidate) stableFrames++ else {
                                candidate = text
                                stableFrames = 1
                            }
                            if (stableFrames >= 2 && text != lastSpoken) {
                                sourceText = text
                                status = "Перевожу…"
                                val russian = translator.translate(text).await()
                                translatedText = russian
                                if (reading && russian.isNotBlank()) {
                                    tts?.speak(russian, TextToSpeech.QUEUE_FLUSH, null, "game_subtitle")
                                    lastSpoken = text
                                }
                                status = "Слушаю субтитры"
                            }
                        } else {
                            stableFrames = 0
                            candidate = ""
                            sourceText = ""
                            status = "Кадр получен, ищу субтитры…"
                        }
                    } finally {
                        subtitleFrame.recycle()
                    }
                } else {
                    status = "Не удаётся получить кадр с камеры"
                }
                delay(450)
            }
        } catch (error: Exception) {
            status = "Ошибка обработки: \${error.message ?: error.javaClass.simpleName}"
            reading = false
        } finally {
            recognizer.close()
            translator.close()
        }
    }
}

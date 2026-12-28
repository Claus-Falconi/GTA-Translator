package com.example.gamecapturevoice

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
import com.mikimn.droiduvc.compose.*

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
            ) {
                CaptureScreen()
            }
        }
    }
}

@Composable
private fun CaptureScreen() {
    val devices by rememberUvcDevices()
    var selectedDeviceId by remember { mutableStateOf<String?>(null) }
    val device = devices.firstOrNull { it.deviceId.toString() == selectedDeviceId }
        ?: devices.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D1219))
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("🎮 Game Capture Voice", style = MaterialTheme.typography.headlineSmall, color = Color.White)
        Text(
            "Нативный USB-видеозахват. Сначала проверяем, что Android-приложение получает картинку с HDMI-карты.",
            color = Color(0xFFAFBED0)
        )

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF171F2B))) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text("Подключённые UVC-устройства", color = Color.White)
                Spacer(Modifier.height(8.dp))
                if (devices.isEmpty()) {
                    Text(
                        "Карта не обнаружена. Подключи её через USB-C OTG, затем переподключи устройство.",
                        color = Color(0xFFFFD27A)
                    )
                } else {
                    devices.forEach { usbDevice ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = device?.deviceId == usbDevice.deviceId,
                                onClick = { selectedDeviceId = usbDevice.deviceId.toString() }
                            )
                            Column(Modifier.weight(1f)) {
                                Text(usbDevice.productName ?: "USB UVC Capture", color = Color.White)
                                Text(
                                    "VID ${usbDevice.vendorId} · PID ${usbDevice.productId}",
                                    color = Color(0xFFAFBED0),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }

        if (device != null) {
            val permission = rememberUsbPermission(device)
            if (!permission.granted) {
                Button(
                    onClick = permission.request,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Разрешить доступ к карте")
                }
                Text(
                    "Android покажет системный запрос USB-доступа. Подтверди его.",
                    color = Color(0xFFAFBED0)
                )
            } else {
                if (!rememberIsStarted()) {
                    Text("Камера освобождена, когда приложение неактивно.", color = Color(0xFFAFBED0))
                } else {
                    when (val state = rememberUvcCamera(device)) {
                        UvcCameraState.Opening -> {
                            CircularProgressIndicator()
                            Text("Открываю карту захвата…", color = Color.White)
                        }
                        is UvcCameraState.Failed -> {
                            Text("Ошибка UVC: ${state.message}", color = Color(0xFFFF8A80))
                        }
                        is UvcCameraState.Ready -> {
                            var previewError by remember(state.camera) { mutableStateOf<String?>(null) }
                            Text("Видеопоток карты захвата", color = Color.White)
                            if (state.modes.isEmpty()) {
                                Text("Карта открыта, но нет поддерживаемых режимов видеопотока.", color = Color(0xFFFF8A80))
                            } else {
                                UvcCameraPreview(
                                    camera = state.camera,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color.Black),
                                    requestedMode = state.modes.first(),
                                    onError = { _, error ->
                                        previewError = error.message ?: error.javaClass.simpleName
                                    }
                                )
                            }
                            previewError?.let { message ->
                                Text("Ошибка запуска видео: $message", color = Color(0xFFFF8A80))
                            }
                            Text(
                                "Поддерживаемые режимы: " + state.modes.joinToString { "${it.width}×${it.height} @ ${it.fps}fps ${it.format}" },
                                color = Color(0xFFAFBED0),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }

        Text(
            "Это первый этап: проверка прямого UVC-видеопотока. OCR и озвучку добавим после подтверждения, что картинка стабильно отображается на телефоне.",
            color = Color(0xFFAFBED0),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

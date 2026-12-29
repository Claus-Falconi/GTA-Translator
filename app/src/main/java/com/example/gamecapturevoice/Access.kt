package com.example.gamecapturevoice

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

// Список доступа: строки вида "номер = 2027-01-15 18:00" или "номер = навсегда", "номер = 0" — закрыто.
private const val LIST_URL = "https://raw.githubusercontent.com/Claus-Falconi/auri-access/main/list.txt"

private const val OFFLINE_LIMIT = 24 * 60 * 60 * 1000L

private fun deviceId(context: Context): String =
    Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"

/** Текст списка и время сервера. */
private fun download(): Pair<String, Long> {
    val http = URL(LIST_URL).openConnection() as HttpURLConnection
    try {
        http.connectTimeout = 8000
        http.readTimeout = 8000
        http.useCaches = false
        if (http.responseCode != 200) throw IOException("HTTP ${http.responseCode}")
        val text = http.inputStream.bufferedReader().use { it.readText() }
        return text to http.getHeaderFieldDate("Date", System.currentTimeMillis())
    } finally {
        http.disconnect()
    }
}

/** Срок в миллисекундах (время московское), null — дата записана неверно. */
private fun parseEnd(value: String): Long? {
    if (value.equals("навсегда", ignoreCase = true)) return Long.MAX_VALUE
    val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    format.timeZone = TimeZone.getTimeZone("Europe/Moscow")
    format.isLenient = false
    return runCatching { format.parse(value)?.time }.getOrNull()
}

/** null — доступ есть, иначе текст причины. */
private fun check(context: Context): String? {
    val prefs = context.getSharedPreferences("access", Context.MODE_PRIVATE)
    fun deny(reason: String): String {
        prefs.edit().remove("checked").apply()
        return reason
    }
    try {
        val (text, now) = download()
        val id = deviceId(context)
        // Всё после # в строке — заметка (например, имя).
        val value = text.lineSequence()
            .map { it.substringBefore('#').split('=', limit = 2) }
            .firstOrNull { it.size == 2 && it[0].trim().equals(id, ignoreCase = true) }
            ?.get(1)?.trim() ?: return deny("Доступа нет")
        if (value == "0") return deny("Доступ закрыт")
        val end = parseEnd(value) ?: return deny("Ошибка в дате, напиши владельцу")
        if (now >= end) return deny("Срок доступа закончился")
        prefs.edit().putLong("checked", now).putLong("end", end)
            .putLong("wall", System.currentTimeMillis())
            .putLong("uptime", SystemClock.elapsedRealtime()).apply()
        return null
    } catch (error: IOException) {
        // Нет связи: пускаем не дольше суток после последней проверки и не дольше срока.
        val checked = prefs.getLong("checked", 0L)
        val wall = System.currentTimeMillis() - prefs.getLong("wall", 0L)
        val uptime = SystemClock.elapsedRealtime() - prefs.getLong("uptime", 0L)
        val passed = maxOf(wall, uptime)
        val ok = checked > 0 && wall >= 0 && uptime >= 0 && passed < OFFLINE_LIMIT &&
            checked + passed < prefs.getLong("end", 0L)
        return if (ok) null else "Нет связи с сервером. Включи интернет."
    }
}

// Новая версия: номер сборки в version.txt, файл AURI.apk в Releases.
private const val VERSION_URL = "https://raw.githubusercontent.com/Claus-Falconi/auri-access/main/version.txt"
private const val APK_URL = "https://github.com/Claus-Falconi/auri-access/releases/latest/download/AURI.apk"

private fun hasUpdate(context: Context): Boolean = runCatching {
    val http = URL(VERSION_URL).openConnection() as HttpURLConnection
    http.connectTimeout = 8000
    http.readTimeout = 8000
    val latest = http.inputStream.bufferedReader().use { it.readText() }.trim().toLong()
    @Suppress("DEPRECATION")
    val installed = context.packageManager.getPackageInfo(context.packageName, 0).versionCode
    latest > installed
}.getOrDefault(false)

@Composable
private fun UpdateDialog() {
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { show = withContext(Dispatchers.IO) { hasUpdate(context) } }
    if (show) AlertDialog(
        onDismissRequest = { show = false },
        title = { Text("Вышла новая версия") },
        confirmButton = {
            TextButton(onClick = {
                show = false
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(APK_URL)))
            }) { Text("Обновить") }
        },
        dismissButton = { TextButton(onClick = { show = false }) { Text("Позже") } }
    )
}

@Composable
fun AccessGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val id = remember { deviceId(context) }
    val clipboard = LocalClipboardManager.current
    var attempt by remember { mutableStateOf(0) }
    var allowed by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Проверяю доступ…") }

    LaunchedEffect(attempt) {
        while (true) {
            val reason = withContext(Dispatchers.IO) { check(context) }
            allowed = reason == null
            message = reason ?: ""
            delay(60_000)
        }
    }

    UpdateDialog()

    if (allowed) {
        content()
    } else {
        Column(
            Modifier.fillMaxSize().background(Color(0xFF0E0F12)).safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.CenterVertically)
        ) {
            Text("Ваш идентификатор", color = Color.White)
            Text(id, color = Color.White, style = MaterialTheme.typography.titleLarge)
            Button(onClick = { clipboard.setText(AnnotatedString(id)) }, modifier = Modifier.fillMaxWidth()) {
                Text("Скопировать идентификатор")
            }
            Button(onClick = { message = "Проверяю доступ…"; attempt++ }, modifier = Modifier.fillMaxWidth()) {
                Text("Проверить ещё раз")
            }
            Text(message, color = Color.White)
        }
    }
}

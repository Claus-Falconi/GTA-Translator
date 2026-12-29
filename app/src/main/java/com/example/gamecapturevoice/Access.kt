package com.example.gamecapturevoice

import android.content.Context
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

// Вставь сюда адрес своей базы Firebase (без / в конце).
// Пока строка пустая, коды не спрашиваются.
private const val DB_URL = ""

private const val OFFLINE_LIMIT = 24 * 60 * 60 * 1000L

/** Ответ сервера и его время (по часам сервера). */
private fun request(path: String, body: String? = null): Pair<String, Long> {
    val http = URL("$DB_URL/$path.json").openConnection() as HttpURLConnection
    try {
        http.connectTimeout = 8000
        http.readTimeout = 8000
        if (body != null) {
            http.requestMethod = "PUT"
            http.doOutput = true
            http.outputStream.use { it.write(body.toByteArray()) }
        }
        if (http.responseCode != 200) throw IOException("HTTP ${http.responseCode}")
        val text = http.inputStream.bufferedReader().use { it.readText() }
        return text to http.getHeaderFieldDate("Date", System.currentTimeMillis())
    } finally {
        http.disconnect()
    }
}

/** null — доступ есть, иначе текст причины. */
private fun check(context: Context, code: String): String? {
    val prefs = context.getSharedPreferences("access", Context.MODE_PRIVATE)
    fun deny(reason: String): String {
        prefs.edit().remove("checked").apply()
        return reason
    }
    try {
        val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        var (text, now) = request("codes/$code")
        if (text == "null") return deny("Такого кода нет")
        var data = JSONObject(text)
        if (!data.optBoolean("active")) return deny("Доступ отключён")
        if (!data.has("device")) request("codes/$code/device", "\"$id\"")
        else if (data.getString("device") != id) return deny("Код привязан к другому телефону")
        if (!data.has("start")) {
            request("codes/$code/start", "{\".sv\":\"timestamp\"}")
            data = JSONObject(request("codes/$code").first)
        }
        val hours = data.optLong("hours")
        val end = if (hours > 0) data.getLong("start") + hours * 3_600_000L else Long.MAX_VALUE
        if (now >= end) return deny("Срок доступа закончился")
        prefs.edit().putString("code", code).putLong("checked", now).putLong("end", end)
            .putLong("wall", System.currentTimeMillis())
            .putLong("uptime", SystemClock.elapsedRealtime()).apply()
        return null
    } catch (error: Exception) {
        // Нет связи: пускаем не дольше суток после последней проверки и не дольше срока.
        val checked = prefs.getLong("checked", 0L)
        val wall = System.currentTimeMillis() - prefs.getLong("wall", 0L)
        val uptime = SystemClock.elapsedRealtime() - prefs.getLong("uptime", 0L)
        val passed = maxOf(wall, uptime)
        val ok = checked > 0 && prefs.getString("code", null) == code && wall >= 0 && uptime >= 0 &&
            passed < OFFLINE_LIMIT && checked + passed < prefs.getLong("end", 0L)
        return if (ok) null else "Нет связи с сервером. Включи интернет."
    }
}

@Composable
fun AccessGate(content: @Composable () -> Unit) {
    if (DB_URL.isEmpty()) {
        content()
        return
    }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("access", Context.MODE_PRIVATE) }
    var code by remember { mutableStateOf(prefs.getString("code", "") ?: "") }
    var input by remember { mutableStateOf(code) }
    var attempt by remember { mutableStateOf(0) }
    var allowed by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(code, attempt) {
        while (code.isNotEmpty()) {
            val reason = withContext(Dispatchers.IO) { check(context, code) }
            allowed = reason == null
            message = reason ?: ""
            delay(60_000)
        }
    }

    if (allowed) {
        content()
    } else {
        Column(
            Modifier.fillMaxSize().background(Color(0xFF0E0F12)).safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.CenterVertically)
        ) {
            Text("Введите код доступа", color = Color.White, style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = input, onValueChange = { input = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = {
                code = input.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
                message = "Проверяю…"
                attempt++
            }, modifier = Modifier.fillMaxWidth()) { Text("Войти") }
            Text(message, color = Color.White)
        }
    }
}

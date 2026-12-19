package com.drts.tv

import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Добавление плейлиста: файл, ссылка (буфер / мастер «префикс + домен + ключ») или Xtream Codes. */
@Composable
fun AddPlaylistScreen(model: AppModel, onBack: (() -> Unit)? = null) {
    var mode by remember { mutableStateOf("FILE") }
    var url by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var pre by remember { mutableStateOf("") }     // префикс поддомена (iLook генерирует его отдельно)
    var dom by remember { mutableStateOf("") }     // основной домен
    var key by remember { mutableStateOf("") }     // ключ плейлиста
    var host by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var fileNote by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    val firstField = remember { FocusRequester() }
    val ctx = LocalContext.current
    val cb = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current

    if (onBack != null) {
        DisposableEffect(Unit) {
            val token = BackHub.push { onBack() }
            onDispose { BackHub.remove(token) }
        }
    }
    LaunchedEffect(mode) {
        delay(180)
        try { firstField.requestFocus() } catch (_: Exception) {}
    }

    // Сборка ссылки из частей: https://<префикс>.<домен>/iptv/<ключ>/index.m3u8
    fun assemble(): String {
        val p = pre.trim().trim('.'); val d = dom.trim().trim('.')
        val k = key.trim().trim('/')
        if (p.isEmpty() || d.isEmpty() || k.isEmpty()) return ""
        return "https://$p.$d/iptv/$k/index.m3u8"
    }
    fun syncUrlFromParts() {
        val a = assemble()
        if (a.isNotEmpty()) { url = a; localError = null }
    }

    // Файл: SAF → копируем в приватную папку → загружаем как file://
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val name = (ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }) ?: "playlist.m3u8"
                val dst = java.io.File(ctx.filesDir, "playlists").apply { mkdirs() }
                    .resolve(java.io.File(name).name.ifBlank { "playlist.m3u8" })
                ctx.contentResolver.openInputStream(uri)?.use { ins ->
                    dst.outputStream().use { out -> ins.copyTo(out) }
                }
                fileNote = name
                localError = null
                focusManager.clearFocus()
                model.addM3u("file://" + dst.absolutePath, epg.trim())
            } catch (e: Exception) {
                localError = "Не удалось прочитать файл: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    val syncing = model.syncStage != null

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = C.Text, unfocusedTextColor = C.Text,
        focusedBorderColor = C.Accent, unfocusedBorderColor = C.Border,
        cursorColor = C.Accent,
        focusedLabelColor = C.Accent, unfocusedLabelColor = C.Text2,
        focusedContainerColor = C.Panel, unfocusedContainerColor = C.Panel,
        focusedPlaceholderColor = C.Text2, unfocusedPlaceholderColor = C.Text2,
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(C.Bg, C.Bg2)))
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BACK && onBack != null) {
                    onBack()
                    true
                } else false
            }
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 30.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("drtsTV", color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(16.dp))
                Text("Добавить плейлист", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(18.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ModeChip("Файл", mode == "FILE") { mode = "FILE"; localError = null }
                ModeChip("Ссылка", mode == "LINK") { mode = "LINK"; localError = null }
                ModeChip("Xtream Codes", mode == "XTREAM") { mode = "XTREAM"; localError = null }
            }
            Spacer(Modifier.height(16.dp))

            if (mode == "FILE") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FocusButton(
                        text = "Выбрать файл .m3u / .m3u8…",
                        primary = true, focusRequester = firstField,
                        enabled = !syncing,
                        onClick = { filePicker.launch(arrayOf("*/*")) }
                    )
                    if (fileNote.isNotEmpty()) {
                        Spacer(Modifier.width(16.dp))
                        Text("Загружается: $fileNote", color = C.Text2, fontSize = 15.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Файл с флешки или из «Загрузок» — копируется в память приложения", color = C.Text2, fontSize = 13.sp)
            }

            if (mode == "LINK") {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it; localError = null },
                        label = { Text("Ссылка на плейлист (m3u / m3u8)") },
                        singleLine = true, colors = fieldColors, shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).focusRequester(firstField)
                    )
                    Spacer(Modifier.width(10.dp))
                    FocusButton("Вставить из буфера", onClick = {
                        val t = cb.getText()?.text?.trim().orEmpty()
                        if (t.isNotEmpty()) { url = t; localError = null }
                    })
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Мастер по частям — если ссылку неудобно вводить целиком (префикс у iLook генерируется отдельно)",
                    color = C.Text2, fontSize = 13.sp
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = pre, onValueChange = { pre = it; syncUrlFromParts() },
                        label = { Text("Префикс") }, singleLine = true, colors = fieldColors,
                        shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(0.9f)
                    )
                    OutlinedTextField(
                        value = dom, onValueChange = { dom = it; syncUrlFromParts() },
                        label = { Text("Домен") }, singleLine = true, colors = fieldColors,
                        shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1.2f)
                    )
                    OutlinedTextField(
                        value = key, onValueChange = { key = it; syncUrlFromParts() },
                        label = { Text("Ключ") }, singleLine = true, colors = fieldColors,
                        shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1.2f)
                    )
                }
                val asm = assemble()
                if (asm.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        asm, color = Color(0xFFBFE3FF), fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = epg,
                    onValueChange = { epg = it },
                    label = { Text("EPG-адрес XMLTV (необязательно — по умолчанию epg.one)") },
                    singleLine = true, colors = fieldColors, shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (mode == "XTREAM") {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it; localError = null },
                    label = { Text("Сервер (http://host:port)") },
                    singleLine = true, colors = fieldColors, shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().focusRequester(firstField)
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = { Text("Логин") },
                    singleLine = true, colors = fieldColors, shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Пароль") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = fieldColors, shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (mode != "FILE") {
                    Button(
                        onClick = {
                            localError = null
                            if (mode == "LINK") {
                                val u = url.trim().let { if (it.startsWith("/")) "file://$it" else it }
                                if (u.isBlank() || !(u.startsWith("http") || u.startsWith("file:"))) localError = "Ссылка http://…, либо путь к файлу (file:///… или /sdcard/…)"
                                else { focusManager.clearFocus(); model.addM3u(u, epg.trim()) }
                            } else {
                                if (host.isBlank() || user.isBlank() || pass.isBlank()) localError = "Заполните сервер, логин и пароль"
                                else { focusManager.clearFocus(); model.addXtream(host.trim(), user.trim(), pass.trim()) }
                            }
                        },
                        enabled = !syncing,
                        colors = ButtonDefaults.buttonColors(containerColor = C.Accent, contentColor = C.OnAccent),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Проверить и добавить", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.width(12.dp))
                }
                if (onBack != null) {
                    Button(
                        onClick = onBack,
                        enabled = !syncing,
                        colors = ButtonDefaults.buttonColors(containerColor = C.Panel2, contentColor = C.Text),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Назад", fontSize = 16.sp) }
                }
                Spacer(Modifier.width(16.dp))
                (localError ?: model.syncError)?.let { err ->
                    Text(err, color = Color(0xFFFF6B6B), fontSize = 14.sp)
                }
            }

            if (model.syncStage != null) {
                Spacer(Modifier.height(14.dp))
                Text(model.syncStage ?: "", color = C.Text2, fontSize = 15.sp)
                Dots(dot = 8.dp)
            }
        }
    }
}

@Composable
private fun ModeChip(text: String, active: Boolean, onClick: () -> Unit) {
    val fr = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .focusRequester(fr).focusable()
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    val c = ev.nativeKeyEvent.keyCode
                    if (c == KeyEvent.KEYCODE_DPAD_CENTER || c == KeyEvent.KEYCODE_ENTER || c == KeyEvent.KEYCODE_BUTTON_A) { onClick(); true } else false
                } else false
            }
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) C.Accent else C.Panel)
            .then(if (focused) Modifier.border(2.dp, C.Accent, RoundedCornerShape(10.dp)) else Modifier)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (active) C.OnAccent else C.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

/** Кнопка, принимающая OK с пульта (фокус через focusRequester + onPreviewKeyEvent). */
@Composable
private fun FocusButton(
    text: String,
    primary: Boolean = false,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var m = Modifier
        .focusable(enabled)
        .onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent { ev ->
            if (!enabled) return@onPreviewKeyEvent false
            if (ev.type == KeyEventType.KeyDown) {
                val c = ev.nativeKeyEvent.keyCode
                if (c == KeyEvent.KEYCODE_DPAD_CENTER || c == KeyEvent.KEYCODE_ENTER || c == KeyEvent.KEYCODE_BUTTON_A) { onClick(); true } else false
            } else false
        }
        .clip(RoundedCornerShape(10.dp))
        .background(
            when {
                !enabled -> C.Panel
                primary -> C.Accent
                else -> C.Panel2
            }
        )
        .then(
            if (focused) Modifier.border(2.dp, if (primary) Color.White else C.Accent, RoundedCornerShape(10.dp))
            else Modifier
        )
        .padding(horizontal = 18.dp, vertical = 12.dp)
    if (focusRequester != null) m = m.focusRequester(focusRequester)
    Box(m) {
        Text(text, color = if (!enabled) C.Text2 else if (primary) C.OnAccent else C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

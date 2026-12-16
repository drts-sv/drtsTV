package com.drts.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Добавление плейлиста: M3U-ссылка либо Xtream Codes. Ввод — системная экранная клавиатура. */
@Composable
fun AddPlaylistScreen(model: AppModel, onBack: (() -> Unit)? = null) {
    var mode by remember { mutableStateOf("M3U") }
    var url by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    val firstField = remember { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    if (onBack != null) {
        DisposableEffect(Unit) {
            val token = BackHub.push { onBack() }
            onDispose { BackHub.remove(token) }
        }
    }
    LaunchedEffect(mode) {
        // фокус на первое поле, чтобы сразу открыть ввод
        delay(150)
        try { firstField.requestFocus() } catch (_: Exception) {}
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
            Modifier
                .fillMaxSize()
                .padding(horizontal = 64.dp, vertical = 32.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("drtsTV", color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(16.dp))
                Text("Добавить плейлист", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(22.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ModeChip("M3U ссылка", mode == "M3U") { mode = "M3U"; localError = null }
                ModeChip("Xtream Codes", mode == "XTREAM") { mode = "XTREAM"; localError = null }
            }
            Spacer(Modifier.height(20.dp))

            if (mode == "M3U") {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; localError = null },
                    label = { Text("Ссылка на плейлист (m3u / m3u8)") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().focusRequester(firstField)
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = epg,
                    onValueChange = { epg = it },
                    label = { Text("EPG-адрес XMLTV (необязательно)") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it; localError = null },
                    label = { Text("Сервер (http://host:port)") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().focusRequester(firstField)
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = { Text("Логин") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Пароль") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = fieldColors,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        localError = null
                        if (mode == "M3U") {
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
                    Text("Сохранить и загрузить", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                if (onBack != null) {
                    Spacer(Modifier.width(12.dp))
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
                Spacer(Modifier.height(16.dp))
                Text(model.syncStage ?: "", color = C.Text2, fontSize = 15.sp)
                Dots(dot = 8.dp)
            }
        }
    }
}

@Composable
private fun ModeChip(text: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) C.Accent else C.Panel)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (active) C.OnAccent else C.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

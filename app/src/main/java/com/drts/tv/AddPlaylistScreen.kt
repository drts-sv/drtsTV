package com.drts.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
    val railFirst = remember { FocusRequester() }
    // фокус — в левой колонке категорий, как в настройках
    LaunchedEffect(Unit) {
        delay(220)
        try { railFirst.requestFocus() } catch (_: Exception) {}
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

    // Файл: свой браузер (SAF на ТВ — заглушка) → копируем в приватную папку → загружаем как file://
    var picking by remember { mutableStateOf(false) }
    fun useFile(src: java.io.File) {
        try {
            val dst = java.io.File(ctx.filesDir, "playlists").apply { mkdirs() }
                .resolve(src.name.ifBlank { "playlist.m3u8" })
            src.inputStream().use { ins -> dst.outputStream().use { out -> ins.copyTo(out) } }
            fileNote = src.name
            localError = null
            picking = false
            focusManager.clearFocus()
            model.addM3u("file://" + dst.absolutePath, epg.trim())
        } catch (e: Exception) {
            picking = false
            localError = "Не удалось прочитать файл: ${e.message ?: e.javaClass.simpleName}"
        }
    }
    if (picking) {
        FilePickerScreen(onPick = { f -> useFile(f) }, onCancel = { picking = false })
        return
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

    val glassA = 0.88f - model.glassBlur * 0.012f

    Box(
        Modifier
            .fillMaxSize()
            .background(C.Scrim)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BACK && onBack != null) {
                    onBack()
                    true
                } else false
            }
    ) {
        Column(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth(0.94f).fillMaxHeight(0.92f)
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(C.Panel2.copy(alpha = glassA), C.Panel.copy(alpha = glassA))
                    )
                )
                .border(1.dp, C.Border.copy(alpha = 0.9f - model.glassBlur * 0.03f), RoundedCornerShape(18.dp))
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("drtsTV", color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(16.dp))
                Text("Добавить плейлист", color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                (localError ?: model.syncError)?.let { err -> ErrorPlaque(err) }
            }
            Spacer(Modifier.height(14.dp))

            Row(Modifier.weight(1f).fillMaxWidth()) {
                // слева — категории, как в настройках
                Column(Modifier.width(250.dp).fillMaxHeight()) {
                    RailCat(
                        title = "Файл",
                        hint = "с флешки или из «Загрузок»",
                        active = mode == "FILE",
                        focusRequester = railFirst,
                        onFocus = { mode = "FILE"; localError = null },
                        onClick = { mode = "FILE"; localError = null },
                    )
                    Spacer(Modifier.height(8.dp))
                    RailCat(
                        title = "Ссылка",
                        hint = "m3u / m3u8, буфер, мастер по частям",
                        active = mode == "LINK",
                        onFocus = { mode = "LINK"; localError = null },
                        onClick = { mode = "LINK"; localError = null },
                    )
                    Spacer(Modifier.height(8.dp))
                    RailCat(
                        title = "Xtream Codes",
                        hint = "сервер, логин, пароль",
                        active = mode == "XTREAM",
                        onFocus = { mode = "XTREAM"; localError = null },
                        onClick = { mode = "XTREAM"; localError = null },
                    )
                    Spacer(Modifier.weight(1f))
                    if (model.syncStage != null) {
                        Text(model.syncStage ?: "", color = C.Text2, fontSize = 13.sp)
                        Dots(dot = 8.dp)
                    } else {
                        Text(
                            "► — к вводу · BACK — назад",
                            color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.width(22.dp))

                // справа — форма выбранного способа
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    if (mode == "FILE") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FocusButton(
                                text = "Выбрать файл .m3u / .m3u8…",
                                primary = true, focusRequester = firstField,
                                enabled = !syncing,
                                onClick = { picking = true }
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
                                modifier = Modifier.focusRequester(firstField).weight(1f)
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
                            modifier = Modifier.focusRequester(firstField).fillMaxWidth()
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
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (mode != "FILE") {
                    FocusButton(
                        text = "Проверить и добавить",
                        primary = true,
                        enabled = !syncing,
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
                    )
                    Spacer(Modifier.width(12.dp))
                }
                if (onBack != null) {
                    FocusButton(text = "Назад", enabled = !syncing, onClick = onBack)
                }
            }
        }
    }
}

/** Категория слева (как в настройках): фокус переключает способ добавления. */
@Composable
private fun RailCat(
    title: String,
    hint: String,
    active: Boolean,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) C.Panel2 else C.Panel.copy(alpha = 0.55f))
            .then(
                when {
                    focused -> Modifier.border(2.dp, C.Accent, RoundedCornerShape(12.dp))
                    active -> Modifier.border(1.dp, C.Accent.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    else -> Modifier
                }
            )
            .onFocusChanged { st ->
                focused = st.isFocused
                if (st.isFocused) onFocus()
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            title,
            color = if (focused || active) C.Accent else C.Text,
            fontSize = 17.sp, fontWeight = FontWeight.SemiBold
        )
        Text(hint, color = C.Text2, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Кнопка, принимающая OK с пульта (clickable = фокус + нажатие центральной кнопкой). */
@Composable
private fun FocusButton(
    text: String,
    primary: Boolean = false,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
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
            .onFocusChanged { focused = it.isFocused }
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp, vertical = 12.dp),
    ) {
        Text(text, color = if (!enabled) C.Text2 else if (primary) C.OnAccent else C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

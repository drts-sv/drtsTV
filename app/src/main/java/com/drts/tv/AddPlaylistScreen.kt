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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Добавление плейлиста: файл, ссылка, Xtream Codes или ввод с телефона (QR → веб-форма). */
@Composable
fun AddPlaylistScreen(model: AppModel, onBack: (() -> Unit)? = null) {
    var mode by remember { mutableStateOf("FILE") }
    var url by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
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
    // сервер ввода с телефона поднимается только когда выбран способ «с телефона»
    var pairMode by remember { mutableStateOf<String?>(null) }   // "link" | "file" | null
    LaunchedEffect(pairMode) {
        val pm = pairMode
        if (pm != null) PairServer.start(model, ctx, pm) else PairServer.stop()
    }
    DisposableEffect(Unit) { onDispose { PairServer.stop() } }
    val railFirst = remember { FocusRequester() }
    // фокус — в левой колонке категорий, как в настройках
    LaunchedEffect(Unit) {
        delay(220)
        try { railFirst.requestFocus() } catch (_: Exception) {}
    }

    // Файл: свой браузер (SAF на ТВ — заглушка) → копируем в приватную папку → загружаем как file://
    var picking by remember { mutableStateOf(false) }
    val sc = rememberCoroutineScope()
    fun useFile(src: java.io.File) {
        picking = false
        fileNote = "Копирую ${src.name}…"
        localError = null
        // копирование файла — на IO: плейлист на несколько мегабайт с флешки вешал интерфейс
        sc.launch {
            try {
                val dst = withContext(Dispatchers.IO) {
                    val size = src.length()
                    if (size > 20L * 1024 * 1024) error("файл больше 20 МБ")
                    val dir = java.io.File(ctx.filesDir, "playlists").apply { mkdirs() }
                    val base = src.name.ifBlank { "playlist.m3u8" }
                    // одно и то же имя не затирает ранее скопированный плейлист
                    var f = dir.resolve(base)
                    if (f.exists()) {
                        val stem = base.substringBeforeLast('.', base)
                        val ext = base.substringAfterLast('.', "")
                        f = dir.resolve(stem + "-" + System.currentTimeMillis().toString().takeLast(6) + if (ext.isEmpty()) "" else ".$ext")
                    }
                    src.inputStream().use { ins -> f.outputStream().use { out -> ins.copyTo(out) } }
                    if (f.length() <= 0L) error("скопировалось 0 байт")
                    f
                }
                fileNote = dst.name
                focusManager.clearFocus()
                model.addM3u("file://" + dst.absolutePath, epg.trim())
            } catch (e: Exception) {
                fileNote = ""
                localError = "Не удалось прочитать файл: ${e.message ?: e.javaClass.simpleName}"
            }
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
                .clip(Ui.shape(18.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(C.Panel2.copy(alpha = glassA), C.Panel.copy(alpha = glassA))
                    )
                )
                .border(1.dp, C.Border.copy(alpha = 0.9f - model.glassBlur * 0.03f), Ui.shape(18.dp))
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
                        hint = "передать с телефона или из памяти ТВ",
                        active = mode == "FILE",
                        focusRequester = railFirst,
                        onFocus = { mode = "FILE"; pairMode = null; localError = null },
                        onClick = { mode = "FILE"; pairMode = null; localError = null },
                    )
                    Spacer(Modifier.height(8.dp))
                    RailCat(
                        title = "Ссылка",
                        hint = "вставить из буфера или ввести с телефона",
                        active = mode == "LINK",
                        onFocus = { mode = "LINK"; pairMode = null; localError = null },
                        onClick = { mode = "LINK"; pairMode = null; localError = null },
                    )
                    Spacer(Modifier.height(8.dp))
                    RailCat(
                        title = "Xtream Codes",
                        hint = "сервер, логин, пароль",
                        active = mode == "XTREAM",
                        onFocus = { mode = "XTREAM"; pairMode = null; localError = null },
                        onClick = { mode = "XTREAM"; pairMode = null; localError = null },
                    )
                    Spacer(Modifier.height(8.dp))
                    RailCat(
                        title = "Принять настройки",
                        hint = "с другого ТВ через телефон (QR)",
                        active = mode == "SYNC",
                        onFocus = { mode = "SYNC"; pairMode = "sync_rx"; localError = null },
                        onClick = { mode = "SYNC"; pairMode = "sync_rx"; localError = null },
                    )
                    Spacer(Modifier.height(8.dp))
                    RailCat(
                        title = "EPG",
                        hint = "адрес телепрограммы (необязательно)",
                        active = mode == "EPG",
                        onFocus = { mode = "EPG"; pairMode = null; localError = null },
                        onClick = { mode = "EPG"; pairMode = null; localError = null },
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
                                text = "Передать с телефона",
                                primary = true, focusRequester = firstField,
                                enabled = !syncing,
                                onClick = { pairMode = "file"; localError = null }
                            )
                            Spacer(Modifier.width(10.dp))
                            FocusButton(
                                text = "Выбрать файл .m3u / .m3u8…",
                                enabled = !syncing,
                                onClick = { picking = true }
                            )
                            if (fileNote.isNotEmpty()) {
                                Spacer(Modifier.width(16.dp))
                                Text("Загружается: $fileNote", color = C.Text2, fontSize = 15.sp)
                            }
                        }
                        if (pairMode != "file") {
                            Spacer(Modifier.height(10.dp))
                            Text("С телефона — выбери файл в браузере и отправь на ТВ по Wi-Fi. Или файл из памяти ТВ (флешка / «Загрузки»).", color = C.Text2, fontSize = 13.sp)
                        }
                        if (pairMode == "file") PairBlock("Файл с телефона", "На телефоне выбери файл плейлиста — он сразу начнёт загружаться на ТВ.")
                    }

                    if (mode == "LINK") {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = url,
                                onValueChange = { url = it; localError = null },
                                label = { Text("Ссылка на плейлист (m3u / m3u8)") },
                                singleLine = true, colors = fieldColors, shape = Ui.shape(10.dp),
                                modifier = Modifier.focusRequester(firstField).weight(1f)
                            )
                            Spacer(Modifier.width(10.dp))
                            FocusButton("Вставить из буфера", onClick = {
                                val t = cb.getText()?.text?.trim().orEmpty()
                                if (t.isNotEmpty()) { url = t; localError = null }
                            })
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FocusButton(
                                text = "Ввести с телефона",
                                primary = (pairMode != "link"),
                                enabled = !syncing,
                                onClick = { pairMode = "link"; localError = null }
                            )
                            Spacer(Modifier.width(12.dp))
                            Text("набрать ссылку или логин по Wi-Fi с телефона", color = C.Text2, fontSize = 13.sp)
                        }
                        if (pairMode == "link") PairBlock("Ввод с телефона", "Откроется форма: ilook (префикс + ключ), Xtream Codes или готовая ссылка m3u.")
                    }

                    if (mode == "EPG") {
                        OutlinedTextField(
                            value = epg,
                            onValueChange = { epg = it },
                            label = { Text("EPG-адрес XMLTV (необязательно — по умолчанию epg.one)") },
                            singleLine = true, colors = fieldColors, shape = Ui.shape(10.dp),
                            modifier = Modifier.focusRequester(firstField).fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Адрес применяется к ссылке m3u и файлу плейлиста, которые добавляешь на экране. Поле можно оставить пустым — тогда берётся источник из плейлиста (url-tvg) или epg.one; источник для уже добавленного плейлиста меняется в Настройках → «Плейлист и EPG».",
                            color = C.Text2, fontSize = 13.sp, lineHeight = 18.sp
                        )
                    }

                    if (mode == "SYNC") {
                        Text(
                            "Перенос с другого телевизора: на первом ТВ — Настройки → «Бэкап и синхронизация» → «Передать настройки на телефон» (QR → кнопка «Получить настройки на телефон» → файл drtsTV-sync.json). Здесь отсканируй QR телефоном, выбери этот файл и нажми «Передать на ТВ»; на ТВ подтверди приём пультом — настройки, плейлист и EPG применятся, приложение перезапустится.",
                            color = C.Text2, fontSize = 13.sp, lineHeight = 18.sp
                        )
                        if (pairMode == "sync_rx") {
                            PairBlock(
                                "Приём настроек с телефона",
                                "Отсканируй QR телефоном → выбери файл drtsTV-sync.json → «Передать на ТВ». Потом подтверди приём на ТВ (OK)."
                            )
                        }
                    }

                    if (mode == "XTREAM") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Быстрый выбор:", color = C.Text2, fontSize = 13.sp)
                            Spacer(Modifier.width(10.dp))
                            FocusButton("ilook.tv", onClick = { host = "http://ilook.tv"; localError = null })
                            Spacer(Modifier.width(8.dp))
                            FocusButton("ilook.vip", onClick = { host = "http://ilook.vip"; localError = null })
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it; localError = null },
                            label = { Text("Сервер (http://host:port)") },
                            singleLine = true, colors = fieldColors, shape = Ui.shape(10.dp),
                            modifier = Modifier.focusRequester(firstField).fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = user,
                            onValueChange = { user = it },
                            label = { Text("Логин") },
                            singleLine = true, colors = fieldColors, shape = Ui.shape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = pass,
                            onValueChange = { pass = it },
                            label = { Text("Пароль") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            colors = fieldColors, shape = Ui.shape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (mode == "LINK" || mode == "XTREAM") {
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
            .clip(Ui.shape(12.dp))
            .background(if (active) C.Panel2 else C.Panel.copy(alpha = 0.55f))
            .then(
                when {
                    focused -> Modifier.border(2.dp, C.Accent, Ui.shape(12.dp))
                    active -> Modifier.border(1.dp, C.Accent.copy(alpha = 0.5f), Ui.shape(12.dp))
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
            .clip(Ui.shape(10.dp))
            .background(
                when {
                    !enabled -> C.Panel
                    primary -> C.Accent
                    else -> C.Panel2
                }
            )
            .then(
                if (focused) Modifier.border(2.dp, if (primary) Color.White else C.Accent, Ui.shape(10.dp))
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

/** Блок «с телефона»: QR, адрес и статус приёма. Показывается только на выбранном способе. */
@Composable
private fun PairBlock(title: String, hint: String) {
    val purl = PairServer.url
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (purl.isNotEmpty()) {
            QrImage(purl, 200)
            Spacer(Modifier.width(20.dp))
        }
        Column {
            Text(title, color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            if (purl.isNotEmpty()) {
                Text("Открой в браузере телефона (тот же Wi-Fi):", color = C.Text2, fontSize = 14.sp)
                Spacer(Modifier.height(2.dp))
                Text(purl, color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(hint, color = C.Text2, fontSize = 13.sp)
            } else {
                Text("Поднимаю сервер… если долго — проверь сеть на ТВ", color = Color(0xFFFFB4B4), fontSize = 14.sp)
            }
            if (PairServer.status.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(PairServer.status, color = C.Accent, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

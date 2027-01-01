package com.drts.tv

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import com.drts.tv.data.Program
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.delay

@Composable
fun TvApp() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val model = remember { AppModel(ctx, scope) }
    LaunchedEffect(Unit) { model.boot() }
    // Выход из приложения (finish по длинному BACK) — гасим звук и освобождаем плеер
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { model.releasePlayer() } }
    // Уход в фон (Home) — пауза, возврат — продолжаем
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> model.pauseForBackground()
                androidx.lifecycle.Lifecycle.Event.ON_START -> model.resumeFromBackground()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    var guideOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var statsOpen by remember { mutableStateOf(false) }
    var play by remember { mutableStateOf<PlayTarget?>(null) }

    // сколько плейлистов было, когда открыли форму: закрываем её только при появлении нового
    var addBase by remember { mutableStateOf(0) }

    // Нет плейлистов — сразу экран добавления.
    // Раньше форма закрывалась по syncStage == null и пропадала при любом обновлении/ошибке.
    LaunchedEffect(model.booted, model.playlists.size) {
        if (!model.booted) return@LaunchedEffect
        if (model.playlists.isEmpty()) {
            addBase = 0
            adding = true
        } else if (adding && model.playlists.size > addBase) {
            adding = false
        }
    }

    // Плейлист удалили (или сменили) — канал из него больше не существует
    LaunchedEffect(model.playlists.size, model.active?.id, play?.channel?.id) {
        val p = play ?: return@LaunchedEffect
        if (model.playlists.none { it.id == p.channel.playlistId }) play = null
    }

    // Приложение открывается на экране воспроизведения (последний канал, если включён автозапуск, иначе первый).
    var autoTried by remember { mutableStateOf(false) }
    LaunchedEffect(model.booted, model.channels.size, model.autoStartLast, model.syncStage, adding) {
        if (!autoTried && model.booted && model.channels.isNotEmpty() && play == null &&
            !adding && model.syncStage == null
        ) {
            autoTried = true
            val last = model.lastChannel ?: model.channels.firstOrNull { it.id == model.lastChannelId }
            val ch = (if (model.autoStartLast) (last ?: model.channels.firstOrNull()) else null)
                ?: model.channels.firstOrNull()
            if (ch != null) {
                // переключаем группу на группу канала, чтобы список каналов в плеере совпадал
                if (ch.groupId > 0) { if (model.groupId != ch.groupId) model.setGroup(ch.groupId) }
                else if (model.groupId != null) model.setGroup(null)
                play = PlayTarget(ch, null, false)
            }
        }
    }

    Box(Modifier.fillMaxSize().background(C.Bg)) {
        if (!model.booted) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("drtsTV", color = C.Accent, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Dots()
                }
            }
        } else {
            // Экран воспроизведения — главный: он всегда внизу, поверх него — окна.
            val p = play
            if (p != null) {
                PlayerOverlay(
                    model, p,
                    active = !guideOpen && !adding && !statsOpen,
                    osdHidden = settingsOpen,
                    onOpenGuide = { guideOpen = true },
                    onOpenSettings = { settingsOpen = true },
                    onClose = { play = null },
                )
            }
            if (statsOpen) {
                StatsScreen(model, onBack = { statsOpen = false })
            } else if (adding) {
                AddPlaylistScreen(
                    model,
                    onBack = if (model.playlists.isEmpty()) null else ({ adding = false })
                )
            } else if (settingsOpen) {
                SettingsScreen(
                    model, onBack = { settingsOpen = false },
                    onAdd = { addBase = model.playlists.size; adding = true },
                    onStats = { statsOpen = true },
                )
            } else if (guideOpen) {
                GuideScreen(
                    model = model,
                    onPlay = { ch, prog, arch ->
                        play = PlayTarget(ch, prog, arch)
                        guideOpen = false
                    },
                    onClose = { guideOpen = false },
                )
            } else if (play == null && model.syncStage == null) {
                // нет каналов (пустой плейлист / не загрузился): без этой ветки экран был пустым
                // и попасть в настройки или добавить плейлист было нельзя
                NoChannelsScreen(
                    model,
                    onSettings = { settingsOpen = true },
                    onAdd = { addBase = model.playlists.size; adding = true },
                    onRefresh = { model.active?.let { pl -> model.sync(pl) } },
                )
            }
        }

        if (model.syncStage != null) {
            // идёт загрузка/синхронизация — оверлей поверх всего (и поверх формы добавления плейлиста)
            SyncOverlay(model.syncStage ?: "")
        }


        // Индикатор обновления телепрограммы: «Обновление телепрограммы…» → сворачивается в иконку с кольцом
        // проценты и скрытие значок читает сам — иначе обновление epgPercent перекомпоновывает весь экран
        EpgUpdateBadge(model)

        // круглый прогресс долгого нажатия (BACK — выход, прочие кнопки — их действие)
        LongPressRingOverlay()

        // подсказка выхода: первый BACK — сообщение, второй (в течение 4 с) — закрытие приложения
        if (BackHub.exitHint) {
            LaunchedEffect(BackHub.exitHint) {
                delay(BackHub.EXIT_WINDOW_MS)
                BackHub.clearExitHint()
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BackGlyph(C.Accent, 26.dp)
                    Spacer(Modifier.width(12.dp))
                    CaptionAccent("Нажмите кнопку BACK ещё раз для выхода", 18.sp)
                }
            }
        }

        model.syncError?.let { err ->
            ErrorBanner(err) { model.syncError = null }
        }

        // Настройки пришли с телефона: применяем только после подтверждения пультом
        if (model.pendingSync != null) SyncConfirmDialog(model)
    }
}

/** Подтверждение приёма настроек с телефона: по умолчанию выбрано «Отмена». */
@Composable
fun SyncConfirmDialog(model: AppModel) {
    var sel by remember { mutableIntStateOf(1) }   // 0 — принять, 1 — отмена
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(
        Modifier.fillMaxSize().background(C.Scrim).focusRequester(focus).focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val rc = ev.nativeKeyEvent.repeatCount
                when (ev.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
                    android.view.KeyEvent.KEYCODE_DPAD_UP,
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (rc == 0) sel = 1 - sel
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER,
                    android.view.KeyEvent.KEYCODE_BUTTON_A -> {
                        if (rc > 0) return@onPreviewKeyEvent true
                        model.answerSync(sel == 0); true
                    }
                    android.view.KeyEvent.KEYCODE_BACK -> {
                        if (rc == 0) model.answerSync(false)
                        true
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.clip(Ui.shape(14.dp)).background(C.Panel)
                .border(1.dp, C.Border, Ui.shape(14.dp))
                .padding(horizontal = 30.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Принять настройки с телефона?", color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Придут плейлисты, EPG, кнопки пульта и статистика. Текущие настройки будут заменены, приложение перезапустится.",
                color = C.Text2, fontSize = 14.sp
            )
            Spacer(Modifier.height(18.dp))
            Row {
                listOf("Принять", "Отмена").forEachIndexed { i, label ->
                    val on = i == sel
                    Box(
                        Modifier.padding(horizontal = 8.dp).width(170.dp)
                            .clip(Ui.shape(12.dp))
                            .background(if (on) C.PanelHi else C.Panel)
                            .then(if (on) Modifier.border(2.dp, C.Accent, Ui.shape(12.dp)) else Modifier)
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, color = if (on) C.Text else C.Text2, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** Запасной экран: плейлист есть, а каналов нет. Кнопки — пультом (▲▼, OK). */
@Composable
fun NoChannelsScreen(
    model: AppModel,
    onSettings: () -> Unit,
    onAdd: () -> Unit,
    onRefresh: () -> Unit,
) {
    var sel by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(200); runCatching { focus.requestFocus() } }
    val items = listOf("Обновить плейлист" to onRefresh, "Настройки" to onSettings, "Добавить плейлист" to onAdd)
    Box(
        Modifier.fillMaxSize().background(C.Bg).focusRequester(focus).focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                        sel = (sel - 1 + items.size) % items.size; true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                        sel = (sel + 1) % items.size; true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER,
                    android.view.KeyEvent.KEYCODE_BUTTON_A -> {
                        if (ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                        items.getOrNull(sel)?.second?.invoke(); true
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Нет каналов", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                (model.active?.name ?: "") + " · пустой плейлист или он не загрузился",
                color = C.Text2, fontSize = 15.sp
            )
            Spacer(Modifier.height(22.dp))
            items.forEachIndexed { i, (label, _) ->
                val on = i == sel
                Box(
                    Modifier.padding(vertical = 5.dp).width(340.dp)
                        .clip(Ui.shape(12.dp))
                        .background(if (on) C.PanelHi else C.Panel)
                        .then(if (on) Modifier.border(2.dp, C.Accent, Ui.shape(12.dp)) else Modifier)
                        .padding(horizontal = 18.dp, vertical = 13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, color = if (on) C.Text else C.Text2, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun Dots(color: Color = C.Accent, dot: Dp = 11.dp) {
    val transition = rememberInfiniteTransition(label = "dots")
    val t by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
        label = "t"
    )
    Canvas(Modifier.padding(top = 16.dp).size(width = dot * 5, height = dot * 2)) {
        val n = 3
        val cy = size.height / 2f
        val step = size.width / n
        for (i in 0 until n) {
            val phase = (t + i / n.toFloat()) % 1f
            val k = kotlin.math.sin(phase * Math.PI).toFloat().coerceIn(0f, 1f)
            drawCircle(
                color = color.copy(alpha = 0.25f + 0.75f * k),
                radius = dot.toPx() * (0.45f + 0.55f * k),
                center = Offset(step * (i + 0.5f), cy)
            )
        }
    }
}

@Composable
fun SyncOverlay(stage: String) {
    // обновление плейлиста: окно → сообщение с иконкой → кольцо в круглой маске (без подложки)
    var phase by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { delay(2500); phase = 1; delay(2500); phase = 2 }
    val pct = Regex("(\\d+)%").find(stage)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    if (phase == 0) {
        Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .clip(Ui.shape(14.dp))
                    .background(C.Panel)
                    .padding(horizontal = 36.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("drtsTV", color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(stage, color = C.Text, fontSize = 16.sp, modifier = Modifier.padding(top = 10.dp))
                Dots()
            }
        }
        return
    }
    val t by androidx.compose.animation.core.animateFloatAsState(
        if (phase == 1) 1f else 0f,
        tween(420, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "sync_w"
    )
    val w = (36f + (320f - 36f) * t).dp
    val textAlpha by androidx.compose.animation.core.animateFloatAsState(
        if (phase == 1) 1f else 0f, tween(if (phase == 1) 220 else 120), label = "sync_a"
    )
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
        androidx.compose.foundation.layout.Row(
            Modifier
                .padding(end = 22.dp, bottom = 19.dp)
                .width(w).height(36.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stage.ifBlank { "Обновление плейлиста…" },
                color = Color(0xFFF1F3F5).copy(alpha = 0.85f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, softWrap = false,
                style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.8f), androidx.compose.ui.geometry.Offset(0f, 1f), 4f)),
                modifier = Modifier.weight(1f).alpha(textAlpha).padding(start = 14.dp)
            )
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(Color(0xFF15181C).copy(alpha = 0.50f)),
                contentAlignment = Alignment.Center
            ) {
                EpgRing(progress = pct / 100f, pulsing = pct == 0, done = false)
                RefreshGlyph(C.Accent.copy(alpha = 0.9f), 16.dp)
            }
        }
    }
}

@Composable
fun EpgUpdateBadge(model: AppModel) {
    val active = model.epgStage != null
    val archiveActive by remember { derivedStateOf { model.archiveActive } }
    val hidden by remember { derivedStateOf { model.epgBadgeHidden } }
    // 0 — скрыт, 1 — сообщение с иконкой, 2 — только кольцо в круглой маске, 3 — готово (галка)
    var phase by remember { mutableStateOf(0) }
    var wasActive by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (active) {
            wasActive = true
            phase = 1
            delay(2500)
            if (phase == 1) phase = 2
        } else if (wasActive) {
            phase = 3
            delay(900)
            phase = 0
            wasActive = false
        }
    }
    if (phase == 0) return
    val t by androidx.compose.animation.core.animateFloatAsState(
        if (phase == 1) 1f else 0f,
        tween(420, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "epg_w"
    )
    val w = (36f + (300f - 36f) * t).dp
    val textAlpha by androidx.compose.animation.core.animateFloatAsState(
        if (phase == 1) 1f else 0f, tween(if (phase == 1) 220 else 120), label = "epg_a"
    )
    // пока открыто что-то перекрывающее экран (плашка канала, инфо, список) — значок временно скрыт
    val vis by androidx.compose.animation.core.animateFloatAsState(if (hidden) 0f else 1f, tween(160), label = "epg_h")
    // без прямоугольной подложки: текст с тенью, иконка — в круглой маске чуть больше кольца (30 dp → 36 dp)
    Box(Modifier.fillMaxSize().alpha(vis), contentAlignment = Alignment.BottomEnd) {
        androidx.compose.foundation.layout.Row(
            Modifier
                .padding(end = if (archiveActive) 68.dp else 22.dp, bottom = 19.dp)
                .width(w).height(36.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Обновление телепрограммы…",
                color = Color(0xFFF1F3F5).copy(alpha = 0.85f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, softWrap = false,
                style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.8f), androidx.compose.ui.geometry.Offset(0f, 1f), 4f)),
                modifier = Modifier.weight(1f).alpha(textAlpha).padding(start = 14.dp)
            )
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(Color(0xFF15181C).copy(alpha = 0.50f)),
                contentAlignment = Alignment.Center
            ) {
                val pct = model.epgPercent   // чтение внутри листового слоя: перерисовывается только кольцо
                EpgRing(
                    progress = if (phase == 3) 1f else (pct / 100f),
                    pulsing = phase == 2 && pct == 0,
                    done = phase == 3,
                )
                EpgIcon(done = phase == 3, breathing = phase == 2 && pct == 0)
            }
        }
    }
}

/** Значок «архив»: часы с обратной стрелкой. */
@Composable
fun ArchiveIcon(sz: Dp = 14.dp, color: Color = C.Accent) {
    Canvas(Modifier.size(sz)) {
        val s = this.size.minDimension
        val sw = s * 0.10f
        val r = s * 0.36f
        val cc = Offset(size.width / 2f, size.height / 2f)
        val cap = androidx.compose.ui.graphics.StrokeCap.Round
        // круговая стрелка «история»: дуга 270° с разрывом сверху, наконечник — по касательной
        val startA = -45f
        val sweepA = 270f
        drawArc(
            color = color, startAngle = startA, sweepAngle = sweepA, useCenter = false,
            topLeft = Offset(cc.x - r, cc.y - r), size = Size(r * 2f, r * 2f),
            style = Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Butt)
        )
        val endRad = Math.toRadians((startA + sweepA).toDouble())
        val ex = cc.x + r * kotlin.math.cos(endRad).toFloat()
        val ey = cc.y + r * kotlin.math.sin(endRad).toFloat()
        val tx = -kotlin.math.sin(endRad).toFloat()
        val ty = kotlin.math.cos(endRad).toFloat()
        val nx = -ty
        val ny = tx
        val len = s * 0.20f
        val wid = len * 0.50f
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(ex + tx * len * 1.10f, ey + ty * len * 1.10f)
            lineTo(ex + nx * wid, ey + ny * wid)
            lineTo(ex - nx * wid, ey - ny * wid)
            close()
        }
        drawPath(path, color)
        drawPath(
            path, color,
            style = androidx.compose.ui.graphics.drawscope.Stroke(sw * 0.5f, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        )
        // стрелки часов
        drawLine(color, cc, Offset(cc.x, cc.y - r * 0.46f), sw, cap = cap)
        drawLine(color, cc, Offset(cc.x + r * 0.34f, cc.y + r * 0.24f), sw, cap = cap)
    }
}

/** Кольцо прогресса 52 dp вокруг иконки. */
@Composable
private fun EpgRing(progress: Float, pulsing: Boolean, done: Boolean) {
    val pulse by rememberInfiniteTransition(label = "epg_pulse").animateFloat(
        initialValue = 0.5f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(675), RepeatMode.Reverse), label = "epg_pulse_v"
    )
    Canvas(Modifier.size(30.dp)) {
        val sw = size.minDimension * 0.085f
        val r = (size.minDimension - sw) / 2f
        val cc = Offset(size.width / 2f, size.height / 2f)
        val trackA = if (pulsing) 0.10f + 0.45f * (pulse - 0.5f) / 0.5f else 0.14f
        val trackC = if (pulsing) Color(0xFF3EA6FF).copy(alpha = trackA) else Color.White.copy(alpha = trackA)
        drawCircle(color = trackC, radius = r, center = cc, style = Stroke(sw))
        val sweep = if (done) 360f else 360f * progress.coerceIn(0f, 1f)
        if (sweep > 0f) {
            drawArc(
                color = if (done) Color(0xFF4CD964) else Color(0xFF3EA6FF),
                startAngle = -90f, sweepAngle = sweep, useCenter = false,
                topLeft = Offset(cc.x - r, cc.y - r), size = Size(r * 2f, r * 2f),
                style = Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            )
        }
    }
}

/** Иконка телепрограммы (TV + строки) в центре кольца; в конце — галка. */
@Composable
private fun EpgIcon(done: Boolean, breathing: Boolean) {
    val pulse by rememberInfiniteTransition(label = "epg_ico").animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(675), RepeatMode.Reverse), label = "epg_ico_v"
    )
    val a = (if (breathing) pulse else 1f) * 0.85f
    Canvas(Modifier.size(15.dp)) {
        val w = size.width
        val h = size.height
        val sw = w * 0.115f
        if (done) {
            val c = Color(0xFF9BE7A8)
            val sw2 = w * 0.14f
            drawLine(c, Offset(w * 0.24f, h * 0.54f), Offset(w * 0.42f, h * 0.72f), sw2, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(c, Offset(w * 0.42f, h * 0.72f), Offset(w * 0.78f, h * 0.30f), sw2, androidx.compose.ui.graphics.StrokeCap.Round)
        } else {
            val col = Color(0xFFF1F3F5).copy(alpha = a)
            val l = w * 0.10f
            val tp = h * 0.20f
            val rw = w * 0.80f
            val rh = h * 0.60f
            drawRoundRect(
                color = col, topLeft = Offset(l, tp), size = Size(rw, rh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.10f), style = Stroke(sw)
            )
            val y1 = tp + rh * 0.30f
            val y2 = tp + rh * 0.52f
            val y3 = tp + rh * 0.74f
            val cap = androidx.compose.ui.graphics.StrokeCap.Round
            drawLine(col, Offset(w * 0.28f, y1), Offset(w * 0.50f, y1), sw, cap)
            drawLine(col, Offset(w * 0.28f, y2), Offset(w * 0.72f, y2), sw, cap)
            drawLine(col, Offset(w * 0.28f, y3), Offset(w * 0.44f, y3), sw, cap)
        }
    }
}

/** Карточка подробного описания передачи (длинное OK в гиде и в плеере) — панель с рамкой. */
@Composable
fun ProgramDetailDialog(
    prog: Program, channelName: String?, now: Long, scroll: ScrollState, osdA: Float = 1f,
    marked: Boolean = false, onToggleMark: (() -> Unit)? = null
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .fillMaxHeight(0.68f)   // карточка описания — не меньше 2/3 высоты экрана
                .clip(Ui.shape(14.dp))
                .background(C.Panel.copy(alpha = 0.90f * osdA))
                .border(1.dp, C.Border, Ui.shape(14.dp))
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    prog.title.ifBlank { "Без названия" },
                    color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                )
                if (marked) {
                    Spacer(Modifier.width(10.dp))
                    Row(
                        Modifier.clip(Ui.shape(99.dp)).background(C.Accent.copy(alpha = 0.16f))
                            .border(1.dp, C.Accent.copy(alpha = 0.5f), Ui.shape(99.dp))
                            .padding(horizontal = 9.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EyeIcon(C.Accent, 15.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Посмотреть", color = C.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(12.dp))
                val sub = buildString {
                    if (!channelName.isNullOrBlank()) { append(channelName); append("   ·   ") }
                    append(fmtTimeRange(prog.start, prog.end))
                    if (prog.end <= now) append("   ·   архив")
                }
                Text(sub, color = C.Accent, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.weight(1f).verticalScroll(scroll)) {
                Text(
                    prog.desc.ifBlank { "Описание отсутствует" },
                    color = if (prog.desc.isBlank()) C.Text2 else C.Text,
                    fontSize = 17.sp, lineHeight = 24.sp
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onToggleMark != null) {
                    val ms = if (marked) "В «Посмотреть» · ◄ — убрать" else "◄ — пометить в «Посмотреть»"
                    Text(
                        ms, color = if (marked) C.Accent else C.Text2.copy(alpha = 0.6f), fontSize = 12.sp,
                        fontWeight = if (marked) FontWeight.SemiBold else FontWeight.Normal
                    )
                    Spacer(Modifier.width(14.dp))
                }
                Text("↑↓ — прокрутка · OK / BACK — закрыть", color = C.Text2.copy(alpha = 0.6f), fontSize = 12.sp)
            }
        }
    }
}

/** Иконка списка «Посмотреть»: глаз со зрачком и ресничками (звезда занята избранным). */
@Composable
fun EyeIcon(color: Color, sz: Dp) {
    Canvas(Modifier.size(sz)) {
        val w = size.width
        val h = size.height
        val sw = w * 0.085f
        val cx = w / 2f
        val cy = h * 0.56f
        val rx = w * 0.43f
        val ry = h * 0.29f
        val tl = Offset(cx - rx, cy - ry)
        val sz2 = Size(rx * 2f, ry * 2f)
        // веко: верхняя и нижняя дуги
        drawArc(color, 180f, 180f, false, topLeft = tl, size = sz2, style = Stroke(sw, cap = StrokeCap.Round))
        drawArc(color, 0f, 180f, false, topLeft = tl, size = sz2, style = Stroke(sw, cap = StrokeCap.Round))
        // зрачок
        drawCircle(color, ry * 0.46f, Offset(cx, cy))
        // реснички сверху
        val lash = w * 0.15f
        drawLine(color, Offset(cx, cy - ry), Offset(cx, cy - ry - lash), sw, cap = StrokeCap.Round)
        drawLine(color, Offset(cx - rx * 0.52f, cy - ry * 0.80f), Offset(cx - rx * 0.68f, cy - ry * 0.80f - lash), sw, cap = StrokeCap.Round)
        drawLine(color, Offset(cx + rx * 0.52f, cy - ry * 0.80f), Offset(cx + rx * 0.68f, cy - ry * 0.80f - lash), sw, cap = StrokeCap.Round)
    }
}

/** Иконка «нет связи»: Wi-Fi перечёркнут. */
@Composable
fun NoNetIcon(color: Color, sz: Dp) {
    Canvas(Modifier.size(sz)) {
        val w = this.size.minDimension
        val sw = w * 0.1f
        val cx = size.width / 2f
        val base = size.height * 0.72f
        for (rf in floatArrayOf(0.17f, 0.31f, 0.45f)) {
            val r = rf * w
            drawArc(
                color, startAngle = -135f, sweepAngle = 90f, useCenter = false,
                topLeft = Offset(cx - r, base - r), size = Size(r * 2f, r * 2f),
                style = Stroke(sw, cap = StrokeCap.Round)
            )
        }
        drawCircle(color, sw * 0.55f, Offset(cx, base - sw * 0.3f))
        // перечёркивание
        drawLine(color, Offset(w * 0.16f, size.height * 0.88f), Offset(w * 0.84f, size.height * 0.10f), sw, cap = StrokeCap.Round)
    }
}

/** Единый стиль ошибок: тёмная панель, красная рамка, значок, красный текст; опционально кольцо-таймер до повтора. */
@Composable
fun ErrorPlaque(
    text: String,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
    netIcon: Boolean = false,
    ringFrac: Float? = null,
    ringText: String? = null,
) {
    Row(
        modifier
            .clip(Ui.shape(12.dp))
            .background(C.Panel.copy(alpha = 0.92f * alpha))
            .border(1.dp, Color(0xFF7A2B2B), Ui.shape(12.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (netIcon) NoNetIcon(Color(0xFFFF6B6B), 22.dp) else WarnIcon(Color(0xFFFF6B6B), 20.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, color = Color(0xFFFF8A8A), fontSize = 15.sp)
        if (ringFrac != null) {
            Spacer(Modifier.width(12.dp))
            Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.minDimension
                    val sw = w * 0.13f
                    val r = (w - sw) / 2f
                    val c = Offset(size.width / 2f, size.height / 2f)
                    drawCircle(Color(0xFF22303F), r, c, style = Stroke(sw))
                    drawArc(
                        color = C.Accent, startAngle = -90f, sweepAngle = -360f * ringFrac.coerceIn(0f, 1f),
                        useCenter = false, topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2f, r * 2f),
                        style = Stroke(sw, cap = StrokeCap.Round)
                    )
                }
                if (ringText != null) {
                    Text(ringText, color = C.Text, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun ErrorBanner(text: String, onDismiss: () -> Unit) {
    LaunchedEffect(text) {
        delay(6000)
        onDismiss()
    }
    Box(Modifier.fillMaxSize().padding(top = 16.dp), contentAlignment = Alignment.TopCenter) {
        ErrorPlaque(text)
    }
}

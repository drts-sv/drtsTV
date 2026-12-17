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
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    var play by remember { mutableStateOf<PlayTarget?>(null) }

    // Нет плейлистов — сразу экран добавления
    LaunchedEffect(model.booted, model.playlists.size, model.syncStage) {
        if (model.booted && model.playlists.isEmpty()) adding = true
        else if (model.booted && model.playlists.isNotEmpty() && model.syncStage == null) adding = false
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
                    active = !guideOpen && !settingsOpen && !adding,
                    onOpenGuide = { guideOpen = true },
                    onOpenSettings = { settingsOpen = true },
                    onClose = { play = null },
                )
            }
            if (adding) {
                AddPlaylistScreen(
                    model,
                    onBack = if (model.playlists.isEmpty()) null else ({ adding = false })
                )
            } else if (settingsOpen) {
                SettingsScreen(model, onBack = { settingsOpen = false }, onAdd = { adding = true })
            } else if (guideOpen) {
                GuideScreen(
                    model = model,
                    onPlay = { ch, prog, arch ->
                        play = PlayTarget(ch, prog, arch)
                        guideOpen = false
                    },
                    onSettings = { guideOpen = false; settingsOpen = true },
                    onClose = { guideOpen = false },
                )
            }
        }

        if (adding && model.syncStage != null) {
            // идёт первичная загрузка — оверлей поверх формы
            SyncOverlay(model.syncStage ?: "")
        }

        if (!adding && model.syncStage != null) {
            SyncOverlay(model.syncStage ?: "")
        }

        // Полупрозрачная анимация фонового обновления телепрограммы
        model.epgStage?.let { EpgUpdateOverlay(it) }

        model.syncError?.let { err ->
            ErrorBanner(err) { model.syncError = null }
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
    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(C.Panel)
                .padding(horizontal = 36.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("drtsTV", color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(stage, color = C.Text, fontSize = 16.sp, modifier = Modifier.padding(top = 10.dp))
            Dots()
        }
    }
}

@Composable
fun EpgUpdateOverlay(stage: String) {
    Box(
        Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomEnd
    ) {
        Text(
            stage,
            color = C.Text, fontSize = 13.sp,
            modifier = Modifier
                .padding(16.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(C.Panel.copy(alpha = 0.80f))
                .border(1.dp, C.Border, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 5.dp)
        )
    }
}

/** Карточка подробного описания передачи (длинное OK в гиде и в плеере). */
@Composable
fun ProgramDetailDialog(prog: Program, channelName: String?, now: Long, scroll: ScrollState) {
    Box(
        Modifier.fillMaxSize().background(C.Scrim).padding(horizontal = 110.dp, vertical = 60.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .fillMaxWidth().fillMaxHeight(0.9f)
                .clip(RoundedCornerShape(16.dp))
                .background(C.Panel)
                .border(1.dp, C.Border, RoundedCornerShape(16.dp))
                .padding(horizontal = 30.dp, vertical = 24.dp)
        ) {
            Text(
                prog.title.ifBlank { "Без названия" },
                color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            val sub = buildString {
                if (!channelName.isNullOrBlank()) { append(channelName); append("   ·   ") }
                append(fmtTimeRange(prog.start, prog.end))
                if (prog.end <= now) append("   ·   архив")
            }
            Text(sub, color = C.Accent, fontSize = 16.sp)
            Spacer(Modifier.height(16.dp))
            Column(Modifier.weight(1f).verticalScroll(scroll)) {
                Text(
                    prog.desc.ifBlank { "Описание отсутствует" },
                    color = if (prog.desc.isBlank()) C.Text2 else C.Text,
                    fontSize = 18.sp, lineHeight = 26.sp
                )
            }
            Spacer(Modifier.height(10.dp))
            Text("↑↓ — прокрутка · OK / BACK — закрыть", color = C.Text2.copy(alpha = 0.6f), fontSize = 13.sp)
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
        Text(
            text,
            color = Color(0xFFFFB4B4),
            fontSize = 15.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF5A1E1E))
                .padding(horizontal = 20.dp, vertical = 10.dp)
        )
    }
}

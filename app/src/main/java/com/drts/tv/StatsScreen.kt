package com.drts.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drts.tv.data.StatRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val STAT_DAYS = 14

private fun fmtDur(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    return when {
        h > 0 -> "$h ч $m м"
        m > 0 -> "$m м ${s % 60} с"
        else -> "$s с"
    }
}

/** Статистика просмотров и сбоев по каналам: спарклайны за 14 дней. */
@Composable
fun StatsScreen(model: AppModel, onBack: () -> Unit) {
    val focus = remember { FocusRequester() }
    var rootFocus by remember { mutableStateOf(false) }
    var rows by remember { mutableStateOf<List<StatRow>>(emptyList()) }
    var days by remember { mutableStateOf<Map<String, LongArray>>(emptyMap()) }
    var fdays by remember { mutableStateOf<Map<String, IntArray>>(emptyMap()) }
    var loaded by remember { mutableStateOf(false) }
    var sel by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val glassA = 0.88f - model.glassBlur * 0.012f

    val failText = remember { mutableStateOf("") }
    val sdf = remember { SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()) }
    LaunchedEffect(Unit) {
        val d = runCatching {
            withContext(Dispatchers.IO) {
                Triple(model.db.statsRows(), model.db.daysMs(STAT_DAYS), model.db.failDays(STAT_DAYS))
            }
        }.getOrNull()
        if (d != null) { rows = d.first; days = d.second; fdays = d.third }
        else failText.value = "Не удалось прочитать статистику"
        loaded = true
    }
    DisposableEffect(Unit) {
        val token = BackHub.push { onBack() }
        onDispose { BackHub.remove(token) }
    }
    LaunchedEffect(Unit) {
        repeat(30) {
            if (rootFocus) return@LaunchedEffect
            try { focus.requestFocus() } catch (_: Exception) {}
            delay(200)
        }
    }
    LaunchedEffect(sel, rows.size) {
        if (rows.isNotEmpty()) runCatching { listState.animateScrollToItem(sel.coerceIn(0, rows.size - 1)) }
    }

    val totalMs = rows.sumOf { it.ms }
    val totalFails = rows.sumOf { it.fails }
    val daysOk = rows.count { it.ms > 0 }

    Box(
        Modifier
            .fillMaxSize()
            .background(C.Scrim)
            .onFocusChanged { rootFocus = it.isFocused }
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                        if (rows.isNotEmpty()) sel = (sel - 1 + rows.size) % rows.size
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (rows.isNotEmpty()) sel = (sel + 1) % rows.size
                        true
                    }
                    android.view.KeyEvent.KEYCODE_BACK -> { onBack(); true }
                    else -> false
                }
            }
    ) {
        Column(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth(0.94f).fillMaxHeight(0.92f)
                .clip(Ui.shape(18.dp))
                .background(
                    BrushHolder.glass(glassA)
                )
                .border(1.dp, C.Border.copy(alpha = 0.9f - model.glassBlur * 0.03f), Ui.shape(18.dp))
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("drtsTV", color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(16.dp))
                Text("Статистика просмотров", color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text(
                    "14 дней: ${fmtDur(totalMs)} · каналов $daysOk · сбоев $totalFails",
                    color = C.Text2, fontSize = 14.sp
                )
            }
            Spacer(Modifier.height(12.dp))
            if (loaded && rows.isEmpty()) {
                Text(
                    failText.value.ifEmpty { "Статистики пока нет — она появится после просмотра каналов" },
                    color = C.Text2, fontSize = 16.sp
                )
            } else {
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 4.dp)) {
                    Text("Канал", color = C.Text2, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text("Просмотр по дням", color = C.Text2, fontSize = 12.sp, modifier = Modifier.width(190.dp))
                    Text("Сбои", color = C.Text2, fontSize = 12.sp, modifier = Modifier.width(80.dp))
                    Text("Буфер", color = C.Text2, fontSize = 12.sp, modifier = Modifier.width(96.dp))
                }
                LazyColumn(Modifier.weight(1f), state = listState) {
                    itemsIndexed(rows, key = { i, r -> "${r.name}#$i" }) { i, r ->
                        val on = i == sel
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(Ui.shape(10.dp))
                                .background(if (on) C.Panel2 else Color.Transparent)
                                .then(
                                    if (on) Modifier.border(2.dp, C.Accent.copy(alpha = 0.45f), Ui.shape(10.dp))
                                    else Modifier
                                )
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    r.name,
                                    color = if (on) C.Accent else C.Text,
                                    fontSize = 16.sp, fontWeight = FontWeight.Medium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${fmtDur(r.ms)} · сеансов ${r.cnt} · " +
                                        (if (r.lastAt > 0) "последний " + sdf.format(Date(r.lastAt)) else "не смотрели"),
                                    color = C.Text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            Sparkline(
                                values = days[r.name]?.map { it.toFloat() } ?: emptyList(),
                                color = if (on) C.Accent else C.Accent.copy(alpha = 0.75f),
                                modifier = Modifier.width(180.dp).height(34.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Sparkline(
                                values = fdays[r.name]?.map { it.toFloat() } ?: emptyList(),
                                color = Color(0xFFFF6B6B),
                                modifier = Modifier.width(72.dp).height(34.dp),
                                showZero = true
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (r.fails > 0) "${r.fails}" else "—",
                                color = if (r.fails > 0) Color(0xFFFF8A80) else C.Text2,
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(34.dp)
                            )
                            val f14 = fdays[r.name]?.sum() ?: 0
                            val rec = bufRecommendation(r.cnt, f14)
                            val recTxt = if (rec == 0) "—" else "$rec с"
                            val recCol = when {
                                rec <= 15 -> Color(0xFF7BD88F)
                                rec == 30 -> Color(0xFFFFC857)
                                else -> Color(0xFFFF8A80)
                            }
                            Text(
                                recTxt,
                                color = if (on) recCol else recCol.copy(alpha = 0.85f),
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(96.dp)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Буфер — рекомендация по сбоям за 14 дней: 0 → 8 с, ≤10% сеансов → 15 с, ≤30% → 30 с, больше → 60 с.   ▲▼ — по каналам, BACK — назад",
                color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp
            )
        }
    }
}

/** Спарклайн: столбики по дням, шкала от максимума ряда. */
@Composable
private fun Sparkline(values: List<Float>, color: Color, modifier: Modifier, showZero: Boolean = false) {
    Canvas(modifier) {
        val n = values.size
        if (n == 0) {
            if (showZero) {
                drawRoundRect(
                    color = color.copy(alpha = 0.25f),
                    topLeft = Offset(0f, size.height - 2f),
                    size = Size(size.width, 2f),
                    cornerRadius = CornerRadius(1f, 1f)
                )
            }
            return@Canvas
        }
        val maxV = values.maxOrNull()?.coerceAtLeast(0f) ?: 0f
        val gap = 2f
        val bw = ((size.width - gap * (n - 1)) / n).coerceAtLeast(1f)
        for (i in values.indices) {
            val v = values[i]
            val h = if (maxV > 0f) (v / maxV) * (size.height - 2f) else 0f
            val x = i * (bw + gap)
            val today = i == values.lastIndex
            val col = if (today) color else color.copy(alpha = 0.55f)
            if (h > 0.5f) {
                drawRoundRect(
                    color = col,
                    topLeft = Offset(x, size.height - h),
                    size = Size(bw, h),
                    cornerRadius = CornerRadius(2f, 2f)
                )
            } else {
                drawRoundRect(
                    color = color.copy(alpha = 0.18f),
                    topLeft = Offset(x, size.height - 2f),
                    size = Size(bw, 2f),
                    cornerRadius = CornerRadius(1f, 1f)
                )
            }
        }
    }
}

/** Фон стекла (тот же градиент, что в настройках). */
private object BrushHolder {
    fun glass(a: Float) = androidx.compose.ui.graphics.Brush.verticalGradient(
        listOf(C.Panel2.copy(alpha = a), C.Panel.copy(alpha = a))
    )
}

package com.drts.tv

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.io.File

/**
 * Свой файловый браузер: на Android TV штатный SAF (OPEN_DOCUMENT) — заглушка «действие не поддерживается»,
 * поэтому папки и .m3u/.m3u8 перебираем сами. Доступ: Android 9 — READ/WRITE_EXTERNAL_STORAGE,
 * Android 11+ — «Доступ ко всем файлам» (MANAGE_EXTERNAL_STORAGE).
 */
private fun hasFilesAccess(ctx: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
    else ctx.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

private data class FsEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long = 0,
)

private fun fsRoots(ctx: Context): List<FsEntry> {
    val out = mutableListOf<FsEntry>()
    // Бэкапы приложения лежат в приватной папке (там логины/пароли) — сюда тоже заглядываем.
    runCatching {
        val b = File(ctx.filesDir, "backups")
        if (b.isDirectory) out += FsEntry("Бэкапы drtsTV", b.absolutePath, true)
    }
    runCatching {
        val ext = Environment.getExternalStorageDirectory()
        if (ext != null && ext.exists()) out += FsEntry("Внутренняя память", ext.absolutePath, true)
    }
    runCatching {
        File("/storage").listFiles()
            ?.filter { it.isDirectory && it.name !in setOf("emulated", "self", "sdcard", "runtime") }
            ?.sortedBy { it.name.lowercase() }
            ?.forEach { out += FsEntry("USB · ${it.name}", it.absolutePath, true) }
    }
    return out
}

private fun listDir(dir: File, exts: List<String>): List<FsEntry> {
    val kids = runCatching { dir.listFiles() }.getOrNull()?.toList().orEmpty()
    val dirs = kids.filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }
    val files = kids.filter {
        it.isFile && exts.any { e -> it.name.endsWith(e, true) }
    }.sortedBy { it.name.lowercase() }
    return dirs.map { FsEntry(it.name, it.absolutePath, true) } +
        files.map { FsEntry(it.name, it.absolutePath, false, it.length()) }
}

private fun fmtBytes(n: Long): String =
    if (n >= 1024 * 1024) "%.1f МБ".format(n / 1024.0 / 1024.0) else "${n / 1024} КБ"

@Composable
fun FilePickerScreen(onPick: (File) -> Unit, onCancel: () -> Unit, exts: List<String> = listOf(".m3u", ".m3u8")) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(hasFilesAccess(ctx)) }
    var stack by remember { mutableStateOf(listOf<String>()) }
    var sel by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    var rootFocus by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasFilesAccess(ctx)
    }
    // на Android 11+ доступ выдаётся на системном экране: проверяем при возврате в приложение,
    // а не бесконечным опросом каждые 500 мс
    val act = ctx as? androidx.lifecycle.LifecycleOwner
    DisposableEffect(act) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            if (ev == androidx.lifecycle.Lifecycle.Event.ON_RESUME) granted = hasFilesAccess(ctx)
        }
        act?.lifecycle?.addObserver(obs)
        onDispose { act?.lifecycle?.removeObserver(obs) }
    }
    val entries: List<FsEntry> = remember(stack, granted) {
        when {
            !granted -> emptyList()
            stack.isEmpty() -> fsRoots(ctx)
            else -> listDir(File(stack.last()), exts)
        }
    }
    LaunchedEffect(stack) { sel = 0 }
    LaunchedEffect(sel) { if (sel > 4) listState.animateScrollToItem(sel - 4) }

    LaunchedEffect(Unit) { try { focus.requestFocus() } catch (_: Exception) {} }
    LaunchedEffect(rootFocus) {
        if (rootFocus) return@LaunchedEffect
        repeat(40) {
            if (rootFocus) return@LaunchedEffect
            try { focus.requestFocus() } catch (_: Exception) {}
            delay(250)
        }
    }
    DisposableEffect(Unit) {
        val token = BackHub.push {
            if (stack.isNotEmpty()) stack = stack.dropLast(1) else onCancel()
        }
        onDispose { BackHub.remove(token) }
    }

    fun askAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                runCatching {
                    ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        } else {
            permLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(C.Bg, C.Bg2)))
            .onFocusChanged { rootFocus = it.isFocused }
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> { sel = (sel - 1).coerceAtLeast(0); true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { sel = (sel + 1).coerceAtMost((entries.size - 1).coerceAtLeast(0)); true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                        // автоповтор OK не должен множить действия (копирование, добавление, системные настройки)
                        if (ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                        if (!granted) askAccess()
                        else entries.getOrNull(sel)?.let { e ->
                            if (e.isDir) stack = stack + e.path else onPick(File(e.path))
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (stack.isNotEmpty()) stack = stack.dropLast(1)
                        true
                    }
                    else -> false
                }
            }
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("drtsTV", color = C.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(14.dp))
                Text("Файл плейлиста", color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (stack.isEmpty()) "Хранилища" else stack.last(),
                color = C.Text2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(12.dp))

            if (!granted) {
                Text(
                    "Нужен доступ к файлам: без него .m3u / .m3u8 на флешке и в «Загрузках» не видны",
                    color = C.Text, fontSize = 16.sp
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier
                        .clip(Ui.shape(10.dp))
                        .background(C.Accent)
                        .padding(horizontal = 22.dp, vertical = 12.dp)
                ) {
                    Text("Разрешить доступ  ·  OK", color = C.OnAccent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            } else if (entries.isEmpty()) {
                Text(
                    if (stack.isEmpty()) "Нет доступных хранилищ" else "Здесь нет папок и файлов " + exts.joinToString(" / "),
                    color = C.Text2, fontSize = 15.sp
                )
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(entries) { i, e ->
                        val on = i == sel
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(Ui.shape(10.dp))
                                .background(if (on) C.Panel2 else C.Panel)
                                .then(if (on) Modifier.border(2.dp, C.Accent, Ui.shape(10.dp)) else Modifier)
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                e.name,
                                color = C.Text, fontSize = 17.sp,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                if (e.isDir) "папка ›" else fmtBytes(e.size),
                                color = if (on) C.Accent else C.Text2, fontSize = 14.sp
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "▲▼ — выбор   OK — открыть папку / выбрать файл   ◄ или BACK — наверх",
                color = C.Text2.copy(alpha = 0.7f), fontSize = 12.sp
            )
        }
    }
}

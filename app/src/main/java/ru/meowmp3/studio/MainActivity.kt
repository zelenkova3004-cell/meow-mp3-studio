package ru.meowmp3.studio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.media.MediaMetadataRetriever
import android.media.MediaCodec
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Night = Color(0xFF090711)
private val Surface = Color(0xFF171222)
private val Surface2 = Color(0xFF211832)
private val Violet = Color(0xFFB66CFF)
private val Pink = Color(0xFFFF62C7)
private val Soft = Color(0xFFB9AEC9)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MeowStudio(this) }
    }
}

@Composable
private fun MeowStudio(context: Context) {
    val prefs = remember { context.getSharedPreferences("studio", Context.MODE_PRIVATE) }
    var page by remember { mutableStateOf("Главная") }
    var title by remember { mutableStateOf(prefs.getString("title", "Моя первая песня") ?: "Моя первая песня") }
    var lyrics by remember { mutableStateOf(prefs.getString("lyrics", "") ?: "") }
    var recording by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Всё готово к творчеству") }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var currentRecordingFile by remember { mutableStateOf<File?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playingFile by remember { mutableStateOf<String?>(null) }
    var recordings by remember { mutableStateOf(loadRecordings(context)) }
    var permissionPending by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var recordingStartedAt by remember { mutableLongStateOf(0L) }
    var accumulatedMs by remember { mutableLongStateOf(0L) }
    var inputLevel by remember { mutableFloatStateOf(0f) }
    var renameTarget by remember { mutableStateOf<File?>(null) }
    var deleteTarget by remember { mutableStateOf<File?>(null) }
    var renameValue by remember { mutableStateOf("") }

    fun stopPlayback() {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        playingFile = null
    }

    fun playFile(file: File) {
        if (playingFile == file.absolutePath) { stopPlayback(); return }
        stopPlayback()
        try {
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    try { it.release() } catch (_: Exception) {}
                    player = null
                    playingFile = null
                }
                prepare()
                start()
            }
            playingFile = file.absolutePath
        } catch (e: Exception) {
            stopPlayback()
            status = "Не удалось воспроизвести запись: ${e.localizedMessage ?: "ошибка файла"}"
        }
    }

    fun startRecording() {
        var outputFile: File? = null
        try {
            stopPlayback()
            val folder = File(context.filesDir, "recordings").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
            val safeTitle = title.trim().replace(Regex("[^\\p{L}\\p{N}_-]"), "_").take(40).ifBlank { "Запись" }
            val output = File(folder, "${safeTitle}_${stamp}_take${(recordings.count { it.name.startsWith("${safeTitle}_") } + 1)}.m4a")
            outputFile = output
            val r = createRecorder(context)
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(192000)
            r.setOutputFile(output.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            currentRecordingFile = output
            recording = true
            paused = false
            elapsedMs = 0L
            accumulatedMs = 0L
            recordingStartedAt = SystemClock.elapsedRealtime()
            inputLevel = 0f
            status = "Идёт запись. Можно поставить её на паузу."
        } catch (e: Exception) {
            try { recorder?.release() } catch (_: Exception) {}
            recorder = null
            outputFile?.delete()
            currentRecordingFile = null
            recording = false
            paused = false
            status = "Не удалось начать запись: ${e.localizedMessage ?: "проверь микрофон"}"
        }
    }

    fun pauseOrResume() {
        val r = recorder ?: return
        if (Build.VERSION.SDK_INT < 24) {
            status = "Пауза записи недоступна на этой версии Android."
            return
        }
        try {
            if (paused) {
                r.resume()
                recordingStartedAt = SystemClock.elapsedRealtime()
                paused = false
                status = "Запись продолжается"
            } else {
                r.pause()
                accumulatedMs += (SystemClock.elapsedRealtime() - recordingStartedAt).coerceAtLeast(0L)
                paused = true
                status = "Запись на паузе"
                inputLevel = 0f
            }
        } catch (e: Exception) {
            status = "Не удалось изменить состояние записи: ${e.localizedMessage ?: "ошибка"}"
        }
    }

    fun finishRecording() {
        val file = currentRecordingFile
        try {
            recorder?.stop()
            status = "Дубль сохранён"
        } catch (_: Exception) {
            file?.delete()
            status = "Запись не сохранилась. Возможно, она была слишком короткой."
        } finally {
            try { recorder?.release() } catch (_: Exception) {}
            recorder = null
            currentRecordingFile = null
            recording = false
            paused = false
            inputLevel = 0f
            recordings = loadRecordings(context)
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (permissionPending && granted) startRecording()
        else if (!granted) status = "Для записи нужно разрешить доступ к микрофону в настройках Android."
        permissionPending = false
    }

    LaunchedEffect(recording, paused) {
        while (isActive && recording) {
            if (!paused) {
                elapsedMs = accumulatedMs + (SystemClock.elapsedRealtime() - recordingStartedAt).coerceAtLeast(0L)
                inputLevel = try { ((recorder?.maxAmplitude ?: 0) / 32767f).coerceIn(0f, 1f) } catch (_: Exception) { 0f }
            }
            delay(120)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try { recorder?.release() } catch (_: Exception) {}
            try { player?.release() } catch (_: Exception) {}
        }
    }

    fun refreshFiles() { recordings = loadRecordings(context) }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Violet, background = Night, surface = Surface,
        onPrimary = Color.White, onBackground = Color.White, onSurface = Color.White
    )) {
        Scaffold(
            containerColor = Night,
            bottomBar = {
                NavigationBar(containerColor = Surface, contentColor = Soft) {
                    listOf("Главная" to Icons.Default.Home, "Запись" to Icons.Default.Mic,
                        "Монтаж" to Icons.Default.GraphicEq, "ИИ" to Icons.Default.AutoAwesome,
                        "Проекты" to Icons.Default.Folder).forEach { (label, icon) ->
                        NavigationBarItem(
                            selected = page == label,
                            onClick = { page = label },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label, fontSize = 10.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Violet, selectedTextColor = Violet,
                                indicatorColor = Violet.copy(alpha = .14f),
                                unselectedIconColor = Soft, unselectedTextColor = Soft
                            )
                        )
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Header(onSettings = { page = "Настройки" })
                when (page) {
                    "Главная" -> HomeScreen(
                        title, { title = it; prefs.edit().putString("title", it).apply() },
                        lyrics, { lyrics = it; prefs.edit().putString("lyrics", it).apply() },
                        status, recordings, recording, paused, elapsedMs, inputLevel,
                        onRecord = {
                            if (recording) finishRecording()
                            else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                            else { permissionPending = true; micPermission.launch(Manifest.permission.RECORD_AUDIO) }
                        },
                        onPause = { pauseOrResume() },
                        onNavigate = { page = it },
                        onPlay = { playFile(it) }, playingFile = playingFile
                    )
                    "Запись" -> RecordingScreen(
                        title, { title = it; prefs.edit().putString("title", it).apply() },
                        lyrics, { lyrics = it; prefs.edit().putString("lyrics", it).apply() },
                        recording, paused, elapsedMs, inputLevel, status,
                        onRecord = {
                            if (recording) finishRecording()
                            else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                            else { permissionPending = true; micPermission.launch(Manifest.permission.RECORD_AUDIO) }
                        },
                        onPause = { pauseOrResume() }
                    )
                    "Проекты" -> ProjectsScreen(
                        recordings, playingFile, onPlay = { playFile(it) },
                        onRename = { file -> renameTarget = file; renameValue = file.nameWithoutExtension },
                        onDelete = { file -> deleteTarget = file }
                    )
                    "Монтаж" -> AudioEditorScreen(context, recordings, status) { status = it }
                    "ИИ" -> FeatureScreen("meow AI", "Твой музыкальный помощник", "Подключение настоящих моделей для идей мелодий, битов, аранжировок и анализа вокала запланировано отдельно. Генерация пока не имитируется.", Icons.Default.AutoAwesome)
                    "Настройки" -> FeatureScreen("Настройки", "Настройки студии", "Записи хранятся во внутренней памяти приложения. Для записи требуется разрешение на микрофон. Не удаляй данные приложения, если хочешь сохранить свои дубли.", Icons.Default.Settings)
                    else -> FeatureScreen("Обработка голоса", "Твоё звучание — под твоим контролем", "Автотюн и эффекты будут добавлены после появления безопасной системы обработки копий. Оригинальные дубли останутся нетронутыми.", Icons.Default.Tune)
                }
            }
        }
    }

    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Переименовать дубль") },
            text = { OutlinedTextField(value = renameValue, onValueChange = { renameValue = it }, singleLine = true, label = { Text("Название") }) },
            confirmButton = {
                TextButton(onClick = {
                    val old = renameTarget
                    val clean = renameValue.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").take(70)
                    if (old != null && clean.isNotBlank()) {
                        val target = File(old.parentFile, "$clean.${old.extension}")
                        if (target.absolutePath == old.absolutePath || (!target.exists() && old.renameTo(target))) {
                            status = "Дубль переименован"
                            refreshFiles()
                        } else status = "Не удалось переименовать: файл с таким именем уже существует"
                    }
                    renameTarget = null
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Отмена") } }
        )
    }
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Удалить запись?") },
            text = { Text("Файл будет удалён с устройства. Это действие нельзя отменить.") },
            confirmButton = {
                TextButton(onClick = {
                    val file = deleteTarget
                    if (file != null && file.absolutePath != playingFile) {
                        status = if (file.delete()) "Запись удалена" else "Не удалось удалить файл"
                        refreshFiles()
                    } else if (file?.absolutePath == playingFile) status = "Сначала останови воспроизведение этой записи"
                    deleteTarget = null
                }) { Text("Удалить", color = Color(0xFFFF789B)) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun Header(onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).background(Brush.linearGradient(listOf(Violet, Color(0xFF6426C9))), RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Headphones, null, tint = Color.White, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column {
            Text("meow.mp3", fontSize = 21.sp, fontWeight = FontWeight.Black, letterSpacing = (-.6).sp)
            Text("STUDIO  •  RECORDING WORKFLOW", color = Violet, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.0.sp)
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Настройки", tint = Soft) }
    }
}

@Composable
private fun HomeScreen(
    title: String, onTitle: (String) -> Unit, lyrics: String, onLyrics: (String) -> Unit,
    status: String, recordings: List<File>, recording: Boolean, paused: Boolean, elapsedMs: Long, inputLevel: Float,
    onRecord: () -> Unit, onPause: () -> Unit, onNavigate: (String) -> Unit,
    onPlay: (File) -> Unit, playingFile: String?
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 17.dp), contentPadding = PaddingValues(bottom = 22.dp)) {
        item {
            Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF32145C), Color(0xFF171126), Color(0xFF25113B))), RoundedCornerShape(24.dp)).padding(18.dp)) {
                Column {
                    Text("ТВОЯ МУЗЫКА НАЧИНАЕТСЯ ЗДЕСЬ", color = Color(0xFFD8B6FF), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                    Text("Привет, артист!", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 7.dp))
                    Text("Записывай идеи. Создавай своё звучание.", color = Soft, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    Row(Modifier.padding(top = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.GraphicEq, null, tint = Violet, modifier = Modifier.size(26.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("Твоя студия всегда с тобой", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Text("НОВЫЙ ТРЕК", color = Soft, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
            Card(colors = CardDefaults.cardColors(containerColor = Surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(14.dp)) {
                    OutlinedTextField(value = title, onValueChange = onTitle, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Название песни") }, shape = RoundedCornerShape(13.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Violet, focusedLabelColor = Violet, unfocusedBorderColor = Surface2))
                    OutlinedTextField(value = lyrics, onValueChange = onLyrics, modifier = Modifier.fillMaxWidth().height(135.dp).padding(top = 9.dp),
                        label = { Text("Текст песни") }, shape = RoundedCornerShape(13.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Violet, focusedLabelColor = Violet, unfocusedBorderColor = Surface2))
                    Text("Название и текст сохраняются автоматически.", color = Soft, fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
            Spacer(Modifier.height(14.dp))
            Button(onClick = onRecord, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(17.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (recording) Color(0xFFB93F70) else Violet)) {
                Icon(if (recording) Icons.Default.Stop else Icons.Default.Mic, null)
                Spacer(Modifier.width(9.dp))
                Text(if (recording) "ОСТАНОВИТЬ И СОХРАНИТЬ" else "ЗАПИСАТЬ ВОКАЛ", fontWeight = FontWeight.ExtraBold)
            }
            if (recording) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime(elapsedMs), color = Color.White, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text(if (paused) "ПАУЗА" else "ЗАПИСЬ", color = Pink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onPause, enabled = Build.VERSION.SDK_INT >= 24) { Text(if (paused) "Продолжить" else "Пауза") }
                }
                LinearProgressIndicator(progress = { inputLevel }, modifier = Modifier.fillMaxWidth().height(5.dp), color = Pink, trackColor = Surface2)
            }
            Text(status, color = Soft, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp, start = 3.dp))
            Text("БЫСТРЫЙ ДОСТУП", color = Soft, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp, modifier = Modifier.padding(top = 20.dp, bottom = 9.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                QuickTile("Запись", Icons.Default.Mic, Modifier.weight(1f)) { onNavigate("Запись") }
                QuickTile("Монтаж", Icons.Default.ContentCut, Modifier.weight(1f)) { onNavigate("Монтаж") }
                QuickTile("meow AI", Icons.Default.AutoAwesome, Modifier.weight(1f)) { onNavigate("ИИ") }
            }
            Text("ПОСЛЕДНИЕ ДУБЛИ", color = Soft, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp, modifier = Modifier.padding(top = 21.dp, bottom = 8.dp))
        }
        if (recordings.isEmpty()) item { EmptyState() }
        else items(recordings.take(5), key = { it.absolutePath }) { file -> RecordingRow(file, playingFile == file.absolutePath, onPlay) }
    }
}

@Composable
private fun RecordingScreen(
    title: String, onTitle: (String) -> Unit, lyrics: String, onLyrics: (String) -> Unit,
    recording: Boolean, paused: Boolean, elapsedMs: Long, inputLevel: Float, status: String,
    onRecord: () -> Unit, onPause: () -> Unit
) {
    val scroll = rememberScrollState()
    var autoScroll by remember { mutableStateOf(false) }
    LaunchedEffect(autoScroll, recording, paused, lyrics) {
        while (autoScroll && recording && !paused && isActive) {
            scroll.animateScrollTo(scroll.maxValue)
            delay(1600)
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 17.dp)) {
        Text("ЗАПИСЬ ВОКАЛА", color = Soft, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        Text("Твой дубль", fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
        OutlinedTextField(value = title, onValueChange = onTitle, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Название песни") }, colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Violet))
        Card(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp), colors = CardDefaults.cardColors(containerColor = Surface), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("ТЕКСТ ПЕСНИ", color = Violet, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { autoScroll = !autoScroll }) {
                        Icon(if (autoScroll) Icons.Default.Pause else Icons.Default.VerticalAlignBottom, null, tint = Violet, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (autoScroll) "Стоп прокрутка" else "Автопрокрутка", fontSize = 10.sp)
                    }
                }
                if (lyrics.isBlank()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("Добавь текст песни на главной странице — он появится здесь.", color = Soft, fontSize = 13.sp)
                    }
                } else {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
                        Text(lyrics, color = Color.White, fontSize = 19.sp, lineHeight = 31.sp)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(formatTime(elapsedMs), fontSize = 25.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(if (recording) if (paused) "НА ПАУЗЕ" else "● ЗАПИСЬ" else "ГОТОВ К ЗАПИСИ",
                color = if (recording) Pink else Soft, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        if (recording) {
            LinearProgressIndicator(progress = { inputLevel }, modifier = Modifier.fillMaxWidth().height(7.dp).padding(top = 2.dp), color = Pink, trackColor = Surface2)
        } else {
            Row(Modifier.fillMaxWidth().height(7.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(28) { i -> Box(Modifier.weight(1f).height((5 + (i * 13 % 19)).dp).background(Violet.copy(alpha = .45f), CircleShape)) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (recording) {
                OutlinedButton(onClick = onPause, enabled = Build.VERSION.SDK_INT >= 24, modifier = Modifier.weight(1f).height(54.dp)) {
                    Icon(if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, null)
                    Spacer(Modifier.width(5.dp)); Text(if (paused) "Дальше" else "Пауза")
                }
            }
            Button(onClick = onRecord, modifier = Modifier.weight(1.5f).height(54.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (recording) Color(0xFFB93F70) else Violet)) {
                Icon(if (recording) Icons.Default.Stop else Icons.Default.Mic, null)
                Spacer(Modifier.width(7.dp)); Text(if (recording) "Сохранить дубль" else "Начать запись")
            }
        }
        Text(status, color = Soft, fontSize = 10.sp, modifier = Modifier.padding(bottom = 8.dp))
    }
}

@Composable
private fun QuickTile(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.background(Surface, RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = Violet, modifier = Modifier.size(23.dp))
        Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 7.dp))
    }
}

@Composable
private fun RecordingRow(file: File, playing: Boolean, onPlay: (File) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Surface, RoundedCornerShape(15.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).background(Violet.copy(alpha = .15f), RoundedCornerShape(12.dp)).clickable { onPlay(file) }, contentAlignment = Alignment.Center) {
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Violet)
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f).clickable { onPlay(file) }) {
            Text(file.nameWithoutExtension, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text("${file.length() / 1024} КБ  •  ${SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(file.lastModified()))}", color = Soft, fontSize = 10.sp)
        }
        Icon(Icons.Default.GraphicEq, null, tint = if (playing) Pink else Soft, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun EmptyState() {
    Column(Modifier.fillMaxWidth().background(Surface, RoundedCornerShape(16.dp)).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.LibraryMusic, null, tint = Violet, modifier = Modifier.size(32.dp))
        Text("Пока нет дублей", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 7.dp))
        Text("Первая запись появится здесь", color = Soft, fontSize = 11.sp)
    }
}

@Composable
private fun ProjectsScreen(
    files: List<File>, playingFile: String?, onPlay: (File) -> Unit,
    onRename: (File) -> Unit, onDelete: (File) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Text("Мои дубли", fontSize = 25.sp, fontWeight = FontWeight.ExtraBold)
        Text("${files.size} аудиозаписей на этом устройстве", color = Soft, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 15.dp))
        if (files.isEmpty()) EmptyState() else LazyColumn {
            items(files, key = { it.absolutePath }) { file ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Surface, RoundedCornerShape(15.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onPlay(file) }) { Icon(if (playingFile == file.absolutePath) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Violet) }
                    Column(Modifier.weight(1f).clickable { onPlay(file) }) {
                        Text(file.nameWithoutExtension, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text("${file.length() / 1024} КБ · ${SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(file.lastModified()))}", color = Soft, fontSize = 10.sp)
                    }
                    IconButton(onClick = { onRename(file) }) { Icon(Icons.Default.Edit, "Переименовать", tint = Soft) }
                    IconButton(onClick = { onDelete(file) }) { Icon(Icons.Default.DeleteOutline, "Удалить", tint = Color(0xFFFF789B)) }
                }
            }
        }
    }
}

@Composable
private fun FeatureScreen(title: String, subtitle: String, description: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Column(Modifier.fillMaxSize().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(82.dp).background(Brush.linearGradient(listOf(Violet, Color(0xFF6426C9))), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(38.dp))
        }
        Text(title, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 18.dp))
        Text(subtitle, color = Violet, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 5.dp))
        Text(description, color = Soft, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 14.dp))
        Text("В ПЛАНЕ РАЗРАБОТКИ", color = Violet, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp,
            modifier = Modifier.padding(top = 20.dp).background(Violet.copy(alpha = .12f), RoundedCornerShape(30.dp)).padding(horizontal = 15.dp, vertical = 9.dp))
    }
}

private fun loadRecordings(context: Context): List<File> =
    File(context.filesDir, "recordings").listFiles()?.filter { it.isFile && it.extension.equals("m4a", true) }?.sortedByDescending { it.lastModified() } ?: emptyList()

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.getDefault(), "%02d:%02d", total / 60, total % 60)
}

@Suppress("DEPRECATION")
private fun createRecorder(context: Context): MediaRecorder =
    if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()


@Composable
private fun AudioEditorScreen(
    context: Context,
    recordings: List<File>,
    status: String,
    onStatus: (String) -> Unit
) {
    var selected by remember(recordings) { mutableStateOf(recordings.firstOrNull()) }
    var durationMs by remember(selected) { mutableLongStateOf(selected?.let { audioDuration(it) } ?: 0L) }
    var positionMs by remember(selected) { mutableLongStateOf(0L) }
    var trimStart by remember(selected) { mutableFloatStateOf(0f) }
    var trimEnd by remember(selected) { mutableFloatStateOf(durationMs.toFloat()) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var trimming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun stop() {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        playing = false
        positionMs = 0L
    }

    fun startPlayback() {
        val file = selected ?: return
        try {
            stop()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    try { it.release() } catch (_: Exception) {}
                    player = null
                    playing = false
                    positionMs = 0L
                }
                prepare()
                seekTo(positionMs.toInt())
                start()
            }
            playing = true
        } catch (e: Exception) {
            stop()
            onStatus("Ошибка воспроизведения: ${e.localizedMessage ?: "неизвестная ошибка"}")
        }
    }

    DisposableEffect(selected) {
        onDispose { stop() }
    }

    LaunchedEffect(playing) {
        while (playing && isActive) {
            positionMs = try { player?.currentPosition?.toLong() ?: 0L } catch (_: Exception) { 0L }
            delay(100)
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 17.dp)) {
        Text("АУДИОМОНТАЖ", color = Soft, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        Text("Редактор дублей", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
        if (recordings.isEmpty()) {
            EmptyState()
            Text("Сначала запиши вокал — затем сможешь выбрать его здесь.", color = Soft, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
        } else {
            Text("ВЫБЕРИ ЗАПИСЬ", color = Soft, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
            recordings.forEach { file ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp)
                        .background(if (selected == file) Surface2 else Surface, RoundedCornerShape(12.dp))
                        .clickable {
                            stop()
                            selected = file
                            durationMs = audioDuration(file)
                            trimStart = 0f
                            trimEnd = durationMs.toFloat()
                        }.padding(11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.AudioFile, null, tint = if (selected == file) Violet else Soft)
                    Spacer(Modifier.width(8.dp))
                    Text(file.nameWithoutExtension, color = Color.White, fontSize = 11.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (selected == file) Icon(Icons.Default.CheckCircle, null, tint = Violet, modifier = Modifier.size(18.dp))
                }
            }
            selected?.let { file ->
                Card(Modifier.fillMaxWidth().weight(1f).padding(top = 10.dp, bottom = 10.dp),
                    colors = CardDefaults.cardColors(containerColor = Surface), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.fillMaxSize().padding(15.dp)) {
                        Text("ВРЕМЕННАЯ ШКАЛА", color = Violet, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(formatTime(positionMs), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                            Spacer(Modifier.weight(1f))
                            Text(formatTime(durationMs), color = Soft, fontSize = 12.sp)
                        }
                        Slider(
                            value = positionMs.toFloat().coerceIn(0f, durationMs.coerceAtLeast(1L).toFloat()),
                            onValueChange = { positionMs = it.toLong(); try { player?.seekTo(positionMs.toInt()) } catch (_: Exception) {} },
                            valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
                            enabled = durationMs > 0L
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            FilledTonalButton(onClick = { if (playing) stop() else startPlayback() }) {
                                Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, null)
                                Spacer(Modifier.width(6.dp))
                                Text(if (playing) "Остановить" else "Прослушать")
                            }
                        }
                        Divider(Modifier.padding(vertical = 12.dp), color = Surface2)
                        Text("ОБРЕЗКА — СОЗДАЁТСЯ НОВЫЙ ФАЙЛ", color = Violet, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text("Начало: ${formatTime(trimStart.toLong())}", color = Soft, fontSize = 11.sp)
                        Slider(value = trimStart.coerceIn(0f, trimEnd.coerceAtLeast(0f)),
                            onValueChange = { trimStart = it.coerceAtMost(trimEnd - 250f).coerceAtLeast(0f) },
                            valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(), enabled = durationMs > 500L)
                        Text("Конец: ${formatTime(trimEnd.toLong())}", color = Soft, fontSize = 11.sp)
                        Slider(value = trimEnd.coerceIn(trimStart, durationMs.toFloat()),
                            onValueChange = { trimEnd = it.coerceAtLeast(trimStart + 250f).coerceAtMost(durationMs.toFloat()) },
                            valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(), enabled = durationMs > 500L)
                        Button(
                            onClick = {
                                if (trimEnd - trimStart < 250f) onStatus("Выделенный фрагмент слишком короткий.")
                                else {
                                    trimming = true
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            trimAacFile(file, trimStart.toLong(), trimEnd.toLong())
                                        }
                                        trimming = false
                                        result.fold(
                                            onSuccess = { onStatus("Фрагмент сохранён: ${it.name}") },
                                            onFailure = { onStatus("Не удалось обрезать файл: ${it.localizedMessage ?: "ошибка"}") }
                                        )
                                    }
                                }
                            },
                            enabled = !trimming && durationMs > 500L && trimEnd - trimStart >= 250f,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (trimming) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Default.ContentCut, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (trimming) "Обработка..." else "ОБРЕЗАТЬ И СОХРАНИТЬ КОПИЮ")
                        }
                    }
                }
            }
        }
        Text(status, color = Soft, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 7.dp))
    }
}

private fun audioDuration(file: File): Long {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (_: Exception) {
        0L
    } finally {
        try { retriever.release() } catch (_: Exception) {}
    }
}

private fun trimAacFile(source: File, startMs: Long, endMs: Long): Result<File> {
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    var output: File? = null
    return try {
        extractor.setDataSource(source.absolutePath)
        var audioTrack = -1
        var format: android.media.MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val candidate = extractor.getTrackFormat(i)
            val mime = candidate.getString(android.media.MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("audio/")) {
                audioTrack = i
                format = candidate
                break
            }
        }
        check(audioTrack >= 0 && format != null) { "В файле не найдена аудиодорожка" }
        val parent = File(source.parentFile, "edits").apply { mkdirs() }
        output = File(parent, "${source.nameWithoutExtension}_trim_${System.currentTimeMillis()}.m4a")
        muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        extractor.selectTrack(audioTrack)
        val muxTrack = muxer.addTrack(format!!)
        muxer.start()
        val startUs = startMs.coerceAtLeast(0L) * 1000L
        val endUs = endMs.coerceAtLeast(startMs + 1L) * 1000L
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val buffer = java.nio.ByteBuffer.allocate(1024 * 1024)
        val info = MediaCodec.BufferInfo()
        var written = 0
        while (true) {
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            val sampleTime = extractor.sampleTime
            if (sampleTime < 0 || sampleTime >= endUs) break
            if (sampleTime >= startUs) {
                info.set(0, size, sampleTime - startUs, extractor.sampleFlags)
                muxer.writeSampleData(muxTrack, buffer, info)
                written++
            }
            if (!extractor.advance()) break
        }
        check(written > 0) { "В выбранном диапазоне нет аудиоданных" }
        muxer.stop()
        muxer.release()
        muxer = null
        extractor.release()
        Result.success(output)
    } catch (e: Exception) {
        try { muxer?.stop() } catch (_: Exception) {}
        try { muxer?.release() } catch (_: Exception) {}
        try { extractor.release() } catch (_: Exception) {}
        try { output?.delete() } catch (_: Exception) {}
        Result.failure(e)
    }
}

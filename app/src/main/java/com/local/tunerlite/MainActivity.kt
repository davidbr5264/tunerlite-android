package com.local.tunerlite

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.local.tunerlite.audio.MetronomeEngine
import com.local.tunerlite.audio.PitchReading
import com.local.tunerlite.audio.PitchUtils
import com.local.tunerlite.audio.TunerEngine
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val InTuneGreen = Color(0xFF4ADE80)
private val AccentAmber = Color(0xFFFBBF24)
private val FlatRed = Color(0xFFF87171)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = InTuneGreen)) {
                TunerLiteApp()
            }
        }
    }
}

@Composable
private fun TunerLiteApp() {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val tunerEngine = remember { TunerEngine() }
    val metronomeEngine = remember { MetronomeEngine() }

    DisposableEffect(Unit) {
        onDispose {
            tunerEngine.stopListening()
            metronomeEngine.stop()
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = {
                        metronomeEngine.stop()
                        selectedTab = 0
                    },
                    icon = { Icon(painterResource(R.drawable.ic_tuner), contentDescription = "Tuner") },
                    label = { Text("Tuner") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = {
                        tunerEngine.stopListening()
                        selectedTab = 1
                    },
                    icon = { Icon(painterResource(R.drawable.ic_timer), contentDescription = "Metronome") },
                    label = { Text("Metronome") }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            if (selectedTab == 0) {
                TunerScreen(tunerEngine)
            } else {
                MetronomeScreen(metronomeEngine)
            }
        }
    }
}

@Composable
private fun TunerScreen(engine: TunerEngine) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var presetIndex by rememberSaveable { mutableIntStateOf(0) }
    val selectedPreset = PitchUtils.PRESETS[presetIndex]
    var lockedString by rememberSaveable { mutableIntStateOf(-1) } // -1 = auto
    var reading by remember { mutableStateOf<PitchReading?>(null) }
    var inTuneFrames by remember { mutableIntStateOf(0) }
    // Recent cents offsets, oldest first; null leaves a gap in the line
    val trace = remember { mutableStateListOf<Float?>() }
    fun record(cents: Float?) {
        trace.add(cents)
        if (trace.size > TRACE_POINTS) trace.removeAt(0)
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasMicPermission = granted }

    SideEffect { engine.targetHz = selectedPreset.strings.getOrNull(lockedString)?.freqHz?.toFloat() }

    // Records only while the app is visible; preset changes no longer restart the mic
    LifecycleStartEffect(hasMicPermission) {
        if (hasMicPermission) {
            engine.startListening(scope) { freq, live ->
                if (freq != null && !live) {
                    // Note faded: leave the last reading and line frozen on screen
                } else if (freq == null) {
                    reading = null
                    inTuneFrames = 0
                    record(null)
                } else {
                    val mapped = PitchUtils.mapFrequency(
                        freq,
                        PitchUtils.PRESETS[presetIndex].let { preset ->
                            val locked = preset.strings.getOrNull(lockedString)
                            if (locked == null) preset else preset.copy(strings = listOf(locked))
                        }
                    )
                    if (reading?.targetFreqHz != mapped.targetFreqHz) record(null) // new note
                    record(mapped.centsOffset)
                    reading = mapped
                    // Buzz only once the note has stayed in tune, not while passing through
                    inTuneFrames = if (mapped.isInTune) inTuneFrames + 1 else 0
                    if (inTuneFrames == 10) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
            }
        }
        onStopOrDispose {
            engine.stopListening()
            reading = null
            trace.clear()
        }
    }

    if (!hasMicPermission) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Microphone access is needed to hear your guitar.")
            Spacer(Modifier.height(16.dp))
            Button(onClick = { launcher.launch(Manifest.permission.RECORD_AUDIO) }) {
                Text("Grant Microphone Permission")
            }
        }
        return
    }

    val statusColor = when {
        reading == null -> MaterialTheme.colorScheme.onSurfaceVariant
        reading!!.isInTune -> InTuneGreen
        abs(reading!!.centsOffset) <= 12f -> AccentAmber
        else -> FlatRed
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            "TunerLite v${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Preset selector
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(PitchUtils.PRESETS) { preset ->
                FilterChip(
                    selected = selectedPreset == preset,
                    onClick = {
                        presetIndex = PitchUtils.PRESETS.indexOf(preset)
                        lockedString = -1
                        reading = null
                        trace.clear()
                    },
                    label = { Text(preset.name) }
                )
            }
        }

        // Note readout + gauge
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = reading?.let { "${it.noteName}${it.octave}" } ?: "--",
                fontSize = 84.sp,
                fontWeight = FontWeight.Bold,
                color = statusColor
            )
            Text(
                text = reading?.let {
                    val sign = if (it.centsOffset >= 0) "+" else ""
                    "%.1f Hz  •  %s%.0f cents".format(it.frequencyHz, sign, it.centsOffset)
                } ?: "Play a string...",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            PitchTrace(trace)
        }

        // Tap-to-hear reference tones
        if (selectedPreset.strings.isNotEmpty()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (lockedString < 0) "Auto. Tap a string to lock it and hear it"
                    else "Locked. Tap the string again for auto",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    selectedPreset.strings.forEachIndexed { index, stringNote ->
                        val locked = index == lockedString
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(
                                    if (locked) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceContainerHigh
                                )
                                .selectable(selected = locked) {
                                    lockedString = if (locked) -1 else index
                                    reading = null
                                    inTuneFrames = 0
                                    trace.clear()
                                    if (!locked) engine.playReferenceTone(scope, stringNote.freqHz)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                stringNote.label,
                                fontWeight = FontWeight.SemiBold,
                                color = if (locked) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        } else {
            Spacer(Modifier.height(72.dp))
        }
    }
}

private const val TRACE_POINTS = 260 // about 6 seconds

private fun centsColor(cents: Float) = when {
    abs(cents) <= 3f -> InTuneGreen
    abs(cents) <= 12f -> AccentAmber
    else -> FlatRed
}

/** Newest pitch is at the top and history scrolls down. Left is flat, right is sharp. */
@Composable
private fun PitchTrace(trace: List<Float?>) {
    Canvas(modifier = Modifier.fillMaxWidth().height(180.dp)) {
        val pad = 12.dp.toPx()
        val half = size.width / 2f - pad
        val step = (size.height - 2 * pad) / (TRACE_POINTS - 1)
        fun point(index: Int, cents: Float) = Offset(
            x = size.width / 2f + cents.coerceIn(-50f, 50f) / 50f * half,
            y = pad + (trace.lastIndex - index) * step
        )

        // Grid every 25 cents, with a brighter target line in the middle
        for (mark in -50..50 step 25) {
            val x = size.width / 2f + mark / 50f * half
            drawLine(
                color = if (mark == 0) InTuneGreen.copy(alpha = 0.6f) else Color.DarkGray,
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = if (mark == 0) 2.dp.toPx() else 1.dp.toPx()
            )
        }

        for (i in 1..trace.lastIndex) {
            val from = trace[i - 1] ?: continue
            val to = trace[i] ?: continue
            val age = (trace.lastIndex - i).toFloat() / TRACE_POINTS
            drawLine(
                color = centsColor(to).copy(alpha = 1f - age),
                start = point(i - 1, from),
                end = point(i, to),
                strokeWidth = 4.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        trace.lastOrNull()?.let {
            drawCircle(centsColor(it), radius = 8.dp.toPx(), center = point(trace.lastIndex, it))
        }
    }
}

@Composable
private fun MetronomeScreen(engine: MetronomeEngine) {
    val scope = rememberCoroutineScope()
    var bpm by rememberSaveable { mutableIntStateOf(120) }
    var beatsPerMeasure by rememberSaveable { mutableIntStateOf(4) }
    var isPlaying by remember { mutableStateOf(false) }
    var currentBeat by remember { mutableIntStateOf(-1) }
    var lastTapMs by remember { mutableLongStateOf(0L) }
    val tapIntervals = remember { mutableStateListOf<Long>() }

    LaunchedEffect(bpm) { engine.bpm = bpm }
    LaunchedEffect(beatsPerMeasure) { engine.beatsPerMeasure = beatsPerMeasure }

    DisposableEffect(Unit) {
        onDispose { engine.stop() }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Time signature selector
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(2, 3, 4, 6).forEach { beats ->
                FilterChip(
                    selected = beatsPerMeasure == beats,
                    onClick = { beatsPerMeasure = beats },
                    label = { Text("$beats/4") }
                )
            }
        }

        // Beat indicator dots + BPM readout
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(beatsPerMeasure) { index ->
                    val isActive = isPlaying && index == currentBeat
                    val dotColor = when {
                        isActive && index == 0 -> AccentAmber
                        isActive -> InTuneGreen
                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                    }
                    Box(
                        modifier = Modifier
                            .size(if (index == 0) 24.dp else 18.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }
            Spacer(Modifier.height(32.dp))
            Text("$bpm", fontSize = 84.sp, fontWeight = FontWeight.Bold)
            Text("BPM", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { bpm = (bpm - 1).coerceAtLeast(30) }) {
                    Text("−", fontSize = 28.sp, modifier = Modifier.semantics { contentDescription = "Decrease BPM" })
                }
                Slider(
                    value = bpm.toFloat(),
                    onValueChange = { bpm = it.roundToInt() },
                    valueRange = 30f..300f,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                )
                IconButton(onClick = { bpm = (bpm + 1).coerceAtMost(300) }) {
                    Icon(Icons.Default.Add, contentDescription = "Increase BPM")
                }
            }
        }

        // Play / Stop + Tap Tempo
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = {
                    val now = SystemClock.elapsedRealtime()
                    if (lastTapMs in 1 until now && (now - lastTapMs) < 2000L) {
                        tapIntervals.add(now - lastTapMs)
                        if (tapIntervals.size > 4) tapIntervals.removeAt(0)
                        val avgMs = tapIntervals.average()
                        bpm = (60000.0 / avgMs).roundToInt().coerceIn(30, 300)
                    } else {
                        tapIntervals.clear()
                    }
                    lastTapMs = now
                },
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.height(56.dp).width(120.dp)
            ) {
                Text("TAP")
            }

            FloatingActionButton(
                onClick = {
                    if (isPlaying) {
                        engine.stop()
                        isPlaying = false
                        currentBeat = -1
                    } else {
                        isPlaying = true
                        engine.start(scope) { beat -> currentBeat = beat }
                    }
                },
                modifier = Modifier.size(68.dp),
                shape = CircleShape
            ) {
                Icon(
                    painter = painterResource(if (isPlaying) R.drawable.ic_stop else R.drawable.ic_play),
                    contentDescription = if (isPlaying) "Stop" else "Start",
                    modifier = Modifier.size(34.dp)
                )
            }
        }
    }
}

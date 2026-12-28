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
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.drawscope.Stroke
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
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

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
    var reading by remember { mutableStateOf<PitchReading?>(null) }
    var wasInTune by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasMicPermission = granted }

    // Records only while the app is visible; preset changes no longer restart the mic
    LifecycleStartEffect(hasMicPermission) {
        if (hasMicPermission) {
            engine.startListening(scope) { freq ->
                if (freq == null) {
                    reading = null
                    wasInTune = false
                } else {
                    val mapped = PitchUtils.mapFrequency(freq, PitchUtils.PRESETS[presetIndex])
                    reading = mapped
                    if (mapped.isInTune && !wasInTune) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    wasInTune = mapped.isInTune
                }
            }
        }
        onStopOrDispose {
            engine.stopListening()
            reading = null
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
        kotlin.math.abs(reading!!.centsOffset) <= 12f -> AccentAmber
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
                    onClick = { presetIndex = PitchUtils.PRESETS.indexOf(preset) },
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
            Spacer(Modifier.height(28.dp))
            TunerGauge(cents = reading?.centsOffset ?: 0f, active = reading != null, color = statusColor)
        }

        // Tap-to-hear reference tones
        if (selectedPreset.strings.isNotEmpty()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "Tap a string for reference tone",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    selectedPreset.strings.forEach { stringNote ->
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { engine.playReferenceTone(scope, stringNote.freqHz) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(stringNote.label, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        } else {
            Spacer(Modifier.height(72.dp))
        }
    }
}

@Composable
private fun TunerGauge(cents: Float, active: Boolean, color: Color) {
    Canvas(modifier = Modifier.fillMaxWidth().height(150.dp)) {
        val center = Offset(size.width / 2f, size.height - 16.dp.toPx())
        val radius = minOf(size.width * 0.42f, size.height - 32.dp.toPx())

        // Background arc
        drawArc(
            color = Color.DarkGray,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = androidx.compose.ui.geometry.Size(radius * 2, radius * 2),
            style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
        )

        // Center in-tune tick
        drawLine(
            color = InTuneGreen.copy(alpha = 0.7f),
            start = Offset(center.x, center.y - radius - 14.dp.toPx()),
            end = Offset(center.x, center.y - radius + 14.dp.toPx()),
            strokeWidth = 3.dp.toPx()
        )

        // Needle
        val normalized = (cents / 50f).coerceIn(-1f, 1f)
        val angleRad = Math.toRadians((270.0 + normalized * 80.0))
        val tip = Offset(
            x = center.x + (radius * 0.92f) * cos(angleRad).toFloat(),
            y = center.y + (radius * 0.92f) * sin(angleRad).toFloat()
        )
        drawLine(
            color = if (active) color else Color.Gray,
            start = center,
            end = tip,
            strokeWidth = 5.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawCircle(color = if (active) color else Color.Gray, radius = 9.dp.toPx(), center = center)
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

package com.uran.tashtari.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uran.tashtari.camera.AutoHoldController
import com.uran.tashtari.camera.CameraPreview
import com.uran.tashtari.camera.CandidateDetector
import com.uran.tashtari.camera.ClassicCandidateDetector
import com.uran.tashtari.camera.DotTracker
import com.uran.tashtari.camera.DotVisionPipeline
import com.uran.tashtari.camera.YoloCapDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Small camera view inside the Flight tab. While armed, the cap offset can add a few degrees
 * of roll/pitch (AUTO HOLD). Throttle and yaw stay fully manual.
 */
@Composable
fun AutoHoldPanel(state: UranAppState, armed: Boolean) {
    val appContext = LocalContext.current.applicationContext
    val setup: Pair<CandidateDetector, String?> = remember {
        try {
            YoloCapDetector(appContext) to null
        } catch (e: Throwable) {
            ClassicCandidateDetector() to (e.message ?: "model load failed")
        }
    }
    val pipeline = remember(setup) {
        DotVisionPipeline(setup.first, DotTracker(minTargetConfidence = 0.4f))
    }
    val controller = remember { AutoHoldController() }
    var result by remember { mutableStateOf<DotVisionPipeline.Result?>(null) }

    DisposableEffect(pipeline) { onDispose { pipeline.close() } }
    LaunchedEffect(pipeline) {
        while (true) {
            val latest = withContext(Dispatchers.Default) { pipeline.tick() }
            if (latest != null) result = latest
            delay(100)
        }
    }

    Panel {
        SectionLabel("AUTO HOLD (CAMERA)")
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black)
                .border(1.dp, LineColor, RoundedCornerShape(16.dp))
        ) {
            CameraPreview(
                url = DEFAULT_CAMERA_URL,
                modifier = Modifier.fillMaxSize(),
                onFrame = { bitmap ->
                    try {
                        val r = pipeline.process(bitmap)
                        result = r
                        if (state.autoHold) {
                            val o = controller.update(r.track, SystemClock.elapsedRealtime())
                            state.setAuto(o.roll, o.pitch)
                        } else {
                            controller.reset()
                        }
                    } catch (e: Exception) {
                        controller.reset()
                        state.setAuto(0, 0)
                    }
                },
                onTap = { x, y -> pipeline.selectAt(x, y)?.let { result = it } }
            )
            DotTrackingOverlay(result, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(8.dp))
        val track = result?.track
        Text(
            "Target: ${track?.state ?: "-"} | ${result?.processingMs ?: 0} ms | " +
                "auto roll ${state.autoRoll} pitch ${state.autoPitch}",
            color = Muted, fontSize = 12.sp
        )
        setup.second?.let {
            Text("YOLO model failed, using old detector: $it", color = Color(0xFFFF8A80), fontSize = 12.sp)
        }
        Spacer(Modifier.height(6.dp))
        Button(
            enabled = armed,
            onClick = { state.autoHold = !state.autoHold }
        ) { Text(if (state.autoHold) "AUTO HOLD ON - tap to stop" else "AUTO HOLD OFF - tap to start") }
        Spacer(Modifier.height(4.dp))
        Text(
            "Roll/pitch only, max about 4 deg. Throttle stays manual. Touching the roll/pitch " +
                "stick or losing the cap turns it off or levels the drone.",
            color = Muted, fontSize = 11.sp
        )
    }
}

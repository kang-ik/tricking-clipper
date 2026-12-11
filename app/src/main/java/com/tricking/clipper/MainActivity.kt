package com.tricking.clipper

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tricking.clipper.model.Segment
import java.util.Locale

class MainActivity : ComponentActivity() {

    private var initialUri: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initialUri = intent?.takeIf { it.action == android.content.Intent.ACTION_SEND }?.let {
            if (android.os.Build.VERSION.SDK_INT >= 33)
                it.getParcelableExtra(android.content.Intent.EXTRA_STREAM, Uri::class.java)
            else
                @Suppress("DEPRECATION") it.getParcelableExtra<Uri>(android.content.Intent.EXTRA_STREAM)
        }

        setContent {
            TrickingTheme {
                ClipperScreen(initialUri)
            }
        }
    }
}

@Composable
private fun TrickingTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF4F8CFF),
            onPrimary = Color.White,
            secondary = Color(0xFF22C55E),
            background = Color(0xFF0F1115),
            onBackground = Color(0xFFE8ECF3),
            surface = Color(0xFF171A21),
            onSurface = Color(0xFFE8ECF3),
            surfaceVariant = Color(0xFF1D212A),
            onSurfaceVariant = Color(0xFF98A2B3)
        ),
        content = content
    )
}

@Composable
private fun ClipperScreen(initialUri: Uri?, vm: ClipperViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) vm.openVideo(uri)
    }

    LaunchedEffect(initialUri) {
        if (initialUri != null) vm.openVideo(initialUri)
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // 헤더
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF4F8CFF), Color(0xFF22C55E))))
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("트릭킹 자동 컷", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "기술 시도 구간만 자동으로 잘라 줍니다",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // 1. 영상 선택
            Button(
                onClick = { picker.launch(arrayOf("video/*")) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) { Text("영상 선택") }

            if (s.videoName.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "${s.videoName} · ${fmt(s.durationMs)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (s.fatalError != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    s.fatalError!!,
                    fontSize = 12.sp,
                    color = Color(0xFFFF8A80)
                )
            }

            Spacer(Modifier.height(12.dp))

            // 2. 분석 진행
            if (s.analyzing) {
                LinearProgressIndicator(
                    progress = { s.analysisProgress },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "관절 분석 중… ${(s.analysisProgress * 100).toInt()}%",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 3. 민감도 + 9:16
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("민감도", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(10.dp))
                Slider(
                    value = s.sensitivity,
                    onValueChange = { vm.setSensitivity(it) },
                    valueRange = 0.3f..2.5f,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    String.format(Locale.US, "%.2f", s.sensitivity),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("9:16 세로로 저장", fontSize = 13.sp)
                Spacer(Modifier.width(10.dp))
                Switch(checked = s.vertical, onCheckedChange = { vm.setVertical(it) })
            }

            // 4. 내보내기
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.export(vertical = false) },
                    enabled = s.segments.isNotEmpty() && !s.exporting,
                    modifier = Modifier.weight(1f)
                ) { Text("16:9 저장") }
                Button(
                    onClick = { vm.export(vertical = true) },
                    enabled = s.segments.isNotEmpty() && !s.exporting,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF173A26))
                ) { Text("9:16 저장", color = Color(0xFFC9F5D8)) }
            }

            if (s.exporting) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { s.exportProgress },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (s.message.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    s.message,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 5. 구간 목록
            Spacer(Modifier.height(10.dp))
            Text(
                "탐지된 구간 ${s.segments.size}개",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(6.dp))

            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(s.segments, key = { it.index }) { seg -> SegmentRow(seg) }
            }
        }
    }
}

@Composable
private fun SegmentRow(seg: Segment) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "${seg.index}",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(24.dp)
        )
        Column(Modifier.weight(1f)) {
            Text(
                "${fmt(seg.startMs)} ~ ${fmt(seg.endMs)}",
                fontSize = 13.sp
            )
            Text(
                "${seg.durationMs / 1000.0}초 · 신뢰도 ${(seg.score * 100).toInt()}%",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun fmt(ms: Long): String {
    val totalSec = ms / 1000.0
    val m = (totalSec / 60).toInt()
    val sec = totalSec - m * 60
    return String.format(Locale.US, "%02d:%04.1f", m, sec)
}

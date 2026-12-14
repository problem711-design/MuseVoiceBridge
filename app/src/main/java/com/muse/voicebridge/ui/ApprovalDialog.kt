package com.muse.voicebridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.muse.voicebridge.model.ApprovalRequest
import kotlinx.coroutines.delay
import kotlin.math.ceil

@Composable
fun ApprovalDialog(
    request: ApprovalRequest,
    recognizedText: String,
    onApproveTap: () -> Unit,
    onReject: () -> Unit,
) {
    val currentOnReject by rememberUpdatedState(onReject)
    var hasExpired by remember(request.id, request.expiresAtEpochSec) { mutableStateOf(false) }
    var remainingSeconds by remember(request.id, request.expiresAtEpochSec) {
        mutableStateOf(calcRemainingSeconds(request.expiresAtEpochSec))
    }

    LaunchedEffect(request.id, request.expiresAtEpochSec) {
        if (request.expiresAtEpochSec <= 0.0) return@LaunchedEffect
        while (true) {
            val remaining = calcRemainingSeconds(request.expiresAtEpochSec)
            remainingSeconds = remaining
            if (remaining <= 0) {
                if (!hasExpired) {
                    hasExpired = true
                    currentOnReject()
                }
                break
            }
            delay(1000L)
        }
    }

    val normalizedLevel = request.level.uppercase()
    val levelColor = when (normalizedLevel) {
        "L1" -> Color(0xFF7CB342)
        "L2" -> Color(0xFFFB8C00)
        "L3" -> Color(0xFFE53935)
        else -> Color(0xFFE53935)
    }

    val guidanceText = when (normalizedLevel) {
        "L1" -> "承認する場合は『承認する』と言ってください"
        "L2" -> "『承認、コード${request.code}』と言ってください（コードは画面表示中）"
        "L3" -> "声だけでは承認できません。ボタンで承認してください"
        else -> "声だけでは承認できません。ボタンで承認してください"
    }

    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnClickOutside = false,
            dismissOnBackPress = false,
        ),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Surface(
                        color = levelColor,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(
                            text = normalizedLevel,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Text(
                        text = request.title,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = "残り ${remainingSeconds}秒",
                    color = if (remainingSeconds <= 5) Color(0xFFE53935) else levelColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = request.detail,
                    fontSize = 14.sp,
                )

                if (normalizedLevel == "L2" && request.code.isNotBlank()) {
                    Surface(
                        color = levelColor.copy(alpha = 0.14f),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "確認コード: ${request.code}",
                            color = levelColor,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }

                Surface(
                    color = levelColor.copy(alpha = 0.10f),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = guidanceText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(10.dp),
                    )
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "認識テキスト",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = recognizedText.ifBlank { "（聞き取り中...）" },
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (normalizedLevel == "L3") {
                    Button(
                        onClick = onApproveTap,
                        colors = ButtonDefaults.buttonColors(containerColor = levelColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                    ) {
                        Text(
                            text = "承認する",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                }

                OutlinedButton(
                    onClick = onReject,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Text(
                        text = "却下",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        },
    )
}

private fun calcRemainingSeconds(expiresAtEpochSec: Double): Int {
    val nowEpochSec = System.currentTimeMillis() / 1000.0
    return ceil(expiresAtEpochSec - nowEpochSec).toInt().coerceAtLeast(0)
}

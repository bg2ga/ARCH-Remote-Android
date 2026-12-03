package com.yunsmall.usbipdcpp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.yunsmall.usbipdcpp.R
import com.yunsmall.usbipdcpp.RelayPhase
import com.yunsmall.usbipdcpp.RelayState
import androidx.compose.ui.res.stringResource

@Composable
fun RelayControlPanel(
    relayState: RelayState,
    configuredEndpoint: String,
    serverRunning: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenSettings: () -> Unit,
    integrationMode: Boolean = false
) {
    val connected = relayState.phase == RelayPhase.CONNECTED
    val busy = relayState.phase == RelayPhase.CONNECTING || relayState.phase == RelayPhase.RECONNECTING
    val statusText = when (relayState.phase) {
        RelayPhase.STOPPED -> stringResource(R.string.relay_status_stopped)
        RelayPhase.CONNECTING -> stringResource(R.string.relay_status_connecting)
        RelayPhase.CONNECTED -> stringResource(R.string.relay_status_connected)
        RelayPhase.RECONNECTING -> stringResource(R.string.relay_status_reconnecting)
        RelayPhase.ERROR -> stringResource(R.string.relay_status_error)
    }
    val displayEndpoint = if (connected || busy) {
        relayState.endpoint.ifBlank { configuredEndpoint }
    } else {
        configuredEndpoint
    }
    val statusColor = when (relayState.phase) {
        RelayPhase.CONNECTED -> Color(0xFF22C55E)
        RelayPhase.CONNECTING, RelayPhase.RECONNECTING -> Color(0xFFF59E0B)
        RelayPhase.ERROR -> MaterialTheme.colorScheme.error
        RelayPhase.STOPPED -> MaterialTheme.colorScheme.outline
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.relay_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.relay_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!integrationMode) {
                    OutlinedButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.relay_settings))
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .background(statusColor, RoundedCornerShape(50))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(statusText, style = MaterialTheme.typography.titleSmall)
                if (connected) {
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        stringResource(R.string.relay_streams, relayState.activeStreams),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!integrationMode) Text(
                text = displayEndpoint.ifBlank { stringResource(R.string.relay_endpoint_empty) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
            val friendlyMessage = if (integrationMode) {
                when (relayState.phase) {
                    RelayPhase.STOPPED -> "尚未建立安全连接"
                    RelayPhase.CONNECTING -> "正在建立安全连接"
                    RelayPhase.CONNECTED -> "安全连接已建立，等待设备访问"
                    RelayPhase.RECONNECTING -> "连接暂时中断，正在自动恢复"
                    RelayPhase.ERROR -> "暂时无法建立安全连接，请检查网络后重试"
                }
            } else {
                relayState.message
            }
            Text(
                text = friendlyMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!integrationMode && relayState.callsign.isNotBlank()) {
                Text(
                    text = stringResource(R.string.relay_callsign_label, relayState.callsign),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!integrationMode && relayState.clientId.isNotBlank()) {
                Text(
                    text = stringResource(R.string.relay_client_id, relayState.clientId),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (connected || busy) {
                OutlinedButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.relay_disconnect))
                }
            } else {
                Button(
                    onClick = onConnect,
                    enabled = serverRunning,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.relay_connect))
                }
            }

            if (!serverRunning) {
                Text(
                    text = stringResource(R.string.relay_start_usb_first),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

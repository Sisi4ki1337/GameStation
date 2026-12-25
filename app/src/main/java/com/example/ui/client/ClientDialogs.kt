package com.example.ui.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.DiscoveredHost
import com.example.core.network.GameStationProtocol
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.OutlineSubtle
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun PinPairingDialog(
  host: DiscoveredHost,
  onConfirm: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var pin by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = ObsidianSurface,
    titleContentColor = TextPrimary,
    textContentColor = TextSecondary,
    title = {
      Text(
        text = stringResource(R.string.pin_dialog_title),
        style = MaterialTheme.typography.titleLarge,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "${host.name} (${host.hostAddress}:${host.port})",
          style = MaterialTheme.typography.labelMedium,
          color = ElectricCyan,
        )
        Text(
          text = stringResource(R.string.pin_dialog_subtitle),
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary,
        )
        OutlinedTextField(
          value = pin,
          onValueChange = { value ->
            pin = value.filter { it.isDigit() }.take(6)
          },
          label = { Text(stringResource(R.string.pin_label)) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = ElectricCyan,
            unfocusedBorderColor = OutlineSubtle,
            focusedContainerColor = ObsidianSurfaceHigh,
            unfocusedContainerColor = ObsidianSurfaceHigh,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
          ),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("pin_input"),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(pin) },
        enabled = pin.length == 6,
        colors = ButtonDefaults.buttonColors(
          containerColor = ElectricCyan,
          contentColor = Color(0xFF081018),
        ),
        modifier = Modifier.testTag("pin_connect_button"),
      ) {
        Text(stringResource(R.string.connect_action))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.cancel_action), color = TextSecondary)
      }
    },
  )
}

@Composable
fun ManualIpDialog(
  onConfirm: (ip: String, port: String, pin: String) -> Unit,
  onDismiss: () -> Unit,
) {
  var ip by remember { mutableStateOf("") }
  var port by remember { mutableStateOf(GameStationProtocol.DEFAULT_WS_PORT.toString()) }
  var pin by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = ObsidianSurface,
    titleContentColor = TextPrimary,
    textContentColor = TextSecondary,
    title = {
      Text(
        text = stringResource(R.string.manual_ip_dialog_title),
        style = MaterialTheme.typography.titleLarge,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = ip,
          onValueChange = { ip = it },
          label = { Text(stringResource(R.string.ip_address_label)) },
          placeholder = { Text("192.168.1.42") },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = ElectricCyan,
            unfocusedBorderColor = OutlineSubtle,
            focusedContainerColor = ObsidianSurfaceHigh,
            unfocusedContainerColor = ObsidianSurfaceHigh,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
          ),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("manual_ip_input"),
        )
        OutlinedTextField(
          value = port,
          onValueChange = { value -> port = value.filter { it.isDigit() }.take(5) },
          label = { Text(stringResource(R.string.port_label)) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = ElectricCyan,
            unfocusedBorderColor = OutlineSubtle,
            focusedContainerColor = ObsidianSurfaceHigh,
            unfocusedContainerColor = ObsidianSurfaceHigh,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
          ),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("manual_port_input"),
        )
        OutlinedTextField(
          value = pin,
          onValueChange = { value -> pin = value.filter { it.isDigit() }.take(6) },
          label = { Text(stringResource(R.string.pin_label)) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = ElectricCyan,
            unfocusedBorderColor = OutlineSubtle,
            focusedContainerColor = ObsidianSurfaceHigh,
            unfocusedContainerColor = ObsidianSurfaceHigh,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
          ),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("manual_pin_input"),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(ip, port, pin) },
        enabled = ip.isNotBlank() && pin.length == 6,
        colors = ButtonDefaults.buttonColors(
          containerColor = ElectricCyan,
          contentColor = Color(0xFF081018),
        ),
        modifier = Modifier.testTag("manual_connect_button"),
      ) {
        Text(stringResource(R.string.connect_action))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.cancel_action), color = TextSecondary)
      }
    },
  )
}

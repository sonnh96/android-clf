package com.clf.tunnel.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.clf.tunnel.MainViewModel
import com.clf.tunnel.core.InstallState
import com.clf.tunnel.core.TunnelState
import com.clf.tunnel.core.TunnelStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val tunnel by vm.tunnel.collectAsStateWithLifecycle()
    val installState by vm.installState.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val tunnelId by vm.tunnelId.collectAsStateWithLifecycle()
    val tokenError by vm.tokenError.collectAsStateWithLifecycle()
    val logs by vm.logs.collectAsStateWithLifecycle()
    var batteryRestricted by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.checkForUpdate() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { batteryRestricted = isBatteryRestricted(context) }

    Scaffold(topBar = { TopAppBar(title = { Text("CLF Tunnel") }) }) { padding ->
        Column(
            Modifier
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatusCard(tunnel, canStart = tunnelId != null, onStart = vm::start, onStop = vm::stop)
            TokenCard(
                tunnelId = tunnelId,
                error = tokenError,
                editable = tunnel.status == TunnelStatus.STOPPED,
                onSave = vm::saveToken,
                onInputChanged = vm::clearTokenError,
            )
            BinaryCard(
                state = installState,
                installedVersion = installed?.version,
                runningVersion = tunnel.runningVersion,
                onCheck = { vm.checkForUpdate(force = true) },
                onRestart = vm::restart,
            )
            if (batteryRestricted) BatteryCard { requestBatteryExemption(context) }
            LogCard(logs, vm::clearLogs)
        }
    }
}

@Composable
private fun StatusCard(state: TunnelState, canStart: Boolean, onStart: () -> Unit, onStop: () -> Unit) = Section {
    val (label, color) = when (state.status) {
        TunnelStatus.STOPPED -> "Đã dừng" to Color(0xFF8A8580)
        TunnelStatus.STARTING -> "Đang kết nối…" to Color(0xFFE0A100)
        TunnelStatus.CONNECTED -> "Đã kết nối" to Color(0xFF2E9E5B)
        TunnelStatus.RECONNECTING -> "Mất kết nối, đang thử lại…" to Color(0xFFE0A100)
        TunnelStatus.STOPPING -> "Đang dừng…" to Color(0xFF8A8580)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(12.dp).background(color, CircleShape))
        Text(label, style = MaterialTheme.typography.titleLarge)
    }
    if (state.status == TunnelStatus.CONNECTED) {
        Hint("${state.connections} kết nối tới Cloudflare. Bạn có thể thoát app, tunnel vẫn chạy ngầm.")
    }
    state.lastError?.let { ErrorText(it) }
    if (state.status == TunnelStatus.STOPPED) {
        Button(onStart, Modifier.fillMaxWidth(), enabled = canStart) { Text("Bật tunnel") }
        if (!canStart) Hint("Nhập token bên dưới trước khi bật.")
    } else {
        OutlinedButton(onStop, Modifier.fillMaxWidth(), enabled = state.status != TunnelStatus.STOPPING) {
            Text("Dừng tunnel")
        }
    }
}

@Composable
private fun TokenCard(
    tunnelId: String?,
    error: String?,
    editable: Boolean,
    onSave: (String) -> Boolean,
    onInputChanged: () -> Unit,
) = Section("Tunnel") {
    var editing by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }

    if (tunnelId != null && !editing) {
        Text(tunnelId, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        TextButton({ editing = true }, enabled = editable) { Text("Đổi token") }
        if (!editable) Hint("Dừng tunnel để đổi token.")
        return@Section
    }

    OutlinedTextField(
        value = input,
        onValueChange = {
            input = it
            onInputChanged()
        },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Token hoặc lệnh cloudflared") },
        singleLine = true,
        isError = error != null,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    if (error != null) ErrorText(error)
    else Hint("Lấy trong Cloudflare Zero Trust → Networks → Tunnels → chọn tunnel → cài connector, rồi dán cả câu lệnh cũng được.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({
            if (onSave(input)) {
                input = ""
                editing = false
            }
        }, enabled = input.isNotBlank()) { Text("Lưu token") }
        if (tunnelId != null) {
            TextButton({
                input = ""
                editing = false
                onInputChanged()
            }) { Text("Hủy") }
        }
    }
}

@Composable
private fun BinaryCard(
    state: InstallState,
    installedVersion: String?,
    runningVersion: String?,
    onCheck: () -> Unit,
    onRestart: () -> Unit,
) = Section("cloudflared") {
    Text(if (installedVersion != null) "Phiên bản $installedVersion" else "Chưa cài đặt")
    when (state) {
        InstallState.Checking -> Hint("Đang kiểm tra bản mới…")
        is InstallState.Downloading -> {
            Hint("Đang tải ${state.version}: ${state.percent}%")
            LinearProgressIndicator({ state.percent / 100f }, Modifier.fillMaxWidth())
        }
        is InstallState.Installing -> Hint("Đang cài ${state.version}…")
        is InstallState.Failed -> ErrorText(state.message)
        InstallState.Idle -> Unit
    }
    if (runningVersion != null && installedVersion != null && runningVersion != installedVersion) {
        Hint("Tunnel đang chạy bản $runningVersion. Khởi động lại để dùng bản mới.")
        OutlinedButton(onRestart) { Text("Khởi động lại tunnel") }
    }
    if (state is InstallState.Idle || state is InstallState.Failed) {
        TextButton(onCheck) { Text("Kiểm tra bản mới") }
    }
}

@Composable
private fun BatteryCard(onRequest: () -> Unit) = Section("Chạy ngầm ổn định") {
    Hint("Android đang tối ưu pin cho app này nên có thể ngắt mạng khi tắt màn hình lâu.")
    Button(onRequest) { Text("Cho phép chạy ngầm") }
}

@Composable
private fun LogCard(logs: List<String>, onClear: () -> Unit) = Section("Nhật ký") {
    if (logs.isEmpty()) {
        Hint("Chưa có nhật ký.")
        return@Section
    }
    val listState = rememberLazyListState()
    LaunchedEffect(logs) { listState.scrollToItem(logs.lastIndex) }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxWidth().height(260.dp), listState) {
            items(logs) {
                Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
    }
    TextButton(onClear) { Text("Xóa nhật ký") }
}

@Composable
private fun Section(title: String? = null, content: @Composable ColumnScope.() -> Unit) = Card(
    Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ErrorText(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

private fun isBatteryRestricted(context: Context) =
    !context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

@SuppressLint("BatteryLife") // Tunnel cần mạng liên tục, và app không phân phối qua Play Store.
private fun requestBatteryExemption(context: Context) {
    try {
        context.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        )
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
}

package com.mymoney.collector

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import com.mymoney.collector.data.CollectorDatabase
import com.mymoney.collector.data.NotificationEventEntity
import com.mymoney.collector.data.QueueStatus
import com.mymoney.collector.parser.BankParserRegistry
import com.mymoney.collector.security.DeviceTokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = DeviceTokenStore(applicationContext)
        val db = CollectorDatabase.get(applicationContext)
        setContent {
            MaterialTheme {
                CollectorAppScreen(
                    store = store,
                    db = db,
                    onOpenNotifSettings = {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    onSyncNow = { BankNotificationListener.enqueueSync(applicationContext) }
                )
            }
        }
    }
}

@Composable
private fun CollectorAppScreen(
    store: DeviceTokenStore,
    db: CollectorDatabase,
    onOpenNotifSettings: () -> Unit,
    onSyncNow: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val defaultIp = store.getTailscaleIp().ifBlank { "100.89.170.26" }

    var tsIp by remember { mutableStateOf(defaultIp) }
    var tsPort by remember { mutableStateOf(store.getBackendPort().toString()) }
    var pairingCode by remember { mutableStateOf("") }
    var connStatus by remember { mutableStateOf("연결 테스트 전") }
    var pairStatus by remember {
        mutableStateOf(
            if (runCatching { store.loadToken() }.getOrNull() != null) "기기 등록 완료" else "미등록 (페어링 필요)"
        )
    }
    var notifEnabled by remember {
        mutableStateOf(NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName))
    }
    var events by remember { mutableStateOf<List<NotificationEventEntity>>(emptyList()) }
    var pendingCount by remember { mutableStateOf(0) }
    var reviewCount by remember { mutableStateOf(0) }
    var failedCount by remember { mutableStateOf(0) }
    var lastSyncAt by remember { mutableStateOf(store.getLastConnectedAt()) }

    suspend fun refreshLocal() {
        withContext(Dispatchers.IO) {
            events = db.eventDao().listRecent()
            pendingCount = db.eventDao().countByStatus(QueueStatus.PENDING)
            reviewCount = db.eventDao().countByStatus(QueueStatus.REVIEW_REQUIRED)
            failedCount = db.eventDao().countByStatus(QueueStatus.FAILED)
            lastSyncAt = store.getLastConnectedAt()
        }
        notifEnabled = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }

    LaunchedEffect(Unit) {
        refreshLocal()
        if (runCatching { store.loadToken() }.getOrNull() != null) {
            onSyncNow()
        }
    }

    val lastSyncLabel = if (lastSyncAt > 0L) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(Date(lastSyncAt))
    } else "이력 없음"

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("MY-MONEY 금융 알림 수집", style = MaterialTheme.typography.headlineSmall)
            Text("대기 ${pendingCount} · 검토필요 ${reviewCount} · 실패 ${failedCount} · 마지막 동기화: $lastSyncLabel")
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1. 권한 및 Tailscale 상태", style = MaterialTheme.typography.titleMedium)
                    Text("알림 접근 권한: ${if (notifEnabled) "허용됨" else "미허용 (설정에서 허용 필요)"}")
                    Text("Tailscale Android 앱 연결 후 사설망으로만 전송됩니다.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onOpenNotifSettings) { Text("알림 권한 설정") }
                        OutlinedButton(onClick = { scope.launch { refreshLocal() } }) { Text("상태 새로고침") }
                    }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("2. PC Backend 주소 설정 (Tailscale)", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(value = tsIp, onValueChange = { tsIp = it }, label = { Text("Tailscale IPv4") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = tsPort, onValueChange = { tsPort = it }, label = { Text("포트 (기본 18080)") }, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val p = tsPort.toIntOrNull() ?: 18080
                            store.saveBackendConfig(tsIp, p)
                            scope.launch(Dispatchers.IO) {
                                val ok = runCatching {
                                    val client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).build()
                                    val req = Request.Builder().url("http://${tsIp.trim()}:$p/api/banks").build()
                                    client.newCall(req).execute().use { it.isSuccessful }
                                }.getOrDefault(false)
                                connStatus = if (ok) "연결 성공" else "연결 실패 (Tailscale/방화벽/PC 확인)"
                            }
                        }) { Text("연결 테스트") }
                        OutlinedButton(onClick = {
                            onSyncNow()
                            scope.launch { refreshLocal() }
                        }) { Text("지금 동기화") }
                    }
                    Text("연결 상태: $connStatus")
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("3. 기기 페어링 (Android Keystore 보호)", style = MaterialTheme.typography.titleMedium)
                    Text("등록 상태: $pairStatus")
                    OutlinedTextField(
                        value = pairingCode,
                        onValueChange = { pairingCode = it },
                        label = { Text("MY-MONEY 웹에서 발급받은 페어링 코드") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val code = pairingCode.trim()
                            if (code.isEmpty()) {
                                pairStatus = "페어링 코드를 입력하세요."
                                return@Button
                            }
                            val p = tsPort.toIntOrNull() ?: 18080
                            store.saveBackendConfig(tsIp, p)
                            val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
                            scope.launch(Dispatchers.IO) {
                                val msg = runCatching {
                                    val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).build()
                                    val body = JSONObject()
                                        .put("pairingCode", code)
                                        .put("deviceName", deviceName)
                                        .toString()
                                    val req = Request.Builder()
                                        .url("http://${tsIp.trim()}:$p/api/notification-ingest/devices/pair")
                                        .post(body.toRequestBody("application/json".toMediaType()))
                                        .build()
                                    client.newCall(req).execute().use { res ->
                                        if (!res.isSuccessful) {
                                            "페어링 실패 (HTTP ${res.code})"
                                        } else {
                                            val obj = JSONObject(res.body?.string().orEmpty())
                                            val token = obj.getString("deviceToken")
                                            // Store token encrypted via Android Keystore; NEVER log or display raw token
                                            store.saveToken(token)
                                            "기기 등록 완료"
                                        }
                                    }
                                }.getOrElse { "페어링 오류 (Tailscale 연결 확인)" }
                                withContext(Dispatchers.Main) {
                                    pairStatus = msg
                                    if (msg == "기기 등록 완료") {
                                        pairingCode = ""
                                        onSyncNow()
                                    }
                                }
                            }
                        }) { Text("기기 등록") }
                        OutlinedButton(onClick = {
                            store.clearToken()
                            pairStatus = "미등록 (로컬 토큰 삭제됨)"
                        }) { Text("연결 해제") }
                    }
                }
            }
        }
        item {
            Text("4. 은행 알림 수집 설정 (우선 검증: 카카오뱅크 / 나머지 7개: 지원 후보)", style = MaterialTheme.typography.titleMedium)
        }
        items(BankParserRegistry.all) { parser ->
            val isPrimary = parser.bankCode == "KAKAOBANK"
            var checked by remember { mutableStateOf(store.isBankEnabled(parser.bankCode)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(if (isPrimary) "${parser.displayName} (우선 검증 대상)" else "${parser.displayName} (지원 후보)")
                    Text("Parser: ${parser.status} · ${if (checked) "수집 활성" else "비활성"}", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = checked, onCheckedChange = {
                    checked = it
                    store.setBankEnabled(parser.bankCode, it)
                })
            }
        }
        item {
            Text("5. 최근 수집 / 검토 대기 / 실패 내역", style = MaterialTheme.typography.titleMedium)
        }
        items(events) { ev ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val txStatusTag = if (ev.txStatus != "NORMAL") " · ${ev.txStatus}" else ""
                    Text("${ev.bankCode} · ${ev.txType} · ${ev.amount}원 (${ev.status}$txStatusTag)")
                    Text("${ev.occurredDate} · ${ev.counterparty} · 재시도 ${ev.retryCount}회", style = MaterialTheme.typography.bodySmall)
                    if (!ev.lastError.isNullOrBlank()) {
                        val errHint = when (ev.lastError) {
                            "DEVICE_AUTH_FAILED" -> "기기 인증 실패 (웹에서 페어링 코드 재발급 후 다시 등록)"
                            else -> "오류: ${ev.lastError} (복구 후 자동/수동 재전송)"
                        }
                        Text(errHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (ev.status == QueueStatus.REVIEW_REQUIRED) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                scope.launch(Dispatchers.IO) {
                                    db.eventDao().approveReview(ev.id)
                                    refreshLocal()
                                    onSyncNow()
                                }
                            }) { Text("확정 전송") }
                            OutlinedButton(onClick = {
                                scope.launch(Dispatchers.IO) {
                                    db.eventDao().rejectReview(ev.id)
                                    refreshLocal()
                                }
                            }) { Text("거부") }
                        }
                    }
                }
            }
        }
    }
}

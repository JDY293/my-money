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
import com.mymoney.collector.data.ReviewFlags
import com.mymoney.collector.parser.AutoSendPolicy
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
    var pilotEnabled by remember { mutableStateOf(store.isKakaoPilotAutoSendEnabled()) }
    var ibkAutoSendEnabled by remember { mutableStateOf(store.isOperationalAutoSendEnabled("IBK")) }
    var wooriAutoSendEnabled by remember { mutableStateOf(store.isOperationalAutoSendEnabled("WOORI")) }
    var pilotSentCount by remember { mutableStateOf(store.getKakaoPilotSentCount()) }
    var pilotSentAmount by remember { mutableStateOf(store.getKakaoPilotSentAmount()) }
    var pilotLastStatus by remember { mutableStateOf(store.getKakaoPilotLastStatus()) }
    var pilotLastDecision by remember { mutableStateOf(store.getLastPilotDecision()) }
    var kakaoDiag by remember { mutableStateOf(store.getBankDiagnostic("KAKAOBANK")) }
    var ibkDiag by remember { mutableStateOf(store.getBankDiagnostic("IBK")) }
    var wooriDiag by remember { mutableStateOf(store.getBankDiagnostic("WOORI")) }
    var dropCounts by remember { mutableStateOf(store.getDropCounts()) }

    suspend fun refreshLocal() {
        withContext(Dispatchers.IO) {
            events = db.eventDao().listRecent()
            pendingCount = db.eventDao().countByStatus(QueueStatus.PENDING)
            reviewCount = db.eventDao().countByStatus(QueueStatus.REVIEW_REQUIRED)
            failedCount = db.eventDao().countByStatus(QueueStatus.FAILED)
            lastSyncAt = store.getLastConnectedAt()
            pilotEnabled = store.isKakaoPilotAutoSendEnabled()
            ibkAutoSendEnabled = store.isOperationalAutoSendEnabled("IBK")
            wooriAutoSendEnabled = store.isOperationalAutoSendEnabled("WOORI")
            pilotSentCount = store.getKakaoPilotSentCount()
            pilotSentAmount = store.getKakaoPilotSentAmount()
            pilotLastStatus = store.getKakaoPilotLastStatus()
            pilotLastDecision = store.getLastPilotDecision()
            kakaoDiag = store.getBankDiagnostic("KAKAOBANK")
            ibkDiag = store.getBankDiagnostic("IBK")
            wooriDiag = store.getBankDiagnostic("WOORI")
            dropCounts = store.getDropCounts()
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
            Text("5. 카카오뱅크 입출금 자동 전송", style = MaterialTheme.typography.titleMedium)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "활성화 시 카카오뱅크 정상 입금·출금 거래가 자동으로 서버에 저장됩니다. 금액·거래처·유형이 불확실하거나 취소·정정·광고 알림, 5분 내 동일 거래는 수동 검토로 보류됩니다.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if (pilotEnabled) "자동 전송: ON" else "자동 전송: OFF")
                        Switch(checked = pilotEnabled, onCheckedChange = { next ->
                            pilotEnabled = next
                            store.setKakaoPilotAutoSendEnabled(next)
                        })
                    }
                    Text("누적 전송 성공: ${pilotSentCount}건 · 총 ${pilotSentAmount}원", style = MaterialTheme.typography.bodySmall)
                    Text("최근 상태: $pilotLastStatus · 최근 판정: $pilotLastDecision", style = MaterialTheme.typography.bodySmall)
                    Text("KAKAOBANK 진단: $kakaoDiag", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if (ibkAutoSendEnabled) "IBK기업은행 자동 전송(입출금): ON" else "IBK기업은행 자동 전송(입출금): OFF", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = ibkAutoSendEnabled, onCheckedChange = { next ->
                            ibkAutoSendEnabled = next
                            store.setOperationalAutoSendEnabled("IBK", next)
                        })
                    }
                    Text("IBK 진단: $ibkDiag", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if (wooriAutoSendEnabled) "우리은행 자동 전송(입출금): ON" else "우리은행 자동 전송(입출금): OFF", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = wooriAutoSendEnabled, onCheckedChange = { next ->
                            wooriAutoSendEnabled = next
                            store.setOperationalAutoSendEnabled("WOORI", next)
                        })
                    }
                    Text("WOORI 진단: $wooriDiag", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Text("6. 최근 수집 / 검토 대기 / 실패 내역", style = MaterialTheme.typography.titleMedium)
            val diagSummary = dropCounts.entries.joinToString(" · ") { "${it.key}=${it.value}" }
            Text("수집 필터 진단(비식별): $diagSummary", style = MaterialTheme.typography.bodySmall)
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
                            "NETWORK_RESET", "CONNECTION_ABORTED", "CONNECTION_RESET", "SocketException" ->
                                "일시적 네트워크 연결 끊김 (Tailscale/통신 복구 후 자동 재전송)"
                            "NETWORK_UNREACHABLE" -> "사설망 연결 불가 (Tailscale 연결 상태 확인 후 자동 재전송)"
                            "CONNECTION_REFUSED" -> "서버 연결 거부 (PC Backend 실행 상태 확인 후 자동 재전송)"
                            "TIMEOUT", "SocketTimeoutException" -> "서버 응답 지연 (자동 재전송 대기)"
                            "DNS_ERROR", "UnknownHostException" -> "호스트 확인 실패 (네트워크 상태 확인)"
                            else -> "오류: ${ev.lastError} (복구 후 자동/수동 재전송)"
                        }
                        Text(errHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (ev.status == QueueStatus.REVIEW_REQUIRED) {
                        val hasUnknown = ReviewFlags.hasUnknownFlags(ev.reviewFlags)
                        val needsType = ReviewFlags.hasFlag(ev.reviewFlags, ReviewFlags.TYPE_UNCONFIRMED) ||
                            ReviewFlags.hasFlag(ev.reviewFlags, ReviewFlags.TYPE_UNCERTAIN)
                        val needsAmount = ReviewFlags.hasFlag(ev.reviewFlags, ReviewFlags.AMOUNT_AMBIGUOUS) ||
                            ReviewFlags.hasFlag(ev.reviewFlags, ReviewFlags.LEGACY_UNKNOWN)
                        val needsPromoConfirm = ReviewFlags.hasFlag(ev.reviewFlags, ReviewFlags.WEAK_PROMO)
                        val canApprove = ev.reviewFlags.isEmpty() &&
                            (ev.txType == "INCOME" || ev.txType == "EXPENSE") &&
                            ev.amount > 0L

                        if (hasUnknown) {
                            Text(
                                "알 수 없는 검토 플래그 또는 손상된 데이터가 감지되어 확정 전송이 차단되었습니다.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        // A. Type confirmation (persisted in Room reviewFlags)
                        Text(
                            if (needsType) "전송 전 거래 유형(입금/출금)을 직접 선택해 주세요."
                            else "확인된 유형: ${if (ev.txType == "INCOME") "입금(INCOME)" else "출금(EXPENSE)"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (needsType) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("INCOME" to "입금(INCOME)", "EXPENSE" to "출금(EXPENSE)").forEach { (code, label) ->
                                val selected = (!needsType && ev.txType == code)
                                val onSelect: () -> Unit = {
                                    scope.launch(Dispatchers.IO) {
                                        val updated = db.eventDao().updateReviewTxType(ev.id, code)
                                        if (updated > 0) refreshLocal()
                                    }
                                }
                                if (selected) {
                                    Button(onClick = onSelect) { Text(label) }
                                } else {
                                    OutlinedButton(onClick = onSelect) { Text(label) }
                                }
                            }
                        }

                        // B. Amount confirmation (AMOUNT_AMBIGUOUS or LEGACY_UNKNOWN)
                        if (needsAmount) {
                            var amountInput by remember(ev.id, ev.amount) { mutableStateOf(ev.amount.toString()) }
                            var amountError by remember(ev.id) { mutableStateOf<String?>(null) }
                            Text(
                                "금액 확인이 필요합니다. 실제 거래 금액을 확인하거나 수정해 주세요.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = amountInput,
                                    onValueChange = { raw ->
                                        amountInput = raw
                                        amountError = null
                                    },
                                    label = { Text("거래 금액(원)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(onClick = {
                                    val digits = amountInput.replace(",", "").trim()
                                    val parsed = digits.toLongOrNull()
                                    if (parsed == null || parsed <= 0L) {
                                        amountError = "0보다 큰 올바른 숫자 금액을 입력해 주세요."
                                    } else {
                                        scope.launch(Dispatchers.IO) {
                                            val updated = db.eventDao().confirmReviewAmount(ev.id, parsed)
                                            if (updated > 0) refreshLocal()
                                        }
                                    }
                                }) { Text("금액 확인") }
                            }
                            if (amountError != null) {
                                Text(amountError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }

                        // C. WEAK_PROMO explicit confirmation
                        if (needsPromoConfirm) {
                            Text(
                                "광고·이벤트·할인 문구가 포함된 알림입니다. 실제 금융 거래인지 직접 확인해 주세요.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            OutlinedButton(onClick = {
                                scope.launch(Dispatchers.IO) {
                                    val updated = db.eventDao().confirmReviewNotPromo(ev.id)
                                    if (updated > 0) refreshLocal()
                                }
                            }) { Text("실제 거래임을 확인했습니다") }
                        }

                        // D. Final approve / reject buttons (DB approveReview enforces fail-closed gate)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = canApprove,
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        val approved = db.eventDao().approveReview(ev.id)
                                        if (approved > 0) {
                                            refreshLocal()
                                            onSyncNow()
                                        }
                                    }
                                }
                            ) { Text("확정 전송") }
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

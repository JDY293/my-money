package com.mymoney.collector

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.work.*
import com.mymoney.collector.data.CollectorDatabase
import com.mymoney.collector.data.NotificationEventEntity
import com.mymoney.collector.data.QueueStatus
import com.mymoney.collector.parser.BankParserRegistry
import com.mymoney.collector.security.DeviceTokenStore
import com.mymoney.collector.work.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * 금융 앱 알림 수신 서비스 (Accessibility Service 미사용).
 * - 알림 원문은 로컬 메모리에서만 파싱하고 서버로 전송하거나 로그에 출력하지 않는다.
 * - 추출 결과는 Room DB에 저장한 뒤 WorkManager를 통해 Tailscale 사설망으로 비동기 전송한다.
 */
class BankNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        // Flush queued events preserved across reboot or Backend downtime
        enqueueSync(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.isOngoing) return
        if ((sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val parser = BankParserRegistry.findByPackage(sbn.packageName) ?: return
        val store = DeviceTokenStore(applicationContext)
        if (!store.isBankEnabled(parser.bankCode)) return

        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val shortText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val text = bigText.ifBlank { shortText }
        val parsed = parser.parse(title, text, sbn.postTime) ?: return

        val status = if (parsed.confident) QueueStatus.PENDING else QueueStatus.REVIEW_REQUIRED
        val entity = NotificationEventEntity(
            eventId = parsed.eventId,
            bankCode = parsed.bankCode,
            txType = parsed.txType,
            amount = parsed.amount,
            occurredDate = parsed.occurredDate.toString(),
            counterparty = parsed.counterparty,
            status = status,
            txStatus = parsed.txStatus
        )

        scope.launch {
            val inserted = CollectorDatabase.get(applicationContext).eventDao().insertIgnore(entity)
            if (inserted > 0 && status == QueueStatus.PENDING) {
                enqueueSync(applicationContext)
            }
        }
    }

    companion object {
        fun enqueueSync(context: android.content.Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "mymoney_notification_sync",
                ExistingWorkPolicy.KEEP,
                req
            )
        }
    }
}

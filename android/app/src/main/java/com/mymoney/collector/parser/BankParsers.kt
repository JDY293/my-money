package com.mymoney.collector.parser

import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class ParserStatus { VERIFIED, PARTIAL, UNVERIFIED, UNSUPPORTED }

data class ParsedTransactionEvent(
    val eventId: String,
    val bankCode: String,
    val txType: String, // INCOME or EXPENSE
    val amount: Long,
    val occurredDate: LocalDate,
    val occurredAtMillis: Long,
    val receivedAtMillis: Long,
    val counterparty: String,
    val isCancelOrCorrection: Boolean,
    val txStatus: String = "NORMAL",
    val confidence: Int,
    val confident: Boolean
)

/**
 * 은행별 독립 알림 Parser 인터페이스.
 * - 실제 기기에서 확인된 알림 샘플 확보 전까지는 반드시 UNVERIFIED 상태를 유지한다.
 * - 알림 원문 텍스트는 서버로 전송하거나 로그에 출력하지 않는다.
 */
interface BankNotificationParser {
    val bankCode: String
    val displayName: String
    val status: ParserStatus
    val packageHints: Set<String>

    fun parse(title: String, text: String, postedAtMillis: Long, receivedAtMillis: Long = System.currentTimeMillis()): ParsedTransactionEvent?
}

abstract class BaseBankParser : BankNotificationParser {
    private val ignoredKeywords = listOf("인증번호", "otp", "보안", "광고", "이벤트", "혜택", "할인", "쿠폰", "비밀번호")
    private val depositKeywords = listOf("입금", "받았", "충전", "이체입금")
    private val withdrawKeywords = listOf("출금", "결제", "승인", "보냈", "이체출금", "사용")
    private val cancelKeywords = listOf("취소", "정정", "환불")
    private val balancePhraseRegex = Regex("""(현재\s*)?잔액\s*[:：]?\s*[0-9][0-9,]{0,12}\s*원""")
    private val amountRegex = Regex("""([0-9][0-9,]{0,12})\s*원""")
    private val isoDateRegex = Regex("""(20\d{2})[-./](\d{1,2})[-./](\d{1,2})""")

    protected fun shouldIgnore(combined: String): Boolean {
        val lower = combined.lowercase()
        return ignoredKeywords.any { lower.contains(it) }
    }

    protected fun extractTransactionAmount(combined: String): Long? {
        // Strip balance expressions first so balance is never confused with transaction amount
        val withoutBalance = balancePhraseRegex.replace(combined, " ")
        val match = amountRegex.find(withoutBalance) ?: return null
        return match.groupValues[1].replace(",", "").toLongOrNull()?.takeIf { it > 0L }
    }

    protected fun extractDate(combined: String, fallbackMillis: Long): LocalDate {
        val m = isoDateRegex.find(combined)
        if (m != null) {
            runCatching {
                return LocalDate.of(
                    m.groupValues[1].toInt(),
                    m.groupValues[2].toInt(),
                    m.groupValues[3].toInt()
                )
            }
        }
        return Instant.ofEpochMilli(fallbackMillis).atZone(ZoneId.of("Asia/Seoul")).toLocalDate()
    }

    protected fun inferType(combined: String): String? {
        val hasIn = depositKeywords.any { combined.contains(it) }
        val hasOut = withdrawKeywords.any { combined.contains(it) }
        return when {
            hasIn && !hasOut -> "INCOME"
            hasOut && !hasIn -> "EXPENSE"
            else -> null
        }
    }

    protected fun isCancelOrCorrection(combined: String): Boolean =
        cancelKeywords.any { combined.contains(it) }

    protected fun inferTxStatus(combined: String): String = when {
        combined.contains("정정") -> "CORRECTED"
        combined.contains("취소") || combined.contains("환불") -> "CANCELED"
        else -> "NORMAL"
    }

    protected fun stableEventId(bankCode: String, postedAtMillis: Long, amount: Long, txType: String, cancelFlag: Boolean): String {
        val raw = "$bankCode|$postedAtMillis|$amount|$txType|$cancelFlag"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(40)
    }

    override fun parse(title: String, text: String, postedAtMillis: Long, receivedAtMillis: Long): ParsedTransactionEvent? {
        val safeTitle = title.trim()
        val safeText = text.trim()
        val combined = "$safeTitle $safeText".trim()
        if (combined.isEmpty() || shouldIgnore(combined)) return null

        // Ignore balance-only notifications without any transaction verb
        val cancelFlag = isCancelOrCorrection(combined)
        val txStatus = inferTxStatus(combined)
        val txType = inferType(combined) ?: if (cancelFlag) "EXPENSE" else return null
        val amount = extractTransactionAmount(combined) ?: return null
        val occurredDate = extractDate(combined, postedAtMillis)
        val counterparty = safeTitle.ifBlank { "미확인 거래처" }.take(80)

        // All UNVERIFIED parsers and cancel/correction notices require user review before upload
        val confidence = if (status == ParserStatus.VERIFIED && !cancelFlag) 90 else 45
        val isConfident = (status == ParserStatus.VERIFIED && !cancelFlag)
        return ParsedTransactionEvent(
            eventId = stableEventId(bankCode, postedAtMillis, amount, txType, cancelFlag),
            bankCode = bankCode,
            txType = txType,
            amount = amount,
            occurredDate = occurredDate,
            occurredAtMillis = postedAtMillis,
            receivedAtMillis = receivedAtMillis,
            counterparty = counterparty,
            isCancelOrCorrection = cancelFlag,
            txStatus = txStatus,
            confidence = confidence,
            confident = isConfident
        )
    }
}

class KakaoBankParser : BaseBankParser() {
    override val bankCode = "KAKAOBANK"
    override val displayName = "카카오뱅크"
    override val status = ParserStatus.UNVERIFIED
    override val packageHints = setOf("com.kakaobank.channel")
}

class TossBankParser : BaseBankParser() {
    override val bankCode = "TOSSBANK"
    override val displayName = "토스뱅크"
    override val status = ParserStatus.UNVERIFIED
    override val packageHints = setOf("viva.republica.toss")
}

class KbBankParser : BaseBankParser() {
    override val bankCode = "KB"
    override val displayName = "KB국민은행"
    override val status = ParserStatus.UNVERIFIED
    override val packageHints = setOf("com.kbstar.kbbank")
}

class ShinhanBankParser : BaseBankParser() {
    override val bankCode = "SHINHAN"
    override val displayName = "신한은행"
    override val status = ParserStatus.UNVERIFIED
    override val packageHints = setOf("com.shinhan.sbanking")
}

class WooriBankParser : BaseBankParser() {
    override val bankCode = "WOORI"
    override val displayName = "우리은행"
    override val status = ParserStatus.UNVERIFIED
    override val packageHints = setOf("com.wooribank.smart.npib")
}

class HanaBankParser : BaseBankParser() {
    override val bankCode = "HANA"
    override val displayName = "하나은행"
    override val status = ParserStatus.UNVERIFIED
    override val packageHints = setOf("com.kebhana.hanapush")
}

class NhBankParser : BaseBankParser() {
    override val bankCode = "NH"
    override val displayName = "NH농협은행"
    override val status = ParserStatus.UNVERIFIED
    override val packageHints = setOf("nh.smart.banking")
}

class IbkBankParser : BaseBankParser() {
    override val bankCode = "IBK"
    override val displayName = "IBK기업은행"
    override val status = ParserStatus.UNVERIFIED
    override val packageHints = setOf("com.ibk.android.ionebank")
}

object BankParserRegistry {
    val all: List<BankNotificationParser> = listOf(
        KakaoBankParser(),
        TossBankParser(),
        KbBankParser(),
        ShinhanBankParser(),
        WooriBankParser(),
        HanaBankParser(),
        NhBankParser(),
        IbkBankParser()
    )

    fun findByPackage(packageName: String): BankNotificationParser? =
        all.firstOrNull { packageName in it.packageHints }
}

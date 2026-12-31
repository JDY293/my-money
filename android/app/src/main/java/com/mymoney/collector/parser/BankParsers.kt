package com.mymoney.collector.parser

import com.mymoney.collector.data.ReviewFlags
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class ParserStatus { VERIFIED, PARTIAL, UNVERIFIED, UNSUPPORTED }

enum class ParseDropReason {
    GROUP_SUMMARY,
    STRONG_IGNORED,
    TYPE_NULL,
    TYPE_CONFLICT,
    AMOUNT_NULL
}

enum class PilotDecisionReason {
    ALLOWED,
    PILOT_OFF,
    PILOT_BLOCK_BANK,
    PILOT_BLOCK_TYPE,
    PILOT_BLOCK_AMOUNT,
    PILOT_BLOCK_STATUS,
    PILOT_BLOCK_PARSE_AMBIGUOUS,
    PILOT_BLOCK_EVENTID_FALLBACK,
    PILOT_BLOCK_COUNTERPARTY,
    PILOT_BLOCK_FLAGS,
    PILOT_BLOCK_EVENTID_INVALID,
    PILOT_BLOCK_LIMIT,
    PILOT_BLOCK_DUPLICATE_RISK
}

data class ParseOutcome(
    val event: ParsedTransactionEvent?,
    val dropReason: ParseDropReason? = null
)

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
    val reviewFlags: String = "",
    val parserClearForPilot: Boolean = false,
    val usedPostTimeFallback: Boolean = false,
    val confidence: Int,
    val confident: Boolean,
    val maskedAccountNumber: String? = null,
    val transferDetected: Boolean? = null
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
    private val strongIgnoredKeywords = listOf("인증번호", "otp", "비밀번호")
    private val weakIgnoredKeywords = listOf("광고", "이벤트", "혜택", "할인", "쿠폰", "보안")
    private val depositKeywords = listOf("입금", "받았", "충전", "이체입금")
    private val withdrawKeywords = listOf("출금", "결제", "승인", "보냈", "이체출금", "사용")
    private val cancelKeywords = listOf("취소", "정정", "환불")

    // Exclude non-transaction amounts (balance, cumulative, available, discount, reward, expected, limit)
    private val nonTxAmountPhraseRegex = Regex(
        """((현재|출금\s*가능|이체\s*가능|거래\s*후|남은|잔여)\s*)?(잔액|출금\s*가능(\s*금액)?|이체\s*가능(\s*금액)?|누적(\s*(사용|결제)(\s*금액|\s*액)|\s*금액|\s*액)?|할인(\s*금액|\s*액)?|적립(\s*금액|\s*액)?|포인트|(결제|청구)\s*예정(\s*금액|\s*액)?|(잔여\s*)?한도(\s*금액|\s*액)?)\s*[:：]?\s*[0-9][0-9,]{0,12}\s*원"""
    )
    // Prevent partial matching of negative amounts like -4,500원
    private val amountRegex = Regex("""(?<![-0-9,])([0-9][0-9,]{0,12})\s*원""")
    // Transaction verb immediately before or after an amount (priority 1)
    private val verbBeforeAmountRegex = Regex(
        """(출금|입금|결제|승인|취소|환불|이체|보냈|받았|충전)[^0-9원\n]{0,8}(?<![-0-9,])([0-9][0-9,]{0,12})\s*원"""
    )
    private val amountBeforeVerbRegex = Regex(
        """(?<![-0-9,])([0-9][0-9,]{0,12})\s*원[^0-9원\n]{0,8}(출금|입금|결제|승인|취소|환불|이체|보냈|받았|충전)"""
    )
    private val isoDateRegex = Regex("""(20\d{2})[-./](\d{1,2})[-./](\d{1,2})""")
    private val approvalLabelRegex = Regex("""승인\s*(?:번호|No\.?)""", RegexOption.IGNORE_CASE)
    // Remove account product names and non-directional balance/availability labels before keyword direction inference
    private val accountTypeNoiseRegex = Regex(
        """(?:자유\s*)?입출금\s*(?:통장|계좌)|입출금|(?:출금|이체|사용|결제)\s*가능(?:\s*(?:금액|액))?|(?:결제|청구)\s*예정(?:\s*(?:금액|액))?|(?:입금|출금|결제)\s*계좌"""
    )
    // Safe fallback when a notification omits the literal "원" right after a transaction verb (e.g. "입금 10,000")
    private val verbBeforeAmountOptionalWonRegex = Regex(
        """(출금|입금|결제|승인|취소|환불|이체)\s*[:：]?\s*(?<![-0-9,])([0-9][0-9,]{0,12})(?!\s*[0-9,%년월일시분초:\-/])(?:\s*원)?(?=$|[\s.,!?)])"""
    )

    protected data class AmountExtractionResult(
        val amount: Long,
        val ambiguous: Boolean
    )

    protected data class TypeInferenceResult(
        val txType: String,
        val uncertain: Boolean
    )

    protected fun isStrongIgnored(combined: String): Boolean {
        val lower = combined.lowercase()
        return strongIgnoredKeywords.any { lower.contains(it) }
    }

    protected fun hasWeakIgnored(combined: String): Boolean {
        val lower = combined.lowercase()
        return weakIgnoredKeywords.any { lower.contains(it) }
    }

    protected fun extractTransactionAmountResult(combined: String): AmountExtractionResult? {
        // Strip non-transaction labeled amounts first so they are never confused with transaction amount
        val cleaned = nonTxAmountPhraseRegex.replace(combined, " ")

        // Priority 1: amount adjacent to a transaction verb
        val verbAdjacent = linkedSetOf<Long>()
        verbBeforeAmountRegex.findAll(cleaned).forEach { m ->
            m.groupValues[2].replace(",", "").toLongOrNull()?.takeIf { it > 0L }?.let { verbAdjacent.add(it) }
        }
        amountBeforeVerbRegex.findAll(cleaned).forEach { m ->
            m.groupValues[1].replace(",", "").toLongOrNull()?.takeIf { it > 0L }?.let { verbAdjacent.add(it) }
        }
        if (verbAdjacent.size == 1) {
            return AmountExtractionResult(verbAdjacent.first(), ambiguous = false)
        }
        if (verbAdjacent.size > 1) {
            return AmountExtractionResult(verbAdjacent.first(), ambiguous = true)
        }

        // Priority 1b: verb-adjacent positive amount where literal "원" is omitted (e.g. "입금 10,000")
        val verbAdjacentOpt = linkedSetOf<Long>()
        verbBeforeAmountOptionalWonRegex.findAll(cleaned).forEach { m ->
            m.groupValues[2].replace(",", "").toLongOrNull()?.takeIf { it > 0L }?.let { verbAdjacentOpt.add(it) }
        }
        if (verbAdjacentOpt.size == 1) {
            return AmountExtractionResult(verbAdjacentOpt.first(), ambiguous = false)
        }
        if (verbAdjacentOpt.size > 1) {
            return AmountExtractionResult(verbAdjacentOpt.first(), ambiguous = true)
        }

        // Priority 2: single remaining positive amount after stripping non-transaction phrases
        val remaining = amountRegex.findAll(cleaned)
            .mapNotNull { it.groupValues[1].replace(",", "").toLongOrNull()?.takeIf { v -> v > 0L } }
            .toCollection(linkedSetOf())
        return when {
            remaining.isEmpty() -> null
            remaining.size == 1 -> AmountExtractionResult(remaining.first(), ambiguous = false)
            // Priority 3: multiple ambiguous candidates -> mark ambiguous so it stays REVIEW_REQUIRED
            else -> AmountExtractionResult(remaining.first(), ambiguous = true)
        }
    }

    protected fun extractTransactionAmount(combined: String): Long? =
        extractTransactionAmountResult(combined)?.amount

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

    private fun sanitizeForTypeInference(text: String): String =
        accountTypeNoiseRegex.replace(approvalLabelRegex.replace(text, " "), " ")

    protected fun inferType(combined: String): String? {
        // Prevent "승인번호" and account labels like "입출금통장" from falsely triggering direction keywords
        val typeText = sanitizeForTypeInference(combined)
        val hasIn = depositKeywords.any { typeText.contains(it) }
        val hasOut = withdrawKeywords.any { typeText.contains(it) }
        return when {
            hasIn && !hasOut -> "INCOME"
            hasOut && !hasIn -> "EXPENSE"
            else -> null
        }
    }

    protected fun inferTypeWithReason(title: String, text: String, cancelFlag: Boolean): Pair<TypeInferenceResult?, ParseDropReason?> {
        // 1. Check notification title direction first so body account/counterparty text cannot invert an explicit title
        val cleanTitle = sanitizeForTypeInference(title)
        val titleIn = depositKeywords.any { cleanTitle.contains(it) }
        val titleOut = withdrawKeywords.any { cleanTitle.contains(it) }
        if (titleIn && titleOut) {
            return if (cancelFlag) TypeInferenceResult("EXPENSE", uncertain = true) to null
            else null to ParseDropReason.TYPE_CONFLICT
        }
        val combined = "$title $text".trim()
        if (titleIn) {
            val isRefundDeposit = combined.contains("환불")
            return TypeInferenceResult("INCOME", uncertain = isRefundDeposit) to null
        }
        if (titleOut) {
            return TypeInferenceResult("EXPENSE", uncertain = false) to null
        }

        // 2. Fallback to sanitized body+title text when title has no explicit direction keyword
        val typeText = sanitizeForTypeInference(combined)
        val hasIn = depositKeywords.any { typeText.contains(it) }
        val hasOut = withdrawKeywords.any { typeText.contains(it) }
        return when {
            hasIn && !hasOut -> {
                val isRefundDeposit = combined.contains("환불")
                TypeInferenceResult("INCOME", uncertain = isRefundDeposit) to null
            }
            hasOut && !hasIn -> TypeInferenceResult("EXPENSE", uncertain = false) to null
            cancelFlag -> TypeInferenceResult("EXPENSE", uncertain = true) to null
            hasIn && hasOut -> null to ParseDropReason.TYPE_CONFLICT
            else -> null to ParseDropReason.TYPE_NULL
        }
    }

    protected fun inferTypeWithReason(combined: String, cancelFlag: Boolean): Pair<TypeInferenceResult?, ParseDropReason?> =
        inferTypeWithReason("", combined, cancelFlag)

    protected fun inferTypeWithCertainty(combined: String, cancelFlag: Boolean): TypeInferenceResult? =
        inferTypeWithReason(combined, cancelFlag).first

    protected fun isCancelOrCorrection(combined: String): Boolean =
        cancelKeywords.any { combined.contains(it) }

    protected fun inferTxStatus(combined: String): String = when {
        combined.contains("정정") -> "CORRECTED"
        combined.contains("취소") || combined.contains("환불") -> "CANCELED"
        else -> "NORMAL"
    }

    private val approvalNumberRegex = Regex("""(?:승인\s*번호|거래\s*번호|승인\s*No\.?)\s*[:：]?\s*([A-Za-z0-9-]{4,24})""", RegexOption.IGNORE_CASE)
    private val bodyFullDateTimeRegex = Regex("""(20\d{2})[-./](\d{1,2})[-./](\d{1,2})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?""")
    private val bodyShortDateTimeRegex = Regex("""(?<!\d)(\d{1,2})[-./](\d{1,2})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?""")
    private val counterpartyPunctRegex = Regex("""[^a-z0-9가-힣\s]""")
    private val multiSpaceRegex = Regex("""\s+""")

    protected data class BodyDateTimeToken(
        val token: String,
        val yearInferred: Boolean
    )

    protected data class EventIdResult(
        val eventId: String,
        val needsReviewReason: Boolean,
        val usedPostTimeFallback: Boolean = false
    )

    protected fun extractApprovalNumber(combined: String): String? {
        val m = approvalNumberRegex.find(combined) ?: return null
        val normalized = m.groupValues[1].replace("-", "").replace(" ", "").uppercase()
        return normalized.takeIf { it.length >= 4 }
    }

    protected fun extractBodyDateTimeToken(combined: String, postedAtMillis: Long): BodyDateTimeToken? {
        bodyFullDateTimeRegex.find(combined)?.let { m ->
            val y = m.groupValues[1]
            val mo = m.groupValues[2].padStart(2, '0')
            val d = m.groupValues[3].padStart(2, '0')
            val h = m.groupValues[4].padStart(2, '0')
            val mi = m.groupValues[5].padStart(2, '0')
            val s = m.groupValues[6].takeIf { it.isNotEmpty() }?.padStart(2, '0')
            val token = if (s != null) "$y-$mo-${d}T$h:$mi:$s" else "$y-$mo-${d}T$h:$mi"
            return BodyDateTimeToken(token, yearInferred = false)
        }
        bodyShortDateTimeRegex.find(combined)?.let { m ->
            val mo = m.groupValues[1].toIntOrNull() ?: return@let
            val d = m.groupValues[2].toIntOrNull() ?: return@let
            if (mo in 1..12 && d in 1..31) {
                val postedDate = Instant.ofEpochMilli(postedAtMillis)
                    .atZone(ZoneId.of("Asia/Seoul"))
                    .toLocalDate()
                val inferredYear = when {
                    mo == 12 && postedDate.monthValue == 1 -> postedDate.year - 1
                    mo == 1 && postedDate.monthValue == 12 -> postedDate.year + 1
                    else -> postedDate.year
                }
                val h = m.groupValues[3].padStart(2, '0')
                val mi = m.groupValues[4].padStart(2, '0')
                val s = m.groupValues[5].takeIf { it.isNotEmpty() }?.padStart(2, '0')
                val ymd = "$inferredYear-${mo.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
                val token = if (s != null) "${ymd}T$h:$mi:$s" else "${ymd}T$h:$mi"
                return BodyDateTimeToken(token, yearInferred = true)
            }
        }
        return null
    }

    protected fun normalizeCounterparty(counterparty: String): String {
        val lowered = counterparty.trim().lowercase()
        if (lowered.isEmpty() || lowered == "미확인 거래처") return ""
        return multiSpaceRegex.replace(counterpartyPunctRegex.replace(lowered, " "), " ").trim()
    }

    protected fun sha256Hex40(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(40)
    }

    /**
     * Hardened 3-tier stableEventId strategy (applies ONLY to newly received notifications):
     * - Tier A: bankCode | AUTH | approvalNo | normalizedCounterparty | amount | txType | txStatus
     * - Tier B: bankCode | DT | bodyDateTime(with year) | normalizedCounterparty | amount | txType | txStatus
     * - Tier C: bankCode | PT | postedAtMillis | normalizedCounterparty | amount | txType | txStatus (forces REVIEW_REQUIRED)
     */
    protected fun computeStableEventId(
        bankCode: String,
        combined: String,
        postedAtMillis: Long,
        counterparty: String,
        amount: Long,
        txType: String,
        txStatus: String
    ): EventIdResult {
        val normCounterparty = normalizeCounterparty(counterparty)
        val approvalNo = extractApprovalNumber(combined)
        if (approvalNo != null) {
            return EventIdResult(
                sha256Hex40("$bankCode|AUTH|$approvalNo|$normCounterparty|$amount|$txType|$txStatus"),
                needsReviewReason = false,
                usedPostTimeFallback = false
            )
        }
        val bodyDateTime = extractBodyDateTimeToken(combined, postedAtMillis)
        if (bodyDateTime != null && normCounterparty.isNotEmpty()) {
            return EventIdResult(
                sha256Hex40("$bankCode|DT|${bodyDateTime.token}|$normCounterparty|$amount|$txType|$txStatus"),
                needsReviewReason = bodyDateTime.yearInferred,
                usedPostTimeFallback = false
            )
        }
        return EventIdResult(
            sha256Hex40("$bankCode|PT|$postedAtMillis|$normCounterparty|$amount|$txType|$txStatus"),
            needsReviewReason = true,
            usedPostTimeFallback = true
        )
    }

    protected open fun extractCounterparty(title: String, text: String, txType: String): String =
        title.ifBlank { "미확인 거래처" }.take(80)

    fun pilotDuplicateFingerprint(parsed: ParsedTransactionEvent): String =
        sha256Hex40("${parsed.bankCode}|${parsed.txType}|${parsed.amount}|${normalizeCounterparty(parsed.counterparty)}")

    open fun parseWithReason(title: String, text: String, postedAtMillis: Long, receivedAtMillis: Long = System.currentTimeMillis()): ParseOutcome {
        val safeTitle = title.trim()
        val safeText = text.trim()
        val combined = "$safeTitle $safeText".trim()
        if (combined.isEmpty()) return ParseOutcome(null, ParseDropReason.TYPE_NULL)
        if (isStrongIgnored(combined)) return ParseOutcome(null, ParseDropReason.STRONG_IGNORED)

        val cancelFlag = isCancelOrCorrection(combined)
        val txStatus = inferTxStatus(combined)
        val (typeResult, typeDropReason) = inferTypeWithReason(safeTitle, safeText, cancelFlag)
        if (typeResult == null) return ParseOutcome(null, typeDropReason ?: ParseDropReason.TYPE_NULL)
        val amountResult = extractTransactionAmountResult(combined)
            ?: return ParseOutcome(null, ParseDropReason.AMOUNT_NULL)
        val weakIgnored = hasWeakIgnored(combined)

        val occurredDate = extractDate(combined, postedAtMillis)
        val counterparty = extractCounterparty(safeTitle, safeText, typeResult.txType)
        val eventIdResult = computeStableEventId(
            bankCode = bankCode,
            combined = combined,
            postedAtMillis = postedAtMillis,
            counterparty = counterparty,
            amount = amountResult.amount,
            txType = typeResult.txType,
            txStatus = txStatus
        )

        // Force REVIEW_REQUIRED on UNVERIFIED parsers, cancel/correction, ambiguous amount/type, weak promo, or postTime fallback
        val parseClearWithoutEventId = !cancelFlag &&
            !amountResult.ambiguous &&
            !typeResult.uncertain &&
            !weakIgnored
        val parserClearForPilot = parseClearWithoutEventId && !eventIdResult.needsReviewReason
        val needsReview = status != ParserStatus.VERIFIED || !parserClearForPilot
        val flags = linkedSetOf<String>()
        if (amountResult.ambiguous) flags.add(ReviewFlags.AMOUNT_AMBIGUOUS)
        if (typeResult.uncertain) flags.add(ReviewFlags.TYPE_UNCERTAIN)
        if (weakIgnored) flags.add(ReviewFlags.WEAK_PROMO)
        if (needsReview) flags.add(ReviewFlags.TYPE_UNCONFIRMED)
        val serializedFlags = ReviewFlags.serializeFlags(flags)
        val confidence = when {
            !needsReview -> 90
            amountResult.ambiguous || typeResult.uncertain || weakIgnored -> 35
            else -> 45
        }
        return ParseOutcome(
            event = ParsedTransactionEvent(
                eventId = eventIdResult.eventId,
                bankCode = bankCode,
                txType = typeResult.txType,
                amount = amountResult.amount,
                occurredDate = occurredDate,
                occurredAtMillis = postedAtMillis,
                receivedAtMillis = receivedAtMillis,
                counterparty = counterparty,
                isCancelOrCorrection = cancelFlag,
                txStatus = txStatus,
                reviewFlags = serializedFlags,
                parserClearForPilot = parseClearWithoutEventId,
                usedPostTimeFallback = eventIdResult.usedPostTimeFallback,
                confidence = confidence,
                confident = !needsReview
            ),
            dropReason = null
        )
    }

    override fun parse(title: String, text: String, postedAtMillis: Long, receivedAtMillis: Long): ParsedTransactionEvent? =
        parseWithReason(title, text, postedAtMillis, receivedAtMillis).event
}

class KakaoBankParser : BaseBankParser() {
    override val bankCode = "KAKAOBANK"
    override val displayName = "카카오뱅크"
    override val status = ParserStatus.UNVERIFIED
    override val packageHints = setOf("com.kakaobank.channel")

    private val txHeaderTitleRegex = Regex("""^(?:입금|출금|결제|승인|취소|정정)(?:\s+[0-9][0-9,]{0,12}\s*원?)?$""")
    private val transferArrowRegex = Regex("""(.+?)\s*(?:→|->)\s*(.+)""")
    private val trailingMaskRegex = Regex("""\([^)]*\)\s*$""")
    private val accountParenRegex = Regex("""입출금\s*(?:통장|계좌)\s*\(([0-9*][0-9*\-\s]{2,24})\)""")

    override fun extractCounterparty(title: String, text: String, txType: String): String {
        val arrowMatch = transferArrowRegex.find(text)
        if (arrowMatch != null) {
            val rawSide = if (txType == "INCOME") arrowMatch.groupValues[1] else arrowMatch.groupValues[2]
            val cleaned = trailingMaskRegex.replace(rawSide.trim(), "").trim()
            if (cleaned.isNotEmpty() && !cleaned.contains("입출금통장")) {
                return cleaned.take(80)
            }
        }
        // Never store a transaction header like "입금 100원" / "출금 100원" as the counterparty
        if (txHeaderTitleRegex.matches(title.trim())) {
            return "미확인 거래처"
        }
        return title.ifBlank { "미확인 거래처" }.take(80)
    }

    override fun parseWithReason(
        title: String,
        text: String,
        postedAtMillis: Long,
        receivedAtMillis: Long
    ): ParseOutcome {
        val base = super.parseWithReason(title, text, postedAtMillis, receivedAtMillis)
        val ev = base.event ?: return base
        val acct = accountParenRegex.find(text)?.groupValues?.get(1)?.trim()
        val combined = "$title $text"
        val isExplicitTransfer: Boolean? = when {
            transferArrowRegex.containsMatchIn(text) && text.contains("입출금") -> true
            combined.contains("결제") || combined.contains("승인") || combined.contains("체크카드") || combined.contains("신용카드") -> false
            else -> null
        }
        return base.copy(
            event = ev.copy(
                maskedAccountNumber = acct ?: ev.maskedAccountNumber,
                transferDetected = isExplicitTransfer
            )
        )
    }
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

    private val headerOrBankRegex = Regex(
        """^(?:우리\s*WON\s*뱅킹\s*입출금\s*알림|우리\s*은행|입금|출금|결제|승인|취소|정정)(?:\s+[0-9][0-9,]{0,12}\s*원?)?$""",
        RegexOption.IGNORE_CASE
    )
    // Actual confirmed structure for both deposit and withdrawal (seconds optional for format variance):
    // "[입금|출금] 거래상대방 금액 계좌번호일부(공백 없을 수 있음)(계좌 )?잔액 월/일 시:분(:초)?"
    private val wooriTxRegex = Regex(
        """\[(입금|출금)\]\s+(.+?)\s+([0-9][0-9,]{0,12})\s*원?\s+([0-9*][0-9*\-]{2,24})\s*(?:계좌\s*)?잔액\s*[:：]?\s*([0-9][0-9,]{0,12})\s*원?\s+(\d{1,2}/\d{1,2}\s+\d{1,2}:\d{2}(?::\d{2})?)"""
    )
    private val maskedAccountShapeRegex = Regex("""(?:\*|\d+-\d+)""")

    override fun extractCounterparty(title: String, text: String, txType: String): String {
        val m = wooriTxRegex.find(text)
        if (m != null && maskedAccountShapeRegex.containsMatchIn(m.groupValues[4])) {
            val cp = m.groupValues[2].trim()
            if (cp.isNotEmpty() && !headerOrBankRegex.matches(cp)) {
                return cp.take(80)
            }
        }
        val trimmed = title.trim()
        if (trimmed.isEmpty() || headerOrBankRegex.matches(trimmed)) {
            return "미확인 거래처"
        }
        return trimmed.take(80)
    }

    override fun parseWithReason(
        title: String,
        text: String,
        postedAtMillis: Long,
        receivedAtMillis: Long
    ): ParseOutcome {
        val safeTitle = title.trim()
        val safeText = text.trim()
        val combined = "$safeTitle $safeText".trim()
        if (combined.isEmpty()) return ParseOutcome(null, ParseDropReason.TYPE_NULL)
        if (isStrongIgnored(combined)) return ParseOutcome(null, ParseDropReason.STRONG_IGNORED)

        val m = wooriTxRegex.find(safeText)
        if (m != null && !isCancelOrCorrection(combined)) {
            val maskedAccount = m.groupValues[4]
            if (maskedAccountShapeRegex.containsMatchIn(maskedAccount)) {
                val txType = if (m.groupValues[1] == "입금") "INCOME" else "EXPENSE"
                val amount = m.groupValues[3].replace(",", "").toLongOrNull()?.takeIf { it > 0L }
                    ?: return ParseOutcome(null, ParseDropReason.AMOUNT_NULL)
                val balance = m.groupValues[5].replace(",", "").toLongOrNull()
                if (balance == null || balance < 0L) {
                    return ParseOutcome(null, ParseDropReason.AMOUNT_NULL)
                }
                val dateTimeToken = m.groupValues[6]
                val counterparty = m.groupValues[2].trim().ifEmpty { "미확인 거래처" }.take(80)
                val occurredDate = extractDate("$combined $dateTimeToken", postedAtMillis)
                val eventIdResult = computeStableEventId(
                    bankCode = bankCode,
                    combined = "$combined $dateTimeToken",
                    postedAtMillis = postedAtMillis,
                    counterparty = counterparty,
                    amount = amount,
                    txType = txType,
                    txStatus = "NORMAL"
                )
                val flags = linkedSetOf(ReviewFlags.TYPE_UNCONFIRMED)
                val weakPromo = hasWeakIgnored(combined)
                if (weakPromo) flags.add(ReviewFlags.WEAK_PROMO)
                val isClear = !weakPromo && counterparty != "미확인 거래처"
                return ParseOutcome(
                    event = ParsedTransactionEvent(
                        eventId = eventIdResult.eventId,
                        bankCode = bankCode,
                        txType = txType,
                        amount = amount,
                        occurredDate = occurredDate,
                        occurredAtMillis = postedAtMillis,
                        receivedAtMillis = receivedAtMillis,
                        counterparty = counterparty,
                        isCancelOrCorrection = false,
                        txStatus = "NORMAL",
                        reviewFlags = ReviewFlags.serializeFlags(flags),
                        parserClearForPilot = isClear,
                        usedPostTimeFallback = eventIdResult.usedPostTimeFallback,
                        confidence = if (isClear) 45 else 35,
                        confident = false,
                        maskedAccountNumber = maskedAccount.trim()
                    ),
                    dropReason = null
                )
            }
        }
        if ((safeText.contains("[출금]") || safeText.contains("[입금]")) && !isCancelOrCorrection(combined)) {
            return ParseOutcome(null, ParseDropReason.AMOUNT_NULL)
        }
        return super.parseWithReason(title, text, postedAtMillis, receivedAtMillis)
    }
}

class HanaBankParser : BaseBankParser() {
    override val bankCode = "HANA"
    override val displayName = "하나은행"
    override val status = ParserStatus.UNVERIFIED
    override val packageHints = setOf("com.kebhana.hanapush")

    private val headerOrBankRegex = Regex("""^(?:하나\s*은행|KEB\s*하나\s*은행|입금|출금|결제|승인|취소|정정)(?:\s+[0-9][0-9,]{0,12}\s*원?)?$""", RegexOption.IGNORE_CASE)

    override fun extractCounterparty(title: String, text: String, txType: String): String {
        val trimmed = title.trim()
        if (trimmed.isEmpty() || headerOrBankRegex.matches(trimmed)) {
            return "미확인 거래처"
        }
        return trimmed.take(80)
    }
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

    private val headerOrBankRegex = Regex(
        """^(?:입출금\s*내역\s*알림|IBK\s*기업\s*은행|기업\s*은행|IBK|입금|출금|결제|승인|취소|정정)(?:\s+[0-9][0-9,]{0,12}\s*원?)?$""",
        RegexOption.IGNORE_CASE
    )
    // Actual confirmed structure:
    // Line 1: "[입금|출금] 금액 거래상대방 (마스킹된 계좌번호 일부)"
    // Line 2: "월/일 시:분"
    private val ibkPrefixRegex = Regex("""\[(입금|출금)\]\s*([0-9][0-9,]{0,12})\s*원?\s+([^\n]+)""")
    private val trailingDateTimeRegex = Regex("""\s*(\d{1,2}/\d{1,2}\s+\d{1,2}:\d{2})\s*$""")
    private val trailingMaskedAccountRegex = Regex("""\s+([0-9*][0-9*\-]{2,24})\s*$""")
    private val maskedAccountShapeRegex = Regex("""(?:\*|\d+-\d+)""")

    private data class IbkParsedParts(
        val txType: String,
        val amount: Long,
        val counterparty: String,
        val maskedAccountNumber: String?
    )

    private fun extractIbkParts(text: String): IbkParsedParts? {
        val m = ibkPrefixRegex.find(text) ?: return null
        val txType = if (m.groupValues[1] == "입금") "INCOME" else "EXPENSE"
        val amount = m.groupValues[2].replace(",", "").toLongOrNull()?.takeIf { it > 0L } ?: return null
        var rest = m.groupValues[3].trim()
        rest = trailingDateTimeRegex.replace(rest, "").trim()
        var maskedAccount: String? = null
        val acctMatch = trailingMaskedAccountRegex.find(rest)
        if (acctMatch != null && maskedAccountShapeRegex.containsMatchIn(acctMatch.groupValues[1])) {
            maskedAccount = acctMatch.groupValues[1].trim()
            rest = rest.substring(0, acctMatch.range.first).trim()
        }
        val counterparty = rest.ifEmpty { "미확인 거래처" }.take(80)
        return IbkParsedParts(txType, amount, counterparty, maskedAccount)
    }

    override fun extractCounterparty(title: String, text: String, txType: String): String {
        extractIbkParts(text)?.let { parts ->
            if (parts.counterparty.isNotEmpty() && !headerOrBankRegex.matches(parts.counterparty)) {
                return parts.counterparty
            }
        }
        val trimmed = title.trim()
        if (trimmed.isEmpty() || headerOrBankRegex.matches(trimmed)) {
            return "미확인 거래처"
        }
        return trimmed.take(80)
    }

    override fun parseWithReason(
        title: String,
        text: String,
        postedAtMillis: Long,
        receivedAtMillis: Long
    ): ParseOutcome {
        val safeTitle = title.trim()
        val safeText = text.trim()
        val combined = "$safeTitle $safeText".trim()
        if (combined.isEmpty()) return ParseOutcome(null, ParseDropReason.TYPE_NULL)
        if (isStrongIgnored(combined)) return ParseOutcome(null, ParseDropReason.STRONG_IGNORED)

        val parts = extractIbkParts(safeText)
        if (parts != null && !isCancelOrCorrection(combined)) {
            val (txType, amount, counterparty, maskedAccount) = parts
            val occurredDate = extractDate(combined, postedAtMillis)
            val eventIdResult = computeStableEventId(
                bankCode = bankCode,
                combined = combined,
                postedAtMillis = postedAtMillis,
                counterparty = counterparty,
                amount = amount,
                txType = txType,
                txStatus = "NORMAL"
            )
            val flags = linkedSetOf(ReviewFlags.TYPE_UNCONFIRMED)
            val weakPromo = hasWeakIgnored(combined)
            if (weakPromo) flags.add(ReviewFlags.WEAK_PROMO)
            val isClear = !weakPromo && counterparty != "미확인 거래처"
            return ParseOutcome(
                event = ParsedTransactionEvent(
                    eventId = eventIdResult.eventId,
                    bankCode = bankCode,
                    txType = txType,
                    amount = amount,
                    occurredDate = occurredDate,
                    occurredAtMillis = postedAtMillis,
                    receivedAtMillis = receivedAtMillis,
                    counterparty = counterparty,
                    isCancelOrCorrection = false,
                    txStatus = "NORMAL",
                    reviewFlags = ReviewFlags.serializeFlags(flags),
                    parserClearForPilot = isClear,
                    usedPostTimeFallback = eventIdResult.usedPostTimeFallback,
                    confidence = if (isClear) 45 else 35,
                    confident = false,
                    maskedAccountNumber = maskedAccount
                ),
                dropReason = null
            )
        }
        return super.parseWithReason(title, text, postedAtMillis, receivedAtMillis)
    }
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

/**
 * Normal transaction auto-send policy (default disabled, KAKAOBANK only after explicit verification).
 * Separates parser verification status from user opt-in auto-send activation.
 * Room DAO and SyncWorker double-guards remain strictly enforced downstream.
 */
object AutoSendPolicy {
    val ALLOWED_BANKS: Set<String> = setOf("KAKAOBANK")
    private val VALID_TX_TYPES: Set<String> = setOf("INCOME", "EXPENSE")
    private val EVENT_ID_REGEX = Regex("^[0-9a-f]{40}$")

    fun isAutoSendEligibleBank(bankCode: String): Boolean = bankCode in ALLOWED_BANKS

    fun canAutoSend(
        parserStatus: ParserStatus,
        autoSendEnabled: Boolean,
        parsed: ParsedTransactionEvent
    ): Boolean =
        isAutoSendEligibleBank(parsed.bankCode) &&
            autoSendEnabled &&
            parserStatus == ParserStatus.VERIFIED &&
            parsed.confident &&
            parsed.txType in VALID_TX_TYPES &&
            parsed.amount > 0L &&
            parsed.reviewFlags.isEmpty() &&
            parsed.txStatus == "NORMAL" &&
            !parsed.isCancelOrCorrection &&
            EVENT_ID_REGEX.matches(parsed.eventId)

    // KakaoBank operational auto-send mode (unlimited amount/count, 5-min duplicate guard retained; separate from formal VERIFIED status)
    const val PILOT_DUPLICATE_WINDOW_MS = 5L * 60L * 1000L // 5 minutes

    fun evaluatePilotAutoSend(
        pilotModeEnabled: Boolean,
        parsed: ParsedTransactionEvent,
        isRecentDuplicateFingerprint: Boolean = false
    ): PilotDecisionReason {
        if (!pilotModeEnabled) return PilotDecisionReason.PILOT_OFF
        if (parsed.bankCode != "KAKAOBANK") return PilotDecisionReason.PILOT_BLOCK_BANK
        if (parsed.txType !in VALID_TX_TYPES) return PilotDecisionReason.PILOT_BLOCK_TYPE
        if (parsed.amount <= 0L) return PilotDecisionReason.PILOT_BLOCK_AMOUNT
        if (parsed.txStatus != "NORMAL" || parsed.isCancelOrCorrection) return PilotDecisionReason.PILOT_BLOCK_STATUS
        if (!parsed.parserClearForPilot) return PilotDecisionReason.PILOT_BLOCK_PARSE_AMBIGUOUS
        if (!EVENT_ID_REGEX.matches(parsed.eventId)) return PilotDecisionReason.PILOT_BLOCK_EVENTID_INVALID
        val cp = parsed.counterparty.trim()
        if (cp.isEmpty() || cp == "미확인 거래처") return PilotDecisionReason.PILOT_BLOCK_COUNTERPARTY
        if (!ReviewFlags.isValidFormat(parsed.reviewFlags) || ReviewFlags.hasUnknownFlags(parsed.reviewFlags)) {
            return PilotDecisionReason.PILOT_BLOCK_FLAGS
        }
        val flags = ReviewFlags.parseFlags(parsed.reviewFlags)
        if (flags.any { it != ReviewFlags.TYPE_UNCONFIRMED }) return PilotDecisionReason.PILOT_BLOCK_FLAGS
        // Only postTime fallback events require the extra short-window duplicate-fingerprint check
        if (parsed.usedPostTimeFallback && isRecentDuplicateFingerprint) {
            return PilotDecisionReason.PILOT_BLOCK_DUPLICATE_RISK
        }
        return PilotDecisionReason.ALLOWED
    }

    fun canPilotAutoSend(
        pilotModeEnabled: Boolean,
        parsed: ParsedTransactionEvent,
        isRecentDuplicateFingerprint: Boolean = false
    ): Boolean =
        evaluatePilotAutoSend(
            pilotModeEnabled = pilotModeEnabled,
            parsed = parsed,
            isRecentDuplicateFingerprint = isRecentDuplicateFingerprint
        ) == PilotDecisionReason.ALLOWED

    /**
     * Independent per-bank operational auto-send evaluation:
     * - KAKAOBANK: delegates directly to existing evaluatePilotAutoSend() (unchanged)
     * - IBK: INCOME + EXPENSE allowed when explicitly enabled (default OFF)
     * - WOORI: EXPENSE ONLY allowed when explicitly enabled (default OFF); INCOME strictly blocked until real sample confirmed
     * - HANA & all others: unconditionally blocked
     */
    fun evaluateBankAutoSend(
        bankAutoSendEnabled: Boolean,
        parsed: ParsedTransactionEvent,
        isRecentDuplicateFingerprint: Boolean = false
    ): PilotDecisionReason {
        if (parsed.bankCode == "KAKAOBANK") {
            return evaluatePilotAutoSend(bankAutoSendEnabled, parsed, isRecentDuplicateFingerprint)
        }
        if (parsed.bankCode != "IBK" && parsed.bankCode != "WOORI") {
            return PilotDecisionReason.PILOT_BLOCK_BANK
        }
        if (!bankAutoSendEnabled) return PilotDecisionReason.PILOT_OFF
        if (parsed.txType !in VALID_TX_TYPES) return PilotDecisionReason.PILOT_BLOCK_TYPE
        if (parsed.amount <= 0L) return PilotDecisionReason.PILOT_BLOCK_AMOUNT
        if (parsed.txStatus != "NORMAL" || parsed.isCancelOrCorrection) return PilotDecisionReason.PILOT_BLOCK_STATUS
        if (!parsed.parserClearForPilot) return PilotDecisionReason.PILOT_BLOCK_PARSE_AMBIGUOUS
        if (!EVENT_ID_REGEX.matches(parsed.eventId)) return PilotDecisionReason.PILOT_BLOCK_EVENTID_INVALID
        val cp = parsed.counterparty.trim()
        if (cp.isEmpty() || cp == "미확인 거래처") return PilotDecisionReason.PILOT_BLOCK_COUNTERPARTY
        if (!ReviewFlags.isValidFormat(parsed.reviewFlags) || ReviewFlags.hasUnknownFlags(parsed.reviewFlags)) {
            return PilotDecisionReason.PILOT_BLOCK_FLAGS
        }
        val flags = ReviewFlags.parseFlags(parsed.reviewFlags)
        if (flags.any { it != ReviewFlags.TYPE_UNCONFIRMED }) return PilotDecisionReason.PILOT_BLOCK_FLAGS
        if (isRecentDuplicateFingerprint) {
            return PilotDecisionReason.PILOT_BLOCK_DUPLICATE_RISK
        }
        return PilotDecisionReason.ALLOWED
    }
}

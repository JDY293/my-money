package com.mymoney.collector.work

import com.mymoney.collector.data.QueueStatus
import com.mymoney.collector.parser.*
import org.junit.Assert.*
import org.junit.Test
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class SocketAndBankAutoSendTest {

    private val ibk = IbkBankParser()
    private val woori = WooriBankParser()
    private val kakao = KakaoBankParser()
    private val hana = HanaBankParser()

    @Test
    fun classifiesSocketAndNetworkErrorsWithoutExposingSensitiveDetails() {
        assertEquals("DNS_ERROR", SyncWorker.classifyNetworkError(UnknownHostException("host")))
        assertEquals("CONNECTION_REFUSED", SyncWorker.classifyNetworkError(ConnectException("refused")))
        assertEquals("TIMEOUT", SyncWorker.classifyNetworkError(SocketTimeoutException("timeout")))
        assertEquals("NETWORK_UNREACHABLE", SyncWorker.classifyNetworkError(SocketException("Network is unreachable")))
        assertEquals("CONNECTION_ABORTED", SyncWorker.classifyNetworkError(SocketException("Software caused connection abort")))
        assertEquals("CONNECTION_RESET", SyncWorker.classifyNetworkError(SocketException("Connection reset")))
        assertEquals("NETWORK_RESET", SyncWorker.classifyNetworkError(SocketException("Broken pipe")))

        // Transient network reset retries; DUPLICATE converges to SENT; 4xx stops retrying
        assertTrue(SyncWorker.decideAfterNetworkError("NETWORK_RESET", 0).shouldRetry)
        assertEquals(QueueStatus.SENT, SyncWorker.decideAfterHttpResponse(200, true, 2).nextStatus)
        assertFalse(SyncWorker.decideAfterHttpResponse(400, false, 0).shouldRetry)
    }

    @Test
    fun ibkAllowsClearDepositAndWithdrawWhenEnabledAndBlocksDefaultOffOrUnsafe() {
        val dep = ibk.parse("입출금내역 알림", "[입금] 5,000원 가나다 123-***-456\n12/29 14:20", 1000L)!!
        val wd = ibk.parse("입출금내역 알림", "[출금] 5,000원 카페24 123-***-456\n12/29 14:21", 2000L)!!
        assertEquals(PilotDecisionReason.PILOT_OFF, AutoSendPolicy.evaluateBankAutoSend(false, dep))
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, dep))
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, wd))
        assertEquals(PilotDecisionReason.PILOT_BLOCK_DUPLICATE_RISK, AutoSendPolicy.evaluateBankAutoSend(true, dep, isRecentDuplicateFingerprint = true))

        val cancel = ibk.parse("입출금내역 알림", "[출금] 취소 5,000원 가나다\n12/29 14:22", 3000L)!!
        assertEquals(PilotDecisionReason.PILOT_BLOCK_STATUS, AutoSendPolicy.evaluateBankAutoSend(true, cancel))
        assertEquals(ParserStatus.UNVERIFIED, ibk.status)
    }

    @Test
    fun wooriAllowsClearWithdrawOnlyAndBlocksDepositHanaAndOtherBanks() {
        val wd = woori.parse(
            "우리WON뱅킹 입출금알림",
            "[출금] 가나다상점 5,000원 1002-***-123456 계좌 잔액 123,456원 12/29 14:25:30",
            1000L
        )!!
        assertEquals(PilotDecisionReason.PILOT_OFF, AutoSendPolicy.evaluateBankAutoSend(false, wd))
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, wd))
        assertEquals(PilotDecisionReason.PILOT_BLOCK_DUPLICATE_RISK, AutoSendPolicy.evaluateBankAutoSend(true, wd, isRecentDuplicateFingerprint = true))

        // Woori real-sample deposit format (including NO SPACE between masked account and 계좌 잔액) -> ALLOWED
        val confirmedDep = woori.parse(
            "우리WON뱅킹 입출금알림",
            "[입금] 홍길동 500원 1002-255-135***계좌 잔액 1,001,000원 12/29 16:45:16",
            2000L
        )!!
        assertEquals("INCOME", confirmedDep.txType)
        assertEquals(500L, confirmedDep.amount)
        assertEquals("홍길동", confirmedDep.counterparty)
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, confirmedDep))
        assertEquals(PilotDecisionReason.PILOT_OFF, AutoSendPolicy.evaluateBankAutoSend(false, confirmedDep))

        // Unstructured Woori deposit (missing balance/account) -> AMOUNT_NULL (never guessed)
        assertEquals(
            ParseDropReason.AMOUNT_NULL,
            woori.parseWithReason("우리WON뱅킹 입출금알림", "[입금] 가나다 500원", 2500L).dropReason
        )

        // Hana and other banks remain unconditionally blocked
        val hanaTx = hana.parse("스타벅스", "2026-12-29 10:00:00 출금 4,500원 승인번호: AB123456", 3000L)!!
        assertEquals(PilotDecisionReason.PILOT_BLOCK_BANK, AutoSendPolicy.evaluateBankAutoSend(true, hanaTx))

        // KakaoBank regression stays intact
        val kakaoTx = kakao.parse("입금 1,000원", "홍길동 → 입출금통장(1234)", 4000L)!!
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, kakaoTx))
        assertEquals(ParserStatus.UNVERIFIED, woori.status)
        assertEquals(ParserStatus.UNVERIFIED, hana.status)
    }
}

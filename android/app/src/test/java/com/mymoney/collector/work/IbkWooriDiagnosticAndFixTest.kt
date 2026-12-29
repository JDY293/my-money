package com.mymoney.collector.work

import com.mymoney.collector.BankNotificationListener
import com.mymoney.collector.parser.*
import org.junit.Assert.*
import org.junit.Test

class IbkWooriDiagnosticAndFixTest {

    private val ibk = IbkBankParser()
    private val woori = WooriBankParser()
    private val kakao = KakaoBankParser()
    private val hana = HanaBankParser()

    @Test
    fun combineNotificationExtrasDeduplicatesShortTextContainedInBigText() {
        val (title, body) = BankNotificationListener.combineNotificationExtras(
            title = "입출금내역 알림",
            titleBig = "입출금내역 알림",
            bigText = "[입금] 500원 가나다 123-***-456\n12/29 14:20",
            shortText = "[입금] 500원 가나다 123-***-456",
            textLines = listOf("[입금] 500원 가나다 123-***-456"),
            subText = null
        )
        assertEquals("입출금내역 알림", title)
        assertEquals("[입금] 500원 가나다 123-***-456\n12/29 14:20", body)

        val parsed = ibk.parseWithReason(title, body, 1000L).event!!
        assertEquals("INCOME", parsed.txType)
        assertEquals(500L, parsed.amount)
        assertEquals("가나다", parsed.counterparty)
        assertTrue(parsed.parserClearForPilot)
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, parsed))
    }

    @Test
    fun verifiesEndToEndAutoSendPolicyMatrix() {
        // KAKAOBANK INCOME + EXPENSE allowed
        val kInc = kakao.parse("입금 500원", "홍길동 → 입출금통장(1234)", 1000L)!!
        val kExp = kakao.parse("출금 500원", "입출금통장(1234) → 편의점", 2000L)!!
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, kInc))
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, kExp))

        // IBK INCOME + EXPENSE allowed when ON, blocked when OFF
        val iInc = ibk.parse("입출금내역 알림", "[입금] 500원 가나다 123-***-456\n12/29 14:20", 3000L)!!
        val iExp = ibk.parse("입출금내역 알림", "[출금] 500원 카페24 123-***-456\n12/29 14:21", 4000L)!!
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, iInc))
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, iExp))
        assertEquals(PilotDecisionReason.PILOT_OFF, AutoSendPolicy.evaluateBankAutoSend(false, iInc))

        // WOORI EXPENSE + INCOME (real sample format) allowed when ON, blocked when OFF
        val wExp = woori.parse(
            "우리WON뱅킹 입출금알림",
            "[출금] 가나다상점 5,000원 1002-***-123456 계좌 잔액 123,456원 12/29 14:25:30",
            5000L
        )!!
        val wInc = woori.parse(
            "우리WON뱅킹 입출금알림",
            "[입금] 홍길동 500원 1002-255-135***계좌 잔액 1,001,000원 12/29 16:45:16",
            6000L
        )!!
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, wExp))
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, wInc))
        assertEquals(PilotDecisionReason.PILOT_OFF, AutoSendPolicy.evaluateBankAutoSend(false, wInc))
        assertEquals(500L, wInc.amount)
        assertEquals("홍길동", wInc.counterparty)

        // IBK exact real withdrawal format with 070-1895**-02-*** masked account fragment
        val iRealExp = ibk.parse(
            "입출금내역 알림",
            "[출금] 500원 홍길동 070-1895**-02-*** 12/29 16:45",
            6500L
        )!!
        assertEquals("EXPENSE", iRealExp.txType)
        assertEquals(500L, iRealExp.amount)
        assertEquals("홍길동", iRealExp.counterparty)
        assertEquals(PilotDecisionReason.ALLOWED, AutoSendPolicy.evaluateBankAutoSend(true, iRealExp))

        // HANA unconditionally blocked
        val hExp = hana.parse("스타벅스", "2026-12-29 10:00:00 출금 4,500원 승인번호: AB123456", 7000L)!!
        assertEquals(PilotDecisionReason.PILOT_BLOCK_BANK, AutoSendPolicy.evaluateBankAutoSend(true, hExp))
    }
}

package com.mymoney.bank;

import com.mymoney.bank.BankDtos.ExternalTransactionDto;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * 8개 은행 자동 연동을 위한 Provider Adapter 인터페이스.
 * 실제 금융 API 자격·계약 확정 전까지 운영 구현체는 등록하지 않는다.
 */
public interface BankProviderAdapter {
    String getProviderCode();
    boolean supports(String bankCode);
    boolean isMock();
    List<ExternalTransactionDto> fetchTransactions(UUID userId, String bankCode, LocalDate from, LocalDate to);
}

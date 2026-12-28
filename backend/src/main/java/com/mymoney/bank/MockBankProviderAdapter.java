package com.mymoney.bank;

import com.mymoney.bank.BankDtos.ExternalTransactionDto;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 개발/테스트 환경 전용 Mock Provider.
 * app.bank.mock-enabled=true 일 때만 활성화되며, 실제 은행 API를 호출하지 않는다.
 */
@Component
@ConditionalOnProperty(name = "app.bank.mock-enabled", havingValue = "true")
public class MockBankProviderAdapter implements BankProviderAdapter {

    @Override
    public String getProviderCode() {
        return "MOCK_DEV_PROVIDER";
    }

    @Override
    public boolean supports(String bankCode) {
        return BankCatalog.ALL.stream().anyMatch(b -> b.code().equals(bankCode));
    }

    @Override
    public boolean isMock() {
        return true;
    }

    @Override
    public boolean isTestbed() {
        return true;
    }

    @Override
    public List<ExternalTransactionDto> fetchTransactions(UUID userId, String bankCode, LocalDate from, LocalDate to) {
        // Returns empty deterministic list; never fakes real bank transactions
        return List.of();
    }
}

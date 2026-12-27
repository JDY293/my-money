package com.mymoney.bank;

import java.util.List;

public final class BankCatalog {
    private BankCatalog() {}

    public record BankMeta(String code, String name, String shortLabel, String brandColor) {}

    public static final List<BankMeta> ALL = List.of(
        new BankMeta("KAKAOBANK", "카카오뱅크", "카뱅", "#E5B800"),
        new BankMeta("TOSSBANK", "토스뱅크", "토스", "#1B64DA"),
        new BankMeta("WOORI", "우리은행", "우리", "#0067AC"),
        new BankMeta("IBK", "IBK기업은행", "IBK", "#0E4E96"),
        new BankMeta("HANA", "하나은행", "하나", "#008485"),
        new BankMeta("NH", "NH농협은행", "농협", "#0B8A3D"),
        new BankMeta("SHINHAN", "신한은행", "신한", "#0046FF"),
        new BankMeta("KB", "KB국민은행", "KB", "#B58900")
    );
}

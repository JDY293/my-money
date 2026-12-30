package com.mymoney;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Fail-closed safety guard preventing OracleIntegrationTest from ever connecting
 * to the production/local Oracle instance (localhost:1521/FREEPDB1 / MY_MONEY_APP).
 */
public final class OracleTestIsolationGuard {
    private static final Pattern ORACLE_THIN_URL_PATTERN =
        Pattern.compile("^jdbc:oracle:thin:@//[a-zA-Z0-9.-]+(:\\d+)?/[a-zA-Z0-9_.-]+$");
    private static final List<String> FORBIDDEN_URL_TOKENS =
        List.of("localhost", "127.0.0.1", "::1", "0.0.0.0", "freepdb1");
    private static final List<String> FORBIDDEN_USERNAMES =
        List.of("my_money_app");

    private OracleTestIsolationGuard() {}

    public record IsolatedOracleConfig(String url, String username, String password) {}

    public static IsolatedOracleConfig validateFromEnv() {
        return validate(
            System.getenv("RUN_ORACLE_INTEGRATION_TESTS"),
            System.getenv("ORACLE_ISOLATED_TEST_URL"),
            System.getenv("ORACLE_ISOLATED_TEST_USERNAME"),
            System.getenv("ORACLE_ISOLATED_TEST_PASSWORD")
        );
    }

    public static IsolatedOracleConfig validate(
        String runFlag,
        String url,
        String username,
        String password
    ) {
        if (!"true".equalsIgnoreCase(runFlag == null ? "" : runFlag.trim())) {
            throw new IllegalStateException(
                "OracleIntegrationTest blocked: RUN_ORACLE_INTEGRATION_TESTS=true is required."
            );
        }
        String cleanUrl = url == null ? "" : url.trim();
        String cleanUser = username == null ? "" : username.trim();
        String cleanPw = password == null ? "" : password.trim();

        if (cleanUrl.isEmpty() || cleanUser.isEmpty() || cleanPw.isEmpty()) {
            throw new IllegalStateException(
                "OracleIntegrationTest blocked: ORACLE_ISOLATED_TEST_URL, USERNAME, and PASSWORD must all be explicitly set."
            );
        }
        if (!ORACLE_THIN_URL_PATTERN.matcher(cleanUrl).matches()) {
            throw new IllegalStateException(
                "OracleIntegrationTest blocked: unrecognized JDBC URL format (fail-closed)."
            );
        }
        String lowerUrl = cleanUrl.toLowerCase(Locale.ROOT);
        for (String forbidden : FORBIDDEN_URL_TOKENS) {
            if (lowerUrl.contains(forbidden)) {
                throw new IllegalStateException(
                    "OracleIntegrationTest blocked: forbidden production-like host or service token detected (" + forbidden + ")."
                );
            }
        }
        String lowerUser = cleanUser.toLowerCase(Locale.ROOT);
        for (String forbiddenUser : FORBIDDEN_USERNAMES) {
            if (lowerUser.equals(forbiddenUser)) {
                throw new IllegalStateException(
                    "OracleIntegrationTest blocked: forbidden production schema username detected."
                );
            }
        }
        return new IsolatedOracleConfig(cleanUrl, cleanUser, cleanPw);
    }
}

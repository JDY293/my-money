package com.mymoney;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class OracleTestIsolationGuardTest {

    @Test
    void blocksWhenRunFlagIsMissingOrFalse() {
        assertThrows(IllegalStateException.class, () -> OracleTestIsolationGuard.validate(
            null, "jdbc:oracle:thin:@//oracle-ci:1521/TESTPDB", "TEST_USER", "ephemeral-pw"
        ));
        assertThrows(IllegalStateException.class, () -> OracleTestIsolationGuard.validate(
            "false", "jdbc:oracle:thin:@//oracle-ci:1521/TESTPDB", "TEST_USER", "ephemeral-pw"
        ));
    }

    @Test
    void blocksWhenCredentialsOrUrlAreMissing() {
        assertThrows(IllegalStateException.class, () -> OracleTestIsolationGuard.validate(
            "true", "", "TEST_USER", "ephemeral-pw"
        ));
        assertThrows(IllegalStateException.class, () -> OracleTestIsolationGuard.validate(
            "true", "jdbc:oracle:thin:@//oracle-ci:1521/TESTPDB", "", "ephemeral-pw"
        ));
        assertThrows(IllegalStateException.class, () -> OracleTestIsolationGuard.validate(
            "true", "jdbc:oracle:thin:@//oracle-ci:1521/TESTPDB", "TEST_USER", "  "
        ));
    }

    @Test
    void blocksProductionOrLocalhostOrUnparseableUrls() {
        assertThrows(IllegalStateException.class, () -> OracleTestIsolationGuard.validate(
            "true", "jdbc:oracle:thin:@//localhost:1521/TESTPDB", "TEST_USER", "ephemeral-pw"
        ));
        assertThrows(IllegalStateException.class, () -> OracleTestIsolationGuard.validate(
            "true", "jdbc:oracle:thin:@//127.0.0.1:1521/TESTPDB", "TEST_USER", "ephemeral-pw"
        ));
        assertThrows(IllegalStateException.class, () -> OracleTestIsolationGuard.validate(
            "true", "jdbc:oracle:thin:@//oracle-ci:1521/FREEPDB1", "TEST_USER", "ephemeral-pw"
        ));
        assertThrows(IllegalStateException.class, () -> OracleTestIsolationGuard.validate(
            "true", "jdbc:oracle:thin:@//oracle-ci:1521/TESTPDB", "MY_MONEY_APP", "ephemeral-pw"
        ));
        assertThrows(IllegalStateException.class, () -> OracleTestIsolationGuard.validate(
            "true", "jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(HOST=localhost)))", "TEST_USER", "ephemeral-pw"
        ));
    }

    @Test
    void allowsExplicitlyIsolatedNonProductionOracleConfig() {
        var cfg = OracleTestIsolationGuard.validate(
            "true", "jdbc:oracle:thin:@//oracle-ci:1521/TESTPDB", "MY_MONEY_CI_TEST", "ephemeral-pw"
        );
        assertEquals("jdbc:oracle:thin:@//oracle-ci:1521/TESTPDB", cfg.url());
        assertEquals("MY_MONEY_CI_TEST", cfg.username());
    }
}

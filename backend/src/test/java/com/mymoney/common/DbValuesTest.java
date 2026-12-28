package com.mymoney.common;

import static org.junit.jupiter.api.Assertions.*;

import com.mymoney.common.DbValues.DbType;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DbValuesTest {

    @Test
    void detectsSupportedDatabaseProductNames() {
        assertEquals(DbType.ORACLE, DbType.fromProductName("Oracle"));
        assertEquals(DbType.ORACLE, DbType.fromProductName("Oracle Database 26ai Free"));
        assertEquals(DbType.POSTGRESQL, DbType.fromProductName("PostgreSQL"));
        assertEquals(DbType.H2, DbType.fromProductName("H2"));
        assertEquals(DbType.OTHER, DbType.fromProductName(null));
    }

    @Test
    void convertsUuidAccordingToDbDialect() {
        UUID id = UUID.randomUUID();

        DbValues oracle = new DbValues(DbType.ORACLE);
        Object oraParam = oracle.idParam(id);
        assertInstanceOf(String.class, oraParam);
        assertEquals(id.toString(), oraParam);
        assertNull(oracle.idParam(null));

        DbValues postgres = new DbValues(DbType.POSTGRESQL);
        Object pgParam = postgres.idParam(id);
        assertInstanceOf(UUID.class, pgParam);
        assertEquals(id, pgParam);
        assertNull(postgres.idParam(null));

        DbValues h2 = new DbValues(DbType.H2);
        Object h2Param = h2.idParam(id);
        assertInstanceOf(UUID.class, h2Param);
        assertEquals(id, h2Param);
        assertNull(h2.idParam(null));
    }

    @Test
    void convertsBooleanAccordingToDbDialect() {
        DbValues oracle = new DbValues(DbType.ORACLE);
        assertEquals(Integer.valueOf(1), oracle.boolParam(true));
        assertEquals(Integer.valueOf(0), oracle.boolParam(false));
        assertInstanceOf(Integer.class, oracle.boolParam(true));

        DbValues postgres = new DbValues(DbType.POSTGRESQL);
        assertEquals(Boolean.TRUE, postgres.boolParam(true));
        assertEquals(Boolean.FALSE, postgres.boolParam(false));
        assertInstanceOf(Boolean.class, postgres.boolParam(true));

        DbValues h2 = new DbValues(DbType.H2);
        assertEquals(Boolean.TRUE, h2.boolParam(true));
        assertEquals(Boolean.FALSE, h2.boolParam(false));
        assertInstanceOf(Boolean.class, h2.boolParam(false));
    }
}

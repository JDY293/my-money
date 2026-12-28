package com.mymoney.common;

import java.lang.reflect.Method;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * PostgreSQL / Oracle / H2 간 공통 JDBC 타입 변환 유틸리티.
 * - UUID <-> VARCHAR2(36)
 * - Boolean <-> NUMBER(1) (0/1)
 * - TIMESTAMP WITH TIME ZONE / Oracle TIMESTAMPTZ <-> Instant
 * - Oracle 빈 문자열(NULL) -> "" DTO 정규화
 */
public final class DbValues {
    private DbValues() {}

    public static String toStr(UUID value) {
        return value == null ? null : value.toString();
    }

    public static UUID toUuid(Object value) {
        if (value == null) return null;
        if (value instanceof UUID u) return u;
        if (value instanceof String s) return s.isBlank() ? null : UUID.fromString(s.trim());
        throw new IllegalArgumentException("Unsupported UUID column value type: " + value.getClass().getName());
    }

    public static UUID getUuid(ResultSet rs, String column) throws SQLException {
        return toUuid(rs.getObject(column));
    }

    public static int toBoolInt(boolean value) {
        return value ? 1 : 0;
    }

    public static boolean getBool(ResultSet rs, String column) throws SQLException {
        Object raw = rs.getObject(column);
        if (raw == null) return false;
        if (raw instanceof Boolean b) return b;
        if (raw instanceof Number n) return n.intValue() != 0;
        throw new IllegalArgumentException("Unsupported boolean column value type: " + raw.getClass().getName());
    }

    public static Instant toInstant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant i) return i;
        if (value instanceof OffsetDateTime odt) return odt.toInstant();
        if (value instanceof Timestamp ts) return ts.toInstant();
        String cls = value.getClass().getName();
        if ("oracle.sql.TIMESTAMPTZ".equals(cls)) {
            try {
                Method m = value.getClass().getMethod("offsetDateTimeValue");
                Object odt = m.invoke(value);
                if (odt instanceof OffsetDateTime o) return o.toInstant();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Failed to convert oracle.sql.TIMESTAMPTZ to Instant", e);
            }
        }
        if ("oracle.sql.TIMESTAMP".equals(cls)) {
            try {
                Method m = value.getClass().getMethod("timestampValue");
                Object ts = m.invoke(value);
                if (ts instanceof Timestamp t) return t.toInstant();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Failed to convert oracle.sql.TIMESTAMP to Instant", e);
            }
        }
        throw new IllegalArgumentException("Unsupported timestamp value type: " + cls);
    }

    public static Instant getInstant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }

    public static String nonNullStr(String value) {
        return Objects.requireNonNullElse(value, "");
    }
}

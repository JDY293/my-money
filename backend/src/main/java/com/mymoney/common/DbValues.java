package com.mymoney.common;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * PostgreSQL / Oracle / H2 간 공통 JDBC 타입 변환 유틸리티.
 * - 실행 시점 DataSource의 DatabaseMetaData.getDatabaseProductName()을 1회 감지해 재사용한다.
 * - UUID 바인딩: Oracle -> String, PostgreSQL / H2 -> UUID
 * - Boolean 바인딩: Oracle -> Integer(0/1), PostgreSQL / H2 -> Boolean
 * - 읽기(getUuid, getBool, getInstant, nonNullStr)는 정적 헬퍼로 공통 지원한다.
 */
@Component
public class DbValues {
    public enum DbType {
        ORACLE,
        POSTGRESQL,
        H2,
        OTHER;

        public static DbType fromProductName(String productName) {
            if (productName == null) return OTHER;
            String normalized = productName.toLowerCase();
            if (normalized.contains("oracle")) return ORACLE;
            if (normalized.contains("postgres")) return POSTGRESQL;
            if (normalized.contains("h2")) return H2;
            return OTHER;
        }
    }

    private final DbType dbType;

    @Autowired
    public DbValues(DataSource dataSource) {
        this(detectDbType(dataSource));
    }

    public DbValues(DbType dbType) {
        this.dbType = dbType == null ? DbType.OTHER : dbType;
    }

    public static DbType detectDbType(DataSource dataSource) {
        try (Connection conn = dataSource.getConnection()) {
            return DbType.fromProductName(conn.getMetaData().getDatabaseProductName());
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to detect database product name", e);
        }
    }

    public DbType getDbType() {
        return dbType;
    }

    public Object idParam(UUID value) {
        if (value == null) return null;
        return dbType == DbType.ORACLE ? value.toString() : value;
    }

    public Object boolParam(boolean value) {
        return dbType == DbType.ORACLE ? Integer.valueOf(value ? 1 : 0) : Boolean.valueOf(value);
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

    public static boolean toBool(Object raw) {
        if (raw == null) return false;
        if (raw instanceof Boolean b) return b;
        if (raw instanceof Number n) return n.intValue() != 0;
        throw new IllegalArgumentException("Unsupported boolean column value type: " + raw.getClass().getName());
    }

    public static boolean getBool(ResultSet rs, String column) throws SQLException {
        return toBool(rs.getObject(column));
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

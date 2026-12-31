package com.homework.api.common;

import org.springframework.jdbc.core.ColumnMapRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.JdbcUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** JdbcTemplate 薄封装：列名转 camelCase，时间转 ISO 本地时间，便于直接序列化为 JSON。 */
@Component
public class Db {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public Db(JdbcTemplate jdbc, PlatformTransactionManager tm) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(tm);
    }

    private static final ColumnMapRowMapper MAPPER = new ColumnMapRowMapper() {
        @Override
        protected String getColumnKey(String columnName) {
            return camel(columnName);
        }

        @Override
        protected Object getColumnValue(java.sql.ResultSet rs, int index) throws java.sql.SQLException {
            Object v = JdbcUtils.getResultSetValue(rs, index);
            if (v instanceof Timestamp t) return t.toLocalDateTime();
            if (v instanceof java.sql.Date d) return d.toLocalDate();
            return v;
        }

        @Override
        protected Map<String, Object> createColumnMap(int columnCount) {
            return new LinkedHashMap<>(columnCount);
        }
    };

    public static String camel(String s) {
        StringBuilder sb = new StringBuilder();
        boolean up = false;
        for (char c : s.toLowerCase().toCharArray()) {
            if (c == '_') { up = true; continue; }
            sb.append(up ? Character.toUpperCase(c) : c);
            up = false;
        }
        return sb.toString();
    }

    public List<Map<String, Object>> list(String sql, Object... args) {
        return jdbc.query(sql, MAPPER, args);
    }

    public Map<String, Object> one(String sql, Object... args) {
        List<Map<String, Object>> rows = jdbc.query(sql, MAPPER, args);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> must(String what, String sql, Object... args) {
        Map<String, Object> r = one(sql, args);
        if (r == null) throw ApiException.notFound(what + "不存在");
        return r;
    }

    public long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    /** 几条语句要么都成、要么都不算；遇到死锁整个重来，所以 job 里只能碰数据库。 */
    public <T> T tx(Supplier<T> job) {
        for (int i = 0; ; i++) {
            try {
                return tx.execute(s -> job.get());
            } catch (org.springframework.dao.PessimisticLockingFailureException e) {
                if (i >= 3) throw e;
                pause(i, e);
            }
        }
    }

    private static void pause(int i, RuntimeException e) {
        try {
            Thread.sleep(20L << i);
        } catch (InterruptedException x) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }

    /** 单条语句遇到死锁重试；在事务里不重试（整个事务已被回滚，得由外层决定）。 */
    public int update(String sql, Object... args) {
        for (int i = 0; ; i++) {
            try {
                return jdbc.update(sql, args);
            } catch (org.springframework.dao.PessimisticLockingFailureException e) {
                if (i >= 3 || org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) throw e;
                pause(i, e);
            }
        }
    }

    public long insert(String sql, Object... args) {
        GeneratedKeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, convert(args[i]));
            return ps;
        }, kh);
        Map<String, Object> keys = kh.getKeys();
        if (keys == null || keys.isEmpty()) return -1;
        Object v = keys.values().iterator().next();
        return ((Number) v).longValue();
    }

    private static Object convert(Object o) {
        if (o instanceof LocalDateTime t) return Timestamp.valueOf(t);
        if (o instanceof LocalDate d) return java.sql.Date.valueOf(d);
        return o;
    }

    public static Object[] args(Object... a) {
        Object[] r = new Object[a.length];
        for (int i = 0; i < a.length; i++) r[i] = convert(a[i]);
        return r;
    }

    public static long num(Object o) { return o == null ? 0 : ((Number) o).longValue(); }
    public static int i(Object o) { return o == null ? 0 : ((Number) o).intValue(); }
    public static String s(Object o) { return o == null ? null : o.toString(); }
    public static boolean b(Object o) {
        if (o instanceof Boolean x) return x;
        return o instanceof Number n && n.intValue() != 0;
    }
}

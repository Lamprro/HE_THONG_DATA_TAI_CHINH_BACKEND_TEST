package com.hethongdata.taichinh.repository.jpa;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.Tuple;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.dao.IncorrectResultSizeDataAccessException;

/** Executes PostgreSQL projections and atomic updates that span several mapped aggregates. */
public final class NativeQueries {
    private final EntityManager entities;

    public NativeQueries(EntityManager entities) {
        this.entities = entities;
    }

    public List<Map<String, Object>> maps(String sql, Object... values) {
        return project(sql, row -> {
            Map<String, Object> map = new LinkedHashMap<>();
            for (int i = 0; i < row.getElements().size(); i++) {
                var value = row.get(i);
                if (value instanceof OffsetDateTime time) value = Timestamp.from(time.toInstant());
                if (value instanceof Instant time) value = Timestamp.from(time);
                map.put(row.getElements().get(i).getAlias(), value);
            }
            return map;
        }, values);
    }

    public <T> List<T> project(String sql, Function<Tuple, T> mapper, Object... values) {
        var query = bind(entities.createNativeQuery(sql, Tuple.class), values);
        List<T> result = new ArrayList<>();
        for (Object row : query.getResultList()) result.add(mapper.apply((Tuple) row));
        return result;
    }

    public <T> List<T> list(String sql, Class<T> type, Object... values) {
        return project(sql, row -> scalar(row.get(0), type), values);
    }

    public <T> T required(String sql, Class<T> type, Object... values) {
        var rows = list(sql, type, values);
        if (rows.isEmpty()) throw new EmptyResultDataAccessException(1);
        if (rows.size() != 1) throw new IncorrectResultSizeDataAccessException(1, rows.size());
        return rows.getFirst();
    }

    public int update(String sql, Object... values) {
        return bind(entities.createNativeQuery(sql), values).executeUpdate();
    }

    private static Query bind(Query query, Object[] values) {
        for (int i = 0; i < values.length; i++) query.setParameter(i + 1, values[i]);
        return query;
    }

    public static String text(Object value) {
        return value == null ? null : value.toString();
    }

    public static Timestamp timestamp(Object value) {
        if (value instanceof OffsetDateTime time) return Timestamp.from(time.toInstant());
        if (value instanceof Instant time) return Timestamp.from(time);
        return (Timestamp) value;
    }

    private static <T> T scalar(Object value, Class<T> type) {
        if (value instanceof Number number && type == Integer.class) return type.cast(number.intValue());
        if (value instanceof Number number && type == Long.class) return type.cast(number.longValue());
        return type.cast(value);
    }
}

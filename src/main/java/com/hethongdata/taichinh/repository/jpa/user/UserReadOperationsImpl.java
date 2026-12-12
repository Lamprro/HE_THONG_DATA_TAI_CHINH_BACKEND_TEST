package com.hethongdata.taichinh.repository.jpa.user;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.util.*;

public class UserReadOperationsImpl implements UserReadOperations {
  private final EntityManager entities;

  public UserReadOperationsImpl(EntityManager entities) {
    this.entities = entities;
  }

  @Override
  public List<Map<String, Object>> rows(String hql, Map<String, ?> params) {
    var query = entities.createQuery(hql, Tuple.class);
    for (var parameter : query.getParameters()) {
      query.setParameter(parameter.getName(), params.get(parameter.getName()));
    }
    List<Map<String, Object>> rows = new ArrayList<>();
    for (Tuple tuple : query.getResultList()) {
      var row = new LinkedHashMap<String, Object>();
      for (int i = 0; i < tuple.getElements().size(); i++) {
        String alias = Objects.requireNonNull(tuple.getElements().get(i).getAlias(), "Missing projection alias");
        row.put(alias, formatValue(tuple.get(i)));
      }
      rows.add(row);
    }
    return rows;
  }

  @Override
  public long countRows(String fromWhere, Map<String, ?> params) {
    var count = entities.createQuery("select count(*) " + fromWhere, Long.class);
    for (var parameter : count.getParameters()) {
      count.setParameter(parameter.getName(), params.get(parameter.getName()));
    }
    return count.getSingleResult();
  }

  private Object formatValue(Object value) {
    if (value instanceof BigDecimal n) return n.toPlainString();
    if (value instanceof BigInteger || value instanceof Long || value instanceof UUID) return value.toString();
    if (value instanceof java.time.Instant t) return t.toString();
    if (value instanceof java.time.LocalDate d) return d.toString();
    if (value instanceof OffsetDateTime t) return t.toInstant().toString();
    return value;
  }
}

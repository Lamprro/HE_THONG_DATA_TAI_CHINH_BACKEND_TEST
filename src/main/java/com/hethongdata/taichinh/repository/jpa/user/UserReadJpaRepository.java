package com.hethongdata.taichinh.repository.jpa.user;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import com.hethongdata.taichinh.service.user.UserReadSupport;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class UserReadJpaRepository {
  public static final String SECURITY_FIELDS = """
    s.id as "id",s.symbol,s.exchange,s.security_type as "securityType",s.currency,
    s.is_active as "active",s.is_primary as "primary",s.listed_date as "listedDate",s.delisted_date as "delistedDate",
    s.shares_outstanding as "sharesOutstanding",s.par_value as "parValue",s.company_id as "companyId",
    c.legal_name as "companyName",c.short_name as "shortName",c.industry_name as "industryName",c.sector_name as "sectorName"
    """;
  public static final String SECURITY_JOIN = " from securities s join companies c on c.id=s.company_id ";

  private final EntityManager entities;

  public UserReadJpaRepository(EntityManager entities) {
    this.entities = entities;
  }

  public Map<String, Object> resolve(String symbol, String exchange) {
    var args = new HashMap<String, Object>();
    args.put("symbol", UserReadSupport.code(symbol));
    String where = "where s.symbol=:symbol";
    if (exchange != null && !exchange.isBlank()) {
      where += " and s.exchange=:exchange";
      args.put("exchange", UserReadSupport.code(exchange));
    }
    return one("select " + SECURITY_FIELDS + SECURITY_JOIN + where, args, "Security");
  }

  public boolean hasColumns(String table, Set<String> required) {
    var columns = rows(
        "select column_name as name from information_schema.columns where table_schema=current_schema() and table_name=:table",
        Map.of("table", table));
    return columns.stream()
        .map(r -> r.get("name").toString())
        .collect(java.util.stream.Collectors.toSet())
        .containsAll(required);
  }

  public List<Map<String, Object>> rows(String sql, Map<String, ?> params) {
    var query = entities.createNativeQuery(sql, Tuple.class);
    for (var parameter : query.getParameters()) {
      query.setParameter(parameter.getName(), parameters(params).get(parameter.getName()));
    }
    List<Map<String, Object>> rows = new ArrayList<>();
    for (Object record : query.getResultList()) {
      Tuple tuple = (Tuple) record;
      var row = new LinkedHashMap<String, Object>();
      for (int i = 0; i < tuple.getElements().size(); i++) {
        row.put(tuple.getElements().get(i).getAlias(), formatValue(tuple.get(i)));
      }
      rows.add(row);
    }
    return rows;
  }

  public Map<String, Object> one(String sql, Map<String, ?> params, String label) {
    var list = rows(sql, params);
    if (list.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, label + " not found");
    if (list.size() > 1) throw new ResponseStatusException(HttpStatus.CONFLICT, label + " is ambiguous; specify exchange");
    return list.getFirst();
  }

  public UserReadSupport.Page<Map<String, Object>> page(
      String selectCols, String fromWhere, String order, Map<String, ?> params,
      int page, int size, int max, String... notes) {
    return page(selectCols, fromWhere, order, params, page, size, max, false, notes);
  }

  UserReadSupport.Page<Map<String, Object>> page(
      String selectCols, String fromWhere, String order, Map<String, ?> params,
      int page, int size, int max, boolean inferLastPageTotal, String... notes) {
    UserReadSupport.paging(page, size, max);
    long offset = (long) page * size;
    var args = new HashMap<String, Object>(params);
    args.put("limit", inferLastPageTotal ? size + 1 : size);
    args.put("offset", offset);
    var items = rows(selectCols + " " + fromWhere + " " + order + " limit :limit offset :offset", args);
    // A non-empty last page identifies the exact total. An empty page beyond page zero does not.
    boolean canInfer = inferLastPageTotal && items.size() <= size && (page == 0 || !items.isEmpty());
    long total = canInfer ? offset + items.size() : countRows(fromWhere, params);
    return new UserReadSupport.Page<>(items.subList(0, Math.min(size, items.size())),
        total, page, size, offset + size < total, UserReadSupport.meta(notes));
  }

  private long countRows(String fromWhere, Map<String, ?> params) {
    var count = entities.createNativeQuery("select count(*) " + fromWhere);
    var bound = parameters(params);
    for (var parameter : count.getParameters()) {
      count.setParameter(parameter.getName(), bound.get(parameter.getName()));
    }
    return ((Number) count.getSingleResult()).longValue();
  }

  private Map<String, Object> parameters(Map<String, ?> params) {
    var result = new HashMap<String, Object>();
    params.forEach((key, value) ->
        result.put(key, value instanceof java.time.Instant t ? Timestamp.from(t) : value));
    return result;
  }

  private Object formatValue(Object value) {
    if (value instanceof BigDecimal n) return n.toPlainString();
    if (value instanceof BigInteger || value instanceof Long || value instanceof UUID) return value.toString();
    if (value instanceof java.time.Instant t) return t.toString();
    if (value instanceof Timestamp t) return t.toInstant().toString();
    if (value instanceof java.sql.Date d) return d.toLocalDate().toString();
    if (value instanceof OffsetDateTime t) return t.toInstant().toString();
    return value;
  }
}

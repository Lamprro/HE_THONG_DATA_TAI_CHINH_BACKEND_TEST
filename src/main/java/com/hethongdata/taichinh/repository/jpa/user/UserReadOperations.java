package com.hethongdata.taichinh.repository.jpa.user;

import com.hethongdata.taichinh.service.user.UserReadSupport;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public interface UserReadOperations {
  List<Map<String, Object>> rows(String hql, Map<String, ?> params);

  long countRows(String fromWhere, Map<String, ?> params);

  String SECURITY_FIELDS = """
    s.id as id,s.symbol as symbol,s.exchange as exchange,s.securityType as securityType,s.currency as currency,
    s.isActive as active,s.isPrimary as primary,s.listedDate as listedDate,s.delistedDate as delistedDate,
    s.sharesOutstanding as sharesOutstanding,s.parValue as parValue,s.companyId as companyId,
    c.legalName as companyName,c.shortName as shortName,c.industryName as industryName,c.sectorName as sectorName
    """;
  String SECURITY_JOIN = " from SecurityEntity s join CompanyEntity c on c.id=s.companyId ";

  default Map<String, Object> resolve(String symbol, String exchange) {
    var args = new HashMap<String, Object>();
    args.put("symbol", UserReadSupport.code(symbol));
    String where = "where s.symbol=:symbol";
    if (exchange != null && !exchange.isBlank()) {
      where += " and s.exchange=:exchange";
      args.put("exchange", UserReadSupport.code(exchange));
    }
    return one("select " + SECURITY_FIELDS + SECURITY_JOIN + where, args, "Security");
  }

  default Map<String, Object> one(String hql, Map<String, ?> params, String label) {
    var list = rows(hql, params);
    if (list.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, label + " not found");
    if (list.size() > 1) throw new ResponseStatusException(HttpStatus.CONFLICT, label + " is ambiguous; specify exchange");
    return list.getFirst();
  }

  default UserReadSupport.Page<Map<String, Object>> page(
      String selectCols, String fromWhere, String order, Map<String, ?> params,
      int page, int size, int max, String... notes) {
    return page(selectCols, fromWhere, order, params, page, size, max, false, notes);
  }

  default UserReadSupport.Page<Map<String, Object>> page(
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

}

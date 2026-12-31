package com.hethongdata.taichinh.service.user;

import com.fasterxml.jackson.databind.*;
import com.hethongdata.taichinh.repository.jpa.user.UserSecurityQueryRepository;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.function.LongSupplier;

/** Explicit public projections only. Never accepts a table, SQL fragment or sort from a caller. */
@Component
public class UserReadSupport {
  public record Meta(String timezone, String numberEncoding, Instant generatedAt, List<String> notes) {}
  public record Data<T>(T data, Meta meta) {}
  public record Page<T>(List<T> items, long total, int page, int size, boolean hasNext, Meta meta) {}
  public static final class InvalidPaginationException extends RuntimeException {
    private InvalidPaginationException(String message) {
      super(message);
    }
  }

  public record Window(LocalDate from, LocalDate to) {
    public Instant start() { return from.atStartOfDay(ZONE).toInstant(); }
    public Instant until() { return to.plusDays(1).atStartOfDay(ZONE).toInstant(); }
  }
  public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
  private static final Pattern UUID_TEXT =
      Pattern.compile("(?i)\\b(?:[a-z][a-z0-9_-]*:\\s*)?[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\b");
  private static final Pattern SOURCE_REFERENCE =
      Pattern.compile("(?i)\\b(?:FSI|PRICE|METRIC|MACRO):\\s*\\d+\\b");
  private static final Pattern ID_FIELD =
      Pattern.compile("(?:^|_)(?:id|ids|uuid|uuids)$", Pattern.CASE_INSENSITIVE);

  private final UserSecurityQueryRepository repo;
  private final ObjectMapper json;

  public UserReadSupport(UserSecurityQueryRepository repo, ObjectMapper json) {
    this.repo = repo;
    this.json = json;
  }

  public Map<String, Object> resolve(String symbol, String exchange) {
    var matches = repo.resolve(code(symbol), optionalCode(exchange));
    if (matches.size() > 1)
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Security is ambiguous; specify exchange");
    return requiredRow(matches.isEmpty() ? null : matches.getFirst(), "Security");
  }

  static String optionalCode(String value) {
    return value == null || value.isBlank() ? null : code(value);
  }

  /** Filters by exchange, where an unknown one would look like an empty market. */
  static String exchange(String value) {
    return option(value, com.hethongdata.taichinh.common.AppParams.SECURITY_EXCHANGES);
  }

  static void requireFound(boolean found, String label) {
    if (!found) throw new ResponseStatusException(HttpStatus.NOT_FOUND, label + " not found");
  }

  static Map<String, Object> requiredRow(Map<String, Object> row, String label) {
    requireFound(row != null && !row.isEmpty(), label);
    return publicRow(row);
  }

  private static Map<String, Object> publicRow(Map<String, Object> row) {
    var result = new LinkedHashMap<String, Object>();
    row.forEach((name, value) -> result.put(name, formatValue(value)));
    return result;
  }

  private static Object formatValue(Object value) {
    if (value instanceof java.math.BigDecimal n) return n.toPlainString();
    if (value instanceof java.math.BigInteger || value instanceof Long || value instanceof UUID
        || value instanceof Instant || value instanceof LocalDate) return value.toString();
    if (value instanceof OffsetDateTime t) return t.toInstant().toString();
    return value;
  }

  static List<Map<String, Object>> publicRows(List<Map<String, Object>> rows) {
    return rows.stream().map(UserReadSupport::publicRow).toList();
  }

  static PageRequest pageRequest(int page, int size, int max) {
    paging(page, size, max);
    return PageRequest.of(page, size);
  }

  static Page<Map<String, Object>> publicPage(
      org.springframework.data.domain.Page<Map<String, Object>> page, String... notes) {
    return publicPage(page, page::getTotalElements, notes);
  }

  static Page<Map<String, Object>> publicPage(
      Slice<Map<String, Object>> slice, LongSupplier count, String... notes) {
    // A short or full final slice tells us the total, except beyond the last page.
    long total = slice.hasNext() || (!slice.hasContent() && slice.getNumber() > 0)
        ? count.getAsLong() : slice.getPageable().getOffset() + slice.getNumberOfElements();
    return new Page<>(publicRows(slice.getContent()), total, slice.getNumber(), slice.getSize(),
        slice.hasNext(), meta(notes));
  }

  public static Meta meta(String... notes) {
    return new Meta(ZONE.getId(), "DECIMAL_STRING", Instant.now(), List.of(notes));
  }

  public static <T> Data<T> data(T value, String... notes) {
    return new Data<>(value, meta(notes));
  }

  public static void paging(int page, int size, int max) {
    if (page < 0 || size < 1 || size > max || (long) page * size > 10000)
      throw new InvalidPaginationException("page >= 0, size 1.." + max + ", offset <= 10000 required");
  }

  public static String code(String value) {
    if (value == null || !value.trim().matches("[A-Za-z0-9][A-Za-z0-9._-]{0,39}"))
      throw new IllegalArgumentException("Invalid code or symbol");
    return value.trim().toUpperCase(Locale.ROOT);
  }

  public static String search(String value) {
    // Some Vietnamese keyboards send combining accents; stored names use composed characters.
    String text = value == null ? "" : java.text.Normalizer.normalize(value.trim(), java.text.Normalizer.Form.NFC);
    if (text.length() > 100) throw new IllegalArgumentException("Search is limited to 100 characters");
    return "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
  }

  public static String option(String value, Set<String> allowed) {
    if (value == null || value.isBlank()) return null;
    String normalized = value.trim().toUpperCase(Locale.ROOT);
    if (!allowed.contains(normalized))
      throw new IllegalArgumentException("Expected one of " + new TreeSet<>(allowed));
    return normalized;
  }

  public static List<String> codes(String csv, int max) {
    if (csv == null || csv.isBlank()) throw new IllegalArgumentException("A comma-separated code list is required");
    if (csv.length() > max * 41) throw new IllegalArgumentException("Code list is too long");
    var values = Arrays.stream(csv.split(",", -1)).map(UserReadSupport::code).distinct().toList();
    if (values.size() > max) throw new IllegalArgumentException("At most " + max + " distinct codes");
    return values;
  }

  public static String publicSourceUrl(Object value) {
    if (value == null) return null;
    try {
      var uri = java.net.URI.create(value.toString());
      return Set.of("http", "https").contains(Objects.toString(uri.getScheme(), "").toLowerCase(Locale.ROOT))
          && uri.getHost() != null && uri.getUserInfo() == null && uri.getRawQuery() == null && uri.getFragment() == null
          ? uri.toASCIIString() : null;
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  public static Window window(LocalDate from, LocalDate to, int defaultYears, int maxYears) {
    LocalDate end = to == null ? LocalDate.now(ZONE) : to;
    LocalDate start = from == null ? end.minusYears(defaultYears) : from;
    if (start.isAfter(end) || start.isBefore(end.minusYears(maxYears)) || start.getYear() < 1900 || end.getYear() > 2200)
      throw new IllegalArgumentException("Invalid date range; maximum " + maxYears + " calendar years, years 1900..2200");
    return new Window(start, end);
  }

  public JsonNode publicAiJson(JsonNode node) {
    if (node.isNumber()) return json.getNodeFactory().textNode(node.asText());
    if (node.isTextual()) {
      String value = UUID_TEXT.matcher(node.asText()).replaceAll("dữ liệu nguồn");
      return json.getNodeFactory().textNode(SOURCE_REFERENCE.matcher(value).replaceAll("dữ liệu nguồn")
          .replaceAll("dữ liệu nguồn(?:(?:,\\s*|\\s+(?:và|and)\\s+)dữ liệu nguồn)+", "dữ liệu nguồn"));
    }
    if (node.isObject()) {
      var out = json.createObjectNode();
      node.fields().forEachRemaining(e -> {
        String field = e.getKey().replaceAll("([a-z0-9])([A-Z])", "$1_$2");
        if (!ID_FIELD.matcher(field).find()
            && !UUID_TEXT.matcher(e.getKey()).find() && !SOURCE_REFERENCE.matcher(e.getKey()).find())
          out.set(e.getKey(), publicAiJson(e.getValue()));
      });
      return out;
    }
    if (node.isArray()) {
      var out = json.createArrayNode();
      node.forEach(n -> out.add(publicAiJson(n)));
      return out;
    }
    return node.deepCopy();
  }
}

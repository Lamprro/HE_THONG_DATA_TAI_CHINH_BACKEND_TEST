package com.hethongdata.taichinh.dto.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.util.Locale;

/** Apply the same redaction to command JSON, history and the data browser. */
public final class AdminJson {
  private AdminJson() {}

  public static boolean sensitive(String key) {
    return key.toLowerCase(Locale.ROOT).matches(".*(token|secret|password|authorization|cookie|credential|api.?key|private.?key).*" );
  }
  public static JsonNode safe(ObjectMapper json, String text) {
    if (text == null) return null;
    try { return safe(json.readTree(text)); }
    catch (JsonProcessingException e) { return TextNode.valueOf("Invalid stored JSON"); }
  }

  public static JsonNode safe(JsonNode value) {
    if (value == null) return null;
    if (value.isObject()) {
      ObjectNode out = JsonNodeFactory.instance.objectNode();
      value.fields().forEachRemaining(e -> out.set(e.getKey(), sensitive(e.getKey())
          ? TextNode.valueOf("[redacted]") : safe(e.getValue()))); return out;
    }
    if (value.isArray()) { var out=JsonNodeFactory.instance.arrayNode(); value.forEach(v -> out.add(safe(v))); return out; }
    if (value.isNumber()) return TextNode.valueOf(value.asText());
    if (value.isTextual()) return TextNode.valueOf(value.asText()
        .replaceAll("(?i)Bearer\\s+[^\\s\"']+", "Bearer [redacted]")
        .replaceAll("(?i)((?:token|api_key|apiKey|password|secret)=)[^&\\s]+", "$1[redacted]"));
    return value;
  }

  public static String cleanText(String value) {
    return value == null ? null : safe(TextNode.valueOf(value)).asText();
  }
}

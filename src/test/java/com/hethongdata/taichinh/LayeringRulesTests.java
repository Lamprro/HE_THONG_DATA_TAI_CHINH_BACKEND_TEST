package com.hethongdata.taichinh;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class LayeringRulesTests {
  @Test
  void repositoriesAreSpringDataJpaInterfaces() throws Exception {
    var root = Path.of("src/main/java/com/hethongdata/taichinh/repository");
    var invalid = new ArrayList<String>();
    try (var files = Files.walk(root)) {
      for (var file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
        var name = root.relativize(file).toString().replace('\\', '.').replace('/', '.');
        var type = Class.forName("com.hethongdata.taichinh.repository." + name.replace(".java", ""));
        if (!type.isInterface() || !org.springframework.data.jpa.repository.JpaRepository.class.isAssignableFrom(type)) {
          invalid.add(name);
        }
      }
    }
    assertEquals(List.of(), invalid, "All repositories must extend JpaRepository");
  }

  @Test
  void noSqlOutsideRepository() throws Exception {
    Path root = Path.of("src/main/java/com/hethongdata/taichinh");
    var bad = new ArrayList<String>();
    try (var files = Files.walk(root)) {
      for (Path p : files.filter(f -> f.toString().endsWith(".java")).toList()) {
        String rel = root.relativize(p).toString().replace('\\', '/');
        String s = Files.readString(p);
        if (s.contains("JdbcTemplate") || s.contains("jakarta.persistence.EntityManager")
            || s.contains(".createNativeQuery(") || s.contains("java.sql.Connection")
            || !rel.startsWith("repository/") && s.matches("(?is).*\\b(select\\s+[\\w*(]|insert\\s+into|update\\s+\\w+\\s+set|delete\\s+from)\\b.*")) {
          bad.add(rel);
        }
      }
    }
    assertEquals(List.of(), bad, "SQL/JdbcTemplate ngoài repository");
  }
}

package com.hethongdata.taichinh.service.admin;

import static com.hethongdata.taichinh.security.SecurityConfiguration.currentActor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.dto.admin.AdminJson;
import com.hethongdata.taichinh.repository.jpa.admin.AdminCommandJpaRepository;
import com.hethongdata.taichinh.service.ingestion.ChecksumService;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Records an applied admin change in the command ledger, in the caller's transaction. */
@Component
public class AdminChangeLog {
  private final AdminCommandJpaRepository commands;
  private final ObjectMapper json;
  private final ChecksumService hashes;

  public AdminChangeLog(AdminCommandJpaRepository commands, ObjectMapper json, ChecksumService hashes) {
    this.commands = commands;
    this.json = json;
    this.hashes = hashes;
  }

  @Transactional
  public void record(String action, String resource, String reason, Object before, Object after) {
    var change = new LinkedHashMap<String, Object>();
    change.put("before", before);
    change.put("after", after);
    String body = AdminJson.safe(json.valueToTree(change)).toString();
    commands.insertApplied(UUID.randomUUID(), hashes.sha256(body), action, resource, reason, body, currentActor());
  }
}

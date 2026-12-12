package com.hethongdata.taichinh.entity.llm;

import jakarta.persistence.*;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "llm_runs")
public class LlmRunEntity {
  @Id private UUID id;
  @Column(name = "task_code") private String taskCode;
  private String status;

  public UUID getId() { return id; }
  public String getTaskCode() { return taskCode; }
  public String getStatus() { return status; }
}

package com.hethongdata.taichinh.repository.support;

import jakarta.persistence.EntityManagerFactory;
import java.time.Duration;
import org.springframework.stereotype.Repository;

@Repository
public class DatabaseProbeRepository {
  private final EntityManagerFactory factory;

  public DatabaseProbeRepository(EntityManagerFactory factory) {
    this.factory = factory;
  }

  public boolean probe(Duration timeout) {
    try (var entities = factory.createEntityManager()) {
      var value = entities.createNativeQuery("SELECT 1")
          .setHint("jakarta.persistence.query.timeout", (int) timeout.toMillis())
          .getSingleResult();
      return value instanceof Number number && number.intValue() == 1;
    }
  }
}

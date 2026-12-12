package com.hethongdata.taichinh.repository.support;

import jakarta.persistence.EntityManagerFactory;
import java.util.function.Supplier;
import org.springframework.stereotype.Repository;

@Repository
public class AdvisoryLockRepository {
  private final EntityManagerFactory factory;

  public AdvisoryLockRepository(EntityManagerFactory factory) {
    this.factory = factory;
  }

  public <T> T whileHoldingLock(String key, Supplier<T> work, Supplier<T> onBusy) {
    try (var entities = factory.createEntityManager()) {
      var transaction = entities.getTransaction();
      transaction.begin();
      try {
        boolean locked = Boolean.TRUE.equals(entities.createNativeQuery(
                "select pg_try_advisory_xact_lock(hashtext(:key))")
            .setParameter("key", key)
            .getSingleResult());
        return locked ? work.get() : onBusy.get();
      } finally {
        if (transaction.isActive()) transaction.rollback();
      }
    }
  }
}

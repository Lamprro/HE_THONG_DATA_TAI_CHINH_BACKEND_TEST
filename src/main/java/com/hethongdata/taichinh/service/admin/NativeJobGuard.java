package com.hethongdata.taichinh.service.admin;

import com.hethongdata.taichinh.repository.jpa.admin.AdvisoryLockRepository;
import java.util.UUID;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Database lock covers native manual, queue and scheduler entry points across instances. */
@Component
public class NativeJobGuard {
  private final AdvisoryLockRepository lockRepository;

  private final TransactionTemplate lockTransaction;
  private final TransactionTemplate independentWork;

  public NativeJobGuard(AdvisoryLockRepository lockRepository, PlatformTransactionManager manager) {
    this.lockRepository = lockRepository;
    lockTransaction = new TransactionTemplate(manager);
    lockTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    independentWork = new TransactionTemplate(manager);
    independentWork.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
  }

  public <T> T run(UUID id, Supplier<T> work) {
    return lockTransaction.execute(status -> {
      if (!lockRepository.tryLock("financial-native-job:" + id)) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "This native job is already running on another worker");
      }
      // Keep the lock until completion while allowing the job to commit each stage independently.
      return independentWork.execute(ignored -> work.get());
    });
  }
}

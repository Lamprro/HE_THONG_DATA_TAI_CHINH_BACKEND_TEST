package com.hethongdata.taichinh.service.admin;

import com.hethongdata.taichinh.repository.support.AdvisoryLockRepository;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Database lock covers native manual, queue and scheduler entry points across instances. */
@Component
public class NativeJobGuard {
  private final AdvisoryLockRepository lockRepository;

  public NativeJobGuard(AdvisoryLockRepository lockRepository) {
    this.lockRepository = lockRepository;
  }

  public <T> T run(UUID id, Supplier<T> work) {
    return lockRepository.whileHoldingLock("financial-native-job:" + id, work, () -> {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "This native job is already running on another worker");
    });
  }
}

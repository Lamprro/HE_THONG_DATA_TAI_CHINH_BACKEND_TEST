package com.hethongdata.taichinh.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.hethongdata.taichinh.controller.HealthController;
import jakarta.persistence.PersistenceException;
import com.hethongdata.taichinh.repository.jpa.admin.DatabaseProbeRepository;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

class DatabaseHealthServiceTests {
  @Test void readinessQueriesDatabase() throws Exception {
    var source = mock(DatabaseProbeRepository.class);
    when(source.probe()).thenReturn(1);
    var health = new DatabaseHealthService(source, Duration.ofSeconds(2));
    try {
      assertThat(new HealthController(health).health().getStatusCode().value()).isEqualTo(200);
      verify(source).probe();
    } finally { health.close(); }
  }

  @Test void databaseFailureReturns503WithoutExposingCredentialsAndLivenessRemainsUp() throws Exception {
    var source = mock(DatabaseProbeRepository.class);
    when(source.probe()).thenThrow(new PersistenceException("private connection details"));
    var health = new DatabaseHealthService(source, Duration.ofSeconds(2));
    try {
      var controller = new HealthController(health);
      var response = controller.health();
      assertThat(response.getStatusCode().value()).isEqualTo(503);
      assertThat(response.getBody().toString()).doesNotContain("private connection details");
      assertThat(controller.live().getStatusCode().value()).isEqualTo(200);
      verify(source, times(1)).probe();
    } finally { health.close(); }
  }

  @Test void slowPoolIsBoundedAndConcurrentChecksDoNotQueueAnotherConnection() throws Exception {
    var source = mock(DatabaseProbeRepository.class);
    var release = new CountDownLatch(1);
    when(source.probe()).thenAnswer(i -> {
      // Simulate a JDBC driver that ignores cancellation while acquiring a connection.
      boolean done = false;
      while (!done) try { release.await(); done = true; } catch (InterruptedException ignored) {}
      throw new PersistenceException("released");
    });
    var health = new DatabaseHealthService(source, Duration.ofMillis(100));
    try {
      long start = System.nanoTime();
      assertThat(health.check().reason()).isEqualTo("TIMEOUT");
      assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
      assertThat(health.check().reason()).isEqualTo("TIMEOUT");
      verify(source, times(1)).probe();
    } finally { release.countDown(); health.close(); }
  }
}

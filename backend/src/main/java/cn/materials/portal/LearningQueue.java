package cn.materials.portal;

import static cn.materials.portal.Store.*;

import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class LearningQueue {

  private final Store store;
  private final LearningClient client;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final AtomicBoolean busy = new AtomicBoolean();

  LearningQueue(Store store, LearningClient client) {
    this.store = store;
    this.client = client;
  }

  @Scheduled(fixedDelay = 2000)
  void poll() {
    if (busy.get()) return;
    var row = store.one(
      "SELECT id FROM learning_jobs WHERE status='queued' ORDER BY created_at LIMIT 1"
    );
    if (row == null || !busy.compareAndSet(false, true)) return;
    worker.execute(() -> {
      try {
        run(str(row, "id"));
      } finally {
        busy.set(false);
      }
    });
  }

  void run(String id) {
    if (
      store.update(
        "UPDATE learning_jobs SET status='running',started_at=? WHERE id=? AND status='queued'",
        now(),
        id
      ) != 1
    ) return;
    try {
      var row = store.one("SELECT config FROM learning_jobs WHERE id=?", id);
      var result = client.request(
        "/train/" + id,
        str(row, "config").getBytes(StandardCharsets.UTF_8)
      );
      store.update(
        "UPDATE learning_jobs SET status='done',result=? WHERE id=? AND status='running'",
        store.encode(result),
        id
      );
    } catch (RuntimeException e) {
      String message =
        e instanceof ResponseStatusException error
          ? error.getReason()
          : "训练失败，请检查参数后重试";
      store.update(
        "UPDATE learning_jobs SET status='failed',error_message=? WHERE id=? AND status='running'",
        message.substring(0, Math.min(490, message.length())),
        id
      );
    }
  }

  @Scheduled(fixedDelay = 60000)
  void cleanup() {
    store.update(
      "UPDATE learning_jobs SET status='failed',error_message='训练中断，请重新运行' WHERE status='running' AND started_at<?",
      now() - Duration.ofMinutes(3).toMillis()
    );
    store.update(
      "DELETE FROM learning_jobs WHERE created_at<? AND status NOT IN ('running','queued')",
      now() - Duration.ofDays(30).toMillis()
    );
  }

  @PreDestroy
  void stop() {
    worker.shutdownNow();
  }
}

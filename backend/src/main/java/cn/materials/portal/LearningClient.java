package cn.materials.portal;

import static cn.materials.portal.Store.*;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class LearningClient {

  private final Store store;
  private final String base;
  private final HttpClient http = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(4))
    .build();

  LearningClient(
    Store store,
    @Value("${ML_URL:http://127.0.0.1:8000}") String base
  ) {
    this.store = store;
    this.base = base;
  }

  Map<String, Object> request(String path, byte[] body) {
    var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(
      Duration.ofSeconds(path.startsWith("/train/") ? 120 : 25)
    );
    if (body != null) {
      request.header(
        "Content-Type",
        path.startsWith("/parse")
          ? "application/octet-stream"
          : "application/json"
      );
      request.POST(HttpRequest.BodyPublishers.ofByteArray(body));
    }
    try {
      var response = http.send(
        request.build(),
        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
      );
      if (response.statusCode() == 400) {
        throw fail(400, str(store.decode(response.body()), "detail"));
      }
      require(
        response.statusCode() != 422,
        400,
        "请检查数据、必填参数及参数范围"
      );
      require(
        response.statusCode() == 200,
        502,
        "计算失败，请检查数据或稍后重试"
      );
      return store.decode(response.body());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw fail(503, "计算中断，请重新运行");
    } catch (IOException e) {
      throw fail(503, "计算服务暂时不可用或请求超时");
    }
  }
}

package cn.materials.portal;

import static cn.materials.portal.Store.*;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/account/learning")
class LearningController {

  private final Store store;
  private final Auth auth;
  private final LearningClient client;

  LearningController(Store store, Auth auth, LearningClient client) {
    this.store = store;
    this.auth = auth;
    this.client = client;
  }

  private String owner(HttpServletRequest request) {
    return str(auth.requireUser(request), "user_id");
  }

  @GetMapping("/sample")
  Object sample(HttpServletRequest request) {
    owner(request);
    return client.request("/sample", null);
  }

  @PostMapping("/import")
  Object parse(
    @RequestParam("file") MultipartFile file,
    @RequestParam(defaultValue = "0") int sheet,
    @RequestParam(defaultValue = "comma") String delimiter,
    HttpServletRequest request
  ) throws IOException {
    auth.rate("learning-import:" + owner(request), 30);
    require(
      !file.isEmpty() && file.getSize() <= 2_000_000,
      400,
      "文件大小应在 2 MB 以内"
    );
    String name = Objects.toString(file.getOriginalFilename(), "").toLowerCase(
      Locale.ROOT
    );
    require(
      name.endsWith(".csv") || name.endsWith(".xlsx"),
      400,
      "请上传 CSV 或 XLSX 文件"
    );
    String separator = switch (delimiter) {
      case "tab" -> "%09";
      case "semicolon" -> "%3B";
      default -> "%2C";
    };
    String type = name.endsWith(".csv") ? "csv" : "xlsx";
    var parsed = client.request(
      "/parse?kind=" + type + "&sheet=" + sheet + "&delimiter=" + separator,
      file.getBytes()
    );
    boundedJson(parsed);
    return parsed;
  }

  private String boundedJson(Object data) {
    var json = store.encode(data);
    require(
      json.getBytes(StandardCharsets.UTF_8).length <= 3_000_000,
      400,
      "数据过大，请减少行数或列数"
    );
    return json;
  }

  @GetMapping("/jobs")
  Object history(HttpServletRequest request) {
    return store.rows(
      "SELECT id,title,created_at,status FROM learning_jobs WHERE owner_id=? ORDER BY created_at DESC LIMIT 100",
      owner(request)
    );
  }

  private Map<String, Object> job(String id, String user) {
    var row = store.one(
      "SELECT * FROM learning_jobs WHERE id=? AND owner_id=?",
      id,
      user
    );
    require(row != null, 404, "任务不存在或已过期");
    return row;
  }

  @GetMapping("/jobs/{id}")
  Object detail(@PathVariable String id, HttpServletRequest request) {
    var row = job(id, owner(request));
    row.remove("owner_id");
    row.put("config", store.decode(row.get("config")));
    if (row.get("result") != null) row.put(
      "result",
      store.decode(row.get("result"))
    );
    return row;
  }

  @PostMapping("/jobs")
  synchronized Object save(
    @RequestBody Map<String, Object> config,
    @RequestParam(defaultValue = "false") boolean run,
    HttpServletRequest request
  ) {
    var user = owner(request);
    auth.rate("learning-save:" + user, 20);
    var title = str(config, "title").trim();
    require(
      !title.isEmpty() && title.length() <= 80,
      400,
      "请输入 1 至 80 个字符的工作流名称"
    );
    if (run) {
      require(
        store.one(
          "SELECT id FROM learning_jobs WHERE owner_id=? AND status IN ('queued','running') LIMIT 1",
          user
        ) == null,
        409,
        "已有任务正在计算或排队，请等待完成"
      );
      require(
        store
          .rows("SELECT id FROM learning_jobs WHERE status='queued' LIMIT 10")
          .size() < 10,
        429,
        "当前排队任务较多，请稍后重试"
      );
    }
    require(
      store
        .rows("SELECT id FROM learning_jobs WHERE owner_id=? LIMIT 100", user)
        .size() < 100,
      409,
      "已达到 100 条记录上限，请先清理历史记录"
    );
    var id = id();
    store.update(
      "INSERT INTO learning_jobs (id,owner_id,title,status,created_at,config) VALUES(?,?,?,?,?,?)",
      id,
      user,
      title,
      run ? "queued" : "draft",
      now(),
      boundedJson(config)
    );
    return Map.of("id", id);
  }

  @DeleteMapping("/jobs/{id}")
  void delete(@PathVariable String id, HttpServletRequest request) {
    var user = owner(request);
    var row = job(id, user);
    if ("done".equals(row.get("status"))) {
      client.request("/remove/" + row.get("id"), new byte[0]);
    }
    require(
      store.update(
        "DELETE FROM learning_jobs WHERE id=? AND owner_id=? AND status NOT IN ('queued','running')",
        id,
        user
      ) == 1,
      409,
      "任务运行中或不存在"
    );
  }

  @PostMapping("/jobs/{id}/predict")
  Object predict(
    @PathVariable String id,
    @RequestBody Map<String, Object> table,
    HttpServletRequest request
  ) {
    var user = owner(request);
    auth.rate("learning-predict:" + user, 20);
    var row = job(id, user);
    require("done".equals(row.get("status")), 409, "请先完成训练");
    return client.request(
      "/predict/" + row.get("id"),
      boundedJson(table).getBytes(StandardCharsets.UTF_8)
    );
  }
}

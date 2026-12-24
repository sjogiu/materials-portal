package cn.materials.portal;

import static cn.materials.portal.Store.*;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class PlatformSessions {

  private final DatasetService datasets;
  private final Store store;

  private static final class Entry {

    final String value;
    final long expiry;

    Entry(String value, long millis) {
      this.value = value;
      expiry = now() + millis;
    }
  }

  private final Map<String, Entry> challenges = new ConcurrentHashMap<>();
  private final Map<String, Entry> sessions = new ConcurrentHashMap<>();
  private final Set<String> running = ConcurrentHashMap.newKeySet();

  PlatformSessions(DatasetService datasets, Store store) {
    this.datasets = datasets;
    this.store = store;
  }

  @Scheduled(fixedDelay = 60000)
  void expire() {
    challenges.values().removeIf(v -> v.expiry <= now());
    sessions
      .entrySet()
      .removeIf(
        e ->
          e.getValue().expiry <= now() ||
          store.one(
            "SELECT token_hash FROM sessions WHERE token_hash=? AND expires_at>?",
            e.getKey(),
            now()
          ) == null
      );
  }

  private boolean valid(Entry entry) {
    return entry != null && entry.expiry > now();
  }

  Map<String, Boolean> status(String sid) {
    return Map.of(
      "available",
      datasets.available(),
      "insecure",
      datasets.insecure(),
      "connected",
      valid(sessions.get(sid))
    );
  }

  Map<String, String> captcha(String sid) {
    var r = datasets.personal("captchaImage?item=" + now(), null, "");
    String uuid = r.path("uuid").asText(""),
      img = r.path("img").asText("");
    require(
      !uuid.isBlank() && !img.isBlank() && img.length() < 500000,
      502,
      "验证码获取失败"
    );
    challenges.put(sid, new Entry(uuid, 120000));
    return Map.of("image", img);
  }

  Map<String, Boolean> login(String sid, Map<String, String> form) {
    Entry challenge = challenges.remove(sid);
    require(valid(challenge), 400, "验证码已失效，请刷新后重试");
    String user = Objects.toString(form.get("username"), "").trim();
    String digest = Objects.toString(form.get("digest"), "");
    String code = Objects.toString(form.get("code"), "").trim();
    require(
      !user.isEmpty() &&
        user.length() <= 128 &&
        digest.matches("[a-f0-9]{64}") &&
        !code.isEmpty() &&
        code.length() <= 16,
      400,
      "请检查登录信息"
    );
    var r = datasets.personal(
      "login",
      Map.of(
        "username",
        user,
        "password",
        digest,
        "code",
        code,
        "uuid",
        challenge.value
      ),
      ""
    );
    String token = r.path("token").asText("");
    require(
      !token.isBlank() && token.length() <= 8192 && token.matches("[!-~]+"),
      502,
      "平台未返回有效会话"
    );
    var info = datasets.personal("getInfo", null, token);
    require(info.path("user").isObject(), 403, "平台用户身份校验失败");
    sessions.put(sid, new Entry(token, 30 * 60_000L));
    return status(sid);
  }

  void disconnect(String sid) {
    challenges.remove(sid);
    sessions.remove(sid);
  }

  Map<String, Object> load(String sid, String key) {
    return load(sid, key, false);
  }

  Map<String, Object> load(String sid, String key, boolean preview) {
    var session = sessions.get(sid);
    require(valid(session), 403, "请先连接数据平台，已过期的连接需要重新登录");
    require(running.add(sid), 409, "当前已有导入任务");
    try {
      return datasets.table(
        key,
        () -> {
          require(
            valid(session) && sessions.get(sid) == session,
            409,
            "数据平台连接已变更，请重新导入"
          );
          return session.value;
        },
        preview
      );
    } catch (ResponseStatusException e) {
      if (
        e.getStatusCode().value() == 403 &&
        e.getReason() != null &&
        e.getReason().startsWith("数据平台未授权")
      ) {
        sessions.remove(sid, session);
        throw fail(403, "连接已失效或无读取权限，请重新连接并确认数据权限");
      }
      throw e;
    } finally {
      running.remove(sid);
    }
  }
}

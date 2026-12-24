package cn.materials.portal;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

class DatasetTest {

  boolean published, repeat;
  String authHeader;
  HttpServer http;
  DatasetService service;
  String visibility = "0";
  int code = 200;
  AtomicInteger pages = new AtomicInteger();

  @BeforeEach
  void setup() throws Exception {
    var json = new ObjectMapper();
    http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    http.createContext("/", x -> {
      String path = x.getRequestURI().getPath();
      Object response;
      if (path.contains("getDatasetById")) {
        response = Map.of(
          "code",
          200,
          "data",
          Map.of(
            "datasetInfo",
            Map.of(
              "datasetId",
              "123",
              "templateId",
              "456",
              "dataVisibility",
              visibility
            )
          )
        );
      } else if (path.contains("getSetPageCollectList")) {
        response = Map.of(
          "result",
          "success",
          "data",
          Map.of(
            "total",
            1,
            "records",
            List.of(
              Map.of("dataset_id", "123", "title", "Ti", "visibility", "公益")
            )
          )
        );
      } else if (path.equals("/dynamics/captchaImage")) {
        response = Map.of("code", 200, "uuid", "once", "img", "abc");
      } else if (path.equals("/dynamics/login")) {
        var body = json.readTree(x.getRequestBody());
        response = Map.of(
          "code",
          body.path("uuid").asText().equals("once") ? 200 : 403,
          "token",
          "fixture"
        );
      } else if (path.equals("/dynamics/getInfo")) {
        response = Map.of("code", 200, "user", Map.of("id", "local"));
      } else if (
        published &&
        path.equals("/dynamics/business/queryBusinessDataAddCollect")
      ) {
        authHeader = x.getRequestHeaders().getFirst("Authorization");
        var body = json.readTree(x.getRequestBody());
        var page = body.path("pageNum").asInt();
        int start = repeat ? 0 : (page - 1) * 50;
        pages.incrementAndGet();
        var rows = new ArrayList<Object>();
        for (int i = start; i < Math.min(start + 50, 3228); i++) {
          var content = Map.of(
            "object",
            Map.of("blocks", Map.of("采集人员", "private", "编号", "M" + i)),
            "operations",
            List.of(
              Map.of("id", "op1", "blocks", Map.of("时间", "4")),
              Map.of("id", "op2", "blocks", Map.of("时间", "6"))
            ),
            "results",
            List.of(
              Map.of(
                "id",
                "r1",
                "blocks",
                Map.of(
                  "SEM",
                  Map.of("平均粒径", i),
                  "TEM",
                  Map.of("平均粒径", i + 1)
                )
              )
            )
          );
          rows.add(Map.of("id", "213024713978636" + i, "content", content));
        }
        response = Map.of(
          "total",
          "3228",
          "rows",
          rows,
          "code",
          body.path("conditions").path("audit_status").asText().equals("1")
            ? 0
            : 400
        );
      } else {
        int page = json.readTree(x.getRequestBody()).path("pageNum").asInt();
        pages.incrementAndGet();
        response = Map.of(
          "code",
          code,
          "total",
          2,
          "rows",
          List.of(
            Map.of(
              "id",
              page,
              "content",
              Map.of("材料", Map.of("Ti", page + 2))
            )
          )
        );
      }
      byte[] bytes = json.writeValueAsBytes(response);
      x.sendResponseHeaders(200, bytes.length);
      x.getResponseBody().write(bytes);
      x.close();
    });
    http.start();
    var env = new MockEnvironment().withProperty(
      "app.resources.base-url",
      "http://127.0.0.1:" + http.getAddress().getPort()
    );
    service = new DatasetService(json, new ResourceService(json, env), "") {
      @Override
      boolean available() {
        return published;
      }
    };
  }

  @AfterEach
  void close() {
    http.stop(0);
  }

  @Test
  void httpLoginRequiresExplicitProductionOptInAndExactEndpoints() {
    var json = new ObjectMapper();
    var env = new MockEnvironment().withProperty(
      "app.resources.base-url",
      "http://171.221.175.91:50003"
    );
    var target = new DatasetService(json, new ResourceService(json, env), "");
    ReflectionTestUtils.setField(target, "production", true);
    ReflectionTestUtils.setField(target, "origin", "https://www.biomatbd.cn");
    ReflectionTestUtils.setField(target, "localHttp", true);
    ReflectionTestUtils.setField(target, "bind", "127.0.0.1");
    assertFalse(target.available());
    ReflectionTestUtils.setField(target, "allowHttpLogin", true);
    assertTrue(target.available());
    assertTrue(target.insecure());
    ReflectionTestUtils.setField(target, "production", false);
    assertTrue(target.available());
    ReflectionTestUtils.setField(target, "origin", "http://www.biomatbd.cn");
    assertFalse(target.available());
    ReflectionTestUtils.setField(target, "allowHttpLogin", false);
    assertTrue(target.available());
    ReflectionTestUtils.setField(target, "bind", "0.0.0.0");
    assertFalse(target.available());
    env.setProperty("app.resources.base-url", "http://171.221.175.91:50004");
    var other = new DatasetService(json, new ResourceService(json, env), "");
    ReflectionTestUtils.setField(other, "production", true);
    ReflectionTestUtils.setField(other, "origin", "https://www.biomatbd.cn");
    ReflectionTestUtils.setField(other, "allowHttpLogin", true);
    assertFalse(other.available());
    env.setProperty("app.resources.base-url", "https://example.org");
    assertTrue(
      new DatasetService(json, new ResourceService(json, env), "").available()
    );
  }

  @Test
  void previewIsolatesComplexFieldsAndRetainsArrayPositions() throws Exception {
    var draft = new DatasetPreview();
    var json = new ObjectMapper();
    draft.add(
      json.readTree(
        """
        {"object":{"blocks":{"名称":"原值"," 名称 ":"另一个","_hide":"secret",
        "组":[{"值":2,"电话":"secret"},{},{"值":4}],"温度":[1,null,2],"嵌套":[[1,2]]}},
        "operations":[{"id":"x","blocks":{"时间":5}},{"id":"x","blocks":{"时间":6}}]}
        """
      )
    );
    draft.add(
      json.valueToTree(
        Map.of("长字段".repeat(50), "ok", "超长", "a".repeat(2001))
      )
    );
    var result = json.valueToTree(draft.finish("test"));
    assertFalse(result.toString().contains("secret"));
    assertEquals(7, result.path("paths").size());
    var row = result.path("rows").get(0);
    assertEquals(
      List.of("2", "", "4"),
      json.convertValue(row.get("2"), List.class)
    );
    assertEquals(
      List.of("1", "", "2"),
      json.convertValue(row.get("3"), List.class)
    );
    assertEquals("6", row.get("5").asText());
    assertEquals(3, result.path("skipped").size());
  }

  @Test
  void pagesAreJoinedByFieldName() {
    assertTrue(service.list("").toString().contains("Ti"));
    assertEquals(
      Map.of(
        "headers",
        Set.of("材料 / Ti"),
        "rows",
        List.of(List.of("3"), List.of("4"))
      ),
      service.table("123").get("table")
    );
    assertEquals(2, pages.get());
  }

  @Test
  void restrictedSourcesNeverReturnRows() {
    for (String access : List.of("1", "2", "unknown")) {
      visibility = access;
      assertThrows(ResponseStatusException.class, () -> service.table("123"));
    }
    assertEquals(0, pages.get());
    visibility = "0";
    code = 401;
    assertEquals(
      403,
      assertThrows(ResponseStatusException.class, () -> service.table("123"))
        .getStatusCode()
        .value()
    );
  }

  @Test
  void personalSessionAndPublishedRows() {
    var sessions = new PlatformSessions(service, null);
    assertThrows(ResponseStatusException.class, () ->
      sessions.captcha("first")
    );
    published = true;
    var form = Map.of(
      "username",
      "fixture",
      "digest",
      "a".repeat(64),
      "code",
      "123"
    );
    sessions.captcha("first");
    assertThrows(ResponseStatusException.class, () ->
      sessions.login("other", form)
    );
    assertTrue(sessions.login("first", form).get("connected"));
    assertThrows(ResponseStatusException.class, () ->
      sessions.login("first", form)
    );
    assertThrows(ResponseStatusException.class, () ->
      sessions.load("other", "123")
    );
    var table = (Map<?, ?>) sessions.load("first", "123").get("table");
    assertEquals("Bearer fixture", authHeader);
    assertEquals(65, pages.get());
    assertEquals(3228, ((List<?>) table.get("rows")).size());
    assertEquals(
      Set.of(
        "材料 / 编号",
        "操作 [op1] / 时间",
        "操作 [op2] / 时间",
        "结果 [r1] / SEM / 平均粒径",
        "结果 [r1] / TEM / 平均粒径"
      ),
      table.get("headers")
    );
    pages.set(0);
    var preview = sessions.load("first", "123", true);
    assertEquals(3228, ((List<?>) preview.get("rows")).size());
    assertEquals(65, pages.get());
    repeat = true;
    assertThrows(ResponseStatusException.class, () ->
      sessions.load("first", "123", true)
    );
    assertThrows(ResponseStatusException.class, () ->
      sessions.load("first", "123")
    );
    sessions.disconnect("first");
    assertThrows(ResponseStatusException.class, () ->
      sessions.load("first", "123")
    );
  }
}

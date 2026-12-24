package cn.materials.portal;

import static cn.materials.portal.Store.*;

import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class DatasetService {

  private final HttpClient http = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(5))
    .build();
  private final ObjectMapper json;
  private final String base, credential;

  DatasetService(
    ObjectMapper json,
    ResourceService resources,
    @Value("${DATASET_READ_AUTHORIZATION:}") String credential
  ) {
    this.json = json;
    this.base = resources.config("base-url").replaceAll("/$", "");
    this.credential = credential;
  }

  @Value("${DATASET_LOCAL_HTTP:false}")
  private boolean localHttp;

  @Value("${server.address:}")
  private String bind;

  @Value("${DATASET_ALLOW_HTTP_LOGIN:false}")
  private boolean allowHttpLogin;

  @Value("${app.production:false}")
  private boolean production;

  @Value("${app.origin:}")
  private String origin;

  boolean insecure() {
    return !base.startsWith("https://");
  }

  boolean available() {
    if (!insecure()) return true;
    if (!base.equals("http://171.221.175.91:50003")) return false;
    if (production || allowHttpLogin) {
      return allowHttpLogin && "https://www.biomatbd.cn".equals(origin);
    }
    return localHttp && "127.0.0.1".equals(bind);
  }

  private JsonNode read(String path, Object params, boolean authorized) {
    return read(path, params, authorized ? credential : "", false);
  }

  JsonNode personal(String path, Object body, String token) {
    require(available(), 503, "数据平台尚未配置安全连接");
    return read(
      "/dynamics/" + path,
      body,
      token.isEmpty() ? "" : "Bearer " + token,
      true
    );
  }

  private JsonNode read(
    String path,
    Object params,
    String authorization,
    boolean personal
  ) {
    try {
      URI uri = URI.create(base + path);
      var request = HttpRequest.newBuilder(uri)
        .timeout(Duration.ofSeconds(12))
        .header("Accept", "application/json");
      if (!authorization.isBlank()) {
        require(
          "https".equalsIgnoreCase(uri.getScheme()) ||
            (personal && available()),
          503,
          "平台只读凭据需要 HTTPS 服务地址"
        );
        request.header("Authorization", authorization);
      }
      if (params != null) request
        .header("Content-Type", "application/json")
        .POST(
          HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(params))
        );
      var response = http.send(
        request.build(),
        HttpResponse.BodyHandlers.ofInputStream()
      );
      try (var body = response.body()) {
        checkAccess(response.statusCode());
        require(response.statusCode() == 200, 502, "数据平台暂时不可用");
        byte[] bytes = body.readNBytes(4000001);
        require(bytes.length <= 4000000, 413, "数据平台响应过大");
        var root = json.readTree(bytes);
        require(root != null && root.isObject(), 502, "数据平台响应异常");
        int code = root.path("code").asInt(-1);
        if (
          path.equals("/dynamics/login") && code != 200 && code != 0
        ) throw fail(403, "平台登录失败，请检查账号、密码和验证码");
        checkAccess(code);
        require(
          (code == 200 ||
            code == 0 ||
            (!root.has("code") &&
              "success".equals(root.path("result").asText()))) &&
            "success".equals(root.path("result").asText("success")),
          502,
          "数据平台查询失败"
        );
        return root;
      }
    } catch (java.io.IOException e) {
      throw fail(502, "数据平台连接失败或响应无效");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw fail(503, "请求中断");
    }
  }

  private void checkAccess(int code) {
    require(
      code != 401 && code != 403,
      403,
      "数据平台未授权读取。请联系管理员，或选择已有权限的本地文件。"
    );
  }

  private void id(String value) {
    require(value.matches("[0-9]{1,24}"), 400, "数据集标识无效");
  }

  record Item(
    String id,
    String title,
    String template,
    String category,
    String author,
    String access,
    long count,
    String industry,
    String product
  ) {}

  Map<String, List<Item>> list(String directory) {
    List<Map<String, Object>> filters = new ArrayList<>();
    filters.add(
      Map.of("type", 12, "connection", 1, "field", "", "param", "数据集")
    );
    if (!directory.isBlank()) {
      require(directory.matches("[a-zA-Z0-9_-]{1,64}"), 400, "分类无效");
      filters.add(
        Map.of("type", 11, "connection", 1, "field", "", "param", directory)
      );
    }
    List<Item> items = new ArrayList<>();
    int total;
    for (int page = 1; page <= 10; page++) {
      var data = read(
        "/database-search/search/getSetPageCollectList",
        Map.of("page", page, "size", 50, "dataSearchList", filters),
        false
      ).path("data");
      total = data.path("total").asInt(-1);
      require(
        data.path("records").isArray() && total >= 0,
        502,
        "数据集列表格式异常"
      );
      for (var r : data.path("records")) {
        var info = r.path("industry_classification_info").path(0);
        items.add(
          new Item(
            r.path("dataset_id").asText(),
            r.path("title").asText(),
            r.path("template_title").asText(""),
            r.path("category").asText(""),
            r.path("author").asText(""),
            r.path("visibility").asText(""),
            r.path("data_count").asLong(),
            info.path("industryName").asText(""),
            info.path("productsCode").asText("")
          )
        );
      }
      if (items.size() >= total) return Map.of("items", items);
    }
    throw fail(413, "目录数据过多，请选择更具体的分类");
  }

  record Detail(
    String id,
    String title,
    String template,
    String templateId,
    String version,
    String summary,
    boolean readable
  ) {}

  Detail detail(String key) {
    id(key);
    var d = read("/dynamics/dataset/getDatasetById/" + key, null, false)
      .path("data")
      .path("datasetInfo");
    String access = d.path("dataVisibility").asText();
    require(
      key.equals(d.path("datasetId").asText()) &&
        Set.of("0", "2").contains(access),
      403,
      "该数据集未公开"
    );
    return new Detail(
      key,
      d.path("datasetName").asText(),
      d.path("templateName").asText(""),
      d.path("templateId").asText(),
      d.path("version").asText(""),
      d.path("datasetSummary").asText(""),
      "0".equals(access)
    );
  }

  Map<String, Object> table(String key) {
    return table(key, null, false);
  }

  Map<String, Object> table(
    String key,
    java.util.function.Supplier<String> token,
    boolean preview
  ) {
    var d = detail(key);
    require(d.readable(), 403, "该数据集只公开元数据");
    id(d.templateId());
    // A portal session alone does not grant access to restricted platform data.
    var item = list("")
      .get("items")
      .stream()
      .filter(x -> key.equals(x.id()))
      .findFirst()
      .orElseThrow(() -> fail(403, "未在公开目录中找到该数据集"));
    require(
      "公益".equals(item.access()),
      403,
      "仅支持公开公益数据集，其他资源需要单独授权"
    );
    var fields = new LinkedHashSet<String>();
    var draft = new DatasetPreview();
    var rows = new ArrayList<Map<String, String>>();
    var visited = new HashSet<String>();
    int total = -1,
      length = 0;
    for (int page = 1; page <= 100; page++) {
      var params = Map.of(
        "datasetId",
        key,
        "template_id",
        d.templateId(),
        "pageNum",
        page,
        "pageSize",
        50,
        "orderField",
        "_score",
        "isDesc",
        true,
        "dataSearchList",
        List.of(),
        "conditions",
        Map.of(
          "audit_status",
          "1",
          "stop_status",
          "1",
          "is_default",
          "0",
          "sample",
          0
        )
      );
      String path = "business/queryBusinessDataAddCollect";
      var result =
        token == null
          ? read("/dynamics/" + path, params, true)
          : personal(path, params, token.get());
      int count = result.path("total").asInt(-1);
      require(count <= 5000, 413, "超过 5000 行限制，请先在平台筛选后上传");
      require(
        count > 0 &&
          (total < 0 || count == total) &&
          result.path("rows").isArray() &&
          !result.path("rows").isEmpty(),
        422,
        "平台行数据为空、已变化或格式不支持"
      );
      total = count;
      for (var row : result.path("rows")) {
        var rowId = row.path("id").asText("");
        require(
          !rowId.isBlank() && visited.add(rowId),
          422,
          "缺少记录标识或分页重复，请检查数据源"
        );
        require(
          key.equals(row.path("dataset_id").asText(key)),
          422,
          "记录所属数据集不一致"
        );
        var content = row.path("content");
        if (preview) {
          draft.add(content);
          continue;
        }
        var values = new LinkedHashMap<String, String>();
        if (content.has("object") && content.path("object").has("blocks")) {
          flatten(content.path("object").path("blocks"), "材料 / ", values, 0);
          blocks(content.path("operations"), "操作", values);
          blocks(content.path("results"), "结果", values);
        } else flatten(content, "", values, 0);
        require(!values.isEmpty(), 422, "该模板没有可读取的表格字段");
        values.values().removeIf(String::isEmpty);
        fields.addAll(values.keySet());
        length += values.values().stream().mapToInt(String::length).sum();
        require(
          fields.size() <= 160 && length <= 2000000,
          413,
          "数据超出 160 列或大小限制"
        );
        rows.add(values);
      }
      if (visited.size() == total) {
        if (token != null) token.get();
        require(d.equals(detail(key)), 409, "导入期间数据版本发生变化，请重试");
        if (preview) return draft.finish(d);
        require(!fields.isEmpty(), 422, "没有可分析的非空字段");
        var payload = Map.<String, Object>of(
          "source",
          d,
          "table",
          Map.of(
            "headers",
            fields,
            "rows",
            rows
              .stream()
              .map(r ->
                fields
                  .stream()
                  .map(f -> r.getOrDefault(f, ""))
                  .toList()
              )
              .toList()
          )
        );
        try {
          require(
            json.writeValueAsBytes(payload).length <= 2800000,
            413,
            "数据超过任务保存上限，请缩小数据范围"
          );
        } catch (java.io.IOException ex) {
          throw fail(502, "表格格式异常");
        }
        return payload;
      }
      require(visited.size() < total, 422, "平台行数不匹配");
    }
    throw fail(422, "数据分页未完整返回");
  }

  private void blocks(JsonNode nodes, String group, Map<String, String> out) {
    if (nodes.isMissingNode() || nodes.isNull()) return;
    require(nodes.isArray(), 422, "实验分组格式异常");
    int index = 0;
    Set<String> keys = new HashSet<>();
    for (var node : nodes) {
      String key = node.path("id").asText("").trim();
      if (key.isEmpty()) key = "#" + index;
      require(keys.add(key), 422, "同一记录的实验分组标识重复");
      flatten(node.path("blocks"), group + " [" + key + "] / ", out, 0);
      index++;
    }
  }

  private void flatten(
    JsonNode node,
    String prefix,
    Map<String, String> out,
    int depth
  ) {
    require(depth <= 6 && node.isObject(), 422, "该模板的嵌套结构暂不支持");
    node.fields().forEachRemaining(entry -> {
      if (
        Set.of(
          "采集人员",
          "采集单位",
          "采集日期",
          "联系方式",
          "邮箱",
          "电话"
        ).contains(entry.getKey().trim()) ||
        entry.getKey().startsWith("_") ||
        entry.getKey().equals("@type")
      ) return;
      String name = prefix + entry.getKey().trim();
      var value = entry.getValue();
      if (value.isObject()) flatten(value, name + " / ", out, depth + 1);
      else {
        if (value.isArray() && value.isEmpty()) return;
        String cell = value.asText("").trim();
        require(
          !value.isArray() &&
            !name.isBlank() &&
            name.length() <= 80 &&
            cell.length() <= 2000 &&
            out.putIfAbsent(name, cell) == null,
          422,
          "存在多值、重名或超长字段，请整理为表格后再导入"
        );
      }
    });
  }
}

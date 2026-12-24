package cn.materials.portal;

import static cn.materials.portal.Store.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

// Sparse rows preserve sample boundaries until the user selects an interpretation.
final class DatasetPreview {

  private final List<Map<Integer, Object>> rows = new ArrayList<>();
  private final Map<List<String>, Integer> paths = new LinkedHashMap<>();
  private final Map<String, Integer> skipped = new LinkedHashMap<>();
  private Map<Integer, Object> row;
  private int units;
  private final List<String> examples = new ArrayList<>();

  private void note(String reason, List<String> path) {
    skip(reason);
    if (examples.size() < 12) {
      var name = String.join(" / ", path);
      examples.add(
        "第 " +
          rows.size() +
          " 行 · " +
          (name.length() > 160 ? name.substring(0, 160) + "…" : name) +
          " · " +
          reason
      );
    }
  }

  private static final Set<String> PRIVATE = Set.of(
    "采集人员",
    "采集单位",
    "采集日期",
    "联系方式",
    "邮箱",
    "电话"
  );

  void add(JsonNode content) {
    row = new LinkedHashMap<>();
    rows.add(row);
    if (content.path("object").has("blocks")) {
      walk(content.path("object").path("blocks"), List.of("材料"), -1, 0);
      groups(content.path("operations"), "操作");
      groups(content.path("results"), "结果");
    } else walk(content, List.of(), -1, 0);
    if (row.isEmpty()) skip("无有效字段的记录（保留空行）");
  }

  private void groups(JsonNode nodes, String kind) {
    if (nodes.isMissingNode() || nodes.isNull()) return;
    if (!nodes.isArray()) {
      skip(kind + "分组格式异常");
      return;
    }
    Map<String, Integer> occurrences = new HashMap<>();
    int index = 0;
    for (var group : nodes) {
      String id = group.path("id").asText("").trim();
      if (id.isEmpty()) id = "#" + index;
      index++;
      int n = occurrences.merge(id, 1, Integer::sum);
      if (n > 1) skip("重复分组（已按顺序区分）");
      walk(
        group.path("blocks"),
        List.of(kind + " [" + id + "]" + (n == 1 ? "" : " #" + n)),
        -1,
        0
      );
    }
  }

  private void skip(String reason) {
    skipped.merge(reason, 1, Integer::sum);
  }

  private void reserve(int n) {
    units += n;
    require(units <= 12_000_000, 413, "预览数据过大，请缩小数据范围");
  }

  @SuppressWarnings("unchecked")
  private void walk(JsonNode node, List<String> path, int index, int width) {
    if (node.isNull() || node.isMissingNode()) return;
    if (path.size() > 12) {
      note("嵌套超过 12 层", path);
      return;
    }
    if (node.isObject()) {
      node.fields().forEachRemaining(e -> {
        String key = e.getKey().trim();
        if (
          PRIVATE.contains(key) || key.startsWith("_") || key.equals("@type")
        ) return;
        if (key.isEmpty()) {
          skip("空字段名");
          return;
        }
        var next = new ArrayList<>(path);
        next.add(e.getKey());
        walk(e.getValue(), next, index, width);
      });
      return;
    }
    if (node.isArray()) {
      if (index >= 0 || node.size() > 5000) {
        note("多维数组或超过 5000 项的序列", path);
        return;
      }
      for (int i = 0; i < node.size(); i++) walk(
        node.get(i),
        path,
        i,
        node.size()
      );
      return;
    }
    if (path.isEmpty()) {
      skip("无字段名");
      return;
    }
    String value = node.asText("").trim();
    if (value.isEmpty()) return;
    if (value.length() > 2000) {
      note("超过 2000 字符的值（按缺失处理）", path);
      return;
    }
    int key = paths.computeIfAbsent(path, p -> {
      require(paths.size() < 1000, 413, "预览超过 1000 个字段，请缩小模板范围");
      int size = String.join(" / ", p).length();
      require(size <= 4096, 413, "原始字段路径超过 4096 字符，请缩短字段名");
      reserve(size);
      return paths.size();
    });
    reserve(12 + value.length());
    if (index < 0) row.put(key, value);
    else {
      List<String> cells = (List<String>) row.computeIfAbsent(key, k -> {
        reserve(4 * width);
        return new ArrayList<>(Collections.nCopies(width, ""));
      });
      cells.set(index, value);
    }
  }

  Map<String, Object> finish(Object source) {
    require(
      !paths.isEmpty(),
      422,
      "没有可预览的非空字段，请检查字段结构或文本长度"
    );
    return Map.of(
      "source",
      source,
      "paths",
      paths.keySet(),
      "rows",
      rows,
      "skipped",
      skipped,
      "examples",
      examples
    );
  }
}

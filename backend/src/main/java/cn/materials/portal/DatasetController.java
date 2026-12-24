package cn.materials.portal;

import static cn.materials.portal.Store.*;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
class DatasetController {

  private final DatasetService datasets;
  private final Auth auth;

  private final PlatformSessions platform;

  DatasetController(
    DatasetService datasets,
    Auth auth,
    PlatformSessions platform
  ) {
    this.platform = platform;
    this.datasets = datasets;
    this.auth = auth;
  }

  @GetMapping("/api/public/resources/datasets")
  Object list(@RequestParam(defaultValue = "") String directory) {
    return datasets.list(directory);
  }

  @GetMapping("/api/public/resources/datasets/{id}")
  Object detail(@PathVariable String id) {
    return datasets.detail(id);
  }

  private String session(HttpServletRequest request, String action, int max) {
    var user = auth.requireUser(request);
    if (max > 0) auth.rate(
      "dataset-" + action + ":" + str(user, "user_id"),
      max
    );
    return str(user, "token_hash");
  }

  @GetMapping("/api/account/learning/platform")
  Object status(HttpServletRequest request) {
    return platform.status(session(request, "", 0));
  }

  @PostMapping("/api/account/learning/platform/captcha")
  Object captcha(HttpServletRequest request) {
    return platform.captcha(session(request, "captcha", 30));
  }

  @PostMapping("/api/account/learning/platform/connect")
  Object connect(
    HttpServletRequest request,
    @RequestBody java.util.Map<String, String> form
  ) {
    return platform.login(session(request, "connect", 8), form);
  }

  @PostMapping("/api/account/learning/platform/disconnect")
  Object disconnect(HttpServletRequest request) {
    var sid = session(request, "", 0);
    platform.disconnect(sid);
    return platform.status(sid);
  }

  @PostMapping("/api/account/learning/platform/datasets/{id}")
  Object personal(
    @PathVariable String id,
    HttpServletRequest request,
    @RequestParam(defaultValue = "false") boolean preview
  ) {
    return platform.load(session(request, "read", 10), id, preview);
  }

  @PostMapping("/api/account/learning/datasets/{id}")
  Object importTable(
    @PathVariable String id,
    HttpServletRequest request,
    @RequestParam(defaultValue = "false") boolean preview
  ) {
    auth.rate(
      "learning-dataset:" + str(auth.requireUser(request), "user_id"),
      10
    );
    return datasets.table(id, null, preview);
  }
}

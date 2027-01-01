package com.rong.picturewall.web;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class AdminWebServer {
  private static final int MAX_BODY = 65536;
  private static final int PORT_FALLBACK_ATTEMPTS = 10;
  private final String host;
  private final int requestedPort;
  private volatile byte[] token;
  private final String version;
  private final AdminPanelSource source;
  private final Logger logger;
  private volatile int actualPort;
  private volatile HttpServer server;
  private volatile ExecutorService executor;

  public AdminWebServer(String host, int port, String token, String version, AdminPanelSource source, Logger logger) {
    this.host = host == null || host.isBlank() ? "0.0.0.0" : host.trim();
    this.requestedPort = port;
    this.actualPort = port;
    this.token = token == null ? new byte[0] : token.getBytes(StandardCharsets.UTF_8);
    this.version = version == null ? "" : version;
    this.source = source;
    this.logger = logger;
  }

  public String displayHost() {
    return "0.0.0.0".equals(this.host) ? "127.0.0.1" : this.host;
  }

  public int port() {
    return this.actualPort;
  }

  public void updateToken(String newToken) {
    this.token = newToken == null ? new byte[0] : newToken.getBytes(StandardCharsets.UTF_8);
  }

  public synchronized boolean start() {
    if (this.server != null) {
      return true;
    }
    HttpServer created = null;
    int boundPort = -1;
    IOException lastFailure = null;
    int maxPort = Math.min(65535, this.requestedPort + PORT_FALLBACK_ATTEMPTS);
    for (int candidatePort = this.requestedPort; candidatePort <= maxPort; candidatePort++) {
      try {
        created = HttpServer.create(new InetSocketAddress(this.host, candidatePort), 0);
        boundPort = candidatePort;
        break;
      } catch (IOException | RuntimeException exception) {
        lastFailure = exception instanceof IOException io ? io : new IOException(exception);
      }
    }
    if (created == null) {
      this.logger.log(
          Level.WARNING,
          "Could not start Picture Wall admin panel on " + this.host + ":" + this.requestedPort
              + " (ports " + this.requestedPort + "-" + maxPort + " unavailable)",
          lastFailure
      );
      this.actualPort = this.requestedPort;
      return false;
    }
    try {
      AtomicInteger counter = new AtomicInteger();
      ExecutorService pool = Executors.newFixedThreadPool(4, runnable -> {
        Thread thread = new Thread(runnable, "picturewall-web-" + counter.incrementAndGet());
        thread.setDaemon(true);
        return thread;
      });
      created.setExecutor(pool);
      created.createContext("/", new Router());
      created.start();
      this.server = created;
      this.executor = pool;
      this.actualPort = boundPort;
      if (boundPort != this.requestedPort) {
        this.logger.warning("Picture Wall admin panel port " + this.requestedPort + " is in use; using " + boundPort + " instead");
      }
      this.logger.info("Picture Wall admin panel listening on http://" + this.displayHost() + ":" + this.actualPort);
      return true;
    } catch (RuntimeException exception) {
      created.stop(0);
      this.logger.log(Level.WARNING, "Could not start Picture Wall admin panel on " + this.host + ":" + boundPort, exception);
      this.server = null;
      this.executor = null;
      this.actualPort = this.requestedPort;
      return false;
    }
  }

  public synchronized void stop() {
    HttpServer current = this.server;
    this.server = null;
    if (current != null) {
      current.stop(0);
    }
    ExecutorService pool = this.executor;
    this.executor = null;
    if (pool != null) {
      pool.shutdownNow();
    }
    this.actualPort = this.requestedPort;
  }

  private boolean authorized(HttpExchange exchange) {
    if (this.token.length == 0) {
      return false;
    }
    Headers headers = exchange.getRequestHeaders();
    String header = headers.getFirst("Authorization");
    if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
      if (this.matches(header.substring(7).trim())) {
        return true;
      }
    }
    String direct = headers.getFirst("X-Admin-Token");
    if (direct != null && this.matches(direct.trim())) {
      return true;
    }
    String query = exchange.getRequestURI().getRawQuery();
    if (query != null) {
      for (String pair : query.split("&")) {
        int index = pair.indexOf('=');
        if (index <= 0) {
          continue;
        }
        String key = decode(pair.substring(0, index));
        if ("token".equals(key) && this.matches(decode(pair.substring(index + 1)))) {
          return true;
        }
      }
    }
    return false;
  }

  private boolean matches(String candidate) {
    if (candidate == null || candidate.isEmpty()) {
      return false;
    }
    return MessageDigest.isEqual(this.token, candidate.getBytes(StandardCharsets.UTF_8));
  }

  private static boolean parseEnabled(String value) {
    String normalized = value == null ? "" : value.trim().toLowerCase();
    return switch (normalized) {
      case "true", "1", "on", "yes" -> true;
      case "false", "0", "off", "no" -> false;
      default -> throw new IllegalArgumentException("参数 enabled 必须是 true 或 false");
    };
  }

  private static String decode(String value) {
    try {
      return URLDecoder.decode(value, StandardCharsets.UTF_8);
    } catch (IllegalArgumentException exception) {
      return value;
    }
  }

  private final class Router implements HttpHandler {
    @Override
    public void handle(HttpExchange exchange) throws IOException {
      String method = exchange.getRequestMethod() == null ? "GET" : exchange.getRequestMethod().toUpperCase();
      try {
        String path = exchange.getRequestURI().getPath();
        if (path == null || path.isEmpty()) {
          path = "/";
        }
        if (path.startsWith("/api/")) {
          handleApi(exchange, method, path);
        } else {
          handleStatic(exchange, method, path);
        }
      } catch (Exception exception) {
        AdminWebServer.this.logger.log(Level.WARNING, "Admin panel request failed: " + exchange.getRequestURI(), exception);
        try {
          sendJson(exchange, 500, "{\"ok\":false,\"error\":\"internal_server_error\",\"message\":\"服务器内部错误\"}");
        } catch (IOException ignored) {
        }
      } finally {
        exchange.close();
      }
    }
  }

  private void handleApi(HttpExchange exchange, String method, String path) throws IOException {
    if ("/api/health".equals(path)) {
      if (!"GET".equals(method) && !"HEAD".equals(method)) {
        sendJson(exchange, 405, messageJson(false, "只支持 GET 请求"));
        return;
      }
      sendJson(exchange, 200, "{\"ok\":true,\"app\":\"PictureWall\",\"version\":" + quote(this.version) + "}");
      return;
    }
    if ("/api/bridge".equals(path)) {
      if (!"GET".equals(method) && !"HEAD".equals(method)) {
        sendJson(exchange, 405, messageJson(false, "只支持 GET 请求"));
        return;
      }
      InetAddress remote = exchange.getRemoteAddress() == null ? null : exchange.getRemoteAddress().getAddress();
      if (remote == null || !remote.isLoopbackAddress()) {
        sendJson(exchange, 403, messageJson(false, "桥接信息仅允许本机访问"));
        return;
      }
      String info = AdminDiscovery.currentJson();
      if (info == null) {
        sendJson(exchange, 404, "{\"ok\":false,\"error\":\"not_singleplayer\",\"message\":\"当前没有运行中的单机世界桥接信息\"}");
        return;
      }
      sendJson(exchange, 200, info);
      return;
    }
    if (!this.authorized(exchange)) {
      sendJson(exchange, 401, "{\"ok\":false,\"error\":\"unauthorized\",\"message\":\"访问令牌无效或未提供\"}");
      return;
    }
    if ("/api/state".equals(path)) {
      if (!"GET".equals(method)) {
        sendJson(exchange, 405, messageJson(false, "只支持 GET 请求"));
        return;
      }
      AdminSnapshot snapshot = this.source.snapshot();
      sendJson(exchange, 200, stateJson(snapshot));
      return;
    }
    if ("/api/config".equals(path)) {
      if (!"GET".equals(method)) {
        sendJson(exchange, 405, messageJson(false, "只支持 GET 请求"));
        return;
      }
      AdminSnapshot snapshot = this.source.snapshot();
      if (snapshot.config == null) {
        sendJson(exchange, 404, messageJson(false, "当前平台不支持在线读取配置"));
        return;
      }
      sendJson(exchange, 200, "{\"ok\":true,\"config\":" + configJson(snapshot.config) + "}");
      return;
    }
    if ("/api/config/update".equals(path)) {
      if (!"POST".equals(method)) {
        sendJson(exchange, 405, messageJson(false, "只支持 POST 请求"));
        return;
      }
      try {
        Map<String, String> params = readForm(exchange);
        boolean enabled = parseEnabled(value(params, "enabled"));
        String host = value(params, "host").trim();
        int port = intValue(params, "port", 0);
        String token = value(params, "token").trim();
        String validation = AdminConfig.validateUpdate(host, port, token);
        if (validation != null) {
          sendJson(exchange, 400, messageJson(false, validation));
          return;
        }
        AdminPanelSource.Result result = this.source.updateConfig(enabled, host, port, token);
        sendJson(exchange, result.ok ? 200 : 400, messageJson(result.ok, result.message));
      } catch (IllegalArgumentException exception) {
        sendJson(exchange, 400, messageJson(false, exception.getMessage()));
      }
      return;
    }
    if ("/api/terrain".equals(path)) {
      if (!"GET".equals(method) && !"HEAD".equals(method)) {
        sendJson(exchange, 405, messageJson(false, "只支持 GET 请求"));
        return;
      }
      Map<String, String> params = readQuery(exchange);
      String world = value(params, "world").trim();
      if (world.isEmpty()) {
        sendJson(exchange, 400, messageJson(false, "缺少 world 参数"));
        return;
      }
      int x0 = intValue(params, "x0", 0);
      int z0 = intValue(params, "z0", 0);
      int x1 = intValue(params, "x1", 0);
      int z1 = intValue(params, "z1", 0);
      if (x1 < x0 || z1 < z0) {
        sendJson(exchange, 400, messageJson(false, "采样范围无效"));
        return;
      }
      long spanX = (long) x1 - x0 + 1L;
      long spanZ = (long) z1 - z0 + 1L;
      if (spanX > AdminTerrain.MAX_SPAN || spanZ > AdminTerrain.MAX_SPAN) {
        sendJson(exchange, 400, messageJson(false, "采样范围过大，最大支持 " + AdminTerrain.MAX_SPAN + " 格"));
        return;
      }
      int resolution = AdminTerrain.clampResolution(intValue(params, "res", AdminTerrain.DEFAULT_RESOLUTION));
      int step = AdminTerrain.clampStep(intValue(params, "step", 0));
      AdminTerrain terrain;
      try {
        terrain = this.source.terrain(world, x0, z0, x1, z1, resolution, step);
      } catch (IllegalArgumentException | IllegalStateException exception) {
        String message = exception.getMessage() == null ? "地形采样失败" : exception.getMessage();
        sendJson(exchange, 400, messageJson(false, message));
        return;
      }
      if (terrain == null) {
        sendJson(exchange, 404, messageJson(false, "当前平台不支持地形渲染"));
        return;
      }
      sendJson(exchange, 200, terrain.toJson());
      return;
    }
    if ("/api/display/update".equals(path)) {
      if (!"POST".equals(method)) {
        sendJson(exchange, 405, messageJson(false, "只支持 POST 请求"));
        return;
      }
      try {
        Map<String, String> params = readForm(exchange);
        String id = value(params, "id").trim();
        if (id.isEmpty()) {
          throw new IllegalArgumentException("缺少画框 ID");
        }
        String source = value(params, "source").trim();
        int left = intValue(params, "left", 0);
        int top = intValue(params, "top", 0);
        int right = intValue(params, "right", 0);
        int bottom = intValue(params, "bottom", 0);
        AdminPanelSource.Result result = this.source.updateDisplay(id, source, left, top, right, bottom);
        sendJson(exchange, 200, messageJson(result.ok, result.message));
      } catch (IllegalArgumentException exception) {
        sendJson(exchange, 400, messageJson(false, exception.getMessage()));
      }
      return;
    }
    if ("/api/display/remove".equals(path)) {
      if (!"POST".equals(method)) {
        sendJson(exchange, 405, messageJson(false, "只支持 POST 请求"));
        return;
      }
      try {
        Map<String, String> params = readForm(exchange);
        String id = value(params, "id").trim();
        if (id.isEmpty()) {
          throw new IllegalArgumentException("缺少画框 ID");
        }
        AdminPanelSource.Result result = this.source.removeDisplay(id);
        sendJson(exchange, 200, messageJson(result.ok, result.message));
      } catch (IllegalArgumentException exception) {
        sendJson(exchange, 400, messageJson(false, exception.getMessage()));
      }
      return;
    }
    if ("/api/reload".equals(path)) {
      if (!"POST".equals(method)) {
        sendJson(exchange, 405, messageJson(false, "只支持 POST 请求"));
        return;
      }
      AdminPanelSource.Result result = this.source.reload();
      sendJson(exchange, 200, messageJson(result.ok, result.message));
      return;
    }
    sendJson(exchange, 404, messageJson(false, "接口不存在"));
  }

  private static Map<String, String> readForm(HttpExchange exchange) throws IOException {
    byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY + 1);
    if (body.length > MAX_BODY) {
      throw new IllegalArgumentException("请求内容过大");
    }
    return parsePairs(new String(body, StandardCharsets.UTF_8));
  }

  private static Map<String, String> readQuery(HttpExchange exchange) {
    String query = exchange.getRequestURI().getRawQuery();
    if (query == null || query.isEmpty()) {
      return new HashMap<>();
    }
    return parsePairs(query);
  }

  private static Map<String, String> parsePairs(String text) {
    Map<String, String> params = new HashMap<>();
    for (String pair : text.split("&")) {
      if (pair.isEmpty()) {
        continue;
      }
      int index = pair.indexOf('=');
      String key = index >= 0 ? pair.substring(0, index) : pair;
      String value = index >= 0 ? pair.substring(index + 1) : "";
      params.put(decode(key), decode(value));
    }
    return params;
  }

  private static String value(Map<String, String> params, String key) {
    String value = params.get(key);
    return value == null ? "" : value;
  }

  private static int intValue(Map<String, String> params, String key, int fallback) {
    String value = params.get(key);
    if (value == null || value.isBlank()) {
      return fallback;
    }
    try {
      return Integer.parseInt(value.trim());
    } catch (NumberFormatException exception) {
      throw new IllegalArgumentException("参数 " + key + " 必须是整数");
    }
  }

  private void handleStatic(HttpExchange exchange, String method, String path) throws IOException {
    if (!"GET".equals(method) && !"HEAD".equals(method)) {
      sendJson(exchange, 405, messageJson(false, "只支持 GET 请求"));
      return;
    }
    String name;
    if ("/".equals(path) || "/index.html".equals(path)) {
      name = "index.html";
    } else {
      name = path.substring(1);
      if (name.isEmpty() || name.contains("/") || name.contains("\\") || name.contains("..") || !name.matches("[A-Za-z0-9._-]+")) {
        sendText(exchange, 404, "Not found");
        return;
      }
    }
    byte[] data = readResource("/picturewall-admin/" + name);
    if (data == null) {
      sendText(exchange, 404, "Not found");
      return;
    }
    Headers headers = exchange.getResponseHeaders();
    headers.set("Content-Type", contentType(name));
    headers.set("Cache-Control", "index.html".equals(name) ? "no-store" : "no-cache");
    headers.set("X-Content-Type-Options", "nosniff");
    headers.set("X-Frame-Options", "DENY");
    headers.set("Referrer-Policy", "no-referrer");
    if ("HEAD".equals(method)) {
      exchange.sendResponseHeaders(200, -1);
      return;
    }
    exchange.sendResponseHeaders(200, data.length);
    try (OutputStream output = exchange.getResponseBody()) {
      output.write(data);
    }
  }

  private static byte[] readResource(String path) {
    try (InputStream input = AdminWebServer.class.getResourceAsStream(path)) {
      if (input == null) {
        return null;
      }
      return input.readAllBytes();
    } catch (IOException exception) {
      return null;
    }
  }

  private static String contentType(String name) {
    String lower = name.toLowerCase();
    if (lower.endsWith(".html")) {
      return "text/html; charset=utf-8";
    }
    if (lower.endsWith(".css")) {
      return "text/css; charset=utf-8";
    }
    if (lower.endsWith(".js")) {
      return "text/javascript; charset=utf-8";
    }
    if (lower.endsWith(".svg")) {
      return "image/svg+xml";
    }
    if (lower.endsWith(".png")) {
      return "image/png";
    }
    if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
      return "image/jpeg";
    }
    if (lower.endsWith(".ico")) {
      return "image/x-icon";
    }
    return "application/octet-stream";
  }

  private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
    byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
    Headers headers = exchange.getResponseHeaders();
    headers.set("Content-Type", "application/json; charset=utf-8");
    headers.set("Cache-Control", "no-store");
    headers.set("X-Content-Type-Options", "nosniff");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream output = exchange.getResponseBody()) {
      output.write(bytes);
    }
  }

  private static void sendText(HttpExchange exchange, int status, String text) throws IOException {
    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    Headers headers = exchange.getResponseHeaders();
    headers.set("Content-Type", "text/plain; charset=utf-8");
    headers.set("X-Content-Type-Options", "nosniff");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream output = exchange.getResponseBody()) {
      output.write(bytes);
    }
  }

  private static String messageJson(boolean ok, String message) {
    return "{\"ok\":" + ok + ",\"message\":" + quote(message) + "}";
  }

  private static String stateJson(AdminSnapshot snapshot) {
    StringBuilder builder = new StringBuilder(4096);
    builder.append("{\"ok\":true,\"server\":{");
    builder.append("\"name\":").append(quote(snapshot.serverName)).append(',');
    builder.append("\"platform\":").append(quote(snapshot.platform)).append(',');
    builder.append("\"version\":").append(quote(snapshot.version)).append(',');
    builder.append("\"minecraftVersion\":").append(quote(snapshot.minecraftVersion)).append(',');
    builder.append("\"configPath\":").append(quote(snapshot.configPath)).append(',');
    builder.append("\"onlinePlayers\":").append(snapshot.onlinePlayers).append(',');
    builder.append("\"maxPlayers\":").append(snapshot.maxPlayers).append(',');
    builder.append("\"frameCount\":").append(snapshot.frameCount).append(',');
    builder.append("\"linkedGroups\":").append(snapshot.linkedGroups).append(',');
    builder.append("\"uptimeSeconds\":").append(snapshot.uptimeSeconds).append(',');
    builder.append("\"canRemoveDisplays\":").append(snapshot.canRemoveDisplays).append(',');
    builder.append("\"players\":[");
    List<String> players = snapshot.players;
    for (int index = 0; index < players.size(); index++) {
      if (index > 0) {
        builder.append(',');
      }
      builder.append(quote(players.get(index)));
    }
    builder.append("]},");
    builder.append("\"addresses\":[");
    List<String> addresses = AdminNetwork.localAddresses();
    for (int index = 0; index < addresses.size(); index++) {
      if (index > 0) {
        builder.append(',');
      }
      builder.append(quote(addresses.get(index)));
    }
    builder.append("],");
    builder.append("\"panel\":{\"host\":").append(quote(snapshot.panelHost)).append(",\"port\":").append(snapshot.panelPort).append("},");
    builder.append("\"config\":").append(configJson(snapshot.config)).append(',');
    builder.append("\"displays\":[");
    List<AdminDisplay> displays = snapshot.displays;
    for (int index = 0; index < displays.size(); index++) {
      if (index > 0) {
        builder.append(',');
      }
      AdminDisplay display = displays.get(index);
      builder.append('{');
      builder.append("\"id\":").append(quote(display.id)).append(',');
      builder.append("\"kind\":").append(quote(display.kind)).append(',');
      builder.append("\"world\":").append(quote(display.world)).append(',');
      builder.append("\"x\":").append(display.x).append(',');
      builder.append("\"y\":").append(display.y).append(',');
      builder.append("\"z\":").append(display.z).append(',');
      builder.append("\"source\":").append(quote(display.source)).append(',');
      builder.append("\"crop\":[").append(display.cropLeft).append(',').append(display.cropTop).append(',')
          .append(display.cropRight).append(',').append(display.cropBottom).append("],");
      builder.append("\"columns\":").append(display.columns).append(',');
      builder.append("\"rows\":").append(display.rows).append(',');
      builder.append("\"frameCount\":").append(display.frameCount).append(',');
      builder.append("\"group\":").append(quote(display.group)).append(',');
      builder.append("\"facing\":").append(quote(display.facing)).append(',');
      builder.append("\"cells\":").append(quote(display.cells)).append(',');
      builder.append("\"hasImage\":").append(display.hasImage());
      builder.append('}');
    }
    builder.append("]}");
    return builder.toString();
  }

  private static String configJson(AdminConfigView config) {
    if (config == null) {
      return "null";
    }
    return "{\"enabled\":" + config.enabled
        + ",\"host\":" + quote(config.host)
        + ",\"port\":" + config.port
        + ",\"token\":" + quote(config.token)
        + ",\"configPath\":" + quote(config.configPath)
        + ",\"liveUpdate\":true}";
  }

  static String quote(String value) {
    if (value == null) {
      return "\"\"";
    }
    StringBuilder builder = new StringBuilder(value.length() + 8);
    builder.append('"');
    for (int index = 0; index < value.length(); index++) {
      char character = value.charAt(index);
      switch (character) {
        case '"' -> builder.append("\\\"");
        case '\\' -> builder.append("\\\\");
        case '\b' -> builder.append("\\b");
        case '\f' -> builder.append("\\f");
        case '\n' -> builder.append("\\n");
        case '\r' -> builder.append("\\r");
        case '\t' -> builder.append("\\t");
        default -> {
          if (character < 0x20) {
            builder.append(String.format("\\u%04x", (int) character));
          } else {
            builder.append(character);
          }
        }
      }
    }
    builder.append('"');
    return builder.toString();
  }
}

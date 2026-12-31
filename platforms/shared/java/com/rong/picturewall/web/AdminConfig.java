package com.rong.picturewall.web;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.Properties;
import java.util.logging.Logger;

public final class AdminConfig {
  public static final int DEFAULT_PORT = 8765;

  public boolean enabled = true;
  public String host = "0.0.0.0";
  public int port = DEFAULT_PORT;
  public String token = "";
  public String filePath = "";

  private AdminConfig() {
  }

  public static AdminConfig load(Path file, Logger logger) {
    AdminConfig config = new AdminConfig();
    config.filePath = file.toAbsolutePath().normalize().toString();
    Properties properties = new Properties();
    boolean changed = !Files.isRegularFile(file);

    if (Files.isRegularFile(file)) {
      try (InputStream input = Files.newInputStream(file)) {
        properties.load(input);
      } catch (IOException exception) {
        logger.warning("Could not read " + file + ": " + exception.getMessage());
      }
    }

    config.enabled = Boolean.parseBoolean(properties.getProperty("enabled", "true").trim());
    String configuredHost = properties.getProperty("host", "0.0.0.0").trim();
    config.host = configuredHost.isEmpty() ? "0.0.0.0" : configuredHost;

    int configuredPort = DEFAULT_PORT;
    try {
      configuredPort = Integer.parseInt(properties.getProperty("port", String.valueOf(DEFAULT_PORT)).trim());
    } catch (NumberFormatException ignored) {
      changed = true;
    }
    if (configuredPort < 1 || configuredPort > 65535) {
      configuredPort = DEFAULT_PORT;
      changed = true;
    }
    config.port = configuredPort;

    config.token = properties.getProperty("token", "").trim();
    if (config.token.isEmpty()) {
      config.token = randomToken();
      changed = true;
    }

    if (changed) {
      config.save(file, logger);
    }
    return config;
  }

  public static String validateUpdate(String host, int port, String token) {
    String normalizedHost = host == null ? "" : host.trim();
    if (normalizedHost.isEmpty()) {
      return "监听地址不能为空";
    }
    if (normalizedHost.length() > 255 || normalizedHost.chars().anyMatch(character ->
        Character.isWhitespace(character) || character < 0x20 || character == 0x7f
            || character == '/' || character == '\\')) {
      return "监听地址格式无效";
    }
    if (port < 1 || port > 65535) {
      return "端口必须是 1 到 65535 之间的整数";
    }
    String normalizedToken = token == null ? "" : token.trim();
    if (normalizedToken.isEmpty()) {
      return "访问令牌不能为空";
    }
    if (normalizedToken.length() < 6 || normalizedToken.length() > 128) {
      return "访问令牌长度需为 6-128 个字符";
    }
    if (normalizedToken.chars().anyMatch(character ->
        Character.isWhitespace(character) || character < 0x20 || character == 0x7f)) {
      return "访问令牌不能包含空白或控制字符";
    }
    try {
      InetSocketAddress probeAddress = new InetSocketAddress(normalizedHost, 0);
      if (probeAddress.isUnresolved()) {
        return "无法解析监听地址：" + normalizedHost;
      }
      HttpServer probe = HttpServer.create(probeAddress, 0);
      probe.stop(0);
    } catch (IOException | RuntimeException exception) {
      return "监听地址不可用：" + normalizedHost;
    }
    return null;
  }

  public static String randomToken() {
    byte[] bytes = new byte[18];
    new SecureRandom().nextBytes(bytes);
    StringBuilder builder = new StringBuilder(bytes.length * 2);
    for (byte value : bytes) {
      builder.append(Character.forDigit((value >> 4) & 0xF, 16));
      builder.append(Character.forDigit(value & 0xF, 16));
    }
    return builder.toString();
  }

  public boolean save(Logger logger) {
    if (this.filePath == null || this.filePath.isBlank()) {
      return false;
    }
    return this.save(Path.of(this.filePath), logger);
  }

  public boolean save(Path file, Logger logger) {
    Properties properties = new Properties();
    properties.setProperty("enabled", Boolean.toString(this.enabled));
    properties.setProperty("host", this.host);
    properties.setProperty("port", Integer.toString(this.port));
    properties.setProperty("token", this.token);
    try {
      Path absolute = file.toAbsolutePath().normalize();
      Path parent = absolute.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      Path temporary = absolute.resolveSibling(absolute.getFileName() + ".tmp");
      try (OutputStream output = Files.newOutputStream(temporary)) {
        properties.store(output, "Picture Wall server admin panel. Changes can be applied from the admin panel or desktop client.");
      }
      try {
        Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (IOException atomicFailure) {
        Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING);
      }
      return true;
    } catch (IOException exception) {
      logger.warning("Could not save " + file + ": " + exception.getMessage());
      return false;
    }
  }
}

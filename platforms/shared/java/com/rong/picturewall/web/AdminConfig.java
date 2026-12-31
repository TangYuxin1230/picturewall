package com.rong.picturewall.web;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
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

  public void save(Path file, Logger logger) {
    Properties properties = new Properties();
    properties.setProperty("enabled", Boolean.toString(this.enabled));
    properties.setProperty("host", this.host);
    properties.setProperty("port", Integer.toString(this.port));
    properties.setProperty("token", this.token);
    try {
      Path parent = file.toAbsolutePath().getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      try (OutputStream output = Files.newOutputStream(file)) {
        properties.store(output, "Picture Wall server admin panel. Change port/host/token here and restart the server.");
      }
    } catch (IOException exception) {
      logger.warning("Could not save " + file + ": " + exception.getMessage());
    }
  }
}

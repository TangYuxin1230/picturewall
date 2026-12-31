package com.rong.picturewall.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Publishes a small discovery file for the Picture Wall desktop client when a
 * singleplayer world is running. The file lives in the per-user application
 * data directory and is removed when the world closes.
 */
public final class AdminDiscovery {
  private static final String APP = "PictureWall";
  private static final String FOLDER = "PictureWall";
  private static final String FILE = "bridge.json";
  private static volatile String currentJson;

  private AdminDiscovery() {
  }

  /**
   * In-memory copy of the current singleplayer bridge info, served only to
   * loopback requests on the local admin panel so the desktop client can
   * auto-connect by port even without reading the bridge file.
   */
  public static String currentJson() {
    return currentJson;
  }

  public static Path bridgeFile() {
    String os = System.getProperty("os.name", "").toLowerCase();
    if (os.contains("win")) {
      String appData = System.getenv("APPDATA");
      Path base = appData != null && !appData.isBlank()
          ? Path.of(appData)
          : Path.of(System.getProperty("user.home", "."), "AppData", "Roaming");
      return base.resolve(FOLDER).resolve(FILE);
    }
    if (os.contains("mac")) {
      return Path.of(System.getProperty("user.home", "."), "Library", "Application Support", FOLDER, FILE);
    }
    String xdg = System.getenv("XDG_CONFIG_HOME");
    Path base = xdg != null && !xdg.isBlank()
        ? Path.of(xdg)
        : Path.of(System.getProperty("user.home", "."), ".config");
    return base.resolve("picturewall").resolve(FILE);
  }

  public static void publish(
      Logger logger,
      AdminConfig config,
      String version,
      String platform,
      String minecraftVersion,
      String worldName,
      String host,
      int port,
      String token,
      Path gameDir,
      String configPath
  ) {
    Path normalizedGameDir = gameDir == null ? Path.of(".") : gameDir.toAbsolutePath().normalize();
    Path mediaDir = normalizedGameDir.resolve("config").resolve("picturewall");
    String json = "{"
        + "\"app\":\"" + APP + "\","
        + "\"version\":" + quote(version) + ","
        + "\"platform\":" + quote(platform) + ","
        + "\"minecraftVersion\":" + quote(minecraftVersion) + ","
        + "\"world\":" + quote(worldName) + ","
        + "\"host\":" + quote(host) + ","
        + "\"port\":" + port + ","
        + "\"token\":" + quote(token) + ","
        + "\"gameDir\":" + quote(normalizedGameDir.toString()) + ","
        + "\"mediaDir\":" + quote(mediaDir.toString()) + ","
        + "\"configPath\":" + quote(configPath) + ","
        + "\"singleplayer\":true,"
        + "\"pid\":" + ProcessHandle.current().pid() + ","
        + "\"updatedAt\":" + System.currentTimeMillis()
        + "}\n";
    // Keep the in-memory copy even if the bridge file cannot be written so
    // port-based local discovery continues to work.
    currentJson = json;
    try {
      Path file = bridgeFile();
      Path parent = file.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
        restrictDirectory(parent);
      }
      Path temp = file.resolveSibling(FILE + ".tmp");
      Files.writeString(temp, json, StandardCharsets.UTF_8);
      restrictFile(temp);
      try {
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (IOException atomicFailure) {
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
      }
      restrictFile(file);
    } catch (IOException | RuntimeException exception) {
      logger.warning("Could not publish Picture Wall desktop bridge file: " + exception.getMessage());
    }
  }

  public static void clear(Logger logger) {
    currentJson = null;
    try {
      Files.deleteIfExists(bridgeFile());
    } catch (IOException | RuntimeException exception) {
      logger.warning("Could not remove Picture Wall desktop bridge file: " + exception.getMessage());
    }
  }

  private static void restrictFile(Path file) {
    try {
      if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
        Files.setPosixFilePermissions(file, Set.of(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE
        ));
      }
    } catch (IOException | RuntimeException ignored) {
    }
  }

  private static void restrictDirectory(Path directory) {
    try {
      if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
        Files.setPosixFilePermissions(directory, Set.of(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE
        ));
      }
    } catch (IOException | RuntimeException ignored) {
    }
  }

  private static String quote(String value) {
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

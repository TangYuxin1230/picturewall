package com.rong.picturewall.spigot;

import com.rong.picturewall.web.AdminBeacon;
import com.rong.picturewall.web.AdminBlockColors;
import com.rong.picturewall.web.AdminConfig;
import com.rong.picturewall.web.AdminConfigView;
import com.rong.picturewall.web.AdminDisplay;
import com.rong.picturewall.web.AdminPanelSource;
import com.rong.picturewall.web.AdminSnapshot;
import com.rong.picturewall.web.AdminTerrain;
import com.rong.picturewall.web.AdminWebServer;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;

final class SpigotWebAdmin {
   private static final Logger WEB_LOG = Logger.getLogger("picturewall-web");
   private static final String VERSION = "1.8.7";
   private static final String PLATFORM = "Spigot / Paper / Leaf";
   private final PictureWallPlugin plugin;
   private volatile AdminWebServer server;

   SpigotWebAdmin(PictureWallPlugin plugin) {
      this.plugin = plugin;
   }

   boolean start() {
      AdminWebServer created = new AdminWebServer(
         this.plugin.getWebPanelHost(),
         this.plugin.getWebPanelPort(),
         this.plugin.getWebPanelToken(),
         VERSION,
         new Source(),
         WEB_LOG
      );
      if (!created.start()) {
         return false;
      }
      this.server = created;
      String worldName = "";
      try {
         if (!Bukkit.getWorlds().isEmpty()) {
            worldName = Bukkit.getWorlds().get(0).getName();
         }
      } catch (RuntimeException ignored) {
         // worlds are not available yet
      }
      String bukkitVersion = Bukkit.getBukkitVersion();
      String minecraftVersion = bukkitVersion == null ? "1.21.1" : bukkitVersion.split("-")[0];
      AdminBeacon.start(
         WEB_LOG,
         AdminBeacon.payload(VERSION, PLATFORM, minecraftVersion, worldName, created.port(), false)
      );
      return true;
   }

   void stop() {
      AdminBeacon.stop();
      if (this.server != null) {
         this.server.stop();
         this.server = null;
      }
   }

   String displayHost() {
      return this.server == null ? "127.0.0.1" : this.server.displayHost();
   }

   int port() {
      return this.server == null ? this.plugin.getWebPanelPort() : this.server.port();
   }

   private <T> T callOnMain(Callable<T> task) {
      if (Bukkit.isPrimaryThread()) {
         try {
            return task.call();
         } catch (Exception exception) {
            throw new IllegalStateException(exception.getMessage() == null ? "服务器内部错误" : exception.getMessage(), exception);
         }
      }
      Future<T> future = Bukkit.getScheduler().callSyncMethod(this.plugin, task);
      try {
         return future.get(8, TimeUnit.SECONDS);
      } catch (InterruptedException exception) {
         Thread.currentThread().interrupt();
         throw new IllegalStateException("操作被中断", exception);
      } catch (TimeoutException exception) {
         throw new IllegalStateException("服务器响应超时", exception);
      } catch (ExecutionException exception) {
         Throwable cause = exception.getCause();
         String message = cause == null || cause.getMessage() == null ? "服务器内部错误" : cause.getMessage();
         throw new IllegalStateException(message, cause);
      }
   }

   private final class Source implements AdminPanelSource {
      @Override
      public AdminSnapshot snapshot() {
         return SpigotWebAdmin.this.callOnMain(() -> {
            List<AdminDisplay> displays = new ArrayList<>();
            int frameCount = 0;
            for (PictureDisplay display : SpigotWebAdmin.this.plugin.getDisplays().values()) {
               Location origin = display.getOrigin();
               World world = origin.getWorld();
               int frames = display.getFrames().size();
               frameCount += frames;
               int columns = display.getColumns();
               int rows = display.getRows();
               int totalCells = Math.max(1, columns * rows);
               StringBuilder cells = new StringBuilder(totalCells);
               for (int index = 0; index < totalCells; index++) {
                  cells.append(index < frames ? '1' : '0');
               }
               displays.add(
                  new AdminDisplay(
                     display.getId().toString(),
                     "map",
                     world == null ? "unknown" : world.getName(),
                     origin.getBlockX(),
                     origin.getBlockY(),
                     origin.getBlockZ(),
                     display.getSource(),
                     0,
                     0,
                     0,
                     0,
                     columns,
                     rows,
                     frames,
                     "",
                     display.getFacing() == null ? "" : display.getFacing().name().toLowerCase(Locale.ROOT),
                     cells.toString()
                  )
               );
            }
            displays.sort(
               Comparator.comparing((AdminDisplay display) -> display.world)
                  .thenComparingInt(display -> display.x)
                  .thenComparingInt(display -> display.y)
                  .thenComparingInt(display -> display.z)
            );
            List<String> players = new ArrayList<>();
            for (Player player : Bukkit.getOnlinePlayers()) {
               players.add(player.getName());
            }
            long uptime = Math.max(0L, (System.currentTimeMillis() - SpigotWebAdmin.this.plugin.getStartedAt()) / 1000L);
            String bukkitVersion = Bukkit.getBukkitVersion();
            String minecraftVersion = bukkitVersion == null ? "1.21.1" : bukkitVersion.split("-")[0];
            String serverName = Bukkit.getServer() == null ? "Minecraft Server" : Bukkit.getServer().getName();
            return new AdminSnapshot(
               serverName == null || serverName.isBlank() ? "Minecraft Server" : serverName,
               PLATFORM,
               VERSION,
               minecraftVersion,
               new File(SpigotWebAdmin.this.plugin.getDataFolder(), "config.yml").getAbsolutePath(),
               SpigotWebAdmin.this.plugin.getWebPanelHost(),
               SpigotWebAdmin.this.port(),
               players.size(),
               Bukkit.getMaxPlayers(),
               frameCount,
               0,
               uptime,
               true,
               players,
               displays,
               new AdminConfigView(
                  SpigotWebAdmin.this.plugin.isWebPanelEnabled(),
                  SpigotWebAdmin.this.plugin.getWebPanelHost(),
                  SpigotWebAdmin.this.plugin.getWebPanelPort(),
                  SpigotWebAdmin.this.plugin.getWebPanelToken(),
                  new File(SpigotWebAdmin.this.plugin.getDataFolder(), "config.yml").getAbsolutePath()
               )
            );
         });
      }

      @Override
      public Result updateDisplay(String id, String source, int left, int top, int right, int bottom) {
         UUID displayId;
         try {
            displayId = UUID.fromString(id);
         } catch (IllegalArgumentException exception) {
            return Result.error("无效的画框组 ID");
         }
         PictureDisplay display = SpigotWebAdmin.this.plugin.getDisplays().get(displayId);
         if (display == null) {
            return Result.error("找不到该画框组，可能已被移除");
         }
         String trimmed = source == null ? "" : source.trim();
         if (trimmed.isEmpty()) {
            return Result.error("请填写图片网址；如需移除画框组请使用删除操作");
         }
         ImageMedia media;
         try {
            media = ImageMedia.load(
               trimmed,
               SpigotWebAdmin.this.plugin.getMaxDownloadBytes(),
               SpigotWebAdmin.this.plugin.getMaxFrames(),
               SpigotWebAdmin.this.plugin.getAllowedSchemes()
            );
         } catch (IOException | RuntimeException exception) {
            String message = exception.getMessage() == null ? "未知错误" : exception.getMessage();
            return Result.error("加载图片失败: " + message);
         }
         List<byte[][]> tiles;
         try {
            tiles = media.toTiles(display.getColumns(), display.getRows(), SpigotWebAdmin.this.plugin.getMaxTotalMaps());
         } catch (IOException | RuntimeException exception) {
            String message = exception.getMessage() == null ? "未知错误" : exception.getMessage();
            return Result.error("处理图片失败: " + message);
         }
         try {
            SpigotWebAdmin.this.callOnMain(() -> {
               display.replaceContent(trimmed, tiles);
               SpigotWebAdmin.this.plugin.saveDisplays();
               return null;
            });
         } catch (RuntimeException exception) {
            return Result.error("应用图片失败: " + exception.getMessage());
         }
         return Result.ok("画面已更新（" + display.getColumns() + "×" + display.getRows() + "）");
      }

      @Override
      public Result removeDisplay(String id) {
         UUID displayId;
         try {
            displayId = UUID.fromString(id);
         } catch (IllegalArgumentException exception) {
            return Result.error("无效的画框组 ID");
         }
         try {
            Boolean removed = SpigotWebAdmin.this.callOnMain(() -> {
               PictureDisplay display = SpigotWebAdmin.this.plugin.getDisplays().get(displayId);
               if (display == null) {
                  return Boolean.FALSE;
               }
               SpigotWebAdmin.this.plugin.removeDisplay(display, null);
               SpigotWebAdmin.this.plugin.saveDisplays();
               return Boolean.TRUE;
            });
            return Boolean.TRUE.equals(removed) ? Result.ok("已删除画框组") : Result.error("找不到该画框组，可能已被移除");
         } catch (RuntimeException exception) {
            return Result.error("删除失败: " + exception.getMessage());
         }
      }

      @Override
      public Result updateConfig(boolean enabled, String host, int port, String token) {
         String normalizedHost = host == null ? "" : host.trim();
         String normalizedToken = token == null ? "" : token.trim();
         String validation = AdminConfig.validateUpdate(normalizedHost, port, normalizedToken);
         if (validation != null) {
            return Result.error(validation);
         }
         try {
            SpigotWebAdmin.this.callOnMain(() -> {
               SpigotWebAdmin.this.plugin.updateWebPanelConfig(enabled, normalizedHost, port, normalizedToken);
               SpigotWebAdmin.this.plugin.scheduleRestartWebPanel();
               return null;
            });
         } catch (RuntimeException exception) {
            return Result.error("保存配置失败: " + exception.getMessage());
         }
         if (!enabled) {
            return Result.ok("配置已保存：管理面板已禁用，正在关闭面板；如需重新启用请修改 config.yml 后重载或重启服务器");
         }
         return Result.ok("配置已保存，管理面板正在重启并切换到 " + normalizedHost + ":" + port);
      }

      @Override
      public Result reload() {
         try {
            SpigotWebAdmin.this.callOnMain(() -> {
               SpigotWebAdmin.this.plugin.reloadSettings();
               return null;
            });
            return Result.ok("配置已重新加载；端口与令牌修改请使用 /picturewall reload 或重启服务器生效");
         } catch (RuntimeException exception) {
            return Result.error("重载失败: " + exception.getMessage());
         }
      }

      @Override
      public AdminTerrain terrain(String worldName, int minX, int minZ, int maxX, int maxZ, int resolution, int requestedStep) {
         return SpigotWebAdmin.this.callOnMain(() -> {
            World world = Bukkit.getWorld(worldName);
            if (world == null) {
               throw new IllegalArgumentException("找不到世界：" + worldName);
            }
            int spanX = Math.max(1, maxX - minX + 1);
            int spanZ = Math.max(1, maxZ - minZ + 1);
            int step = AdminTerrain.effectiveStep(spanX, spanZ, resolution, requestedStep);
            int columns = AdminTerrain.cellsFor(spanX, step);
            int rows = AdminTerrain.cellsFor(spanZ, step);
            int[] heights = new int[columns * rows];
            int[] colors = new int[columns * rows];
            String[] biomes = new String[columns * rows];
            for (int row = 0; row < rows; row++) {
               int z = AdminTerrain.sampleCenter(minZ, row, step);
               for (int column = 0; column < columns; column++) {
                  int x = AdminTerrain.sampleCenter(minX, column, step);
                  int index = row * columns + column;
                  heights[index] = AdminTerrain.UNKNOWN_HEIGHT;
                  colors[index] = -1;
                  biomes[index] = biomeId(world, x, z);
                  if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                     continue;
                  }
                  int topY = world.getHighestBlockYAt(x, z);
                  if (topY < world.getMinHeight()) {
                     continue;
                  }
                  Material type = world.getBlockAt(x, topY, z).getType();
                  if (type.isAir()) {
                     continue;
                  }
                  String name = type.getKey().getKey();
                  heights[index] = topY;
                  colors[index] = AdminBlockColors.colorFor(name);
               }
            }
            return new AdminTerrain(worldName, minX, minZ, step, columns, rows, heights, colors, biomes);
         });
      }

      private String biomeId(World world, int x, int z) {
         try {
            Biome biome = world.getBiome(x, z);
            return biome == null ? null : biome.getKey().getKey();
         } catch (RuntimeException exception) {
            return null;
         }
      }
   }
}

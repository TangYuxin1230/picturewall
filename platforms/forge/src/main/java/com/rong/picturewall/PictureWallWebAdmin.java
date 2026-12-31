package com.rong.picturewall;

import com.rong.picturewall.web.AdminConfig;
import com.rong.picturewall.web.AdminDiscovery;
import com.rong.picturewall.web.AdminDisplay;
import com.rong.picturewall.web.AdminPanelSource;
import com.rong.picturewall.web.AdminSnapshot;
import com.rong.picturewall.web.AdminWebServer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.logging.Logger;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.loading.FMLPaths;

public final class PictureWallWebAdmin {
   private static final Logger WEB_LOG = Logger.getLogger("picturewall-web");
   private static final String VERSION = "1.8.2";
   private static final String PLATFORM = "Forge";
   private static AdminWebServer webServer;
   private static AdminConfig config;
   private static MinecraftServer server;
   private static long startedAt;
   private static boolean discoveryPublished;

   private PictureWallWebAdmin() {
   }

   public static void register() {
      MinecraftForge.EVENT_BUS.addListener(PictureWallWebAdmin::onServerStarted);
      MinecraftForge.EVENT_BUS.addListener(PictureWallWebAdmin::onServerStopping);
   }

   private static void onServerStarted(ServerStartedEvent event) {
      server = event.getServer();
      startedAt = System.currentTimeMillis();
      try {
         AdminConfig loaded = AdminConfig.load(Path.of("config", "picturewall-web.properties"), WEB_LOG);
         config = loaded;
         if (!loaded.enabled) {
            PictureWallMod.LOGGER.info("Picture Wall admin panel is disabled in config");
            return;
         }
         AdminWebServer created = new AdminWebServer(loaded.host, loaded.port, loaded.token, VERSION, new Source(), WEB_LOG);
         webServer = created;
         if (created.start()) {
            PictureWallMod.LOGGER.info(
               "Picture Wall admin panel started: http://{}:{} (token in {})",
               created.displayHost(),
               created.port(),
               loaded.filePath
            );
            if (event.getServer().isSingleplayer()) {
               String worldName = event.getServer().getWorldData().getLevelName();
               AdminDiscovery.publish(
                  WEB_LOG,
                  loaded,
                  VERSION,
                  PLATFORM,
                  event.getServer().getServerVersion(),
                  worldName == null || worldName.isBlank() ? "Singleplayer World" : worldName,
                  created.displayHost(),
                  created.port(),
                  loaded.token,
                  FMLPaths.GAMEDIR.get(),
                  loaded.filePath
               );
               discoveryPublished = true;
            }
         } else {
            PictureWallMod.LOGGER.warn("Picture Wall admin panel failed to start on port {} and the next 10 ports", loaded.port);
         }
      } catch (RuntimeException exception) {
         PictureWallMod.LOGGER.error("Could not start Picture Wall admin panel", exception);
      }
   }

   private static void onServerStopping(ServerStoppingEvent event) {
      if (webServer != null) {
         webServer.stop();
         webServer = null;
      }
      if (discoveryPublished) {
         AdminDiscovery.clear(WEB_LOG);
         discoveryPublished = false;
      }
      server = null;
   }

   private static PictureFrameBlockEntity findFrame(String id) {
      for (PictureFrameBlockEntity frame : PictureFrameBlockEntity.loadedFrames()) {
         if (frame.isRemoved() || !(frame.getLevel() instanceof ServerLevel level)) {
            continue;
         }
         if (level.getBlockEntity(frame.getBlockPos()) != frame) {
            continue;
         }
         if (frameId(level, frame.getBlockPos()).equals(id)) {
            return frame;
         }
      }
      return null;
   }

   private static String frameId(Level level, BlockPos pos) {
      return level.dimension().location() + ":" + pos.getX() + ":" + pos.getY() + ":" + pos.getZ();
   }

   private static <T> T callOnServer(Supplier<T> task) {
      MinecraftServer current = server;
      if (current == null) {
         throw new IllegalStateException("Server is not running");
      }
      CompletableFuture<T> future = new CompletableFuture<>();
      current.execute(() -> {
         try {
            future.complete(task.get());
         } catch (Throwable error) {
            future.completeExceptionally(error);
         }
      });
      try {
         return future.get(8, TimeUnit.SECONDS);
      } catch (InterruptedException exception) {
         Thread.currentThread().interrupt();
         throw new IllegalStateException("Operation interrupted", exception);
      } catch (TimeoutException exception) {
         throw new IllegalStateException("Server thread timed out", exception);
      } catch (ExecutionException exception) {
         Throwable cause = exception.getCause();
         String message = cause == null || cause.getMessage() == null ? "Server error" : cause.getMessage();
         throw new IllegalStateException(message, cause);
      }
   }

   private static final class Source implements AdminPanelSource {
      @Override
      public AdminSnapshot snapshot() {
         return callOnServer(() -> {
            MinecraftServer current = server;
            List<AdminDisplay> displays = new ArrayList<>();
            Set<String> groups = new HashSet<>();
            for (PictureFrameBlockEntity frame : PictureFrameBlockEntity.loadedFrames()) {
               if (frame.isRemoved() || !(frame.getLevel() instanceof ServerLevel level)) {
                  continue;
               }
               if (level.getBlockEntity(frame.getBlockPos()) != frame) {
                  continue;
               }
               BlockPos pos = frame.getBlockPos();
               String worldKey = level.dimension().location().toString();
               ImageCrop crop = frame.getCrop();
               String group = frame.getLinkGroup();
               if (!group.isEmpty()) {
                  groups.add(group);
               }
               displays.add(
                  new AdminDisplay(
                     frameId(level, pos),
                     "frame",
                     worldKey,
                     pos.getX(),
                     pos.getY(),
                     pos.getZ(),
                     frame.getSource(),
                     crop.left(),
                     crop.top(),
                     crop.right(),
                     crop.bottom(),
                     1,
                     1,
                     1,
                     group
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
            for (ServerPlayer player : current.getPlayerList().getPlayers()) {
               players.add(player.getGameProfile().getName());
            }
            long uptime = Math.max(0L, (System.currentTimeMillis() - startedAt) / 1000L);
            String serverName = current.getWorldData().getLevelName();
            return new AdminSnapshot(
               serverName == null || serverName.isBlank() ? "Minecraft Server" : serverName,
               PLATFORM,
               VERSION,
               current.getServerVersion(),
               config.filePath,
               config.host,
               webServer != null ? webServer.port() : config.port,
               current.getPlayerCount(),
               current.getMaxPlayers(),
               displays.size(),
               groups.size(),
               uptime,
               false,
               players,
               displays
            );
         });
      }

      @Override
      public Result updateDisplay(String id, String source, int left, int top, int right, int bottom) {
         return callOnServer(() -> {
            boolean clearing = source == null || source.isEmpty();
            if (!clearing && !PictureFrameBlockEntity.isValidSource(source)) {
               return Result.error("Invalid image source: use an HTTP(S) URL or an imported local: file");
            }
            ImageCrop crop = clearing ? ImageCrop.NONE : new ImageCrop(left, top, right, bottom);
            if (!clearing && !crop.isValid()) {
               return Result.error("Invalid crop: values must be 0-99 and left+right / top+bottom must stay below 100");
            }
            PictureFrameBlockEntity target = findFrame(id);
            if (target == null) {
               return Result.error("Picture frame not found; it may have been removed or its chunk is unloaded");
            }
            if (!target.getLinkGroup().isEmpty()) {
               List<PictureFrameBlockEntity> linked = FrameConnections.collectLinkedFrames(target.getLevel(), target);
               for (PictureFrameBlockEntity frame : linked) {
                  frame.setImage(source, crop);
               }
               return Result.ok(clearing ? "Cleared " + linked.size() + " linked frames" : "Updated " + linked.size() + " linked frames");
            }
            target.setImage(source, crop);
            return Result.ok(clearing ? "Frame image cleared" : "Frame image saved");
         });
      }

      @Override
      public Result removeDisplay(String id) {
         Result result = this.updateDisplay(id, "", 0, 0, 0, 0);
         if (!result.ok) {
            return result;
         }
         return Result.ok("Frame image cleared (the frame block is kept)");
      }

      @Override
      public Result reload() {
         return Result.error("Forge server: edit config/picturewall-web.properties and restart the server");
      }
   }
}

package com.rong.picturewall;

import com.rong.picturewall.web.AdminBeacon;
import com.rong.picturewall.web.AdminConfig;
import com.rong.picturewall.web.AdminConfigView;
import com.rong.picturewall.web.AdminDiscovery;
import com.rong.picturewall.web.AdminDisplay;
import com.rong.picturewall.web.AdminLayout;
import com.rong.picturewall.web.AdminPanelSource;
import com.rong.picturewall.web.AdminSnapshot;
import com.rong.picturewall.web.AdminTerrain;
import com.rong.picturewall.web.AdminWebServer;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.logging.Logger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.loading.FMLPaths;

public final class PictureWallWebAdmin {
   private static final Logger WEB_LOG = Logger.getLogger("picturewall-web");
   private static final String VERSION = "1.8.7";
   private static final String PLATFORM = "Forge";
   private static volatile AdminWebServer webServer;
   private static volatile AdminConfig config;
   private static volatile MinecraftServer server;
   private static long startedAt;
   private static volatile boolean discoveryPublished;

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
         startWebPanel();
      } catch (RuntimeException exception) {
         PictureWallMod.LOGGER.error("Could not start Picture Wall admin panel", exception);
      }
   }

   private static synchronized boolean startWebPanel() {
      MinecraftServer current = server;
      AdminConfig loaded = config;
      if (current == null || loaded == null) {
         return false;
      }
      AdminWebServer created = new AdminWebServer(loaded.host, loaded.port, loaded.token, VERSION, new Source(), WEB_LOG);
      if (!created.start()) {
         webServer = null;
         PictureWallMod.LOGGER.warn("Picture Wall admin panel failed to start on port {} and the next 10 ports", loaded.port);
         return false;
      }
      webServer = created;
      PictureWallMod.LOGGER.info(
         "Picture Wall admin panel started: http://{}:{} (token in {})",
         created.displayHost(),
         created.port(),
         loaded.filePath
      );
      publishDiscovery(current);
      AdminBeacon.start(
         WEB_LOG,
         AdminBeacon.payload(
            VERSION,
            PLATFORM,
            current.getServerVersion(),
            current.getWorldData().getLevelName(),
            created.port(),
            current.isSingleplayer()
         )
      );
      return true;
   }

   private static void publishDiscovery(MinecraftServer current) {
      AdminWebServer active = webServer;
      AdminConfig loaded = config;
      if (active == null || loaded == null || current == null || !current.isSingleplayer()) {
         return;
      }
      String worldName = current.getWorldData().getLevelName();
      AdminDiscovery.publish(
         WEB_LOG,
         loaded,
         VERSION,
         PLATFORM,
         current.getServerVersion(),
         worldName == null || worldName.isBlank() ? "Singleplayer World" : worldName,
         active.displayHost(),
         active.port(),
         loaded.token,
         FMLPaths.GAMEDIR.get(),
         loaded.filePath
      );
      discoveryPublished = true;
   }

   private static synchronized void stopWebPanel(boolean clearDiscovery) {
      AdminBeacon.stop();
      if (webServer != null) {
         webServer.stop();
         webServer = null;
      }
      if (clearDiscovery && discoveryPublished) {
         AdminDiscovery.clear(WEB_LOG);
         discoveryPublished = false;
      }
   }

   private static synchronized void restartWebPanel() {
      if (webServer != null) {
         webServer.stop();
         webServer = null;
      }
      AdminConfig loaded = config;
      MinecraftServer current = server;
      if (loaded == null || current == null) {
         return;
      }
      if (!loaded.enabled) {
         if (discoveryPublished) {
            AdminDiscovery.clear(WEB_LOG);
            discoveryPublished = false;
         }
         PictureWallMod.LOGGER.info("Picture Wall admin panel is disabled in config");
         return;
      }
      if (!startWebPanel() && discoveryPublished) {
         AdminDiscovery.clear(WEB_LOG);
         discoveryPublished = false;
      }
   }

   private static void scheduleWebPanelRestart() {
      CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS).execute(PictureWallWebAdmin::restartWebPanel);
   }

   private static void onServerStopping(ServerStoppingEvent event) {
      stopWebPanel(true);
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

   private static final int MAX_LAYOUT_FRAMES = 512;

   private static List<PictureFrameBlockEntity> collectLayoutFrames(
      ServerLevel level,
      PictureFrameBlockEntity start,
      Set<PictureFrameBlockEntity> visited
   ) {
      String source = start.getSource();
      String group = start.getLinkGroup();
      if (source.isEmpty() && group.isEmpty()) {
         if (visited != null) {
            visited.add(start);
         }
         return List.of(start);
      }
      BlockPos origin = start.getBlockPos().immutable();
      BlockState originState = level.getBlockState(origin);
      if (!originState.is(PictureWallMod.PICTURE_FRAME.get())) {
         if (visited != null) {
            visited.add(start);
         }
         return List.of(start);
      }
      Direction facing = originState.getValue(PictureFrameBlock.FACING);
      ImageCrop crop = start.getCrop();
      boolean matchLinkGroup = source.isEmpty();
      Direction[] neighbors = facing.getAxis() == Direction.Axis.Z
         ? new Direction[]{Direction.EAST, Direction.WEST, Direction.UP, Direction.DOWN}
         : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.UP, Direction.DOWN};
      ArrayDeque<BlockPos> queue = new ArrayDeque<>();
      Set<BlockPos> seen = new HashSet<>();
      List<PictureFrameBlockEntity> members = new ArrayList<>();
      queue.add(origin);
      while (!queue.isEmpty() && members.size() < MAX_LAYOUT_FRAMES) {
         BlockPos pos = queue.removeFirst();
         if (!seen.add(pos) || !level.hasChunkAt(pos)) {
            continue;
         }
         BlockState state = level.getBlockState(pos);
         if (!state.is(PictureWallMod.PICTURE_FRAME.get()) || state.getValue(PictureFrameBlock.FACING) != facing) {
            continue;
         }
         if (!(level.getBlockEntity(pos) instanceof PictureFrameBlockEntity frame) || frame.isRemoved()) {
            continue;
         }
         if (!frame.getSource().equals(source) || !frame.getCrop().equals(crop)) {
            continue;
         }
         if (matchLinkGroup && !frame.getLinkGroup().equals(group)) {
            continue;
         }
         members.add(frame);
         for (Direction direction : neighbors) {
            BlockPos next = pos.relative(direction);
            if (!seen.contains(next) && level.hasChunkAt(next)) {
               queue.addLast(next.immutable());
            }
         }
      }
      if (!queue.isEmpty() || members.isEmpty()) {
         if (visited != null) {
            visited.add(start);
         }
         return List.of(start);
      }
      if (visited != null) {
         visited.addAll(members);
      }
      return members;
   }

   private static AdminDisplay displayForGroup(
      ServerLevel level,
      String worldKey,
      List<PictureFrameBlockEntity> members
   ) {
      PictureFrameBlockEntity first = members.get(0);
      Direction facing = level.getBlockState(first.getBlockPos()).getValue(PictureFrameBlock.FACING);
      List<int[]> coordinates = new ArrayList<>(members.size());
      for (PictureFrameBlockEntity member : members) {
         BlockPos pos = member.getBlockPos();
         coordinates.add(new int[]{pos.getX(), pos.getY(), pos.getZ()});
      }
      AdminLayout.Grid grid = AdminLayout.compute(facing.getName(), coordinates);
      int anchorIndex = grid.anchorIndex >= 0 && grid.anchorIndex < members.size() ? grid.anchorIndex : 0;
      BlockPos anchorPos = members.get(anchorIndex).getBlockPos();
      ImageCrop crop = first.getCrop();
      String commonGroup = first.getLinkGroup();
      if (!commonGroup.isEmpty()) {
         for (PictureFrameBlockEntity member : members) {
            if (!commonGroup.equals(member.getLinkGroup())) {
               commonGroup = "";
               break;
            }
         }
      }
      return new AdminDisplay(
         frameId(level, anchorPos),
         "frame",
         worldKey,
         anchorPos.getX(),
         anchorPos.getY(),
         anchorPos.getZ(),
         first.getSource(),
         crop.left(),
         crop.top(),
         crop.right(),
         crop.bottom(),
         grid.columns,
         grid.rows,
         members.size(),
         commonGroup,
         grid.facing,
         grid.cells
      );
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
            List<PictureFrameBlockEntity> frames = new ArrayList<>();
            for (PictureFrameBlockEntity frame : PictureFrameBlockEntity.loadedFrames()) {
               if (frame.isRemoved() || !(frame.getLevel() instanceof ServerLevel level)) {
                  continue;
               }
               if (level.getBlockEntity(frame.getBlockPos()) != frame) {
                  continue;
               }
               frames.add(frame);
               String group = frame.getLinkGroup();
               if (!group.isEmpty()) {
                  groups.add(group);
               }
            }
            Set<PictureFrameBlockEntity> visited = new HashSet<>();
            for (PictureFrameBlockEntity frame : frames) {
               if (visited.contains(frame) || !(frame.getLevel() instanceof ServerLevel level)) {
                  continue;
               }
               List<PictureFrameBlockEntity> members = collectLayoutFrames(level, frame, visited);
               displays.add(displayForGroup(level, level.dimension().location().toString(), members));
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
               frames.size(),
               groups.size(),
               uptime,
               false,
               players,
               displays,
               new AdminConfigView(
                  config.enabled,
                  config.host,
                  config.port,
                  config.token,
                  config.filePath
               )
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
            ServerLevel level = (ServerLevel) target.getLevel();
            Set<PictureFrameBlockEntity> affected = new LinkedHashSet<>();
            if (!target.getLinkGroup().isEmpty()) {
               affected.addAll(FrameConnections.collectLinkedFrames(level, target));
            }
            if (!target.getSource().isEmpty()) {
               affected.addAll(collectLayoutFrames(level, target, null));
            }
            affected.add(target);
            String normalizedSource = clearing ? "" : source;
            for (PictureFrameBlockEntity frame : affected) {
               frame.setImage(normalizedSource, crop);
            }
            int count = affected.size();
            if (clearing) {
               return Result.ok(count > 1 ? "Cleared " + count + " frame images" : "Frame image cleared");
            }
            return Result.ok(count > 1 ? "Synced " + count + " frames" : "Frame image saved");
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
      public Result updateConfig(boolean enabled, String host, int port, String token) {
         AdminConfig loaded = config;
         if (loaded == null) {
            return Result.error("Configuration is not loaded");
         }
         String normalizedHost = host == null ? "" : host.trim();
         String normalizedToken = token == null ? "" : token.trim();
         String validation = AdminConfig.validateUpdate(normalizedHost, port, normalizedToken);
         if (validation != null) {
            return Result.error(validation);
         }
         synchronized (PictureWallWebAdmin.class) {
            boolean oldEnabled = loaded.enabled;
            String oldHost = loaded.host;
            int oldPort = loaded.port;
            String oldToken = loaded.token;
            boolean sameBinding = oldEnabled == enabled && oldHost.equals(normalizedHost) && oldPort == port;
            loaded.enabled = enabled;
            loaded.host = normalizedHost;
            loaded.port = port;
            loaded.token = normalizedToken;
            if (!loaded.save(WEB_LOG)) {
               loaded.enabled = oldEnabled;
               loaded.host = oldHost;
               loaded.port = oldPort;
               loaded.token = oldToken;
               return Result.error("Could not write config file: " + loaded.filePath);
            }
            if (!enabled) {
               scheduleWebPanelRestart();
               return Result.ok("Configuration saved: admin panel disabled and shutting down; edit the config file to re-enable it");
            }
            if (sameBinding) {
               AdminWebServer active = webServer;
               if (active != null) {
                  active.updateToken(normalizedToken);
                  publishDiscovery(server);
               }
               return Result.ok(oldToken.equals(normalizedToken) ? "Configuration saved and applied" : "Configuration saved and applied (access token updated)");
            }
            scheduleWebPanelRestart();
            return Result.ok("Configuration saved; admin panel is restarting on " + normalizedHost + ":" + port);
         }
      }

      @Override
      public Result reload() {
         return Result.error("Forge server: edit config/picturewall-web.properties and restart the server");
      }

      @Override
      public AdminTerrain terrain(String world, int minX, int minZ, int maxX, int maxZ, int resolution, int requestedStep) {
         return callOnServer(() -> {
            MinecraftServer current = server;
            if (current == null) {
               throw new IllegalStateException("服务器尚未启动");
            }
            ServerLevel level = null;
            for (ServerLevel candidate : current.getAllLevels()) {
               if (candidate.dimension().location().toString().equals(world)) {
                  level = candidate;
                  break;
               }
            }
            if (level == null) {
               throw new IllegalArgumentException("找不到维度：" + world);
            }
            int spanX = Math.max(1, maxX - minX + 1);
            int spanZ = Math.max(1, maxZ - minZ + 1);
            int step = AdminTerrain.effectiveStep(spanX, spanZ, resolution, requestedStep);
            int columns = AdminTerrain.cellsFor(spanX, step);
            int rows = AdminTerrain.cellsFor(spanZ, step);
            int[] heights = new int[columns * rows];
            int[] colors = new int[columns * rows];
            String[] biomes = new String[columns * rows];
            int bottomY = level.getMinBuildHeight();
            int biomeY = Math.max(bottomY + 1, Math.min(bottomY + level.getHeight() - 1, level.getSeaLevel()));
            for (int row = 0; row < rows; row++) {
               int z = AdminTerrain.sampleCenter(minZ, row, step);
               for (int column = 0; column < columns; column++) {
                  int x = AdminTerrain.sampleCenter(minX, column, step);
                  int index = row * columns + column;
                  heights[index] = AdminTerrain.UNKNOWN_HEIGHT;
                  colors[index] = -1;
                  biomes[index] = biomeId(level, x, biomeY, z);
                  if (!level.hasChunkAt(new BlockPos(x, 0, z))) {
                     continue;
                  }
                  int topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                  if (topY <= bottomY) {
                     continue;
                  }
                  BlockPos topPos = new BlockPos(x, topY - 1, z);
                  BlockState state = level.getBlockState(topPos);
                  MapColor mapColor = state.getMapColor(level, topPos);
                  heights[index] = topY - 1;
                  colors[index] = mapColor == null ? -1 : mapColor.col & 0xFFFFFF;
               }
            }
            return new AdminTerrain(world, minX, minZ, step, columns, rows, heights, colors, biomes);
         });
      }
   }

   private static String biomeId(ServerLevel level, int x, int y, int z) {
      try {
         return level.getBiome(new BlockPos(x, y, z)).unwrapKey()
            .map(key -> key.location().toString())
            .orElse(null);
      } catch (RuntimeException exception) {
         return null;
      }
   }
}

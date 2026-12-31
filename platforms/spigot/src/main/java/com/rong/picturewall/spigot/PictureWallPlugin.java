package com.rong.picturewall.spigot;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

public final class PictureWallPlugin extends JavaPlugin {
   private final Map<UUID, PictureDisplay> displays = new ConcurrentHashMap<>();
   private final Map<UUID, UUID> frameToDisplay = new ConcurrentHashMap<>();
   private int maxColumns = 4;
   private int maxRows = 4;
   private int maxFrames = 200;
   private int maxDownloadBytes = 52428800;
   private int maxTotalMaps = 512;
   private int animationTickInterval = 2;
   private List<String> allowedSchemes = List.of("http", "https");
   private boolean webPanelEnabled = true;
   private String webPanelHost = "0.0.0.0";
   private int webPanelPort = 8765;
   private String webPanelToken = "";
   private long startedAt;
   private SpigotWebAdmin webAdmin;

   @Override
   public void onEnable() {
      this.startedAt = System.currentTimeMillis();
      this.saveDefaultConfig();
      this.reloadSettings();
      PictureWallCommand command = new PictureWallCommand(this);
      if (this.getCommand("picturewall") != null) {
         this.getCommand("picturewall").setExecutor(command);
      }
      this.restartWebPanel();
      Bukkit.getScheduler().runTaskLater(this, this::restoreDisplays, 20L);
   }

   @Override
   public void onDisable() {
      if (this.webAdmin != null) {
         this.webAdmin.stop();
         this.webAdmin = null;
      }
      this.saveDisplays();
      for (PictureDisplay display : this.displays.values()) {
         display.stop();
      }
      this.displays.clear();
      this.frameToDisplay.clear();
   }

   void reloadSettings() {
      this.reloadConfig();
      this.maxColumns = Math.max(1, this.getConfig().getInt("max-columns", 4));
      this.maxRows = Math.max(1, this.getConfig().getInt("max-rows", 4));
      this.maxFrames = Math.max(1, this.getConfig().getInt("max-frames", 200));
      this.maxDownloadBytes = Math.max(1024, this.getConfig().getInt("max-download-bytes", 52428800));
      this.maxTotalMaps = Math.max(1, this.getConfig().getInt("max-total-maps", 512));
      this.animationTickInterval = Math.max(1, this.getConfig().getInt("animation-tick-interval", 2));
      List<String> schemes = this.getConfig().getStringList("allowed-schemes");
      this.allowedSchemes = schemes.isEmpty() ? List.of("http", "https") : schemes.stream().map(String::toLowerCase).toList();

      this.webPanelEnabled = this.getConfig().getBoolean("web-panel.enabled", true);
      String configuredHost = this.getConfig().getString("web-panel.host", "0.0.0.0");
      this.webPanelHost = configuredHost == null || configuredHost.isBlank() ? "0.0.0.0" : configuredHost.trim();
      int configuredPort = this.getConfig().getInt("web-panel.port", 8765);
      if (configuredPort < 1 || configuredPort > 65535) {
         configuredPort = 8765;
      }
      this.webPanelPort = configuredPort;
      String token = this.getConfig().getString("web-panel.token", "");
      if (token == null || token.isBlank()) {
         token = com.rong.picturewall.web.AdminConfig.randomToken();
         this.getConfig().set("web-panel.token", token);
         this.saveConfig();
      }
      this.webPanelToken = token.trim();
   }

   void reloadAll() {
      this.reloadSettings();
      this.restartWebPanel();
   }

   private void restartWebPanel() {
      if (this.webAdmin != null) {
         this.webAdmin.stop();
         this.webAdmin = null;
      }
      if (!this.webPanelEnabled) {
         this.getLogger().info("PictureWall web panel is disabled in config.yml");
         return;
      }
      SpigotWebAdmin admin = new SpigotWebAdmin(this);
      if (admin.start()) {
         this.webAdmin = admin;
         this.getLogger().info(
            "PictureWall web panel started: http://" + admin.displayHost() + ":" + admin.port() + " (token in config.yml)"
         );
      } else {
         this.getLogger().warning("PictureWall web panel failed to start on port " + this.webPanelPort + " and the next 10 ports");
      }
   }

   int getMaxColumns() {
      return this.maxColumns;
   }

   int getMaxRows() {
      return this.maxRows;
   }

   int getMaxFrames() {
      return this.maxFrames;
   }

   int getAnimationTickInterval() {
      return this.animationTickInterval;
   }

   int getMaxDownloadBytes() {
      return this.maxDownloadBytes;
   }

   int getMaxTotalMaps() {
      return this.maxTotalMaps;
   }

   List<String> getAllowedSchemes() {
      return this.allowedSchemes;
   }

   long getStartedAt() {
      return this.startedAt;
   }

   boolean isWebPanelEnabled() {
      return this.webPanelEnabled;
   }

   void updateWebPanelConfig(boolean enabled, String host, int port, String token) {
      this.getConfig().set("web-panel.enabled", enabled);
      this.getConfig().set("web-panel.host", host);
      this.getConfig().set("web-panel.port", port);
      this.getConfig().set("web-panel.token", token);
      this.saveConfig();
      this.webPanelEnabled = enabled;
      this.webPanelHost = host;
      this.webPanelPort = port;
      this.webPanelToken = token;
   }

   void scheduleRestartWebPanel() {
      Bukkit.getScheduler().runTaskLater(this, this::restartWebPanel, 10L);
   }

   String getWebPanelHost() {
      return this.webPanelHost;
   }

   int getWebPanelPort() {
      return this.webPanelPort;
   }

   String getWebPanelToken() {
      return this.webPanelToken;
   }

   Map<UUID, PictureDisplay> getDisplays() {
      return Collections.unmodifiableMap(this.displays);
   }

   PictureDisplay getDisplayAt(Player player) {
      ItemFrame frame = this.findTargetFrame(player);
      if (frame == null) {
         return null;
      }
      UUID displayId = this.frameToDisplay.get(frame.getUniqueId());
      return displayId == null ? null : this.displays.get(displayId);
   }

   void setDisplay(Player player, String source, int columns, int rows) {
      if (columns < 1 || rows < 1 || columns > this.maxColumns || rows > this.maxRows) {
         player.sendMessage("§cSize must be between 1x1 and " + this.maxColumns + "x" + this.maxRows);
         return;
      }
      if (columns * rows > this.maxTotalMaps) {
         player.sendMessage("§cThis display needs more maps than the server allows");
         return;
      }
      ItemFrame base = this.findTargetFrame(player);
      if (base == null) {
         player.sendMessage("§cLook at an item frame first (within 8 blocks)");
         return;
      }
      BlockFace facing = base.getFacing();
      if (facing == BlockFace.UP || facing == BlockFace.DOWN || facing == BlockFace.SELF) {
         player.sendMessage("§cThe item frame must be on a horizontal wall");
         return;
      }

      UUID existingId = this.frameToDisplay.get(base.getUniqueId());
      if (existingId != null) {
         PictureDisplay existing = this.displays.get(existingId);
         if (existing != null) {
            this.removeDisplay(existing, base);
         }
      }

      BlockFace right = rightOf(facing);
      Block baseBlock = base.getLocation().getBlock();
      Location origin = baseBlock.getLocation();
      List<ItemFrame> frames = new ArrayList<>();
      frames.add(base);
      for (int row = 0; row < rows; row++) {
         for (int column = 0; column < columns; column++) {
            if (row == 0 && column == 0) {
               continue;
            }
            Block block = baseBlock.getRelative(right, column).getRelative(BlockFace.UP, row);
            if (!block.getType().isAir() || !block.getRelative(facing.getOppositeFace()).getType().isSolid()) {
               this.cleanupSpawnedFrames(frames, base);
               player.sendMessage("§cNot enough free wall space for a " + columns + "x" + rows + " display");
               return;
            }
            ItemFrame frame;
            try {
               frame = block.getWorld().spawn(block.getLocation(), ItemFrame.class, entity -> {
                  entity.setFacingDirection(facing, true);
                  entity.setFixed(true);
                  entity.setVisible(false);
                  entity.setItemDropChance(0.0F);
               });
            } catch (RuntimeException exception) {
               frame = null;
            }
            if (frame == null) {
               this.cleanupSpawnedFrames(frames, base);
               player.sendMessage("§cCould not place an item frame at " + block.getX() + ", " + block.getY() + ", " + block.getZ());
               return;
            }
            frames.add(frame);
         }
      }
      player.sendMessage("§7Downloading image...");
      this.loadAndAttach(player, base, frames, source, columns, rows, origin, facing, UUID.randomUUID());
   }

   private static BlockFace rightOf(BlockFace facing) {
      return switch (facing) {
         case NORTH -> BlockFace.WEST;
         case SOUTH -> BlockFace.EAST;
         case EAST -> BlockFace.NORTH;
         case WEST -> BlockFace.SOUTH;
         default -> BlockFace.EAST;
      };
   }

   private void cleanupSpawnedFrames(List<ItemFrame> frames, ItemFrame base) {
      for (ItemFrame frame : frames) {
         if (frame != base && frame != null && frame.isValid()) {
            frame.remove();
         }
      }
   }

   private void loadAndAttach(
      Player player,
      ItemFrame base,
      List<ItemFrame> frames,
      String source,
      int columns,
      int rows,
      Location origin,
      BlockFace facing,
      UUID id
   ) {
      List<ItemFrame> frameCopy = List.copyOf(frames);
      this.getServer().getScheduler().runTaskAsynchronously(this, () -> {
         try {
            ImageMedia media = ImageMedia.load(source, this.maxDownloadBytes, this.maxFrames, this.allowedSchemes);
            List<byte[][]> tiles = media.toTiles(columns, rows, this.maxTotalMaps);
            this.getServer().getScheduler().runTask(this, () -> {
               for (ItemFrame frame : frameCopy) {
                  if (!frame.isValid()) {
                     this.notifyPlayer(player, "§cAn item frame was removed while loading the image");
                     return;
                  }
               }
               for (ItemFrame frame : frameCopy) {
                  frame.setFixed(true);
                  frame.setVisible(false);
                  frame.setItemDropChance(0.0F);
               }
               PictureDisplay display;
               try {
                  display = new PictureDisplay(this, id, origin, facing, columns, rows, source, frameCopy, tiles);
               } catch (RuntimeException exception) {
                  this.getLogger().warning("Could not create PictureWall display: " + exception.getMessage());
                  this.notifyPlayer(player, "§cCould not create the display");
                  return;
               }
               display.start();
               this.displays.put(id, display);
               for (ItemFrame frame : frameCopy) {
                  this.frameToDisplay.put(frame.getUniqueId(), id);
               }
               this.saveDisplays();
               this.notifyPlayer(player, "§aPictureWall display created (" + columns + "x" + rows + ")");
            });
         } catch (IOException | RuntimeException exception) {
            this.getLogger().warning("Could not load image " + source + ": " + exception.getMessage());
            this.getServer().getScheduler().runTask(this, () -> {
               this.cleanupSpawnedFrames(frameCopy, base);
               this.notifyPlayer(player, "§cCould not load image: " + exception.getMessage());
            });
         }
      });
   }

   private void notifyPlayer(Player player, String message) {
      if (player != null && player.isOnline()) {
         player.sendMessage(message);
      }
   }

   void removeDisplay(PictureDisplay display, ItemFrame keepFrame) {
      display.stop();
      this.displays.remove(display.getId());
      for (ItemFrame frame : display.getFrames()) {
         this.frameToDisplay.remove(frame.getUniqueId());
         if (frame != keepFrame && frame.isValid()) {
            frame.remove();
         }
      }
   }

   void removeDisplayAt(Player player) {
      ItemFrame frame = this.findTargetFrame(player);
      if (frame == null) {
         player.sendMessage("§cLook at a PictureWall item frame first");
         return;
      }
      UUID displayId = this.frameToDisplay.get(frame.getUniqueId());
      PictureDisplay display = displayId == null ? null : this.displays.get(displayId);
      if (display == null) {
         player.sendMessage("§cThat item frame is not managed by PictureWall");
         return;
      }
      this.removeDisplay(display, null);
      this.saveDisplays();
      player.sendMessage("§aPictureWall display removed");
   }

   private ItemFrame findTargetFrame(Player player) {
      Location eye = player.getEyeLocation();
      Vector look = eye.getDirection().normalize();
      ItemFrame best = null;
      double bestDot = 0.55;
      for (Entity entity : player.getNearbyEntities(8.0, 8.0, 8.0)) {
         if (!(entity instanceof ItemFrame frame) || !frame.isValid()) {
            continue;
         }
         Location center = frame.getLocation().clone().add(0.5, 0.5, 0.5);
         Vector to = center.toVector().subtract(eye.toVector());
         double distance = to.length();
         if (distance < 0.2 || distance > 8.0) {
            continue;
         }
         double dot = to.normalize().dot(look);
         if (dot > bestDot) {
            bestDot = dot;
            best = frame;
         }
      }
      return best;
   }

   private File displaysFile() {
      return new File(this.getDataFolder(), "displays.yml");
   }

   void saveDisplays() {
      YamlConfiguration yaml = new YamlConfiguration();
      for (PictureDisplay display : this.displays.values()) {
         Location origin = display.getOrigin();
         if (origin.getWorld() == null) {
            continue;
         }
         String path = "displays." + display.getId() + ".";
         yaml.set(path + "world", origin.getWorld().getName());
         yaml.set(path + "x", origin.getBlockX());
         yaml.set(path + "y", origin.getBlockY());
         yaml.set(path + "z", origin.getBlockZ());
         yaml.set(path + "facing", display.getFacing().name());
         yaml.set(path + "columns", display.getColumns());
         yaml.set(path + "rows", display.getRows());
         yaml.set(path + "source", display.getSource());
         yaml.set(path + "frames", display.getFrameIds().stream().map(UUID::toString).toList());
      }
      try {
         yaml.save(this.displaysFile());
      } catch (IOException exception) {
         this.getLogger().warning("Could not save displays.yml: " + exception.getMessage());
      }
   }

   private void restoreDisplays() {
      File file = this.displaysFile();
      if (!file.isFile()) {
         return;
      }
      YamlConfiguration yaml = new YamlConfiguration();
      try {
         yaml.load(file);
      } catch (Exception exception) {
         this.getLogger().warning("Could not read displays.yml: " + exception.getMessage());
         return;
      }
      ConfigurationSection root = yaml.getConfigurationSection("displays");
      if (root == null) {
         return;
      }
      for (String key : root.getKeys(false)) {
         ConfigurationSection section = root.getConfigurationSection(key);
         if (section == null) {
            continue;
         }
         World world = Bukkit.getWorld(section.getString("world", ""));
         if (world == null) {
            continue;
         }
         Location origin = new Location(world, section.getInt("x"), section.getInt("y"), section.getInt("z"));
         BlockFace facing;
         try {
            facing = BlockFace.valueOf(section.getString("facing", "NORTH"));
         } catch (IllegalArgumentException exception) {
            continue;
         }
         int columns = Math.max(1, Math.min(this.maxColumns, section.getInt("columns", 1)));
         int rows = Math.max(1, Math.min(this.maxRows, section.getInt("rows", 1)));
         String source = section.getString("source", "");
         if (source.isBlank()) {
            continue;
         }
         List<ItemFrame> frames = this.resolveFrames(world, origin, facing, columns, rows, section.getStringList("frames"));
         if (frames == null) {
            this.getLogger().warning("Skipping PictureWall display " + key + ": could not resolve its item frames");
            continue;
         }
         UUID id;
         try {
            id = UUID.fromString(key);
         } catch (IllegalArgumentException exception) {
            id = UUID.randomUUID();
         }
         this.loadAndAttach(null, frames.get(0), frames, source, columns, rows, origin, facing, id);
      }
   }

   private List<ItemFrame> resolveFrames(
      World world, Location origin, BlockFace facing, int columns, int rows, List<String> savedIds
   ) {
      BlockFace right = rightOf(facing);
      Block originBlock = origin.getBlock();
      List<ItemFrame> result = new ArrayList<>();
      int tileCount = columns * rows;
      for (int index = 0; index < tileCount; index++) {
         int row = index / columns;
         int column = index % columns;
         Block block = originBlock.getRelative(right, column).getRelative(BlockFace.UP, row);
         ItemFrame frame = null;
         if (index < savedIds.size()) {
            try {
               Entity entity = Bukkit.getEntity(UUID.fromString(savedIds.get(index)));
               if (entity instanceof ItemFrame itemFrame && itemFrame.isValid() && itemFrame.getLocation().getBlock().equals(block)) {
                  frame = itemFrame;
               }
            } catch (IllegalArgumentException ignored) {
            }
         }
         if (frame == null) {
            frame = this.findFrameAt(block, facing);
         }
         if (frame == null) {
            if (!block.getType().isAir() || !block.getRelative(facing.getOppositeFace()).getType().isSolid()) {
               return null;
            }
            try {
               frame = world.spawn(block.getLocation(), ItemFrame.class, entity -> {
                  entity.setFacingDirection(facing, true);
                  entity.setFixed(true);
                  entity.setVisible(false);
                  entity.setItemDropChance(0.0F);
               });
            } catch (RuntimeException exception) {
               return null;
            }
         }
         if (frame == null) {
            return null;
         }
         result.add(frame);
      }
      return result;
   }

   private ItemFrame findFrameAt(Block block, BlockFace facing) {
      Location center = block.getLocation().add(0.5, 0.5, 0.5);
      for (Entity entity : block.getWorld().getNearbyEntities(center, 0.75, 0.75, 0.75)) {
         if (entity instanceof ItemFrame frame
            && frame.isValid()
            && frame.getFacing() == facing
            && frame.getLocation().getBlock().equals(block)) {
            return frame;
         }
      }
      return null;
   }
}
package com.rong.picturewall.spigot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ItemFrame;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapView;
import org.bukkit.scheduler.BukkitRunnable;

final class PictureDisplay {
   private final PictureWallPlugin plugin;
   private final UUID id;
   private final Location origin;
   private final BlockFace facing;
   private final int columns;
   private final int rows;
   private String source;
   private final List<ItemFrame> frames;
   private final List<ItemStack[]> animationItems;
   private BukkitRunnable task;
   private int animationIndex;
   private boolean removed;

   PictureDisplay(
      PictureWallPlugin plugin,
      UUID id,
      Location origin,
      BlockFace facing,
      int columns,
      int rows,
      String source,
      List<ItemFrame> frames,
      List<byte[][]> animationTiles
   ) {
      this.plugin = plugin;
      this.id = id;
      this.origin = origin.clone();
      this.facing = facing;
      this.columns = columns;
      this.rows = rows;
      this.source = source;
      this.frames = new ArrayList<>(frames);
      this.animationItems = new ArrayList<>(animationTiles.size());
      World world = origin.getWorld();
      if (world == null) {
         throw new IllegalStateException("Display world is not loaded");
      }
      this.animationItems.addAll(this.buildAnimationItems(world, animationTiles));
   }

   private List<ItemStack[]> buildAnimationItems(World world, List<byte[][]> animationTiles) {
      List<ItemStack[]> items = new ArrayList<>(animationTiles.size());
      for (byte[][] tiles : animationTiles) {
         ItemStack[] frameItems = new ItemStack[tiles.length];
         for (int tile = 0; tile < tiles.length; tile++) {
            frameItems[tile] = createMapItem(world, tiles[tile]);
         }
         items.add(frameItems);
      }
      return items;
   }

   private static ItemStack createMapItem(World world, byte[] pixels) {
      MapView view = Bukkit.createMap(world);
      for (Object renderer : new ArrayList<>(view.getRenderers())) {
         view.removeRenderer((org.bukkit.map.MapRenderer)renderer);
      }
      view.addRenderer(new StaticMapRenderer(pixels));
      view.setTrackingPosition(false);
      view.setUnlimitedTracking(false);
      view.setLocked(true);
      ItemStack item = new ItemStack(Material.FILLED_MAP);
      MapMeta meta = (MapMeta)item.getItemMeta();
      if (meta != null) {
         meta.setMapView(view);
         item.setItemMeta(meta);
      }
      return item;
   }

   void start() {
      if (this.animationItems.isEmpty()) {
         return;
      }
      this.showFrame(0);
      if (this.animationItems.size() > 1) {
         int interval = Math.max(1, this.plugin.getAnimationTickInterval());
         this.task = new BukkitRunnable() {
            @Override
            public void run() {
               if (PictureDisplay.this.removed) {
                  this.cancel();
                  return;
               }
               PictureDisplay.this.animationIndex = (PictureDisplay.this.animationIndex + 1) % PictureDisplay.this.animationItems.size();
               PictureDisplay.this.showFrame(PictureDisplay.this.animationIndex);
            }
         };
         this.task.runTaskTimer(this.plugin, interval, interval);
      }
   }

   private void showFrame(int index) {
      ItemStack[] items = this.animationItems.get(index);
      int count = Math.min(items.length, this.frames.size());
      for (int tile = 0; tile < count; tile++) {
         ItemFrame frame = this.frames.get(tile);
         if (frame.isValid()) {
            frame.setItem(items[tile], false);
         }
      }
   }

   void replaceContent(String newSource, List<byte[][]> animationTiles) {
      World world = this.origin.getWorld();
      if (world == null) {
         throw new IllegalStateException("Display world is not loaded");
      }
      List<ItemStack[]> newItems = this.buildAnimationItems(world, animationTiles);
      this.cancelTask();
      this.source = newSource;
      this.animationItems.clear();
      this.animationItems.addAll(newItems);
      this.animationIndex = 0;
      this.removed = false;
      this.start();
   }

   private void cancelTask() {
      if (this.task != null) {
         this.task.cancel();
         this.task = null;
      }
   }

   void stop() {
      this.removed = true;
      this.cancelTask();
   }

   void removeFrames() {
      this.stop();
      for (ItemFrame frame : this.frames) {
         if (frame.isValid()) {
            frame.remove();
         }
      }
   }

   UUID getId() {
      return this.id;
   }

   Location getOrigin() {
      return this.origin.clone();
   }

   BlockFace getFacing() {
      return this.facing;
   }

   int getColumns() {
      return this.columns;
   }

   int getRows() {
      return this.rows;
   }

   String getSource() {
      return this.source;
   }

   List<ItemFrame> getFrames() {
      return Collections.unmodifiableList(this.frames);
   }

   List<UUID> getFrameIds() {
      List<UUID> ids = new ArrayList<>(this.frames.size());
      for (ItemFrame frame : this.frames) {
         if (frame.isValid()) {
            ids.add(frame.getUniqueId());
         }
      }
      return ids;
   }
}
package com.rong.picturewall.spigot;

import org.bukkit.entity.ItemFrame;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

final class PictureWallLinkerListener implements Listener {
   private final PictureWallPlugin plugin;

   PictureWallLinkerListener(PictureWallPlugin plugin) {
      this.plugin = plugin;
   }

   @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
   public void onInteractEntity(PlayerInteractEntityEvent event) {
      if (!(event.getRightClicked() instanceof ItemFrame frame)) {
         return;
      }
      ItemStack hand = event.getPlayer().getInventory().getItem(event.getHand());
      if (!this.plugin.items().isLinker(hand)) {
         return;
      }
      event.setCancelled(true);
      this.plugin.toggleFrameSelection(event.getPlayer(), frame);
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent event) {
      this.plugin.clearSelection(event.getPlayer().getUniqueId());
   }
}

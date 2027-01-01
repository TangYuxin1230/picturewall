package com.rong.picturewall.spigot;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

final class PictureWallCommand implements CommandExecutor {
   private final PictureWallPlugin plugin;

   PictureWallCommand(PictureWallPlugin plugin) {
      this.plugin = plugin;
   }

   @Override
   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (!(sender instanceof Player player)) {
         sender.sendMessage("§cPictureWall commands can only be used by players");
         return true;
      }
      if (args.length == 0) {
         player.sendMessage("§e/picturewall set <url> [columns] [rows]");
         player.sendMessage("§e/picturewall give <frame|linker>");
         player.sendMessage("§e/picturewall remove");
         player.sendMessage("§e/picturewall list");
         player.sendMessage("§e/picturewall reload");
         return true;
      }
      switch (args[0].toLowerCase()) {
         case "set" -> this.handleSet(player, args);
         case "give" -> this.handleGive(player, args);
         case "remove", "delete" -> this.plugin.removeDisplayAt(player);
         case "list" -> {
            var displays = this.plugin.getDisplays();
            player.sendMessage("§eActive PictureWall displays: §f" + displays.size());
            for (PictureDisplay display : displays.values()) {
               player.sendMessage("§7- " + display.getColumns() + "x" + display.getRows() + " " + display.getSource());
            }
         }
         case "reload" -> {
            if (!player.hasPermission("picturewall.admin")) {
               player.sendMessage("§cYou do not have permission to reload PictureWall");
               return true;
            }
            this.plugin.reloadAll();
            player.sendMessage("§aPictureWall configuration reloaded");
         }
         default -> player.sendMessage("§cUnknown subcommand. Usage: /picturewall <set|give|remove|list|reload>");
      }
      return true;
   }

   private void handleGive(Player player, String[] args) {
      if (!player.hasPermission("picturewall.admin")) {
         player.sendMessage("§cYou do not have permission to receive PictureWall items");
         return;
      }
      String kind = args.length >= 2 ? args[1].toLowerCase() : "";
      switch (kind) {
         case "frame" -> this.give(player, this.plugin.items().frame());
         case "linker" -> this.give(player, this.plugin.items().linker());
         default -> player.sendMessage("§cUsage: /picturewall give <frame|linker>");
      }
   }

   private void give(Player player, org.bukkit.inventory.ItemStack stack) {
      for (org.bukkit.inventory.ItemStack leftover : player.getInventory().addItem(stack).values()) {
         player.getWorld().dropItemNaturally(player.getLocation(), leftover);
      }
      player.sendMessage("§aGave you " + stack.getItemMeta().getDisplayName());
   }

   private void handleSet(Player player, String[] args) {
      if (args.length < 2) {
         player.sendMessage("§cUsage: /picturewall set <url> [columns] [rows]");
         return;
      }
      String source = args[1];
      int columns = 0;
      int rows = 0;
      if (args.length >= 3) {
         try {
            columns = Integer.parseInt(args[2]);
         } catch (NumberFormatException exception) {
            player.sendMessage("§cColumns must be a number");
            return;
         }
      }
      if (args.length >= 4) {
         try {
            rows = Integer.parseInt(args[3]);
         } catch (NumberFormatException exception) {
            player.sendMessage("§cRows must be a number");
            return;
         }
      }
      this.plugin.setDisplay(player, source, columns, rows);
   }
}
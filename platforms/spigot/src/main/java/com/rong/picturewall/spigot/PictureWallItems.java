package com.rong.picturewall.spigot;

import java.util.List;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Creates and identifies the vanilla items the plugin uses in place of the mod's custom items.
 * Spigot servers keep the vanilla registry, so the plugin marks plain item frames and brushes instead.
 */
final class PictureWallItems {
   static final String TYPE_FRAME = "frame";
   static final String TYPE_LINKER = "linker";
   private final NamespacedKey typeKey;

   PictureWallItems(Plugin plugin) {
      this.typeKey = new NamespacedKey(plugin, "item_type");
   }

   ItemStack frame() {
      return this.create(
         Material.ITEM_FRAME,
         TYPE_FRAME,
         "§6Picture Wall 展示框",
         List.of("§7Place it on a wall, then run §f/picturewall set <url>", "§7Adjacent frames form one picture")
      );
   }

   ItemStack linker() {
      return this.create(
         Material.BRUSH,
         TYPE_LINKER,
         "§6Picture Wall 连接器",
         List.of("§7Right-click item frames to select them", "§7Then run §f/picturewall set <url>")
      );
   }

   private ItemStack create(Material material, String type, String name, List<String> lore) {
      ItemStack stack = new ItemStack(material);
      ItemMeta meta = stack.getItemMeta();
      if (meta != null) {
         meta.setDisplayName(name);
         meta.setLore(lore);
         PersistentDataContainer container = meta.getPersistentDataContainer();
         container.set(this.typeKey, PersistentDataType.STRING, type);
         stack.setItemMeta(meta);
      }
      return stack;
   }

   String typeOf(ItemStack stack) {
      if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) {
         return null;
      }
      ItemMeta meta = stack.getItemMeta();
      return meta == null ? null : meta.getPersistentDataContainer().get(this.typeKey, PersistentDataType.STRING);
   }

   boolean isLinker(ItemStack stack) {
      return stack != null && stack.getType() == Material.BRUSH && TYPE_LINKER.equals(this.typeOf(stack));
   }

   boolean isFrameItem(ItemStack stack) {
      return stack != null && stack.getType() == Material.ITEM_FRAME && TYPE_FRAME.equals(this.typeOf(stack));
   }
}

package com.rong.picturewall.spigot;

import org.bukkit.entity.Player;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;

final class StaticMapRenderer extends MapRenderer {
   private final byte[] pixels;

   StaticMapRenderer(byte[] pixels) {
      super(false);
      this.pixels = pixels;
   }

   @Override
   public void render(MapView map, MapCanvas canvas, Player player) {
      for (int y = 0; y < 128; y++) {
         int offset = y * 128;
         for (int x = 0; x < 128; x++) {
            canvas.setPixel(x, y, this.pixels[offset + x]);
         }
      }
   }
}
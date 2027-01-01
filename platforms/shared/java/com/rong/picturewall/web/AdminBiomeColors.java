package com.rong.picturewall.web;

import java.util.HashMap;
import java.util.Map;

/** Seed-map style biome colors (similar to the palettes used by online seed map viewers). */
public final class AdminBiomeColors {
  private static final int FALLBACK = 0x5B6E52;
  private static final Map<String, Integer> COLORS = new HashMap<>();

  static {
    put("ocean", 0x1F3E8C);
    put("deep_ocean", 0x13296B);
    put("cold_ocean", 0x2A4FA0);
    put("deep_cold_ocean", 0x1B3A80);
    put("frozen_ocean", 0x4A6FB8);
    put("deep_frozen_ocean", 0x35568F);
    put("lukewarm_ocean", 0x2E6BA8);
    put("deep_lukewarm_ocean", 0x21538A);
    put("warm_ocean", 0x3A7EBF);
    put("river", 0x3F76E4);
    put("frozen_river", 0x6E8FD0);
    put("plains", 0x8DB360);
    put("sunflower_plains", 0xB5DB88);
    put("meadow", 0x9CBB6B);
    put("snowy_plains", 0xE6F0F5);
    put("ice_spikes", 0xCFE3F0);
    put("snowy_beach", 0xE0E9EC);
    put("beach", 0xFADE55);
    put("desert", 0xFA9418);
    put("badlands", 0xD94515);
    put("eroded_badlands", 0xC9651F);
    put("wooded_badlands", 0xB35B26);
    put("forest", 0x056621);
    put("flower_forest", 0x2D8E47);
    put("birch_forest", 0x307444);
    put("old_growth_birch_forest", 0x3D7F52);
    put("dark_forest", 0x40511A);
    put("taiga", 0x0B6659);
    put("old_growth_pine_taiga", 0x2E6B5E);
    put("old_growth_spruce_taiga", 0x33584A);
    put("snowy_taiga", 0x33807A);
    put("grove", 0xA5C1C4);
    put("snowy_slopes", 0xB5C7CE);
    put("jagged_peaks", 0xC9D4DA);
    put("frozen_peaks", 0xC0D6E4);
    put("stony_peaks", 0x8A8D8A);
    put("stony_shore", 0x7C8084);
    put("windswept_gravelly_hills", 0x8A8F84);
    put("windswept_hills", 0x6C7B5A);
    put("windswept_forest", 0x577045);
    put("windswept_savanna", 0x9C8C55);
    put("jungle", 0x537B09);
    put("sparse_jungle", 0x628B1C);
    put("bamboo_jungle", 0x768E14);
    put("savanna", 0xBDB25F);
    put("savanna_plateau", 0xA6A04E);
    put("swamp", 0x2E6B4F);
    put("mangrove_swamp", 0x4E7A50);
    put("cherry_grove", 0xE9A7C6);
    put("pale_garden", 0x6E7B78);
    put("lush_caves", 0x4C7A3A);
    put("dripstone_caves", 0x8A7A66);
    put("deep_dark", 0x1E2A2A);
    put("the_void", 0x101014);
    put("the_end", 0xDBDE9B);
    put("end_highlands", 0xD7D69B);
    put("end_midlands", 0xCFCD96);
    put("small_end_islands", 0xBCBF8B);
    put("end_barrens", 0xA8AB7A);
    put("nether_wastes", 0x6E3A3A);
    put("crimson_forest", 0x8A2E3A);
    put("warped_forest", 0x2E6A66);
    put("soul_sand_valley", 0x5B4636);
    put("basalt_deltas", 0x4A4A52);
  }

  private AdminBiomeColors() {
  }

  private static void put(String name, int color) {
    COLORS.put(name, color);
  }

  public static int colorFor(String biomeId) {
    if (biomeId == null || biomeId.isEmpty()) {
      return FALLBACK;
    }
    String name = biomeId.toLowerCase();
    int separator = Math.max(name.indexOf(':'), name.indexOf('/'));
    if (separator >= 0) {
      name = name.substring(separator + 1);
    }
    Integer exact = COLORS.get(name);
    if (exact != null) {
      return exact;
    }
    if (name.contains("ocean")) {
      return name.contains("deep") ? 0x1B3A80 : 0x2A4FA0;
    }
    if (name.contains("river")) {
      return 0x3F76E4;
    }
    if (name.contains("frozen") || name.contains("snow") || name.contains("ice")) {
      return 0xDCE9F2;
    }
    if (name.contains("desert") || name.contains("badlands")) {
      return 0xE08A22;
    }
    if (name.contains("jungle")) {
      return 0x537B09;
    }
    if (name.contains("swamp")) {
      return 0x2E6B4F;
    }
    if (name.contains("taiga")) {
      return 0x0B6659;
    }
    if (name.contains("forest") || name.contains("grove")) {
      return 0x307444;
    }
    if (name.contains("savanna")) {
      return 0xBDB25F;
    }
    if (name.contains("beach") || name.contains("shore")) {
      return 0xF2DE8C;
    }
    if (name.contains("peak") || name.contains("slope") || name.contains("hill") || name.contains("stony")) {
      return 0x9AA0A0;
    }
    if (name.contains("crimson")) {
      return 0x8A2E3A;
    }
    if (name.contains("warped")) {
      return 0x2E6A66;
    }
    if (name.contains("nether") || name.contains("soul") || name.contains("basalt")) {
      return 0x5B4038;
    }
    if (name.contains("end")) {
      return 0xCFCD96;
    }
    if (name.contains("cave") || name.contains("deep_dark")) {
      return 0x3A4A3A;
    }
    if (name.contains("plains") || name.contains("meadow")) {
      return 0x8DB360;
    }
    return FALLBACK;
  }
}

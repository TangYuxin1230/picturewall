package com.rong.picturewall.web;

import java.util.HashMap;
import java.util.Map;

/** Fallback block colors for platforms without access to Minecraft map colors. */
public final class AdminBlockColors {
  private static final int FALLBACK = 0x6E7078;
  private static final Map<String, Integer> EXACT = new HashMap<>();

  static {
    put("grass_block", 0x7FB238);
    put("short_grass", 0x7FB238);
    put("grass", 0x7FB238);
    put("tall_grass", 0x7FB238);
    put("fern", 0x6DA83B);
    put("large_fern", 0x6DA83B);
    put("moss_block", 0x6A9B3A);
    put("moss_carpet", 0x6A9B3A);
    put("dirt", 0x976D4D);
    put("coarse_dirt", 0x8B6545);
    put("rooted_dirt", 0x906A4B);
    put("podzol", 0x7A5A34);
    put("mud", 0x3C3A40);
    put("mycelium", 0x6F6265);
    put("farmland", 0x6C4A2E);
    put("dirt_path", 0x9A7F4E);
    put("stone", 0x7D7D7D);
    put("cobblestone", 0x7A7A7A);
    put("mossy_cobblestone", 0x67735A);
    put("deepslate", 0x4F4F55);
    put("cobbled_deepslate", 0x4A4A50);
    put("andesite", 0x868686);
    put("diorite", 0xBFBFBF);
    put("granite", 0x9A6B5B);
    put("gravel", 0x84868A);
    put("sand", 0xF0E2A0);
    put("sandstone", 0xE0D3A0);
    put("red_sand", 0xD3872F);
    put("clay", 0xA0A6B4);
    put("water", 0x3F76E4);
    put("lava", 0xD45A12);
    put("ice", 0x9BBFF4);
    put("packed_ice", 0x8DB4F0);
    put("blue_ice", 0x74A3F0);
    put("snow", 0xF4FAFF);
    put("snow_block", 0xF4FAFF);
    put("powder_snow", 0xEAF2F7);
    put("oak_leaves", 0x4F8F2A);
    put("spruce_leaves", 0x3B6C44);
    put("birch_leaves", 0x6FA03F);
    put("jungle_leaves", 0x43A02C);
    put("acacia_leaves", 0x6E8F30);
    put("dark_oak_leaves", 0x3A6A22);
    put("mangrove_leaves", 0x4C8C2E);
    put("cherry_leaves", 0xE9A7C6);
    put("azalea_leaves", 0x5C8A3A);
    put("oak_log", 0x6E5A3A);
    put("spruce_log", 0x4A3A28);
    put("birch_log", 0xD5D0C5);
    put("jungle_log", 0x5A4A2A);
    put("acacia_log", 0x6B6250);
    put("dark_oak_log", 0x40331E);
    put("oak_planks", 0xA2834F);
    put("spruce_planks", 0x7A5A34);
    put("birch_planks", 0xC8B77E);
    put("jungle_planks", 0xA57A55);
    put("acacia_planks", 0xA85A32);
    put("dark_oak_planks", 0x4B3418);
    put("obsidian", 0x2B2136);
    put("netherrack", 0x7A3B3B);
    put("nether_bricks", 0x3A1A1C);
    put("soul_sand", 0x5B4636);
    put("soul_soil", 0x4A3A2E);
    put("basalt", 0x4A4A52);
    put("blackstone", 0x2B272E);
    put("glowstone", 0xD8C173);
    put("end_stone", 0xDBDE9B);
    put("end_stone_bricks", 0xD8DB96);
    put("purpur_block", 0xA87CA8);
    put("sculk", 0x0D1E1E);
    put("terracotta", 0x9A5A3A);
    put("white_wool", 0xE9ECEC);
    put("orange_wool", 0xF07613);
    put("magenta_wool", 0xBD44B3);
    put("light_blue_wool", 0x3AAFD9);
    put("yellow_wool", 0xF8C627);
    put("lime_wool", 0x70B919);
    put("pink_wool", 0xED8DAC);
    put("gray_wool", 0x3E4447);
    put("light_gray_wool", 0x8E8E86);
    put("cyan_wool", 0x158991);
    put("purple_wool", 0x792AAC);
    put("blue_wool", 0x35399D);
    put("brown_wool", 0x724728);
    put("green_wool", 0x546D1B);
    put("red_wool", 0xA12722);
    put("black_wool", 0x141519);
  }

  private AdminBlockColors() {
  }

  private static void put(String name, int color) {
    EXACT.put(name, color);
  }

  public static int colorFor(String blockName) {
    if (blockName == null || blockName.isEmpty()) {
      return FALLBACK;
    }
    String name = blockName.toLowerCase();
    int separator = Math.max(name.indexOf(':'), name.indexOf('/'));
    if (separator >= 0) {
      name = name.substring(separator + 1);
    }
    Integer exact = EXACT.get(name);
    if (exact != null) {
      return exact;
    }
    if (name.contains("water") || name.contains("kelp") || name.contains("seagrass")) {
      return 0x3F76E4;
    }
    if (name.contains("lava") || name.contains("magma") || name.contains("fire") || name.contains("shroomlight")) {
      return 0xD45A12;
    }
    if (name.contains("leaves") || name.contains("moss") || name.contains("grass") || name.contains("vine")
        || name.contains("azalea") || name.contains("lily") || name.contains("bamboo") || name.contains("cactus")) {
      return 0x5C8F35;
    }
    if (name.contains("snow") || name.contains("powder_snow")) {
      return 0xF4FAFF;
    }
    if (name.contains("ice")) {
      return 0x9BBFF4;
    }
    if (name.contains("sand")) {
      return 0xE6D9A2;
    }
    if (name.contains("dirt") || name.contains("podzol") || name.contains("mud") || name.contains("farmland")
        || name.contains("path")) {
      return 0x8C6747;
    }
    if (name.contains("nether") || name.contains("crimson") || name.contains("warped")) {
      return 0x6E3A3A;
    }
    if (name.contains("deepslate") || name.contains("blackstone") || name.contains("basalt")) {
      return 0x4A4A52;
    }
    if (name.contains("terracotta") || name.contains("concrete") || name.contains("wool") || name.contains("glass")
        || name.contains("carpet")) {
      return 0x9C8A7A;
    }
    if (name.contains("log") || name.contains("wood") || name.contains("planks") || name.contains("stem")
        || name.contains("hyphae")) {
      return 0x7A5A38;
    }
    if (name.contains("stone") || name.contains("cobble") || name.contains("andesite") || name.contains("diorite")
        || name.contains("granite") || name.contains("tuff") || name.contains("ore") || name.contains("brick")) {
      return 0x808080;
    }
    if (name.contains("copper")) {
      return 0xB05B3E;
    }
    if (name.contains("iron") || name.contains("anvil") || name.contains("cauldron")) {
      return 0xA8A8A8;
    }
    if (name.contains("gold")) {
      return 0xD6B24A;
    }
    return FALLBACK;
  }
}

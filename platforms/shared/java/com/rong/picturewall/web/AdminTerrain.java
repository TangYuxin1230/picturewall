package com.rong.picturewall.web;

import java.util.Base64;

/** Top-down height/color samples used by the 2D map to render terrain. */
public final class AdminTerrain {
  public static final int UNKNOWN_HEIGHT = -32768;
  public static final int DEFAULT_RESOLUTION = 80;
  public static final int MIN_RESOLUTION = 8;
  public static final int MAX_RESOLUTION = 128;
  public static final int MAX_SPAN = 4096;

  private final String world;
  private final int originX;
  private final int originZ;
  private final int step;
  private final int columns;
  private final int rows;
  private final int[] heights;
  private final int[] colors;

  public AdminTerrain(
      String world,
      int originX,
      int originZ,
      int step,
      int columns,
      int rows,
      int[] heights,
      int[] colors
  ) {
    this.world = world == null ? "" : world;
    this.originX = originX;
    this.originZ = originZ;
    this.step = Math.max(1, step);
    this.columns = Math.max(0, columns);
    this.rows = Math.max(0, rows);
    this.heights = heights == null ? new int[0] : heights;
    this.colors = colors == null ? new int[0] : colors;
  }

  public static int clampResolution(int resolution) {
    if (resolution <= 0) {
      return DEFAULT_RESOLUTION;
    }
    return Math.max(MIN_RESOLUTION, Math.min(MAX_RESOLUTION, resolution));
  }

  public static int stepFor(int spanX, int spanZ, int resolution) {
    int widest = Math.max(1, Math.max(spanX, spanZ));
    int cells = clampResolution(resolution);
    return Math.max(1, (widest + cells - 1) / cells);
  }

  public static int cellsFor(int span, int step) {
    int size = Math.max(1, step);
    return Math.max(1, (Math.max(1, span) + size - 1) / size);
  }

  public static int sampleCenter(int origin, int index, int step) {
    return origin + index * step + step / 2;
  }

  public String toJson() {
    int cells = this.columns * this.rows;
    byte[] heightBytes = new byte[cells * 2];
    byte[] colorBytes = new byte[cells * 3];
    for (int index = 0; index < cells; index++) {
      int height = index < this.heights.length ? this.heights[index] : UNKNOWN_HEIGHT;
      if (height > Short.MAX_VALUE || height < -32767) {
        height = UNKNOWN_HEIGHT;
      }
      heightBytes[index * 2] = (byte) (height & 0xFF);
      heightBytes[index * 2 + 1] = (byte) ((height >> 8) & 0xFF);
      int color = index < this.colors.length ? this.colors[index] : -1;
      if (height == UNKNOWN_HEIGHT) {
        color = 0;
      } else if (color <= 0) {
        color = 0x6E7078;
      }
      colorBytes[index * 3] = (byte) ((color >> 16) & 0xFF);
      colorBytes[index * 3 + 1] = (byte) ((color >> 8) & 0xFF);
      colorBytes[index * 3 + 2] = (byte) (color & 0xFF);
    }
    StringBuilder builder = new StringBuilder(256 + cells * 2);
    builder.append("{\"ok\":true");
    builder.append(",\"world\":").append(AdminWebServer.quote(this.world));
    builder.append(",\"originX\":").append(this.originX);
    builder.append(",\"originZ\":").append(this.originZ);
    builder.append(",\"step\":").append(this.step);
    builder.append(",\"columns\":").append(this.columns);
    builder.append(",\"rows\":").append(this.rows);
    builder.append(",\"heights\":").append(AdminWebServer.quote(Base64.getEncoder().encodeToString(heightBytes)));
    builder.append(",\"colors\":").append(AdminWebServer.quote(Base64.getEncoder().encodeToString(colorBytes)));
    builder.append('}');
    return builder.toString();
  }
}

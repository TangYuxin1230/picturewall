package com.rong.picturewall.web;

import java.util.List;
import java.util.Locale;

public final class AdminLayout {
  private AdminLayout() {
  }

  public static Grid compute(String facing, List<int[]> positions) {
    String normalizedFacing = facing == null ? "" : facing.toLowerCase(Locale.ROOT);
    if (positions == null || positions.isEmpty()) {
      return new Grid(normalizedFacing, 1, 1, "0", -1);
    }
    int minX = Integer.MAX_VALUE;
    int maxX = Integer.MIN_VALUE;
    int minY = Integer.MAX_VALUE;
    int maxY = Integer.MIN_VALUE;
    int minZ = Integer.MAX_VALUE;
    int maxZ = Integer.MIN_VALUE;
    for (int[] position : positions) {
      minX = Math.min(minX, position[0]);
      maxX = Math.max(maxX, position[0]);
      minY = Math.min(minY, position[1]);
      maxY = Math.max(maxY, position[1]);
      minZ = Math.min(minZ, position[2]);
      maxZ = Math.max(maxZ, position[2]);
    }
    boolean alongZ = "north".equals(normalizedFacing) || "south".equals(normalizedFacing);
    int columns = Math.max(1, alongZ ? maxX - minX + 1 : maxZ - minZ + 1);
    int rows = Math.max(1, maxY - minY + 1);
    long area = (long)columns * rows;
    if (area > 65536L) {
      // Guard against pathological sparse layouts; keep the mask bounded.
      columns = Math.min(columns, 256);
      rows = Math.min(rows, 256);
    }
    char[] cells = new char[columns * rows];
    java.util.Arrays.fill(cells, '0');
    int anchorIndex = -1;
    int anchorScore = Integer.MAX_VALUE;
    for (int index = 0; index < positions.size(); index++) {
      int[] position = positions.get(index);
      int column = switch (normalizedFacing) {
        case "north" -> maxX - position[0];
        case "south" -> position[0] - minX;
        case "east" -> maxZ - position[2];
        case "west" -> position[2] - minZ;
        default -> position[0] - minX;
      };
      int row = maxY - position[1];
      if (column < 0 || column >= columns || row < 0 || row >= rows) {
        continue;
      }
      int cellIndex = row * columns + column;
      cells[cellIndex] = '1';
      if (cellIndex < anchorScore) {
        anchorScore = cellIndex;
        anchorIndex = index;
      }
    }
    return new Grid(normalizedFacing, columns, rows, new String(cells), anchorIndex);
  }

  public static final class Grid {
    public final String facing;
    public final int columns;
    public final int rows;
    public final String cells;
    public final int anchorIndex;

    Grid(String facing, int columns, int rows, String cells, int anchorIndex) {
      this.facing = facing;
      this.columns = columns;
      this.rows = rows;
      this.cells = cells;
      this.anchorIndex = anchorIndex;
    }
  }
}

package com.rong.picturewall.web;

public final class AdminDisplay {
  public final String id;
  public final String kind;
  public final String world;
  public final int x;
  public final int y;
  public final int z;
  public final String source;
  public final int cropLeft;
  public final int cropTop;
  public final int cropRight;
  public final int cropBottom;
  public final int columns;
  public final int rows;
  public final int frameCount;
  public final String group;
  public final String facing;
  public final String cells;

  public AdminDisplay(
      String id,
      String kind,
      String world,
      int x,
      int y,
      int z,
      String source,
      int cropLeft,
      int cropTop,
      int cropRight,
      int cropBottom,
      int columns,
      int rows,
      int frameCount,
      String group
  ) {
    this(id, kind, world, x, y, z, source, cropLeft, cropTop, cropRight, cropBottom, columns, rows, frameCount, group, "", "");
  }

  public AdminDisplay(
      String id,
      String kind,
      String world,
      int x,
      int y,
      int z,
      String source,
      int cropLeft,
      int cropTop,
      int cropRight,
      int cropBottom,
      int columns,
      int rows,
      int frameCount,
      String group,
      String facing,
      String cells
  ) {
    this.id = id;
    this.kind = kind;
    this.world = world;
    this.x = x;
    this.y = y;
    this.z = z;
    this.source = source == null ? "" : source;
    this.cropLeft = cropLeft;
    this.cropTop = cropTop;
    this.cropRight = cropRight;
    this.cropBottom = cropBottom;
    this.columns = columns;
    this.rows = rows;
    this.frameCount = frameCount;
    this.group = group == null ? "" : group;
    this.facing = facing == null ? "" : facing;
    this.cells = cells == null ? "" : cells;
  }

  public boolean hasImage() {
    return !this.source.isEmpty();
  }
}

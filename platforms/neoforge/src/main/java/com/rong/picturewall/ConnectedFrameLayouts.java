package com.rong.picturewall;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

final class ConnectedFrameLayouts {
   private static final int MAX_COMPONENT_SIZE = 512;
   private static final Map<Level, ConnectedFrameLayouts.WorldCache> CACHES = new WeakHashMap<>();

   private ConnectedFrameLayouts() {
   }

   static synchronized ConnectedFrameLayouts.Layout get(Level world, BlockPos origin, String source, ImageCrop crop, Direction facing) {
      ConnectedFrameLayouts.WorldCache cache = CACHES.computeIfAbsent(world, ignored -> new ConnectedFrameLayouts.WorldCache());
      long timeBucket = world.getGameTime() / 10L;
      if (cache.timeBucket != timeBucket) {
         cache.layouts.clear();
         cache.timeBucket = timeBucket;
      }

      ConnectedFrameLayouts.CachedLayout cached = cache.layouts.get(origin);
      if (cached != null && cached.source.equals(source) && cached.crop.equals(crop) && cached.facing == facing) {
         return cached.layout;
      } else {
         ArrayDeque<BlockPos> queue = new ArrayDeque<>();
         HashSet<BlockPos> visited = new HashSet<>();
         ArrayList<BlockPos> component = new ArrayList<>();
         queue.add(origin.immutable());
         int minX = origin.getX();
         int maxX = minX;
         int minY = origin.getY();
         int maxY = minY;
         int minZ = origin.getZ();
         int maxZ = minZ;
         Direction[] neighbors = facing.getAxis() == Axis.Z
            ? new Direction[]{Direction.EAST, Direction.WEST, Direction.UP, Direction.DOWN}
            : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.UP, Direction.DOWN};

         while (!queue.isEmpty() && component.size() < 512) {
            BlockPos pos = queue.removeFirst();
            if (visited.add(pos) && matches(world, pos, source, crop, facing)) {
               component.add(pos);
               minX = Math.min(minX, pos.getX());
               maxX = Math.max(maxX, pos.getX());
               minY = Math.min(minY, pos.getY());
               maxY = Math.max(maxY, pos.getY());
               minZ = Math.min(minZ, pos.getZ());
               maxZ = Math.max(maxZ, pos.getZ());

               for (Direction direction : neighbors) {
                  BlockPos next = pos.relative(direction);
                  if (world.hasChunkAt(next) && !visited.contains(next)) {
                     queue.addLast(next.immutable());
                  }
               }
            }
         }

         if (queue.isEmpty() && !component.isEmpty()) {
            ConnectedFrameLayouts.Layout layout = new ConnectedFrameLayouts.Layout(minX, maxX, minY, maxY, minZ, maxZ, new HashSet<>(component));
            ConnectedFrameLayouts.CachedLayout entry = new ConnectedFrameLayouts.CachedLayout(source, crop, facing, layout);

            for (BlockPos pos : component) {
               cache.layouts.put(pos, entry);
            }

            return layout;
         } else {
            ConnectedFrameLayouts.Layout single = ConnectedFrameLayouts.Layout.single(origin);
            cache.layouts.put(origin.immutable(), new ConnectedFrameLayouts.CachedLayout(source, crop, facing, single));
            return single;
         }
      }
   }

   private static boolean matches(Level world, BlockPos pos, String source, ImageCrop crop, Direction facing) {
      BlockState state = world.getBlockState(pos);
      if (state.is(PictureWallMod.PICTURE_FRAME.get()) && state.getValue(PictureFrameBlock.FACING) == facing) {
         if (world.getBlockEntity(pos) instanceof PictureFrameBlockEntity frame && frame.getSource().equals(source) && frame.getCrop().equals(crop)) {
            return true;
         }

         return false;
      } else {
         return false;
      }
   }

   private static record CachedLayout(String source, ImageCrop crop, Direction facing, ConnectedFrameLayouts.Layout layout) {
   }

   static record Layout(int minX, int maxX, int minY, int maxY, int minZ, int maxZ, Set<BlockPos> members) {
      Layout(int minX, int maxX, int minY, int maxY, int minZ, int maxZ, Set<BlockPos> members) {
         members = Set.copyOf(members);
         this.minX = minX;
         this.maxX = maxX;
         this.minY = minY;
         this.maxY = maxY;
         this.minZ = minZ;
         this.maxZ = maxZ;
         this.members = members;
      }

      static ConnectedFrameLayouts.Layout single(BlockPos pos) {
         BlockPos immutablePos = pos.immutable();
         return new ConnectedFrameLayouts.Layout(
            immutablePos.getX(), immutablePos.getX(), immutablePos.getY(), immutablePos.getY(), immutablePos.getZ(), immutablePos.getZ(), Set.of(immutablePos)
         );
      }

      boolean contains(BlockPos pos) {
         return this.members.contains(pos);
      }

      int width(Direction facing) {
         return facing.getAxis() == Axis.Z ? this.maxX - this.minX + 1 : this.maxZ - this.minZ + 1;
      }

      int height() {
         return this.maxY - this.minY + 1;
      }

      int column(BlockPos pos, Direction facing) {
         return switch (facing) {
            case NORTH -> this.maxX - pos.getX();
            case SOUTH -> pos.getX() - this.minX;
            case EAST -> this.maxZ - pos.getZ();
            case WEST -> pos.getZ() - this.minZ;
            default -> 0;
         };
      }

      int row(BlockPos pos) {
         return this.maxY - pos.getY();
      }
   }

   private static final class WorldCache {
      private long timeBucket = Long.MIN_VALUE;
      private final Map<BlockPos, ConnectedFrameLayouts.CachedLayout> layouts = new HashMap<>();
   }
}

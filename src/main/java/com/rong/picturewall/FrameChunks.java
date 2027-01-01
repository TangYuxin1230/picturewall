package com.rong.picturewall;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.world.World;

final class FrameChunks {
	private FrameChunks() {
	}

	static boolean isLoaded(World world, BlockPos pos) {
		return world.getChunkManager().isChunkLoaded(
				ChunkSectionPos.getSectionCoord(pos.getX()),
				ChunkSectionPos.getSectionCoord(pos.getZ())
		);
	}
}

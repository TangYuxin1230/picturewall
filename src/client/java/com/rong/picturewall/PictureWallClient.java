package com.rong.picturewall;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactories;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;

public class PictureWallClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> PictureTextureCache.stopAnimations());
		CreativeTabGate.setCheck(() -> {
			MinecraftClient client = MinecraftClient.getInstance();
			return client.getNetworkHandler() == null || ClientPlayNetworking.canSend(SetImagePayload.ID);
		});
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> {
			if (client.player == null || ClientPlayNetworking.canSend(SetImagePayload.ID)) {
				return;
			}
			client.player.sendMessage(
					Text.translatable("picturewall.server_missing").formatted(Formatting.YELLOW), false);
		}));
		UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
			BlockPos pos = hit.getBlockPos();
			if (player.getStackInHand(hand).isOf(PictureWallMod.FRAME_LINKER)) {
				return ActionResult.PASS;
			}
			if (world.isClient && world.getBlockState(pos).isOf(PictureWallMod.PICTURE_FRAME)
					&& world.getBlockEntity(pos) instanceof PictureFrameBlockEntity frame) {
				net.minecraft.client.MinecraftClient.getInstance()
						.setScreen(new ImageSourceScreen(pos, frame.getSource(), frame.getCrop()));
				return ActionResult.SUCCESS;
			}
			return ActionResult.PASS;
		});
		BlockEntityRendererFactories.register(
				PictureWallMod.PICTURE_FRAME_ENTITY,
				PictureFrameBlockEntityRenderer::new
		);
	}
}

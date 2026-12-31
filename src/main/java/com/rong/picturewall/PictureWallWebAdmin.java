package com.rong.picturewall;

import com.rong.picturewall.web.AdminConfig;
import com.rong.picturewall.web.AdminDiscovery;
import com.rong.picturewall.web.AdminDisplay;
import com.rong.picturewall.web.AdminPanelSource;
import com.rong.picturewall.web.AdminSnapshot;
import com.rong.picturewall.web.AdminWebServer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.logging.Logger;

public final class PictureWallWebAdmin {
	private static final Logger WEB_LOG = Logger.getLogger("picturewall-web");
	private static final String VERSION = "1.8.2";
	private static final String PLATFORM = "Fabric";
	private static AdminWebServer webServer;
	private static AdminConfig config;
	private static MinecraftServer server;
	private static long startedAt;
	private static boolean discoveryPublished;

	private PictureWallWebAdmin() {
	}

	public static void register() {
		ServerLifecycleEvents.SERVER_STARTED.register(PictureWallWebAdmin::onServerStarted);
		ServerLifecycleEvents.SERVER_STOPPING.register(PictureWallWebAdmin::onServerStopping);
	}

	private static void onServerStarted(MinecraftServer startedServer) {
		server = startedServer;
		startedAt = System.currentTimeMillis();
		try {
			Path file = FabricLoader.getInstance().getConfigDir().resolve("picturewall-web.properties");
			config = AdminConfig.load(file, WEB_LOG);
			if (!config.enabled) {
				PictureWallMod.LOGGER.info("Picture Wall 管理面板已在配置中禁用");
				return;
			}
			webServer = new AdminWebServer(config.host, config.port, config.token, VERSION, new Source(), WEB_LOG);
			if (webServer.start()) {
				PictureWallMod.LOGGER.info(
						"Picture Wall 管理面板已启动: http://{}:{}（访问令牌位于 {}）",
						webServer.displayHost(),
						webServer.port(),
						config.filePath
				);
				if (startedServer.isSingleplayer()) {
					String worldName = startedServer.getSaveProperties().getLevelName();
					AdminDiscovery.publish(
							WEB_LOG,
							config,
							VERSION,
							PLATFORM,
							startedServer.getVersion(),
							worldName == null || worldName.isBlank() ? "Singleplayer World" : worldName,
							webServer.displayHost(),
							webServer.port(),
							config.token,
							FabricLoader.getInstance().getGameDir(),
							config.filePath
					);
					discoveryPublished = true;
				}
			} else {
				PictureWallMod.LOGGER.warn("Picture Wall 管理面板启动失败，请检查端口 {} 及其后续 10 个端口是否都被占用", config.port);
			}
		} catch (RuntimeException exception) {
			PictureWallMod.LOGGER.error("无法启动 Picture Wall 管理面板", exception);
		}
	}

	private static void onServerStopping(MinecraftServer stoppingServer) {
		if (webServer != null) {
			webServer.stop();
			webServer = null;
		}
		if (discoveryPublished) {
			AdminDiscovery.clear(WEB_LOG);
			discoveryPublished = false;
		}
		server = null;
	}

	private static PictureFrameBlockEntity findFrame(String id) {
		for (PictureFrameBlockEntity frame : PictureFrameBlockEntity.loadedFrames()) {
			if (frame.isRemoved() || !(frame.getWorld() instanceof ServerWorld level)) {
				continue;
			}
			if (level.getBlockEntity(frame.getPos()) != frame) {
				continue;
			}
			if (frameId(level, frame.getPos()).equals(id)) {
				return frame;
			}
		}
		return null;
	}

	private static String frameId(ServerWorld world, BlockPos pos) {
		return world.getRegistryKey().getValue() + ":" + pos.getX() + ":" + pos.getY() + ":" + pos.getZ();
	}

	private static <T> T callOnServer(Supplier<T> task) {
		MinecraftServer current = server;
		if (current == null) {
			throw new IllegalStateException("服务器尚未启动");
		}
		CompletableFuture<T> future = new CompletableFuture<>();
		current.execute(() -> {
			try {
				future.complete(task.get());
			} catch (Throwable error) {
				future.completeExceptionally(error);
			}
		});
		try {
			return future.get(8, TimeUnit.SECONDS);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("操作被中断", exception);
		} catch (TimeoutException exception) {
			throw new IllegalStateException("服务器响应超时", exception);
		} catch (ExecutionException exception) {
			Throwable cause = exception.getCause();
			String message = cause == null || cause.getMessage() == null ? "服务器内部错误" : cause.getMessage();
			throw new IllegalStateException(message, cause);
		}
	}

	private static final class Source implements AdminPanelSource {
		@Override
		public AdminSnapshot snapshot() {
			return callOnServer(() -> {
				MinecraftServer current = server;
				List<AdminDisplay> displays = new ArrayList<>();
				Set<String> groups = new HashSet<>();
				for (PictureFrameBlockEntity frame : PictureFrameBlockEntity.loadedFrames()) {
					if (frame.isRemoved() || !(frame.getWorld() instanceof ServerWorld level)) {
						continue;
					}
					if (level.getBlockEntity(frame.getPos()) != frame) {
						continue;
					}
					BlockPos pos = frame.getPos();
					String worldKey = level.getRegistryKey().getValue().toString();
					ImageCrop crop = frame.getCrop();
					String group = frame.getLinkGroup();
					if (!group.isEmpty()) {
						groups.add(group);
					}
					displays.add(new AdminDisplay(
							frameId(level, pos),
							"frame",
							worldKey,
							pos.getX(),
							pos.getY(),
							pos.getZ(),
							frame.getSource(),
							crop.left(),
							crop.top(),
							crop.right(),
							crop.bottom(),
							1,
							1,
							1,
							group
					));
				}
				displays.sort(Comparator.comparing((AdminDisplay display) -> display.world)
						.thenComparingInt(display -> display.x)
						.thenComparingInt(display -> display.y)
						.thenComparingInt(display -> display.z));
				List<String> players = new ArrayList<>();
				for (ServerPlayerEntity player : current.getPlayerManager().getPlayerList()) {
					players.add(player.getName().getString());
				}
				long uptime = Math.max(0, (System.currentTimeMillis() - startedAt) / 1000);
				String serverName = current.getSaveProperties().getLevelName();
				return new AdminSnapshot(
						serverName == null || serverName.isBlank() ? "Minecraft Server" : serverName,
						PLATFORM,
						VERSION,
						current.getVersion(),
						config.filePath,
						config.host,
						webServer != null ? webServer.port() : config.port,
						current.getPlayerManager().getCurrentPlayerCount(),
						current.getPlayerManager().getMaxPlayerCount(),
						displays.size(),
						groups.size(),
						uptime,
						false,
						players,
						displays
				);
			});
		}

		@Override
		public Result updateDisplay(String id, String source, int left, int top, int right, int bottom) {
			return callOnServer(() -> {
				boolean clearing = source == null || source.isEmpty();
				if (!clearing && !PictureFrameBlockEntity.isValidSource(source)) {
					return Result.error("图片来源无效：仅支持 HTTP(S) 网址或已导入的 local: 文件");
				}
				ImageCrop crop = clearing ? ImageCrop.NONE : new ImageCrop(left, top, right, bottom);
				if (!clearing && !crop.isValid()) {
					return Result.error("裁剪参数无效：每个值需在 0-99 之间，且左右、上下之和小于 100");
				}
				PictureFrameBlockEntity target = findFrame(id);
				if (target == null) {
					return Result.error("找不到该画框，可能已被移除或所在区块未加载");
				}
				if (!target.getLinkGroup().isEmpty()) {
					List<PictureFrameBlockEntity> linked = FrameConnections.collectLinkedFrames((ServerWorld) target.getWorld(), target);
					for (PictureFrameBlockEntity frame : linked) {
						frame.setImage(source, crop);
					}
					return Result.ok(clearing ? "已清空 " + linked.size() + " 个联动画框的画面" : "已同步 " + linked.size() + " 个联动画框");
				}
				target.setImage(source, crop);
				return Result.ok(clearing ? "已清空画面" : "画面已保存");
			});
		}

		@Override
		public Result removeDisplay(String id) {
			Result result = this.updateDisplay(id, "", 0, 0, 0, 0);
			if (result.ok) {
				return Result.ok("已清空画面（画框方块保留）");
			}
			return result;
		}

		@Override
		public Result reload() {
			return Result.error("Fabric 版请修改 config/picturewall-web.properties 后重启服务器生效");
		}
	}
}

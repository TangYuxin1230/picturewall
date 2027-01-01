package com.rong.picturewall;

import com.rong.picturewall.web.AdminBeacon;
import com.rong.picturewall.web.AdminConfig;
import com.rong.picturewall.web.AdminConfigView;
import com.rong.picturewall.web.AdminDiscovery;
import com.rong.picturewall.web.AdminDisplay;
import com.rong.picturewall.web.AdminLayout;
import com.rong.picturewall.web.AdminPanelSource;
import com.rong.picturewall.web.AdminSnapshot;
import com.rong.picturewall.web.AdminTerrain;
import com.rong.picturewall.web.AdminWebServer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.block.MapColor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.Heightmap;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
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
	private static final String VERSION = "1.8.7";
	private static final String PLATFORM = "Fabric";
	private static volatile AdminWebServer webServer;
	private static volatile AdminConfig config;
	private static volatile MinecraftServer server;
	private static long startedAt;
	private static volatile boolean discoveryPublished;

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
			startWebPanel();
		} catch (RuntimeException exception) {
			PictureWallMod.LOGGER.error("无法启动 Picture Wall 管理面板", exception);
		}
	}

	private static synchronized boolean startWebPanel() {
		MinecraftServer current = server;
		AdminConfig currentConfig = config;
		if (current == null || currentConfig == null) {
			return false;
		}
		AdminWebServer created = new AdminWebServer(
				currentConfig.host,
				currentConfig.port,
				currentConfig.token,
				VERSION,
				new Source(),
				WEB_LOG
		);
		if (!created.start()) {
			webServer = null;
			PictureWallMod.LOGGER.warn("Picture Wall 管理面板启动失败，请检查端口 {} 及其后续 10 个端口是否都被占用", currentConfig.port);
			return false;
		}
		webServer = created;
		PictureWallMod.LOGGER.info(
				"Picture Wall 管理面板已启动: http://{}:{}（访问令牌位于 {}）",
				created.displayHost(),
				created.port(),
				currentConfig.filePath
		);
		publishDiscovery(current);
		AdminBeacon.start(
				WEB_LOG,
				AdminBeacon.payload(
						VERSION,
						PLATFORM,
						current.getVersion(),
						current.getSaveProperties().getLevelName(),
						created.port(),
						current.isSingleplayer()
				)
		);
		return true;
	}

	private static void publishDiscovery(MinecraftServer current) {
		AdminWebServer active = webServer;
		AdminConfig currentConfig = config;
		if (active == null || currentConfig == null || current == null || !current.isSingleplayer()) {
			return;
		}
		String worldName = current.getSaveProperties().getLevelName();
		AdminDiscovery.publish(
				WEB_LOG,
				currentConfig,
				VERSION,
				PLATFORM,
				current.getVersion(),
				worldName == null || worldName.isBlank() ? "Singleplayer World" : worldName,
				active.displayHost(),
				active.port(),
				currentConfig.token,
				FabricLoader.getInstance().getGameDir(),
				currentConfig.filePath
		);
		discoveryPublished = true;
	}

	private static synchronized void stopWebPanel(boolean clearDiscovery) {
		AdminBeacon.stop();
		if (webServer != null) {
			webServer.stop();
			webServer = null;
		}
		if (clearDiscovery && discoveryPublished) {
			AdminDiscovery.clear(WEB_LOG);
			discoveryPublished = false;
		}
	}

	private static synchronized void restartWebPanel() {
		if (webServer != null) {
			webServer.stop();
			webServer = null;
		}
		AdminConfig currentConfig = config;
		MinecraftServer current = server;
		if (currentConfig == null || current == null) {
			return;
		}
		if (!currentConfig.enabled) {
			if (discoveryPublished) {
				AdminDiscovery.clear(WEB_LOG);
				discoveryPublished = false;
			}
			PictureWallMod.LOGGER.info("Picture Wall 管理面板已在配置中禁用");
			return;
		}
		if (!startWebPanel() && discoveryPublished) {
			AdminDiscovery.clear(WEB_LOG);
			discoveryPublished = false;
		}
	}

	private static void scheduleWebPanelRestart() {
		CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS).execute(PictureWallWebAdmin::restartWebPanel);
	}

	private static void onServerStopping(MinecraftServer stoppingServer) {
		stopWebPanel(true);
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

	private static final int MAX_LAYOUT_FRAMES = 512;

	private static List<PictureFrameBlockEntity> collectLayoutFrames(
			ServerWorld world,
			PictureFrameBlockEntity start,
			Set<PictureFrameBlockEntity> visited
	) {
		String source = start.getSource();
		String group = start.getLinkGroup();
		if (source.isEmpty() && group.isEmpty()) {
			if (visited != null) {
				visited.add(start);
			}
			return List.of(start);
		}
		BlockPos origin = start.getPos().toImmutable();
		BlockState originState = world.getBlockState(origin);
		if (!originState.isOf(PictureWallMod.PICTURE_FRAME)) {
			if (visited != null) {
				visited.add(start);
			}
			return List.of(start);
		}
		Direction facing = originState.get(PictureFrameBlock.FACING);
		ImageCrop crop = start.getCrop();
		boolean matchLinkGroup = source.isEmpty();
		Direction[] neighbors = facing.getAxis() == Direction.Axis.Z
				? new Direction[]{Direction.EAST, Direction.WEST, Direction.UP, Direction.DOWN}
				: new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.UP, Direction.DOWN};
		ArrayDeque<BlockPos> queue = new ArrayDeque<>();
		Set<BlockPos> seen = new HashSet<>();
		List<PictureFrameBlockEntity> members = new ArrayList<>();
		queue.add(origin);
		while (!queue.isEmpty() && members.size() < MAX_LAYOUT_FRAMES) {
			BlockPos pos = queue.removeFirst();
			if (!seen.add(pos) || !FrameChunks.isLoaded(world, pos)) {
				continue;
			}
			BlockState state = world.getBlockState(pos);
			if (!state.isOf(PictureWallMod.PICTURE_FRAME) || state.get(PictureFrameBlock.FACING) != facing) {
				continue;
			}
			if (!(world.getBlockEntity(pos) instanceof PictureFrameBlockEntity frame) || frame.isRemoved()) {
				continue;
			}
			if (!frame.getSource().equals(source) || !frame.getCrop().equals(crop)) {
				continue;
			}
			if (matchLinkGroup && !frame.getLinkGroup().equals(group)) {
				continue;
			}
			members.add(frame);
			for (Direction direction : neighbors) {
				BlockPos next = pos.offset(direction);
				if (!seen.contains(next) && FrameChunks.isLoaded(world, next)) {
					queue.addLast(next.toImmutable());
				}
			}
		}
		if (!queue.isEmpty() || members.isEmpty()) {
			if (visited != null) {
				visited.add(start);
			}
			return List.of(start);
		}
		if (visited != null) {
			visited.addAll(members);
		}
		return members;
	}

	private static AdminDisplay displayForGroup(
			ServerWorld world,
			String worldKey,
			List<PictureFrameBlockEntity> members
	) {
		PictureFrameBlockEntity first = members.get(0);
		Direction facing = world.getBlockState(first.getPos()).get(PictureFrameBlock.FACING);
		List<int[]> coordinates = new ArrayList<>(members.size());
		for (PictureFrameBlockEntity member : members) {
			BlockPos pos = member.getPos();
			coordinates.add(new int[]{pos.getX(), pos.getY(), pos.getZ()});
		}
		AdminLayout.Grid grid = AdminLayout.compute(facing.getName(), coordinates);
		int anchorIndex = grid.anchorIndex >= 0 && grid.anchorIndex < members.size() ? grid.anchorIndex : 0;
		BlockPos anchorPos = members.get(anchorIndex).getPos();
		ImageCrop crop = first.getCrop();
		String commonGroup = first.getLinkGroup();
		if (!commonGroup.isEmpty()) {
			for (PictureFrameBlockEntity member : members) {
				if (!commonGroup.equals(member.getLinkGroup())) {
					commonGroup = "";
					break;
				}
			}
		}
		return new AdminDisplay(
				frameId(world, anchorPos),
				"frame",
				worldKey,
				anchorPos.getX(),
				anchorPos.getY(),
				anchorPos.getZ(),
				first.getSource(),
				crop.left(),
				crop.top(),
				crop.right(),
				crop.bottom(),
				grid.columns,
				grid.rows,
				members.size(),
				commonGroup,
				grid.facing,
				grid.cells
		);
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
				List<PictureFrameBlockEntity> frames = new ArrayList<>();
				for (PictureFrameBlockEntity frame : PictureFrameBlockEntity.loadedFrames()) {
					if (frame.isRemoved() || !(frame.getWorld() instanceof ServerWorld level)) {
						continue;
					}
					if (level.getBlockEntity(frame.getPos()) != frame) {
						continue;
					}
					frames.add(frame);
					String group = frame.getLinkGroup();
					if (!group.isEmpty()) {
						groups.add(group);
					}
				}
				Set<PictureFrameBlockEntity> visited = new HashSet<>();
				for (PictureFrameBlockEntity frame : frames) {
					if (visited.contains(frame) || !(frame.getWorld() instanceof ServerWorld level)) {
						continue;
					}
					List<PictureFrameBlockEntity> members = collectLayoutFrames(level, frame, visited);
					displays.add(displayForGroup(level, level.getRegistryKey().getValue().toString(), members));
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
						frames.size(),
						groups.size(),
						uptime,
						false,
						players,
						displays,
						new AdminConfigView(
								config.enabled,
								config.host,
								config.port,
								config.token,
								config.filePath
						)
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
				ServerWorld world = (ServerWorld) target.getWorld();
				Set<PictureFrameBlockEntity> affected = new LinkedHashSet<>();
				if (!target.getLinkGroup().isEmpty()) {
					affected.addAll(FrameConnections.collectLinkedFrames(world, target));
				}
				if (!target.getSource().isEmpty()) {
					affected.addAll(collectLayoutFrames(world, target, null));
				}
				affected.add(target);
				String normalizedSource = clearing ? "" : source;
				for (PictureFrameBlockEntity frame : affected) {
					frame.setImage(normalizedSource, crop);
				}
				int count = affected.size();
				if (clearing) {
					return Result.ok(count > 1 ? "已清空 " + count + " 个画框的画面" : "已清空画面");
				}
				return Result.ok(count > 1 ? "已同步 " + count + " 个画框" : "画面已保存");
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
		public Result updateConfig(boolean enabled, String host, int port, String token) {
			AdminConfig currentConfig = config;
			if (currentConfig == null) {
				return Result.error("配置尚未加载");
			}
			String normalizedHost = host == null ? "" : host.trim();
			String normalizedToken = token == null ? "" : token.trim();
			String validation = AdminConfig.validateUpdate(normalizedHost, port, normalizedToken);
			if (validation != null) {
				return Result.error(validation);
			}
			synchronized (PictureWallWebAdmin.class) {
				boolean oldEnabled = currentConfig.enabled;
				String oldHost = currentConfig.host;
				int oldPort = currentConfig.port;
				String oldToken = currentConfig.token;
				boolean sameBinding = oldEnabled == enabled && oldHost.equals(normalizedHost) && oldPort == port;
				currentConfig.enabled = enabled;
				currentConfig.host = normalizedHost;
				currentConfig.port = port;
				currentConfig.token = normalizedToken;
				if (!currentConfig.save(WEB_LOG)) {
					currentConfig.enabled = oldEnabled;
					currentConfig.host = oldHost;
					currentConfig.port = oldPort;
					currentConfig.token = oldToken;
					return Result.error("无法写入配置文件：" + currentConfig.filePath);
				}
				if (!enabled) {
					scheduleWebPanelRestart();
					return Result.ok("配置已保存：管理面板已禁用，正在关闭面板；如需重新启用请修改配置文件后重启服务器");
				}
				if (sameBinding) {
					AdminWebServer active = webServer;
					if (active != null) {
						active.updateToken(normalizedToken);
						publishDiscovery(server);
					}
					return Result.ok(oldToken.equals(normalizedToken) ? "配置已保存并立即生效" : "配置已保存并立即生效（访问令牌已更新）");
				}
				scheduleWebPanelRestart();
				return Result.ok("配置已保存，管理面板正在重启并切换到 " + normalizedHost + ":" + port);
			}
		}

		@Override
		public Result reload() {
			return Result.error("Fabric 版请修改 config/picturewall-web.properties 后重启服务器生效");
		}

		@Override
		public AdminTerrain terrain(String world, int minX, int minZ, int maxX, int maxZ, int resolution, int requestedStep) {
			return callOnServer(() -> {
				MinecraftServer current = server;
				if (current == null) {
					throw new IllegalStateException("服务器尚未启动");
				}
				ServerWorld level = null;
				for (ServerWorld candidate : current.getWorlds()) {
					if (candidate.getRegistryKey().getValue().toString().equals(world)) {
						level = candidate;
						break;
					}
				}
				if (level == null) {
					throw new IllegalArgumentException("找不到维度：" + world);
				}
				int spanX = Math.max(1, maxX - minX + 1);
				int spanZ = Math.max(1, maxZ - minZ + 1);
				int step = AdminTerrain.effectiveStep(spanX, spanZ, resolution, requestedStep);
				int columns = AdminTerrain.cellsFor(spanX, step);
				int rows = AdminTerrain.cellsFor(spanZ, step);
				int[] heights = new int[columns * rows];
				int[] colors = new int[columns * rows];
				String[] biomes = new String[columns * rows];
				int bottomY = level.getBottomY();
				int biomeY = Math.max(bottomY + 1, Math.min(bottomY + level.getHeight() - 1, level.getSeaLevel()));
				for (int row = 0; row < rows; row++) {
					int z = AdminTerrain.sampleCenter(minZ, row, step);
					for (int column = 0; column < columns; column++) {
						int x = AdminTerrain.sampleCenter(minX, column, step);
						int index = row * columns + column;
						heights[index] = AdminTerrain.UNKNOWN_HEIGHT;
						colors[index] = -1;
						biomes[index] = biomeId(level, x, biomeY, z);
						if (!FrameChunks.isLoaded(level, new BlockPos(x, 0, z))) {
							continue;
						}
						int topY = level.getTopY(Heightmap.Type.MOTION_BLOCKING, x, z);
						if (topY <= bottomY) {
							continue;
						}
						BlockPos topPos = new BlockPos(x, topY - 1, z);
						BlockState state = level.getBlockState(topPos);
						MapColor mapColor = state.getMapColor(level, topPos);
						heights[index] = topY - 1;
						colors[index] = mapColor == null ? -1 : mapColor.color & 0xFFFFFF;
					}
				}
				return new AdminTerrain(world, minX, minZ, step, columns, rows, heights, colors, biomes);
			});
		}
	}

	private static String biomeId(ServerWorld world, int x, int y, int z) {
		try {
			String id = world.getBiome(new BlockPos(x, y, z)).getIdAsString();
			return id == null || id.isEmpty() ? null : id;
		} catch (RuntimeException exception) {
			return null;
		}
	}
}

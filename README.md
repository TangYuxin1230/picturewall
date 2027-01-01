# 自定义画框（Picture Wall）

适用于 Minecraft 1.21.1 的多加载器画框项目，支持 Fabric、Forge、NeoForge 模组，以及 Spigot、Paper、Leaf 服务端插件，可把本地图片、动画 GIF 或 MP4 视频显示在游戏世界的墙面上。

官网：<https://picturewall.lhj.cn>（源码位于 `site/`，使用 Cloudflare Workers 静态资源部署）。

下载：Minecraft 1.21.1 请前往 [v1.8.8 发布页](https://github.com/TangYuxin1230/picturewall/releases/tag/v1.8.8) 下载对应加载器的 JAR：`picturewall-1.8.8.jar`（Fabric）、`picturewall-forge-1.8.8-forge.jar`（Forge）、`picturewall-neoforge-1.8.8-neoforge.jar`（NeoForge）、`picturewall-spigot-1.8.8-spigot.jar`（Spigot/Paper/Leaf）。Minecraft 1.20.1 Fabric 版本请前往 [v1.5.13 发布页](https://github.com/TangYuxin1230/picturewall/releases/tag/v1.5.13) 下载 `picturewall-1.5.13-mc1.20.1.jar`。

## 合成配方

在 3×3 工作台合成。展示框连接器当前使用原版刷子图标：

| 物品 | 合成结果 |
| --- | --- |
| 展示框连接器 | ![展示框连接器合成配方](docs/images/frame-linker-recipe.png) |
| 自定义画框 | ![自定义画框合成配方](docs/images/picture-frame-recipe.png) |

## 支持的加载器

- **Fabric**：将 `picturewall-1.8.8.jar` 放入服务端和客户端的 `mods` 文件夹，并安装 Fabric Loader 0.16.10+ 与 Fabric API 0.110.0+1.21.1。
- **Forge**：将 `picturewall-forge-1.8.8-forge.jar` 放入服务端和客户端的 `mods` 文件夹，需要 Forge 1.21.1（52.x）。JCodec 已内嵌。
- **NeoForge**：将 `picturewall-neoforge-1.8.8-neoforge.jar` 放入服务端和客户端的 `mods` 文件夹，需要 NeoForge 1.21.1（21.1.x）。JCodec 已内嵌。
- **Spigot / Paper / Leaf**：将 `picturewall-spigot-1.8.8-spigot.jar` 放入服务端的 `plugins` 文件夹，无需客户端安装模组。插件使用原版物品展示框与地图渲染，原版客户端以及 Fabric/Forge/NeoForge 客户端都能直接看到画面。
- **客户端加载器**：Fabric、Forge、NeoForge 服务端请使用对应加载器的客户端模组；Spigot/Paper/Leaf 服务端使用服务端插件渲染，不依赖客户端模组。
- **注意（插件服务器 + 模组客户端）**：插件服务器是原版注册表。如果客户端装了本模组并进入创造模式，在创造物品栏中取出模组物品会把模组物品 ID 发给服务端，服务端无法解析数据包，会以 `Failed to decode packet 'serverbound/minecraft:set_creative_mode_slot'` 将玩家踢出。在插件服务器上请使用未安装该模组的客户端配置，或不要取用模组物品。

### Spigot / Paper / Leaf 服务端插件用法

1. 插件在服务端注册了两条原版配方（由 `config.yml` 的 `crafting.enabled` 控制，默认开启），生存模式即可合成：3x3 摆 8 根木棍 + 中间 1 块玻璃板 → 「Picture Wall 展示框」（原版物品展示框，带插件标记）；铁锭、红石、木棍按 ` IR` / `S I` / ` S ` 摆放 → 「Picture Wall 连接器」（原版刷子，带插件标记）。也可以用 `/picturewall give <frame|linker>` 直接获得（需要 `picturewall.admin` 权限）。
2. 把展示框放到水平墙上。需要多格画面时，手持连接器右键点击同朝向的展示框逐个选中（再次右键取消），聊天栏会提示当前选中数量；选中集合必须是完整矩形。也可以不选，直接对准展示框用行列数让插件自动放置/复用展示框。
3. 对准展示框（或带着连接器选中的画框集合）输入 `/picturewall set <图片网址> [列数] [行数]`（别名 `/pw`），例如 `/picturewall set https://example.com/wallpaper.png 3 2`。插件会复用已经放好的展示框、补齐其余不可见的固定展示框，并把图片分割到多张地图上；使用选中集合时行列数可以省略。
4. 使用 `/picturewall remove` 移除对准的画框组，`/picturewall list` 查看当前画框组，`/picturewall reload` 重新读取 `plugins/PictureWall/config.yml`（同时重新注册配方）。
5. 插件支持 HTTP/HTTPS 静态图片和动画 GIF（按帧切换地图显示），限制由 `config.yml` 中的 `max-columns`、`max-rows`、`max-frames`、`max-download-bytes`、`max-total-maps`、`animation-tick-interval` 和 `allowed-schemes` 控制。画框组信息保存在 `plugins/PictureWall/displays.yml`，重启后会自动恢复。
6. Spigot/Paper/Leaf 插件模式使用地图渲染，适合静态图片与 GIF；本地文件导入、MP4/HLS/DASH 视频等功能请使用 Fabric/Forge/NeoForge 服务端与对应客户端模组。
7. 插件服务器沿用原版物品注册表，模组里的 `picturewall:picture_frame` / `picturewall:frame_linker` 在插件服不存在。Fabric 客户端检测到服务器没有 PictureWall 模组时会自动隐藏创造物品栏中的模组物品，并在聊天栏提示改用插件，因此不会再因为取出模组物品而掉线。

## 服务器管理面板

所有服务端版本都内置网页管理面板（Fabric / Forge / NeoForge 模组与 Spigot / Paper / Leaf 插件）。服务器启动后，在浏览器打开控制台输出的地址（默认 `http://<服务器IP>:8765`）：

- 默认监听 `0.0.0.0:8765`，首次启动会自动生成访问令牌并写入配置文件。
- 模组配置文件：`config/picturewall-web.properties`，字段为 `enabled`、`host`、`port`、`token`。
- 插件配置文件：`plugins/PictureWall/config.yml` 的 `web-panel` 节，字段为 `enabled`、`host`、`port`、`token`。
- 修改 `port` / `host` 后重启服务器生效；Spigot / Paper / Leaf 可在修改后执行 `/picturewall reload` 热重载端口。
- 如果只允许本机访问，将 `host` 设为 `127.0.0.1`。请勿将管理端口直接暴露到公网；公网访问建议使用反向代理与 HTTPS，并妥善保管访问令牌。

面板功能：仪表盘（在线玩家、画框数量、已设置画面、联动分组、运行时间）、画框管理（搜索、筛选、在线修改画面链接与裁剪比例、清空画面或删除画框组）、二维地图（俯视 X/Z 平面显示每个布局组的位置、朝向与缩略图，空画框为灰色虚线轮廓，可按维度切换「关闭 / 群系 / 方块」三种底图：群系模式像种子地图一样按生物群系着色并显示群系图例，未加载区块也能通过世界种子得到群系，可大幅缩小查看整片世界；方块模式按已加载区块的真实顶部方块地图颜色着色并叠加高度阴影；可切换世界、滚轮缩放、拖拽平移、一键适配，悬停查看信息、点击直接编辑）和设置页（自动读取并在线修改管理面板的启用状态、监听地址、端口与访问令牌，保存后写入配置文件并立即应用，并列出局域网可访问地址）。面板按数据差异局部刷新，自动刷新时不会重建页面、重载图片或丢失滚动位置。面板界面采用与官网统一的暖琥珀配色。

地形渲染接口：`GET /api/terrain?world=<维度>&x0=&z0=&x1=&z1=&res=&step=`（需令牌）返回采样范围内每个格子的生物群系、顶部方块高度与地图颜色（`heights` 为 int16 高度、`colors` 为 RGB、`biomeIndex` 为群系编号、`biomes` 为编号到群系 ID 与配色的映射，均为 Base64 编码），由四个平台的 `AdminPanelSource#terrain` 在主线程采样，客户端再做高度阴影与绘制。群系使用世界种子查询，因此未加载区块同样有数据（此时高度与方块颜色留空，仅群系模式可见）；可选 `step` 参数由客户端指定步长（1-512，缺省按 `res` 自动计算），单次采样范围上限 4096 格、分辨率 8-128。

## 单机桌面客户端

`desktop/` 提供面向非联机 / 单机存档的桌面客户端（Windows x64，推荐安装版 `PictureWall-Client-Setup-1.8.8-win-x64.exe`，启动无需解压；也提供便携版 `PictureWall-Client-Portable-1.8.8-win-x64.exe`），参考 Linker 的本地桥接方式连接运行中的模组：

- 安装 Picture Wall 1.8.8 模组并进入单机存档后，Fabric / Forge / NeoForge 服务端逻辑会把管理面板地址、端口、令牌、游戏目录与媒体目录写入 `%APPDATA%/PictureWall/bridge.json`（Linux 为 `~/.config/picturewall/bridge.json`，macOS 为 `~/Library/Application Support/PictureWall/bridge.json`）。
- 桌面客户端自动读取桥接文件并连接单机世界中的管理面板；同时默认并发扫描本机 `127.0.0.1` 端口 `8765-8775`（可在“设置 → 扫描端口 / 范围”中修改），请求仅限回环地址访问的 `/api/bridge` 读取单机桥接信息并自动连接，无需手动填写令牌。启动时并行探测桥接文件、已保存连接与端口范围并缩短超时，窗口先显示扫描状态。专用服务器不发布单机桥接信息，`/api/bridge` 返回 404；`/api/bridge` 拒绝非本机来源（403）。
- 模组 1.8.8 即使在桥接文件写入失败时也保留内存桥接信息，Forge / NeoForge 使用真实游戏目录。默认管理端口 `8765` 被其他程序（例如 Linker 的本地预览 WebSocket）占用时，会自动尝试后续 10 个端口（至 `8775`）并把实际端口写入桥接文件与 `/api/bridge`，桌面端端口扫描会自动连接实际端口。若加载的是旧版模组（端口有管理面板但没有 `/api/bridge`），客户端会显示“需要令牌”并引导填写访问令牌；输入一次后下次可通过已保存连接自动连接。
- 退出存档时模组会删除桥接文件并清空内存桥接信息，客户端自动回到连接页，重新进入存档后自动重连。
- 自动获取游戏内画框布局与配置：Fabric / Forge / NeoForge 服务端逻辑按朝向、相邻关系、来源与裁剪识别自动拼接布局组，返回行列、朝向与实际占用方格（空位显示为灰色阴影），并保留联动组信息；Spigot 地图画框组也会返回行列、朝向与实际展示框占用情况。
- 修改并同步：在桌面端或网页管理面板修改图片来源、裁剪或清空画面时，会同步更新整个自动拼接布局组以及联动画框组内的所有画框，并提示实际同步数量。
- 提供总览统计、画框搜索与筛选、在线编辑来源与裁剪、布局预览（未放置格子以灰色显示）、清空画面、本地媒体库（拖入图片 / GIF / MP4，按 SHA-256 命名写入 `config/picturewall` 并应用到画框）以及手动输入地址 / 端口 / 令牌或选择游戏目录读取配置。
- 自动读取并修改游戏内配置：桌面端「设置 → 游戏内配置」会自动显示当前存档的 `enabled`、`host`、`port`、`token` 与配置文件路径，可直接修改并保存（令牌可随机生成）。Fabric / Forge / NeoForge 会写入 `config/picturewall-web.properties`，Spigot / Paper / Leaf 会写入 `plugins/PictureWall/config.yml`；修改令牌立即生效，修改监听地址或端口会自动重启管理面板并同步单机桥接信息，桌面端自动重连，禁用面板后需手动编辑配置文件重新启用。服务器网页面板「设置」页同样支持读取与修改。
- 二维地图（类种子地图）：把每个布局组按世界画在俯视 X/Z 地图上（+X 向右、+Z 向下），带网格、坐标刻度、比例尺与指北针；有画面的画框为琥珀色并绘制缩略图，空画框为灰色虚线，箭头表示朝向；支持滚轮缩放、拖拽平移、双击适配、悬停提示与点击打开编辑抽屉。地图会向服务端请求 `/api/terrain` 并支持「关闭 / 群系 / 方块」三种底图：群系模式按生物群系着色（配色与常见种子地图一致，未加载区块也能通过世界种子得到群系，可大幅缩小查看整片世界）并列出当前视图的群系图例；方块模式按已加载区块的真实顶部方块地图颜色着色；两者都叠加高度阴影。群系模式会随缩放/平移按视口请求采样（自动对齐到 2 的幂步长），客户端缓存最近 10 块采样且 45 秒内不重复请求，旧版服务端自动降级。
- 连接可靠性：自动刷新失败时不再立刻退出到连接页，而是保留当前页面并显示「连接中断，正在重连（第 N 次）」并按 1.5-12 秒退避重试，恢复后提示「已重新连接游戏」；单机存档关闭（桥接文件消失或进程退出）时才立即回到连接页并等待自动重连；服务端改过令牌返回 401 时会停止轮询并提示「访问令牌已失效，点击重新输入」，点击即可跳到连接页填写新令牌。
- 局域网与专用服务器发现：服务端管理面板启动后每 3 秒向内网广播一次自身地址（UDP 47823，不包含令牌），桌面客户端监听并在连接页显示「局域网 · 世界名」卡片；对已保存过令牌的服务器可直接自动连接。选择服务器目录时也会读取 `plugins/PictureWall/config.yml`（`web-panel` 节）里的 `enabled` / `host` / `port` / `token`。若配置的端口被占用，客户端会在后续 10 个端口中自动找到实际的管理面板端口；手动连接支持直接粘贴 `地址:端口#令牌`。
- 无闪烁刷新：自动刷新会先比对当前视图签名，数据未变化时只就地更新运行时间等实时字段，只有真正变化时才重绘，因此不会重载图片、不会丢失滚动位置，切换页面时才播放进入动画。
- 从源码构建：`cd desktop && npm install && npm run dist`，产物位于 `desktop/release/`。也可以 `npm start` 直接运行开发版。

## 安装与使用

1. 安装 Minecraft 1.21.1、对应加载器（Fabric Loader 0.16.10+ / Forge 52.x / NeoForge 21.1.x；Fabric 还需要 Fabric API）；多人游戏时，服务器和所有客户端都需要安装同一种加载器的模组。
2. 将对应版本的 JAR 放入游戏目录的 `mods` 文件夹。
3. 在工作台合成画框：木棍围住玻璃板（3×3 每格都要放材料），也可以输入 `/give @s picturewall:picture_frame` 获取。
4. 将画框贴在完整的墙面上，右键打开设置。输入图片/GIF/MP4 直链，或点击“浏览文件”进入游戏内文件浏览器选择文件；也可以将文件完整路径粘贴到第二个输入框，再点“导入本地媒体”。点击“裁剪设置”进入预览，可拖动裁剪框或直接输入边缘百分比；侧栏还能调整行数和列数，预览不同画框数量与拼接布局，未放置的格子以灰色阴影显示（仅供预览，不会自动放置画框）。完成后点击“完成”和“保存”。
5. 清空图片来源并保存即可移除画面。
6. 用工作台合成展示框连接器（3×3）：`空 铁 红石 / 木棍 空 铁 / 空 木棍 空`。手持连接器依次右键两个相邻、朝向相同的展示框即可连接；有图片的一组会保留原图，空展示框会继承该图片。若两组已有不同图片或裁剪设置，需先统一后再连接。此后在任一组内展示框保存图片或裁剪设置，都会同步到整组。

游戏内文件浏览器从用户主目录开始浏览，可进入子目录、选择图片，或输入文件夹路径后打开。导入后图片会复制到 `.minecraft/config/picturewall`。本地图片只对导入了该图片的客户端可见；网址图片需要每位玩家在画框设置界面主动保存，或打开裁剪预览，之后该玩家的客户端才会加载。

连接器连接的相邻展示框会作为一组同步图片与裁剪设置，并拼成一张大图。未使用连接器的画框仍会按相邻、朝向、图片来源和裁剪设置自动拼接。每组最多支持 512 个画框。

图片使用固定亮度渲染，不随周围环境光变化。

支持 PNG、JPEG、GIF、BMP、TIFF 和 WBMP 图片；多帧 GIF 会循环播放（最多 300 帧、每边不超过 1280 像素且最多 921,600 像素），GIF 文件最大 5 MiB。视频支持 MP4 容器中的 H.264、MPEG-4 Part 2、MPEG-2 和 Apple ProRes 编码，也可直接输入 HLS (`.m3u8`) 或 MPEG-DASH (`.mpd`) 视频流清单网址播放直播或点播流；流媒体最长边不超过 1920 像素且最多 2,073,600 像素。MP4 文件循环播放，输出最高约 30 帧/秒，时长最多 5 分钟、文件最大 50 MiB。桌面端安装包含 FFmpeg 和 FFprobe、支持硬件加速的版本并加入 PATH 后，会尝试使用 GPU 解码（Windows: D3D11VA，Linux: VA-API，macOS: VideoToolbox），然后将帧上传到 OpenGL 纹理；流媒体在 GPU 解码不可用时改用 FFmpeg CPU 解码，MP4 则回退到 JCodec。可通过 `PICTUREWALL_FFMPEG` 和 `PICTUREWALL_FFPROBE` 分别指定可执行文件路径。网页视频页面（例如需要网页播放器、登录、Cookie 或 DRM 的页面）不是视频流清单，无法直接播放；请使用媒体服务提供的 HLS/DASH 清单直链。静态图片最长边不超过 4096 像素、最多 16 百万像素。每个客户端最多缓存 64 项媒体，最多同时播放 2 个视频和 2 个 GIF，纹理与视频帧缓冲的内存预算上限为 128 MiB。网址仅支持 HTTP(S)。高清视频在低性能设备上的播放流畅度取决于设备。

## 开发构建

需要 JDK 21。Windows 下运行：

```powershell
# Fabric
.\gradlew.bat build

# Forge（需要 Gradle 9.3+ 与 ForgeGradle 7）
gradle -p platforms/forge build

# NeoForge（ModDevGradle）
gradle -p platforms/neoforge build

# Spigot / Paper / Leaf 插件
gradle -p platforms/spigot build
```

生成的模组或插件位于各自工程的 `build/libs`。Forge 与 NeoForge 工程会自动内嵌 JCodec；Fabric 工程继续使用仓库原有的 Loom 配置。

### 网站部署

网站源码位于 `site/public`，使用 Wrangler 部署到 Cloudflare Workers 静态资源：

```powershell
cd site
npm install
npx wrangler deploy
```

本地预览可运行 `npm run dev`。

## 开源协议

本项目采用 MIT 协议，详见 [LICENSE](./LICENSE)。

---

# Picture Wall

A Minecraft 1.21.1 picture-frame project with Fabric, Forge, and NeoForge mods plus a Spigot/Paper/Leaf server plugin. Right-click the frame to choose a local image, animated GIF, or MP4 video, or enter a direct HTTP(S) media URL.

Website: <https://picturewall.lhj.cn> (source in `site/`, deployed to Cloudflare Workers static assets).

Downloads: get the matching jar from the [v1.8.8 release](https://github.com/TangYuxin1230/picturewall/releases/tag/v1.8.8): `picturewall-1.8.8.jar` for Fabric, `picturewall-forge-1.8.8-forge.jar` for Forge, `picturewall-neoforge-1.8.8-neoforge.jar` for NeoForge, and `picturewall-spigot-1.8.8-spigot.jar` for Spigot/Paper/Leaf. The Minecraft 1.20.1 Fabric build remains available from the [v1.5.13 release](https://github.com/TangYuxin1230/picturewall/releases/tag/v1.5.13) as `picturewall-1.5.13-mc1.20.1.jar`.

### Loaders

- **Fabric**: install `picturewall-1.8.8.jar` on the server and every client with Fabric Loader 0.16.10+ and Fabric API 0.110.0+1.21.1.
- **Forge**: install `picturewall-forge-1.8.8-forge.jar` on the server and every client with Forge 1.21.1 (52.x). JCodec is bundled.
- **NeoForge**: install `picturewall-neoforge-1.8.8-neoforge.jar` on the server and every client with NeoForge 1.21.1 (21.1.x). JCodec is bundled.
- **Spigot / Paper / Leaf**: install `picturewall-spigot-1.8.8-spigot.jar` in the server's `plugins` folder. No client mod is required; it renders images with vanilla item frames and maps, so vanilla and modded clients can all see them.

### Spigot / Paper / Leaf plugin usage

1. The plugin registers two vanilla shaped recipes on the server (controlled by `crafting.enabled` in `config.yml`, enabled by default): 8 sticks around 1 glass pane in a crafting table gives a "Picture Wall 展示框" (a vanilla item frame tagged by the plugin), and iron ingots, redstone, and sticks in the ` IR` / `S I` / ` S ` pattern give a "Picture Wall 连接器" (a vanilla brush tagged by the plugin). `/picturewall give <frame|linker>` hands them out directly (requires `picturewall.admin`).
2. Place the frame on a horizontal wall. For multi-block pictures, right-click frames that share the same facing with the linker to select them (right-click again to deselect); the chat shows how many frames are selected and the selection must form a solid rectangle. Alternatively skip the selection and let the plugin place or reuse frames from the column/row size.
3. Look at the frame (or finish a linker selection) and run `/picturewall set <image-url> [columns] [rows]` (alias `/pw`), for example `/picturewall set https://example.com/wallpaper.png 3 2`. Existing frames are reused, the remaining invisible fixed frames are spawned, and the image is split across maps; the size can be omitted when using a linker selection.
4. Use `/picturewall remove`, `/picturewall list`, and `/picturewall reload` to manage displays and reload `plugins/PictureWall/config.yml` (recipes are re-registered as well).
5. The plugin supports HTTP/HTTPS still images and animated GIFs (cycling map items), with limits configured by `max-columns`, `max-rows`, `max-frames`, `max-download-bytes`, `max-total-maps`, `animation-tick-interval`, and `allowed-schemes`. Displays persist in `plugins/PictureWall/displays.yml`.
6. The server plugin renders with maps and is intended for still images and GIFs. Local file import and MP4/HLS/DASH playback require a Fabric, Forge, or NeoForge server with the matching client mod.
7. Plugin servers keep the vanilla item registry, so the mod's `picturewall:picture_frame` and `picturewall:frame_linker` do not exist there. A Fabric client detects that the server has no Picture Wall mod, hides the mod items from the creative inventory, and prints a chat hint pointing at the plugin, so taking those items no longer disconnects you.

### Server admin panel

Every server variant (Fabric, Forge, NeoForge, and the Spigot/Paper/Leaf plugin) includes a built-in web admin panel. After the server starts, open the address printed in the console (default `http://<server-ip>:8765`):

- Default bind is `0.0.0.0:8765`; an access token is generated on first start.
- Mod config: `config/picturewall-web.properties` with `enabled`, `host`, `port`, and `token`.
- Plugin config: the `web-panel` section of `plugins/PictureWall/config.yml` with `enabled`, `host`, `port`, and `token`.
- Restart the server after changing `port` / `host`; Spigot/Paper/Leaf can also run `/picturewall reload` to apply the new port without restarting.
- Set `host` to `127.0.0.1` for local-only access. Do not expose the admin port directly to the public internet; use a reverse proxy with HTTPS and keep the token secret.

The panel provides a dashboard (online players, frame counts, images set, linked groups, uptime), frame management (search/filter, edit image URL and crop, clear a frame or delete a display group), a 2D map (a top-down X/Z view of every layout group with facing and thumbnails, empty frames drawn as gray dashed outlines, a 3-state terrain layer (off / biome seed-map / block map) with height shading and a biome legend, world switching, wheel zoom, drag panning, fit-to-view, hover info, and click-to-edit), and a settings page that reads and updates the panel's enabled flag, listen host, port, and access token, saving to the config file and applying the changes live, and lists the LAN addresses the panel is reachable at. Auto refresh patches only what changed, so the page is not rebuilt, images are not reloaded, and scroll position is preserved.

Terrain endpoint: `GET /api/terrain?world=<dimension>&x0=&z0=&x1=&z1=&res=&step=` (token required) returns, for every sampled cell, the biome, top-block height and map color (`heights` int16, `colors` RGB, `biomeIndex` byte palette index and `biomes` id/color palette, all Base64 encoded). Each platform implements `AdminPanelSource#terrain` on the server thread and the clients add height shading. Biomes are looked up through the world seed, so unloaded chunks still have biome data (heights and block colors stay empty there and only the biome mode shows them). The optional `step` parameter lets the client pin the sampling step (1-512); a single request covers at most 4096 blocks with a resolution of 8-128.

### Singleplayer desktop client

The `desktop/` directory contains a Windows x64 desktop app for singleplayer worlds (recommended installer `PictureWall-Client-Setup-1.8.8-win-x64.exe`, which starts without self-extraction; a portable `PictureWall-Client-Portable-1.8.8-win-x64.exe` is also provided), inspired by Linker's local bridge workflow:

- With Picture Wall 1.8.8 installed in a singleplayer world, the Fabric / Forge / NeoForge server logic writes the admin panel address, port, token, game directory, and media directory to `%APPDATA%/PictureWall/bridge.json` (`~/.config/picturewall/bridge.json` on Linux, `~/Library/Application Support/PictureWall/bridge.json` on macOS).
- The desktop app discovers the running world automatically by reading the bridge file and by scanning local `127.0.0.1` ports `8765-8775` (configurable under Settings → scan ports / range) concurrently for the loopback-only `/api/bridge` endpoint, so no token has to be entered manually. Discovery probes bridge files, saved connections, and the port range in parallel with short timeouts, and the landing page shows a scanning state immediately. Dedicated servers do not publish singleplayer bridge info (`/api/bridge` returns 404), and non-loopback requests are rejected with 403. Mod 1.8.8 keeps the in-memory bridge info even if the bridge file cannot be written, uses the real game directory on Forge / NeoForge, and automatically tries the next 10 ports (up to `8775`) when the default `8765` is already used by another program such as Linker's local preview WebSocket, publishing the actual port for the desktop client. If an older mod build exposes the admin port without `/api/bridge`, the app shows a “needs token” card and guides you to enter the access token once; later launches can auto-connect with the saved connection. It reconnects when the world is reopened and returns to the connection screen when the world exits (the mod removes the bridge file and clears the in-memory info on shutdown).
- It automatically reads in-game frame layouts and configuration: Fabric / Forge / NeoForge server logic groups adjacent frames with the same facing, source, and crop into layout groups and returns columns, rows, facing, actual occupied cells (gray placeholders for gaps), and linked-group info; Spigot map displays also report columns, rows, facing, and occupied cells. Editing the image source/crop or clearing a display updates every frame in both the automatic layout group and any linked group, and reports how many frames were synced.
- It also reads and modifies the in-game panel configuration: Settings → In-game configuration shows `enabled`, `host`, `port`, `token`, and the config path fetched automatically from `/api/state` and `/api/config`, and saves changes through `/api/config/update`. Fabric / Forge / NeoForge persist to `config/picturewall-web.properties`; Spigot / Paper / Leaf persist to `plugins/PictureWall/config.yml`. Token changes apply immediately; host/port changes restart the admin panel, refresh the singleplayer bridge info, and the desktop client reconnects automatically; disabling the panel requires editing the config file to re-enable it.
- 2D map: draws every layout group on a top-down X/Z canvas (+X right, +Z down) with grid, axis labels, scale bar, and a north indicator; frames with an image are amber with thumbnails, empty frames are gray dashed outlines, and a triangle marks the facing. Wheel zoom, drag pan, double-click fit, hover tooltip, and click to open the editor. The map also requests `/api/terrain` and offers three terrain layers behind the markers: **off**, **biome** (seed-map style biome colors — works for unloaded chunks too, so you can zoom far out to see whole biome layouts, plus a biome legend for the current view) and **block** (real top-block map colors of loaded chunks); both terrain layers add height shading. Biome mode requests tiles for the current viewport as you pan and zoom, caches the last 10 samples and refetches at most every 45 seconds, and falls back automatically on older servers.
- Connection resilience: a failed poll no longer bounces to the connection screen — the current view stays visible with a “reconnecting (attempt N)” banner and retries with a 1.5-12 s backoff, showing “reconnected” once it recovers. It only returns to the landing view when a singleplayer world really closed (bridge file gone or process exited), and a 401 (token rotated on the server) stops polling with a “token expired, click to re-enter” prompt that jumps straight to the connection form.
- LAN and dedicated server discovery: the server panel broadcasts its address on the local network every 3 s (UDP 47823, no token included) and the desktop client lists those as “LAN · world” cards, auto-connecting when the token is already saved. Pointing the app at a server directory also reads `plugins/PictureWall/config.yml` (`web-panel` section) for `enabled` / `host` / `port` / `token`. If the configured port is busy, the client looks up to 10 ports ahead for the actual panel port, and manual connections accept `host:port#token`.
- Flicker-free refresh: auto refresh first compares a view signature and only re-renders when data actually changes; otherwise it updates live fields such as uptime in place, so images are not reloaded and scroll position is kept. The page-enter animation only plays when navigating.
- It includes a dashboard, display search/filter, online source and crop editing, layout previews with gray placeholders for unplaced cells, clearing displays, a local media library (drag in images/GIFs/MP4s; files are stored in `config/picturewall` using SHA-256 names and can be applied to displays), and manual address/port/token or game-directory connections.
- Build from source with `cd desktop && npm install && npm run dist`; output is written to `desktop/release/`. Use `npm start` to run the development build.

Crafting recipes are illustrated in the screenshots above. The Frame Linker currently uses the vanilla brush icon.

## Use

1. Install Fabric Loader 0.16.10 or newer and Fabric API for Minecraft 1.21.1. In multiplayer, install this mod on the server and every client.
2. Craft the frame in a 3×3 crafting table by surrounding a glass pane with eight sticks, or use `/give @s picturewall:picture_frame`.
3. Place it and right-click it. Enter a direct image/GIF/MP4 URL, or browse to a local media file (or paste its full path and click **Import Local Media**); click **Crop** to preview and adjust the crop. The sidebar can also preview different row/column layouts and frame counts, showing unplaced cells with a gray shadow; this does not place frames in the world. Click **Done** and **Save** when finished. Clear the source and save to remove it.
4. Craft a Frame Linker in a 3×3 crafting table with this pattern: `empty, iron, redstone / stick, empty, iron / empty, stick, empty`. Use it on two adjacent frames with the same facing to connect them; an existing image is preserved and empty frames inherit it. If both groups have different images or crop settings, make them match before connecting. Saving an image or crop setting on any linked frame updates the whole group.
5. Connected frames tile one large image. Frames not explicitly linked still tile automatically when adjacent and matching in facing, image source, and crop settings. Groups are limited to 512 frames.

Supported still-image formats are PNG, JPEG, BMP, TIFF, and WBMP. Animated GIFs loop and are limited to 300 frames, 1280 pixels per side, 921,600 pixels total, and 5 MiB. MP4 videos using H.264, MPEG-4 Part 2, MPEG-2, or Apple ProRes loop with a 5-minute and 50 MiB limit, with output capped at about 30 FPS and dimensions capped at 1920 pixels per side and 2,073,600 pixels total. Direct HLS (`.m3u8`) and MPEG-DASH (`.mpd`) stream manifest URLs are also supported for live and on-demand video, with the same dimension limit. Install FFmpeg and FFprobe with hardware acceleration and put them on `PATH` to try GPU decoding (D3D11VA on Windows, VA-API on Linux, and VideoToolbox on macOS); decoded frames are uploaded to OpenGL textures. Streaming playback falls back to FFmpeg software decoding when GPU decoding is unavailable; MP4 files fall back to JCodec. Set `PICTUREWALL_FFMPEG` and `PICTUREWALL_FFPROBE` to use custom executable paths. Web pages that require a player, login, cookies, or DRM are not direct stream manifests and cannot be played; use a provider's direct HLS/DASH manifest URL. Static images are limited to 5 MiB, 4096 pixels per side, and 16 megapixels total. Each client caches at most 64 media items, plays at most two videos and two GIFs simultaneously, and uses at most 128 MiB for textures and video frame buffers. Media URLs must use HTTP(S). Each client must explicitly save a URL or open its crop preview before loading it. Playback smoothness depends on device performance.

Local media is copied into `.minecraft/config/picturewall`. Each client must have the same local file to display it.

Images render at a consistent full brightness independent of surrounding light.

The frame stores the selected source in the world. A local image is available only on clients that have that same imported image locally; URL images can be displayed by other clients after they approve the URL in the frame editor.

## Build

Use JDK 21:

```text
gradlew.bat build
gradle -p platforms/forge build
gradle -p platforms/neoforge build
gradle -p platforms/spigot build
cd desktop && npm install && npm run dist
```

The remapped mod jar and loader/plugin jars are created under the respective `build/libs` directories, and the portable desktop client is written to `desktop/release/`.

### Website deployment

The site source lives in `site/public` and is deployed to Cloudflare Workers static assets with Wrangler:

```powershell
cd site
npm install
npx wrangler deploy
```

Run `npm run dev` for a local preview.

## License

This project is licensed under the MIT License. See [LICENSE](./LICENSE).

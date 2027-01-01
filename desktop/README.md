# Picture Wall Desktop

Picture Wall 单机存档桌面客户端（Windows x64 安装版 / 便携版），参考 Linker 的本地桥接方式连接运行中的 Picture Wall 模组。

## 功能

- 自动发现单机世界：模组启动管理面板后会写入 `%APPDATA%/PictureWall/bridge.json`，同时客户端会并发扫描本机 `127.0.0.1` 端口 `8765-8775`（可在设置中修改范围）请求仅限本机访问的 `/api/bridge`，自动连接；退出存档自动清理并等待重新连接。若默认端口 8765 被 Linker 等程序占用，模组会自动尝试后续端口并发布实际端口，客户端扫描可自动匹配。若旧版模组未提供 `/api/bridge`，会显示“需要令牌”并引导手动输入一次。
- 启动优化：发现阶段并行探测桥接文件、已保存连接和端口并缩短超时，界面立即显示扫描状态；安装版启动无需解压便携包。
- 兼容旧版模组：检测到管理端口但无法读取本地桥接信息时提示填写访问令牌，输入后保存为已保存连接，下次可自动连接。
- 自动获取游戏内布局与配置：读取模组自动识别的拼接布局组（行列、朝向、实际占用方格、来源与裁剪），空位以灰色阴影显示；支持多格布局筛选。
- 在线修改游戏配置：设置页自动显示当前存档的 `enabled`、`host`、`port`、`token` 与配置文件路径，可修改并保存（支持显示/隐藏与随机生成令牌）；保存后写入配置文件并立即应用，修改地址/端口会自动重启面板并重连，修改令牌立即生效。
- 总览：画框、已设置画面、布局分组、联动分组、在线玩家与运行时间。
- 画框管理：搜索、筛选、在线修改图片来源与裁剪并同步整个自动拼接布局组 / 联动组，布局预览（未放置格子以灰色阴影显示）、清空画面。
- 二维地图：把每个布局组按世界画在俯视 X/Z 地图上（+X 向右、+Z 向下），带网格、坐标刻度、比例尺与指北针；有画面的画框为琥珀色并绘制缩略图，空画框为灰色虚线，三角箭头表示朝向；支持世界切换、滚轮缩放、拖拽平移、双击适配、悬停提示与点击打开编辑抽屉。
- 无闪烁刷新：自动刷新先比对当前视图签名，数据未变化时只就地更新运行时间等实时字段，只有真正变化时才重绘，不重载图片、不丢失滚动位置；页面进入动画只在切换页面时播放。
- 本地媒体库：拖入图片、GIF、MP4，按 SHA-256 命名写入 `<游戏目录>/config/picturewall`，并可应用到画框。
- 连接页：查看桥接信息、选择游戏目录读取 `config/picturewall-web.properties`、手动输入地址 / 端口 / 令牌。
- 设置：游戏内配置读取与修改、自动刷新间隔、自动连接开关、端口自动连接开关与扫描端口/范围、本地路径与本机连接记录。

## 使用

1. 在 Minecraft 1.21.1 单机实例中安装 Picture Wall 1.8.5 模组（Fabric / Forge / NeoForge）。
2. 启动游戏并进入单机存档。
3. 运行 `PictureWall-Client-Setup-1.8.5-win-x64.exe` 安装并启动（也提供便携版 `PictureWall-Client-Portable-1.8.5-win-x64.exe`），客户端会通过桥接文件或端口扫描自动连接并进入总览。若修改了管理端口，可在「设置 → 扫描端口 / 范围」中填写对应端口或范围（如 `9000` 或 `8765-8775,9000`）。旧版模组若未提供 `/api/bridge`，客户端会提示填写访问令牌，输入一次后自动记住。

没有自动发现时，可点击「选择游戏目录」选中包含 `config/picturewall-web.properties` 的目录，或手动填写配置文件中的 `host`、`port`、`token`。

## 开发与构建

```powershell
cd desktop
npm install
npm start   # 开发运行
npm run pack  # 生成 release/win-unpacked
npm run dist  # 生成 Windows x64 便携版 exe（需要本地 Electron 运行时）
```

如果 Electron 下载缓慢，可在 `package.json` 的 `build.electronDist` 指向 `node_modules/electron/dist`（默认已配置），并设置 `ELECTRON_BUILDER_BINARIES_MIRROR=https://npmmirror.com/mirrors/electron-builder-binaries/` 后运行 `npm run dist`。

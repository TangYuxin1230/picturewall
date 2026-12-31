# Picture Wall Desktop

Picture Wall 单机存档桌面客户端（Windows x64 便携版），参考 Linker 的本地桥接方式连接运行中的 Picture Wall 模组。

## 功能

- 自动发现单机世界：模组启动管理面板后会写入 `%APPDATA%/PictureWall/bridge.json`，同时客户端会扫描本机 `127.0.0.1` 端口 `8765-8775`（可在设置中修改范围）请求仅限本机访问的 `/api/bridge`，自动连接；退出存档自动清理并等待重新连接。
- 总览：画框、已设置画面、联动分组、在线玩家与运行时间。
- 画框管理：搜索、筛选、在线修改图片来源与裁剪、布局预览（未放置格子以灰色阴影显示）、清空画面。
- 本地媒体库：拖入图片、GIF、MP4，按 SHA-256 命名写入 `<游戏目录>/config/picturewall`，并可应用到画框。
- 连接页：查看桥接信息、选择游戏目录读取 `config/picturewall-web.properties`、手动输入地址 / 端口 / 令牌。
- 设置：自动刷新间隔、自动连接开关、端口自动连接开关与扫描端口/范围、本地路径与本机连接记录。

## 使用

1. 在 Minecraft 1.21.1 单机实例中安装 Picture Wall 1.8.1 模组（Fabric / Forge / NeoForge）。
2. 启动游戏并进入单机存档。
3. 运行 `PictureWall-Client-1.8.1-win-x64.exe`，客户端会通过桥接文件或端口扫描自动连接并进入总览。若修改了管理端口，可在「设置 → 扫描端口 / 范围」中填写对应端口或范围（如 `9000` 或 `8765-8775,9000`）。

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

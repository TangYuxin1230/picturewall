(() => {
  const TOKEN_KEY = "picturewall_admin_token";
  const ROUTES = {
    dashboard: { title: "仪表盘", crumb: "服务器 / 仪表盘" },
    displays: { title: "画框管理", crumb: "管理 / 画框管理" },
    map: { title: "二维地图", crumb: "管理 / 二维地图" },
    settings: { title: "设置", crumb: "系统 / 设置" }
  };

  const $ = (id) => document.getElementById(id);
  let token = sessionStorage.getItem(TOKEN_KEY) || "";
  let state = null;
  let currentRoute = "dashboard";
  let editing = null;
  let confirmCallback = null;
  let refreshTimer = null;
  let loading = false;
  let configDirty = false;
  const renderCache = new Map();

  function setHtml(id, html) {
    const element = $(id);
    if (!element || renderCache.get(id) === html) return;
    renderCache.set(id, html);
    element.innerHTML = html;
  }

  function setText(id, text) {
    const element = $(id);
    if (!element) return;
    if (renderCache.get(id) === text) return;
    renderCache.set(id, text);
    element.textContent = text;
  }

  function escapeHtml(value) {
    return String(value == null ? "" : value).replace(/[&<>"']/g, (character) => {
      switch (character) {
        case "&": return "&amp;";
        case "<": return "&lt;";
        case ">": return "&gt;";
        case '"': return "&quot;";
        default: return "&#39;";
      }
    });
  }

  function formatUptime(totalSeconds) {
    const seconds = Math.max(0, Number(totalSeconds) || 0);
    const days = Math.floor(seconds / 86400);
    const hours = Math.floor((seconds % 86400) / 3600);
    const minutes = Math.floor((seconds % 3600) / 60);
    const secs = seconds % 60;
    if (days > 0) {
      return `${days} 天 ${hours} 小时 ${minutes} 分`;
    }
    if (hours > 0) {
      return `${hours} 小时 ${minutes} 分`;
    }
    if (minutes > 0) {
      return `${minutes} 分 ${secs} 秒`;
    }
    return `${secs} 秒`;
  }

  function truncate(text, max) {
    const value = String(text || "");
    return value.length > max ? `${value.slice(0, max - 1)}…` : value;
  }

  function sourceKind(source) {
    const value = String(source || "").toLowerCase();
    if (value.startsWith("local:")) return "本地";
    if (value.includes(".gif")) return "GIF";
    if (value.includes(".mp4")) return "MP4";
    if (value.includes(".m3u8") || value.includes(".mpd")) return "流媒体";
    return "图片";
  }

  function sourceCell(display) {
    const source = display.source || "";
    if (!source) {
      return '<span class="cell-source empty">未设置画面</span>';
    }
    const kind = `<span class="badge badge-type">${escapeHtml(sourceKind(source))}</span>`;
    const label = escapeHtml(truncate(source, 64));
    const title = escapeHtml(source);
    if (/^https?:\/\//i.test(source)) {
      return `<span class="cell-source" title="${title}">${kind} <a class="source-link" href="${escapeHtml(source)}" target="_blank" rel="noopener noreferrer">${label}</a></span>`;
    }
    return `<span class="cell-source" title="${title}">${kind} ${label}</span>`;
  }

  function kindBadge(kind) {
    if (kind === "map") {
      return '<span class="badge badge-map">地图画框组</span>';
    }
    return '<span class="badge badge-frame">方块画框</span>';
  }

  function positionCell(display) {
    return `<span class="cell-pos"><span class="cell-world">${escapeHtml(display.world)}</span>${escapeHtml(display.x)}, ${escapeHtml(display.y)}, ${escapeHtml(display.z)}</span>`;
  }

  function sizeAndState(display, canRemove) {
    const size = `${display.columns}×${display.rows}`;
    const stateBadge = display.hasImage
      ? '<span class="badge badge-ok">已设置</span>'
      : '<span class="badge badge-empty">空画框</span>';
    let extra = "";
    if (display.kind === "map") {
      extra = `<span class="head-note">${escapeHtml(display.frameCount)} 个展示框</span>`;
    } else if (Number(display.frameCount) > 1) {
      extra = `<span class="badge badge-group">${display.group ? "联动 · " : "自动布局 · "}${escapeHtml(display.frameCount)} 个画框</span>`;
    } else if (display.group) {
      extra = `<span class="badge badge-group" title="${escapeHtml(display.group)}">联动</span>`;
    }
    const cropText = display.kind !== "map" && (display.crop && display.crop.some((value) => value !== 0))
      ? `<span class="head-note">裁剪 ${display.crop.join("/")}%</span>`
      : "";
    return `<span class="head-note">${size}</span> ${stateBadge} ${extra} ${cropText}`;
  }

  function actionButtons(display) {
    const canRemove = state && state.server && state.server.canRemoveDisplays;
    const clearLabel = canRemove ? "删除" : "清空";
    const id = escapeHtml(display.id);
    return `<span class="row-actions">
      <button class="btn btn-ghost btn-sm" type="button" data-action="edit" data-id="${id}">编辑</button>
      <button class="btn btn-ghost-danger btn-sm" type="button" data-action="remove" data-id="${id}">${clearLabel}</button>
    </span>`;
  }

  function displayRow(display) {
    return `<tr>
      <td>${positionCell(display)}</td>
      <td>${kindBadge(display.kind)}</td>
      <td>${sourceCell(display)}</td>
      <td>${sizeAndState(display)}</td>
      <td class="col-actions">${actionButtons(display)}</td>
    </tr>`;
  }

  function setStatus(mode) {
    const dot = $("sideStatusDot");
    const text = $("sideStatusText");
    dot.classList.remove("online", "offline");
    if (mode === "online") {
      dot.classList.add("online");
      text.textContent = "已连接";
    } else if (mode === "offline") {
      dot.classList.add("offline");
      text.textContent = "连接断开";
    } else {
      text.textContent = "连接中…";
    }
  }

  function showToast(message, type) {
    const wrap = $("toastWrap");
    const toast = document.createElement("div");
    toast.className = `toast ${type || ""}`;
    toast.textContent = message;
    wrap.appendChild(toast);
    setTimeout(() => {
      toast.style.opacity = "0";
      toast.style.transform = "translateX(10px)";
      toast.style.transition = "opacity .2s ease, transform .2s ease";
      setTimeout(() => toast.remove(), 220);
    }, 3600);
  }

  async function api(path, options) {
    const config = options || {};
    const headers = new Headers(config.headers || {});
    if (token) {
      headers.set("Authorization", `Bearer ${token}`);
    }
    if (config.body && !headers.has("Content-Type")) {
      headers.set("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
    }
    let response;
    try {
      response = await fetch(path, { ...config, headers, cache: "no-store" });
    } catch (error) {
      throw new Error("无法连接到服务器管理面板");
    }
    let data = null;
    try {
      data = await response.json();
    } catch (error) {
      data = null;
    }
    if (response.status === 401) {
      const authError = new Error((data && data.message) || "访问令牌无效或已更改");
      authError.unauthorized = true;
      throw authError;
    }
    if (!response.ok || !data || data.ok === false) {
      throw new Error((data && (data.message || data.error)) || `请求失败 (${response.status})`);
    }
    return data;
  }

  function showLogin(message) {
    stopAutoRefresh();
    closeEditModal();
    closeConfirmModal();
    $("loginGate").hidden = false;
    $("app").style.display = "none";
    $("loginError").hidden = true;
    $("loginError").textContent = "";
    if (message) {
      $("loginError").textContent = message;
      $("loginError").hidden = false;
    }
    setTimeout(() => $("tokenInput").focus(), 60);
  }

  function hideLogin() {
    $("loginGate").hidden = true;
    $("app").style.display = "";
  }

  function logout() {
    token = "";
    state = null;
    sessionStorage.removeItem(TOKEN_KEY);
    showLogin();
  }

  async function loadState(silent) {
    if (loading || !token) return;
    loading = true;
    try {
      const data = await api("/api/state");
      state = data;
      hideLogin();
      setStatus("online");
      renderAll();
      startAutoRefresh();
      if (!silent) showToast("数据已刷新", "success");
    } catch (error) {
      if (error.unauthorized) {
        token = "";
        sessionStorage.removeItem(TOKEN_KEY);
        showLogin(error.message);
      } else {
        setStatus("offline");
        if (!silent) showToast(error.message, "error");
      }
    } finally {
      loading = false;
    }
  }

  function sortedDisplays() {
    if (!state || !state.displays) return [];
    return [...state.displays].sort((a, b) => {
      const worldCompare = String(a.world).localeCompare(String(b.world));
      if (worldCompare !== 0) return worldCompare;
      if (a.x !== b.x) return a.x - b.x;
      if (a.y !== b.y) return a.y - b.y;
      if (a.z !== b.z) return a.z - b.z;
      return String(a.id).localeCompare(String(b.id));
    });
  }

  function renderAll() {
    if (!state) return;
    const server = state.server;
    const panel = state.panel || {};
    setText("sideVersion", `v${server.version || "1.8.8"}`);
    setText("serverVersion", server.version || "1.8.8");
    setText("platformPill", server.platform || "Picture Wall");
    setText("navDisplayCount", String(server.frameCount || (state.displays ? state.displays.length : 0)));
    renderDashboard();
    renderDisplays();
    renderSettings();
    if (currentRoute === "map") {
      renderMap(false);
    }
  }

  function renderDashboard() {
    const server = state.server;
    const displays = sortedDisplays();
    const withImage = displays.filter((display) => display.hasImage).length;
    setText("statPlayers", String(server.onlinePlayers));
    setText("statPlayersSub", `/ ${server.maxPlayers} 最大`);
    setText("statFrames", String(server.frameCount));
    setText("statFramesSub", server.canRemoveDisplays ? "画框组" : "已加载");
    setText("statImages", String(withImage));
    setText("statImagesSub", "正在展示");
    setText("statGroups", String(server.linkedGroups || 0));

    const rows = [
      ["服务器名称", server.name || "Minecraft Server"],
      ["加载器 / 平台", server.platform || "-"],
      ["Minecraft 版本", server.minecraftVersion || "-"],
      ["运行时间", ""],
      ["管理面板", `${window.location.protocol}//${window.location.host}`],
      ["配置文件", server.configPath || "-"]
    ];
    setHtml("serverInfo", rows.map(([label, value]) => {
      const mono = label === "配置文件" || label === "管理面板";
      const content = label === "运行时间" ? '<span id="serverUptime"></span>' : escapeHtml(value);
      return `<div class="info-row"><span class="info-label">${escapeHtml(label)}</span><span class="info-value${mono ? " mono" : ""}">${content}</span></div>`;
    }).join(""));
    const uptimeEl = $("serverUptime");
    if (uptimeEl) {
      uptimeEl.textContent = formatUptime(server.uptimeSeconds);
    }

    setText("playerCountNote", `${server.onlinePlayers} / ${server.maxPlayers}`);
    const players = server.players || [];
    setHtml("playerList", players.length === 0
      ? '<span class="muted-note">当前没有玩家在线</span>'
      : players.map((name) => {
        const initial = String(name).trim().charAt(0).toUpperCase() || "?";
        return `<span class="player-chip"><span class="player-avatar">${escapeHtml(initial)}</span>${escapeHtml(name)}</span>`;
      }).join(""));

    const recent = displays.slice(0, 5);
    const recentBody = $("recentDisplays");
    const tableWrap = recentBody.closest(".table-wrap");
    if (recent.length === 0) {
      setHtml("recentDisplays", "");
      tableWrap.hidden = true;
      $("recentEmpty").hidden = false;
    } else {
      tableWrap.hidden = false;
      $("recentEmpty").hidden = true;
      setHtml("recentDisplays", recent.map((display) => `<tr>
        <td>${positionCell(display)}</td>
        <td>${kindBadge(display.kind)}</td>
        <td>${sourceCell(display)}</td>
        <td>${sizeAndState(display)}</td>
        <td class="col-actions">${actionButtons(display)}</td>
      </tr>`).join(""));
    }
  }

  function renderDisplays() {
    if (!state) return;
    const search = ($("searchInput").value || "").trim().toLowerCase();
    const filter = $("filterSelect").value;
    const displays = sortedDisplays();
    const filtered = displays.filter((display) => {
      if (filter === "with-image" && !display.hasImage) return false;
      if (filter === "empty" && display.hasImage) return false;
      if (!search) return true;
      const haystack = `${display.world} ${display.x} ${display.y} ${display.z} ${display.source} ${display.id} ${display.facing || ""} ${display.columns}x${display.rows}`.toLowerCase();
      return haystack.includes(search);
    });

    const total = displays.length;
    setText("displayCountNote", filtered.length === total
      ? `共 ${total} 个布局组`
      : `显示 ${filtered.length} / ${total} 个布局组`);

    const empty = $("displaysEmpty");
    if (filtered.length === 0) {
      setHtml("displayRows", "");
      empty.hidden = false;
      setText("displaysEmptyText", total === 0
        ? "在游戏中放置自定义画框并设置图片后，它会自动出现在这里。"
        : "没有符合当前搜索或筛选条件的画框。");
    } else {
      empty.hidden = true;
      setHtml("displayRows", filtered.map(displayRow).join(""));
    }
  }

  function populateConfigForm(config) {
    if (!config || configDirty) return;
    const enabled = $("configEnabled");
    const host = $("configHost");
    const port = $("configPort");
    const tokenInput = $("configToken");
    const enabledValue = config.enabled === false ? "false" : "true";
    if (enabled.value !== enabledValue) enabled.value = enabledValue;
    if (host.value !== (config.host || "0.0.0.0")) host.value = config.host || "0.0.0.0";
    if (port.value !== String(config.port || 8765)) port.value = String(config.port || 8765);
    if (tokenInput.value !== (config.token || "")) tokenInput.value = config.token || "";
  }

  function renderSettings() {
    const server = state.server;
    const panel = state.panel || {};
    const config = state.config || null;
    const port = window.location.port || (window.location.protocol === "https:" ? "443" : "80");
    const addresses = Array.isArray(state.addresses) ? state.addresses : [];
    const lanAddresses = addresses.length
      ? addresses.map((address) => `${window.location.protocol}//${address}:${port}`).join("  ")
      : "-";
    const panelRows = [
      ["当前面板地址", `${window.location.protocol}//${window.location.host}`],
      ["局域网访问地址", lanAddresses],
      ["配置监听地址", `${config && config.host ? config.host : panel.host || "0.0.0.0"}:${config && config.port ? config.port : panel.port || 8765}`],
      ["访问令牌", "已启用（已隐藏）"],
      ["配置文件", server.configPath || (config && config.configPath) || "-"]
    ];
    setHtml("panelInfo", panelRows.map(([label, value]) => `<div class="info-row"><span class="info-label">${escapeHtml(label)}</span><span class="info-value mono">${escapeHtml(value)}</span></div>`).join(""));
    $("configForm").hidden = !config;
    $("configUnavailable").hidden = Boolean(config);
    if (config) {
      populateConfigForm(config);
    }
    const isBukkit = /Spigot|Paper|Leaf|Bukkit/i.test(server.platform || "");
    setHtml("portHelp", isBukkit
      ? `可直接在上方修改并应用，也可以编辑 <code>plugins/PictureWall/config.yml</code> 中 <code>web-panel</code> 后执行 <code>/picturewall reload</code>。`
      : `可直接在上方修改并应用，也可以编辑 <code>config/picturewall-web.properties</code> 后重启服务器生效。`);

    const aboutRows = [
      ["插件 / 模组版本", `v${server.version || "1.8.8"}`],
      ["平台", server.platform || "-"],
      ["Minecraft", server.minecraftVersion || "-"],
      ["画框数量", String(server.frameCount)],
      ["项目地址", "github.com/TangYuxin1230/picturewall"]
    ];
    setHtml("aboutInfo", aboutRows.map(([label, value]) => `<div class="info-row"><span class="info-label">${escapeHtml(label)}</span><span class="info-value${label === "项目地址" ? " mono" : ""}">${escapeHtml(value)}</span></div>`).join(""));
  }

  /* ---------- 2D map ---------- */

  const mapImages = new Map();
  let mapState = null;
  let mapRuntime = null;
  const MAP_TERRAIN_RESOLUTION = 80;
  const MAP_TERRAIN_PADDING = 24;
  const MAP_TERRAIN_MIN_SPAN = 64;
  const MAP_TERRAIN_TTL_MS = 45000;
  const MAP_TERRAIN_RETRY_MS = 15000;
  const MAP_TERRAIN_CACHE_LIMIT = 10;
  const MAP_TERRAIN_MODES = ["off", "biome", "block"];
  const mapTerrainCache = new Map();
  const mapTerrainState = { key: "", active: null, timer: 0 };
  const BIOME_NAMES = {
    ocean: "海洋", deep_ocean: "深海", cold_ocean: "冷水海洋", deep_cold_ocean: "冷水深海",
    frozen_ocean: "冻洋", deep_frozen_ocean: "封冻深海", lukewarm_ocean: "温水海洋", deep_lukewarm_ocean: "温水深海",
    warm_ocean: "暖水海洋", river: "河流", frozen_river: "冻河",
    plains: "平原", sunflower_plains: "向日葵平原", meadow: "草甸", snowy_plains: "雪原", ice_spikes: "冰刺之地",
    beach: "沙滩", snowy_beach: "积雪沙滩", desert: "沙漠", badlands: "恶地", eroded_badlands: "风蚀恶地",
    wooded_badlands: "疏林恶地", forest: "森林", flower_forest: "繁花森林", birch_forest: "桦木森林",
    old_growth_birch_forest: "原始桦木森林", dark_forest: "黑森林", taiga: "针叶林", old_growth_pine_taiga: "原始松木针叶林",
    old_growth_spruce_taiga: "原始云杉针叶林", snowy_taiga: "积雪针叶林", grove: "雪林", snowy_slopes: "积雪山坡",
    jagged_peaks: "尖峭山峰", frozen_peaks: "冰封山峰", stony_peaks: "裸岩山峰", stony_shore: "石岸",
    windswept_gravelly_hills: "风袭沙砾丘陵", windswept_hills: "风袭丘陵", windswept_forest: "风袭森林",
    windswept_savanna: "风袭热带草原", jungle: "丛林", sparse_jungle: "稀疏丛林", bamboo_jungle: "竹林",
    savanna: "热带草原", savanna_plateau: "热带高原", swamp: "沼泽", mangrove_swamp: "红树林沼泽",
    cherry_grove: "樱花树林", pale_garden: "苍白之园", lush_caves: "繁茂洞穴", dripstone_caves: "溶洞",
    deep_dark: "深暗之域", the_void: "虚空", the_end: "末地", end_highlands: "末地高地", end_midlands: "末地内陆",
    small_end_islands: "末地小型岛屿", end_barrens: "末地荒地", nether_wastes: "下界荒地", crimson_forest: "绯红森林",
    warped_forest: "诡异森林", soul_sand_valley: "灵魂沙峡谷", basalt_deltas: "玄武岩三角洲"
  };

  function biomeDisplayName(id) {
    const path = String(id || "").replace(/^[^:]*:/, "").replace(/^[^/]*\//, "");
    if (BIOME_NAMES[path]) return BIOME_NAMES[path];
    return path.split("_").map((part) => part.charAt(0).toUpperCase() + part.slice(1)).join(" ");
  }

  function mapWorldLabel(world) {
    if (!world) return "未知维度";
    if (world === "minecraft:overworld") return "主世界";
    if (world === "minecraft:the_nether") return "下界";
    if (world === "minecraft:the_end") return "末地";
    return String(world).replace(/^minecraft:/, "");
  }

  function mapSourceLabel(display) {
    const source = display.source || "";
    if (!source) return "未设置画面";
    if (source.startsWith("local:")) return `本地 · ${source.slice(6)}`;
    return source;
  }

  function mapFacingLabel(facing) {
    const labels = { north: "朝北", south: "朝南", east: "朝东", west: "朝西" };
    return labels[String(facing || "").toLowerCase()] || "";
  }

  function mapWorlds() {
    const worlds = [];
    for (const display of state && state.displays ? state.displays : []) {
      const world = display.world || "unknown";
      if (!worlds.includes(world)) worlds.push(world);
    }
    return worlds;
  }

  function ensureMapState() {
    const worlds = mapWorlds();
    if (!mapState) {
      mapState = { world: null, k: 0, tx: 0, ty: 0, fittedWorld: "", selectedId: null, terrainMode: null };
    }
    if (!mapState.world || !worlds.includes(mapState.world)) {
      mapState.world = worlds[0] || null;
      mapState.k = 0;
      mapState.tx = 0;
      mapState.ty = 0;
      mapState.fittedWorld = "";
    }
    return mapState;
  }

  function mapDisplays() {
    if (!mapState || !mapState.world || !state) return [];
    return state.displays.filter((display) => (display.world || "unknown") === mapState.world);
  }

  function mapFootprint(display) {
    const facing = String(display.facing || "").toLowerCase();
    const columns = Math.max(1, Number(display.columns) || 1);
    const rows = Math.max(1, Number(display.rows) || 1);
    let x0 = display.x;
    let x1 = display.x;
    let z0 = display.z;
    let z1 = display.z;
    if (facing === "north") {
      x0 = display.x - columns + 1;
    } else if (facing === "east") {
      z0 = display.z - columns + 1;
    } else if (facing === "west") {
      z1 = display.z + columns - 1;
    } else {
      x1 = display.x + columns - 1;
    }
    return { x0, x1, z0, z1, columns, rows, facing };
  }

  function mapTerrainMode() {
    const map = ensureMapState();
    if (MAP_TERRAIN_MODES.includes(map.terrainMode)) return map.terrainMode;
    return map.terrain === false ? "off" : "biome";
  }

  function setMapTerrainMode(mode) {
    const map = ensureMapState();
    map.terrainMode = MAP_TERRAIN_MODES.includes(mode) ? mode : "biome";
    map.terrain = map.terrainMode !== "off";
  }

  function displayTerrainBounds() {
    const displays = mapDisplays();
    if (displays.length === 0) return null;
    let minX = Infinity;
    let maxX = -Infinity;
    let minZ = Infinity;
    let maxZ = -Infinity;
    for (const display of displays) {
      const footprint = mapFootprint(display);
      minX = Math.min(minX, footprint.x0);
      maxX = Math.max(maxX, footprint.x1);
      minZ = Math.min(minZ, footprint.z0);
      maxZ = Math.max(maxZ, footprint.z1);
    }
    minX -= MAP_TERRAIN_PADDING;
    maxX += MAP_TERRAIN_PADDING;
    minZ -= MAP_TERRAIN_PADDING;
    maxZ += MAP_TERRAIN_PADDING;
    const widen = (min, max) => {
      const span = max - min + 1;
      if (span >= MAP_TERRAIN_MIN_SPAN) return [min, max];
      const extra = Math.ceil((MAP_TERRAIN_MIN_SPAN - span) / 2);
      return [min - extra, max + extra];
    };
    [minX, maxX] = widen(minX, maxX);
    [minZ, maxZ] = widen(minZ, maxZ);
    return { x0: Math.floor(minX), z0: Math.floor(minZ), x1: Math.ceil(maxX), z1: Math.ceil(maxZ) };
  }

  function viewportTerrainBounds(runtime, map) {
    const k = Math.max(0.0001, map.k || 1);
    const xMin = -map.tx / k;
    const xMax = (runtime.width - map.tx) / k;
    const zMin = -map.ty / k;
    const zMax = (runtime.height - map.ty) / k;
    const padX = Math.max(8, (xMax - xMin) * 0.12);
    const padZ = Math.max(8, (zMax - zMin) * 0.12);
    const minX = xMin - padX;
    const maxX = xMax + padX;
    const minZ = zMin - padZ;
    const maxZ = zMax + padZ;
    const spanX = Math.max(1, maxX - minX);
    const spanZ = Math.max(1, maxZ - minZ);
    let step = 1;
    while (Math.max(spanX, spanZ) / step > 128 && step < 32) step *= 2;
    const limit = Math.min(128, Math.floor(4096 / step));
    const columns = Math.min(limit, Math.max(1, Math.ceil(spanX / step) + 1));
    const rows = Math.min(limit, Math.max(1, Math.ceil(spanZ / step) + 1));
    const x0 = Math.floor(minX / step) * step;
    const z0 = Math.floor(minZ / step) * step;
    return {
      x0,
      z0,
      x1: x0 + columns * step - 1,
      z1: z0 + rows * step - 1,
      step,
      resolution: Math.max(8, Math.min(128, Math.max(columns, rows)))
    };
  }

  function decodeTerrainBytes(text) {
    const binary = atob(String(text || ""));
    const bytes = new Uint8Array(binary.length);
    for (let index = 0; index < binary.length; index += 1) {
      bytes[index] = binary.charCodeAt(index);
    }
    return bytes;
  }

  function buildTerrainCanvas(data, mode) {
    const columns = Number(data.columns) || 0;
    const rows = Number(data.rows) || 0;
    const step = Math.max(1, Number(data.step) || 1);
    if (columns <= 0 || rows <= 0) return null;
    const cells = columns * rows;
    const heightBytes = decodeTerrainBytes(data.heights);
    const colorBytes = decodeTerrainBytes(data.colors);
    const biomeBytes = decodeTerrainBytes(data.biomeIndex);
    const palette = Array.isArray(data.biomes) ? data.biomes.map((entry) => {
      const color = Number(entry && entry.color) || 0;
      return {
        id: String((entry && entry.id) || ""),
        rgb: [(color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF]
      };
    }) : [];
    const hasHeights = heightBytes.length >= cells * 2;
    const hasColors = colorBytes.length >= cells * 3;
    const hasBiomes = biomeBytes.length >= cells && palette.length > 0;
    const useBiome = mode === "biome" && hasBiomes;
    if (!useBiome && !hasColors) return null;
    const heights = new Int16Array(cells);
    if (hasHeights) {
      for (let index = 0; index < cells; index += 1) {
        heights[index] = ((heightBytes[index * 2] | (heightBytes[index * 2 + 1] << 8)) << 16) >> 16;
      }
    }
    const unknownHeight = -32768;
    const heightAt = (column, row) => heights[
      Math.max(0, Math.min(rows - 1, row)) * columns + Math.max(0, Math.min(columns - 1, column))
    ];
    const canvas = document.createElement("canvas");
    canvas.width = columns;
    canvas.height = rows;
    const context = canvas.getContext("2d");
    const pixels = context.createImageData(columns, rows);
    const data8 = pixels.data;
    const counts = new Map();
    for (let row = 0; row < rows; row += 1) {
      for (let column = 0; column < columns; column += 1) {
        const index = row * columns + column;
        const offset = index * 4;
        let red;
        let green;
        let blue;
        if (useBiome) {
          const slot = biomeBytes[index];
          const entry = slot === 255 ? null : palette[slot];
          if (!entry) {
            data8[offset + 3] = 0;
            continue;
          }
          red = entry.rgb[0];
          green = entry.rgb[1];
          blue = entry.rgb[2];
          counts.set(slot, (counts.get(slot) || 0) + 1);
        } else {
          if (hasHeights && heights[index] === unknownHeight) {
            data8[offset + 3] = 0;
            continue;
          }
          red = colorBytes[index * 3];
          green = colorBytes[index * 3 + 1];
          blue = colorBytes[index * 3 + 2];
        }
        let shade = 1;
        if (hasHeights && heights[index] !== unknownHeight) {
          const height = heights[index];
          const left = heightAt(column - 1, row) === unknownHeight ? height : heightAt(column - 1, row);
          const right = heightAt(column + 1, row) === unknownHeight ? height : heightAt(column + 1, row);
          const up = heightAt(column, row - 1) === unknownHeight ? height : heightAt(column, row - 1);
          const down = heightAt(column, row + 1) === unknownHeight ? height : heightAt(column, row + 1);
          const slopeX = (right - left) / (2 * step);
          const slopeZ = (down - up) / (2 * step);
          const rawShade = (1 + slopeX + slopeZ) / Math.sqrt(1 + slopeX * slopeX + slopeZ * slopeZ);
          shade = Math.max(0.72, Math.min(1.32, 1 + (rawShade - 1) * 0.55));
        }
        data8[offset] = Math.max(0, Math.min(255, Math.round(red * shade)));
        data8[offset + 1] = Math.max(0, Math.min(255, Math.round(green * shade)));
        data8[offset + 2] = Math.max(0, Math.min(255, Math.round(blue * shade)));
        data8[offset + 3] = 255;
      }
    }
    context.putImageData(pixels, 0, 0);
    const biomeCounts = [...counts.entries()]
      .map(([slot, count]) => ({
        id: palette[slot].id,
        color: `rgb(${palette[slot].rgb[0]}, ${palette[slot].rgb[1]}, ${palette[slot].rgb[2]})`,
        count
      }))
      .sort((left, right) => right.count - left.count);
    return {
      canvas,
      originX: Number(data.originX) || 0,
      originZ: Number(data.originZ) || 0,
      step,
      columns,
      rows,
      useBiome,
      biomeCounts
    };
  }

  function terrainCacheKey(mode, world, bounds) {
    return `${mode}|${world}|${bounds.x0}|${bounds.z0}|${bounds.x1}|${bounds.z1}|${bounds.step || 0}`;
  }

  function mapTerrainStatusText() {
    const mode = mapTerrainMode();
    if (mode === "off") return "地形已关闭";
    const world = (mapState && mapState.world) || "";
    const active = mapTerrainState.active;
    if (active && active.image && active.world === world && active.mode === mode) {
      const label = active.image.useBiome ? "群系" : "地形";
      return `${label} ${active.image.columns}×${active.image.rows} · 每格 ${active.image.step} 格`;
    }
    const pending = mapTerrainCache.get(mapTerrainState.key);
    if (pending && pending.failed) return "地形不可用";
    return "正在加载地形…";
  }

  function renderMapBiomeLegend() {
    const container = $("mapBiomeLegend");
    if (!container) return;
    const world = (mapState && mapState.world) || "";
    const active = mapTerrainState.active;
    const available = mapTerrainMode() === "biome" && active && active.image && active.world === world
      && active.image.biomeCounts && active.image.biomeCounts.length > 0;
    const html = available
      ? active.image.biomeCounts.slice(0, 8).map((item) =>
        `<span class="map-legend-item"><i class="map-swatch" style="background:${item.color}"></i>${escapeHtml(biomeDisplayName(item.id))}</span>`
      ).join("")
      : "";
    if (container.innerHTML !== html) container.innerHTML = html;
  }

  function updateMapTerrainStatus() {
    const element = $("mapTerrainStatus");
    if (element) element.textContent = mapTerrainStatusText();
    document.querySelectorAll("#mapTerrainModes button").forEach((button) => {
      button.classList.toggle("active", button.getAttribute("data-mode") === mapTerrainMode());
    });
    renderMapBiomeLegend();
  }

  function scheduleMapTerrainRefresh(delay) {
    if (mapTerrainState.timer) clearTimeout(mapTerrainState.timer);
    mapTerrainState.timer = setTimeout(() => {
      mapTerrainState.timer = 0;
      ensureMapTerrain();
    }, typeof delay === "number" ? delay : 180);
  }

  function ensureMapTerrain() {
    if (!state || currentRoute !== "map" || !mapRuntime) return;
    const map = ensureMapState();
    const mode = mapTerrainMode();
    const world = map.world || "";
    if (mode === "off" || !world) {
      updateMapTerrainStatus();
      return;
    }
    const bounds = mode === "biome" ? viewportTerrainBounds(mapRuntime, map) : displayTerrainBounds();
    if (!bounds) {
      updateMapTerrainStatus();
      return;
    }
    const key = terrainCacheKey(mode, world, bounds);
    mapTerrainState.key = key;
    let entry = mapTerrainCache.get(key);
    if (entry && entry.image) {
      mapTerrainState.active = entry;
      updateMapTerrainStatus();
      requestMapDraw();
      if (Date.now() - (entry.at || 0) < MAP_TERRAIN_TTL_MS) return;
    } else if (entry && entry.loading) {
      updateMapTerrainStatus();
      return;
    } else if (entry && entry.failed && Date.now() - (entry.at || 0) < MAP_TERRAIN_RETRY_MS) {
      updateMapTerrainStatus();
      return;
    }
    if (!entry) {
      entry = { key, mode, world, loading: true, at: Date.now(), failed: false, image: null };
      mapTerrainCache.set(key, entry);
      while (mapTerrainCache.size > MAP_TERRAIN_CACHE_LIMIT) {
        const oldestKey = mapTerrainCache.keys().next().value;
        if (oldestKey === key) break;
        mapTerrainCache.delete(oldestKey);
      }
    } else {
      entry.loading = true;
      entry.failed = false;
      entry.at = Date.now();
    }
    const resolution = bounds.resolution || MAP_TERRAIN_RESOLUTION;
    const query = `world=${encodeURIComponent(world)}&x0=${bounds.x0}&z0=${bounds.z0}&x1=${bounds.x1}&z1=${bounds.z1}&res=${resolution}${bounds.step ? `&step=${bounds.step}` : ""}`;
    updateMapTerrainStatus();
    api(`/api/terrain?${query}`).then((data) => {
      entry.loading = false;
      entry.at = Date.now();
      entry.failed = false;
      entry.image = buildTerrainCanvas(data, mode);
      if (mapTerrainState.key === key) {
        if (entry.image) mapTerrainState.active = entry;
        updateMapTerrainStatus();
      }
      requestMapDraw();
    }).catch(() => {
      entry.loading = false;
      entry.at = Date.now();
      entry.failed = true;
      if (mapTerrainState.key === key) updateMapTerrainStatus();
    });
  }

  function renderMap(resetView) {
    if (!state) return;
    const map = ensureMapState();
    const worlds = mapWorlds();
    const displays = mapDisplays();
    setHtml("mapWorldTabs", worlds.length === 0
      ? '<span class="map-world-empty">暂无维度</span>'
      : worlds.map((world) => `<button class="${world === map.world ? "active" : ""}" type="button" data-action="map-world" data-world="${escapeHtml(world)}">${escapeHtml(mapWorldLabel(world))}</button>`).join(""));
    const terrainMode = mapTerrainMode();
    const terrainLabels = { off: "关闭", biome: "群系", block: "方块" };
    setHtml("mapTerrainModes", MAP_TERRAIN_MODES.map((mode) =>
      `<button class="${mode === terrainMode ? "active" : ""}" type="button" data-action="map-terrain-mode" data-mode="${mode}" title="${mode === "biome" ? "像种子地图一样按生物群系着色（未加载区块同样可见）" : mode === "block" ? "按实际顶部方块地图颜色着色（仅已加载区块）" : "不绘制地形"}">${terrainLabels[mode]}</button>`
    ).join(""));
    const withImage = displays.filter((display) => display.hasImage).length;
    setText("mapSummary", `${displays.length} 个布局组 · ${withImage} 个已设置`);
    const empty = $("mapEmpty");
    if (empty) empty.hidden = displays.length > 0;
    updateMapTerrainStatus();
    mountMap(Boolean(resetView));
  }

  function resizeMapCanvas() {
    if (!mapRuntime) return;
    const rect = mapRuntime.stage.getBoundingClientRect();
    mapRuntime.width = Math.max(1, Math.round(rect.width));
    mapRuntime.height = Math.max(1, Math.round(rect.height));
    mapRuntime.dpr = Math.max(1, Math.min(2, window.devicePixelRatio || 1));
    mapRuntime.canvas.width = Math.round(mapRuntime.width * mapRuntime.dpr);
    mapRuntime.canvas.height = Math.round(mapRuntime.height * mapRuntime.dpr);
    mapRuntime.canvas.style.width = `${mapRuntime.width}px`;
    mapRuntime.canvas.style.height = `${mapRuntime.height}px`;
  }

  function fitMapToDisplays(redraw) {
    const map = ensureMapState();
    if (!mapRuntime) return;
    const width = mapRuntime.width;
    const height = mapRuntime.height;
    const displays = mapDisplays();
    if (!displays.length || width <= 1 || height <= 1) {
      map.k = 1;
      map.tx = width / 2;
      map.ty = height / 2;
      map.fittedWorld = map.world || "";
      if (redraw) requestMapDraw();
      return;
    }
    let minX = Infinity;
    let maxX = -Infinity;
    let minZ = Infinity;
    let maxZ = -Infinity;
    for (const display of displays) {
      const footprint = mapFootprint(display);
      minX = Math.min(minX, footprint.x0);
      maxX = Math.max(maxX, footprint.x1 + 1);
      minZ = Math.min(minZ, footprint.z0);
      maxZ = Math.max(maxZ, footprint.z1 + 1);
    }
    const pad = 64;
    const spanX = Math.max(1, maxX - minX);
    const spanZ = Math.max(1, maxZ - minZ);
    const k = Math.min((width - pad * 2) / spanX, (height - pad * 2) / spanZ);
    map.k = Math.max(0.02, Math.min(20, k));
    map.tx = width / 2 - ((minX + maxX) / 2) * map.k;
    map.ty = height / 2 - ((minZ + maxZ) / 2) * map.k;
    map.fittedWorld = map.world || "";
    if (redraw) {
      requestMapDraw();
      scheduleMapTerrainRefresh();
    }
  }

  function zoomMap(factor) {
    const map = ensureMapState();
    if (!mapRuntime || !map.k) return;
    const cx = mapRuntime.width / 2;
    const cy = mapRuntime.height / 2;
    const k = Math.max(0.02, Math.min(64, map.k * factor));
    map.tx = cx - (cx - map.tx) * (k / map.k);
    map.ty = cy - (cy - map.ty) * (k / map.k);
    map.k = k;
    requestMapDraw();
    scheduleMapTerrainRefresh();
  }

  function requestMapDraw() {
    if (!mapRuntime || mapRuntime.raf) return;
    mapRuntime.raf = requestAnimationFrame(() => {
      mapRuntime.raf = 0;
      drawMap();
    });
  }

  function roundRectPath(ctx, x, y, width, height, radius) {
    const r = Math.max(0, Math.min(radius, Math.min(width, height) / 2));
    ctx.beginPath();
    ctx.moveTo(x + r, y);
    ctx.lineTo(x + width - r, y);
    ctx.quadraticCurveTo(x + width, y, x + width, y + r);
    ctx.lineTo(x + width, y + height - r);
    ctx.quadraticCurveTo(x + width, y + height, x + width - r, y + height);
    ctx.lineTo(x + r, y + height);
    ctx.quadraticCurveTo(x, y + height, x, y + height - r);
    ctx.lineTo(x, y + r);
    ctx.quadraticCurveTo(x, y, x + r, y);
    ctx.closePath();
  }

  function mapImageFor(display) {
    if (!display.hasImage) return null;
    const source = String(display.source || "");
    if (!/^https?:\/\//i.test(source)) return null;
    let entry = mapImages.get(source);
    if (!entry) {
      const img = new Image();
      entry = { img, ready: false, failed: false };
      img.decoding = "async";
      img.addEventListener("load", () => {
        entry.ready = true;
        requestMapDraw();
      });
      img.addEventListener("error", () => {
        entry.failed = true;
      });
      img.src = source;
      mapImages.set(source, entry);
    }
    return entry.ready ? entry.img : null;
  }

  function drawMap() {
    if (!mapRuntime || !mapState) return;
    const { ctx, width, height, dpr } = mapRuntime;
    if (!ctx || width <= 1 || height <= 1) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, width, height);

    const background = ctx.createLinearGradient(0, 0, 0, height);
    background.addColorStop(0, "#15161a");
    background.addColorStop(1, "#101114");
    ctx.fillStyle = background;
    ctx.fillRect(0, 0, width, height);

    const k = mapState.k || 1;
    const tx = mapState.tx;
    const ty = mapState.ty;
    const toScreenX = (worldX) => tx + worldX * k;
    const toScreenY = (worldZ) => ty + worldZ * k;
    const xMin = -tx / k;
    const xMax = (width - tx) / k;
    const zMin = -ty / k;
    const zMax = (height - ty) / k;

    const terrainMode = mapTerrainMode();
    const activeTerrain = mapTerrainState.active;
    const terrainVisible = terrainMode !== "off" && activeTerrain && activeTerrain.image
      && activeTerrain.world === (mapState.world || "") && activeTerrain.mode === terrainMode;
    if (terrainVisible) {
      const image = activeTerrain.image;
      ctx.save();
      ctx.imageSmoothingEnabled = true;
      ctx.globalAlpha = 0.96;
      ctx.drawImage(
        image.canvas,
        toScreenX(image.originX),
        toScreenY(image.originZ),
        image.columns * image.step * k,
        image.rows * image.step * k
      );
      ctx.restore();
    }

    const drawGrid = (size, color) => {
      if (size * k < 6) return;
      ctx.beginPath();
      ctx.strokeStyle = color;
      ctx.lineWidth = 1;
      for (let x = Math.floor(xMin / size) * size; x <= xMax; x += size) {
        const sx = Math.round(toScreenX(x)) + 0.5;
        ctx.moveTo(sx, 0);
        ctx.lineTo(sx, height);
      }
      for (let z = Math.floor(zMin / size) * size; z <= zMax; z += size) {
        const sy = Math.round(toScreenY(z)) + 0.5;
        ctx.moveTo(0, sy);
        ctx.lineTo(width, sy);
      }
      ctx.stroke();
    };

    const steps = [1, 2, 4, 8, 16, 32, 64, 128, 256, 512, 1024, 2048];
    let labelStep = steps[steps.length - 1];
    for (const candidate of steps) {
      if (candidate * k >= 84) {
        labelStep = candidate;
        break;
      }
    }
    if (k >= 4) drawGrid(1, "rgba(255, 255, 255, 0.035)");
    drawGrid(16, "rgba(255, 255, 255, 0.055)");
    drawGrid(labelStep, "rgba(248, 157, 19, 0.1)");

    ctx.font = '11px "JetBrains Mono", Consolas, monospace';
    ctx.fillStyle = "rgba(236, 233, 228, 0.42)";
    ctx.textBaseline = "top";
    for (let x = Math.floor(xMin / labelStep) * labelStep; x <= xMax; x += labelStep) {
      ctx.fillText(String(x), toScreenX(x) + 5, 6);
    }
    for (let z = Math.floor(zMin / labelStep) * labelStep; z <= zMax; z += labelStep) {
      ctx.fillText(String(z), 6, toScreenY(z) + 5);
    }

    mapRuntime.markers = [];
    for (const display of mapDisplays()) {
      const footprint = mapFootprint(display);
      const minPx = 12;
      let sx = toScreenX(footprint.x0);
      let sy = toScreenY(footprint.z0);
      let w = (footprint.x1 - footprint.x0 + 1) * k;
      let d = (footprint.z1 - footprint.z0 + 1) * k;
      if (w < minPx) {
        sx -= (minPx - w) / 2;
        w = minPx;
      }
      if (d < minPx) {
        sy -= (minPx - d) / 2;
        d = minPx;
      }
      const selected = mapState.selectedId === display.id;
      const hovered = mapRuntime.hoverId === display.id;
      const radius = Math.min(5, Math.min(w, d) / 4);

      ctx.save();
      if (selected || hovered) {
        ctx.shadowColor = selected ? "rgba(248, 157, 19, 0.6)" : "rgba(255, 255, 255, 0.28)";
        ctx.shadowBlur = selected ? 16 : 10;
      } else if (terrainVisible) {
        ctx.shadowColor = "rgba(0, 0, 0, 0.55)";
        ctx.shadowBlur = 8;
      }
      roundRectPath(ctx, sx, sy, w, d, radius);
      ctx.fillStyle = display.hasImage ? "rgba(248, 157, 19, 0.2)" : "rgba(148, 141, 132, 0.12)";
      ctx.fill();
      ctx.restore();

      const image = mapImageFor(display);
      if (image && w >= 14 && d >= 14) {
        ctx.save();
        roundRectPath(ctx, sx, sy, w, d, radius);
        ctx.clip();
        const scale = Math.max(w / image.naturalWidth, d / image.naturalHeight);
        const dw = image.naturalWidth * scale;
        const dh = image.naturalHeight * scale;
        ctx.drawImage(image, sx + (w - dw) / 2, sy + (d - dh) / 2, dw, dh);
        ctx.restore();
      }

      ctx.save();
      roundRectPath(ctx, sx + 0.5, sy + 0.5, Math.max(1, w - 1), Math.max(1, d - 1), radius);
      ctx.lineWidth = selected ? 2 : 1;
      if (display.hasImage) {
        ctx.strokeStyle = selected ? "#ffc766" : hovered ? "rgba(255, 255, 255, 0.85)" : "rgba(248, 157, 19, 0.8)";
      } else {
        ctx.setLineDash([4, 3]);
        ctx.strokeStyle = selected ? "#ffc766" : hovered ? "rgba(255, 255, 255, 0.7)" : "rgba(148, 141, 132, 0.6)";
      }
      ctx.stroke();
      ctx.restore();

      if ((w >= 18 || d >= 18) && footprint.facing) {
        const cx = sx + w / 2;
        const cy = sy + d / 2;
        const size = Math.min(5, Math.min(w, d) / 3);
        ctx.save();
        ctx.fillStyle = selected || hovered ? "#fff1d6" : "rgba(236, 233, 228, 0.85)";
        ctx.beginPath();
        if (footprint.facing === "north") {
          ctx.moveTo(cx, sy + 1);
          ctx.lineTo(cx - size, sy + 1 + size * 1.3);
          ctx.lineTo(cx + size, sy + 1 + size * 1.3);
        } else if (footprint.facing === "south") {
          ctx.moveTo(cx, sy + d - 1);
          ctx.lineTo(cx - size, sy + d - 1 - size * 1.3);
          ctx.lineTo(cx + size, sy + d - 1 - size * 1.3);
        } else if (footprint.facing === "east") {
          ctx.moveTo(sx + w - 1, cy);
          ctx.lineTo(sx + w - 1 - size * 1.3, cy - size);
          ctx.lineTo(sx + w - 1 - size * 1.3, cy + size);
        } else if (footprint.facing === "west") {
          ctx.moveTo(sx + 1, cy);
          ctx.lineTo(sx + 1 + size * 1.3, cy - size);
          ctx.lineTo(sx + 1 + size * 1.3, cy + size);
        }
        ctx.closePath();
        ctx.fill();
        ctx.restore();
      }

      mapRuntime.markers.push({ display, x: sx, y: sy, w, d });
    }

    let scaleBlocks = 1;
    for (const candidate of [1, 2, 4, 8, 16, 32, 64, 128, 256, 512, 1024, 2048]) {
      if (candidate * k <= 150) scaleBlocks = candidate;
    }
    const scalePx = scaleBlocks * k;
    const barX = width - scalePx - 22;
    const barY = height - 24;
    ctx.save();
    ctx.strokeStyle = "rgba(236, 233, 228, 0.55)";
    ctx.lineWidth = 1.4;
    ctx.beginPath();
    ctx.moveTo(barX, barY - 6);
    ctx.lineTo(barX, barY);
    ctx.lineTo(barX + scalePx, barY);
    ctx.lineTo(barX + scalePx, barY - 6);
    ctx.stroke();
    ctx.fillStyle = "rgba(236, 233, 228, 0.65)";
    ctx.textBaseline = "bottom";
    ctx.fillText(`${scaleBlocks} 格`, barX, barY - 8);
    ctx.restore();
  }

  function mapHitTest(runtime, clientX, clientY) {
    const rect = runtime.canvas.getBoundingClientRect();
    const x = clientX - rect.left;
    const y = clientY - rect.top;
    for (let index = runtime.markers.length - 1; index >= 0; index -= 1) {
      const marker = runtime.markers[index];
      const padX = marker.w < 18 ? (18 - marker.w) / 2 : 0;
      const padY = marker.d < 18 ? (18 - marker.d) / 2 : 0;
      if (x >= marker.x - padX && x <= marker.x + marker.w + padX
        && y >= marker.y - padY && y <= marker.y + marker.d + padY) {
        return marker.display;
      }
    }
    return null;
  }

  function showMapTooltip(runtime, display, clientX, clientY) {
    const tooltip = $("mapTooltip");
    if (!tooltip || !display) return;
    const facing = mapFacingLabel(display.facing);
    const location = `${mapWorldLabel(display.world)} · ${display.x}, ${display.y}, ${display.z}${facing ? ` · ${facing}` : ""}`;
    tooltip.innerHTML = `<strong>${escapeHtml(mapSourceLabel(display))}</strong>
      <span>${escapeHtml(location)}</span>
      <span>${display.columns} × ${display.rows} 布局 · ${display.frameCount || 1} 个画框${display.group ? " · 联动组" : ""}</span>
      <em>点击编辑画面</em>`;
    tooltip.hidden = false;
    const rect = runtime.stage.getBoundingClientRect();
    const x = clientX - rect.left + 16;
    const y = clientY - rect.top + 16;
    const maxX = rect.width - tooltip.offsetWidth - 10;
    const maxY = rect.height - tooltip.offsetHeight - 10;
    tooltip.style.left = `${Math.max(10, Math.min(maxX, x))}px`;
    tooltip.style.top = `${Math.max(10, Math.min(maxY, y))}px`;
  }

  function hideMapTooltip() {
    const tooltip = $("mapTooltip");
    if (tooltip) tooltip.hidden = true;
  }

  function bindMapEvents(runtime) {
    const canvas = runtime.canvas;
    canvas.addEventListener("wheel", (event) => {
      event.preventDefault();
      const map = ensureMapState();
      const rect = canvas.getBoundingClientRect();
      const cx = event.clientX - rect.left;
      const cy = event.clientY - rect.top;
      const factor = Math.exp(-event.deltaY * 0.0015);
      const k = Math.max(0.02, Math.min(64, map.k * factor));
      map.tx = cx - (cx - map.tx) * (k / map.k);
      map.ty = cy - (cy - map.ty) * (k / map.k);
      map.k = k;
      requestMapDraw();
      scheduleMapTerrainRefresh();
    }, { passive: false });

    canvas.addEventListener("pointerdown", (event) => {
      if (event.button !== 0) return;
      const map = ensureMapState();
      runtime.dragging = true;
      runtime.moved = false;
      runtime.start = { x: event.clientX, y: event.clientY, tx: map.tx, ty: map.ty };
      canvas.setPointerCapture(event.pointerId);
      canvas.classList.add("dragging");
      hideMapTooltip();
    });

    canvas.addEventListener("pointermove", (event) => {
      const map = ensureMapState();
      if (runtime.dragging) {
        const dx = event.clientX - runtime.start.x;
        const dy = event.clientY - runtime.start.y;
        if (Math.abs(dx) + Math.abs(dy) > 3) runtime.moved = true;
        map.tx = runtime.start.tx + dx;
        map.ty = runtime.start.ty + dy;
        requestMapDraw();
        return;
      }
      const hit = mapHitTest(runtime, event.clientX, event.clientY);
      const hoverId = hit ? hit.id : null;
      if (hoverId !== runtime.hoverId) {
        runtime.hoverId = hoverId;
        requestMapDraw();
      }
      canvas.style.cursor = hit ? "pointer" : "grab";
      if (hit) {
        showMapTooltip(runtime, hit, event.clientX, event.clientY);
      } else {
        hideMapTooltip();
      }
    });

    const endDrag = (event) => {
      if (!runtime.dragging) return;
      runtime.dragging = false;
      canvas.classList.remove("dragging");
      try {
        canvas.releasePointerCapture(event.pointerId);
      } catch (error) {
        // pointer capture already released
      }
      if (runtime.moved) {
        scheduleMapTerrainRefresh();
        return;
      }
      const hit = mapHitTest(runtime, event.clientX, event.clientY);
      if (hit) {
        const map = ensureMapState();
        map.selectedId = hit.id;
        requestMapDraw();
        hideMapTooltip();
        openEditModal(hit.id);
      }
    };
    canvas.addEventListener("pointerup", endDrag);
    canvas.addEventListener("pointercancel", () => {
      runtime.dragging = false;
      canvas.classList.remove("dragging");
    });
    canvas.addEventListener("pointerleave", () => {
      if (runtime.hoverId !== null) {
        runtime.hoverId = null;
        requestMapDraw();
      }
      hideMapTooltip();
    });
    canvas.addEventListener("dblclick", () => fitMapToDisplays(true));
  }

  function mountMap(resetView) {
    const canvas = $("mapCanvas");
    const stage = $("mapStage");
    if (!canvas || !stage) return;
    if (!mapRuntime || mapRuntime.canvas !== canvas) {
      mapRuntime = {
        canvas,
        stage,
        ctx: canvas.getContext("2d"),
        width: 0,
        height: 0,
        dpr: 1,
        markers: [],
        hoverId: null,
        dragging: false,
        moved: false,
        start: { x: 0, y: 0, tx: 0, ty: 0 },
        raf: 0
      };
      bindMapEvents(mapRuntime);
    }
    resizeMapCanvas();
    const map = ensureMapState();
    if (resetView || !map.k || map.fittedWorld !== (map.world || "")) {
      fitMapToDisplays(false);
    }
    ensureMapTerrain();
    updateMapTerrainStatus();
    requestMapDraw();
  }

  function applyRoute() {
    let route = String(window.location.hash || "").replace(/^#\/?/, "");
    if (!ROUTES[route]) route = "dashboard";
    currentRoute = route;
    Object.keys(ROUTES).forEach((key) => {
      const page = $(`page-${key}`);
      if (page) page.hidden = key !== route;
    });
    document.querySelectorAll(".nav-item").forEach((item) => {
      item.classList.toggle("active", item.dataset.route === route);
    });
    $("pageTitle").textContent = ROUTES[route].title;
    $("breadcrumb").textContent = ROUTES[route].crumb;
    document.title = `${ROUTES[route].title} · Picture Wall 管理面板`;
    if (route === "displays" && state) renderDisplays();
    if (route === "dashboard" && state) renderDashboard();
    if (route === "settings" && state) renderSettings();
    if (route === "map" && state) renderMap(true);
    $("sidebar").classList.remove("open");
  }

  function findDisplay(id) {
    if (!state || !state.displays) return null;
    return state.displays.find((display) => String(display.id) === String(id)) || null;
  }

  function openEditModal(id) {
    const display = findDisplay(id);
    if (!display) {
      showToast("画框不存在或已被移除", "error");
      return;
    }
    editing = display;
    $("editId").value = display.id;
    $("editSubtitle").textContent = `${display.world} · ${display.x}, ${display.y}, ${display.z}`;
    $("editTitle").textContent = display.kind === "map" ? "编辑画框组画面" : "编辑画框画面";
    $("editSource").value = display.source || "";
    const crop = display.crop || [0, 0, 0, 0];
    $("editLeft").value = crop[0] || 0;
    $("editTop").value = crop[1] || 0;
    $("editRight").value = crop[2] || 0;
    $("editBottom").value = crop[3] || 0;
    const isMap = display.kind === "map";
    $("cropGrid").hidden = isMap;
    $("cropHint").hidden = isMap;
    if (isMap) {
      $("cropHint").textContent = "";
    } else {
      $("cropHint").textContent = "裁剪值为画面边缘的百分比，0 表示不裁剪。";
    }
    $("editModal").hidden = false;
    setTimeout(() => $("editSource").focus(), 50);
  }

  function closeEditModal() {
    $("editModal").hidden = true;
    editing = null;
    $("editForm").reset();
  }

  function openConfirmModal(title, text, actionLabel, callback) {
    $("confirmTitle").textContent = title;
    $("confirmText").textContent = text;
    $("confirmAction").textContent = actionLabel;
    $("confirmAction").disabled = false;
    confirmCallback = callback;
    $("confirmModal").hidden = false;
  }

  function closeConfirmModal() {
    $("confirmModal").hidden = true;
    confirmCallback = null;
  }

  async function submitEdit(event) {
    event.preventDefault();
    if (!editing) return;
    const id = $("editId").value;
    const source = $("editSource").value.trim();
    const left = $("editLeft").value || "0";
    const top = $("editTop").value || "0";
    const right = $("editRight").value || "0";
    const bottom = $("editBottom").value || "0";
    const button = $("editSubmit");
    button.disabled = true;
    try {
      const body = new URLSearchParams({ id, source, left, top, right, bottom }).toString();
      const result = await api("/api/display/update", { method: "POST", body });
      showToast(result.message || "保存成功", "success");
      closeEditModal();
      await loadState(true);
    } catch (error) {
      if (error.unauthorized) {
        showLogin(error.message);
      } else {
        showToast(error.message, "error");
      }
    } finally {
      button.disabled = false;
    }
  }

  function requestRemove(id) {
    const display = findDisplay(id);
    if (!display) return;
    const canRemove = state.server.canRemoveDisplays;
    const location = `${display.world} · ${display.x}, ${display.y}, ${display.z}`;
    const title = canRemove ? "删除画框组" : "清空画面";
    const actionLabel = canRemove ? "删除" : "清空";
    const text = canRemove
      ? `确定要删除 ${location} 的画框组吗？构成该画框组的物品展示框会被移除，此操作不可撤销。`
      : `确定要清空 ${location} 的画面吗？画框方块与连接关系会保留。`;
    openConfirmModal(title, text, actionLabel, async () => {
      const body = new URLSearchParams({ id: display.id }).toString();
      const result = await api("/api/display/remove", { method: "POST", body });
      showToast(result.message || "操作成功", "success");
      await loadState(true);
    });
  }

  async function handleConfirmAction() {
    if (!confirmCallback) return;
    const button = $("confirmAction");
    button.disabled = true;
    const callback = confirmCallback;
    try {
      await callback();
      closeConfirmModal();
    } catch (error) {
      closeConfirmModal();
      if (error.unauthorized) {
        showLogin(error.message);
      } else {
        showToast(error.message, "error");
      }
    }
  }

  async function submitConfig(event) {
    event.preventDefault();
    if (!state || !state.config) return;
    const enabled = $("configEnabled").value !== "false";
    const host = $("configHost").value.trim();
    const portText = $("configPort").value.trim();
    const newToken = $("configToken").value.trim();
    const errorEl = $("configError");
    const noteEl = $("configSavedNote");
    errorEl.hidden = true;
    noteEl.textContent = "";
    if (!host) {
      errorEl.textContent = "监听地址不能为空";
      errorEl.hidden = false;
      return;
    }
    if (!/^\d+$/.test(portText) || Number(portText) < 1 || Number(portText) > 65535) {
      errorEl.textContent = "端口必须是 1 到 65535 之间的整数";
      errorEl.hidden = false;
      return;
    }
    if (!newToken || newToken.length < 6 || newToken.length > 128 || /\s/.test(newToken)) {
      errorEl.textContent = "访问令牌长度需为 6-128 个字符，且不能包含空白字符";
      errorEl.hidden = false;
      return;
    }
    if (!enabled) {
      const confirmed = window.confirm("禁用管理面板后当前网页会断开连接，重新启用需要手动修改配置文件并重启服务器。确定要保存并禁用吗？");
      if (!confirmed) return;
    }
    const button = $("configSubmit");
    button.disabled = true;
    const previous = state.config;
    const oldHost = previous.host || "0.0.0.0";
    const oldPort = Number(previous.port) || 8765;
    const oldToken = previous.token || newToken;
    try {
      const body = new URLSearchParams({
        enabled: String(enabled),
        host,
        port: portText,
        token: newToken
      }).toString();
      const result = await api("/api/config/update", { method: "POST", body });
      configDirty = false;
      state.config = { ...previous, enabled, host, port: Number(portText), token: newToken, liveUpdate: true };
      if (newToken !== oldToken) {
        token = newToken;
        sessionStorage.setItem(TOKEN_KEY, token);
      }
      showToast(result.message || "配置已保存并应用", "success");
      noteEl.textContent = result.message || "配置已保存并应用";
      renderSettings();
      if (!enabled) {
        stopAutoRefresh();
        return;
      }
      if (host !== oldHost || Number(portText) !== oldPort) {
        stopAutoRefresh();
        noteEl.textContent = `管理面板已切换到 ${host}:${portText}，请使用新地址打开页面。`;
        return;
      }
      setTimeout(() => loadState(true), 1200);
    } catch (error) {
      if (error.unauthorized) {
        showLogin(error.message);
      } else {
        errorEl.textContent = error.message;
        errorEl.hidden = false;
        showToast(error.message, "error");
      }
    } finally {
      button.disabled = false;
    }
  }

  function startAutoRefresh() {
    if (refreshTimer) return;
    refreshTimer = setInterval(() => {
      if (document.hidden || !token) return;
      if (!$("editModal").hidden || !$("confirmModal").hidden || !$("loginGate").hidden) return;
      loadState(true);
    }, 15000);
  }

  function stopAutoRefresh() {
    if (refreshTimer) {
      clearInterval(refreshTimer);
      refreshTimer = null;
    }
  }

  function bindEvents() {
    window.addEventListener("hashchange", applyRoute);

    $("menuBtn").addEventListener("click", () => {
      $("sidebar").classList.toggle("open");
    });

    document.addEventListener("click", (event) => {
      const target = event.target;
      if (!(target instanceof Element)) return;
      const sidebar = $("sidebar");
      if (sidebar.classList.contains("open") && !sidebar.contains(target) && !$("menuBtn").contains(target)) {
        sidebar.classList.remove("open");
      }
    });

    $("refreshBtn").addEventListener("click", () => loadState(false));
    $("refreshDisplays").addEventListener("click", () => loadState(false));
    $("logoutBtn").addEventListener("click", logout);
    $("searchInput").addEventListener("input", renderDisplays);
    $("filterSelect").addEventListener("change", renderDisplays);
    $("mapZoomIn").addEventListener("click", () => zoomMap(1.35));
    $("mapZoomOut").addEventListener("click", () => zoomMap(1 / 1.35));
    $("mapFit").addEventListener("click", () => fitMapToDisplays(true));
    window.addEventListener("resize", () => {
      if (mapRuntime && currentRoute === "map") {
        resizeMapCanvas();
        requestMapDraw();
      }
    });

    $("loginForm").addEventListener("submit", async (event) => {
      event.preventDefault();
      const value = $("tokenInput").value.trim();
      if (!value) return;
      const submit = $("loginSubmit");
      submit.disabled = true;
      $("loginError").hidden = true;
      try {
        token = value;
        const data = await api("/api/state");
        sessionStorage.setItem(TOKEN_KEY, token);
        state = data;
        $("tokenInput").value = "";
        hideLogin();
        setStatus("online");
        renderAll();
        startAutoRefresh();
      } catch (error) {
        token = "";
        sessionStorage.removeItem(TOKEN_KEY);
        $("loginError").textContent = error.unauthorized ? "访问令牌不正确，请检查服务器配置文件。" : error.message;
        $("loginError").hidden = false;
      } finally {
        submit.disabled = false;
      }
    });

    $("editForm").addEventListener("submit", submitEdit);
    $("configForm").addEventListener("submit", submitConfig);
    ["configEnabled", "configHost", "configPort", "configToken"].forEach((id) => {
      $(id).addEventListener("input", () => {
        configDirty = true;
        $("configError").hidden = true;
        $("configSavedNote").textContent = "";
      });
      $(id).addEventListener("change", () => {
        configDirty = true;
      });
    });
    $("confirmAction").addEventListener("click", handleConfirmAction);

    document.addEventListener("click", (event) => {
      const target = event.target;
      if (!(target instanceof Element)) return;
      const actionElement = target.closest("[data-action]");
      if (actionElement) {
        const action = actionElement.getAttribute("data-action");
        const id = actionElement.getAttribute("data-id");
        if (action === "edit") openEditModal(id);
        if (action === "remove") requestRemove(id);
        if (action === "map-world") {
          const map = ensureMapState();
          map.world = actionElement.getAttribute("data-world") || null;
          map.k = 0;
          map.fittedWorld = "";
          map.selectedId = null;
          renderMap(true);
        }
        if (action === "map-terrain-mode") {
          setMapTerrainMode(actionElement.getAttribute("data-mode"));
          updateMapTerrainStatus();
          ensureMapTerrain();
          requestMapDraw();
        }
        return;
      }
      if (target.closest("[data-close-modal]")) closeEditModal();
      if (target.closest("[data-close-confirm]")) closeConfirmModal();
    });

    document.addEventListener("keydown", (event) => {
      if (event.key === "Escape") {
        if (!$("editModal").hidden) closeEditModal();
        else if (!$("confirmModal").hidden) closeConfirmModal();
        else $("sidebar").classList.remove("open");
      }
    });
  }

  async function init() {
    bindEvents();
    applyRoute();
    if (!token) {
      showLogin();
      return;
    }
    hideLogin();
    setStatus("connecting");
    await loadState(true);
  }

  init();
})();

(() => {
  const TOKEN_KEY = "picturewall_admin_token";
  const ROUTES = {
    dashboard: { title: "仪表盘", crumb: "服务器 / 仪表盘" },
    displays: { title: "画框管理", crumb: "管理 / 画框管理" },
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
    $("sideVersion").textContent = `v${server.version || "1.8.4"}`;
    $("serverVersion").textContent = server.version || "1.8.4";
    $("platformPill").textContent = server.platform || "Picture Wall";
    $("navDisplayCount").textContent = String(server.frameCount || (state.displays ? state.displays.length : 0));
    renderDashboard();
    renderDisplays();
    renderSettings();
  }

  function renderDashboard() {
    const server = state.server;
    const displays = sortedDisplays();
    const withImage = displays.filter((display) => display.hasImage).length;
    $("statPlayers").textContent = String(server.onlinePlayers);
    $("statPlayersSub").textContent = `/ ${server.maxPlayers} 最大`;
    $("statFrames").textContent = String(server.frameCount);
    $("statFramesSub").textContent = server.canRemoveDisplays ? "画框组" : "已加载";
    $("statImages").textContent = String(withImage);
    $("statImagesSub").textContent = "正在展示";
    $("statGroups").textContent = String(server.linkedGroups || 0);

    const panel = state.panel || {};
    const rows = [
      ["服务器名称", server.name || "Minecraft Server"],
      ["加载器 / 平台", server.platform || "-"],
      ["Minecraft 版本", server.minecraftVersion || "-"],
      ["运行时间", formatUptime(server.uptimeSeconds)],
      ["管理面板", `${window.location.protocol}//${window.location.host}`],
      ["配置文件", server.configPath || "-"]
    ];
    $("serverInfo").innerHTML = rows.map(([label, value]) => {
      const mono = label === "配置文件" || label === "管理面板";
      return `<div class="info-row"><span class="info-label">${escapeHtml(label)}</span><span class="info-value${mono ? " mono" : ""}">${escapeHtml(value)}</span></div>`;
    }).join("");

    $("playerCountNote").textContent = `${server.onlinePlayers} / ${server.maxPlayers}`;
    const players = server.players || [];
    if (players.length === 0) {
      $("playerList").innerHTML = '<span class="muted-note">当前没有玩家在线</span>';
    } else {
      $("playerList").innerHTML = players.map((name) => {
        const initial = String(name).trim().charAt(0).toUpperCase() || "?";
        return `<span class="player-chip"><span class="player-avatar">${escapeHtml(initial)}</span>${escapeHtml(name)}</span>`;
      }).join("");
    }

    const recent = displays.slice(0, 5);
    const recentBody = $("recentDisplays");
    const tableWrap = recentBody.closest(".table-wrap");
    if (recent.length === 0) {
      recentBody.innerHTML = "";
      tableWrap.hidden = true;
      $("recentEmpty").hidden = false;
    } else {
      tableWrap.hidden = false;
      $("recentEmpty").hidden = true;
      recentBody.innerHTML = recent.map((display) => `<tr>
        <td>${positionCell(display)}</td>
        <td>${kindBadge(display.kind)}</td>
        <td>${sourceCell(display)}</td>
        <td>${sizeAndState(display)}</td>
        <td class="col-actions">${actionButtons(display)}</td>
      </tr>`).join("");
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
    $("displayCountNote").textContent = filtered.length === total
      ? `共 ${total} 个布局组`
      : `显示 ${filtered.length} / ${total} 个布局组`;

    const body = $("displayRows");
    const empty = $("displaysEmpty");
    if (filtered.length === 0) {
      body.innerHTML = "";
      empty.hidden = false;
      $("displaysEmptyText").textContent = total === 0
        ? "在游戏中放置自定义画框并设置图片后，它会自动出现在这里。"
        : "没有符合当前搜索或筛选条件的画框。";
    } else {
      empty.hidden = true;
      body.innerHTML = filtered.map(displayRow).join("");
    }
  }

  function populateConfigForm(config) {
    if (!config || configDirty) return;
    $("configEnabled").value = config.enabled === false ? "false" : "true";
    $("configHost").value = config.host || "0.0.0.0";
    $("configPort").value = String(config.port || 8765);
    $("configToken").value = config.token || "";
  }

  function renderSettings() {
    const server = state.server;
    const panel = state.panel || {};
    const config = state.config || null;
    const panelRows = [
      ["当前面板地址", `${window.location.protocol}//${window.location.host}`],
      ["配置监听地址", `${config && config.host ? config.host : panel.host || "0.0.0.0"}:${config && config.port ? config.port : panel.port || 8765}`],
      ["访问令牌", "已启用（已隐藏）"],
      ["配置文件", server.configPath || (config && config.configPath) || "-"]
    ];
    $("panelInfo").innerHTML = panelRows.map(([label, value]) => `<div class="info-row"><span class="info-label">${escapeHtml(label)}</span><span class="info-value mono">${escapeHtml(value)}</span></div>`).join("");
    $("configForm").hidden = !config;
    $("configUnavailable").hidden = Boolean(config);
    if (config) {
      populateConfigForm(config);
    }
    const isBukkit = /Spigot|Paper|Leaf|Bukkit/i.test(server.platform || "");
    $("portHelp").innerHTML = isBukkit
      ? `可直接在上方修改并应用，也可以编辑 <code>plugins/PictureWall/config.yml</code> 中 <code>web-panel</code> 后执行 <code>/picturewall reload</code>。`
      : `可直接在上方修改并应用，也可以编辑 <code>config/picturewall-web.properties</code> 后重启服务器生效。`;

    const aboutRows = [
      ["插件 / 模组版本", `v${server.version || "1.8.4"}`],
      ["平台", server.platform || "-"],
      ["Minecraft", server.minecraftVersion || "-"],
      ["画框数量", String(server.frameCount)],
      ["项目地址", "github.com/TangYuxin1230/picturewall"]
    ];
    $("aboutInfo").innerHTML = aboutRows.map(([label, value]) => `<div class="info-row"><span class="info-label">${escapeHtml(label)}</span><span class="info-value${label === "项目地址" ? " mono" : ""}">${escapeHtml(value)}</span></div>`).join("");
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

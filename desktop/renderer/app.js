(() => {
  'use strict';

  const $ = (selector, root = document) => root.querySelector(selector);
  const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));

  const VIEW_META = {
    dashboard: { title: '总览', subtitle: '实时掌握单机世界中的画框与媒体状态' },
    displays: { title: '画框管理', subtitle: '搜索、筛选并在线修改画框画面与裁剪' },
    map: { title: '二维地图', subtitle: '把画框位置画在 X/Z 平面上，缩放查看每面墙的布局' },
    media: { title: '媒体库', subtitle: '管理单机存档的本地图片、GIF 与 MP4' },
    connection: { title: '游戏连接', subtitle: '查看本地桥接信息或切换连接地址' },
    settings: { title: '设置', subtitle: '桌面客户端偏好、游戏内配置与本地路径' }
  };

  const MAX_RECONNECT_ATTEMPTS = 9;

  function isLoopbackAddress(baseUrl) {
    return /^https?:\/\/(127\.0\.0\.1|localhost|\[::1\])(:|\/|$)/i.test(String(baseUrl || ''));
  }

  function isSingleplayerConnection(connection) {
    if (!connection || connection.singleplayer === false) {
      return false;
    }
    if (connection.source === 'bridge' || connection.source === 'port') {
      return true;
    }
    return connection.source !== 'manual' && connection.source !== 'saved' && connection.source !== 'gameDir'
      && isLoopbackAddress(connection.baseUrl);
  }

  const state = {
    info: null,
    settings: null,
    candidates: [],
    connection: null,
    snapshot: null,
    displays: [],
    gameConfig: null,
    configDirty: false,
    configShowToken: false,
    mapState: null,
    mapRuntime: null,
    lastViewSignature: '',
    currentView: 'dashboard',
    displayQuery: '',
    displayFilter: 'all',
    media: { entries: [], dir: null, query: '', loaded: false, loading: false },
    drawer: null,
    confirmAction: null,
    refreshTimer: null,
    refreshInFlight: false,
    pollFailures: 0,
    reconnectTimer: null,
    reconnectAttempts: 0,
    tokenInvalid: false,
    connectionLost: false,
    landingBusy: false,
    discoveryTimer: null,
    discoveryInFlight: false,
    failedAutoKeys: new Set(),
    suppressAutoConnect: false,
    activity: loadActivity()
  };

  function icon(name, className = '') {
    return `<svg class="icon ${className}" aria-hidden="true"><use href="#i-${name}"></use></svg>`;
  }

  function escapeHtml(value) {
    return String(value == null ? '' : value)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function formatBytes(bytes) {
    const value = Number(bytes) || 0;
    if (value < 1024) {
      return `${value} B`;
    }
    if (value < 1024 * 1024) {
      return `${(value / 1024).toFixed(1)} KB`;
    }
    return `${(value / 1024 / 1024).toFixed(1)} MB`;
  }

  function formatDuration(seconds) {
    const total = Math.max(0, Math.floor(Number(seconds) || 0));
    const hours = Math.floor(total / 3600);
    const minutes = Math.floor((total % 3600) / 60);
    const secs = total % 60;
    if (hours > 0) {
      return `${hours} 小时 ${minutes} 分钟`;
    }
    if (minutes > 0) {
      return `${minutes} 分 ${secs} 秒`;
    }
    return `${secs} 秒`;
  }

  function formatTime(timestamp) {
    const date = new Date(timestamp);
    const pad = (n) => String(n).padStart(2, '0');
    return `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
  }

  function worldLabel(world) {
    if (!world) {
      return '未知维度';
    }
    if (world === 'minecraft:overworld') {
      return '主世界';
    }
    if (world === 'minecraft:the_nether') {
      return '下界';
    }
    if (world === 'minecraft:the_end') {
      return '末地';
    }
    return world;
  }

  function kindLabel(kind) {
    if (kind === 'frame') {
      return '自定义画框';
    }
    if (kind === 'map') {
      return '地图画框组';
    }
    return kind || '画框';
  }

  function sourceLabel(source) {
    if (!source) {
      return '未设置画面';
    }
    if (source.startsWith('local:')) {
      return `本地 · ${source.slice(6)}`;
    }
    return source;
  }

  function safeImageSrc(source) {
    if (!source || typeof source !== 'string') {
      return null;
    }
    const trimmed = source.trim();
    if (trimmed.startsWith('local:')) {
      const filename = trimmed.slice('local:'.length);
      if (!/^[A-Za-z0-9._-]{1,128}$/.test(filename) || filename === '.' || filename === '..') {
        return null;
      }
      return `pwmedia://media/${encodeURIComponent(filename)}`;
    }
    try {
      const url = new URL(trimmed);
      if (url.protocol === 'http:' || url.protocol === 'https:') {
        return url.toString();
      }
    } catch {
      return null;
    }
    return null;
  }

  function isVideoLikeSource(source) {
    if (!source) {
      return false;
    }
    const lower = source.split('?')[0].split('#')[0].toLowerCase();
    return lower.endsWith('.mp4') || lower.endsWith('.m3u8') || lower.endsWith('.mpd');
  }

  function validateSourceInput(source) {
    const trimmed = (source || '').trim();
    if (!trimmed) {
      return null;
    }
    if (trimmed.length > 2048) {
      return '图片来源不能超过 2048 个字符';
    }
    if (trimmed.startsWith('local:')) {
      const filename = trimmed.slice('local:'.length);
      if (!/^[A-Za-z0-9._-]{1,128}$/.test(filename) || filename === '.' || filename === '..') {
        return 'local: 后只能填写已导入媒体的文件名';
      }
      return null;
    }
    try {
      const url = new URL(trimmed);
      if (url.protocol !== 'http:' && url.protocol !== 'https:') {
        return '仅支持 HTTP(S) 图片 / 视频网址或 local: 本地媒体';
      }
      if (!url.hostname) {
        return '网址缺少主机名';
      }
      return null;
    } catch {
      return '请输入完整的 HTTP(S) 网址或 local: 文件名';
    }
  }

  function validateCrop(crop) {
    const values = crop.map((value) => Number(value) || 0);
    if (values.some((value) => value < 0 || value > 99)) {
      return '裁剪值必须在 0 到 99 之间';
    }
    if (values[0] + values[2] >= 100) {
      return '左侧与右侧裁剪之和必须小于 100';
    }
    if (values[1] + values[3] >= 100) {
      return '顶部与底部裁剪之和必须小于 100';
    }
    return null;
  }

  function loadActivity() {
    try {
      const raw = JSON.parse(localStorage.getItem('picturewall-desktop-activity') || '[]');
      return Array.isArray(raw) ? raw.slice(0, 24) : [];
    } catch {
      return [];
    }
  }

  function logActivity(text) {
    state.activity.unshift({ time: Date.now(), text });
    state.activity = state.activity.slice(0, 24);
    try {
      localStorage.setItem('picturewall-desktop-activity', JSON.stringify(state.activity));
    } catch {
      // ignore storage failures
    }
    if (state.currentView === 'dashboard' && state.connection) {
      renderView();
    }
  }

  function toast(message, kind = 'info') {
    const root = $('#toastRoot');
    const el = document.createElement('div');
    const iconName = kind === 'success' ? 'check' : kind === 'error' ? 'alert' : 'info';
    el.className = `toast ${kind}`;
    el.innerHTML = `<span class="toast-icon">${icon(iconName)}</span><span>${escapeHtml(message)}</span>`;
    root.appendChild(el);
    const remove = () => {
      if (!el.isConnected) {
        return;
      }
      el.classList.add('leaving');
      setTimeout(() => el.remove(), 220);
    };
    setTimeout(remove, kind === 'error' ? 5200 : 3600);
    el.addEventListener('click', remove);
  }

  function copyText(text, label = '已复制') {
    window.pw.copyText(text).then(() => toast(label, 'success'));
  }

  function bindImageFallbacks(root) {
    $$('img[data-fallback]', root).forEach((img) => {
      if (img.dataset.fallbackBound === '1') {
        return;
      }
      img.dataset.fallbackBound = '1';
      img.addEventListener('error', () => {
        const container = img.parentElement;
        img.remove();
        if (container && container.classList.contains('display-thumb')) {
          container.classList.add('empty');
          const extra = container.querySelector('.thumb-badges');
          const content = document.createElement('div');
          content.className = 'thumb-empty-content';
          content.innerHTML = `${icon('alert')}<span>预览加载失败</span>`;
          container.insertBefore(content, extra || null);
        }
      }, { once: true });
    });
  }

  /* ----------------------------------------------------------------------- */
  /* Landing & discovery                                                     */
  /* ----------------------------------------------------------------------- */

  function candidateKey(candidate) {
    return `${candidate.baseUrl}|${candidate.token}`;
  }

  function showLandingView() {
    $('#landingView').classList.remove('hidden');
    $('#appView').classList.add('hidden');
  }

  function showAppView() {
    $('#landingView').classList.add('hidden');
    $('#appView').classList.remove('hidden');
  }

  function showLostNotice(text) {
    const el = $('#lostNotice');
    if (!text) {
      el.classList.add('hidden');
      el.textContent = '';
      return;
    }
    el.textContent = text;
    el.classList.remove('hidden');
  }

  function setConnectionBanner(text, mode = '') {
    const banner = $('#lostBanner');
    if (!banner) {
      return;
    }
    if (!text) {
      banner.classList.add('hidden');
      banner.dataset.mode = '';
      return;
    }
    banner.classList.remove('hidden');
    banner.dataset.mode = mode;
    const label = $('#lostBannerText');
    if (label) {
      label.textContent = text;
    }
  }

  function clearReconnectTimer() {
    if (state.reconnectTimer) {
      clearTimeout(state.reconnectTimer);
      state.reconnectTimer = null;
    }
  }

  function scheduleReconnect() {
    clearReconnectTimer();
    if (!state.connection) {
      return;
    }
    const delay = Math.min(12000, Math.round(1500 * 1.6 ** Math.max(0, state.reconnectAttempts - 1)));
    state.reconnectTimer = setTimeout(() => {
      state.reconnectTimer = null;
      if (!state.connection) {
        return;
      }
      refreshState({ silent: true });
    }, delay);
  }

  function showManualError(message) {
    const el = $('#manualError');
    if (!message) {
      el.classList.add('hidden');
      el.textContent = '';
      return;
    }
    el.textContent = message;
    el.classList.remove('hidden');
  }

  function landingCandidatesHtml() {
    if (state.candidates.length === 0) {
      return `
        <div class="detected-empty">
          ${icon('wifi-off')}
          <strong>等待单机世界启动</strong>
          <span>进入 Minecraft 单机存档后，会自动通过桥接文件或本机端口出现连接卡片</span>
        </div>`;
    }
    return state.candidates.map((candidate) => {
      const online = Boolean(candidate.online);
      const needsToken = Boolean(candidate.needsToken);
      const metaParts = [];
      if (candidate.platform) metaParts.push(candidate.platform);
      if (candidate.minecraftVersion) metaParts.push(`MC ${candidate.minecraftVersion}`);
      if (candidate.world) metaParts.push(candidate.world);
      metaParts.push(candidate.baseUrl.replace(/^https?:\/\//, ''));
      if (needsToken) metaParts.push('需要访问令牌');
      const badge = needsToken
        ? '<span class="badge badge-amber">需要令牌</span>'
        : online
          ? '<span class="badge badge-success">运行中</span>'
          : '<span class="badge badge-muted">未运行</span>';
      const action = needsToken ? 'landing-needs-token' : 'landing-connect';
      const buttonClass = needsToken ? 'btn-soft' : online ? 'btn-primary' : 'btn-ghost';
      const buttonText = needsToken ? '填写令牌' : online ? '连接' : '重试';
      return `
        <div class="detected-card ${online ? 'online' : ''}" data-candidate-id="${escapeHtml(candidate.id)}">
          <div class="detected-icon">${icon(needsToken ? 'plug' : online ? 'gamepad' : 'monitor')}</div>
          <div class="detected-main">
            <div class="detected-name">
              <span>${escapeHtml(candidate.name || 'Picture Wall')}</span>
              ${badge}
            </div>
            <div class="detected-meta">${escapeHtml(metaParts.join(' · '))}</div>
          </div>
          <button class="btn ${buttonClass} btn-sm detected-action" data-act="${action}" data-id="${escapeHtml(candidate.id)}">
            ${buttonText}
          </button>
        </div>`;
    }).join('');
  }

  function renderDiscoveryLoading() {
    const el = $('#detectedList');
    if (!el || state.candidates.length > 0) {
      return;
    }
    el.innerHTML = `
      <div class="detected-empty">
        <span class="spinner"></span>
        <strong>正在检测本地游戏与端口…</strong>
        <span>自动读取桥接文件并扫描 127.0.0.1 端口范围</span>
      </div>`;
  }

  function renderLandingCandidates() {
    $('#detectedList').innerHTML = landingCandidatesHtml();
  }

  function prefillManualFromLast() {
    const last = state.settings && state.settings.lastConnection;
    if (!last || !last.baseUrl) {
      return;
    }
    try {
      const parsed = new URL(last.baseUrl);
      $('#manualHost').value = parsed.hostname;
      $('#manualPort').value = parsed.port || '8765';
      if (last.token) {
        $('#manualToken').value = last.token;
      }
    } catch {
      // ignore invalid saved connection
    }
  }

  async function refreshDiscovery(options = {}) {
    const { silent = false, autoConnectAttempt = false } = options;
    if (state.discoveryInFlight) {
      return;
    }
    state.discoveryInFlight = true;
    if (!silent) {
      $('#landingRefresh').classList.add('spinning');
      renderDiscoveryLoading();
    }
    try {
      const result = await window.pw.discover();
      if (result && result.ok) {
        state.candidates = result.candidates || [];
        if (!state.connection) {
          renderLandingCandidates();
        }
        if (autoConnectAttempt) {
          maybeAutoConnect();
        }
      } else if (!silent) {
        toast((result && result.error) || '检测本地游戏失败', 'error');
      }
    } catch (error) {
      if (!silent) {
        toast(error.message || '检测本地游戏失败', 'error');
      }
    } finally {
      state.discoveryInFlight = false;
      $('#landingRefresh').classList.remove('spinning');
    }
  }

  function maybeAutoConnect() {
    if (state.connection || state.landingBusy || state.suppressAutoConnect) {
      return;
    }
    if (!state.settings || state.settings.autoConnect === false) {
      return;
    }
    const online = state.candidates.filter((candidate) => candidate.online && candidate.token && !candidate.needsToken);
    if (online.length === 0) {
      return;
    }
    let target = null;
    const last = state.settings.lastConnection;
    if (last && last.baseUrl) {
      target = online.find((candidate) => candidate.baseUrl === last.baseUrl && candidate.token === last.token) ||
        online.find((candidate) => candidate.baseUrl === last.baseUrl);
    }
    if (!target && online.length === 1) {
      target = online[0];
    }
    if (!target) {
      return;
    }
    if (state.failedAutoKeys.has(candidateKey(target))) {
      return;
    }
    connectCandidate(target, { auto: true });
  }

  function startDiscoveryWatcher() {
    clearInterval(state.discoveryTimer);
    state.discoveryTimer = setInterval(() => {
      if (state.connection || state.landingBusy) {
        return;
      }
      refreshDiscovery({ silent: true, autoConnectAttempt: true });
    }, 2500);
  }

  async function manualRefreshDiscovery() {
    state.failedAutoKeys.clear();
    showLostNotice(state.connectionLost ? '正在等待游戏重新连接…' : '');
    await refreshDiscovery({ silent: false, autoConnectAttempt: true });
  }

  /* ----------------------------------------------------------------------- */
  /* Connection                                                              */
  /* ----------------------------------------------------------------------- */

  async function api(method, path, body = null, target = null, timeout = null) {
    const conn = target || state.connection;
    if (!conn) {
      return { ok: false, status: 0, error: '尚未连接游戏' };
    }
    const result = await window.pw.request({
      baseUrl: conn.baseUrl,
      token: conn.token,
      method,
      path,
      body,
      timeout
    });
    if (result && result.status === 401) {
      result.error = '访问令牌无效或未提供，请检查配置文件中的 token';
    }
    return result;
  }

  function candidateFromManualFields(host, portText, token, gameDir) {
    let cleanHost = host.trim();
    let cleanPort = portText.trim();
    let cleanToken = token.trim();
    // Accept connection strings such as "192.168.1.20:8767#token" or "http://host:8767".
    if (cleanHost.includes('#')) {
      const parts = cleanHost.split('#');
      cleanHost = parts[0].trim();
      if (!cleanToken && parts.length > 1) {
        cleanToken = parts.slice(1).join('#').trim();
      }
    }
    cleanHost = cleanHost.replace(/^https?:\/\//i, '').replace(/\/.*$/, '');
    if (cleanHost.includes(':') && !cleanHost.startsWith('[')) {
      const hostParts = cleanHost.split(':');
      const tail = hostParts.pop();
      if (/^\d+$/.test(tail) && hostParts.length > 0) {
        if (!cleanPort) {
          cleanPort = tail;
        }
        cleanHost = hostParts.join(':');
      }
    }
    const port = Number.parseInt(cleanPort, 10);
    if (!cleanHost) {
      throw new Error('请填写服务器地址');
    }
    if (!Number.isInteger(port) || port < 1 || port > 65535) {
      throw new Error('端口必须是 1 到 65535 之间的整数');
    }
    if (!cleanToken) {
      throw new Error('请填写访问令牌');
    }
    const hostPart = cleanHost.includes(':') && !cleanHost.startsWith('[') ? `[${cleanHost}]` : cleanHost;
    const baseUrl = `http://${hostPart}:${port}`;
    return {
      id: `manual-${Date.now()}`,
      source: 'manual',
      name: '手动连接',
      host: cleanHost,
      port,
      baseUrl,
      token: cleanToken,
      platform: '',
      version: '',
      minecraftVersion: '',
      world: '',
      gameDir: gameDir || (state.settings && state.settings.gameDir) || null,
      mediaDir: null,
      configPath: '',
      singleplayer: true,
      online: true,
      updatedAt: Date.now()
    };
  }

  async function resolveCandidatePort(candidate) {
    if (!window.pw.resolvePort) {
      return candidate;
    }
    try {
      const result = await window.pw.resolvePort({ host: candidate.host, port: candidate.port });
      if (result && result.ok && result.port && Number(result.port) !== Number(candidate.port)) {
        toast(`端口 ${candidate.port} 上没有管理面板，已自动切换到 ${result.port}`, 'success');
        return {
          ...candidate,
          port: result.port,
          baseUrl: result.baseUrl,
          version: result.version || candidate.version
        };
      }
    } catch {
      // keep the original candidate when probing fails
    }
    return candidate;
  }

  async function connectCandidate(candidate, options = {}) {
    const { auto = false } = options;
    if (state.landingBusy) {
      return;
    }
    state.landingBusy = true;
    if (!auto) {
      state.suppressAutoConnect = false;
      showManualError('');
    }
    if (!candidate.token || candidate.needsToken) {
      state.landingBusy = false;
      showManualError(`检测到端口 ${candidate.port || ''} 上的 Picture Wall，但该模组未提供本地桥接令牌。请输入 config/picturewall-web.properties 中的访问令牌，或升级到 Picture Wall 1.8.2 及以上模组以支持端口自动连接。`);
      if (!auto) {
        toast('该端口需要访问令牌', 'error');
      }
      return;
    }
    renderLandingCandidates();
    $$('#detectedList [data-act="landing-connect"]').forEach((btn) => {
      if (btn.dataset.id === candidate.id) {
        btn.disabled = true;
        btn.innerHTML = '<span class="spinner"></span>';
      }
    });
    try {
      if (candidate.source === 'manual' || candidate.source === 'saved' || candidate.source === 'gameDir') {
        candidate = await resolveCandidatePort(candidate);
      }
      const health = await api('GET', '/api/health', null, candidate);
      if (!health.ok || !health.data || health.data.app !== 'PictureWall') {
        throw new Error(health.error || '目标不是 Picture Wall 管理面板');
      }
      const response = await api('GET', '/api/state', null, candidate);
      if (!response.ok || !response.data || response.data.ok !== true) {
        throw new Error(response.error || '连接失败，请检查访问令牌');
      }
      const snapshot = response.data;
      const merged = {
        ...candidate,
        platform: snapshot.server?.platform || candidate.platform || '',
        version: snapshot.server?.version || health.data.version || candidate.version || '',
        minecraftVersion: snapshot.server?.minecraftVersion || candidate.minecraftVersion || '',
        world: snapshot.server?.name || candidate.world || '',
        name: snapshot.server?.name || candidate.name || 'Picture Wall',
        online: true
      };
      state.connection = merged;
      state.snapshot = snapshot;
      state.displays = Array.isArray(snapshot.displays) ? snapshot.displays : [];
      state.gameConfig = snapshot.config || null;
      state.configDirty = false;
      state.connectionLost = false;
      state.pollFailures = 0;
      state.reconnectAttempts = 0;
      state.tokenInvalid = false;
      clearReconnectTimer();
      setConnectionBanner('');
      state.failedAutoKeys.delete(candidateKey(merged));
      state.media = { entries: [], dir: null, query: '', loaded: false, loading: false };
      showManualError('');
      showLostNotice('');
      await persistConnection(merged);
      if (merged.gameDir) {
        await window.pw.setMediaRoot(merged.gameDir);
      }
      showAppView();
      navigate(state.currentView || 'dashboard');
      toast(auto ? `已自动连接 ${merged.world || merged.name}` : `已连接 ${merged.world || merged.name}`, 'success');
      startAutoRefresh();
      updateRefreshStatus();
      if (merged.gameDir) {
        loadMedia({ silent: true });
      }
    } catch (error) {
      const message = error.message || '连接失败';
      if (auto) {
        state.failedAutoKeys.add(candidateKey(candidate));
        showLostNotice(`自动连接失败：${message}`);
      } else {
        showManualError(message);
        toast(message, 'error');
      }
    } finally {
      state.landingBusy = false;
      if (!state.connection) {
        renderLandingCandidates();
      }
    }
  }

  async function persistConnection(candidate) {
    const last = {
      id: candidate.id,
      source: candidate.source,
      name: candidate.name,
      host: candidate.host,
      port: candidate.port,
      baseUrl: candidate.baseUrl,
      token: candidate.token,
      platform: candidate.platform,
      version: candidate.version,
      minecraftVersion: candidate.minecraftVersion,
      world: candidate.world,
      gameDir: candidate.gameDir,
      mediaDir: candidate.mediaDir,
      configPath: candidate.configPath,
      singleplayer: candidate.singleplayer,
      updatedAt: Date.now()
    };
    const existing = (state.settings.savedConnections || []).filter((item) =>
      item && item.baseUrl && !(item.baseUrl === last.baseUrl && item.token === last.token)
    );
    const saved = [last, ...existing].slice(0, 8);
    const patch = {
      lastConnection: last,
      savedConnections: saved
    };
    if (last.gameDir) {
      patch.gameDir = last.gameDir;
    }
    state.settings = await window.pw.saveSettings(patch);
  }

  function disconnect() {
    stopAutoRefresh();
    clearReconnectTimer();
    state.connection = null;
    state.snapshot = null;
    state.displays = [];
    state.gameConfig = null;
    state.configDirty = false;
    state.connectionLost = false;
    state.pollFailures = 0;
    state.reconnectAttempts = 0;
    state.tokenInvalid = false;
    state.suppressAutoConnect = true;
    state.media = { entries: [], dir: null, query: '', loaded: false, loading: false };
    closeAllOverlays();
    setConnectionBanner('');
    showLostNotice('');
    showLandingView();
    renderLandingCandidates();
    toast('已断开连接');
  }

  async function returnToLandingLost() {
    stopAutoRefresh();
    clearReconnectTimer();
    state.connectionLost = true;
    state.suppressAutoConnect = false;
    state.connection = null;
    state.snapshot = null;
    state.displays = [];
    state.gameConfig = null;
    state.configDirty = false;
    state.pollFailures = 0;
    state.reconnectAttempts = 0;
    state.tokenInvalid = false;
    setConnectionBanner('');
    closeAllOverlays();
    showLandingView();
    showLostNotice('单机存档已关闭或游戏已退出。重新进入存档后会自动连接。');
    await refreshDiscovery({ silent: true, autoConnectAttempt: false });
  }

  /* ----------------------------------------------------------------------- */
  /* Polling                                                                 */
  /* ----------------------------------------------------------------------- */

  function stopAutoRefresh() {
    clearInterval(state.refreshTimer);
    state.refreshTimer = null;
  }

  function startAutoRefresh() {
    stopAutoRefresh();
    const seconds = Number(state.settings.autoRefreshSeconds);
    if (!seconds || seconds <= 0) {
      $('#refreshStatus').textContent = '自动刷新已关闭';
      if (state.connection) {
        updateRefreshStatus();
      }
      return;
    }
    state.refreshTimer = setInterval(() => {
      if (!state.connection || state.refreshInFlight) {
        return;
      }
      if (document.hidden) {
        return;
      }
      refreshState({ silent: true });
    }, seconds * 1000);
  }

  function updateRefreshStatus() {
    const el = $('#refreshStatus');
    if (!el) {
      return;
    }
    const seconds = Number(state.settings && state.settings.autoRefreshSeconds);
    if (state.tokenInvalid) {
      el.textContent = '需要访问令牌';
    } else if (state.pollFailures > 0 && state.connection) {
      el.textContent = `重连中（第 ${state.pollFailures} 次）…`;
    } else if (state.connectionLost) {
      el.textContent = '等待重新连接…';
    } else if (!seconds || seconds <= 0) {
      el.textContent = '手动刷新';
    } else {
      el.textContent = `更新于 ${formatTime(Date.now())}`;
    }
  }

  async function refreshState(options = {}) {
    const { manual = false, silent = false } = options;
    if (!state.connection || state.refreshInFlight) {
      return;
    }
    state.refreshInFlight = true;
    try {
      const response = await api('GET', '/api/state');
      if (response.ok && response.data && response.data.ok === true) {
        state.snapshot = response.data;
        state.displays = Array.isArray(response.data.displays) ? response.data.displays : [];
        if (response.data.config && !state.configDirty) {
          state.gameConfig = response.data.config;
        }
        const recovered = state.pollFailures > 0 || state.connectionLost || state.tokenInvalid;
        state.pollFailures = 0;
        state.reconnectAttempts = 0;
        state.tokenInvalid = false;
        state.connectionLost = false;
        clearReconnectTimer();
        if (state.connection) {
          state.connection.world = response.data.server?.name || state.connection.world;
          state.connection.platform = response.data.server?.platform || state.connection.platform;
          state.connection.version = response.data.server?.version || state.connection.version;
          state.connection.minecraftVersion = response.data.server?.minecraftVersion || state.connection.minecraftVersion;
        }
        setConnectionBanner('');
        $('#sideStatusDot').className = 'status-dot online';
        updateRefreshStatus();
        updateChrome();
        const overlaysOpen = $('#overlayRoot').children.length > 0;
        const editingGameConfig = state.currentView === 'settings' && state.configDirty;
        if (!overlaysOpen && !editingGameConfig) {
          if (viewSignature() !== state.lastViewSignature) {
            renderView({ animate: false });
          } else {
            updateLiveFields();
          }
        } else {
          updateLiveFields();
        }
        if (recovered) {
          toast('已重新连接游戏', 'success');
        }
        if (manual) {
          toast('状态已刷新', 'success');
        }
      } else if (response.status === 401) {
        handlePollFailure(response.error || '访问令牌无效或已更改', { manual, silent, tokenInvalid: true });
      } else {
        handlePollFailure(response.error || '无法读取游戏状态', { manual, silent });
      }
    } catch (error) {
      handlePollFailure(error.message || '无法读取游戏状态', { manual, silent });
    } finally {
      state.refreshInFlight = false;
    }
  }

  function handlePollFailure(message, options = {}) {
    const { manual = false, tokenInvalid = false } = options;
    if (tokenInvalid) {
      state.tokenInvalid = true;
      state.pollFailures = 0;
      state.connectionLost = true;
      clearReconnectTimer();
      stopAutoRefresh();
      $('#sideStatusDot').className = 'status-dot offline';
      setConnectionBanner('访问令牌已失效，点击重新输入', 'token');
      updateRefreshStatus();
      if (manual) {
        toast(message, 'error');
      }
      return;
    }
    state.pollFailures += 1;
    state.reconnectAttempts += 1;
    $('#sideStatusDot').className = 'status-dot offline';
    if (manual) {
      toast(message, 'error');
    }
    if (state.pollFailures >= MAX_RECONNECT_ATTEMPTS) {
      returnToLandingLost();
      return;
    }
    if (state.pollFailures >= 2 && isSingleplayerConnection(state.connection)) {
      window.pw.bridgeState().then((bridge) => {
        if (!state.connection) {
          return;
        }
        if (!bridge || !bridge.present || !bridge.alive) {
          returnToLandingLost();
        }
      }).catch(() => {
        // ignore bridge probe failures
      });
    }
    setConnectionBanner(`连接中断，正在重连（第 ${state.pollFailures} 次）…`, 'retry');
    updateRefreshStatus();
    scheduleReconnect();
  }

  /* ----------------------------------------------------------------------- */
  /* App shell                                                               */
  /* ----------------------------------------------------------------------- */

  function updateChrome() {
    const snapshot = state.snapshot;
    const conn = state.connection;
    if (!snapshot || !conn) {
      return;
    }
    const server = snapshot.server || {};
    $('#sideWorldName').textContent = server.name || conn.world || '单机世界';
    $('#sideConnectionMeta').textContent = `${server.platform || conn.platform || 'Minecraft'} · ${server.minecraftVersion || conn.minecraftVersion || '1.21.1'}`;
    $('#sideBaseUrl').textContent = conn.baseUrl.replace(/^https?:\/\//, '');
    const displayCount = state.displays.length || server.frameCount || 0;
    $('#navDisplayCount').textContent = String(displayCount);
    const mediaCount = state.media.loaded ? state.media.entries.length : '';
    $('#navMediaCount').textContent = mediaCount === '' ? '' : String(mediaCount);
    $('#appVersion').textContent = state.info?.version || server.version || '1.8.8';
  }

  function navigate(view) {
    if (!VIEW_META[view]) {
      view = 'dashboard';
    }
    if (state.currentView === 'settings' && view !== 'settings') {
      state.configDirty = false;
    }
    state.currentView = view;
    $$('#mainNav .nav-item').forEach((button) => {
      button.classList.toggle('active', button.dataset.view === view);
    });
    const meta = VIEW_META[view];
    $('#pageTitle').textContent = meta.title;
    const container = $('#viewContainer');
    if (container) {
      container.scrollTop = 0;
    }
    updateSubtitle();
    renderView({ animate: true });
  }

  function viewSignature() {
    const view = state.currentView;
    const snapshot = state.snapshot;
    const server = snapshot && snapshot.server ? snapshot.server : {};
    const connection = state.connection;
    const payload = {
      view,
      displays: state.displays,
      server: {
        name: server.name || '',
        platform: server.platform || '',
        version: server.version || '',
        minecraftVersion: server.minecraftVersion || '',
        onlinePlayers: server.onlinePlayers || 0,
        maxPlayers: server.maxPlayers || 0,
        frameCount: server.frameCount || 0,
        linkedGroups: server.linkedGroups || 0,
        canRemoveDisplays: Boolean(server.canRemoveDisplays),
        players: server.players || [],
        configPath: server.configPath || ''
      },
      connection: connection
        ? [connection.baseUrl, connection.gameDir, connection.world, connection.platform, connection.version, connection.minecraftVersion]
        : null
    };
    if (view === 'connection') {
      payload.candidates = state.candidates.map((candidate) => [candidate.id, Boolean(candidate.online), Boolean(candidate.needsToken)]);
      payload.settings = state.settings;
    } else if (view === 'settings') {
      payload.settings = state.settings;
      payload.config = state.gameConfig;
      payload.configUi = [state.configDirty, state.configShowToken];
    } else if (view === 'media') {
      payload.settings = state.settings;
      payload.media = [
        state.media.loaded,
        state.media.dir,
        state.media.query,
        state.media.loading,
        state.media.entries.map((entry) => [entry.name, entry.size, entry.mtime])
      ];
    } else if (view === 'displays') {
      payload.filters = [state.displayQuery, state.displayFilter];
    }
    return JSON.stringify(payload);
  }

  function updateLiveFields() {
    const server = state.snapshot && state.snapshot.server;
    if (!server) {
      return;
    }
    $$('[data-live="uptime"]').forEach((element) => {
      element.textContent = formatDuration(server.uptimeSeconds);
    });
    updateRefreshStatus();
  }

  function updateSubtitle() {
    const server = state.snapshot?.server;
    const meta = VIEW_META[state.currentView];
    if (!meta) {
      return;
    }
    if (state.currentView === 'dashboard' && server) {
      $('#pageSubtitle').textContent = `${server.name || '单机世界'} · ${server.platform || 'Minecraft'} ${server.minecraftVersion || ''}`.trim();
      return;
    }
    if (state.currentView === 'displays' && server) {
      const totalFrames = Number(server.frameCount) || state.displays.reduce((sum, display) => sum + Math.max(1, Number(display.frameCount) || 1), 0);
      $('#pageSubtitle').textContent = `共 ${state.displays.length} 个布局组 · ${totalFrames} 个画框 · ${server.canRemoveDisplays ? '支持删除画框组' : '画框方块由游戏内管理'}`;
      return;
    }
    if (state.currentView === 'media' && state.media.dir) {
      $('#pageSubtitle').textContent = state.media.dir;
      return;
    }
    if (state.currentView === 'map') {
      const worlds = mapWorlds();
      $('#pageSubtitle').textContent = `共 ${state.displays.length} 个布局组 · ${worlds.length} 个维度 · 拖动平移 / 滚轮缩放 / 点击编辑`;
      return;
    }
    $('#pageSubtitle').textContent = meta.subtitle;
  }

  function renderView(options = {}) {
    const container = $('#viewContainer');
    if (!state.connection || !state.snapshot) {
      return;
    }
    const { animate = false } = options;
    const scrollTop = container.scrollTop;
    if (state.currentView !== 'map') {
      state.mapRuntime = null;
    }
    let html = '';
    switch (state.currentView) {
      case 'displays':
        html = renderDisplaysView();
        break;
      case 'map':
        html = renderMapView();
        break;
      case 'media':
        html = renderMediaView();
        break;
      case 'connection':
        html = renderConnectionView();
        break;
      case 'settings':
        html = renderSettingsView();
        break;
      default:
        html = renderDashboardView();
        break;
    }
    container.innerHTML = html;
    if (animate) {
      container.firstElementChild?.classList.add('page-enter');
    }
    state.lastViewSignature = viewSignature();
    bindImageFallbacks(container);
    updateSubtitle();
    updateChrome();
    if (state.currentView === 'connection') {
      bindConnectionForm();
    }
    if (state.currentView === 'media') {
      bindMediaDropZone();
    }
    if (state.currentView === 'settings') {
      bindSettingsControls();
    }
    if (state.currentView === 'map') {
      mountMapView();
    }
    container.scrollTop = scrollTop;
  }

  /* ----------------------------------------------------------------------- */
  /* Dashboard view                                                          */
  /* ----------------------------------------------------------------------- */

  function renderDashboardView() {
    const server = state.snapshot.server || {};
    const displays = state.displays;
    const withImage = displays
      .filter((display) => display.hasImage)
      .reduce((sum, display) => sum + Math.max(1, Number(display.frameCount) || 1), 0);
    const frameCount = Number(server.frameCount) || displays.reduce((sum, display) => sum + Math.max(1, Number(display.frameCount) || 1), 0);
    const linkedGroups = Number(server.linkedGroups) || 0;
    const percent = frameCount > 0 ? Math.round((withImage / frameCount) * 100) : 0;
    const players = Array.isArray(server.players) ? server.players : [];
    const recent = displays.slice(0, 5);
    const previewHtml = recent.length > 0
      ? recent.map((display) => miniDisplayHtml(display)).join('')
      : `<div class="empty-state">
           <div class="empty-state-icon">${icon('frame')}</div>
           <strong>还没有画框</strong>
           <p>在单机世界里放置自定义画框后，这里会实时出现画框卡片。</p>
           <button class="btn btn-primary btn-sm" data-act="goto" data-view="displays">查看画框管理</button>
         </div>`;
    const activityHtml = state.activity.length > 0
      ? state.activity.slice(0, 6).map((item) => `
          <div class="activity-item">
            <span class="activity-dot"></span>
            <div><span>${escapeHtml(item.text)}</span><span class="activity-time">${escapeHtml(formatTime(item.time))}</span></div>
          </div>`).join('')
      : `<div class="detected-empty" style="padding:18px 14px">${icon('clock')}<span>操作记录会显示在这里</span></div>`;

    return `
      <div class="dashboard-page">
        <div class="stat-grid">
          <div class="stat-card">
            <div class="stat-top">
              <div class="stat-icon">${icon('frame')}</div>
              <span class="badge badge-muted">${escapeHtml(server.platform || 'Minecraft')}</span>
            </div>
            <div class="stat-label">画框总数</div>
            <div class="stat-value">${frameCount}</div>
            <div class="stat-sub">${displays.length} 个布局组 · ${linkedGroups} 个联动分组</div>
          </div>
          <div class="stat-card">
            <div class="stat-top">
              <div class="stat-icon green">${icon('image')}</div>
              <span class="badge badge-success">${percent}%</span>
            </div>
            <div class="stat-label">已设置画面</div>
            <div class="stat-value">${withImage}<small>/ ${frameCount}</small></div>
            <div class="stat-sub">${withImage === frameCount && frameCount > 0 ? '所有画框都在展示内容' : `${frameCount - withImage} 个空画框`}</div>
          </div>
          <div class="stat-card">
            <div class="stat-top">
              <div class="stat-icon brown">${icon('layers')}</div>
              <span class="badge badge-muted">同步</span>
            </div>
            <div class="stat-label">联动分组</div>
            <div class="stat-value">${linkedGroups}</div>
            <div class="stat-sub">使用展示框连接器合并</div>
          </div>
          <div class="stat-card">
            <div class="stat-top">
              <div class="stat-icon blue">${icon('users')}</div>
              <span class="badge badge-blue">在线</span>
            </div>
            <div class="stat-label">在线玩家</div>
            <div class="stat-value">${Number(server.onlinePlayers) || 0}<small>/ ${Number(server.maxPlayers) || 1}</small></div>
            <div class="stat-sub">${players.length > 0 ? escapeHtml(players.join('、')) : '单机本地世界'}</div>
          </div>
        </div>

        <div class="dash-grid">
          <div class="card-stack">
            <section class="panel-card">
              <div class="panel-head">
                <div>
                  <h3>${icon('sparkles')}快速操作</h3>
                  <p>常用管理入口</p>
                </div>
              </div>
              <div class="panel-body">
                <div class="quick-grid">
                  <button class="quick-card" data-act="goto" data-view="displays">
                    <span class="quick-icon">${icon('frame')}</span>
                    <div><strong>管理画框</strong><span>修改画面与裁剪</span></div>
                  </button>
                  <button class="quick-card" data-act="goto" data-view="media">
                    <span class="quick-icon">${icon('upload')}</span>
                    <div><strong>导入本地媒体</strong><span>图片 / GIF / MP4</span></div>
                  </button>
                  <button class="quick-card" data-act="open-web-panel">
                    <span class="quick-icon">${icon('monitor')}</span>
                    <div><strong>浏览器面板</strong><span>在浏览器中打开</span></div>
                  </button>
                </div>
              </div>
            </section>

            <section class="panel-card">
              <div class="panel-head">
                <div>
                  <h3>${icon('frame')}画框概览</h3>
                  <p>显示前 ${recent.length} 个画框，点击即可编辑</p>
                </div>
                <button class="link-btn" data-act="goto" data-view="displays">查看全部 ${displays.length} 个布局组</button>
              </div>
              <div class="panel-body">
                ${recent.length > 0 ? `<div class="preview-stack">${previewHtml}</div>` : previewHtml}
              </div>
            </section>
          </div>

          <div class="card-stack">
            <section class="panel-card">
              <div class="panel-head">
                <div>
                  <h3>${icon('plug')}当前连接</h3>
                  <p>${escapeHtml(server.name || '单机世界')}</p>
                </div>
                <span class="badge badge-success">本地直连</span>
              </div>
              <div class="panel-body">
                <div class="kv-list">
                  <div class="kv-row"><span class="kv-key">运行平台</span><span class="kv-value">${escapeHtml(server.platform || '—')}</span></div>
                  <div class="kv-row"><span class="kv-key">版本</span><span class="kv-value amber">Picture Wall ${escapeHtml(server.version || '—')}</span></div>
                  <div class="kv-row"><span class="kv-key">Minecraft</span><span class="kv-value">${escapeHtml(server.minecraftVersion || '—')}</span></div>
                  <div class="kv-row"><span class="kv-key">管理地址</span><span class="kv-value mono">${escapeHtml(state.connection.baseUrl.replace(/^https?:\/\//, ''))}</span></div>
                  <div class="kv-row"><span class="kv-key">运行时间</span><span class="kv-value" data-live="uptime">${escapeHtml(formatDuration(server.uptimeSeconds))}</span></div>
                </div>
              </div>
            </section>

            <section class="panel-card">
              <div class="panel-head">
                <div>
                  <h3>${icon('clock')}最近操作</h3>
                  <p>仅保存在本机</p>
                </div>
              </div>
              <div class="panel-body">
                <div class="activity-list">${activityHtml}</div>
              </div>
            </section>
          </div>
        </div>
      </div>`;
  }

  function miniDisplayHtml(display) {
    const src = safeImageSrc(display.source);
    const thumb = src && !isVideoLikeSource(display.source)
      ? `<img data-fallback src="${escapeHtml(src)}" alt="">`
      : icon(display.hasImage ? 'film' : 'frame');
    return `
      <div class="mini-display" data-act="open-display" data-id="${escapeHtml(display.id)}">
        <div class="mini-thumb">${thumb}</div>
        <div class="mini-info">
          <strong>${escapeHtml(display.hasImage ? sourceLabel(display.source) : '空画框')}</strong>
          <span>${escapeHtml(worldLabel(display.world))} · ${display.x}, ${display.y}, ${display.z}${Number(display.frameCount) > 1 ? ` · ${display.frameCount} 格布局` : ''}${display.group ? ' · 联动画框组' : ''}</span>
        </div>
        ${icon('chevron')}
      </div>`;
  }

  /* ----------------------------------------------------------------------- */
  /* Displays view                                                           */
  /* ----------------------------------------------------------------------- */

  function filteredDisplays() {
    const query = state.displayQuery.trim().toLowerCase();
    return state.displays.filter((display) => {
      if (state.displayFilter === 'filled' && !display.hasImage) {
        return false;
      }
      if (state.displayFilter === 'empty' && display.hasImage) {
        return false;
      }
      if (state.displayFilter === 'layout' && !(Number(display.columns) > 1 || Number(display.rows) > 1 || Number(display.frameCount) > 1)) {
        return false;
      }
      if (state.displayFilter === 'group' && !display.group) {
        return false;
      }
      if (!query) {
        return true;
      }
      const haystack = [
        display.source,
        display.world,
        `${display.x}, ${display.y}, ${display.z}`,
        display.group,
        display.facing,
        `${display.columns}x${display.rows}`,
        kindLabel(display.kind)
      ].join(' ').toLowerCase();
      return haystack.includes(query);
    });
  }

  function renderDisplaysView() {
    const filters = [
      { key: 'all', label: '全部' },
      { key: 'filled', label: '有画面' },
      { key: 'empty', label: '空画框' },
      { key: 'layout', label: '多格布局' },
      { key: 'group', label: '联动组' }
    ];
    return `
      <div class="displays-page">
        <div class="page-head">
          <div>
            <h2>世界中的画框布局</h2>
            <p>自动获取游戏内画框布局、朝向与画面配置，可修改并同步整个布局组</p>
          </div>
          <div class="head-actions">
            <button class="btn btn-ghost btn-sm" data-act="refresh-state">${icon('refresh')}刷新</button>
          </div>
        </div>
        <div class="toolbar">
          <div class="search-box">
            ${icon('search')}
            <input id="displaySearch" type="text" placeholder="搜索来源、坐标、世界、朝向或联动组…" value="${escapeHtml(state.displayQuery)}" autocomplete="off">
          </div>
          <div class="segmented" id="displayFilters">
            ${filters.map((item) => `<button class="${state.displayFilter === item.key ? 'active' : ''}" data-act="filter-displays" data-filter="${item.key}">${item.label}</button>`).join('')}
          </div>
          <span class="toolbar-count" id="displayCountLabel">${displayCountLabel()}</span>
        </div>
        <div class="display-grid" id="displayGrid">${displaysGridHtml()}</div>
      </div>`;
  }

  function displayCountLabel() {
    const list = filteredDisplays();
    return `显示 ${list.length} / ${state.displays.length} 个布局组`;
  }

  function displaysGridHtml() {
    const list = filteredDisplays();
    if (state.displays.length === 0) {
      return `<div class="empty-state" style="grid-column:1/-1">
        <div class="empty-state-icon">${icon('frame')}</div>
        <strong>这个存档里还没有自定义画框</strong>
        <p>回到游戏，在工作台合成自定义画框并贴在墙上。画框所在区块加载后，会自动出现在这里。</p>
      </div>`;
    }
    if (list.length === 0) {
      return `<div class="empty-state" style="grid-column:1/-1">
        <div class="empty-state-icon">${icon('search')}</div>
        <strong>没有匹配的画框</strong>
        <p>试试更换搜索关键词或筛选条件。</p>
        <button class="btn btn-ghost btn-sm" data-act="clear-display-filter">清除筛选</button>
      </div>`;
    }
    return list.map((display) => displayCardHtml(display)).join('');
  }

  function facingLabel(facing) {
    const key = String(facing || '').toLowerCase();
    const labels = { north: '朝北', south: '朝南', east: '朝东', west: '朝西' };
    return labels[key] || '';
  }

  function layoutCells(display) {
    const actualColumns = Math.max(1, Number(display.columns) || 1);
    const actualRows = Math.max(1, Number(display.rows) || 1);
    const columns = Math.min(actualColumns, 12);
    const rows = Math.min(actualRows, 12);
    const total = columns * rows;
    const actualTotal = actualColumns * actualRows;
    const frameCount = Math.max(1, Number(display.frameCount) || 1);
    const mask = typeof display.cells === 'string' ? display.cells : '';
    const hasMask = mask.length === actualTotal && /^[01]+$/.test(mask);
    let filled = 0;
    let placedTotal = 0;
    if (hasMask) {
      for (let index = 0; index < mask.length; index += 1) {
        if (mask[index] === '1') {
          placedTotal += 1;
        }
      }
    } else {
      placedTotal = Math.min(actualTotal, frameCount);
    }
    let html = '';
    for (let row = 0; row < rows; row += 1) {
      for (let column = 0; column < columns; column += 1) {
        const actualIndex = row * actualColumns + column;
        const occupied = hasMask
          ? mask[actualIndex] === '1'
          : actualIndex < Math.min(actualTotal, frameCount);
        if (occupied) {
          filled += 1;
        }
        html += `<span class="layout-cell ${occupied ? '' : 'placeholder'}"></span>`;
      }
    }
    const truncated = columns < actualColumns || rows < actualRows;
    return {
      columns,
      rows,
      actualColumns,
      actualRows,
      total,
      actualTotal,
      filled,
      placedTotal,
      truncated,
      html
    };
  }

  function layoutPreviewHtml(display) {
    const layout = layoutCells(display);
    return `<div class="layout-preview" style="grid-template-columns:repeat(${layout.columns}, 1fr)">${layout.html}</div>`;
  }

  function displayCardHtml(display) {
    const src = safeImageSrc(display.source);
    const layout = layoutCells(display);
    const crop = Array.isArray(display.crop) ? display.crop : [0, 0, 0, 0];
    const hasCrop = crop.some((value) => Number(value) > 0);
    const video = isVideoLikeSource(display.source);
    const thumbContent = !display.hasImage
      ? `<div class="thumb-empty-content">${icon('frame')}<span>空画框</span></div>`
      : (src && !video
        ? `<img data-fallback src="${escapeHtml(src)}" alt="">`
        : `<div class="thumb-empty-content">${icon(video ? 'film' : 'image')}<span>${video ? '视频画面' : '等待预览'}</span></div>`);
    return `
      <article class="display-card" data-act="open-display" data-id="${escapeHtml(display.id)}">
        <div class="display-thumb ${!display.hasImage ? 'empty' : ''}">
          ${thumbContent}
          <div class="thumb-badges">
            <div class="thumb-badge-group">
              ${display.hasImage
                ? '<span class="thumb-badge green">已设置</span>'
                : '<span class="thumb-badge">未设置</span>'}
              ${display.group ? '<span class="thumb-badge amber">联动</span>' : (Number(display.frameCount) > 1 ? '<span class="thumb-badge amber">布局</span>' : '')}
            </div>
          </div>
          <div class="thumb-layout" title="${layout.actualColumns} × ${layout.actualRows} 布局" style="grid-template-columns:repeat(${layout.columns}, 1fr)">${layout.html}</div>
        </div>
        <div class="display-card-body">
          <div class="display-title-row">
            <span class="display-title">${escapeHtml(sourceLabel(display.source))}</span>
            <span class="display-coords">${display.x}, ${display.y}, ${display.z}</span>
          </div>
          <div class="display-source">${escapeHtml(worldLabel(display.world))} · ${escapeHtml(kindLabel(display.kind))}${facingLabel(display.facing) ? ` · ${escapeHtml(facingLabel(display.facing))}` : ''}</div>
          <div class="display-meta-row">
            <span class="meta-chip">${icon('grid')}${layout.actualColumns} × ${layout.actualRows}</span>
            ${display.group ? `<span class="meta-chip">${icon('layers')}联动组</span>` : (Number(display.frameCount) > 1 ? `<span class="meta-chip">${icon('layers')}自动布局</span>` : '')}
            ${hasCrop ? `<span class="meta-chip">${icon('crop')}已裁剪</span>` : ''}
            ${Number(display.frameCount) > 1 ? `<span class="meta-chip">${icon('frame')}${display.frameCount} 个画框</span>` : ''}
          </div>
        </div>
      </article>`;
  }

  function refreshDisplaysGrid() {
    const grid = $('#displayGrid');
    if (!grid) {
      return;
    }
    grid.innerHTML = displaysGridHtml();
    bindImageFallbacks(grid);
    const label = $('#displayCountLabel');
    if (label) {
      label.textContent = displayCountLabel();
    }
  }

  /* ----------------------------------------------------------------------- */
  /* 2D map view                                                             */
  /* ----------------------------------------------------------------------- */

  const mapImageCache = new Map();
  const MAP_TERRAIN_RESOLUTION = 80;
  const MAP_TERRAIN_PADDING = 24;
  const MAP_TERRAIN_MIN_SPAN = 64;
  const MAP_TERRAIN_TTL_MS = 45000;
  const MAP_TERRAIN_RETRY_MS = 15000;
  const MAP_TERRAIN_CACHE_LIMIT = 10;
  const MAP_TERRAIN_MODES = ['off', 'biome', 'block'];
  const mapTerrainCache = new Map();
  const mapTerrainState = { key: '', active: null, timer: 0 };
  const BIOME_NAMES = {
    ocean: '海洋', deep_ocean: '深海', cold_ocean: '冷水海洋', deep_cold_ocean: '冷水深海',
    frozen_ocean: '冻洋', deep_frozen_ocean: '封冻深海', lukewarm_ocean: '温水海洋', deep_lukewarm_ocean: '温水深海',
    warm_ocean: '暖水海洋', river: '河流', frozen_river: '冻河',
    plains: '平原', sunflower_plains: '向日葵平原', meadow: '草甸', snowy_plains: '雪原', ice_spikes: '冰刺之地',
    beach: '沙滩', snowy_beach: '积雪沙滩', desert: '沙漠', badlands: '恶地', eroded_badlands: '风蚀恶地',
    wooded_badlands: '疏林恶地', forest: '森林', flower_forest: '繁花森林', birch_forest: '桦木森林',
    old_growth_birch_forest: '原始桦木森林', dark_forest: '黑森林', taiga: '针叶林', old_growth_pine_taiga: '原始松木针叶林',
    old_growth_spruce_taiga: '原始云杉针叶林', snowy_taiga: '积雪针叶林', grove: '雪林', snowy_slopes: '积雪山坡',
    jagged_peaks: '尖峭山峰', frozen_peaks: '冰封山峰', stony_peaks: '裸岩山峰', stony_shore: '石岸',
    windswept_gravelly_hills: '风袭沙砾丘陵', windswept_hills: '风袭丘陵', windswept_forest: '风袭森林',
    windswept_savanna: '风袭热带草原', jungle: '丛林', sparse_jungle: '稀疏丛林', bamboo_jungle: '竹林',
    savanna: '热带草原', savanna_plateau: '热带高原', swamp: '沼泽', mangrove_swamp: '红树林沼泽',
    cherry_grove: '樱花树林', pale_garden: '苍白之园', lush_caves: '繁茂洞穴', dripstone_caves: '溶洞',
    deep_dark: '深暗之域', the_void: '虚空', the_end: '末地', end_highlands: '末地高地', end_midlands: '末地内陆',
    small_end_islands: '末地小型岛屿', end_barrens: '末地荒地', nether_wastes: '下界荒地', crimson_forest: '绯红森林',
    warped_forest: '诡异森林', soul_sand_valley: '灵魂沙峡谷', basalt_deltas: '玄武岩三角洲'
  };

  function biomeDisplayName(id) {
    const path = String(id || '').replace(/^[^:]*:/, '').replace(/^[^/]*\//, '');
    if (BIOME_NAMES[path]) {
      return BIOME_NAMES[path];
    }
    return path.split('_').map((part) => part.charAt(0).toUpperCase() + part.slice(1)).join(' ');
  }

  function mapWorlds() {
    const worlds = [];
    for (const display of state.displays) {
      const world = display.world || 'unknown';
      if (!worlds.includes(world)) {
        worlds.push(world);
      }
    }
    return worlds;
  }

  function ensureMapState() {
    const worlds = mapWorlds();
    const current = state.mapState && typeof state.mapState === 'object'
      ? state.mapState
      : { world: null, k: 0, tx: 0, ty: 0, fittedWorld: '', selectedId: null, terrainMode: null };
    if (!current.world || !worlds.includes(current.world)) {
      current.world = worlds[0] || null;
      current.k = 0;
      current.tx = 0;
      current.ty = 0;
      current.fittedWorld = '';
    }
    state.mapState = current;
    return current;
  }

  function mapDisplays() {
    const map = state.mapState;
    if (!map || !map.world) {
      return [];
    }
    return state.displays.filter((display) => (display.world || 'unknown') === map.world);
  }

  function mapFootprint(display) {
    const facing = String(display.facing || '').toLowerCase();
    const columns = Math.max(1, Number(display.columns) || 1);
    const rows = Math.max(1, Number(display.rows) || 1);
    let x0 = display.x;
    let x1 = display.x;
    let z0 = display.z;
    let z1 = display.z;
    if (facing === 'north') {
      x0 = display.x - columns + 1;
    } else if (facing === 'east') {
      z0 = display.z - columns + 1;
    } else if (facing === 'west') {
      z1 = display.z + columns - 1;
    } else {
      x1 = display.x + columns - 1;
    }
    return { x0, x1, z0, z1, columns, rows, facing };
  }

  function facingLabel(facing) {
    const labels = { north: '朝北', south: '朝南', east: '朝东', west: '朝西' };
    return labels[String(facing || '').toLowerCase()] || '';
  }

  function renderMapView() {
    const map = ensureMapState();
    const worlds = mapWorlds();
    const displays = mapDisplays();
    const withImage = displays.filter((display) => display.hasImage).length;
    const terrainMode = mapTerrainMode();
    const terrainLabels = { off: '关闭', biome: '群系', block: '方块' };
    const worldTabs = worlds.length > 0
      ? worlds.map((world) => `<button class="${world === map.world ? 'active' : ''}" data-act="map-world" data-world="${escapeHtml(world)}">${escapeHtml(worldLabel(world))}</button>`).join('')
      : '';
    const terrainTabs = MAP_TERRAIN_MODES.map((mode) =>
      `<button class="${mode === terrainMode ? 'active' : ''}" data-act="map-terrain-mode" data-mode="${mode}" title="${mode === 'biome' ? '像种子地图一样按生物群系着色（未加载区块同样可见）' : mode === 'block' ? '按实际顶部方块地图颜色着色（仅已加载区块）' : '不绘制地形'}">${terrainLabels[mode]}</button>`
    ).join('');
    return `
      <div class="map-page">
        <div class="page-head">
          <div>
            <h2>二维地图</h2>
            <p>按维度把画框投影到 X/Z 平面：右方向为东（+X），下方向为南（+Z）。拖动平移，滚轮缩放，点击画框直接编辑。</p>
          </div>
          <div class="head-actions">
            <button class="btn btn-ghost btn-sm" data-act="map-fit">${icon('crop')}适应全部</button>
            <button class="btn btn-ghost btn-sm" data-act="map-zoom-out">－</button>
            <button class="btn btn-ghost btn-sm" data-act="map-zoom-in">＋</button>
          </div>
        </div>
        <div class="map-toolbar">
          <div class="segmented" id="mapWorldTabs">${worldTabs || '<span class="map-world-empty">暂无维度</span>'}</div>
          <div class="segmented map-terrain-modes" id="mapTerrainModes" title="地形渲染模式">${terrainTabs}</div>
          <div class="map-legend">
            <span class="map-legend-item"><i class="map-swatch filled"></i>已设置画面</span>
            <span class="map-legend-item"><i class="map-swatch empty"></i>空画框</span>
            <span class="map-legend-item" id="mapTerrainStatus">${mapTerrainStatusText()}</span>
            <span class="map-legend-item">${icon('frame')}${displays.length} 个布局组 · ${withImage} 个已设置</span>
          </div>
        </div>
        <div class="map-biome-legend" id="mapBiomeLegend"></div>
        <div class="map-stage" id="mapStage">
          <canvas id="mapCanvas" class="map-canvas"></canvas>
          <div class="map-tooltip hidden" id="mapTooltip"></div>
          <div class="map-compass" aria-hidden="true"><span>N</span><i></i></div>
          <div class="map-empty ${displays.length === 0 ? '' : 'hidden'}" id="mapEmpty">
            ${icon('map')}
            <strong>${worlds.length === 0 ? '还没有画框' : '这个维度还没有画框'}</strong>
            <p>在游戏中放置自定义画框后，它会自动出现在地图上。</p>
          </div>
        </div>
      </div>`;
  }

  function resizeMapCanvas() {
    const runtime = state.mapRuntime;
    if (!runtime) {
      return;
    }
    const rect = runtime.stage.getBoundingClientRect();
    runtime.width = Math.max(1, Math.round(rect.width));
    runtime.height = Math.max(1, Math.round(rect.height));
    runtime.dpr = Math.max(1, Math.min(2, window.devicePixelRatio || 1));
    runtime.canvas.width = Math.round(runtime.width * runtime.dpr);
    runtime.canvas.height = Math.round(runtime.height * runtime.dpr);
    runtime.canvas.style.width = `${runtime.width}px`;
    runtime.canvas.style.height = `${runtime.height}px`;
  }

  function fitMapToDisplays(redraw = true) {
    const runtime = state.mapRuntime;
    const map = ensureMapState();
    if (!runtime) {
      return;
    }
    const { width, height } = runtime;
    const displays = mapDisplays();
    if (!displays.length || width <= 1 || height <= 1) {
      map.k = 1;
      map.tx = width / 2;
      map.ty = height / 2;
      map.fittedWorld = map.world || '';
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
    map.fittedWorld = map.world || '';
    if (redraw) {
      requestMapDraw();
      scheduleMapTerrainRefresh();
    }
  }

  function zoomMap(factor) {
    const runtime = state.mapRuntime;
    const map = ensureMapState();
    if (!runtime || !map.k) {
      return;
    }
    const cx = runtime.width / 2;
    const cy = runtime.height / 2;
    const k = Math.max(0.02, Math.min(64, map.k * factor));
    map.tx = cx - (cx - map.tx) * (k / map.k);
    map.ty = cy - (cy - map.ty) * (k / map.k);
    map.k = k;
    requestMapDraw();
    scheduleMapTerrainRefresh();
  }

  function requestMapDraw() {
    const runtime = state.mapRuntime;
    if (!runtime || runtime.raf) {
      return;
    }
    runtime.raf = requestAnimationFrame(() => {
      runtime.raf = 0;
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
    if (!display.hasImage) {
      return null;
    }
    const src = safeImageSrc(display.source);
    if (!src || isVideoLikeSource(display.source)) {
      return null;
    }
    let entry = mapImageCache.get(src);
    if (!entry) {
      const img = new Image();
      entry = { img, ready: false, failed: false };
      img.decoding = 'async';
      img.addEventListener('load', () => {
        entry.ready = true;
        requestMapDraw();
      });
      img.addEventListener('error', () => {
        entry.failed = true;
      });
      img.src = src;
      mapImageCache.set(src, entry);
    }
    return entry.ready ? entry.img : null;
  }

  function mapTerrainMode() {
    const map = ensureMapState();
    if (MAP_TERRAIN_MODES.includes(map.terrainMode)) {
      return map.terrainMode;
    }
    return map.terrain === false ? 'off' : 'biome';
  }

  function setMapTerrainMode(mode) {
    const map = ensureMapState();
    map.terrainMode = MAP_TERRAIN_MODES.includes(mode) ? mode : 'biome';
    map.terrain = map.terrainMode !== 'off';
  }

  function displayTerrainBounds() {
    const displays = mapDisplays();
    if (displays.length === 0) {
      return null;
    }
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
      if (span >= MAP_TERRAIN_MIN_SPAN) {
        return [min, max];
      }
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
    while (Math.max(spanX, spanZ) / step > 128 && step < 32) {
      step *= 2;
    }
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
    const binary = atob(String(text || ''));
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
    if (columns <= 0 || rows <= 0) {
      return null;
    }
    const cells = columns * rows;
    const heightBytes = decodeTerrainBytes(data.heights);
    const colorBytes = decodeTerrainBytes(data.colors);
    const biomeBytes = decodeTerrainBytes(data.biomeIndex);
    const palette = Array.isArray(data.biomes) ? data.biomes.map((entry) => {
      const color = Number(entry && entry.color) || 0;
      return {
        id: String((entry && entry.id) || ''),
        rgb: [(color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF]
      };
    }) : [];
    const hasHeights = heightBytes.length >= cells * 2;
    const hasColors = colorBytes.length >= cells * 3;
    const hasBiomes = biomeBytes.length >= cells && palette.length > 0;
    const useBiome = mode === 'biome' && hasBiomes;
    if (!useBiome && !hasColors) {
      return null;
    }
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
    const canvas = document.createElement('canvas');
    canvas.width = columns;
    canvas.height = rows;
    const context = canvas.getContext('2d');
    const image = context.createImageData(columns, rows);
    const pixels = image.data;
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
            pixels[offset + 3] = 0;
            continue;
          }
          red = entry.rgb[0];
          green = entry.rgb[1];
          blue = entry.rgb[2];
          counts.set(slot, (counts.get(slot) || 0) + 1);
        } else {
          if (hasHeights && heights[index] === unknownHeight) {
            pixels[offset + 3] = 0;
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
        pixels[offset] = Math.max(0, Math.min(255, Math.round(red * shade)));
        pixels[offset + 1] = Math.max(0, Math.min(255, Math.round(green * shade)));
        pixels[offset + 2] = Math.max(0, Math.min(255, Math.round(blue * shade)));
        pixels[offset + 3] = 255;
      }
    }
    context.putImageData(image, 0, 0);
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
    if (mode === 'off') {
      return '地形已关闭';
    }
    const world = (state.mapState && state.mapState.world) || '';
    const active = mapTerrainState.active;
    if (active && active.image && active.world === world && active.mode === mode) {
      const label = active.image.useBiome ? '群系' : '地形';
      return `${label} ${active.image.columns}×${active.image.rows} · 每格 ${active.image.step} 格`;
    }
    const pending = mapTerrainCache.get(mapTerrainState.key);
    if (pending && pending.failed) {
      return '地形不可用';
    }
    return '正在加载地形…';
  }

  function renderMapBiomeLegend() {
    const container = $('#mapBiomeLegend');
    if (!container) {
      return;
    }
    const world = (state.mapState && state.mapState.world) || '';
    const active = mapTerrainState.active;
    const available = mapTerrainMode() === 'biome' && active && active.image && active.world === world
      && active.image.biomeCounts && active.image.biomeCounts.length > 0;
    const html = available
      ? active.image.biomeCounts.slice(0, 8).map((item) =>
        `<span class="map-legend-item"><i class="map-swatch" style="background:${item.color}"></i>${escapeHtml(biomeDisplayName(item.id))}</span>`
      ).join('')
      : '';
    if (container.innerHTML !== html) {
      container.innerHTML = html;
    }
  }

  function updateMapTerrainStatus() {
    const element = $('#mapTerrainStatus');
    if (element) {
      element.textContent = mapTerrainStatusText();
    }
    $$('#mapTerrainModes button').forEach((button) => {
      button.classList.toggle('active', button.dataset.mode === mapTerrainMode());
    });
    renderMapBiomeLegend();
  }

  function scheduleMapTerrainRefresh(delay = 180) {
    if (mapTerrainState.timer) {
      clearTimeout(mapTerrainState.timer);
    }
    mapTerrainState.timer = setTimeout(() => {
      mapTerrainState.timer = 0;
      ensureMapTerrain();
    }, delay);
  }

  function ensureMapTerrain() {
    const runtime = state.mapRuntime;
    const map = state.mapState;
    if (!runtime || !map) {
      return;
    }
    const mode = mapTerrainMode();
    const world = map.world || '';
    if (mode === 'off' || !world || !state.connection) {
      updateMapTerrainStatus();
      return;
    }
    const bounds = mode === 'biome' ? viewportTerrainBounds(runtime, map) : displayTerrainBounds();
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
      if (Date.now() - (entry.at || 0) < MAP_TERRAIN_TTL_MS) {
        return;
      }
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
        if (oldestKey === key) {
          break;
        }
        mapTerrainCache.delete(oldestKey);
      }
    } else {
      entry.loading = true;
      entry.failed = false;
      entry.at = Date.now();
    }
    const resolution = bounds.resolution || MAP_TERRAIN_RESOLUTION;
    const query = `world=${encodeURIComponent(world)}&x0=${bounds.x0}&z0=${bounds.z0}&x1=${bounds.x1}&z1=${bounds.z1}&res=${resolution}${bounds.step ? `&step=${bounds.step}` : ''}`;
    updateMapTerrainStatus();
    api('GET', `/api/terrain?${query}`).then((response) => {
      entry.loading = false;
      entry.at = Date.now();
      const ok = response.ok && response.data && response.data.ok === true;
      entry.failed = !ok;
      if (ok) {
        entry.image = buildTerrainCanvas(response.data, mode);
      }
      if (mapTerrainState.key === key) {
        if (entry.image) {
          mapTerrainState.active = entry;
        }
        updateMapTerrainStatus();
      }
      requestMapDraw();
    }).catch(() => {
      entry.loading = false;
      entry.at = Date.now();
      entry.failed = true;
      if (mapTerrainState.key === key) {
        updateMapTerrainStatus();
      }
    });
  }

  function drawMap() {
    const runtime = state.mapRuntime;
    const map = state.mapState;
    if (!runtime || !map) {
      return;
    }
    const { ctx, width, height, dpr } = runtime;
    if (!ctx || width <= 1 || height <= 1) {
      return;
    }
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, width, height);

    const background = ctx.createLinearGradient(0, 0, 0, height);
    background.addColorStop(0, '#15161a');
    background.addColorStop(1, '#101114');
    ctx.fillStyle = background;
    ctx.fillRect(0, 0, width, height);

    const k = map.k || 1;
    const tx = map.tx;
    const ty = map.ty;
    const toScreenX = (worldX) => tx + worldX * k;
    const toScreenY = (worldZ) => ty + worldZ * k;
    const xMin = -tx / k;
    const xMax = (width - tx) / k;
    const zMin = -ty / k;
    const zMax = (height - ty) / k;

    const terrainMode = mapTerrainMode();
    const activeTerrain = mapTerrainState.active;
    const terrainVisible = terrainMode !== 'off' && activeTerrain && activeTerrain.image
      && activeTerrain.world === (map.world || '') && activeTerrain.mode === terrainMode;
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
      if (size * k < 6) {
        return;
      }
      ctx.beginPath();
      ctx.strokeStyle = color;
      ctx.lineWidth = 1;
      const startX = Math.floor(xMin / size) * size;
      for (let x = startX; x <= xMax; x += size) {
        const sx = Math.round(toScreenX(x)) + 0.5;
        ctx.moveTo(sx, 0);
        ctx.lineTo(sx, height);
      }
      const startZ = Math.floor(zMin / size) * size;
      for (let z = startZ; z <= zMax; z += size) {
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
    if (k >= 4) {
      drawGrid(1, 'rgba(255, 255, 255, 0.035)');
    }
    drawGrid(16, 'rgba(255, 255, 255, 0.055)');
    drawGrid(labelStep, 'rgba(248, 157, 19, 0.1)');

    ctx.font = '11px "Cascadia Code", Consolas, monospace';
    ctx.fillStyle = 'rgba(236, 233, 228, 0.42)';
    ctx.textBaseline = 'top';
    for (let x = Math.floor(xMin / labelStep) * labelStep; x <= xMax; x += labelStep) {
      ctx.fillText(String(x), toScreenX(x) + 5, 6);
    }
    for (let z = Math.floor(zMin / labelStep) * labelStep; z <= zMax; z += labelStep) {
      ctx.fillText(String(z), 6, toScreenY(z) + 5);
    }

    runtime.markers = [];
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
      const selected = map.selectedId === display.id;
      const hovered = runtime.hoverId === display.id;
      const radius = Math.min(5, Math.min(w, d) / 4);

      ctx.save();
      if (selected || hovered) {
        ctx.shadowColor = selected ? 'rgba(248, 157, 19, 0.6)' : 'rgba(255, 255, 255, 0.28)';
        ctx.shadowBlur = selected ? 16 : 10;
      } else if (terrainVisible) {
        ctx.shadowColor = 'rgba(0, 0, 0, 0.55)';
        ctx.shadowBlur = 8;
      }
      roundRectPath(ctx, sx, sy, w, d, radius);
      ctx.fillStyle = display.hasImage ? 'rgba(248, 157, 19, 0.2)' : 'rgba(148, 141, 132, 0.12)';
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
        ctx.strokeStyle = selected ? '#ffc766' : hovered ? 'rgba(255, 255, 255, 0.85)' : 'rgba(248, 157, 19, 0.8)';
      } else {
        ctx.setLineDash([4, 3]);
        ctx.strokeStyle = selected ? '#ffc766' : hovered ? 'rgba(255, 255, 255, 0.7)' : 'rgba(148, 141, 132, 0.6)';
      }
      ctx.stroke();
      ctx.restore();

      if ((w >= 18 || d >= 18) && footprint.facing) {
        const cx = sx + w / 2;
        const cy = sy + d / 2;
        const size = Math.min(5, Math.min(w, d) / 3);
        ctx.save();
        ctx.fillStyle = selected || hovered ? '#fff1d6' : 'rgba(236, 233, 228, 0.85)';
        ctx.beginPath();
        if (footprint.facing === 'north') {
          ctx.moveTo(cx, sy + 1);
          ctx.lineTo(cx - size, sy + 1 + size * 1.3);
          ctx.lineTo(cx + size, sy + 1 + size * 1.3);
        } else if (footprint.facing === 'south') {
          ctx.moveTo(cx, sy + d - 1);
          ctx.lineTo(cx - size, sy + d - 1 - size * 1.3);
          ctx.lineTo(cx + size, sy + d - 1 - size * 1.3);
        } else if (footprint.facing === 'east') {
          ctx.moveTo(sx + w - 1, cy);
          ctx.lineTo(sx + w - 1 - size * 1.3, cy - size);
          ctx.lineTo(sx + w - 1 - size * 1.3, cy + size);
        } else if (footprint.facing === 'west') {
          ctx.moveTo(sx + 1, cy);
          ctx.lineTo(sx + 1 + size * 1.3, cy - size);
          ctx.lineTo(sx + 1 + size * 1.3, cy + size);
        }
        ctx.closePath();
        ctx.fill();
        ctx.restore();
      }

      runtime.markers.push({ display, x: sx, y: sy, w, d });
    }

    let scaleBlocks = 1;
    for (const candidate of [1, 2, 4, 8, 16, 32, 64, 128, 256, 512, 1024, 2048]) {
      if (candidate * k <= 150) {
        scaleBlocks = candidate;
      }
    }
    const scalePx = scaleBlocks * k;
    const barX = width - scalePx - 22;
    const barY = height - 24;
    ctx.save();
    ctx.strokeStyle = 'rgba(236, 233, 228, 0.55)';
    ctx.lineWidth = 1.4;
    ctx.beginPath();
    ctx.moveTo(barX, barY - 6);
    ctx.lineTo(barX, barY);
    ctx.lineTo(barX + scalePx, barY);
    ctx.lineTo(barX + scalePx, barY - 6);
    ctx.stroke();
    ctx.fillStyle = 'rgba(236, 233, 228, 0.65)';
    ctx.textBaseline = 'bottom';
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
    const tooltip = $('#mapTooltip');
    if (!tooltip || !display) {
      return;
    }
    const facing = facingLabel(display.facing);
    tooltip.innerHTML = `
      <strong>${escapeHtml(sourceLabel(display.source))}</strong>
      <span>${escapeHtml(worldLabel(display.world))} · ${display.x}, ${display.y}, ${display.z}${facing ? ` · ${escapeHtml(facing)}` : ''}</span>
      <span>${display.columns} × ${display.rows} 布局 · ${display.frameCount || 1} 个画框${display.group ? ' · 联动组' : ''}</span>
      <em>点击编辑画面</em>`;
    tooltip.classList.remove('hidden');
    const rect = runtime.stage.getBoundingClientRect();
    const x = clientX - rect.left + 16;
    const y = clientY - rect.top + 16;
    const maxX = rect.width - tooltip.offsetWidth - 10;
    const maxY = rect.height - tooltip.offsetHeight - 10;
    tooltip.style.left = `${Math.max(10, Math.min(maxX, x))}px`;
    tooltip.style.top = `${Math.max(10, Math.min(maxY, y))}px`;
  }

  function hideMapTooltip() {
    const tooltip = $('#mapTooltip');
    if (tooltip) {
      tooltip.classList.add('hidden');
    }
  }

  function bindMapEvents(runtime) {
    const { canvas } = runtime;
    canvas.addEventListener('wheel', (event) => {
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

    canvas.addEventListener('pointerdown', (event) => {
      if (event.button !== 0) {
        return;
      }
      const map = ensureMapState();
      runtime.dragging = true;
      runtime.moved = false;
      runtime.start = { x: event.clientX, y: event.clientY, tx: map.tx, ty: map.ty };
      canvas.setPointerCapture(event.pointerId);
      canvas.classList.add('dragging');
      hideMapTooltip();
    });

    canvas.addEventListener('pointermove', (event) => {
      const map = ensureMapState();
      if (runtime.dragging) {
        const dx = event.clientX - runtime.start.x;
        const dy = event.clientY - runtime.start.y;
        if (Math.abs(dx) + Math.abs(dy) > 3) {
          runtime.moved = true;
        }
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
      canvas.style.cursor = hit ? 'pointer' : 'grab';
      if (hit) {
        showMapTooltip(runtime, hit, event.clientX, event.clientY);
      } else {
        hideMapTooltip();
      }
    });

    const endDrag = (event) => {
      if (!runtime.dragging) {
        return;
      }
      runtime.dragging = false;
      canvas.classList.remove('dragging');
      try {
        canvas.releasePointerCapture(event.pointerId);
      } catch {
        // pointer capture may already be released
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
        openDrawer(hit);
      }
    };
    canvas.addEventListener('pointerup', endDrag);
    canvas.addEventListener('pointercancel', () => {
      runtime.dragging = false;
      canvas.classList.remove('dragging');
    });
    canvas.addEventListener('pointerleave', () => {
      if (runtime.hoverId !== null) {
        runtime.hoverId = null;
        requestMapDraw();
      }
      hideMapTooltip();
    });
    canvas.addEventListener('dblclick', () => fitMapToDisplays(true));
  }

  function mountMapView() {
    const canvas = $('#mapCanvas');
    const stage = $('#mapStage');
    if (!canvas || !stage) {
      state.mapRuntime = null;
      return;
    }
    const map = ensureMapState();
    const runtime = {
      canvas,
      stage,
      ctx: canvas.getContext('2d'),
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
    state.mapRuntime = runtime;
    resizeMapCanvas();
    if (!map.k || map.fittedWorld !== (map.world || '')) {
      fitMapToDisplays(false);
    }
    bindMapEvents(runtime);
    ensureMapTerrain();
    updateMapTerrainStatus();
    requestMapDraw();
  }

  /* ----------------------------------------------------------------------- */
  /* Drawer / editor                                                         */
  /* ----------------------------------------------------------------------- */

  function findDisplay(id) {
    return state.displays.find((display) => display.id === id) || null;
  }

  function openDrawer(display, options = {}) {
    const existing = $('#drawerOverlay');
    if (existing) {
      existing.remove();
    }
    state.drawer = {
      displayId: display.id,
      display,
      draft: {
        source: options.source != null ? options.source : (display.source || ''),
        crop: Array.isArray(display.crop) ? display.crop.map((value) => Number(value) || 0) : [0, 0, 0, 0]
      },
      saving: false
    };
    const overlay = pushOverlay(drawerHtml(display), 'drawer-overlay', 'drawerOverlay');
    const img = $('#cropImage', overlay);
    if (img) {
      img.addEventListener('load', () => {
        if (!state.drawer) {
          return;
        }
        img.classList.remove('hidden');
        const placeholder = $('#cropPlaceholder', overlay);
        if (placeholder) {
          placeholder.classList.add('hidden');
        }
      });
      img.addEventListener('error', () => {
        if (!state.drawer) {
          return;
        }
        img.classList.add('hidden');
        const placeholder = $('#cropPlaceholder', overlay);
        if (placeholder) {
          placeholder.classList.remove('hidden');
          placeholder.innerHTML = `${icon('alert')}<span>无法加载预览，仍可保存该来源</span>`;
        }
      });
    }
    updateEditorPreview();
  }

  function drawerHtml(display) {
    const crop = state.drawer.draft.crop;
    const layout = layoutCells(display);
    const canRemove = Boolean(state.snapshot?.server?.canRemoveDisplays);
    const cropControls = [
      { index: 0, label: '左侧' },
      { index: 1, label: '顶部' },
      { index: 2, label: '右侧' },
      { index: 3, label: '底部' }
    ].map((item) => `
      <div class="crop-control">
        <div class="crop-control-head"><span>${item.label}</span><output data-crop-output="${item.index}">${crop[item.index]}%</output></div>
        <input type="range" min="0" max="99" step="1" value="${crop[item.index]}" data-crop="${item.index}">
      </div>`).join('');
    return `
      <aside class="drawer" role="dialog" aria-label="编辑画框">
        <div class="drawer-head">
          <div>
            <h2>编辑画框</h2>
            <p>${escapeHtml(worldLabel(display.world))} · ${escapeHtml(kindLabel(display.kind))}${facingLabel(display.facing) ? ` · ${escapeHtml(facingLabel(display.facing))}` : ''}${display.group ? ' · 联动画框组' : (Number(display.frameCount) > 1 ? ' · 自动拼接布局' : '')}</p>
          </div>
          <button class="icon-btn" data-act="close-overlay" title="关闭" aria-label="关闭">${icon('x')}</button>
        </div>
        <div class="drawer-body">
          <div class="editor-info-grid">
            <div class="info-tile"><span>坐标</span><strong>${display.x}, ${display.y}, ${display.z}</strong></div>
            <div class="info-tile"><span>维度</span><strong>${escapeHtml(worldLabel(display.world))}</strong></div>
            <div class="info-tile"><span>布局</span><strong>${layout.actualColumns} × ${layout.actualRows} · ${display.frameCount || 1} 个画框${facingLabel(display.facing) ? ` · ${escapeHtml(facingLabel(display.facing))}` : ''}</strong></div>
            <div class="info-tile"><span>同步范围</span><strong>${display.group ? '联动画框组' : (Number(display.frameCount) > 1 ? '自动拼接布局' : '独立画框')}</strong></div>
          </div>

          <div class="editor-section">
            <div class="editor-label"><span>画面预览与裁剪</span><span class="hint" id="drawerCropSummary"></span></div>
            <div class="crop-stage" id="cropStage">
              <div class="crop-placeholder" id="cropPlaceholder">${icon('image')}<span>尚未设置画面</span></div>
              <img id="cropImage" class="hidden" alt="">
              <div class="crop-shade top" id="cropShadeTop"></div>
              <div class="crop-shade bottom" id="cropShadeBottom"></div>
              <div class="crop-shade left" id="cropShadeLeft"></div>
              <div class="crop-shade right" id="cropShadeRight"></div>
              <div class="crop-border" id="cropBorder"></div>
            </div>
          </div>

          <div class="editor-section">
            <label class="editor-label" for="drawerSource"><span>图片来源</span><span class="hint">HTTP(S) 网址或 local: 文件名</span></label>
            <div class="source-input-row">
              <input id="drawerSource" type="text" maxlength="2048" value="${escapeHtml(state.drawer.draft.source)}" placeholder="https://example.com/wall.png 或 local:abc123" spellcheck="false" autocomplete="off">
              <button class="btn btn-ghost btn-sm" data-act="drawer-choose-media">${icon('folder')}本地媒体</button>
            </div>
            <p class="form-error hidden" id="drawerSourceError"></p>
          </div>

          <div class="editor-section">
            <div class="editor-label"><span>裁剪比例（百分比）</span><button class="link-btn" data-act="drawer-reset-crop">重置裁剪</button></div>
            <div class="crop-controls">${cropControls}</div>
            <p class="form-error hidden" id="drawerCropError"></p>
          </div>

          <div class="editor-section">
            <div class="editor-label"><span>布局预览</span><span class="hint">未放置的方格以灰色显示</span></div>
            <div class="layout-preview-wrap">
              ${layoutPreviewHtml(display)}
              <div class="layout-preview-caption">
                <strong>${layout.actualColumns} × ${layout.actualRows} 布局 · ${layout.placedTotal} 个画框</strong>
                实际放置 ${layout.placedTotal} 个画框，共 ${layout.actualTotal} 格。
                ${layout.placedTotal < layout.actualTotal ? `灰色方格为未放置区域（${layout.actualTotal - layout.placedTotal} 格）。` : '所有格子均已放置。'}
                ${layout.truncated ? ' 预览已按比例截断显示。' : ''}
                <span class="layout-sync-note">${icon('layers')}保存时同步整个${display.group ? '联动画框组' : '布局组'}（${display.frameCount || 1} 个画框）。</span>
              </div>
            </div>
          </div>

          <p class="form-error hidden" id="drawerSaveError"></p>
        </div>
        <div class="drawer-foot">
          ${canRemove ? `<button class="btn btn-danger btn-sm" data-act="drawer-remove">${icon('trash')}删除画框组</button>` : ''}
          <button class="btn btn-ghost btn-sm" data-act="drawer-clear">${icon('x')}清空画面</button>
          <div class="spacer"></div>
          <button class="btn btn-ghost btn-sm" data-act="close-overlay">取消</button>
          <button class="btn btn-primary btn-sm" id="drawerSaveBtn" data-act="drawer-save">${icon('check')}保存</button>
        </div>
      </aside>`;
  }

  function updateCropOverlay() {
    if (!state.drawer) {
      return;
    }
    const draft = state.drawer.draft;
    const crop = draft.crop;
    const source = draft.source.trim();
    const src = safeImageSrc(source);
    const video = isVideoLikeSource(source);
    const showCrop = Boolean(source) && !video && Boolean(src);
    const border = $('#cropBorder');
    const shades = ['#cropShadeTop', '#cropShadeBottom', '#cropShadeLeft', '#cropShadeRight'].map((id) => $(id));
    if (border) {
      border.style.display = showCrop ? 'block' : 'none';
      if (showCrop) {
        border.style.left = `${crop[0]}%`;
        border.style.right = `${crop[2]}%`;
        border.style.top = `${crop[1]}%`;
        border.style.bottom = `${crop[3]}%`;
      }
    }
    shades.forEach((shade, index) => {
      if (!shade) {
        return;
      }
      shade.style.display = showCrop && crop.some((value) => value > 0) ? 'block' : 'none';
      if (!showCrop) {
        return;
      }
      shade.style.top = '';
      shade.style.bottom = '';
      shade.style.left = '';
      shade.style.right = '';
      shade.style.width = '';
      shade.style.height = '';
      if (index === 0) {
        shade.style.left = '0';
        shade.style.right = '0';
        shade.style.top = '0';
        shade.style.height = `${crop[1]}%`;
      } else if (index === 1) {
        shade.style.left = '0';
        shade.style.right = '0';
        shade.style.bottom = '0';
        shade.style.height = `${crop[3]}%`;
      } else if (index === 2) {
        shade.style.left = '0';
        shade.style.top = `${crop[1]}%`;
        shade.style.bottom = `${crop[3]}%`;
        shade.style.width = `${crop[0]}%`;
      } else {
        shade.style.right = '0';
        shade.style.top = `${crop[1]}%`;
        shade.style.bottom = `${crop[3]}%`;
        shade.style.width = `${crop[2]}%`;
      }
    });
    const summary = $('#drawerCropSummary');
    if (summary) {
      summary.textContent = showCrop
        ? `左 ${crop[0]}% · 上 ${crop[1]}% · 右 ${crop[2]}% · 下 ${crop[3]}%`
        : '';
    }
  }

  function updateEditorPreview() {
    if (!state.drawer) {
      return;
    }
    const img = $('#cropImage');
    const placeholder = $('#cropPlaceholder');
    if (!img || !placeholder) {
      return;
    }
    const source = state.drawer.draft.source.trim();
    const src = safeImageSrc(source);
    const video = isVideoLikeSource(source);
    if (!source) {
      img.classList.add('hidden');
      img.removeAttribute('src');
      img.dataset.loadedSrc = '';
      placeholder.classList.remove('hidden');
      placeholder.innerHTML = `${icon('image')}<span>尚未设置画面</span>`;
    } else if (video) {
      img.classList.add('hidden');
      img.removeAttribute('src');
      img.dataset.loadedSrc = '';
      placeholder.classList.remove('hidden');
      placeholder.innerHTML = `${icon('film')}<span>视频画面（GIF / MP4 将在游戏内播放）</span>`;
    } else if (!src) {
      img.classList.add('hidden');
      img.removeAttribute('src');
      img.dataset.loadedSrc = '';
      placeholder.classList.remove('hidden');
      placeholder.innerHTML = `${icon('alert')}<span>来源格式无效，无法预览</span>`;
    } else {
      placeholder.classList.add('hidden');
      if (img.dataset.loadedSrc !== src) {
        img.dataset.loadedSrc = src;
        img.src = src;
      }
    }
    updateCropOverlay();
    updateDrawerValidation();
  }

  function syncCropUi() {
    if (!state.drawer) {
      return;
    }
    const crop = state.drawer.draft.crop;
    $$('[data-crop]').forEach((input) => {
      const index = Number(input.dataset.crop);
      if (Number.isInteger(index) && crop[index] != null) {
        input.value = String(crop[index]);
      }
    });
    $$('[data-crop-output]').forEach((output) => {
      const index = Number(output.dataset.cropOutput);
      if (Number.isInteger(index) && crop[index] != null) {
        output.textContent = `${crop[index]}%`;
      }
    });
    updateCropOverlay();
    updateDrawerValidation();
  }

  function updateDrawerValidation() {
    if (!state.drawer) {
      return;
    }
    const sourceError = validateSourceInput(state.drawer.draft.source);
    const cropError = validateCrop(state.drawer.draft.crop);
    const sourceErrorEl = $('#drawerSourceError');
    const cropErrorEl = $('#drawerCropError');
    const saveBtn = $('#drawerSaveBtn');
    if (sourceErrorEl) {
      sourceErrorEl.textContent = sourceError || '';
      sourceErrorEl.classList.toggle('hidden', !sourceError);
    }
    if (cropErrorEl) {
      cropErrorEl.textContent = cropError || '';
      cropErrorEl.classList.toggle('hidden', !cropError);
    }
    if (saveBtn) {
      saveBtn.disabled = Boolean(sourceError || cropError || state.drawer.saving);
    }
  }

  function handleCropInput(index, rawValue) {
    if (!state.drawer) {
      return;
    }
    const crop = state.drawer.draft.crop;
    let value = Math.max(0, Math.min(99, Number.parseInt(rawValue, 10) || 0));
    if (index === 0) {
      value = Math.min(value, 99 - crop[2]);
    } else if (index === 1) {
      value = Math.min(value, 99 - crop[3]);
    } else if (index === 2) {
      value = Math.min(value, 99 - crop[0]);
    } else if (index === 3) {
      value = Math.min(value, 99 - crop[1]);
    }
    crop[index] = value;
    syncCropUi();
  }

  async function saveDrawer() {
    if (!state.drawer || state.drawer.saving) {
      return;
    }
    const display = findDisplay(state.drawer.displayId) || state.drawer.display;
    const draft = state.drawer.draft;
    const sourceError = validateSourceInput(draft.source);
    const cropError = validateCrop(draft.crop);
    if (sourceError || cropError) {
      updateDrawerValidation();
      return;
    }
    const saveErrorEl = $('#drawerSaveError');
    if (saveErrorEl) {
      saveErrorEl.classList.add('hidden');
    }
    state.drawer.saving = true;
    updateDrawerValidation();
    const saveBtn = $('#drawerSaveBtn');
    if (saveBtn) {
      saveBtn.disabled = true;
      saveBtn.innerHTML = '<span class="spinner"></span>保存中';
    }
    const clearing = !draft.source.trim();
    const crop = clearing ? [0, 0, 0, 0] : draft.crop;
    const response = await api('POST', '/api/display/update', {
      id: display.id,
      source: draft.source.trim(),
      left: crop[0],
      top: crop[1],
      right: crop[2],
      bottom: crop[3]
    });
    if (!state.drawer) {
      return;
    }
    state.drawer.saving = false;
    if (response.ok && response.data && response.data.ok) {
      const message = response.data.message || (clearing ? '已清空画面' : '画面已保存');
      closeOverlayElement($('#drawerOverlay'));
      state.drawer = null;
      toast(message, 'success');
      logActivity(`${clearing ? '清空' : '更新'}画框 ${display.x}, ${display.y}, ${display.z}${clearing ? '' : ' 的画面'}`);
      await refreshState({ silent: true });
    } else {
      const message = response.error || (response.data && response.data.message) || '保存失败';
      if (saveBtn) {
        saveBtn.disabled = false;
        saveBtn.innerHTML = `${icon('check')}保存`;
      }
      if (saveErrorEl) {
        saveErrorEl.textContent = message;
        saveErrorEl.classList.remove('hidden');
      }
      updateDrawerValidation();
      toast(message, 'error');
    }
  }

  function clearDisplay() {
    if (!state.drawer) {
      return;
    }
    const display = findDisplay(state.drawer.displayId) || state.drawer.display;
    showConfirm({
      title: '清空画面？',
      message: `将移除 ${worldLabel(display.world)} (${display.x}, ${display.y}, ${display.z}) 的画框画面${display.group ? '，并同步到整个联动画框组' : (Number(display.frameCount) > 1 ? `，并同步到整个布局组（${display.frameCount} 个画框）` : '')}。画框方块会保留。`,
      confirmText: '清空画面',
      danger: true,
      onConfirm: async () => {
        const response = await api('POST', '/api/display/update', {
          id: display.id,
          source: '',
          left: 0,
          top: 0,
          right: 0,
          bottom: 0
        });
        if (response.ok && response.data && response.data.ok) {
          closeOverlayElement($('#drawerOverlay'));
          state.drawer = null;
          toast(response.data.message || '画面已清空', 'success');
          logActivity(`清空画框 ${display.x}, ${display.y}, ${display.z} 的画面`);
          await refreshState({ silent: true });
        } else {
          toast(response.error || response.data?.message || '清空失败', 'error');
        }
      }
    });
  }

  function removeDisplay() {
    if (!state.drawer) {
      return;
    }
    const display = findDisplay(state.drawer.displayId) || state.drawer.display;
    showConfirm({
      title: '删除画框组？',
      message: `将删除 ${worldLabel(display.world)} (${display.x}, ${display.y}, ${display.z}) 对应的画框组，此操作不可撤销。`,
      confirmText: '删除画框组',
      danger: true,
      onConfirm: async () => {
        const response = await api('POST', '/api/display/remove', { id: display.id });
        if (response.ok && response.data && response.data.ok) {
          closeOverlayElement($('#drawerOverlay'));
          state.drawer = null;
          toast(response.data.message || '画框组已删除', 'success');
          logActivity(`删除画框组 ${display.x}, ${display.y}, ${display.z}`);
          await refreshState({ silent: true });
        } else {
          toast(response.error || response.data?.message || '删除失败', 'error');
        }
      }
    });
  }

  /* ----------------------------------------------------------------------- */
  /* Media library                                                           */
  /* ----------------------------------------------------------------------- */

  async function loadMedia(options = {}) {
    const { silent = false } = options;
    const gameDir = state.connection && state.connection.gameDir;
    if (!gameDir) {
      state.media = { entries: [], dir: null, query: state.media.query, loaded: true, loading: false };
      updateChrome();
      if (state.currentView === 'media') {
        renderView();
      }
      return;
    }
    state.media.loading = true;
    if (state.currentView === 'media' && !silent) {
      renderView();
    }
    try {
      const result = await window.pw.listMedia(gameDir);
      if (result && result.ok) {
        state.media.entries = result.entries || [];
        state.media.dir = result.mediaDir || null;
        state.media.loaded = true;
      } else if (!silent) {
        toast((result && result.error) || '读取媒体库失败', 'error');
      }
    } catch (error) {
      if (!silent) {
        toast(error.message || '读取媒体库失败', 'error');
      }
    } finally {
      state.media.loading = false;
      updateChrome();
      if (state.currentView === 'media') {
        renderView();
      }
    }
  }

  async function chooseGameDirForMedia() {
    const picked = await window.pw.chooseGameDir();
    if (picked.canceled) {
      return;
    }
    if (state.connection) {
      state.connection.gameDir = picked.gameDir;
      state.connection.mediaDir = null;
      await window.pw.setMediaRoot(picked.gameDir);
      await window.pw.saveSettings({ gameDir: picked.gameDir });
      state.settings = await window.pw.loadSettings();
      toast('已关联游戏目录', 'success');
      await loadMedia();
    }
  }

  async function importMediaDialog() {
    if (!state.connection?.gameDir) {
      toast('请先关联游戏目录', 'error');
      await chooseGameDirForMedia();
      return;
    }
    const result = await window.pw.importMedia(state.connection.gameDir);
    await handleImportResult(result);
  }

  async function importMediaPaths(paths) {
    if (!state.connection?.gameDir) {
      toast('请先关联游戏目录', 'error');
      return;
    }
    const result = await window.pw.importPaths(state.connection.gameDir, paths);
    await handleImportResult(result);
  }

  async function handleImportResult(result) {
    if (!result || !result.ok) {
      toast((result && result.error) || '导入失败', 'error');
      return;
    }
    if (result.canceled) {
      return;
    }
    const imported = Array.isArray(result.imported) ? result.imported : [];
    const skipped = Array.isArray(result.skipped) ? result.skipped : [];
    if (imported.length > 0) {
      toast(`已导入 ${imported.length} 个媒体文件${skipped.length ? `，跳过 ${skipped.length} 个` : ''}`, 'success');
      logActivity(`导入 ${imported.length} 个本地媒体文件`);
    } else if (skipped.length > 0) {
      toast(`未导入文件：${skipped.slice(0, 2).join('；')}`, 'error');
    }
    await loadMedia();
  }

  function filteredMedia() {
    const query = state.media.query.trim().toLowerCase();
    if (!query) {
      return state.media.entries;
    }
    return state.media.entries.filter((entry) => entry.name.toLowerCase().includes(query));
  }

  function mediaCardHtml(entry) {
    const usedCount = state.displays.filter((display) => display.source === entry.source).length;
    const kindBadge = entry.kind === 'gif' ? 'GIF' : entry.kind === 'video' ? 'MP4' : '图片';
    const preview = entry.kind === 'video'
      ? `<div class="video-placeholder">${icon('film')}<span>视频文件</span></div>`
      : `<img data-fallback src="${escapeHtml(entry.preview || '')}" alt="">`;
    return `
      <article class="media-card">
        <div class="media-preview">
          ${preview}
          <span class="media-type-badge">${kindBadge}</span>
        </div>
        <div class="media-body">
          <div class="media-name" title="${escapeHtml(entry.name)}">${escapeHtml(entry.name)}</div>
          <div class="media-sub">${formatBytes(entry.size)}${usedCount > 0 ? ` · ${usedCount} 个画框使用` : ''}</div>
          <div class="media-actions">
            <button class="btn btn-soft btn-xs" data-act="media-use" data-source="${escapeHtml(entry.source)}">${icon('frame')}应用</button>
            <button class="btn btn-ghost btn-xs btn-icon-only" data-act="media-copy" data-source="${escapeHtml(entry.source)}" title="复制 local: 引用">${icon('copy')}</button>
            <button class="btn btn-danger btn-xs btn-icon-only" data-act="media-delete" data-name="${escapeHtml(entry.name)}" title="删除文件">${icon('trash')}</button>
          </div>
        </div>
      </article>`;
  }

  function renderMediaView() {
    if (!state.connection?.gameDir) {
      return `
        <div class="media-page">
          <div class="empty-state">
            <div class="empty-state-icon">${icon('folder')}</div>
            <strong>尚未关联游戏目录</strong>
            <p>桌面客户端需要知道 Minecraft 游戏目录，才能读取与导入 <span class="mono">config/picturewall</span> 中的本地媒体。自动发现单机世界时会自动关联；也可以手动选择目录。</p>
            <button class="btn btn-primary" data-act="choose-game-dir-media">${icon('folder')}选择游戏目录</button>
          </div>
        </div>`;
    }
    const mediaDir = state.media.dir || `${state.connection.gameDir}\\config\\picturewall`;
    const list = filteredMedia();
    let gridHtml;
    if (state.media.loading && !state.media.loaded) {
      gridHtml = `<div class="loading-block"><span class="spinner"></span>正在读取本地媒体…</div>`;
    } else if (state.media.entries.length === 0) {
      gridHtml = `<div class="empty-state" style="grid-column:1/-1">
        <div class="empty-state-icon">${icon('media')}</div>
        <strong>媒体库还是空的</strong>
        <p>把图片、GIF 或 MP4 拖进上方区域，客户端会按 Picture Wall 规则计算 SHA-256 文件名并复制到 <span class="mono">config/picturewall</span>，随后即可应用到画框。</p>
        <button class="btn btn-primary btn-sm" data-act="media-import">${icon('upload')}导入媒体文件</button>
      </div>`;
    } else if (list.length === 0) {
      gridHtml = `<div class="empty-state" style="grid-column:1/-1">
        <div class="empty-state-icon">${icon('search')}</div>
        <strong>没有匹配的媒体</strong>
        <p>试试更换搜索关键词。</p>
      </div>`;
    } else {
      gridHtml = list.map(mediaCardHtml).join('');
    }
    return `
      <div class="media-page">
        <div class="page-head">
          <div>
            <h2>本地媒体库</h2>
            <p>按内容哈希命名并存入游戏目录的 config/picturewall</p>
          </div>
          <div class="head-actions">
            <button class="btn btn-ghost btn-sm" data-act="media-refresh">${icon('refresh')}刷新</button>
            <button class="btn btn-ghost btn-sm" data-act="media-reveal">${icon('folder')}打开文件夹</button>
          </div>
        </div>

        <div class="drop-zone" id="mediaDropZone">
          <div class="drop-icon">${icon('upload')}</div>
          <div class="drop-text">
            <strong>拖入图片、GIF 或 MP4 到这里</strong>
            <span>自动按内容哈希命名并写入 config/picturewall，单文件最大 50 MiB</span>
          </div>
          <div class="drop-actions">
            <button class="btn btn-primary btn-sm" data-act="media-import">${icon('plus')}导入文件</button>
          </div>
        </div>

        <div class="toolbar">
          <div class="search-box">
            ${icon('search')}
            <input id="mediaSearch" type="text" placeholder="搜索文件名…" value="${escapeHtml(state.media.query)}" autocomplete="off">
          </div>
          <span class="toolbar-count" id="mediaCountLabel">共 ${state.media.entries.length} 个媒体文件${state.media.query.trim() ? ` · 匹配 ${list.length} 个` : ''}</span>
        </div>

        <div class="media-grid" id="mediaGrid">${gridHtml}</div>
      </div>`;
  }

  function refreshMediaGrid() {
    const grid = $('#mediaGrid');
    if (!grid) {
      return;
    }
    const list = filteredMedia();
    if (state.media.entries.length === 0) {
      renderView();
      return;
    }
    grid.innerHTML = list.length > 0
      ? list.map(mediaCardHtml).join('')
      : `<div class="empty-state" style="grid-column:1/-1">
           <div class="empty-state-icon">${icon('search')}</div>
           <strong>没有匹配的媒体</strong>
           <p>试试更换搜索关键词。</p>
         </div>`;
    bindImageFallbacks(grid);
    const label = $('#mediaCountLabel');
    if (label) {
      label.textContent = `共 ${state.media.entries.length} 个媒体文件${state.media.query.trim() ? ` · 匹配 ${list.length} 个` : ''}`;
    }
  }

  function bindMediaDropZone() {
    const zone = $('#mediaDropZone');
    if (!zone) {
      return;
    }
    const prevent = (event) => {
      event.preventDefault();
      event.stopPropagation();
    };
    zone.addEventListener('dragenter', (event) => {
      prevent(event);
      zone.classList.add('dragging');
    });
    zone.addEventListener('dragover', (event) => {
      prevent(event);
      zone.classList.add('dragging');
    });
    zone.addEventListener('dragleave', (event) => {
      prevent(event);
      if (!zone.contains(event.relatedTarget)) {
        zone.classList.remove('dragging');
      }
    });
    zone.addEventListener('drop', async (event) => {
      prevent(event);
      zone.classList.remove('dragging');
      const files = Array.from(event.dataTransfer?.files || []);
      const paths = files.map((file) => {
        try {
          return window.pw.getPathForFile(file);
        } catch {
          return '';
        }
      }).filter(Boolean);
      if (paths.length === 0) {
        toast('没有读取到有效的文件路径', 'error');
        return;
      }
      await importMediaPaths(paths);
    });
  }

  function openMediaPickerForDrawer() {
    if (!state.connection?.gameDir) {
      toast('当前连接未关联游戏目录', 'error');
      return;
    }
    if (!state.media.loaded) {
      loadMedia({ silent: true }).then(() => openMediaPickerModal());
      return;
    }
    openMediaPickerModal();
  }

  function openMediaPickerModal() {
    const entries = state.media.entries || [];
    const html = `
      <div class="modal" role="dialog" aria-label="选择本地媒体">
        <div class="modal-head">
          <div>
            <h2>选择本地媒体</h2>
            <p>从 config/picturewall 中选择一个已导入的文件作为画框来源</p>
          </div>
          <button class="icon-btn" data-act="close-overlay" title="关闭">${icon('x')}</button>
        </div>
        <div class="modal-body">
          ${entries.length === 0
            ? `<div class="empty-state"><div class="empty-state-icon">${icon('media')}</div><strong>媒体库为空</strong><p>先在媒体库页面导入图片、GIF 或 MP4 文件。</p></div>`
            : `<div class="media-grid">${entries.map((entry) => {
                const preview = entry.kind === 'video'
                  ? `<div class="video-placeholder">${icon('film')}<span>视频文件</span></div>`
                  : `<img data-fallback src="${escapeHtml(entry.preview || '')}" alt="">`;
                return `<button class="media-card" style="text-align:left" data-act="media-pick" data-source="${escapeHtml(entry.source)}">
                  <div class="media-preview">${preview}<span class="media-type-badge">${entry.kind === 'gif' ? 'GIF' : entry.kind === 'video' ? 'MP4' : '图片'}</span></div>
                  <div class="media-body"><div class="media-name">${escapeHtml(entry.name)}</div><div class="media-sub">${formatBytes(entry.size)}</div></div>
                </button>`;
              }).join('')}</div>`}
        </div>
      </div>`;
    const overlay = pushOverlay(html, 'center nested');
    bindImageFallbacks(overlay);
  }

  function openDisplayPickerForSource(source) {
    const displays = state.displays;
    const html = `
      <div class="modal" role="dialog" aria-label="选择画框">
        <div class="modal-head">
          <div>
            <h2>应用到画框</h2>
            <p>选择要使用 <span class="mono">${escapeHtml(sourceLabel(source))}</span> 的画框</p>
          </div>
          <button class="icon-btn" data-act="close-overlay" title="关闭">${icon('x')}</button>
        </div>
        <div class="modal-body">
          ${displays.length === 0
            ? `<div class="empty-state"><div class="empty-state-icon">${icon('frame')}</div><strong>没有可用画框</strong><p>先在单机世界中放置画框。</p></div>`
            : `<div class="preview-stack">${displays.map((display) => `
                <button class="mini-display" style="text-align:left" data-act="display-pick" data-id="${escapeHtml(display.id)}" data-source="${escapeHtml(source)}">
                  <div class="mini-thumb">${icon('frame')}</div>
                  <div class="mini-info">
                    <strong>${escapeHtml(worldLabel(display.world))} · ${display.x}, ${display.y}, ${display.z}</strong>
                    <span>${escapeHtml(sourceLabel(display.source))}${display.group ? ' · 联动画框组' : ''}</span>
                  </div>
                  ${icon('chevron')}
                </button>`).join('')}</div>`}
        </div>
      </div>`;
    pushOverlay(html, 'center nested');
  }

  /* ----------------------------------------------------------------------- */
  /* Connection view                                                         */
  /* ----------------------------------------------------------------------- */

  function renderConnectionView() {
    const server = state.snapshot.server || {};
    const conn = state.connection;
    const online = !state.connectionLost;
    const gameDir = conn.gameDir || '';
    const mediaDir = state.media.dir || (gameDir ? `${gameDir}\\config\\picturewall` : '未关联');
    const lanAddresses = Array.isArray(state.snapshot.addresses) ? state.snapshot.addresses : [];
    const lanText = lanAddresses.length ? lanAddresses.map((address) => `${address}:${conn.port}`).join('  ') : '—';
    const candidatesHtml = state.candidates.length > 0
      ? state.candidates.map((candidate) => {
          const needsToken = Boolean(candidate.needsToken);
          const badge = needsToken
            ? '<span class="badge badge-amber">需要令牌</span>'
            : candidate.online
              ? '<span class="badge badge-success">运行中</span>'
              : '<span class="badge badge-muted">未运行</span>';
          const meta = [
            candidate.platform,
            candidate.minecraftVersion,
            candidate.world,
            candidate.baseUrl.replace(/^https?:\/\//, ''),
            needsToken ? '需要访问令牌' : ''
          ].filter(Boolean).join(' · ');
          return `
          <div class="detected-card ${candidate.online ? 'online' : ''}">
            <div class="detected-icon">${icon(needsToken ? 'plug' : candidate.online ? 'gamepad' : 'monitor')}</div>
            <div class="detected-main">
              <div class="detected-name"><span>${escapeHtml(candidate.name || 'Picture Wall')}</span>${badge}</div>
              <div class="detected-meta">${escapeHtml(meta)}</div>
            </div>
            <button class="btn ${needsToken ? 'btn-soft' : candidate.online ? 'btn-soft' : 'btn-ghost'} btn-sm" data-act="${needsToken ? 'landing-needs-token' : 'landing-connect'}" data-id="${escapeHtml(candidate.id)}">${needsToken ? '填写令牌' : candidate.online ? '连接' : '重试'}</button>
          </div>`;
        }).join('')
      : `<div class="detected-empty">${icon('wifi-off')}<strong>未检测到本地游戏</strong><span>进入单机存档后点击刷新</span></div>`;

    return `
      <div class="connection-page">
        <div class="connection-hero ${online ? '' : 'offline'}">
          <div class="connection-hero-icon">${icon(online ? 'wifi' : 'wifi-off')}</div>
          <div>
            <strong>${online ? `已连接到 ${escapeHtml(server.name || conn.world || '单机世界')}` : '与游戏的连接已断开'}</strong>
            <span>${online ? `${escapeHtml(server.platform || conn.platform || 'Minecraft')} · ${escapeHtml(conn.baseUrl)}` : '重新进入单机存档后会自动重连'}</span>
          </div>
        </div>

        <div class="page-grid">
          <div class="card-stack">
            <section class="panel-card">
              <div class="panel-head">
                <div><h3>${icon('plug')}本地桥接信息</h3><p>由单机世界中的 Picture Wall 模组提供</p></div>
                <span class="badge ${online ? 'badge-success' : 'badge-danger'}">${online ? '已连接' : '已断开'}</span>
              </div>
              <div class="panel-body">
                <div class="kv-list">
                  <div class="kv-row"><span class="kv-key">世界名称</span><span class="kv-value">${escapeHtml(server.name || '—')}</span></div>
                  <div class="kv-row"><span class="kv-key">平台 / 版本</span><span class="kv-value">${escapeHtml(server.platform || '—')} · ${escapeHtml(server.version || '—')}</span></div>
                  <div class="kv-row"><span class="kv-key">Minecraft</span><span class="kv-value">${escapeHtml(server.minecraftVersion || '—')}</span></div>
                  <div class="kv-row"><span class="kv-key">管理地址</span><span class="kv-value mono">${escapeHtml(conn.baseUrl)}</span></div>
                  <div class="kv-row"><span class="kv-key">局域网地址</span><span class="kv-value mono">${escapeHtml(lanText)}</span></div>
                  <div class="kv-row"><span class="kv-key">游戏目录</span><span class="kv-value mono">${escapeHtml(gameDir || '未关联')}</span></div>
                  <div class="kv-row"><span class="kv-key">媒体目录</span><span class="kv-value mono">${escapeHtml(mediaDir)}</span></div>
                  <div class="kv-row"><span class="kv-key">配置文件</span><span class="kv-value mono">${escapeHtml(server.configPath || conn.configPath || '—')}</span></div>
                  <div class="kv-row"><span class="kv-key">运行时间</span><span class="kv-value" data-live="uptime">${escapeHtml(formatDuration(server.uptimeSeconds))}</span></div>
                </div>
                <div class="manual-actions" style="margin-top:16px">
                  <button class="btn btn-primary btn-sm" data-act="open-web-panel">${icon('external')}在浏览器打开网页面板</button>
                  <button class="btn btn-ghost btn-sm" data-act="refresh-state">${icon('refresh')}刷新状态</button>
                  <button class="btn btn-ghost btn-sm" data-act="choose-game-dir-connection">${icon('folder')}更改游戏目录</button>
                </div>
              </div>
            </section>

            <section class="panel-card">
              <div class="panel-head">
                <div><h3>${icon('refresh')}检测到的本地游戏</h3><p>自动发现写入桥接文件或配置的单机实例</p></div>
                <button class="icon-btn" data-act="discover-refresh" title="重新检测">${icon('refresh')}</button>
              </div>
              <div class="panel-body">
                <div class="detected-list">${candidatesHtml}</div>
              </div>
            </section>
          </div>

          <div class="card-stack">
            <section class="panel-card">
              <div class="panel-head">
                <div><h3>${icon('plug')}手动连接</h3><p>输入另一台本机 / 局域网面板地址</p></div>
              </div>
              <div class="panel-body">
                <form class="form-grid" id="reconnectForm" novalidate>
                  <div class="field-row">
                    <label class="field"><span>服务器地址</span><input id="connHost" type="text" value="${escapeHtml(conn.host || '127.0.0.1')}" autocomplete="off" spellcheck="false"></label>
                    <label class="field field-port"><span>端口</span><input id="connPort" type="text" value="${escapeHtml(String(conn.port || 8765))}" inputmode="numeric" autocomplete="off"></label>
                  </div>
                  <label class="field"><span>访问令牌</span><input id="connToken" type="password" value="${escapeHtml(conn.token || '')}" autocomplete="off" spellcheck="false"></label>
                  <p class="form-error hidden" id="reconnectError"></p>
                  <button type="submit" class="btn btn-primary">${icon('plug')}重新连接</button>
                </form>
              </div>
            </section>

            <section class="panel-card">
              <div class="panel-head">
                <div><h3>${icon('info')}连接提示</h3><p>为什么没有自动检测到？</p></div>
              </div>
              <div class="panel-body">
                <div class="help-list">
                  <div class="help-step"><span class="help-num">1</span><div><strong>先进入单机存档</strong><span>模组只会在单人世界运行时写入桥接文件；停留在标题界面不会启动面板。</span></div></div>
                  <div class="help-step"><span class="help-num">2</span><div><strong>使用 1.8.8 模组</strong><span>客户端既会读取 <span class="mono">%APPDATA%/PictureWall/bridge.json</span>，也会自动扫描本机 <span class="mono">127.0.0.1</span> 端口读取 <span class="mono">/api/bridge</span>，无需手动配置也能连接。</span></div></div>
                  <div class="help-step"><span class="help-num">3</span><div><strong>端口被占用或已禁用</strong><span>连接后可在「设置 → 游戏内配置」直接修改 <span class="mono">enabled</span>、<span class="mono">host</span>、<span class="mono">port</span> 与 <span class="mono">token</span>；也可以手动编辑 <span class="mono">config/picturewall-web.properties</span> 后重新进入存档。</span></div></div>
                </div>
              </div>
            </section>
          </div>
        </div>
      </div>`;
  }

  function bindConnectionForm() {
    const form = $('#reconnectForm');
    if (!form) {
      return;
    }
    form.addEventListener('submit', async (event) => {
      event.preventDefault();
      const errorEl = $('#reconnectError');
      errorEl.classList.add('hidden');
      try {
        const candidate = candidateFromManualFields(
          $('#connHost').value,
          $('#connPort').value,
          $('#connToken').value,
          state.connection?.gameDir || null
        );
        closeAllOverlays();
        stopAutoRefresh();
        await connectCandidate(candidate, { auto: false });
      } catch (error) {
        errorEl.textContent = error.message;
        errorEl.classList.remove('hidden');
      }
    });
  }

  /* ----------------------------------------------------------------------- */
  /* Settings view                                                           */
  /* ----------------------------------------------------------------------- */

  function renderGameConfigCard() {
    const config = state.gameConfig || state.snapshot?.config || null;
    const conn = state.connection;
    if (!config || !conn) {
      return `
        <section class="panel-card" id="gameConfigCard">
          <div class="panel-head">
            <div><h3>${icon('settings')}游戏内配置</h3><p>自动从当前存档读取并修改模组配置</p></div>
            <span class="badge badge-muted">不可用</span>
          </div>
          <div class="panel-body">
            <div class="detected-empty">
              ${icon('info')}
              <strong>当前模组未提供配置接口</strong>
              <span>升级到 Picture Wall 1.8.8 模组后，客户端会自动读取并可在此修改管理面板配置。</span>
            </div>
          </div>
        </section>`;
    }
    const enabled = config.enabled !== false;
    const host = config.host || '0.0.0.0';
    const port = config.port || 8765;
    const token = config.token || conn.token || '';
    const configPath = config.configPath || state.snapshot?.server?.configPath || '—';
    return `
      <section class="panel-card" id="gameConfigCard">
        <div class="panel-head">
          <div><h3>${icon('settings')}游戏内配置</h3><p>已从当前存档自动获取；保存后写入配置文件并立即应用</p></div>
          <span class="badge badge-success">已自动获取</span>
        </div>
        <div class="panel-body">
          <div class="form-grid" id="gameConfigForm">
            <div class="field-row">
              <label class="field">
                <span>管理面板</span>
                <select id="gameConfigEnabled">
                  <option value="true" ${enabled ? 'selected' : ''}>启用</option>
                  <option value="false" ${!enabled ? 'selected' : ''}>禁用</option>
                </select>
              </label>
              <label class="field field-port">
                <span>端口</span>
                <input id="gameConfigPort" type="text" inputmode="numeric" value="${escapeHtml(String(port))}" autocomplete="off" spellcheck="false">
              </label>
            </div>
            <label class="field">
              <span>监听地址</span>
              <input id="gameConfigHost" type="text" value="${escapeHtml(host)}" placeholder="0.0.0.0（所有网卡）或 127.0.0.1（仅本机）" autocomplete="off" spellcheck="false">
            </label>
            <label class="field">
              <span>访问令牌</span>
              <div class="source-input-row">
                <input id="gameConfigToken" type="${state.configShowToken ? 'text' : 'password'}" value="${escapeHtml(token)}" autocomplete="off" spellcheck="false">
                <button class="btn btn-ghost btn-sm" type="button" data-act="toggle-config-token">${state.configShowToken ? '隐藏' : '显示'}</button>
                <button class="btn btn-ghost btn-sm" type="button" data-act="generate-config-token">随机生成</button>
              </div>
            </label>
            <p class="form-error hidden" id="gameConfigError"></p>
            <div class="kv-list">
              <div class="kv-row"><span class="kv-key">当前面板地址</span><span class="kv-value mono">${escapeHtml(conn.baseUrl)}</span></div>
              <div class="kv-row"><span class="kv-key">配置文件</span><span class="kv-value mono">${escapeHtml(configPath)}</span></div>
            </div>
            <div class="manual-actions">
              <button class="btn btn-primary btn-sm" type="button" id="gameConfigSaveBtn" data-act="save-game-config">${icon('check')}保存并应用</button>
              <button class="btn btn-ghost btn-sm" type="button" data-act="refresh-state">${icon('refresh')}重新读取</button>
            </div>
            <p style="margin:0;font-size:11.5px;color:var(--faint);line-height:1.65">修改监听地址或端口后管理面板会自动重启，客户端会自动重连；修改令牌会立即生效。禁用面板后需要手动编辑配置文件重新启用。</p>
          </div>
        </div>
      </section>`;
  }

  function readGameConfigForm() {
    const enabled = ($('#gameConfigEnabled')?.value || 'true') !== 'false';
    const host = ($('#gameConfigHost')?.value || '').trim();
    const portText = ($('#gameConfigPort')?.value || '').trim();
    const token = ($('#gameConfigToken')?.value || '').trim();
    if (!host) {
      return { error: '监听地址不能为空' };
    }
    if (host.length > 255 || /[\s/\\]/.test(host)) {
      return { error: '监听地址格式无效' };
    }
    if (!/^\d+$/.test(portText)) {
      return { error: '端口必须是 1 到 65535 之间的整数' };
    }
    const port = Number(portText);
    if (!Number.isInteger(port) || port < 1 || port > 65535) {
      return { error: '端口必须是 1 到 65535 之间的整数' };
    }
    if (!token) {
      return { error: '访问令牌不能为空' };
    }
    if (token.length < 6 || token.length > 128) {
      return { error: '访问令牌长度需为 6-128 个字符' };
    }
    if (/\s/.test(token)) {
      return { error: '访问令牌不能包含空白字符' };
    }
    return { value: { enabled, host, port, token } };
  }

  function showGameConfigError(message) {
    const el = $('#gameConfigError');
    if (!el) {
      return;
    }
    if (!message) {
      el.classList.add('hidden');
      el.textContent = '';
      return;
    }
    el.textContent = message;
    el.classList.remove('hidden');
  }

  function generateConfigToken() {
    const bytes = new Uint8Array(18);
    if (window.crypto && window.crypto.getRandomValues) {
      window.crypto.getRandomValues(bytes);
    } else {
      for (let index = 0; index < bytes.length; index += 1) {
        bytes[index] = Math.floor(Math.random() * 256);
      }
    }
    return Array.from(bytes, (value) => value.toString(16).padStart(2, '0')).join('');
  }

  function connectHostForConfig(host) {
    const value = String(host || '').trim();
    if (!value || value === '0.0.0.0' || value === '::' || value === 'localhost') {
      return '127.0.0.1';
    }
    return value;
  }

  function buildHttpBaseUrl(host, port) {
    const hostPart = host.includes(':') && !host.startsWith('[') ? `[${host}]` : host;
    return `http://${hostPart}:${port}`;
  }

  async function saveGameConfig() {
    if (!state.connection) {
      return;
    }
    const { value, error } = readGameConfigForm();
    if (error) {
      showGameConfigError(error);
      toast(error, 'error');
      return;
    }
    showGameConfigError('');
    if (!value.enabled) {
      showConfirm({
        title: '禁用管理面板？',
        message: '保存后服务器管理面板会立即关闭，桌面客户端会断开连接。重新启用需要手动编辑配置文件并重启游戏。',
        confirmText: '保存并禁用',
        danger: true,
        onConfirm: () => submitGameConfig(value)
      });
      return;
    }
    await submitGameConfig(value);
  }

  async function submitGameConfig(config) {
    const saveBtn = $('#gameConfigSaveBtn');
    if (saveBtn) {
      saveBtn.disabled = true;
      saveBtn.innerHTML = '<span class="spinner"></span>保存中';
    }
    const response = await api('POST', '/api/config/update', {
      enabled: String(config.enabled),
      host: config.host,
      port: String(config.port),
      token: config.token
    });
    if (response.ok && response.data && response.data.ok) {
      const message = response.data.message || '配置已保存并应用';
      state.gameConfig = {
        enabled: config.enabled,
        host: config.host,
        port: config.port,
        token: config.token,
        configPath: state.gameConfig?.configPath || state.snapshot?.server?.configPath || '',
        liveUpdate: true
      };
      if (state.snapshot) {
        state.snapshot.config = state.gameConfig;
      }
      state.configDirty = false;
      logActivity(`修改游戏配置：${config.enabled ? '启用' : '禁用'}面板 · ${config.host}:${config.port}`);
      toast(message, 'success');
      if (!config.enabled) {
        stopAutoRefresh();
        setTimeout(() => {
          if (state.connection) {
            disconnect();
          }
        }, 900);
        return;
      }
      const targetHost = connectHostForConfig(config.host);
      const baseUrl = buildHttpBaseUrl(targetHost, config.port);
      const candidate = {
        ...state.connection,
        id: `config-${Date.now()}`,
        source: 'manual',
        host: targetHost,
        port: config.port,
        baseUrl,
        token: config.token,
        online: true,
        updatedAt: Date.now()
      };
      stopAutoRefresh();
      await new Promise((resolve) => setTimeout(resolve, 1100));
      if (!state.connection) {
        return;
      }
      const health = await api('GET', '/api/health', null, candidate, 3000);
      if (health.ok && health.data && health.data.app === 'PictureWall') {
        await connectCandidate(candidate, { auto: false });
        return;
      }
      state.connection = null;
      state.snapshot = null;
      state.displays = [];
      state.gameConfig = null;
      state.connectionLost = false;
      state.pollFailures = 0;
      state.suppressAutoConnect = false;
      state.failedAutoKeys.clear();
      showLandingView();
      await refreshDiscovery({ silent: true, autoConnectAttempt: false });
      const discovered = state.candidates.find((item) => item.online && item.token === config.token)
        || state.candidates.find((item) => item.online && item.token);
      if (discovered && !state.connection) {
        await connectCandidate(discovered, { auto: false });
      } else {
        toast('配置已保存，正在等待重新连接…', 'info');
      }
      return;
    }
    const message = response.error || response.data?.message || '保存配置失败';
    showGameConfigError(message);
    toast(message, 'error');
    if (saveBtn) {
      saveBtn.disabled = false;
      saveBtn.innerHTML = `${icon('check')}保存并应用`;
    }
  }

  function renderSettingsView() {
    const settings = state.settings || {};
    const refreshSeconds = Number(settings.autoRefreshSeconds);
    const options = [
      { value: '3', label: '每 3 秒' },
      { value: '5', label: '每 5 秒' },
      { value: '10', label: '每 10 秒' },
      { value: '30', label: '每 30 秒' },
      { value: '0', label: '关闭自动刷新' }
    ].map((item) => `<option value="${item.value}" ${String(refreshSeconds) === item.value ? 'selected' : ''}>${item.label}</option>`).join('');
    const info = state.info || {};
    const gameDir = state.connection?.gameDir || settings.gameDir || '';
    return `
      <div class="settings-page">
        <div class="page-grid">
          <div class="card-stack">
            ${renderGameConfigCard()}
            <section class="panel-card">
              <div class="panel-head">
                <div><h3>${icon('refresh')}刷新与连接</h3><p>控制自动刷新和启动时的连接行为</p></div>
              </div>
              <div class="panel-body">
                <div class="form-grid">
                  <label class="field">
                    <span>自动刷新间隔</span>
                    <select id="settingRefresh">${options}</select>
                  </label>
                  <div class="toggle-row">
                    <div class="toggle-text">
                      <strong>自动连接最近使用的单机存档</strong>
                      <span>检测到正在运行的世界时自动进入管理界面</span>
                    </div>
                    <button class="switch ${settings.autoConnect !== false ? 'on' : ''}" data-act="toggle-auto-connect" role="switch" aria-checked="${settings.autoConnect !== false}" aria-label="自动连接"></button>
                  </div>
                  <div class="toggle-row">
                    <div class="toggle-text">
                      <strong>通过端口自动连接</strong>
                      <span>扫描本机 127.0.0.1 端口，读取单机模组的本地桥接信息并自动连接</span>
                    </div>
                    <button class="switch ${settings.portScan !== false ? 'on' : ''}" data-act="toggle-port-scan" role="switch" aria-checked="${settings.portScan !== false}" aria-label="端口自动连接"></button>
                  </div>
                  <label class="field">
                    <span>扫描端口 / 范围</span>
                    <input id="settingPortRange" type="text" value="${escapeHtml(settings.portScanRange || '8765-8775')}" placeholder="8765-8775 或 8765,8780" autocomplete="off" spellcheck="false">
                  </label>
                  <p style="margin:0;font-size:11.5px;color:var(--faint);line-height:1.65">默认扫描 8765-8775，最多 64 个端口。可填单个端口、范围（如 8765-8775）或逗号分隔的多个端口；修改后返回连接页会自动重新检测。</p>
                </div>
              </div>
            </section>

            <section class="panel-card">
              <div class="panel-head">
                <div><h3>${icon('folder')}本地路径</h3><p>桌面客户端与模组共享的目录</p></div>
              </div>
              <div class="panel-body">
                <div class="kv-list">
                  <div class="kv-row"><span class="kv-key">游戏目录</span><span class="kv-value mono">${escapeHtml(gameDir || '未关联')}</span></div>
                  <div class="kv-row"><span class="kv-key">本地媒体目录</span><span class="kv-value mono">${escapeHtml(gameDir ? `${gameDir}\\config\\picturewall` : '—')}</span></div>
                  <div class="kv-row"><span class="kv-key">桥接文件</span><span class="kv-value mono">${escapeHtml(info.bridgeFile || '—')}</span></div>
                  <div class="kv-row"><span class="kv-key">客户端设置</span><span class="kv-value mono">${escapeHtml(info.settingsFile || '—')}</span></div>
                </div>
                <div class="manual-actions" style="margin-top:16px">
                  <button class="btn btn-ghost btn-sm" data-act="choose-game-dir-connection">${icon('folder')}更改游戏目录</button>
                  <button class="btn btn-ghost btn-sm" data-act="copy-text" data-text="${escapeHtml(info.bridgeFile || '')}">${icon('copy')}复制桥接文件路径</button>
                </div>
              </div>
            </section>

            <section class="panel-card">
              <div class="panel-head">
                <div><h3>${icon('alert')}连接记录</h3><p>保存在本机的最近连接和游戏目录</p></div>
              </div>
              <div class="panel-body">
                <p style="margin:0 0 14px;font-size:12.5px;color:var(--muted);line-height:1.7">清除后下次启动不会自动重连最近存档，已保存的常用连接和游戏目录也会被移除，不影响模组与本地媒体文件。</p>
                <button class="btn btn-danger btn-sm" data-act="reset-connections">${icon('trash')}清除本机连接记录</button>
              </div>
            </section>
          </div>

          <div class="card-stack">
            <section class="panel-card">
              <div class="panel-head">
                <div><h3>${icon('info')}关于桌面客户端</h3><p>Picture Wall Desktop</p></div>
                <span class="badge badge-amber">v${escapeHtml(info.version || '1.8.8')}</span>
              </div>
              <div class="panel-body">
                <div class="kv-list">
                  <div class="kv-row"><span class="kv-key">客户端版本</span><span class="kv-value amber">${escapeHtml(info.version || '1.8.8')}</span></div>
                  <div class="kv-row"><span class="kv-key">Electron</span><span class="kv-value">${escapeHtml(info.electron || '—')}</span></div>
                  <div class="kv-row"><span class="kv-key">Chromium</span><span class="kv-value">${escapeHtml(info.chrome || '—')}</span></div>
                  <div class="kv-row"><span class="kv-key">系统</span><span class="kv-value">${escapeHtml(`${info.platform || ''} ${info.arch || ''}`.trim())}</span></div>
                  <div class="kv-row"><span class="kv-key">兼容模组</span><span class="kv-value">Fabric / Forge / NeoForge</span></div>
                  <div class="kv-row"><span class="kv-key">Minecraft</span><span class="kv-value">1.21.1</span></div>
                </div>
              </div>
            </section>

            <section class="panel-card">
              <div class="panel-head">
                <div><h3>${icon('sparkles')}使用提示</h3><p>和 Linker 一样的本地连接思路</p></div>
              </div>
              <div class="panel-body">
                <div class="help-list">
                  <div class="help-step"><span class="help-num">1</span><div><strong>关闭游戏后</strong><span>单机存档退出时桥接文件会被移除，客户端会自动回到连接页并等待下一次进入存档。</span></div></div>
                  <div class="help-step"><span class="help-num">2</span><div><strong>远程网址</strong><span>网址图片需要每位玩家在游戏内画框界面保存或打开裁剪预览后才会加载；本地媒体则直接在游戏客户端读取。</span></div></div>
                  <div class="help-step"><span class="help-num">3</span><div><strong>保留画框方块</strong><span>模组端“清空画面”只移除图片与裁剪；删除整组仅对 Spigot / Paper / Leaf 地图画框可用。</span></div></div>
                </div>
              </div>
            </section>
          </div>
        </div>
      </div>`;
  }

  function bindSettingsControls() {
    ['gameConfigEnabled', 'gameConfigHost', 'gameConfigPort', 'gameConfigToken'].forEach((id) => {
      const input = document.getElementById(id);
      if (!input) {
        return;
      }
      const markDirty = () => {
        state.configDirty = true;
        showGameConfigError('');
      };
      input.addEventListener('input', markDirty);
      input.addEventListener('change', markDirty);
    });
    const select = $('#settingRefresh');
    if (!select) {
      return;
    }
    select.addEventListener('change', async () => {
      const seconds = Number(select.value);
      state.settings = await window.pw.saveSettings({ autoRefreshSeconds: seconds });
      startAutoRefresh();
      updateRefreshStatus();
      toast('自动刷新设置已保存', 'success');
    });
    const portRange = $('#settingPortRange');
    if (portRange) {
      const saveRange = async () => {
        const value = portRange.value.trim() || '8765-8775';
        portRange.value = value;
        state.settings = await window.pw.saveSettings({ portScanRange: value });
        toast('端口扫描范围已保存', 'success');
      };
      portRange.addEventListener('change', saveRange);
      portRange.addEventListener('keydown', (event) => {
        if (event.key === 'Enter') {
          event.preventDefault();
          portRange.blur();
        }
      });
    }
  }

  /* ----------------------------------------------------------------------- */
  /* Overlays, confirm, help                                                 */
  /* ----------------------------------------------------------------------- */

  function pushOverlay(html, className = '', id = '') {
    const root = $('#overlayRoot');
    const overlay = document.createElement('div');
    overlay.className = `overlay ${className}`.trim();
    if (id) {
      overlay.id = id;
    }
    overlay.innerHTML = html;
    root.appendChild(overlay);
    return overlay;
  }

  function closeOverlayElement(element) {
    if (!element) {
      return;
    }
    const closedDrawer = element.id === 'drawerOverlay';
    if (closedDrawer) {
      state.drawer = null;
    }
    if (element.classList.contains('confirm-overlay')) {
      state.confirmAction = null;
    }
    element.remove();
    if (closedDrawer && state.connection && state.currentView) {
      renderView();
    }
  }

  function closeTopOverlay() {
    const root = $('#overlayRoot');
    const last = root.lastElementChild;
    if (last) {
      closeOverlayElement(last);
    }
  }

  function closeAllOverlays() {
    $('#overlayRoot').innerHTML = '';
    state.drawer = null;
    state.confirmAction = null;
  }

  function showConfirm({ title, message, confirmText = '确认', danger = false, onConfirm }) {
    state.confirmAction = onConfirm;
    const html = `
      <div class="modal small" role="alertdialog" aria-label="${escapeHtml(title)}">
        <div class="confirm-body">
          <div class="confirm-icon" style="${danger ? '' : 'color:var(--amber);background:var(--amber-soft);border-color:rgba(248,157,19,.24)'}">${icon(danger ? 'alert' : 'info')}</div>
          <h2>${escapeHtml(title)}</h2>
          <p>${escapeHtml(message)}</p>
          <div class="confirm-actions">
            <button class="btn btn-ghost btn-sm" data-act="confirm-cancel">取消</button>
            <button class="btn ${danger ? 'btn-danger' : 'btn-primary'} btn-sm" data-act="confirm-ok">${escapeHtml(confirmText)}</button>
          </div>
        </div>
      </div>`;
    pushOverlay(html, 'center nested confirm-overlay');
  }

  function showHelpModal() {
    const info = state.info || {};
    const html = `
      <div class="modal" role="dialog" aria-label="如何连接">
        <div class="modal-head">
          <div><h2>如何连接单机世界或服务器？</h2><p>Picture Wall 桌面客户端会像 Linker 一样连接运行中的模组或服务端插件</p></div>
          <button class="icon-btn" data-act="close-overlay" title="关闭">${icon('x')}</button>
        </div>
        <div class="modal-body">
          <div class="help-list">
            <div class="help-step"><span class="help-num">1</span><div><strong>安装模组并进入存档</strong><span>把对应加载器的 Picture Wall 模组放入 Minecraft 实例的 mods 目录，启动游戏并进入任意单机存档；服务端可使用同版本的 Forge / NeoForge 模组或 Spigot / Paper / Leaf 插件。</span></div></div>
            <div class="help-step"><span class="help-num">2</span><div><strong>等待自动发现</strong><span>模组启动管理面板后会在 <span class="mono">${escapeHtml(info.bridgeFile || '%APPDATA%/PictureWall/bridge.json')}</span> 写入本地桥接信息，客户端会立即出现「运行中」卡片。</span></div></div>
            <div class="help-step"><span class="help-num">3</span><div><strong>局域网服务器自动出现</strong><span>服务端管理面板启动后会每隔几秒在局域网广播自身地址，同一网络内的桌面客户端会看到「局域网 · 世界名」卡片；使用过的服务器保存令牌后可在下次自动连接。</span></div></div>
            <div class="help-step"><span class="help-num">4</span><div><strong>选择服务器或游戏目录</strong><span>点击「选择游戏目录」选中包含 <span class="mono">config/picturewall-web.properties</span> 的 Minecraft 目录，或包含 <span class="mono">plugins/PictureWall/config.yml</span> 的服务器目录，客户端会读取地址、端口与令牌。</span></div></div>
            <div class="help-step"><span class="help-num">5</span><div><strong>手动连接</strong><span>可直接粘贴 <span class="mono">地址:端口#令牌</span> 或分别填写 <span class="mono">host</span>、<span class="mono">port</span> 与 <span class="mono">token</span>；若配置的端口被占用，客户端会自动在后续 10 个端口中寻找管理面板。</span></div></div>
          </div>
        </div>
        <div class="modal-foot">
          <button class="btn btn-ghost btn-sm" data-act="close-overlay">关闭</button>
          <button class="btn btn-primary btn-sm" data-act="help-choose-dir">${icon('folder')}选择游戏目录</button>
        </div>
      </div>`;
    pushOverlay(html, 'center');
  }

  /* ----------------------------------------------------------------------- */
  /* Actions                                                                 */
  /* ----------------------------------------------------------------------- */

  async function handleChooseGameDir(options = {}) {
    const { connectIfOnline = false, target = 'landing' } = options;
    const picked = await window.pw.chooseGameDir();
    if (picked.canceled) {
      return;
    }
    const result = await window.pw.probeGameDir(picked.gameDir);
    if (!result.ok || !result.candidates || result.candidates.length === 0) {
      const message = (result && result.error) || '该目录下没有找到 Picture Wall 配置';
      if (target === 'landing') {
        showManualError(message);
      }
      toast(message, 'error');
      return;
    }
    const candidate = result.candidates[0];
    state.settings = await window.pw.loadSettings();
    if (target === 'landing') {
      $('#manualHost').value = candidate.host || '127.0.0.1';
      $('#manualPort').value = String(candidate.port || 8765);
      $('#manualToken').value = candidate.token || '';
      showManualError('');
    }
    state.candidates = [
      candidate,
      ...state.candidates.filter((item) => !(item.baseUrl === candidate.baseUrl && item.token === candidate.token))
    ];
    renderLandingCandidates();
    if (candidate.online && (connectIfOnline || target === 'landing')) {
      state.suppressAutoConnect = false;
      await connectCandidate(candidate, { auto: false });
    } else if (candidate.online) {
      toast('已读取配置，可点击连接', 'success');
    } else {
      const message = '已读取配置，但游戏当前未运行。请先进入单机存档，再点击重试。';
      if (target === 'landing') {
        showManualError(message);
      }
      toast(message, 'error');
    }
  }

  async function chooseGameDirConnection() {
    if (!state.connection) {
      return;
    }
    const picked = await window.pw.chooseGameDir();
    if (picked.canceled) {
      return;
    }
    state.connection.gameDir = picked.gameDir;
    await window.pw.setMediaRoot(picked.gameDir);
    await window.pw.saveSettings({ gameDir: picked.gameDir });
    state.settings = await window.pw.loadSettings();
    toast('已更新游戏目录', 'success');
    await loadMedia({ silent: true });
    renderView();
  }

  async function handleAction(act, element) {
    switch (act) {
      case 'landing-connect': {
        const candidate = state.candidates.find((item) => item.id === element.dataset.id);
        if (candidate) {
          state.suppressAutoConnect = false;
          await connectCandidate(candidate, { auto: false });
        }
        break;
      }
      case 'landing-needs-token': {
        const candidate = state.candidates.find((item) => item.id === element.dataset.id);
        if (!candidate) {
          break;
        }
        const host = candidate.host || '127.0.0.1';
        const port = String(candidate.port || 8765);
        if (state.connection && !$('#landingView').classList.contains('hidden')) {
          state.connection = null;
        }
        if (state.connection) {
          const connHost = $('#connHost');
          const connPort = $('#connPort');
          const connToken = $('#connToken');
          if (connHost) connHost.value = host;
          if (connPort) connPort.value = port;
          if (connToken) {
            connToken.value = '';
            connToken.focus();
          }
          toast(`端口 ${port} 需要访问令牌，请填写后重新连接`, 'info');
          break;
        }
        const manualHost = $('#manualHost');
        const manualPort = $('#manualPort');
        const manualToken = $('#manualToken');
        if (manualHost) manualHost.value = host;
        if (manualPort) manualPort.value = port;
        if (manualToken) {
          manualToken.value = '';
          manualToken.focus();
          manualToken.scrollIntoView({ block: 'center', behavior: 'smooth' });
        }
        showManualError(`检测到端口 ${port} 上的 Picture Wall，但该模组未提供本地桥接信息。请输入 config/picturewall-web.properties 中的访问令牌，或升级到 Picture Wall 1.8.2 及以上模组。`);
        break;
      }
      case 'goto':
        navigate(element.dataset.view);
        break;
      case 'map-world': {
        const map = ensureMapState();
        map.world = element.dataset.world || null;
        map.k = 0;
        map.fittedWorld = '';
        map.selectedId = null;
        renderView();
        break;
      }
      case 'map-terrain-mode':
        setMapTerrainMode(element.dataset.mode);
        renderView();
        break;
      case 'map-fit':
        fitMapToDisplays(true);
        break;
      case 'map-zoom-in':
        zoomMap(1.35);
        break;
      case 'map-zoom-out':
        zoomMap(1 / 1.35);
        break;
      case 'open-display': {
        const display = findDisplay(element.dataset.id);
        if (display) {
          openDrawer(display);
        }
        break;
      }
      case 'filter-displays':
        state.displayFilter = element.dataset.filter || 'all';
        $$('#displayFilters button').forEach((button) => {
          button.classList.toggle('active', button.dataset.filter === state.displayFilter);
        });
        refreshDisplaysGrid();
        break;
      case 'clear-display-filter':
        state.displayFilter = 'all';
        state.displayQuery = '';
        state.currentView = 'displays';
        renderView();
        break;
      case 'refresh-state':
        await refreshState({ manual: true });
        break;
      case 'connection-banner':
        if (state.tokenInvalid) {
          navigate('connection');
          setTimeout(() => {
            const input = $('#connToken');
            if (input) {
              input.focus();
              input.select();
            }
          }, 80);
        } else {
          await refreshState({ manual: true });
        }
        break;
      case 'discover-refresh':
        element.classList.add('spinning');
        await refreshDiscovery({ silent: false, autoConnectAttempt: false });
        element.classList.remove('spinning');
        if (state.currentView === 'connection') {
          renderView();
        }
        break;
      case 'open-web-panel':
        if (state.connection) {
          window.pw.openExternal(state.connection.baseUrl);
        }
        break;
      case 'drawer-choose-media':
        openMediaPickerForDrawer();
        break;
      case 'media-pick': {
        const source = element.dataset.source || '';
        const picker = element.closest('.overlay');
        if (state.drawer) {
          state.drawer.draft.source = source;
          const input = $('#drawerSource');
          if (input) {
            input.value = source;
          }
          updateEditorPreview();
        }
        closeOverlayElement(picker);
        break;
      }
      case 'drawer-reset-crop':
        if (state.drawer) {
          state.drawer.draft.crop = [0, 0, 0, 0];
          syncCropUi();
        }
        break;
      case 'drawer-save':
        await saveDrawer();
        break;
      case 'drawer-clear':
        clearDisplay();
        break;
      case 'drawer-remove':
        removeDisplay();
        break;
      case 'media-import':
        await importMediaDialog();
        break;
      case 'media-refresh':
        state.media.query = '';
        await loadMedia();
        break;
      case 'media-reveal': {
        const result = await window.pw.revealMedia(state.connection?.gameDir);
        if (!result.ok) {
          toast(result.error || '打开文件夹失败', 'error');
        }
        break;
      }
      case 'media-copy':
        copyText(element.dataset.source || '', '已复制 local: 引用');
        break;
      case 'media-use':
        openDisplayPickerForSource(element.dataset.source || '');
        break;
      case 'media-delete': {
        const name = element.dataset.name;
        showConfirm({
          title: '删除本地媒体文件？',
          message: `将从 config/picturewall 中删除 ${name}。正在引用该文件的画框会失去画面。`,
          confirmText: '删除文件',
          danger: true,
          onConfirm: async () => {
            const result = await window.pw.deleteMedia(state.connection?.gameDir, name);
            if (result.ok) {
              toast('媒体文件已删除', 'success');
              logActivity(`删除本地媒体 ${name}`);
              await loadMedia();
            } else {
              toast(result.error || '删除失败', 'error');
            }
          }
        });
        break;
      }
      case 'display-pick': {
        const display = findDisplay(element.dataset.id);
        const source = element.dataset.source || '';
        const picker = element.closest('.overlay');
        closeOverlayElement(picker);
        if (display) {
          openDrawer(display, { source });
        }
        break;
      }
      case 'choose-game-dir-media':
        await chooseGameDirForMedia();
        break;
      case 'choose-game-dir-connection':
        await chooseGameDirConnection();
        break;
      case 'toggle-auto-connect': {
        const next = !(state.settings.autoConnect !== false);
        state.settings = await window.pw.saveSettings({ autoConnect: next });
        element.classList.toggle('on', next);
        element.setAttribute('aria-checked', String(next));
        toast(next ? '已开启自动连接' : '已关闭自动连接', 'success');
        break;
      }
      case 'toggle-port-scan': {
        const next = !(state.settings.portScan !== false);
        state.settings = await window.pw.saveSettings({ portScan: next });
        element.classList.toggle('on', next);
        element.setAttribute('aria-checked', String(next));
        toast(next ? '已开启端口自动连接' : '已关闭端口自动连接', 'success');
        break;
      }
      case 'toggle-config-token': {
        state.configShowToken = !state.configShowToken;
        const input = $('#gameConfigToken');
        if (input) {
          input.type = state.configShowToken ? 'text' : 'password';
        }
        element.textContent = state.configShowToken ? '隐藏' : '显示';
        break;
      }
      case 'generate-config-token': {
        const input = $('#gameConfigToken');
        if (input) {
          input.value = generateConfigToken();
          input.type = 'text';
          state.configShowToken = true;
          state.configDirty = true;
          showGameConfigError('');
        }
        const toggle = document.querySelector('[data-act="toggle-config-token"]');
        if (toggle) {
          toggle.textContent = '隐藏';
        }
        toast('已生成新的访问令牌，保存后生效', 'info');
        break;
      }
      case 'save-game-config':
        await saveGameConfig();
        break;
      case 'reset-connections': {
        showConfirm({
          title: '清除本机连接记录？',
          message: '将移除最近连接、已保存连接和游戏目录记录。模组配置与本地媒体文件不会受影响。',
          confirmText: '清除记录',
          danger: true,
          onConfirm: async () => {
            state.settings = await window.pw.saveSettings({
              lastConnection: null,
              savedConnections: [],
              knownGameDirs: []
            });
            toast('本机连接记录已清除', 'success');
            renderView();
          }
        });
        break;
      }
      case 'copy-text':
        copyText(element.dataset.text || '', '已复制');
        break;
      case 'close-overlay':
        closeOverlayElement(element.closest('.overlay'));
        break;
      case 'confirm-cancel':
        closeOverlayElement(element.closest('.overlay'));
        break;
      case 'confirm-ok': {
        const callback = state.confirmAction;
        closeOverlayElement(element.closest('.overlay'));
        state.confirmAction = null;
        if (typeof callback === 'function') {
          await callback();
        }
        break;
      }
      case 'help-choose-dir':
        closeOverlayElement(element.closest('.overlay'));
        await handleChooseGameDir({ connectIfOnline: true, target: 'landing' });
        break;
      default:
        break;
    }
  }

  /* ----------------------------------------------------------------------- */
  /* Global events                                                           */
  /* ----------------------------------------------------------------------- */

  function bindGlobalEvents() {
    $('#landingRefresh').addEventListener('click', manualRefreshDiscovery);
    $('#landingChooseDirLink').addEventListener('click', () => handleChooseGameDir({ connectIfOnline: true, target: 'landing' }));
    $('#chooseGameDirBtn').addEventListener('click', () => handleChooseGameDir({ connectIfOnline: true, target: 'landing' }));
    $('#openHelpBtn').addEventListener('click', showHelpModal);

    $('#manualForm').addEventListener('submit', async (event) => {
      event.preventDefault();
      showManualError('');
      let candidate;
      try {
        candidate = candidateFromManualFields(
          $('#manualHost').value,
          $('#manualPort').value,
          $('#manualToken').value,
          state.settings?.gameDir || null
        );
      } catch (error) {
        showManualError(error.message);
        return;
      }
      state.suppressAutoConnect = false;
      await connectCandidate(candidate, { auto: false });
    });

    $$('#mainNav .nav-item').forEach((button) => {
      button.addEventListener('click', () => navigate(button.dataset.view));
    });
    $('#refreshNowBtn').addEventListener('click', () => refreshState({ manual: true }));
    $('#sideDisconnect').addEventListener('click', disconnect);
    $('#openWebPanelBtn').addEventListener('click', () => {
      if (state.connection) {
        window.pw.openExternal(state.connection.baseUrl);
      }
    });

    document.addEventListener('click', (event) => {
      const overlay = event.target.closest('.overlay');
      if (event.target === overlay) {
        closeOverlayElement(overlay);
        return;
      }
      const actionEl = event.target.closest('[data-act]');
      if (actionEl) {
        handleAction(actionEl.dataset.act, actionEl);
      }
    });

    document.addEventListener('input', (event) => {
      const target = event.target;
      if (!(target instanceof HTMLElement)) {
        return;
      }
      if (target.id === 'drawerSource' && state.drawer) {
        state.drawer.draft.source = target.value;
        updateEditorPreview();
      } else if (target.dataset.crop != null && state.drawer) {
        handleCropInput(Number(target.dataset.crop), target.value);
      } else if (target.id === 'displaySearch') {
        state.displayQuery = target.value;
        refreshDisplaysGrid();
      } else if (target.id === 'mediaSearch') {
        state.media.query = target.value;
        refreshMediaGrid();
      }
    });

    document.addEventListener('keydown', (event) => {
      if (event.key === 'Escape') {
        closeTopOverlay();
      }
    });

    document.addEventListener('visibilitychange', () => {
      if (!document.hidden && state.connection) {
        refreshState({ silent: true });
      }
    });

    window.addEventListener('dragover', (event) => event.preventDefault());
    window.addEventListener('drop', (event) => event.preventDefault());

    window.pw.onRefreshShortcut(() => {
      if (state.connection) {
        refreshState({ manual: true });
      } else {
        manualRefreshDiscovery();
      }
    });

    window.addEventListener('resize', () => {
      if (!state.mapRuntime) {
        return;
      }
      resizeMapCanvas();
      requestMapDraw();
    });
  }

  async function init() {
    state.info = await window.pw.info();
    state.settings = await window.pw.loadSettings();
    $('#landingVersion').textContent = state.info.version;
    $('#appVersion').textContent = state.info.version;
    bindGlobalEvents();
    prefillManualFromLast();
    renderDiscoveryLoading();
    await refreshDiscovery({ silent: true, autoConnectAttempt: true });
    startDiscoveryWatcher();
  }

  init().catch((error) => {
    console.error(error);
    toast(error.message || '初始化失败', 'error');
  });
})();

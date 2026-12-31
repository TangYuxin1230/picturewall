const {
  app,
  BrowserWindow,
  Menu,
  Tray,
  clipboard,
  dialog,
  ipcMain,
  nativeImage,
  net,
  protocol,
  shell
} = require('electron');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { pathToFileURL } = require('url');

const APP_NAME = 'Picture Wall';
const IMAGE_EXTENSIONS = new Set(['.png', '.jpg', '.jpeg', '.gif', '.bmp', '.tif', '.tiff', '.wbmp']);
const VIDEO_EXTENSIONS = new Set(['.mp4']);
const MAX_MEDIA_BYTES = 50 * 1024 * 1024;
const REQUEST_TIMEOUT_MS = 8000;

let mainWindow = null;
let tray = null;
let isQuitting = false;
let mediaRoot = null;

protocol.registerSchemesAsPrivileged([
  {
    scheme: 'pwmedia',
    privileges: {
      standard: true,
      secure: true,
      supportFetchAPI: true,
      stream: true
    }
  }
]);

app.setName(APP_NAME);
app.setPath('userData', path.join(app.getPath('appData'), 'PictureWallDesktop'));

if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => {
    if (mainWindow) {
      if (mainWindow.isMinimized()) {
        mainWindow.restore();
      }
      mainWindow.show();
      mainWindow.focus();
    }
  });
}

function bridgeFile() {
  return path.join(app.getPath('appData'), 'PictureWall', 'bridge.json');
}

function settingsFile() {
  return path.join(app.getPath('userData'), 'settings.json');
}

function readJson(file, fallback) {
  try {
    if (!fs.existsSync(file)) {
      return fallback;
    }
    return JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch {
    return fallback;
  }
}

function writeJson(file, value) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const temp = `${file}.tmp`;
  fs.writeFileSync(temp, `${JSON.stringify(value, null, 2)}\n`, 'utf8');
  fs.renameSync(temp, file);
}

function loadSettings() {
  const raw = readJson(settingsFile(), {});
  const rawRange = typeof raw.portScanRange === 'string' ? raw.portScanRange.trim() : '';
  return {
    autoRefreshSeconds: Number.isFinite(raw.autoRefreshSeconds) ? raw.autoRefreshSeconds : 5,
    autoConnect: raw.autoConnect !== false,
    portScan: raw.portScan !== false,
    portScanRange: rawRange || '8765-8775',
    lastConnection: raw.lastConnection && typeof raw.lastConnection === 'object' ? raw.lastConnection : null,
    savedConnections: Array.isArray(raw.savedConnections) ? raw.savedConnections : [],
    knownGameDirs: Array.isArray(raw.knownGameDirs) ? raw.knownGameDirs.filter((item) => typeof item === 'string') : []
  };
}

function saveSettings(patch) {
  const current = loadSettings();
  const next = {
    ...current,
    ...patch
  };
  if (patch && patch.gameDir) {
    const known = new Set([path.resolve(patch.gameDir), ...(current.knownGameDirs || [])]);
    next.knownGameDirs = [...known].slice(0, 16);
  }
  writeJson(settingsFile(), next);
  return next;
}

function parseProperties(text) {
  const result = {};
  for (const line of text.split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#') || trimmed.startsWith('!')) {
      continue;
    }
    const match = trimmed.match(/^([^=:\s]+)\s*[=:]\s*(.*)$/);
    if (!match) {
      continue;
    }
    const key = match[1];
    let value = match[2];
    try {
      value = JSON.parse(`"${value.replace(/"/g, '\\"')}"`);
    } catch {
      value = value.replace(/\\([:= ])/g, '$1');
    }
    result[key] = value.trim();
  }
  return result;
}

function normalizeHost(host) {
  if (!host || host === '0.0.0.0' || host === '::' || host === '[::]') {
    return '127.0.0.1';
  }
  return host;
}

function buildBaseUrl(host, port) {
  const safeHost = normalizeHost(host);
  const hostPart = safeHost.includes(':') && !safeHost.startsWith('[') ? `[${safeHost}]` : safeHost;
  return `http://${hostPart}:${port}`;
}

function candidateId(parts) {
  return crypto.createHash('sha1').update(parts.join('|')).digest('hex').slice(0, 16);
}

function candidateFromValues(values) {
  const host = normalizeHost(values.host || '127.0.0.1');
  const port = Number.parseInt(values.port, 10) || 8765;
  const baseUrl = values.baseUrl || buildBaseUrl(host, port);
  const gameDir = values.gameDir ? path.resolve(values.gameDir) : null;
  const mediaDir = values.mediaDir || (gameDir ? path.join(gameDir, 'config', 'picturewall') : null);
  const token = values.token || '';
  return {
    id: candidateId([baseUrl, token, gameDir || values.configPath || '']),
    source: values.source || 'manual',
    name: values.name || values.world || values.platform || 'Picture Wall',
    host,
    port,
    baseUrl,
    token,
    platform: values.platform || '',
    version: values.version || '',
    minecraftVersion: values.minecraftVersion || '',
    world: values.world || '',
    gameDir,
    mediaDir,
    configPath: values.configPath || '',
    singleplayer: values.singleplayer !== false,
    pid: values.pid || null,
    updatedAt: values.updatedAt || 0,
    online: Boolean(values.online),
    needsToken: Boolean(values.needsToken)
  };
}

async function probeHealth(baseUrl, timeoutMs = 1200) {
  try {
    const response = await fetch(new URL('/api/health', baseUrl), {
      signal: AbortSignal.timeout(timeoutMs)
    });
    if (!response.ok) {
      return null;
    }
    const data = await response.json();
    if (!data || data.app !== 'PictureWall') {
      return null;
    }
    return data;
  } catch {
    return null;
  }
}

function parsePortScanRange(range) {
  const ports = new Set();
  if (typeof range !== 'string') {
    return [];
  }
  for (const part of range.split(/[,\s，]+/)) {
    const trimmed = part.trim();
    if (!trimmed) {
      continue;
    }
    const match = trimmed.match(/^(\d+)(?:\s*[-~]\s*(\d+))?$/);
    if (!match) {
      continue;
    }
    const start = Number.parseInt(match[1], 10);
    const end = Number.parseInt(match[2] || match[1], 10);
    if (!Number.isInteger(start) || !Number.isInteger(end)) {
      continue;
    }
    const from = Math.max(1, Math.min(start, end));
    const to = Math.min(65535, Math.max(start, end));
    for (let port = from; port <= to && ports.size < 64; port += 1) {
      ports.add(port);
    }
  }
  return [...ports];
}

async function probePortForBridge(port) {
  const baseUrl = `http://127.0.0.1:${port}`;
  const health = await probeHealth(baseUrl, 500);
  if (!health) {
    return null;
  }
  let bridge = null;
  try {
    const response = await fetch(new URL('/api/bridge', baseUrl), {
      signal: AbortSignal.timeout(600)
    });
    if (response.ok) {
      const data = await response.json();
      if (data && data.app === 'PictureWall' && data.token) {
        bridge = data;
      }
    }
  } catch {
    bridge = null;
  }
  if (!bridge) {
    // Older mod builds expose the admin panel on the port but not /api/bridge.
    return candidateFromValues({
      source: 'port',
      host: '127.0.0.1',
      port,
      token: '',
      version: health.version || '',
      updatedAt: Date.now(),
      online: true,
      needsToken: true,
      name: `端口 ${port} · Picture Wall`
    });
  }
  return candidateFromValues({
    source: 'port',
    host: '127.0.0.1',
    port,
    token: bridge.token,
    platform: bridge.platform,
    version: health.version || bridge.version,
    minecraftVersion: bridge.minecraftVersion,
    world: bridge.world,
    gameDir: bridge.gameDir,
    mediaDir: bridge.mediaDir,
    configPath: bridge.configPath,
    singleplayer: true,
    pid: bridge.pid,
    updatedAt: Date.now(),
    online: true,
    name: `端口 ${port} · ${bridge.world || bridge.platform || 'Picture Wall'}`
  });
}

async function probeCandidateHealth(candidate, timeoutMs = 600) {
  const health = await probeHealth(candidate.baseUrl, timeoutMs);
  candidate.online = Boolean(health);
  if (health && health.version) {
    candidate.version = health.version;
  }
  if (!health && candidate.source === 'port') {
    candidate.needsToken = true;
  }
  return candidate;
}

function processAlive(pid) {
  if (!pid || !Number.isInteger(pid)) {
    return true;
  }
  try {
    process.kill(pid, 0);
    return true;
  } catch (error) {
    return error && error.code === 'EPERM';
  }
}

function readBridgeRawCandidate() {
  const file = bridgeFile();
  if (!fs.existsSync(file)) {
    return null;
  }
  const data = readJson(file, null);
  if (!data || data.app !== 'PictureWall') {
    return null;
  }
  if (!processAlive(Number(data.pid))) {
    return null;
  }
  return candidateFromValues({
    source: 'bridge',
    host: data.host,
    port: data.port,
    token: data.token,
    platform: data.platform,
    version: data.version,
    minecraftVersion: data.minecraftVersion,
    world: data.world,
    gameDir: data.gameDir,
    mediaDir: data.mediaDir,
    configPath: data.configPath,
    singleplayer: true,
    pid: data.pid,
    updatedAt: data.updatedAt,
    name: data.world || `${data.platform || 'Minecraft'} · ${data.minecraftVersion || ''}`.trim()
  });
}

function readGameDirCandidates(gameDir, source) {
  const root = path.resolve(gameDir);
  const results = [];
  const configRoots = [root, path.join(root, '.minecraft')];
  const versionsRoot = path.join(root, 'versions');
  if (fs.existsSync(versionsRoot)) {
    try {
      for (const entry of fs.readdirSync(versionsRoot, { withFileTypes: true })) {
        if (entry.isDirectory()) {
          configRoots.push(path.join(versionsRoot, entry.name));
        }
      }
    } catch {
      // ignore unreadable versions folder
    }
  }
  const seen = new Set();
  for (const configRoot of configRoots) {
    const propertiesPath = path.join(configRoot, 'config', 'picturewall-web.properties');
    if (seen.has(propertiesPath) || !fs.existsSync(propertiesPath)) {
      continue;
    }
    seen.add(propertiesPath);
    try {
      const props = parseProperties(fs.readFileSync(propertiesPath, 'utf8'));
      if (String(props.enabled || 'true').toLowerCase() === 'false') {
        continue;
      }
      const gameRoot = path.resolve(configRoot);
      const candidate = candidateFromValues({
        source,
        host: props.host || '0.0.0.0',
        port: props.port || 8765,
        token: props.token || '',
        gameDir: gameRoot,
        configPath: propertiesPath,
        name: path.basename(gameRoot) === '.minecraft' ? `Minecraft · ${path.basename(root)}` : `Minecraft 实例 · ${path.basename(gameRoot)}`
      });
      if (candidate.token) {
        results.push(candidate);
      }
    } catch {
      // ignore invalid config
    }
  }
  return results;
}

async function discoverCandidates() {
  const settings = loadSettings();
  const rawCandidates = [];
  const bridge = readBridgeRawCandidate();
  if (bridge) {
    rawCandidates.push(bridge);
  }

  const settingsCandidates = (settings.savedConnections || [])
    .slice(0, 10)
    .filter((item) => item && item.baseUrl)
    .map((item) => candidateFromValues({ ...item, source: item.source === 'manual' ? 'saved' : item.source }));
  for (const candidate of settingsCandidates) {
    if (candidate.token) {
      rawCandidates.push(candidate);
    }
  }

  const dirs = [...new Set([...(settings.knownGameDirs || []), ...defaultMinecraftDirs()])];
  for (const dir of dirs) {
    for (const candidate of readGameDirCandidates(dir, 'gameDir')) {
      rawCandidates.push(candidate);
    }
  }

  const portScanPromise = (async () => {
    if (settings.portScan === false) {
      return [];
    }
    const ports = new Set(parsePortScanRange(settings.portScanRange));
    const rememberLocalPort = (value) => {
      const port = Number.parseInt(value, 10);
      if (Number.isInteger(port) && port > 0 && port < 65536) {
        ports.add(port);
      }
    };
    if (bridge) {
      rememberLocalPort(bridge.port);
    }
    for (const saved of settings.savedConnections || []) {
      if (saved && /^https?:\/\/(127\.0\.0\.1|localhost|\[::1\])(:|\/|$)/i.test(saved.baseUrl || '')) {
        rememberLocalPort(saved.port);
      }
    }
    if (settings.lastConnection && /^https?:\/\/(127\.0\.0\.1|localhost|\[::1\])(:|\/|$)/i.test(settings.lastConnection.baseUrl || '')) {
      rememberLocalPort(settings.lastConnection.port);
    }
    const probed = await Promise.all([...ports].slice(0, 64).map((port) => probePortForBridge(port)));
    return probed.filter(Boolean);
  })();

  const [probedRaw, probedPorts] = await Promise.all([
    Promise.all(rawCandidates.map((candidate) => probeCandidateHealth(candidate, 600))),
    portScanPromise
  ]);

  const unique = new Map();
  const sourcePriority = { bridge: 0, port: 1, manual: 2, saved: 3, gameDir: 4 };
  const all = [...probedRaw, ...probedPorts];
  all.sort((a, b) =>
    Number(b.online) - Number(a.online) ||
    Number(Boolean(b.token)) - Number(Boolean(a.token)) ||
    (sourcePriority[a.source] ?? 9) - (sourcePriority[b.source] ?? 9) ||
    (b.updatedAt || 0) - (a.updatedAt || 0)
  );
  for (const candidate of all) {
    const key = `${candidate.baseUrl}|${candidate.token}`;
    if (!unique.has(key)) {
      unique.set(key, candidate);
    }
  }
  const list = [...unique.values()];
  const tokenBaseUrls = new Set(list.filter((item) => item.token).map((item) => item.baseUrl));
  return list.filter((item) => !(item.needsToken && tokenBaseUrls.has(item.baseUrl)));
}

function defaultMinecraftDirs() {
  const appData = app.getPath('appData');
  const home = app.getPath('home');
  const dirs = [
    path.join(appData, '.minecraft'),
    path.join(home, '.minecraft'),
    path.join(home, 'AppData', 'Roaming', '.minecraft')
  ];
  const envDirs = [process.env.APPDATA, process.env.USERPROFILE].filter(Boolean);
  for (const base of envDirs) {
    dirs.push(path.join(base, '.minecraft'));
  }
  return [...new Set(dirs.map((item) => path.resolve(item)))].filter((dir) => fs.existsSync(dir));
}

function validateBaseUrl(baseUrl) {
  const parsed = new URL(baseUrl);
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    throw new Error('仅支持 HTTP 或 HTTPS 地址');
  }
  return parsed;
}

async function apiRequest(options) {
  const method = (options.method || 'GET').toUpperCase();
  const base = validateBaseUrl(options.baseUrl);
  const requestPath = String(options.path || '/');
  if (!requestPath.startsWith('/api/')) {
    return { ok: false, status: 0, error: '接口路径无效' };
  }
  const url = new URL(requestPath, base);
  if (url.origin !== base.origin) {
    return { ok: false, status: 0, error: '接口地址无效' };
  }
  const headers = {
    Authorization: `Bearer ${options.token || ''}`,
    Accept: 'application/json'
  };
  let body;
  if (options.body && typeof options.body === 'object') {
    body = new URLSearchParams(options.body).toString();
    headers['Content-Type'] = 'application/x-www-form-urlencoded; charset=UTF-8';
  }
  try {
    const requestedTimeout = Number(options.timeout);
    const timeoutMs = Number.isFinite(requestedTimeout) && requestedTimeout > 0
      ? Math.min(requestedTimeout, REQUEST_TIMEOUT_MS)
      : REQUEST_TIMEOUT_MS;
    const response = await fetch(url, {
      method,
      headers,
      body,
      signal: AbortSignal.timeout(timeoutMs)
    });
    const text = await response.text();
    let data = null;
    if (text) {
      try {
        data = JSON.parse(text);
      } catch {
        data = { raw: text };
      }
    }
    return {
      ok: response.ok,
      status: response.status,
      data,
      error: response.ok ? undefined : (data && (data.message || data.error)) || `请求失败（HTTP ${response.status}）`
    };
  } catch (error) {
    const timedOut = error && error.name === 'TimeoutError';
    return {
      ok: false,
      status: 0,
      error: timedOut ? '游戏响应超时' : '无法连接到游戏，请确认单机存档正在运行'
    };
  }
}

function ensureMediaRoot(gameDir) {
  if (!gameDir) {
    return null;
  }
  mediaRoot = path.resolve(gameDir, 'config', 'picturewall');
  return mediaRoot;
}

function safeMediaName(name) {
  return typeof name === 'string' && /^[A-Za-z0-9._-]{1,128}$/.test(name) && name !== '.' && name !== '..';
}

function mediaKind(name) {
  const lower = name.toLowerCase();
  if (lower.endsWith('.gif')) {
    return 'gif';
  }
  if (lower.endsWith('.mp4')) {
    return 'video';
  }
  return 'image';
}

function mediaUrl(name) {
  return `pwmedia://media/${encodeURIComponent(name)}`;
}

function detectMediaKind(bytes, originalPath) {
  if (bytes.length >= 12 && bytes.subarray(4, 8).toString('ascii') === 'ftyp') {
    return 'video';
  }
  if (bytes.length >= 6 && bytes.subarray(0, 6).toString('ascii').startsWith('GIF8')) {
    return 'gif';
  }
  const ext = path.extname(originalPath || '').toLowerCase();
  if (VIDEO_EXTENSIONS.has(ext)) {
    return 'video';
  }
  if (ext === '.gif') {
    return 'gif';
  }
  const knownSignature =
    (bytes.length >= 8 && bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47) ||
    (bytes.length >= 3 && bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) ||
    (bytes.length >= 2 && bytes[0] === 0x42 && bytes[1] === 0x4d) ||
    (bytes.length >= 4 && ((bytes[0] === 0x49 && bytes[1] === 0x49 && bytes[2] === 0x2a && bytes[3] === 0x00) ||
      (bytes[0] === 0x4d && bytes[1] === 0x4d && bytes[2] === 0x00 && bytes[3] === 0x2a)));
  if (knownSignature || IMAGE_EXTENSIONS.has(ext)) {
    return 'image';
  }
  return null;
}

function importMediaPaths(gameDir, paths) {
  if (!gameDir) {
    return { ok: false, error: '尚未选择游戏目录，无法导入本地媒体' };
  }
  if (!Array.isArray(paths) || paths.length === 0) {
    return { ok: false, error: '没有选择文件' };
  }
  const root = ensureMediaRoot(gameDir);
  fs.mkdirSync(root, { recursive: true });
  const imported = [];
  const skipped = [];
  for (const sourcePath of paths) {
    try {
      if (typeof sourcePath !== 'string' || !sourcePath) {
        continue;
      }
      const resolved = path.resolve(sourcePath);
      const stat = fs.statSync(resolved);
      if (!stat.isFile()) {
        continue;
      }
      if (stat.size > MAX_MEDIA_BYTES) {
        skipped.push(`${path.basename(resolved)}（超过 50 MiB）`);
        continue;
      }
      const bytes = fs.readFileSync(resolved);
      const kind = detectMediaKind(bytes, resolved);
      if (!kind) {
        skipped.push(`${path.basename(resolved)}（不支持的格式）`);
        continue;
      }
      const extension = kind === 'gif' ? '.gif' : kind === 'video' ? '.mp4' : '';
      const hash = crypto.createHash('sha256').update(bytes).digest('hex');
      const filename = `${hash}${extension}`;
      const target = path.join(root, filename);
      if (!fs.existsSync(target)) {
        fs.writeFileSync(target, bytes);
      }
      imported.push({
        name: filename,
        source: `local:${filename}`,
        kind,
        size: bytes.length,
        originalName: path.basename(resolved)
      });
    } catch (error) {
      skipped.push(`${path.basename(String(sourcePath))}（${error.message}）`);
    }
  }
  return { ok: true, imported, skipped, mediaDir: root };
}

function listMedia(gameDir) {
  if (!gameDir) {
    return { ok: false, error: '尚未选择游戏目录', entries: [], mediaDir: null };
  }
  const root = ensureMediaRoot(gameDir);
  fs.mkdirSync(root, { recursive: true });
  const entries = [];
  for (const entry of fs.readdirSync(root, { withFileTypes: true })) {
    if (!entry.isFile() || !safeMediaName(entry.name)) {
      continue;
    }
    try {
      const stat = fs.statSync(path.join(root, entry.name));
      const kind = mediaKind(entry.name);
      entries.push({
        name: entry.name,
        source: `local:${entry.name}`,
        kind,
        size: stat.size,
        mtime: stat.mtimeMs,
        preview: kind === 'video' ? null : mediaUrl(entry.name)
      });
    } catch {
      // ignore unreadable files
    }
  }
  entries.sort((a, b) => b.mtime - a.mtime);
  return { ok: true, entries, mediaDir: root };
}

function registerIpc() {
  ipcMain.handle('app:info', () => ({
    version: app.getVersion(),
    name: APP_NAME,
    platform: process.platform,
    arch: process.arch,
    electron: process.versions.electron,
    chrome: process.versions.chrome,
    bridgeFile: bridgeFile(),
    settingsFile: settingsFile(),
    userData: app.getPath('userData')
  }));

  ipcMain.handle('connect:discover', async () => {
    try {
      return { ok: true, candidates: await discoverCandidates(), bridgeFile: bridgeFile() };
    } catch (error) {
      return { ok: false, error: error.message, candidates: [] };
    }
  });

  ipcMain.handle('connection:probeGameDir', async (_event, gameDir) => {
    if (!gameDir) {
      return { ok: false, error: '未选择目录', candidates: [] };
    }
    const candidates = readGameDirCandidates(gameDir, 'gameDir');
    for (const candidate of candidates) {
      const health = await probeHealth(candidate.baseUrl);
      candidate.online = Boolean(health);
      if (health && health.version) {
        candidate.version = health.version;
      }
    }
    if (candidates.length === 0) {
      return { ok: false, error: '该目录下没有找到 config/picturewall-web.properties', candidates: [] };
    }
    saveSettings({ gameDir: path.resolve(gameDir) });
    return { ok: true, candidates };
  });

  ipcMain.handle('dialog:chooseGameDir', async () => {
    const result = await dialog.showOpenDialog(mainWindow, {
      title: '选择 Minecraft 游戏目录',
      properties: ['openDirectory']
    });
    if (result.canceled || result.filePaths.length === 0) {
      return { canceled: true };
    }
    return { canceled: false, gameDir: result.filePaths[0] };
  });

  ipcMain.handle('api:request', async (_event, options) => {
    try {
      return await apiRequest(options || {});
    } catch (error) {
      return { ok: false, status: 0, error: error.message };
    }
  });

  ipcMain.handle('settings:load', () => loadSettings());
  ipcMain.handle('settings:save', (_event, patch) => saveSettings(patch || {}));

  ipcMain.handle('media:setRoot', (_event, gameDir) => ({
    ok: true,
    mediaDir: ensureMediaRoot(gameDir)
  }));

  ipcMain.handle('media:list', (_event, gameDir) => listMedia(gameDir));

  ipcMain.handle('media:importDialog', async (_event, gameDir) => {
    const result = await dialog.showOpenDialog(mainWindow, {
      title: '导入图片 / GIF / MP4',
      properties: ['openFile', 'multiSelections'],
      filters: [
        { name: '支持的媒体', extensions: ['png', 'jpg', 'jpeg', 'gif', 'bmp', 'tif', 'tiff', 'wbmp', 'mp4'] },
        { name: '所有文件', extensions: ['*'] }
      ]
    });
    if (result.canceled || result.filePaths.length === 0) {
      return { ok: true, canceled: true, imported: [], skipped: [] };
    }
    return importMediaPaths(gameDir, result.filePaths);
  });

  ipcMain.handle('media:importPaths', (_event, payload) => {
    return importMediaPaths(payload && payload.gameDir, payload && payload.paths);
  });

  ipcMain.handle('media:delete', (_event, payload) => {
    const gameDir = payload && payload.gameDir;
    const name = payload && payload.name;
    if (!gameDir || !safeMediaName(name)) {
      return { ok: false, error: '文件名无效' };
    }
    const root = ensureMediaRoot(gameDir);
    const target = path.join(root, name);
    if (path.dirname(target) !== root || !fs.existsSync(target)) {
      return { ok: false, error: '文件不存在' };
    }
    try {
      fs.unlinkSync(target);
      return { ok: true };
    } catch (error) {
      return { ok: false, error: error.message };
    }
  });

  ipcMain.handle('media:reveal', async (_event, gameDir) => {
    if (!gameDir) {
      return { ok: false, error: '尚未选择游戏目录' };
    }
    const root = ensureMediaRoot(gameDir);
    fs.mkdirSync(root, { recursive: true });
    const error = await shell.openPath(root);
    return error ? { ok: false, error } : { ok: true };
  });

  ipcMain.handle('shell:openExternal', async (_event, url) => {
    try {
      const parsed = new URL(url);
      if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
        return { ok: false, error: '仅支持打开 HTTP / HTTPS 链接' };
      }
      await shell.openExternal(parsed.toString());
      return { ok: true };
    } catch (error) {
      return { ok: false, error: error.message };
    }
  });

  ipcMain.handle('clipboard:write', (_event, text) => {
    clipboard.writeText(String(text || ''));
    return { ok: true };
  });
}

function registerMediaProtocol() {
  protocol.handle('pwmedia', async (request) => {
    try {
      const parsed = new URL(request.url);
      const name = decodeURIComponent(parsed.pathname.replace(/^\/+/, ''));
      if (!mediaRoot || !safeMediaName(name)) {
        return new Response('Not found', { status: 404 });
      }
      const target = path.join(mediaRoot, name);
      if (path.dirname(path.resolve(target)) !== path.resolve(mediaRoot) || !fs.existsSync(target)) {
        return new Response('Not found', { status: 404 });
      }
      const extension = path.extname(name).toLowerCase();
      const mime = extension === '.gif'
        ? 'image/gif'
        : extension === '.mp4'
          ? 'video/mp4'
          : extension === '.png'
            ? 'image/png'
            : extension === '.jpg' || extension === '.jpeg'
              ? 'image/jpeg'
              : extension === '.bmp'
                ? 'image/bmp'
                : extension === '.tif' || extension === '.tiff'
                  ? 'image/tiff'
                  : 'application/octet-stream';
      return net.fetch(pathToFileURL(target).toString(), {
        headers: { 'Content-Type': mime, 'Cache-Control': 'no-cache' }
      });
    } catch {
      return new Response('Not found', { status: 404 });
    }
  });
}

function createTray() {
  const iconPath = path.join(__dirname, 'assets', 'tray.png');
  if (!fs.existsSync(iconPath)) {
    return;
  }
  const icon = nativeImage.createFromPath(iconPath);
  tray = new Tray(icon.resize({ width: 16, height: 16 }));
  tray.setToolTip('Picture Wall 单机管理台');
  tray.setContextMenu(Menu.buildFromTemplate([
    {
      label: '显示 Picture Wall',
      click: () => showMainWindow()
    },
    { type: 'separator' },
    {
      label: '退出',
      click: () => {
        isQuitting = true;
        app.quit();
      }
    }
  ]));
  tray.on('double-click', () => showMainWindow());
}

function showMainWindow() {
  if (!mainWindow) {
    createWindow();
    return;
  }
  if (mainWindow.isMinimized()) {
    mainWindow.restore();
  }
  mainWindow.show();
  mainWindow.focus();
}

function createWindow() {
  const iconPath = path.join(__dirname, 'assets', 'icon.png');
  mainWindow = new BrowserWindow({
    width: 1380,
    height: 900,
    minWidth: 1060,
    minHeight: 700,
    show: true,
    backgroundColor: '#111214',
    title: 'Picture Wall',
    icon: fs.existsSync(iconPath) ? iconPath : undefined,
    titleBarStyle: process.platform === 'win32' ? 'hidden' : 'default',
    titleBarOverlay: process.platform === 'win32'
      ? { color: '#111214', symbolColor: '#d6d3ca', height: 46 }
      : false,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: false,
      spellcheck: false
    }
  });

  mainWindow.setMenuBarVisibility(false);
  mainWindow.loadFile(path.join(__dirname, 'renderer', 'index.html'));
  mainWindow.on('close', (event) => {
    if (!isQuitting) {
      event.preventDefault();
      mainWindow.hide();
    }
  });
  mainWindow.on('closed', () => {
    mainWindow = null;
  });

  mainWindow.webContents.on('before-input-event', (event, input) => {
    if (input.type === 'keyDown' && input.key.toLowerCase() === 'f5') {
      event.preventDefault();
      mainWindow.webContents.send('app:refresh-shortcut');
    }
    if (input.type === 'keyDown' && input.key === 'F12' && !app.isPackaged) {
      mainWindow.webContents.toggleDevTools();
    }
  });
}

app.whenReady().then(() => {
  registerIpc();
  registerMediaProtocol();
  createWindow();
  createTray();
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) {
      createWindow();
    } else {
      showMainWindow();
    }
  });
});

app.on('before-quit', () => {
  isQuitting = true;
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') {
    app.quit();
  }
});

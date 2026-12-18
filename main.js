const { app, BrowserWindow, WebContentsView, ipcMain, dialog, shell } = require('electron');
const path = require('path');
const fs = require('fs');
const { pathToFileURL } = require('url');

const VIDEO_EXT = new Set(['.mp4', '.mkv', '.webm', '.mov', '.m4v', '.avi', '.ogv']);
const SUB_EXT = ['.vtt', '.srt'];
const RESOURCE_EXT = new Set(['.pdf', '.zip', '.txt', '.md', '.html', '.docx', '.pptx', '.xlsx', '.png', '.jpg']);

const { startSyncServer, applyMarks, exportMarks, courseKey } = require('./sync');

const dataFile = () => path.join(app.getPath('userData'), 'courseplayer-data.json');

// One-time migration: the app was renamed CoursePlayer -> Lumora, which moved the userData folder.
function migrateOldData() {
  try {
    if (fs.existsSync(dataFile())) return;
    const old = path.join(app.getPath('appData'), 'CoursePlayer', 'courseplayer-data.json');
    if (fs.existsSync(old)) {
      fs.mkdirSync(path.dirname(dataFile()), { recursive: true });
      fs.copyFileSync(old, dataFile());
    }
  } catch (e) { console.error('migration failed', e); }
}

function loadData() {
  try { return JSON.parse(fs.readFileSync(dataFile(), 'utf8')); }
  catch { return { courses: {}, recent: [] }; }
}
function saveData(d) {
  fs.mkdirSync(path.dirname(dataFile()), { recursive: true });
  fs.writeFileSync(dataFile(), JSON.stringify(d, null, 2));
}

const collator = new Intl.Collator(undefined, { numeric: true, sensitivity: 'base' });
const natSort = (a, b) => collator.compare(a, b);

function prettyName(name) {
  return name
    .replace(/\.[^.]+$/, '')
    .replace(/[_]+/g, ' ')
    .replace(/^\s*\d+\s*[-.)_]?\s*/, '')
    .trim() || name;
}

function findSubtitle(dir, base, files) {
  const subs = files.filter(f => SUB_EXT.includes(path.extname(f).toLowerCase()) && f.startsWith(base));
  return subs.length ? path.join(dir, subs[0]) : null;
}

function readLectures(dir, courseRoot) {
  let entries = [];
  try { entries = fs.readdirSync(dir); } catch { return { lectures: [], resources: [] }; }
  const files = entries.filter(f => { try { return fs.statSync(path.join(dir, f)).isFile(); } catch { return false; } }).sort(natSort);
  const lectures = [];
  const resources = [];
  for (const f of files) {
    const ext = path.extname(f).toLowerCase();
    const full = path.join(dir, f);
    if (VIDEO_EXT.has(ext)) {
      const base = f.slice(0, -ext.length);
      const sub = findSubtitle(dir, base, files);
      lectures.push({
        id: path.relative(courseRoot, full).replace(/\\/g, '/'),
        title: prettyName(f),
        file: full,
        url: pathToFileURL(full).href,
        subtitle: sub,
      });
    } else if (RESOURCE_EXT.has(ext)) {
      resources.push({ name: f, file: full });
    }
  }
  return { lectures, resources };
}

function scanCourse(root) {
  const sections = [];
  const top = readLectures(root, root);
  if (top.lectures.length) sections.push({ title: 'Introduction', ...top });

  const walk = (dir, prefix) => {
    let dirs = [];
    try {
      dirs = fs.readdirSync(dir).filter(d => { try { return fs.statSync(path.join(dir, d)).isDirectory(); } catch { return false; } }).sort(natSort);
    } catch { return; }
    for (const d of dirs) {
      const full = path.join(dir, d);
      const title = prefix ? `${prefix} / ${prettyName(d)}` : prettyName(d);
      const r = readLectures(full, root);
      if (r.lectures.length) sections.push({ title, ...r });
      walk(full, title);
    }
  };
  walk(root, '');

  let n = 0;
  sections.forEach(s => s.lectures.forEach(l => { l.index = ++n; }));
  return { root, title: path.basename(root), sections };
}

/* ---------- Text courses ----------
 * A folder with no videos but with an HTML course page is a "text course".
 * A course can ship two pages: "<name>.html" for desktop and "<name> mobile.html" for the phone.
 * The desktop prefers the page without "mobile" in its name and falls back to the other. */
const PAGE_EXT = new Set(['.html', '.htm']);
const MOBILE_RE = /[\s._-]*mobile$/i;

function textPage(root) {
  let files = [];
  try {
    files = fs.readdirSync(root)
      .filter(f => PAGE_EXT.has(path.extname(f).toLowerCase()) && !f.startsWith('.'))
      .filter(f => { try { return fs.statSync(path.join(root, f)).isFile(); } catch { return false; } })
      .sort(natSort);
  } catch { return null; }
  if (!files.length) return null;
  const desktop = files.find(f => !MOBILE_RE.test(f.slice(0, -path.extname(f).length)));
  return path.join(root, desktop || files[0]);
}

// Asks the page for its progress. Pages that listen for the "claude:export" event answer with one row
// per lesson ({ Completed: 'yes' | 'no', ... }); other pages simply report nothing.
const PROGRESS_JS = `(() => {
  let rows = null;
  try { dispatchEvent(new CustomEvent('claude:export', { detail: { setRows: (_s, r) => { rows = r; } } })); } catch (e) {}
  if (!Array.isArray(rows) || !rows.length) return null;
  const done = rows.filter(r => /^(yes|true|done|completed)$/i.test(String((r && (r.Completed ?? r.completed)) ?? ''))).length;
  return { done, total: rows.length };
})()`;

function srtToVtt(text) {
  return 'WEBVTT\n\n' + text.replace(/\r/g, '').replace(/(\d{2}:\d{2}:\d{2}),(\d{3})/g, '$1.$2');
}

let win = null;
let sync = null;

function createWindow() {
  win = new BrowserWindow({
    width: 1400,
    height: 880,
    minWidth: 900,
    minHeight: 600,
    backgroundColor: '#1c1d1f',
    title: 'Lumora',
    icon: path.join(__dirname, 'src', 'icon.png'),
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  });
  win.loadFile(path.join(__dirname, 'src', 'index.html'));
  // Save the open text course's progress before the window goes away.
  let closing = false;
  win.on('close', e => {
    if (!textView || closing) return;
    e.preventDefault();
    closing = true;
    closeTextView().finally(() => win.close());
  });
}

ipcMain.handle('pick-folder', async () => {
  const r = await dialog.showOpenDialog({ properties: ['openDirectory'], title: 'Select a course folder' });
  return r.canceled ? null : r.filePaths[0];
});

ipcMain.handle('open-course', (_e, root) => {
  if (!fs.existsSync(root)) return { error: 'Folder not found: ' + root };
  let course = scanCourse(root);
  if (!course.sections.length) {
    const page = textPage(root);
    if (!page) return { error: 'No videos or course page (.html) found in this folder.' };
    course = { root, title: path.basename(root), kind: 'text', page };
  }
  const data = loadData();
  data.recent = [root, ...data.recent.filter(r => r !== root)].slice(0, 50);
  if (!data.courses[root]) {
    data.courses[root] = { completed: {}, changedAt: {}, positions: {}, durations: {}, notes: [], last: null };
    // Adopt progress the phone synced before this course was opened on the PC.
    const key = courseKey(root);
    if (data.remote && data.remote[key]) {
      applyMarks(data.courses[root], exportMarks(data.remote[key]));
      delete data.remote[key];
    }
  }
  saveData(data);
  return { course, state: data.courses[root] };
});

ipcMain.handle('get-library', () => {
  const data = loadData();
  return data.recent.filter(r => fs.existsSync(r)).map(root => {
    const st = data.courses[root] || {};
    const course = scanCourse(root);
    const total = course.sections.reduce((a, s) => a + s.lectures.length, 0);
    if (!total && textPage(root)) {
      const t = st.text || {};
      return { root, title: course.title, kind: 'text', total: t.total || 0, done: t.done || 0 };
    }
    const done = Object.keys(st.completed || {}).length;
    return { root, title: course.title, total, done };
  });
});

ipcMain.handle('remove-course', (_e, root) => {
  const data = loadData();
  data.recent = data.recent.filter(r => r !== root);
  saveData(data);
});

// Renderer saves its copy of the state; completed marks are merged by timestamp so that
// marks that arrived from the phone in the meantime are not overwritten.
ipcMain.handle('save-state', (_e, root, state) => {
  const data = loadData();
  const cur = data.courses[root];
  if (cur) {
    const incoming = {};
    const ids = new Set([...Object.keys(state.completed || {}), ...Object.keys(state.changedAt || {})]);
    for (const id of ids) incoming[id] = { done: !!state.completed[id], t: (state.changedAt || {})[id] || 0 };
    applyMarks(cur, incoming);
    state.completed = cur.completed;
    state.changedAt = cur.changedAt;
  }
  data.courses[root] = state;
  saveData(data);
});

ipcMain.handle('get-state', (_e, root) => loadData().courses[root] || null);

ipcMain.handle('sync-info', () => sync ? { port: sync.port, addresses: sync.addresses() } : null);

ipcMain.handle('read-subtitle', (_e, file) => {
  try {
    const t = fs.readFileSync(file, 'utf8');
    return file.toLowerCase().endsWith('.srt') ? srtToVtt(t) : t;
  } catch { return null; }
});

ipcMain.handle('open-path', (_e, p) => shell.openPath(p));

/* The text course page runs in its own view: sandboxed, no access to Lumora's API,
 * with its own storage partition so its saved progress stays separate from Lumora's settings. */
let textView = null;
let textRoot = null;
let textTimer = null;

async function saveTextProgress() {
  if (!textView || !textRoot) return;
  const root = textRoot;
  try {
    const p = await textView.webContents.executeJavaScript(PROGRESS_JS);
    if (!p || !Number.isFinite(p.done) || !Number.isFinite(p.total)) return;
    const data = loadData();
    const st = data.courses[root];
    if (st && (!st.text || st.text.done !== p.done || st.text.total !== p.total)) {
      st.text = { done: p.done, total: p.total };
      saveData(data);
    }
  } catch { /* page not ready or no progress hook */ }
}

async function closeTextView() {
  if (!textView) return;
  clearInterval(textTimer);
  await saveTextProgress();
  const view = textView;
  textView = null; textRoot = null;
  if (win && !win.isDestroyed()) win.contentView.removeChildView(view);
  view.webContents.close();
}

const isWeb = u => /^https?:/i.test(u);

ipcMain.handle('text-show', async (_e, root, bounds) => {
  await closeTextView();
  const page = textPage(root);
  if (!page) return false;
  const url = pathToFileURL(page).href;
  textView = new WebContentsView({
    webPreferences: { partition: 'persist:courses', sandbox: true, contextIsolation: true, nodeIntegration: false },
  });
  textRoot = root;
  const wc = textView.webContents;
  wc.setWindowOpenHandler(({ url: u }) => { if (isWeb(u)) shell.openExternal(u); return { action: 'deny' }; });
  wc.on('will-navigate', (e, u) => {
    if (u.split('#')[0] === url) return;
    e.preventDefault();
    if (isWeb(u)) shell.openExternal(u);
  });
  wc.on('did-navigate-in-page', saveTextProgress);
  wc.on('did-finish-load', saveTextProgress);
  textTimer = setInterval(saveTextProgress, 15000);
  win.contentView.addChildView(textView);
  textView.setBounds(bounds);
  wc.loadURL(url);
  return true;
});

ipcMain.handle('text-bounds', (_e, bounds) => { if (textView) textView.setBounds(bounds); });
ipcMain.handle('text-hide', closeTextView);

app.whenReady().then(() => {
  migrateOldData();
  createWindow();
  sync = startSyncServer({
    loadData,
    saveData,
    onChanged: roots => { if (win && !win.isDestroyed()) win.webContents.send('sync-updated', roots); },
  });
});
app.on('window-all-closed', () => app.quit());

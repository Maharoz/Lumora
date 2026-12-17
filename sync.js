// LAN sync service for Lumora desktop.
// - HTTP  :47800  POST /lumora/sync  -> merge completed marks, return merged marks
// - UDP   :47801  "LUMORA_DISCOVER"   -> reply "LUMORA_HERE <httpPort> <hostname>"
// Courses are matched across devices by folder name, lectures by their path inside the folder.
// The PC is the main database: the phone sends only its local changes ({ done, t } per lecture),
// the PC stores them (newest t wins), and replies with its full state, which the phone adopts.
// Progress for courses the PC has not opened yet is kept in data.remote[folderName].

const http = require('http');
const dgram = require('dgram');
const os = require('os');
const path = require('path');

const HTTP_PORT = 47800;
const UDP_PORT = 47801;

const courseKey = root => path.basename(root.replace(/[\\/]+$/, '')).trim().toLowerCase();

function exportMarks(st) {
  const out = {};
  const ids = new Set([...Object.keys(st.completed || {}), ...Object.keys(st.changedAt || {})]);
  for (const id of ids) out[id] = { done: !!(st.completed || {})[id], t: (st.changedAt || {})[id] || 1 };
  return out;
}

// Names that must never be used as object keys from network input (prototype pollution).
const UNSAFE_KEYS = new Set(['__proto__', 'constructor', 'prototype']);
const isSafeKey = k => typeof k === 'string' && k.length > 0 && k.length <= 1024 && !UNSAFE_KEYS.has(k);
const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);

/** Apply newer marks to a course state. Returns true if anything changed. */
function applyMarks(st, marks) {
  st.completed = st.completed || {};
  st.changedAt = st.changedAt || {};
  let changed = false;
  if (!marks || typeof marks !== 'object') return false;
  for (const [id, m] of Object.entries(marks)) {
    if (!isSafeKey(id) || !m || typeof m !== 'object') continue;
    const cur = (own(st.changedAt, id) && st.changedAt[id]) || (own(st.completed, id) && st.completed[id] ? 1 : 0);
    if (typeof m.t !== 'number' || !Number.isFinite(m.t) || m.t <= cur || m.t > Date.now() + 86400000) continue;
    st.changedAt[id] = m.t;
    if (m.done) st.completed[id] = true; else delete st.completed[id];
    changed = true;
  }
  return changed;
}

/** Real LAN addresses first (Ethernet / Wi-Fi on 192.168.x, 10.x), virtual & VPN adapters skipped. */
function lanAddresses() {
  const virtual = /vethernet|virtualbox|vmware|hyper-v|wsl|docker|vpn|tap|tun|loopback|bluetooth/i;
  const list = [];
  for (const [name, addrs] of Object.entries(os.networkInterfaces())) {
    for (const a of addrs || []) {
      if (a.family !== 'IPv4' || a.internal || a.address.startsWith('169.254.')) continue;
      let score = 0;
      if (virtual.test(name)) score -= 10;
      if (/^(ethernet|wi-?fi|wlan|eth|en)/i.test(name)) score += 5;
      if (a.address.startsWith('192.168.')) score += 3;
      else if (a.address.startsWith('10.')) score += 2;
      else if (/^172\.(1[6-9]|2\d|3[01])\./.test(a.address)) score -= 2;
      list.push({ address: a.address, score });
    }
  }
  return list.sort((x, y) => y.score - x.score).filter(x => x.score > -5).map(x => x.address);
}

/**
 * @param {{loadData:Function, saveData:Function, onChanged:(roots:string[])=>void}} store
 */
function startSyncServer(store, opts = {}) {
  const httpPort = opts.httpPort || HTTP_PORT;
  const udpPort = opts.udpPort || UDP_PORT;
  const server = http.createServer((req, res) => {
    const send = (code, obj) => {
      res.writeHead(code, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify(obj));
    };

    if (req.method === 'GET' && req.url === '/lumora/info') {
      return send(200, { app: 'lumora', name: os.hostname() });
    }
    if (req.method !== 'POST' || req.url !== '/lumora/sync') return send(404, { error: 'not found' });

    let body = '';
    let tooBig = false;
    req.on('data', c => {
      if (tooBig) return;
      body += c;
      if (body.length > 5e6) { tooBig = true; send(413, { error: 'too large' }); req.destroy(); }
    });
    req.on('end', () => {
      if (tooBig) return;
      let incoming;
      try { incoming = JSON.parse(body).courses || {}; } catch { return send(400, { error: 'bad json' }); }
      if (!incoming || typeof incoming !== 'object' || Array.isArray(incoming)) return send(400, { error: 'bad request' });

      const data = store.loadData();
      data.courses = data.courses || {};
      data.remote = data.remote || {};
      const changedRoots = [];
      let dirty = false;
      for (const [rawKey, marks] of Object.entries(incoming)) {
        const key = String(rawKey).toLowerCase();
        if (!isSafeKey(key)) continue;
        const roots = Object.keys(data.courses).filter(r => courseKey(r) === key);
        if (roots.length === 0) {
          // Course not opened on this PC yet: keep its progress so the PC stays the main record.
          if (!own(data.remote, key)) {
            if (Object.keys(data.remote).length >= 500) continue;   // cap stored phone-only courses
            data.remote[key] = { completed: {}, changedAt: {} };
          }
          if (applyMarks(data.remote[key], marks)) dirty = true;
          continue;
        }
        for (const root of roots) {
          if (applyMarks(data.courses[root], marks)) { changedRoots.push(root); dirty = true; }
        }
      }
      if (dirty) store.saveData(data);

      // Reply with every course in the PC database, merged by folder name.
      const out = {};
      const entries = [
        ...Object.entries(data.courses),
        ...Object.entries(data.remote).map(([k, st]) => [k, st]),
      ];
      for (const [root, st] of entries) {
        const k = courseKey(root);
        const marks = exportMarks(st);
        out[k] = out[k] || {};
        for (const [id, m] of Object.entries(marks)) {
          if (!out[k][id] || m.t > out[k][id].t) out[k][id] = m;
        }
      }
      send(200, { name: os.hostname(), courses: out });
      if (changedRoots.length) store.onChanged(changedRoots);
    });
  });
  server.on('error', e => console.error('[sync] http error', e.message));
  server.listen(httpPort, '0.0.0.0');

  const udp = dgram.createSocket({ type: 'udp4', reuseAddr: true });
  udp.on('message', (msg, rinfo) => {
    if (msg.toString().trim() !== 'LUMORA_DISCOVER') return;
    const reply = Buffer.from(`LUMORA_HERE ${httpPort} ${os.hostname()}`);
    udp.send(reply, rinfo.port, rinfo.address);
  });
  udp.on('error', e => console.error('[sync] udp error', e.message));
  udp.bind(udpPort, '0.0.0.0');

  return { port: httpPort, addresses: lanAddresses };
}

module.exports = { startSyncServer, applyMarks, exportMarks, courseKey, lanAddresses };

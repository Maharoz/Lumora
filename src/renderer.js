const $ = id => document.getElementById(id);
const video = $('video');

let course = null;      // { root, title, sections: [{title, lectures, resources}] }
let state = null;       // { completed, positions, durations, notes, last }
let flat = [];          // all lectures in order
let current = null;     // current lecture
let saveTimer = null;
let nextTimer = null;
let ccOn = true;

const SPEEDS = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2];

/* ---------------- helpers ---------------- */
function fmt(sec) {
  sec = Math.max(0, Math.floor(sec || 0));
  const h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), s = sec % 60;
  return h ? `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}` : `${m}:${String(s).padStart(2, '0')}`;
}
function fmtMin(sec) {
  if (!sec) return '';
  const m = Math.round(sec / 60);
  if (m >= 60) return `${Math.floor(m / 60)}hr ${m % 60}min`;
  return `${Math.max(1, m)}min`;
}
function esc(s) { return String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])); }
function persist(now) {
  clearTimeout(saveTimer);
  const go = () => course && window.api.saveState(course.root, state);
  now ? go() : (saveTimer = setTimeout(go, 800));
}

/* ---------------- library ---------------- */
/* ---------------- text courses ---------------- */
let textRoot = null;   // root of the open text course, if any

function textBounds() {
  const r = $('textView').getBoundingClientRect();
  return { x: Math.round(r.left), y: Math.round(r.top), width: Math.round(r.width), height: Math.round(r.height) };
}

async function openTextCourse(c) {
  if (course && current) { state.positions[current.id] = video.currentTime; persist(true); }
  video.pause();
  course = null; current = null;
  $('libraryView').classList.add('hidden');
  $('playerView').classList.add('hidden');
  $('progressPill').classList.add('hidden');
  $('textView').classList.remove('hidden');
  $('courseTitle').textContent = c.title;
  document.title = c.title + ' | Lumora';
  textRoot = c.root;
  await window.api.textShow(c.root, textBounds());
}

async function closeTextCourse() {
  if (!textRoot) return;
  textRoot = null;
  $('textView').classList.add('hidden');
  await window.api.textHide();
}

new ResizeObserver(() => { if (textRoot) window.api.textBounds(textBounds()); }).observe($('textView'));

async function showLibrary() {
  await closeTextCourse();
  if (course && current) { state.positions[current.id] = video.currentTime; persist(true); }
  video.pause();
  course = null; current = null;
  $('playerView').classList.add('hidden');
  $('libraryView').classList.remove('hidden');
  $('progressPill').classList.add('hidden');
  $('courseTitle').textContent = 'My learning';
  document.title = 'Lumora';

  const list = await window.api.getLibrary();
  const cards = $('cards');
  if (!list.length) {
    cards.innerHTML = `<div class="empty">No courses yet.<br><br><button class="btn-primary" id="emptyAdd">Add a course folder</button></div>`;
    $('emptyAdd').onclick = addCourse;
    return;
  }
  cards.innerHTML = list.map((c, i) => {
    const pct = c.total ? Math.round((c.done / c.total) * 100) : 0;
    const count = c.kind === 'text' ? (c.total ? `${c.total} lessons · Text course` : 'Text course') : `${c.total} lectures`;
    return `<div class="card" data-i="${i}">
      <button class="card-remove" data-rm="${i}" title="Remove from library">✕</button>
      <div class="card-thumb">${esc(c.title.trim().charAt(0).toUpperCase())}</div>
      <div class="card-body">
        <div class="card-title">${esc(c.title)}</div>
        <div class="bar"><div style="width:${pct}%"></div></div>
        <div class="card-meta">${pct ? pct + '% complete' : 'START COURSE'} · ${count}</div>
      </div></div>`;
  }).join('');
  cards.querySelectorAll('.card').forEach(el => {
    el.onclick = e => {
      const rm = e.target.closest('[data-rm]');
      if (rm) { e.stopPropagation(); window.api.removeCourse(list[+rm.dataset.rm].root).then(showLibrary); return; }
      openCourse(list[+el.dataset.i].root);
    };
  });
}

async function addCourse() {
  const root = await window.api.pickFolder();
  if (root) openCourse(root);
}

/* ---------------- course ---------------- */
async function openCourse(root) {
  const res = await window.api.openCourse(root);
  if (res.error) { alert(res.error); return; }
  if (res.course.kind === 'text') { openTextCourse(res.course); return; }
  await closeTextCourse();
  course = res.course;
  state = Object.assign({ completed: {}, positions: {}, durations: {}, notes: [], last: null }, res.state);
  flat = course.sections.flatMap(s => s.lectures);
  if (!flat.length) { alert('No video files found in this folder.'); course = null; return; }

  $('libraryView').classList.add('hidden');
  $('playerView').classList.remove('hidden');
  $('progressPill').classList.remove('hidden');
  $('courseTitle').textContent = course.title;
  document.title = course.title + ' | Lumora';

  const start = flat.find(l => l.id === state.last) || flat.find(l => !state.completed[l.id]) || flat[0];
  renderSidebar(start);
  loadLecture(start, false);
  updateProgress();
  probeDurations();
}

function renderSidebar(openFor) {
  const host = $('sections');
  host.innerHTML = course.sections.map((s, si) => {
    const done = s.lectures.filter(l => state.completed[l.id]).length;
    const dur = s.lectures.reduce((a, l) => a + (state.durations[l.id] || 0), 0);
    const isOpen = openFor && s.lectures.includes(openFor);
    return `<div class="sec ${isOpen ? 'open' : ''}" data-si="${si}">
      <div class="sec-head">
        <div><div class="sec-title">Section ${si + 1}: ${esc(s.title)}</div>
        <div class="sec-meta"><span class="sec-count">${done} / ${s.lectures.length}</span>${dur ? ' | ' + fmtMin(dur) : ''}</div></div>
        <span class="sec-chev">⌄</span>
      </div>
      <div class="sec-body">${s.lectures.map(l => `
        <div class="lec" data-id="${esc(l.id)}">
          <input type="checkbox" ${state.completed[l.id] ? 'checked' : ''} />
          <div><div>${l.index}. ${esc(l.title)}</div>
          <div class="lec-meta">▶ <span class="lec-dur">${fmtMin(state.durations[l.id])}</span></div></div>
        </div>`).join('')}</div></div>`;
  }).join('');

  host.querySelectorAll('.sec-head').forEach(h => h.onclick = () => h.parentElement.classList.toggle('open'));
  host.querySelectorAll('.lec').forEach(el => {
    const lec = flat.find(l => l.id === el.dataset.id);
    el.querySelector('input').onclick = e => { e.stopPropagation(); setCompleted(lec, e.target.checked); };
    el.onclick = () => loadLecture(lec, true);
  });
  highlightActive();
}

function highlightActive() {
  document.querySelectorAll('.lec').forEach(el => el.classList.toggle('active', current && el.dataset.id === current.id));
  const a = document.querySelector('.lec.active');
  if (a) {
    a.closest('.sec').classList.add('open');
    a.scrollIntoView({ block: 'nearest' });
  }
}

function setCompleted(lec, val) {
  if (val) state.completed[lec.id] = true; else delete state.completed[lec.id];
  state.changedAt = state.changedAt || {};
  state.changedAt[lec.id] = Date.now();
  const el = document.querySelector(`.lec[data-id="${CSS.escape(lec.id)}"] input`);
  if (el) el.checked = !!val;
  const si = course.sections.findIndex(s => s.lectures.includes(lec));
  const s = course.sections[si];
  const cnt = document.querySelector(`.sec[data-si="${si}"] .sec-count`);
  if (cnt) cnt.textContent = `${s.lectures.filter(l => state.completed[l.id]).length} / ${s.lectures.length}`;
  updateProgress();
  persist();
}

function updateProgress() {
  const done = flat.filter(l => state.completed[l.id]).length;
  const pct = flat.length ? done / flat.length : 0;
  $('ringFg').style.strokeDashoffset = 94.25 * (1 - pct);
  $('progressText').textContent = `${done} of ${flat.length} complete`;
  renderOverview();
}

/* Read durations of all videos in the background (cached). */
async function probeDurations() {
  const todo = flat.filter(l => !state.durations[l.id]);
  if (!todo.length) return;
  const probe = document.createElement('video');
  probe.preload = 'metadata';
  probe.muted = true;
  const myCourse = course;
  for (const l of todo) {
    if (course !== myCourse) return;
    const d = await new Promise(res => {
      const done = v => { probe.onloadedmetadata = probe.onerror = null; res(v); };
      probe.onloadedmetadata = () => done(probe.duration);
      probe.onerror = () => done(0);
      setTimeout(() => done(0), 8000);
      probe.src = l.url;
    });
    if (d && isFinite(d)) {
      state.durations[l.id] = d;
      const el = document.querySelector(`.lec[data-id="${CSS.escape(l.id)}"] .lec-dur`);
      if (el) el.textContent = fmtMin(d);
    }
  }
  probe.removeAttribute('src');
  persist();
  if (course === myCourse) { renderSidebar(); renderOverview(); }
}

/* ---------------- playback ---------------- */
async function loadLecture(lec, autoplay) {
  if (current && course) state.positions[current.id] = video.currentTime;
  hideEndOverlay();
  current = lec;
  state.last = lec.id;
  persist();

  [...video.querySelectorAll('track')].forEach(t => t.remove());
  video.src = lec.url;
  video.playbackRate = +(localStorage.getItem('speed') || 1);

  if (lec.subtitle) {
    const vtt = await window.api.readSubtitle(lec.subtitle);
    if (vtt) {
      const t = document.createElement('track');
      t.kind = 'subtitles'; t.label = 'Subtitles'; t.srclang = 'en'; t.default = ccOn;
      t.src = URL.createObjectURL(new Blob([vtt], { type: 'text/vtt' }));
      video.appendChild(t);
    }
  }
  $('ccBtn').style.display = lec.subtitle ? '' : 'none';
  applyCC();

  video.onloadedmetadata = () => {
    const pos = state.positions[lec.id];
    if (pos && pos < video.duration - 5) video.currentTime = pos;
    if (!state.durations[lec.id]) state.durations[lec.id] = video.duration;
    video.onloadedmetadata = null;
  };
  if (autoplay) video.play().catch(() => {});
  highlightActive();
  renderOverview();
  renderNotes();
  renderResources();
}

function neighbour(delta) {
  const i = flat.indexOf(current);
  return flat[i + delta] || null;
}

function togglePlay() { video.paused ? video.play() : video.pause(); }

function updatePlayUI() {
  $('playBtn').textContent = video.paused ? '▶' : '❚❚';
  $('bigPlay').classList.toggle('hidden', !video.paused || !$('endOverlay').classList.contains('hidden'));
}

video.addEventListener('play', updatePlayUI);
video.addEventListener('pause', () => { updatePlayUI(); if (current) { state.positions[current.id] = video.currentTime; persist(); } });
video.addEventListener('click', togglePlay);
video.addEventListener('dblclick', toggleFullscreen);

video.addEventListener('timeupdate', () => {
  const d = video.duration || 0;
  $('seekFill').style.width = d ? (video.currentTime / d) * 100 + '%' : 0;
  $('time').textContent = `${fmt(video.currentTime)} / ${fmt(d)}`;
  $('noteTime').textContent = fmt(video.currentTime);
  if (video.buffered.length) $('seekBuffer').style.width = (video.buffered.end(video.buffered.length - 1) / d) * 100 + '%';
  if (current && d && video.currentTime / d > 0.95 && !state.completed[current.id]) setCompleted(current, true);
  if (current && Math.floor(video.currentTime) % 5 === 0) { state.positions[current.id] = video.currentTime; persist(); }
});

video.addEventListener('ended', () => {
  setCompleted(current, true);
  state.positions[current.id] = 0;
  const nxt = neighbour(1);
  if (!nxt) return;
  $('nextTitle').textContent = `${nxt.index}. ${nxt.title}`;
  $('endOverlay').classList.remove('hidden');
  let n = 5;
  $('countdown').textContent = n;
  nextTimer = setInterval(() => {
    n--; $('countdown').textContent = n;
    if (n <= 0) { hideEndOverlay(); loadLecture(nxt, true); }
  }, 1000);
});
function hideEndOverlay() { clearInterval(nextTimer); $('endOverlay').classList.add('hidden'); }
$('cancelNext').onclick = hideEndOverlay;
$('playNext').onclick = () => { const n = neighbour(1); hideEndOverlay(); if (n) loadLecture(n, true); };

/* seek bar */
const seek = $('seek');
function seekRatio(e) { const r = seek.getBoundingClientRect(); return Math.min(1, Math.max(0, (e.clientX - r.left) / r.width)); }
seek.addEventListener('mousemove', e => {
  const r = seekRatio(e);
  $('seekHover').style.left = r * 100 + '%';
  $('seekHover').textContent = fmt(r * (video.duration || 0));
});
seek.addEventListener('mousedown', e => {
  const move = ev => { video.currentTime = seekRatio(ev) * (video.duration || 0); };
  move(e);
  const up = () => { document.removeEventListener('mousemove', move); document.removeEventListener('mouseup', up); };
  document.addEventListener('mousemove', move);
  document.addEventListener('mouseup', up);
});

/* buttons */
$('playBtn').onclick = togglePlay;
$('backBtn').onclick = () => { video.currentTime -= 5; };
$('fwdBtn').onclick = () => { video.currentTime += 5; };
$('prevBtn').onclick = () => { const p = neighbour(-1); if (p) loadLecture(p, true); };
$('nextBtn').onclick = () => { const n = neighbour(1); if (n) loadLecture(n, true); };

/* speed */
function renderSpeedMenu() {
  $('speedMenu').innerHTML = SPEEDS.map(s => `<button data-s="${s}" class="${s === video.playbackRate ? 'sel' : ''}">${s}x</button>`).join('');
}
$('speedBtn').onclick = e => { e.stopPropagation(); renderSpeedMenu(); $('speedMenu').classList.toggle('hidden'); };
$('speedMenu').onclick = e => {
  const b = e.target.closest('button'); if (!b) return;
  video.playbackRate = +b.dataset.s;
  $('speedMenu').classList.add('hidden');
};
video.addEventListener('ratechange', () => {
  $('speedBtn').textContent = video.playbackRate + 'x';
  localStorage.setItem('speed', video.playbackRate);
});
document.addEventListener('click', () => $('speedMenu').classList.add('hidden'));

/* volume */
const vol = +(localStorage.getItem('volume') ?? 1);
video.volume = vol; $('volume').value = vol;
$('volume').oninput = e => { video.volume = +e.target.value; video.muted = false; };
$('muteBtn').onclick = () => { video.muted = !video.muted; };
video.addEventListener('volumechange', () => {
  $('muteBtn').textContent = video.muted || video.volume === 0 ? '🔇' : '🔊';
  $('volume').value = video.muted ? 0 : video.volume;
  localStorage.setItem('volume', video.volume);
});

/* captions */
function applyCC() {
  for (const t of video.textTracks) t.mode = ccOn ? 'showing' : 'hidden';
  $('ccBtn').classList.toggle('on', ccOn);
}
$('ccBtn').onclick = () => { ccOn = !ccOn; applyCC(); };
video.textTracks.addEventListener('addtrack', applyCC);

/* fullscreen + sidebar */
function toggleFullscreen() {
  document.fullscreenElement ? document.exitFullscreen() : $('videoWrap').requestFullscreen();
}
$('fsBtn').onclick = toggleFullscreen;
const toggleSidebar = () => $('playerView').classList.toggle('no-sidebar');
$('sidebarBtn').onclick = toggleSidebar;
$('closeSidebar').onclick = toggleSidebar;

/* auto-hide controls */
let idleTimer;
$('videoWrap').addEventListener('mousemove', () => {
  $('videoWrap').classList.remove('idle');
  clearTimeout(idleTimer);
  idleTimer = setTimeout(() => { if (!video.paused) $('videoWrap').classList.add('idle'); }, 2500);
});

/* keyboard */
document.addEventListener('keydown', e => {
  if (!course || e.target.tagName === 'INPUT' || e.target.tagName === 'TEXTAREA') return;
  switch (e.key) {
    case ' ': case 'k': e.preventDefault(); togglePlay(); break;
    case 'ArrowLeft': video.currentTime -= 5; break;
    case 'ArrowRight': video.currentTime += 5; break;
    case 'ArrowUp': e.preventDefault(); video.volume = Math.min(1, video.volume + 0.1); break;
    case 'ArrowDown': e.preventDefault(); video.volume = Math.max(0, video.volume - 0.1); break;
    case 'f': toggleFullscreen(); break;
    case 'm': video.muted = !video.muted; break;
    case 'c': ccOn = !ccOn; applyCC(); break;
    case 'N': $('nextBtn').click(); break;
    case 'P': $('prevBtn').click(); break;
    case '>': video.playbackRate = SPEEDS[Math.min(SPEEDS.length - 1, SPEEDS.indexOf(video.playbackRate) + 1)] || 1; break;
    case '<': video.playbackRate = SPEEDS[Math.max(0, SPEEDS.indexOf(video.playbackRate) - 1)] || 1; break;
  }
});

/* ---------------- tabs ---------------- */
document.querySelectorAll('.tab').forEach(t => t.onclick = () => {
  document.querySelectorAll('.tab').forEach(x => x.classList.toggle('active', x === t));
  document.querySelectorAll('.tab-pane').forEach(p => p.classList.toggle('hidden', p.id !== 'tab-' + t.dataset.tab));
});

function renderOverview() {
  if (!course || !current) return;
  $('lectureHeading').textContent = `${current.index}. ${current.title}`;
  const total = flat.reduce((a, l) => a + (state.durations[l.id] || 0), 0);
  const done = flat.filter(l => state.completed[l.id]).length;
  $('stats').innerHTML = `
    <div><b>${course.sections.length}</b><span>Sections</span></div>
    <div><b>${flat.length}</b><span>Lectures</span></div>
    <div><b>${total ? fmtMin(total) : '—'}</b><span>Total</span></div>
    <div><b>${flat.length ? Math.round(done / flat.length * 100) : 0}%</b><span>Complete</span></div>`;
  $('overviewPath').textContent = current.file;
}

/* notes */
function renderNotes() {
  const list = state.notes.filter(n => n.lectureId === current.id).sort((a, b) => a.time - b.time);
  $('notesList').innerHTML = list.length ? list.map(n => `
    <div class="note">
      <span class="note-time" data-t="${n.time}">${fmt(n.time)}</span>
      <div class="note-body"><div class="note-meta">${esc(current.title)}</div><div class="note-text">${esc(n.text)}</div></div>
      <button class="note-del" data-id="${n.id}" title="Delete">🗑</button>
    </div>`).join('') : '<p class="muted">No notes for this lecture yet.</p>';
  $('notesList').querySelectorAll('[data-t]').forEach(el => el.onclick = () => { video.currentTime = +el.dataset.t; video.play(); });
  $('notesList').querySelectorAll('.note-del').forEach(el => el.onclick = () => {
    state.notes = state.notes.filter(n => String(n.id) !== el.dataset.id); persist(); renderNotes();
  });
}
$('noteInput').addEventListener('keydown', e => {
  if (e.key !== 'Enter' || !e.target.value.trim() || !current) return;
  state.notes.push({ id: Date.now(), lectureId: current.id, time: video.currentTime, text: e.target.value.trim() });
  e.target.value = '';
  persist(); renderNotes();
});

/* resources */
function renderResources() {
  const sec = course.sections.find(s => s.lectures.includes(current));
  const res = sec ? sec.resources : [];
  $('resourcesList').innerHTML = res.length
    ? res.map((r, i) => `<div class="res" data-i="${i}">📄 ${esc(r.name)}</div>`).join('')
    : '<p class="muted">No resources in this section.</p>';
  $('resourcesList').querySelectorAll('.res').forEach(el => el.onclick = () => window.api.openPath(res[+el.dataset.i].file));
}

/* ---------------- LAN sync ---------------- */
function refreshMarks() {
  document.querySelectorAll('.lec').forEach(el => { el.querySelector('input').checked = !!state.completed[el.dataset.id]; });
  course.sections.forEach((s, si) => {
    const cnt = document.querySelector(`.sec[data-si="${si}"] .sec-count`);
    if (cnt) cnt.textContent = `${s.lectures.filter(l => state.completed[l.id]).length} / ${s.lectures.length}`;
  });
  updateProgress();
}

window.api.onSyncUpdated(async roots => {
  if (course && roots.includes(course.root)) {
    const fresh = await window.api.getState(course.root);
    if (fresh) { state.completed = fresh.completed || {}; state.changedAt = fresh.changedAt || {}; refreshMarks(); }
  } else if (!course && !textRoot) {
    showLibrary();
  }
  const pill = $('syncPill');
  pill.classList.add('flash');
  setTimeout(() => pill.classList.remove('flash'), 1200);
});

window.api.syncInfo().then(info => {
  if (!info || !info.addresses.length) return;
  $('syncPill').classList.remove('hidden');
  $('syncAddr').textContent = info.addresses[0];
  $('syncPill').title = `Phone sync is on.\nIn the Lumora phone app, PC address: ${info.addresses.join(' or ')}`;
});

/* ---------------- init ---------------- */
$('homeBtn').onclick = showLibrary;
$('addCourseBtn').onclick = addCourse;
window.addEventListener('beforeunload', () => { if (course && current) { state.positions[current.id] = video.currentTime; window.api.saveState(course.root, state); } });
showLibrary();

'use strict';

/*
 * GeoSurvey web client. Plain JavaScript, no build step.
 * Security rule used throughout: all text from the server goes into the page through
 * textContent / createTextNode (see el()), never innerHTML, so a survey named
 * "<script>..." is displayed, not executed.
 */

const TOKEN_KEY = 'geosurvey.token';

const state = {
  token: null,
  user: null,
  surveys: [],
  selectedId: null,
  map: null,
  layer: null,
  pollTimer: null,
};

const $ = (id) => document.getElementById(id);

function el(tag, attrs, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attrs || {})) {
    if (value === false || value === null || value === undefined) continue;
    if (key === 'class') node.className = value;
    else if (key.startsWith('on')) node.addEventListener(key.slice(2), value);
    else node.setAttribute(key, value === true ? '' : value);
  }
  for (const child of children.flat()) {
    if (child === null || child === undefined || child === false) continue;
    node.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return node;
}

function replaceChildren(node, ...children) {
  node.replaceChildren(...children.flat().filter(Boolean));
}

function say(message, isError = false) {
  const s = $('status');
  s.textContent = message;
  s.className = isError ? 'error' : '';
}

function fmt(n, digits = 2) {
  return n === null || n === undefined
    ? '-'
    : Number(n).toLocaleString(undefined, { minimumFractionDigits: digits, maximumFractionDigits: digits });
}

function readToken() { try { return sessionStorage.getItem(TOKEN_KEY); } catch { return null; } }
function writeToken(t) {
  try { if (t) sessionStorage.setItem(TOKEN_KEY, t); else sessionStorage.removeItem(TOKEN_KEY); } catch { /* storage blocked */ }
}

// ---------------------------------------------------------------- API helper

async function api(path, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (state.token) headers.Authorization = 'Bearer ' + state.token;
  const res = await fetch(path, { ...options, headers });
  if (res.status === 401 && state.token) {
    signOut('Your session expired. Please sign in again.');
    throw new Error('Session expired');
  }
  if (!res.ok) {
    let message = 'Request failed (' + res.status + ')';
    try { message = (await res.json()).error || message; } catch { /* not JSON */ }
    throw new Error(message);
  }
  return res;
}

const getJson = async (path) => (await api(path)).json();
const sendJson = async (path, method, body) => (await api(path, {
  method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
})).json();

// -------------------------------------------------------------- session / auth

async function signIn(username, password) {
  const data = await sendJson('/api/auth/login', 'POST', { username, password });
  state.token = data.token;
  writeToken(data.token);
  state.user = data.user;
  await enterApp();
}

function signOut(message) {
  state.token = null;
  state.user = null;
  state.surveys = [];
  state.selectedId = null;
  clearInterval(state.pollTimer);
  writeToken(null);
  $('auth-view').hidden = false;
  $('app-view').hidden = true;
  replaceChildren($('session'));
  say(message || 'Signed out.');
}

const canUpload = () => state.user && ['SURVEYOR', 'ADMIN'].includes(state.user.role);
const isAdmin = () => state.user && state.user.role === 'ADMIN';

async function enterApp() {
  $('auth-view').hidden = true;
  $('app-view').hidden = false;
  replaceChildren($('session'),
    el('span', {}, state.user.username + ' (' + state.user.role.toLowerCase() + ')'),
    el('button', { type: 'button', class: 'secondary', onclick: () => signOut() }, 'Sign out'));
  $('upload-section').hidden = !canUpload();
  $('admin-section').hidden = !isAdmin();
  initMap();
  say('');
  await refreshSurveys();
  if (isAdmin()) await refreshUsers();
}

// -------------------------------------------------------------------- surveys

async function refreshSurveys(selectId) {
  state.surveys = (await getJson('/api/surveys')).surveys;
  const list = $('survey-list');
  replaceChildren(list, state.surveys.map((s) => el('li', {},
    el('button', {
      type: 'button',
      'aria-current': s.id === state.selectedId ? 'true' : 'false',
      onclick: () => selectSurvey(s.id),
    }, s.name + ' \u2014 ' + s.status.toLowerCase() + ', ' + s.pointCount + ' points'))));
  $('survey-empty').hidden = state.surveys.length > 0;
  if (selectId) await selectSurvey(selectId);
}

async function selectSurvey(id) {
  state.selectedId = id;
  const survey = state.surveys.find((s) => s.id === id) || await getJson('/api/surveys/' + id);
  for (const b of $('survey-list').querySelectorAll('button')) b.setAttribute('aria-current', 'false');
  const idx = state.surveys.findIndex((s) => s.id === id);
  const current = $('survey-list').querySelectorAll('button')[idx];
  if (current) current.setAttribute('aria-current', 'true');

  const detail = $('detail');
  detail.hidden = false;
  replaceChildren(detail, el('h2', {}, survey.name),
    el('p', {}, survey.project + ' \u00b7 ' + survey.crs + ' \u00b7 ' + survey.status
      + (survey.message ? ' \u00b7 ' + survey.message : '')));

  if (survey.status !== 'READY') {
    say(survey.status === 'FAILED' ? 'This survey failed: ' + survey.message : 'Survey is still processing...',
      survey.status === 'FAILED');
    drawMap(null);
    detail.append(...actionButtons(survey));
    return;
  }

  try {
    const [metrics, issues, geojson] = await Promise.all([
      getJson('/api/surveys/' + id + '/metrics'),
      getJson('/api/surveys/' + id + '/issues?limit=50'),
      getJson('/api/surveys/' + id + '/geojson'),
    ]);
    drawMap(geojson);
    detail.append(
      metricsTable(metrics.metrics),
      issuesList(issues),
      volumeForm(survey, metrics.metrics),
      ...actionButtons(survey));
    say('');
  } catch (err) {
    say(err.message, true);
  }
}

function metricsTable(metrics) {
  if (metrics.length === 0) return el('p', {}, 'No measurable features.');
  return el('div', {}, el('h3', {}, 'Measurements'),
    el('table', {},
      el('thead', {}, el('tr', {}, ['Code', 'Type', 'Pts', 'Length m', 'Area ha'].map((h) => el('th', { scope: 'col' }, h)))),
      el('tbody', {}, metrics.map((m) => el('tr', {},
        el('td', {}, m.code || '(none)'),
        el('td', {}, m.type.toLowerCase()),
        el('td', { class: 'n' }, m.pointCount),
        el('td', { class: 'n' }, fmt(m.lengthM)),
        el('td', { class: 'n' }, m.areaM2 === null ? '-' : fmt(m.areaM2 / 10000, 4)))))));
}

function issuesList(data) {
  const heading = el('h3', {}, 'Data quality: ' + data.errors + ' errors, ' + data.warnings + ' warnings');
  if (data.issues.length === 0) return el('div', {}, heading, el('p', {}, 'No problems found.'));
  return el('div', {}, heading,
    el('table', {},
      el('thead', {}, el('tr', {}, ['Level', 'Point', 'Problem'].map((h) => el('th', { scope: 'col' }, h)))),
      el('tbody', {}, data.issues.map((i) => el('tr', {},
        el('td', { class: 'sev-' + i.severity }, i.severity.toLowerCase()),
        el('td', {}, i.pointId),
        el('td', {}, i.rule + ': ' + i.message))))),
    data.total > data.shown ? el('p', { class: 'hint' }, 'Showing ' + data.shown + ' of ' + data.total + '. The report lists more.') : null);
}

function volumeForm(survey, metrics) {
  const polygons = metrics.filter((m) => m.type === 'POLYGON');
  if (polygons.length === 0) {
    return el('p', { class: 'hint' }, 'Cut/fill volumes need a polygon feature (for example code POND).');
  }
  const out = el('output', { 'aria-live': 'polite' });
  out.hidden = true;
  const code = el('select', { id: 'vol-code' }, polygons.map((p) => el('option', { value: p.code }, p.code)));
  const design = el('input', { id: 'vol-design', type: 'number', step: 'any', required: true, inputmode: 'decimal' });
  const cell = el('input', { id: 'vol-cell', type: 'number', step: 'any', min: '0.01', value: '1', required: true });
  return el('form', {
    onsubmit: async (e) => {
      e.preventDefault();
      try {
        const r = await sendJson('/api/surveys/' + survey.id + '/volume', 'POST', {
          boundaryCode: code.value, designElevation: Number(design.value), cellSize: Number(cell.value),
        });
        out.hidden = false;
        out.textContent = 'Cut: ' + fmt(r.cutM3) + ' m\u00b3\nFill: ' + fmt(r.fillM3) + ' m\u00b3\nNet: ' + fmt(r.netM3)
          + ' m\u00b3 (positive = surplus to remove)\nArea: ' + fmt(r.areaM2) + ' m\u00b2 in ' + r.cells + ' cells';
      } catch (err) {
        say(err.message, true);
      }
    },
  },
  el('h3', {}, 'Cut / fill volume'),
  el('label', { for: 'vol-code' }, 'Boundary feature'), code,
  el('label', { for: 'vol-design' }, 'Design elevation (m)'), design,
  el('label', { for: 'vol-cell' }, 'Cell size (m)'), cell,
  el('p', { class: 'hint' }, 'Halve the cell size and recompute: if the result barely changes, it is stable.'),
  el('button', { type: 'submit' }, 'Calculate'), out);
}

function actionButtons(survey) {
  const buttons = [];
  if (survey.status === 'READY') {
    buttons.push(
      el('button', { type: 'button', class: 'secondary', onclick: () => download('/api/surveys/' + survey.id + '/export.csv', 'survey.csv') }, 'Download CSV'),
      el('button', { type: 'button', class: 'secondary', onclick: () => openReport(survey.id) }, 'Open report'));
  }
  if (isAdmin()) {
    buttons.push(el('button', {
      type: 'button', class: 'danger',
      onclick: async () => {
        if (!window.confirm('Delete "' + survey.name + '" and all its points? This cannot be undone.')) return;
        try {
          await api('/api/surveys/' + survey.id, { method: 'DELETE' });
          state.selectedId = null;
          $('detail').hidden = true;
          drawMap(null);
          await refreshSurveys();
          say('Survey deleted.');
        } catch (err) { say(err.message, true); }
      },
    }, 'Delete survey'));
  }
  return [el('div', { class: 'row' }, buttons)];
}

async function download(path, filename) {
  try {
    const blob = await (await api(path)).blob();
    const url = URL.createObjectURL(blob);
    const a = el('a', { href: url, download: filename });
    document.body.append(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 10000);
  } catch (err) { say(err.message, true); }
}

async function openReport(id) {
  try {
    const html = await (await api('/api/surveys/' + id + '/report')).text();
    window.open(URL.createObjectURL(new Blob([html], { type: 'text/html' })), '_blank', 'noopener');
  } catch (err) { say(err.message, true); }
}

// --------------------------------------------------------------------- upload

async function upload(form) {
  const file = $('up-file').files[0];
  if (!file) return;
  const params = new URLSearchParams({ name: $('up-name').value, epsg: $('up-epsg').value });
  if ($('up-project').value) params.set('project', $('up-project').value);
  if ($('up-rules').value) params.set('rules', $('up-rules').value);
  say('Uploading ' + file.name + '...');
  try {
    const res = await api('/api/surveys?' + params, { method: 'POST', headers: { 'Content-Type': 'text/csv' }, body: file });
    const data = await res.json();
    form.reset();
    await refreshSurveys();
    watchJob(data.jobId, data.survey.id);
  } catch (err) { say(err.message, true); }
}

function watchJob(jobId, surveyId) {
  clearInterval(state.pollTimer);
  state.pollTimer = setInterval(async () => {
    try {
      const job = await getJson('/api/jobs/' + jobId);
      if (job.state === 'DONE') {
        clearInterval(state.pollTimer);
        say('Survey processed: ' + job.message);
        await refreshSurveys(surveyId);
      } else if (job.state === 'FAILED') {
        clearInterval(state.pollTimer);
        say('Processing failed: ' + job.message, true);
        await refreshSurveys(surveyId);
      } else {
        say('Processing... ' + job.rowsProcessed + ' rows so far');
      }
    } catch (err) {
      clearInterval(state.pollTimer);
      say(err.message, true);
    }
  }, 1000);
}

// ------------------------------------------------------------------------ map

function initMap() {
  if (state.map) { state.map.invalidateSize(); return; }
  if (typeof L === 'undefined') {
    replaceChildren($('map'), el('p', {}, 'The map library could not be loaded (are you offline?). Tables and downloads still work.'));
    return;
  }
  state.map = L.map('map').setView([0.5, 37.9], 6);
  L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 19, attribution: '\u00a9 OpenStreetMap contributors',
  }).addTo(state.map);
}

function drawMap(geojson) {
  if (!state.map) return;
  if (state.layer) { state.map.removeLayer(state.layer); state.layer = null; }
  if (!geojson || geojson.features.length === 0) return;

  state.layer = L.geoJSON(geojson, {
    style: (f) => f.properties.geometry === 'POLYGON'
      ? { color: '#0b4f8a', weight: 3, fillColor: '#0b4f8a', fillOpacity: 0.25 }
      : { color: '#9a3b00', weight: 4 },
    pointToLayer: (f, latlng) => {
      const good = f.properties.fix === 'RTK_FIXED';
      return L.circleMarker(latlng, {
        radius: f.properties.layer === 'vertex' ? 5 : 7, weight: 2, color: '#111827',
        fillColor: good ? '#1a7f37' : '#d97706', fillOpacity: 0.95,
      });
    },
    onEachFeature: (f, layer) => {
      const p = f.properties;
      layer.bindPopup(popupFor(p));
      if (p.layer === 'vertex') return;
      const shape = p.geometry === 'LINE' || p.geometry === 'POLYGON';
      const label = p.code || (p.id ? 'Point ' + p.id : 'Feature');
      layer.bindTooltip(label, {
        permanent: shape,
        direction: shape ? 'center' : 'top',
        className: 'survey-feature-label',
        opacity: 0.95,
      });
    },
  }).addTo(state.map);

  if (geojson.bbox) {
    const [w, s, e, n] = geojson.bbox;
    fitSurveyBounds(w, s, e, n);
  }
}

function fitSurveyBounds(w, s, e, n) {
  const centerLat = (s + n) / 2;
  const centerLon = (w + e) / 2;
  const minSpanMeters = 500;
  const metersPerDegreeLat = 111320;
  const metersPerDegreeLon = metersPerDegreeLat * Math.max(Math.cos(centerLat * Math.PI / 180), 0.01);
  const latSpan = Math.max(n - s, minSpanMeters / metersPerDegreeLat);
  const lonSpan = Math.max(e - w, minSpanMeters / metersPerDegreeLon);
  state.map.fitBounds([
    [centerLat - latSpan / 2, centerLon - lonSpan / 2],
    [centerLat + latSpan / 2, centerLon + lonSpan / 2],
  ], { padding: [30, 30], maxZoom: 19 });
}

function popupFor(p) {
  const rows = [['Code', p.code || '(none)']];
  if (p.geometry === 'POINT') {
    rows.unshift(['Point', p.id]);
    rows.push(['Elevation', fmt(p.elevation, 3) + ' m'], ['Fix', p.fix], ['hrms', p.hrms === null ? 'n/a' : fmt(p.hrms, 3) + ' m']);
  } else if (p.geometry === 'POLYGON') {
    rows.push(['Area', fmt(p.areaM2) + ' m\u00b2 (' + fmt(p.areaM2 / 10000, 4) + ' ha)'], ['Perimeter', fmt(p.perimeterM) + ' m']);
  } else {
    rows.push(['Length', fmt(p.lengthM) + ' m'], ['Slope length', fmt(p.length3dM) + ' m']);
  }
  return el('div', {}, rows.map(([k, v]) => el('div', {}, el('strong', {}, k + ': '), v)));
}

// ------------------------------------------------------------- user management

async function refreshUsers() {
  const users = (await getJson('/api/users')).users;
  replaceChildren($('user-list'), users.map((u) => {
    const select = el('select', { 'aria-label': 'Role for ' + u.username, disabled: u.username === state.user.username },
      ['VIEWER', 'SURVEYOR', 'ADMIN'].map((r) => el('option', { value: r, selected: r === u.role }, r.toLowerCase())));
    return el('li', { class: 'row' },
      el('span', {}, u.username),
      select,
      el('button', {
        type: 'button', disabled: u.username === state.user.username,
        onclick: async () => {
          try {
            await sendJson('/api/users/' + encodeURIComponent(u.username) + '/role', 'PUT', { role: select.value });
            say(u.username + ' is now ' + select.value.toLowerCase() + '.');
          } catch (err) { say(err.message, true); }
        },
      }, 'Set'));
  }));
}

// ----------------------------------------------------------------------- wiring

$('login-form').addEventListener('submit', async (e) => {
  e.preventDefault();
  try { await signIn($('login-user').value, $('login-pass').value); } catch (err) { say(err.message, true); }
});

$('register-btn').addEventListener('click', async () => {
  const username = $('login-user').value;
  const password = $('login-pass').value;
  try {
    await sendJson('/api/auth/register', 'POST', { username, password });
    await signIn(username, password);
  } catch (err) { say(err.message, true); }
});

$('upload-form').addEventListener('submit', (e) => { e.preventDefault(); upload(e.target); });

(async function restoreSession() {
  state.token = readToken();
  if (!state.token) return;
  try {
    state.user = await getJson('/api/auth/me');
    await enterApp();
  } catch {
    signOut('');
  }
}());

'use strict';
// Frontend sends fetch() requests to the existing Java HttpApiServer endpoints.
let user = null, tab = 0, lastSync = null;
const $ = s => document.querySelector(s);
const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g,
  c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const today = () => new Date(Date.now() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 10);
const nowTime = () => new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });

// ---------- shared popup + fetch helpers ----------
function popup(msg) { $('#popMsg').textContent = msg; $('#popup').hidden = false; }
$('#popClose').onclick = () => { $('#popup').hidden = true; };

async function api(path, opts) {
  let d;
  try { d = await (await fetch(path, opts)).json(); }
  catch (e) { popup('Cannot reach the server. Is it running on localhost:8080?'); throw e; }
  if (!d.ok) { popup(d.error); throw new Error(d.error); }
  return d;
}
const post = (p, o) => api(p, { method: 'POST',
  headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams(o) });
const get = p => api(p + (p.includes('?') ? '&' : '?') + 'userId=' + encodeURIComponent(user.userId));
const run = f => f().catch(() => {});

// Demo account metadata for Siswamail / Profile display
const DEMO_ACCOUNTS = {
  S001: { pw: 'pass123', faculty: 'Faculty of Computer Science & IT (FSKTM)', programme: 'Bachelor of Computer Science (Software Engineering)', intake: '2026/2027' },
  S002: { pw: 'pass123', faculty: 'Faculty of Engineering', programme: 'Bachelor of Mechanical Engineering', intake: '2026/2027' },
  A001: { pw: 'admin123', faculty: 'Student Affairs Division (HEP)', programme: 'Co-Curricular & Merit Coordinator', intake: 'Staff' }
};

// ---------- login gateway ----------
function loginView() {
  $('#app').innerHTML = `<div class="card login">
    <div class="login-head">
      <span class="um-pill">Universiti Malaya · Student & Staff Gateway</span>
      <h2>Sign in to UM Holistic Tracker</h2>
      <p class="muted">Sync your STARecs co-curricular merit and MAYA academic progress in one place.</p>
    </div>

    <div class="sso-group">
      <button type="button" class="sso-btn um-sso" data-sso="S001">
        <span class="sso-icon">UM</span>
        <span><strong>Continue with Siswamail</strong><small>s001@siswa.um.edu.my (Aisyah Rahman)</small></span>
      </button>
      <button type="button" class="sso-btn google-sso" data-sso="S002">
        <span class="sso-icon g">G</span>
        <span><strong>Continue with Google Workspace</strong><small>s002@siswa.um.edu.my (Daniel Lim)</small></span>
      </button>
    </div>

    <div class="divider"><span>or sign in with Portal ID</span></div>

    <form id="loginForm">
      <div class="chips muted">Quick fill:
        <button type="button" data-id="S001">S001 Student</button>
        <button type="button" data-id="S002">S002 Student</button>
        <button type="button" data-id="A001">A001 Admin</button>
      </div>
      <label>User ID<input id="uid" placeholder="e.g. S001 or A001" required></label>
      <label>Password<input id="pw" type="password" placeholder="Enter password" required></label>
      <button style="width:100%;margin-top:4px">Sign in</button>
    </form>
  </div>`;
}

// ---------- shell ----------
function show() {
  $('#top').hidden = !user;
  if (!user) return loginView();
  if (!lastSync) lastSync = nowTime();
  $('#who').textContent = user.name + ' · ' + user.role;
  if (user.role === 'ADMIN') return run(adminView);
  studentView();
}

function studentView() {
  const navItems = ['Overview', user.menu[0], user.menu[1], 'Profile & UM Sync'];
  $('#app').innerHTML = '<nav class="tabs">' + navItems.map((m, i) =>
    `<button data-act="tab" data-i="${i}" class="${i === tab ? 'on' : ''}">${esc(m)}</button>`).join('') +
    '</nav><div id="panel"></div>';
  if (tab === 0) overviewPanel();
  else if (tab === 1) meritPanel();
  else if (tab === 2) academicPanel();
  else profilePanel();
}

// ---------- Tab 0: Overview Dashboard ----------
function overviewPanel() {
  const meta = DEMO_ACCOUNTS[user.userId] || { faculty: 'Universiti Malaya', programme: 'Undergraduate Student', intake: '2026/2027' };
  $('#panel').innerHTML = `
  <section class="card hero-banner">
    <div>
      <span class="chip">Active Session · ${esc(meta.intake)}</span>
      <h2 style="font-size:21px;margin:8px 0 4px">Welcome back, ${esc(user.name)}</h2>
      <p class="muted" style="margin:0">${esc(meta.programme)} · ${esc(meta.faculty)}</p>
    </div>
    <div class="sync-pill">
      <span class="dot-live"></span> UM Portal Synced · <span id="syncStamp">${esc(lastSync)}</span>
    </div>
  </section>

  <div class="grid" id="ovStats">
    <section class="card"><p class="muted">Loading holistic overview…</p></section>
  </div>

  <div class="grid">
    <section class="card" id="ovRecent"></section>
    <section class="card" id="ovSemesters"></section>
  </div>`;
  run(refreshOverview);
}

async function refreshOverview() {
  const [m, c] = await Promise.all([get('/api/merit'), get('/api/cgpa')]);
  const pendingCount = m.entries.filter(e => e.status === 'PENDING').length;

  $('#ovStats').innerHTML = `
    <section class="card">
      <div class="row" style="justify-content:space-between">
        <h2>Holistic Merit Standing</h2>
        <button type="button" class="alt" data-act="tab" data-i="1">Manage Merit →</button>
      </div>
      <div class="big">${m.total} <span style="font-size:18px;font-weight:600;color:var(--muted)">/ ${m.goal} pts</span></div>
      <div class="bar"><i style="width:${m.progressPercent}%"></i></div>
      <p class="muted" style="margin-bottom:0">${m.pointsToGoal} pts remaining · ${pendingCount} pending review</p>
    </section>

    <section class="card">
      <div class="row" style="justify-content:space-between">
        <h2>Academic CGPA</h2>
        <button type="button" class="alt" data-act="tab" data-i="2">Open Grades →</button>
      </div>
      <div class="big">${fmt(c.cgpa)} <span style="font-size:18px;font-weight:600;color:var(--muted)">/ 4.00</span></div>
      <p class="muted" style="margin-top:16px;margin-bottom:0">${c.countedCredits} credit hours counted across ${c.semesters.length} semester(s)</p>
    </section>`;

  $('#ovRecent').innerHTML = `<h2>Recent Merit Submissions</h2>` + (m.entries.length
    ? `<table><tr><th>Activity</th><th>Pts</th><th>Status</th></tr>` +
      m.entries.slice(-3).reverse().map(e => `<tr>
        <td><strong>${esc(e.title)}</strong><div class="muted">${esc(e.date)} · ${esc(e.type)}</div></td>
        <td>${e.points}</td>
        <td><span class="badge b-${esc(e.status)}">${esc(e.status)}</span></td>
      </tr>`).join('') + `</table>`
    : `<p class="muted">No merit activities logged yet. Head to Koko & Holistic Merit to add one.</p>`);

  $('#ovSemesters').innerHTML = `<h2>Semester GPA Summary</h2>` + (c.semesters.length
    ? `<div class="cats">` + c.semesters.map(s => `<div>Semester ${s.semester}<b>${fmt(s.gpa)}</b></div>`).join('') + `</div>`
    : `<p class="muted">No graded semesters yet. Add your subjects in Academic & CGPA.</p>`);
}

// ---------- Tab 1: Student: Koko & Holistic Merit ----------
const X = {
  OFF: [['Role', ['Participant', 'AJK']], ['Level', ['Faculty', 'University', 'National']]],
  EXT: [['Hours', null], ['Organisation', null]],
  ACA: [['Type', ['DeansList', 'Competition']], ['Level', ['Faculty', 'University', 'National', 'International']]]
};

function setExtras() {
  const t = $('#type').value;
  $('#extras').innerHTML = X[t].map((f, i) => '<label>' + f[0] + (f[1]
    ? `<select id="x${i + 1}">${f[1].map(o => `<option>${o}</option>`).join('')}</select>`
    : `<input id="x${i + 1}" ${t === 'EXT' && i === 0 ? 'type="number" min="0.5" step="0.5"' : ''}>`) + '</label>').join('');
}

function meritPanel() {
  $('#panel').innerHTML = `
  <section class="card" id="sum"></section>
  <section class="card"><h2>Add a merit entry</h2>
    <label>Describe the activity (for AI)<textarea id="desc" placeholder="Volunteered at a food bank run by Rotaract Club, 6 hours on Saturday"></textarea></label>
    <div class="row"><button type="button" class="alt" data-act="classify">Classify with AI</button></div>
    <div id="aiOut" class="muted"></div><hr>
    <form id="addForm">
      <div class="grid">
        <label>Type<select id="type"><option value="OFF">Official UM Event</option><option value="EXT">External Community Event</option><option value="ACA">Academic Achievement</option></select></label>
        <label>Title<input id="title"></label>
        <label>Date<input id="date" type="date" value="${today()}" max="${today()}"></label>
        <span id="extras" class="grid" style="grid-column:1/-1"></span>
      </div>
      <button>Submit entry</button> <span id="formNote" class="ok"></span>
    </form></section>
  <section class="card"><h2>My entries</h2><div id="tbl"></div></section>
  <section class="card"><h2>AI Merit Advisor</h2>
    <button type="button" class="alt" data-act="advice">Get advice</button><div id="advOut"></div></section>`;
  setExtras();
  run(refreshMerit);
}

async function refreshMerit() {
  const d = await get('/api/merit');
  $('#sum').innerHTML = `<h2>Merit points</h2>
    <div class="big">${d.total} / ${d.goal}</div>
    <div class="bar"><i style="width:${d.progressPercent}%"></i></div>
    <p class="muted">${d.pointsToGoal} more points to reach the goal. Only APPROVED entries count.</p>
    <div class="cats">${d.pointsByCategory.map(c => `<div>${esc(c.label)}<b>${c.points}</b></div>`).join('')}</div>`;
  $('#tbl').innerHTML = d.entries.length ? `<table><tr><th>Date</th><th>Title</th><th>Type</th><th>Details</th><th>Points</th><th>Status</th><th></th></tr>` +
    d.entries.map(e => `<tr><td>${esc(e.date)}</td><td>${esc(e.title)}</td><td>${esc(e.type)}</td>
      <td class="muted">${esc(e.extra1)} · ${esc(e.extra2)}</td>
      <td${e.status === 'APPROVED' ? '' : ' class="muted"'}>${e.points}</td>
      <td><span class="badge b-${esc(e.status)}">${esc(e.status)}</span></td>
      <td>${e.status === 'PENDING' ? `<button class="red" data-act="del" data-id="${esc(e.id)}">Delete</button>` : ''}</td></tr>`).join('') + '</table>'
    : '<p class="muted">No entries yet.</p>';
}

// ---------- Tab 2: Student: Academic & CGPA (T08) ----------
const compRow = (n, w) => `<div class="comp row">
  <input class="cn" placeholder="Component (e.g. Final)" value="${esc(n)}">
  <input class="cw" type="number" min="1" step="1" placeholder="Weight" value="${esc(w)}">
  <button type="button" class="red" data-act="rmComp" title="Remove">✕</button></div>`;

function academicPanel() {
  $('#panel').innerHTML = `
  <section class="card" id="gpaBox"></section>
  <section class="card"><h2>Add a subject</h2>
    <form id="subjForm">
      <div class="grid">
        <label>Code<input id="sCode" placeholder="WIA1002"></label>
        <label>Name<input id="sName" placeholder="Data Structure"></label>
        <label>Credits<input id="sCredits" type="number" min="1" step="1" value="3"></label>
        <label>Semester<input id="sSem" type="number" min="1" step="1" value="1"></label>
      </div>
      <div class="muted">Carry-mark components (weights must add up to 100)</div>
      <div id="comps">${compRow('Final', 50)}${compRow('Midterm', 30)}${compRow('Quiz', 20)}</div>
      <div class="row"><button type="button" class="alt" data-act="addComp">+ Add component</button>
        <span id="wSum" class="wsum"></span></div>
      <p><button>Save subject</button> <span id="subjNote" class="ok"></span></p>
    </form></section>
  <section id="acList"></section>`;
  updateWeightSum();
  run(refreshAcademic);
}

function updateWeightSum() {
  const el = $('#wSum'); if (!el) return;
  const sum = [...document.querySelectorAll('#comps .cw')].reduce((a, i) => a + (parseInt(i.value, 10) || 0), 0);
  el.textContent = `weights = ${sum}/100`;
  el.className = 'wsum ' + (sum === 100 ? 'good' : 'bad');
}

const fmt = n => (n == null ? '–' : (+n).toFixed(2));

async function refreshAcademic() {
  const [c, s] = await Promise.all([get('/api/cgpa'), get('/api/subjects')]);
  $('#gpaBox').innerHTML = `<h2>CGPA</h2>
    <div class="big">${fmt(c.cgpa)}</div>
    <p class="muted">${c.countedCredits} credits counted. Only fully scored subjects count.</p>` +
    (c.semesters.length
      ? `<div class="cats">${c.semesters.map(x => `<div>Semester ${x.semester} GPA<b>${fmt(x.gpa)}</b></div>`).join('')}</div>`
      : '<p class="muted">No semesters yet. Add a subject below to get started.</p>');
  $('#acList').innerHTML = s.subjects.length
    ? s.subjects.map(b => `<div class="card subj"><div class="row" style="justify-content:space-between">
        <h2>${esc(b.code)} · ${esc(b.name)}</h2>
        <span class="muted">Sem ${b.semester} · ${b.credits} credits</span></div>
        <div class="row"><span class="big small">${fmt(b.total)}</span>
          <span class="chip">${esc(b.grade)}</span>
          <span class="muted">${esc(b.interpretation)} · ${b.gradePoints.toFixed(2)} pts</span>
          ${b.fullyScored ? '' : `<span class="badge b-PENDING">${b.scoredCount} of ${b.components.length} scored: not in GPA yet</span>`}</div>
        <table><tr><th>Component</th><th>Weight</th><th>Score (0 to weight)</th><th></th></tr>` +
        b.components.map((k, i) => `<tr><td>${esc(k.name)}</td><td>${k.weight}</td>
          <td><input id="sc-${esc(b.id)}-${i}" type="number" min="0" max="${k.weight}" step="0.5" value="${k.score == null ? '' : k.score}"></td>
          <td><button data-act="score" data-id="${esc(b.id)}" data-i="${i}" data-c="${esc(k.name)}">Save</button></td></tr>`).join('') +
        '</table></div>').join('')
    : '<div class="card"><p class="muted">No subjects yet. Add your first subject above.</p></div>';
}

// ---------- Tab 3: Profile & UM Database Sync ----------
function profilePanel() {
  const meta = DEMO_ACCOUNTS[user.userId] || { faculty: 'Universiti Malaya', programme: 'Undergraduate Student', intake: '2026/2027' };
  const email = user.userId.toLowerCase() + '@siswa.um.edu.my';
  $('#panel').innerHTML = `
  <section class="card">
    <h2>Student Identity & Siswamail</h2>
    <div class="grid">
      <div><label>Full Name</label><p style="margin-top:2px;font-weight:600">${esc(user.name)}</p></div>
      <div><label>Matric / Portal ID</label><p style="margin-top:2px;font-weight:600">${esc(user.userId)}</p></div>
      <div><label>Siswamail Address</label><p style="margin-top:2px;font-weight:600">${esc(email)}</p></div>
      <div><label>Faculty & Programme</label><p style="margin-top:2px;font-weight:600">${esc(meta.programme)} (${esc(meta.faculty)})</p></div>
    </div>
  </section>

  <section class="card">
    <div class="row" style="justify-content:space-between;margin-bottom:12px">
      <h2 style="margin:0">UM Institutional Database Connections</h2>
      <button type="button" class="alt" data-act="syncNow">Sync All Now</button>
    </div>
    <p class="muted">Local persistence backed by <code>users.txt</code>, <code>merit.txt</code>, and <code>subjects.txt</code> with UM portal schema alignment.</p>
    <table>
      <tr><th>Service</th><th>Scope</th><th>Status</th><th>Last Synced</th></tr>
      <tr><td><strong>Siswamail SSO Gateway</strong></td><td class="muted">@siswa.um.edu.my Identity</td><td><span class="badge b-APPROVED">CONNECTED</span></td><td class="syncTime">${esc(lastSync)}</td></tr>
      <tr><td><strong>STARecs Co-Curricular Sync</strong></td><td class="muted">Official & External Merit Points</td><td><span class="badge b-APPROVED">SYNCED</span></td><td class="syncTime">${esc(lastSync)}</td></tr>
      <tr><td><strong>MAYA Academic Portal</strong></td><td class="muted">Subject Carry-Marks & CGPA</td><td><span class="badge b-APPROVED">SYNCED</span></td><td class="syncTime">${esc(lastSync)}</td></tr>
    </table>
    <div id="syncNote" class="ok" style="margin-top:10px;margin-left:0"></div>
  </section>

  <section class="card">
    <h2>Holistic Record Export</h2>
    <p class="muted">Download a plain-text summary combining your approved merit points, CGPA, and subject grades.</p>
    <button type="button" data-act="exportSummary">Download Summary (.txt)</button>
  </section>`;
}

// ---------- Admin: review queue ----------
async function adminView() {
  const d = await get('/api/merit/pending');
  $('#app').innerHTML = `<section class="card"><h2>${esc(user.menu[0])}</h2>` + (d.entries.length ?
    `<table><tr><th>Student</th><th>Entry</th><th>Details</th><th>Points</th><th>Note</th><th></th></tr>` +
    d.entries.map(e => `<tr><td>${esc(e.studentName)}<div class="muted">${esc(e.studentId)}</div></td>
      <td>${esc(e.title)}<div class="muted">${esc(e.type)} · ${esc(e.date)}</div></td>
      <td class="muted">${esc(e.extra1)} · ${esc(e.extra2)}</td><td>${e.points}</td>
      <td><input id="n-${esc(e.id)}" placeholder="Optional note"></td>
      <td class="row"><button class="green" data-act="review" data-d="APPROVED" data-id="${esc(e.id)}">Approve</button>
      <button class="red" data-act="review" data-d="REJECTED" data-id="${esc(e.id)}">Reject</button></td></tr>`).join('') + '</table>'
    : '<p class="muted">No pending entries. All caught up!</p>') + '</section>';
}

// ---------- events (one delegated click handler + form submits) ----------
document.addEventListener('click', e => {
  const sso = e.target.closest('[data-sso]');
  if (sso) {
    const id = sso.dataset.sso;
    const pw = (DEMO_ACCOUNTS[id] && DEMO_ACCOUNTS[id].pw) || 'pass123';
    run(async () => {
      user = await post('/api/login', { userId: id, password: pw });
      sessionStorage.setItem('um', JSON.stringify(user));
      lastSync = nowTime(); tab = 0; show();
    });
    return;
  }

  const c = e.target.closest('[data-id],[data-act]');
  if (!c) return;
  if (c.closest('.chips')) {
    const id = c.dataset.id;
    $('#uid').value = id;
    if (DEMO_ACCOUNTS[id]) $('#pw').value = DEMO_ACCOUNTS[id].pw;
    $('#pw').focus();
    return;
  }
  const act = c.dataset.act, id = c.dataset.id;
  if (act === 'tab') { tab = +c.dataset.i; studentView(); }
  else if (act === 'syncNow') run(async () => {
    await Promise.all([get('/api/merit'), get('/api/cgpa')]);
    lastSync = nowTime();
    document.querySelectorAll('.syncTime').forEach(el => { el.textContent = lastSync; });
    $('#syncNote').textContent = 'Synced latest merit and academic records from server at ' + lastSync + '.';
  });
  else if (act === 'exportSummary') run(async () => {
    const [m, c, s] = await Promise.all([get('/api/merit'), get('/api/cgpa'), get('/api/subjects')]);
    const lines = [
      'UNIVERSITI MALAYA - HOLISTIC MERIT & ACADEMIC SUMMARY',
      'Student: ' + user.name + ' (' + user.userId + ')',
      'Generated: ' + new Date().toLocaleString(),
      '------------------------------------------------------------',
      'HOLISTIC MERIT: ' + m.total + ' / ' + m.goal + ' points (' + m.progressPercent + '%)',
      ...m.pointsByCategory.map(cat => '  - ' + cat.label + ': ' + cat.points + ' pts'),
      '',
      'ACADEMIC CGPA: ' + fmt(c.cgpa) + ' (' + c.countedCredits + ' credits counted)',
      ...s.subjects.map(sub => '  - ' + sub.code + ' ' + sub.name + ' (Sem ' + sub.semester + '): ' + fmt(sub.total) + ' [' + sub.grade + ']')
    ];
    const a = document.createElement('a');
    a.href = URL.createObjectURL(new Blob([lines.join('\n')], { type: 'text/plain' }));
    a.download = user.userId + '_UM_Holistic_Summary.txt';
    a.click();
  });
  else if (act === 'addComp') { $('#comps').insertAdjacentHTML('beforeend', compRow('', '')); updateWeightSum(); }
  else if (act === 'rmComp') { c.closest('.comp').remove(); updateWeightSum(); }
  else if (act === 'score') run(async () => {
    await post('/api/subjects/score', { userId: user.userId, subjectId: id, component: c.dataset.c,
      score: $('#sc-' + id + '-' + c.dataset.i).value });
    await refreshAcademic();
  });
  else if (act === 'classify') run(async () => {
    const d = await post('/api/ai/classify', { userId: user.userId, text: $('#desc').value });
    $('#type').value = d.entryType; setExtras();
    const lv = $('#x2');
    if (lv && lv.tagName === 'SELECT' && [...lv.options].some(o => o.value === d.level)) lv.value = d.level;
    if (!$('#title').value) $('#title').value = $('#desc').value.slice(0, 60);
    $('#aiOut').innerHTML = `<span class="chip">${esc(d.category)}</span> ${Math.round(d.confidence * 100)}% · ${esc(d.source)} — ${esc(d.reason)}` +
      (d.entryType === 'EXT' ? '<div>Please enter the hours below.</div>' : '') +
      (d.notice ? `<div class="warn">${esc(d.notice)}</div>` : '');
  });
  else if (act === 'advice') run(async () => {
    $('#advOut').innerHTML = '<p class="muted">Thinking…</p>';
    const d = await get('/api/ai/advice');
    $('#advOut').innerHTML = '<ol>' + d.suggestions.map(s => `<li>${esc(s)}</li>`).join('') + '</ol>' +
      `<p class="muted">Source: ${esc(d.source)}</p>` + (d.notice ? `<div class="warn">${esc(d.notice)}</div>` : '');
  }).then(() => { if ($('#advOut') && $('#advOut').textContent === 'Thinking…') $('#advOut').innerHTML = ''; });
  else if (act === 'del') { if (confirm('Delete this pending entry?')) run(async () => { await post('/api/merit/delete', { userId: user.userId, entryId: id }); await refreshMerit(); }); }
  else if (act === 'review') run(async () => {
    await post('/api/merit/review', { userId: user.userId, entryId: id, decision: c.dataset.d, note: $('#n-' + id).value });
    await adminView();
  });
});

document.addEventListener('submit', e => {
  e.preventDefault();
  if (e.target.id === 'loginForm') run(async () => {
    user = await post('/api/login', { userId: $('#uid').value, password: $('#pw').value });
    sessionStorage.setItem('um', JSON.stringify(user));
    lastSync = nowTime(); tab = 0; show();
  });
  if (e.target.id === 'subjForm') run(async () => {
    const comps = [...document.querySelectorAll('#comps .comp')]
      .map(r => r.querySelector('.cn').value + ':' + r.querySelector('.cw').value).join(';');
    await post('/api/subjects/add', { userId: user.userId, code: $('#sCode').value, name: $('#sName').value,
      credits: $('#sCredits').value, semester: $('#sSem').value, components: comps });
    $('#sCode').value = ''; $('#sName').value = ''; $('#subjNote').textContent = 'Subject saved. Enter scores below.';
    await refreshAcademic();
  });
  if (e.target.id === 'addForm') run(async () => {
    await post('/api/merit/add', { userId: user.userId, type: $('#type').value, title: $('#title').value,
      date: $('#date').value, extra1: $('#x1').value, extra2: $('#x2').value });
    $('#title').value = ''; $('#formNote').textContent = 'Submitted as PENDING.';
    await refreshMerit();
  });
});

document.addEventListener('change', e => { if (e.target.id === 'type') setExtras(); });
document.addEventListener('input', e => { if (e.target.classList.contains('cw')) updateWeightSum(); });

$('#logout').onclick = () => { user = null; sessionStorage.removeItem('um'); show(); };
try { user = JSON.parse(sessionStorage.getItem('um')); } catch (e) { user = null; }
show();
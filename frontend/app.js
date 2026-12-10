'use strict';
// Frontend sends fetch() requests to the existing Java HttpApiServer endpoints.
let user = null, tab = 0, lastSync = null;
let lang = localStorage.getItem('um_lang') || 'en';
let theme = localStorage.getItem('um_theme') || 'light';
let mini = localStorage.getItem('um_mini') === '1';
let adminAudit = [];
let adminFilter = { q: '', type: 'ALL' };

const $ = s => document.querySelector(s);
const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g,
  c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const today = () => new Date(Date.now() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 10);
const nowTime = () => new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });
const fmt = n => (n == null ? '–' : (+n).toFixed(2));

// ---------- Bilingual Dictionary (EN / BM) ----------
const I18N = {
  en: {
    portalSub: 'Holistic Student Portal',
    logout: 'Log out',
    prefLbl: 'Preferences',
    lblLang: 'Language',
    lblTheme: 'Appearance',
    nav: ['Dashboard', 'Koko & Holistic Merit', 'Academic & CGPA', 'AI Holistic Coach', 'Profile & UM Sync'],
    navSub: [
      'Unified overview of your co-curricular merit & academic standing',
      'Log campus activities, community service & track STARecs approval',
      'Manage semester courses, carry-mark components & live CGPA',
      'AI-powered activity classifier & personalized holistic advisor',
      'Siswamail identity, UM database sync status & transcript export'
    ],
    adminNav: ['HEP Approval Queue'],
    adminSub: 'Review, filter, and verify student co-curricular merit submissions',
    kpiMerit: 'Approved Merit',
    kpiCgpa: 'Current CGPA',
    kpiPending: 'Pending Review',
    kpiCredits: 'Counted Credits',
    quickActions: 'Quick Actions',
    actLogMerit: '+ Log Merit Activity',
    actAddSubj: '+ Add Subject',
    actAskAi: 'Ask AI Holistic Coach',
    chartTitle: 'Accumulated Merit Across Categories',
    pillarTitle: 'Holistic Pillar Breakdown (Uncapped Accumulated Points)',
    milestonesTitle: 'UM Holistic Milestones & Achievements',
    recentMerit: 'Recent Merit Submissions',
    semSummary: 'Semester GPA Summary'
  },
  bm: {
    portalSub: 'Portal Holistik Pelajar',
    logout: 'Log keluar',
    prefLbl: 'Tetapan',
    lblLang: 'Bahasa',
    lblTheme: 'Paparan',
    nav: ['Papan Pemuka', 'Koko & Merit Holistik', 'Akademik & PNGK', 'Jurulatih Holistik AI', 'Profil & Segerak UM'],
    navSub: [
      'Ringkasan bersepadu merit kokurikulum & pencapaian akademik anda',
      'Rekod aktiviti kampus, khidmat masyarakat & semak kelulusan STARecs',
      'Urus kursus semester, komponen markah berterusan & PNGK semasa',
      'Pengelas aktiviti pintar & penasihat merit holistik berkuasa AI',
      'Identiti Siswamail, status pangkalan data UM & muat turun transkrip'
    ],
    adminNav: ['Senarai Kelulusan HEP'],
    adminSub: 'Semak, tapis dan sahkan permohonan merit kokurikulum pelajar',
    kpiMerit: 'Merit Diluluskan',
    kpiCgpa: 'PNGK Semasa',
    kpiPending: 'Menunggu Semakan',
    kpiCredits: 'Kredit Dikira',
    quickActions: 'Tindakan Pantas',
    actLogMerit: '+ Rekod Aktiviti Merit',
    actAddSubj: '+ Tambah Subjek',
    actAskAi: 'Tanya Jurulatih AI',
    chartTitle: 'Merit Terkumpul Mengikut Kategori',
    pillarTitle: 'Pecahan Teras Holistik (Mata Terkumpul Tanpa Had)',
    milestonesTitle: 'Pencapaian & Lencana Holistik UM',
    recentMerit: 'Permohonan Merit Terkini',
    semSummary: 'Ringkasan PNG Semester'
  }
};
const t = k => (I18N[lang] && I18N[lang][k]) || I18N.en[k] || k;

function applyPrefs() {
  document.documentElement.setAttribute('data-theme', theme);
  localStorage.setItem('um_theme', theme);
  localStorage.setItem('um_lang', lang);
  localStorage.setItem('um_mini', mini ? '1' : '0');

  if ($('#sidebar')) {
    $('#sidebar').classList.toggle('mini', mini);
    $('#collapseBtn').textContent = mini ? '»' : '«';
  }
  if ($('#prefBtnLbl')) $('#prefBtnLbl').textContent = t('prefLbl');
  if ($('#lblLang')) $('#lblLang').textContent = t('lblLang');
  if ($('#lblTheme')) $('#lblTheme').textContent = t('lblTheme');
  if ($('#brandSub')) $('#brandSub').textContent = t('portalSub');
  if ($('#logout')) $('#logout').innerHTML = `<span>⎋</span> <span class="nav-lbl">${esc(t('logout'))}</span>`;

  document.querySelectorAll('[data-set-lang]').forEach(b => b.classList.toggle('active', b.dataset.setLang === lang));
  document.querySelectorAll('[data-set-theme]').forEach(b => b.classList.toggle('active', b.dataset.setTheme === theme));
}

function animatePanel(el) {
  if (!el) return;
  el.classList.remove('view-anim');
  void el.offsetWidth;
  el.classList.add('view-anim');
}

// ---------- Popup + Fetch Helpers ----------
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

const DEMO_ACCOUNTS = {
  S001: { pw: 'pass123', faculty: 'Faculty of Computer Science & IT (FSKTM)', programme: 'Bachelor of Computer Science (Software Engineering)', intake: '2026/2027' },
  S002: { pw: 'pass123', faculty: 'Faculty of Engineering', programme: 'Bachelor of Mechanical Engineering', intake: '2026/2027' },
  A001: { pw: 'admin123', faculty: 'Student Affairs Division (HEP)', programme: 'Co-Curricular & Merit Coordinator', intake: 'Staff' }
};

// ---------- Split-Screen Login Gateway (Clean, No Preferences Dropdown) ----------
function loginView() {
  $('#shell').hidden = true;
  $('#guestRoot').hidden = false;
  $('#guestRoot').innerHTML = `<div class="login-shell view-anim">
    <div class="login-left">
      <div style="margin-bottom:10px">
        <span class="chip">Universiti Malaya · HEP & Academic Gateway</span>
      </div>

      <h2 style="font-size:22px;margin-bottom:4px">Sign in to UM Holistic Portal</h2>
      <p class="muted" style="margin-top:0">Sync your STARecs co-curricular merit and MAYA academic standing in one workspace.</p>

      <div class="sso-group">
        <button type="button" class="sso-btn" data-sso="S001">
          <span class="sso-icon">UM</span>
          <span><strong>Continue with Siswamail</strong><small>s001@siswa.um.edu.my · Aisyah Rahman</small></span>
        </button>
        <button type="button" class="sso-btn" data-sso="S002">
          <span class="sso-icon g">G</span>
          <span><strong>Continue with Google Workspace</strong><small>s002@siswa.um.edu.my · Daniel Lim</small></span>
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
        <button style="width:100%;margin-top:4px">Sign In</button>
      </form>
    </div>

    <div class="login-right">
      <div>
        <div class="brand-crest" style="width:44px;height:44px;font-size:16px">UM</div>
        <h3>Universiti Malaya Holistic Merit & CGPA Tracker</h3>
        <p>Empowering students to balance academic excellence with campus leadership, volunteering, and competitions.</p>
      </div>
      <div class="login-stat-box">
        <small style="color:var(--gold);font-weight:700;letter-spacing:.05em">INTEGRATED MODULES</small>
        <p style="margin:6px 0 0;font-size:12.5px">✓ STARecs Co-Curricular Merit Tracking<br>✓ MAYA Carry-Mark & CGPA Calculator<br>✓ AI Activity Classifier & Holistic Advisor</p>
      </div>
    </div>
  </div>`;
}

// ---------- Workspace Shell ----------
function show() {
  applyPrefs();
  if (!user) return loginView();
  $('#guestRoot').hidden = true;
  $('#shell').hidden = false;
  if (!lastSync) lastSync = nowTime();
  $('#whoName').textContent = user.name;
  $('#whoRole').textContent = user.role + ' · ' + user.userId;
  $('#avatarInit').textContent = (user.name || 'U').charAt(0).toUpperCase();

  if (user.role === 'ADMIN') {
    $('#sideNav').innerHTML = `<button class="on"><span class="nav-ico">✓</span><span class="nav-lbl">${esc(t('adminNav')[0])}</span></button>`;
    $('#pageTitle').textContent = t('adminNav')[0];
    $('#pageSub').textContent = t('adminSub');
    return run(adminView);
  }
  studentView();
}

function studentView() {
  const icons = ['⊞', '★', '🎓', '✦', '👤'];
  const labels = t('nav');
  $('#sideNav').innerHTML = labels.map((label, i) =>
    `<button data-act="tab" data-i="${i}" title="${esc(label)}" class="${i === tab ? 'on' : ''}"><span class="nav-ico">${icons[i]}</span><span class="nav-lbl">${esc(label)}</span></button>`
  ).join('');
  $('#pageTitle').textContent = labels[tab];
  $('#pageSub').textContent = t('navSub')[tab];
  animatePanel($('#app'));

  if (tab === 0) dashboardPanel();
  else if (tab === 1) meritPanel();
  else if (tab === 2) academicPanel();
  else if (tab === 3) aiCoachPanel();
  else profilePanel();
}

// ---------- Bar Graph SVG Chart (Y = Accumulated Merit, X = Category Breakdown) ----------
function renderMeritBarChart(categories) {
  const W = 720, H = 225, padL = 54, padR = 30, padT = 28, padB = 42;
  const plotW = W - padL - padR, plotH = H - padT - padB;
  const vals = categories.map(c => c.points);
  const rawMax = Math.max(...vals, 10);
  const maxVal = Math.ceil(rawMax / 5) * 5;
  const baseY = padT + plotH;

  const gridLines = [0, 0.25, 0.5, 0.75, 1].map(f => {
    const y = baseY - f * plotH;
    const val = Math.round(f * maxVal);
    return `<line x1="${padL}" y1="${y}" x2="${W - padR}" y2="${y}" stroke="var(--border)" ${f === 0 ? '' : 'stroke-dasharray="4 4"'}/>
            <text x="${padL - 10}" y="${y + 4}" text-anchor="end" fill="var(--muted)" font-size="11" font-weight="600">${val} pts</text>`;
  }).join('');

  const slotW = plotW / categories.length;
  const barW = Math.min(84, slotW * 0.44);

  const bars = categories.map((c, i) => {
    const cx = padL + slotW * i + slotW / 2;
    const barH = Math.max(4, (c.points / maxVal) * plotH);
    const x = cx - barW / 2;
    const y = baseY - barH;
    return `
      <rect x="${x}" y="${y}" width="${barW}" height="${barH}" rx="8" fill="url(#umBarGrad)"/>
      <text x="${cx}" y="${y - 8}" text-anchor="middle" fill="var(--text)" font-size="12.5" font-weight="800">${c.points} pts</text>
      <text x="${cx}" y="${baseY + 22}" text-anchor="middle" fill="var(--muted)" font-size="11.5" font-weight="600">${esc(c.label)}</text>
    `;
  }).join('');

  return `<div class="chart-box">
    <svg class="chart-svg" viewBox="0 0 ${W} ${H}" preserveAspectRatio="none">
      <defs>
        <linearGradient id="umBarGrad" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="#c9a227"/>
          <stop offset="100%" stop-color="#0c2340"/>
        </linearGradient>
      </defs>
      ${gridLines}
      ${bars}
    </svg>
  </div>`;
}

// ---------- Tab 0: Unified Command Dashboard ----------
function dashboardPanel() {
  $('#app').innerHTML = `
  <div class="kpi-grid" id="kpiRow">
    <div class="kpi"><div class="kpi-label">${t('kpiMerit')}</div><div class="kpi-val">…</div></div>
    <div class="kpi"><div class="kpi-label">${t('kpiCgpa')}</div><div class="kpi-val">…</div></div>
    <div class="kpi"><div class="kpi-label">${t('kpiPending')}</div><div class="kpi-val">…</div></div>
    <div class="kpi"><div class="kpi-label">${t('kpiCredits')}</div><div class="kpi-val">…</div></div>
  </div>

  <section class="card">
    <div class="row" style="justify-content:space-between;margin-bottom:10px">
      <h2 style="margin:0">${t('quickActions')}</h2>
      <span class="sync-pill"><span class="dot-live"></span> UM Portal Synced · ${esc(lastSync)}</span>
    </div>
    <div class="row">
      <button type="button" data-act="tab" data-i="1">${t('actLogMerit')}</button>
      <button type="button" class="alt" data-act="tab" data-i="2">${t('actAddSubj')}</button>
      <button type="button" class="alt" data-act="tab" data-i="3">${t('actAskAi')}</button>
    </div>
  </section>

  <section class="card" id="chartCard"></section>
  <section class="card" id="pillarBox"></section>
  <section class="card" id="milestoneBox"></section>

  <div class="grid">
    <section class="card" id="ovRecent"></section>
    <section class="card" id="ovSemesters"></section>
  </div>`;
  run(refreshDashboard);
}

async function refreshDashboard() {
  const [m, c, s] = await Promise.all([get('/api/merit'), get('/api/cgpa'), get('/api/subjects')]);
  const pendingCount = m.entries.filter(e => e.status === 'PENDING').length;

  $('#kpiRow').innerHTML = `
    <div class="kpi"><div class="kpi-label">${t('kpiMerit')}</div><div class="kpi-val">${m.total} <span style="font-size:15px;font-weight:600;color:var(--muted)">pts</span></div><div class="kpi-sub">Benchmark: ${m.goal} pts (${m.progressPercent}%)</div></div>
    <div class="kpi"><div class="kpi-label">${t('kpiCgpa')}</div><div class="kpi-val">${fmt(c.cgpa)}</div><div class="kpi-sub">${s.subjects.length} subject(s) enrolled</div></div>
    <div class="kpi"><div class="kpi-label">${t('kpiPending')}</div><div class="kpi-val">${pendingCount}</div><div class="kpi-sub">Awaiting HEP / AJK review</div></div>
    <div class="kpi"><div class="kpi-label">${t('kpiCredits')}</div><div class="kpi-val">${c.countedCredits}</div><div class="kpi-sub">${c.semesters.length} graded semester(s)</div></div>`;

  // Bar Graph (Y = Accumulated Merit, X = Category Breakdown)
  $('#chartCard').innerHTML = `
    <div class="row" style="justify-content:space-between">
      <h2>${t('chartTitle')}</h2>
      <span class="chip">Total Approved: ${m.total} pts</span>
    </div>
    ${renderMeritBarChart(m.pointsByCategory)}`;

  // Uncapped Holistic Pillar Balance
  const topCat = Math.max(...m.pointsByCategory.map(x => x.points), 1);
  $('#pillarBox').innerHTML = `<h2>${t('pillarTitle')}</h2>` +
    m.pointsByCategory.map(cat => {
      const pct = Math.round((cat.points / topCat) * 100);
      return `<div style="margin-bottom:12px">
        <div class="row" style="justify-content:space-between;font-size:13px">
          <strong>${esc(cat.label)}</strong>
          <strong>${cat.points} pts</strong>
        </div>
        <div class="bar" style="margin:6px 0 0"><i style="width:${pct}%"></i></div>
      </div>`;
    }).join('');

  // Unlockable UM Holistic Milestones
  const hasApproved = m.entries.some(e => e.status === 'APPROVED');
  const isDeans = c.cgpa != null && c.cgpa >= 3.70;
  const isBalanced = m.pointsByCategory.every(cat => cat.points > 0);
  const isGoalDone = m.total >= m.goal;
  const badges = [
    { icon: '🌱', title: 'First Campus Step', desc: 'Earn your first approved merit entry', ok: hasApproved },
    { icon: '🎓', title: "Dean's List Contender", desc: 'Maintain CGPA 3.70 or higher', ok: isDeans },
    { icon: '⚖️', title: 'Balanced All-Rounder', desc: 'Score points in all 3 UM merit pillars', ok: isBalanced },
    { icon: '🏆', title: '50-Point Holistic Scholar', desc: 'Reach the 50-point holistic merit benchmark', ok: isGoalDone }
  ];
  $('#milestoneBox').innerHTML = `<h2>${t('milestonesTitle')}</h2><div class="badge-grid">` +
    badges.map(b => `<div class="milestone ${b.ok ? 'unlocked' : ''}">
      <div class="row" style="justify-content:space-between"><span>${b.icon}</span><span class="badge ${b.ok ? 'b-APPROVED' : 'b-PENDING'}">${b.ok ? 'UNLOCKED' : 'LOCKED'}</span></div>
      <strong>${esc(b.title)}</strong><small>${esc(b.desc)}</small>
    </div>`).join('') + `</div>`;

  $('#ovRecent').innerHTML = `<h2>${t('recentMerit')}</h2>` + (m.entries.length
    ? `<table><tr><th>Activity</th><th>Pts</th><th>Status</th></tr>` +
      m.entries.slice(-3).reverse().map(e => `<tr>
        <td><strong>${esc(e.title)}</strong><div class="muted">${esc(e.date)} · ${esc(e.type)}</div></td>
        <td>${e.points}</td>
        <td><span class="badge b-${esc(e.status)}">${esc(e.status)}</span></td>
      </tr>`).join('') + `</table>`
    : `<p class="muted">No merit entries yet.</p>`);

  $('#ovSemesters').innerHTML = `<h2>${t('semSummary')}</h2>` + (c.semesters.length
    ? `<div class="cats">` + c.semesters.map(x => `<div>Semester ${x.semester}<b>${fmt(x.gpa)}</b></div>`).join('') + `</div>`
    : `<p class="muted">No graded semesters yet.</p>`);
}

// ---------- Tab 1: Koko & Holistic Merit ----------
const X = {
  OFF: [['Role', ['Participant', 'AJK']], ['Level', ['Faculty', 'University', 'National']]],
  EXT: [['Hours', null], ['Organisation', null]],
  ACA: [['Type', ['DeansList', 'Competition']], ['Level', ['Faculty', 'University', 'National', 'International']]]
};

function setExtras() {
  const tp = $('#type').value;
  $('#extras').innerHTML = X[tp].map((f, i) => '<label>' + f[0] + (f[1]
    ? `<select id="x${i + 1}">${f[1].map(o => `<option>${o}</option>`).join('')}</select>`
    : `<input id="x${i + 1}" ${tp === 'EXT' && i === 0 ? 'type="number" min="0.5" step="0.5"' : ''}>`) + '</label>').join('');
}

function meritPanel() {
  $('#app').innerHTML = `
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
  <section class="card"><h2>My entries</h2><div id="tbl"></div></section>`;
  setExtras();
  run(refreshMerit);
}

async function refreshMerit() {
  const d = await get('/api/merit');
  $('#sum').innerHTML = `<h2>Merit points</h2>
    <div class="big">${d.total} <span style="font-size:18px;font-weight:600;color:var(--muted)">pts accumulated (Benchmark: ${d.goal})</span></div>
    <div class="bar"><i style="width:${d.progressPercent}%"></i></div>
    <p class="muted">Only APPROVED entries count. There is no upper cap on merit points you can earn.</p>
    <div class="cats">${d.pointsByCategory.map(c => `<div>${esc(c.label)}<b>${c.points}</b></div>`).join('')}</div>`;
  $('#tbl').innerHTML = d.entries.length ? `<table><tr><th>Date</th><th>Title</th><th>Type</th><th>Details</th><th>Points</th><th>Status</th><th></th></tr>` +
    d.entries.map(e => `<tr><td>${esc(e.date)}</td><td>${esc(e.title)}</td><td>${esc(e.type)}</td>
      <td class="muted">${esc(e.extra1)} · ${esc(e.extra2)}</td>
      <td${e.status === 'APPROVED' ? '' : ' class="muted"'}>${e.points}</td>
      <td><span class="badge b-${esc(e.status)}">${esc(e.status)}</span></td>
      <td>${e.status === 'PENDING' ? `<button class="red" data-act="del" data-id="${esc(e.id)}">Delete</button>` : ''}</td></tr>`).join('') + '</table>'
    : '<p class="muted">No entries yet.</p>';
}

// ---------- Tab 2: Academic & CGPA (T08) ----------
const compRow = (n, w) => `<div class="comp row">
  <input class="cn" placeholder="Component (e.g. Final)" value="${esc(n)}">
  <input class="cw" type="number" min="1" step="1" placeholder="Weight" value="${esc(w)}">
  <button type="button" class="red" data-act="rmComp" title="Remove">✕</button></div>`;

function academicPanel() {
  $('#app').innerHTML = `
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

// ---------- Tab 3: AI Holistic Coach ----------
function aiCoachPanel() {
  $('#app').innerHTML = `
  <div class="insight-hero">
    <small>✦ Personal Holistic Merit Insight</small>
    <p id="heroAdviceText">Analyzing your STARecs merit balance and MAYA academic standing…</p>
  </div>

  <div class="kpi-grid" id="aiKpis"></div>

  <section class="card">
    <h2>Actionable AI Recommendations</h2>
    <div class="row" style="margin-bottom:10px">
      <button type="button" data-act="advice">Refresh AI Strategy</button>
    </div>
    <div id="advOut"></div>
  </section>`;
  run(refreshAiCoach);
}

async function refreshAiCoach() {
  const [m, c, adv] = await Promise.all([get('/api/merit'), get('/api/cgpa'), get('/api/ai/advice')]);
  const sortedCats = [...m.pointsByCategory].sort((a, b) => a.points - b.points);
  const weakest = sortedCats[0] ? sortedCats[0].label : 'External Community Event';

  $('#heroAdviceText').textContent = adv.suggestions[0] || 'Keep balancing your campus leadership and academic coursework to grow your holistic portfolio.';
  $('#aiKpis').innerHTML = `
    <div class="kpi"><div class="kpi-label">Accumulated Merit</div><div class="kpi-val">${m.total} pts</div><div class="kpi-sub">Benchmark: ${m.goal} pts</div></div>
    <div class="kpi"><div class="kpi-label">To Benchmark</div><div class="kpi-val">${m.pointsToGoal} pts</div><div class="kpi-sub">Uncapped beyond ${m.goal} pts</div></div>
    <div class="kpi"><div class="kpi-label">Focus Pillar</div><div class="kpi-val" style="font-size:17px;margin-top:10px">${esc(weakest)}</div><div class="kpi-sub">Lowest category score</div></div>
    <div class="kpi"><div class="kpi-label">Academic Standing</div><div class="kpi-val">${fmt(c.cgpa)}</div><div class="kpi-sub">Current CGPA</div></div>`;
  $('#advOut').innerHTML = '<ol>' + adv.suggestions.map(s => `<li>${esc(s)}</li>`).join('') + '</ol>' +
    `<p class="muted" style="margin-bottom:0">Engine: ${esc(adv.source)}</p>` + (adv.notice ? `<div class="warn">${esc(adv.notice)}</div>` : '');
}

// ---------- Tab 4: Profile & UM Database Sync ----------
function profilePanel() {
  const meta = DEMO_ACCOUNTS[user.userId] || { faculty: 'Universiti Malaya', programme: 'Undergraduate Student', intake: '2026/2027' };
  const email = user.userId.toLowerCase() + '@siswa.um.edu.my';
  $('#app').innerHTML = `
  <section class="card">
    <h2>Student Identity & Siswamail</h2>
    <div class="grid">
      <div><label>Full Name</label><p style="margin-top:2px;font-weight:700">${esc(user.name)}</p></div>
      <div><label>Matric / Portal ID</label><p style="margin-top:2px;font-weight:700">${esc(user.userId)}</p></div>
      <div><label>Siswamail Address</label><p style="margin-top:2px;font-weight:700">${esc(email)}</p></div>
      <div><label>Faculty & Programme</label><p style="margin-top:2px;font-weight:700">${esc(meta.programme)} (${esc(meta.faculty)})</p></div>
    </div>
  </section>

  <section class="card">
    <div class="row" style="justify-content:space-between;margin-bottom:12px">
      <h2 style="margin:0">UM Institutional Database Connections</h2>
      <button type="button" class="alt" data-act="syncNow">Sync All Now</button>
    </div>
    <p class="muted">Backed by zero-dependency flat-file persistence (<code>users.txt</code>, <code>merit.txt</code>, <code>subjects.txt</code>) aligned with UM portal schemas.</p>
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
    <p class="muted">Download an official plain-text summary combining your approved merit points, CGPA, and subject grades.</p>
    <button type="button" data-act="exportSummary">Download Summary (.txt)</button>
  </section>`;
}

// ---------- Upgraded Admin Command Center ----------
async function adminView() {
  animatePanel($('#app'));
  const d = await get('/api/merit/pending');
  const all = d.entries;
  const totalPts = all.reduce((sum, e) => sum + e.points, 0);
  const offCount = all.filter(e => e.type.includes('Official')).length;
  const extCount = all.filter(e => e.type.includes('External')).length;
  const acaCount = all.filter(e => e.type.includes('Academic')).length;

  const filtered = all.filter(e => {
    const matchType = adminFilter.type === 'ALL' || e.type === adminFilter.type;
    const hay = (e.studentName + ' ' + e.studentId + ' ' + e.title + ' ' + e.extra2).toLowerCase();
    const matchQ = !adminFilter.q || hay.includes(adminFilter.q.toLowerCase());
    return matchType && matchQ;
  });

  $('#app').innerHTML = `
  <div class="kpi-grid">
    <div class="kpi"><div class="kpi-label">Pending Queue</div><div class="kpi-val">${all.length}</div><div class="kpi-sub">Submissions awaiting action</div></div>
    <div class="kpi"><div class="kpi-label">Points in Queue</div><div class="kpi-val">${totalPts} pts</div><div class="kpi-sub">Unverified merit value</div></div>
    <div class="kpi"><div class="kpi-label">Category Split</div><div class="kpi-val" style="font-size:17px;margin-top:10px">${offCount} OFF · ${extCount} EXT · ${acaCount} ACA</div><div class="kpi-sub">By merit classification</div></div>
    <div class="kpi"><div class="kpi-label">Reviewed This Session</div><div class="kpi-val">${adminAudit.length}</div><div class="kpi-sub">Logged in session audit</div></div>
  </div>

  <section class="card">
    <div class="row" style="justify-content:space-between;margin-bottom:14px">
      <h2 style="margin:0">Student Submissions Awaiting Verification</h2>
      <div class="row">
        <input id="admSearch" style="width:210px;margin-top:0" placeholder="Search student or title…" value="${esc(adminFilter.q)}">
        <select id="admType" style="width:190px;margin-top:0">
          <option value="ALL" ${adminFilter.type === 'ALL' ? 'selected' : ''}>All Categories</option>
          <option value="Official UM Event" ${adminFilter.type === 'Official UM Event' ? 'selected' : ''}>Official UM Event</option>
          <option value="External Community Event" ${adminFilter.type === 'External Community Event' ? 'selected' : ''}>External Community</option>
          <option value="Academic Achievement" ${adminFilter.type === 'Academic Achievement' ? 'selected' : ''}>Academic Achievement</option>
        </select>
      </div>
    </div>

    ${filtered.length ? `<table><tr><th>Student</th><th>Activity</th><th>Details</th><th>Pts</th><th>Reviewer Note & Quick Fill</th><th>Decision</th></tr>` +
      filtered.map(e => `<tr>
        <td><strong>${esc(e.studentName)}</strong><div class="muted">${esc(e.studentId)}</div></td>
        <td><strong>${esc(e.title)}</strong><div class="muted">${esc(e.type)} · ${esc(e.date)}</div></td>
        <td class="muted">${esc(e.extra1)} · ${esc(e.extra2)}</td>
        <td><span class="chip">${e.points} pts</span></td>
        <td>
          <input id="n-${esc(e.id)}" placeholder="Optional reviewer note">
          <div class="row" style="margin-top:5px;gap:4px">
            <button type="button" class="ctrl-pill" style="padding:2px 8px;font-size:11px" data-act="quickNote" data-id="${esc(e.id)}" data-note="Verified with organiser">✓ Verified</button>
            <button type="button" class="ctrl-pill" style="padding:2px 8px;font-size:11px" data-act="quickNote" data-id="${esc(e.id)}" data-note="Incomplete activity details">! Incomplete</button>
          </div>
        </td>
        <td class="row">
          <button class="green" data-act="review" data-d="APPROVED" data-id="${esc(e.id)}" data-title="${esc(e.title)}" data-stu="${esc(e.studentName)}">Approve</button>
          <button class="red" data-act="review" data-d="REJECTED" data-id="${esc(e.id)}" data-title="${esc(e.title)}" data-stu="${esc(e.studentName)}">Reject</button>
        </td>
      </tr>`).join('') + `</table>`
    : `<p class="muted">No pending submissions match your filter. Everything is up to date!</p>`}
  </section>

  <section class="card">
    <h2>Session Verification Audit Log</h2>
    ${adminAudit.length ? `<table><tr><th>Time</th><th>Student</th><th>Activity</th><th>Decision</th><th>Note</th></tr>` +
      adminAudit.map(a => `<tr>
        <td class="muted">${esc(a.time)}</td>
        <td>${esc(a.student)}</td>
        <td>${esc(a.title)}</td>
        <td><span class="badge b-${esc(a.decision)}">${esc(a.decision)}</span></td>
        <td class="muted">${esc(a.note || '—')}</td>
      </tr>`).join('') + `</table>`
    : `<p class="muted">Approvals and rejections performed during this login session will appear here.</p>`}
  </section>`;
}

// ---------- Global Event Delegation ----------
document.addEventListener('click', e => {
  if (!e.target.closest('.pref-wrap')) {
    if ($('#prefMenu')) $('#prefMenu').hidden = true;
  }

  const langBtn = e.target.closest('[data-set-lang]');
  if (langBtn) { lang = langBtn.dataset.setLang; show(); return; }

  const themeBtn = e.target.closest('[data-set-theme]');
  if (themeBtn) { theme = themeBtn.dataset.setTheme; show(); return; }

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
  else if (act === 'quickNote') { $('#n-' + id).value = c.dataset.note; }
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
      'HOLISTIC MERIT: ' + m.total + ' pts accumulated (Benchmark: ' + m.goal + ' pts)',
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
  else if (act === 'advice') run(refreshAiCoach);
  else if (act === 'del') { if (confirm('Delete this pending entry?')) run(async () => { await post('/api/merit/delete', { userId: user.userId, entryId: id }); await refreshMerit(); }); }
  else if (act === 'review') run(async () => {
    const note = $('#n-' + id).value;
    await post('/api/merit/review', { userId: user.userId, entryId: id, decision: c.dataset.d, note });
    adminAudit.unshift({ time: nowTime(), student: c.dataset.stu, title: c.dataset.title, decision: c.dataset.d, note });
    await adminView();
  });
});

$('#prefToggle').onclick = () => { $('#prefMenu').hidden = !$('#prefMenu').hidden; };
$('#collapseBtn').onclick = () => { mini = !mini; applyPrefs(); };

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

document.addEventListener('change', e => {
  if (e.target.id === 'type') setExtras();
  if (e.target.id === 'admType') { adminFilter.type = e.target.value; run(adminView); }
});
document.addEventListener('input', e => {
  if (e.target.classList.contains('cw')) updateWeightSum();
  if (e.target.id === 'admSearch') { adminFilter.q = e.target.value; run(adminView); }
});

$('#logout').onclick = () => { user = null; adminAudit = []; sessionStorage.removeItem('um'); show(); };
try { user = JSON.parse(sessionStorage.getItem('um')); } catch (e) { user = null; }
show();
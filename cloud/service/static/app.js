// CrashReplay Cloud dashboard. Plain JS: one page, four tabs.
let PASS = localStorage.getItem("crPass") || "";
let CONFIG = {};
let current = null;
const charts = [];
const chatHistory = [];

const $ = (s) => document.querySelector(s);
const esc = (s) => String(s ?? "").replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
const fmt = (v, d = 1) => (v === null || v === undefined ? "–" : Number(v).toFixed(d));

async function api(path, opts = {}) {
  opts.headers = { ...(opts.headers || {}), "x-passcode": PASS };
  const r = await fetch(path, opts);
  if (r.status === 401) { showGate(); throw new Error("Passcode required."); }
  const body = await r.json().catch(() => ({}));
  if (!r.ok) throw new Error(body.detail || `Request failed (${r.status})`);
  return body;
}

function showGate() { $("#gate").hidden = false; }
$("#gateForm").addEventListener("submit", (e) => {
  e.preventDefault();
  PASS = $("#pass").value;
  try { localStorage.setItem("crPass", PASS); } catch (_) {}
  $("#gate").hidden = true;
  loadList();
});

// ------------------------------------------------------------------ tabs
document.querySelectorAll("nav button").forEach((b) =>
  b.addEventListener("click", () => {
    document.querySelectorAll("nav button").forEach((x) => x.classList.toggle("on", x === b));
    document.querySelectorAll(".tab").forEach((t) => t.classList.toggle("on", t.id === b.dataset.tab));
    if (b.dataset.tab === "fleet") loadFleet();
    if (b.dataset.tab === "map") loadMap();
    if (b.dataset.tab === "copilot") loadChatIncidents();
  }),
);

// --------------------------------------------------------------- incidents
async function loadList(selectId) {
  // Simulated demo records still feed fleet coaching and the map (labelled there), not this list.
  const items = (await api("/api/incidents")).filter((d) => !d.simulated);
  $("#list").innerHTML = items.length
    ? items.map((d) => `<li data-id="${d.id}" class="${current && current.id === d.id ? "on" : ""}">
        <span class="tag ${d.kind}">${d.kind === "crash" ? "Crash" : "Ride"}</span>${d.simulated ? `<span class="tag UNCLEAR">Simulated</span>` : ""}<b>${esc(d.rider)}</b>
        <small>${new Date(d.uploadedAt * 1000).toLocaleString()} · ${d.kind === "crash" ? `${fmt(d.impact?.peakG)} g, ${esc(d.impact?.zone || "")}` : `score ${d.review?.score ?? "–"}`}</small></li>`).join("")
    : `<li class="muted">No shared records yet.</li>`;
  document.querySelectorAll("#list li[data-id]").forEach((li) => li.addEventListener("click", () => openIncident(li.dataset.id)));
  if (selectId) openIncident(selectId);
}

$("#upload").addEventListener("submit", async (e) => {
  e.preventDefault();
  const btn = e.target.querySelector("button");
  btn.disabled = true;
  $("#uploadMsg").textContent = "Running the crash engine…";
  try {
    const doc = await api("/api/upload", { method: "POST", body: new FormData(e.target) });
    $("#uploadMsg").textContent = doc.kind === "crash" ? "Crash found and reconstructed." : "No crash in this trace: saved as a ride.";
    e.target.reset();
    await loadList(doc.id);
  } catch (err) { $("#uploadMsg").textContent = err.message; }
  btn.disabled = false;
});

async function openIncident(id) {
  document.querySelectorAll("#list li").forEach((li) => li.classList.toggle("on", li.dataset.id === id));
  $("#detail").innerHTML = `<p class="muted empty">Loading…</p>`;
  current = await api(`/api/incidents/${id}`);
  renderDetail();
}

function renderDetail() {
  const d = current, a = d.analysis, t = a.timeline, imp = t.impact;
  charts.splice(0).forEach((c) => c.destroy());
  const speedBefore = (t.speedSeriesKmh || []).filter((p) => p.tMs >= -1500 && p.tMs <= -200).pop();
  const kpis = d.kind === "crash"
    ? [["Impact side", imp?.zone], ["Peak force", `${fmt(imp?.peakG)} g`], ["Speed before impact", speedBefore ? `${fmt(speedBefore.v)} km/h` : "–"],
       ["Confidence", imp?.confidence], ["Events", t.events.length], ["Speed source", t.gpsAvailable ? "GPS" : "Motion sensors"]]
    : [["Smooth-riding score", d.review?.score], ["Distance", `${fmt(d.review?.distanceKm, 2)} km`], ["Top speed", `${fmt(d.review?.topSpeedKmh)} km/h`],
       ["Hard brakes", d.review?.hardBrakes], ["Swerves", d.review?.swerves], ["Speed source", t.gpsAvailable ? "GPS" : "Motion sensors"]];

  $("#detail").innerHTML = `
    <div class="row" style="justify-content:space-between;align-items:center">
      <div><span class="tag ${d.kind}">${d.kind === "crash" ? "Crash" : "Ride"}</span>${d.simulated ? `<span class="tag UNCLEAR">Simulated demo data</span>` : ""}${d.source === "app" ? `<span class="tag ride">Sent from the app</span>` : ""}<b style="font-size:18px">${esc(d.rider)}</b>
      <div class="note">${new Date(d.uploadedAt * 1000).toLocaleString()} · ${esc(d.fileName || "")}${d.preset ? ` · detector preset ${d.preset}` : ""}</div></div>
      ${PASS ? `<button class="ghost" id="del">Delete record</button>` : ""}
    </div>
    <div class="kpis">${kpis.map(([k, v]) => `<div class="kpi"><small>${k}</small><b>${esc(v ?? "–")}</b></div>`).join("")}</div>
    <div class="charts"><div class="chartbox"><canvas id="cSpeed"></canvas></div><div class="chartbox"><canvas id="cG"></canvas></div></div>

    <h3>What the sensors recorded</h3>
    <table><thead><tr><th>Time</th><th>Event</th><th>Detail</th><th>Confidence</th></tr></thead><tbody>
    ${t.events.map((e) => `<tr><td class="num">${(e.tMs / 1000).toFixed(1)} s</td><td>${esc(e.type.replace(/_/g, " ").toLowerCase())}</td>
      <td class="num">${e.peakG != null ? fmt(e.peakG, 2) + " g " : ""}${e.yawRateDps != null ? fmt(e.yawRateDps, 0) + " °/s " : ""}${e.speedKmh != null ? fmt(e.speedKmh) + " km/h" : ""}</td>
      <td>${esc(e.confidence)}</td></tr>`).join("") || `<tr><td colspan="4" class="muted">No events.</td></tr>`}
    </tbody></table>
    ${t.notes?.length ? `<p class="note">${t.notes.map(esc).join(" ")}</p>` : ""}

    ${d.kind === "ride" && a.review?.tips?.length ? `<h3>Coaching from this ride</h3>${a.review.tips.map((x) => `<div class="box"><b>${esc(x.title)}</b><div class="note">${esc(x.advice)}</div></div>`).join("")}` : ""}

    ${a.path?.length ? `<h3>Replay</h3>
    <div class="replay">
      <canvas id="rp" width="900" height="420"></canvas>
      ${d.video ? `<video id="rv" preload="auto" muted playsinline src="/api/incidents/${d.id}/video-file?p=${encodeURIComponent(PASS)}"></video>` : ""}
    </div>
    <div class="row" style="align-items:center;margin-top:8px">
      <button class="primary" id="rpPlay">Play</button>
      <input type="range" id="rpScrub" min="${a.path[0].tMs}" max="${a.path[a.path.length - 1].tMs}" value="${a.path[0].tMs}" style="flex:1">
      <b id="rpLabel" class="num" style="min-width:210px;text-align:right"></b>
    </div>
    <p class="note">${d.video ? (d.videoOffsetMs != null ? "Dashcam video plays in step with the replay (synced from the phone's clock)." : "Dashcam video shown beside the replay; its timing was not sent, so it is not synced.") : "Top-down path reconstructed from the motion sensors."} Red ring: impact.</p>` : ""}

    ${d.statement ? `<h3>Rider’s statement, checked on the phone</h3>
    <div class="box"><p><i>“${esc(d.statement.transcript)}”</i></p>
      ${(d.statement.claims || []).map((c) => `<p><span class="tag ${c.status}">${{ CONFIRMED: "Confirmed", NOT_SUPPORTED: "Not supported", UNKNOWN: "Cannot check" }[c.status] || esc(c.status)}</span>
        <b>${esc(c.type.replace(/_/g, " ").toLowerCase())}</b>${c.quote ? ` – “${esc(c.quote)}”` : ""}<br><span class="note">${esc(c.evidence)}</span></p>`).join("")}
      <p class="note">Verdicts come from fixed rules on the phone, not from the AI${d.statement.accelerator ? ` · language model ran on the ${esc(d.statement.accelerator)}` : ""}.</p></div>` : ""}

    ${d.plates?.length || d.photoCount || d.hasReport ? `<h3>Evidence</h3><div class="box">
      ${d.plates?.length ? `<p>Number plate (confirmed by the rider): <b>${d.plates.map(esc).join(", ")}</b></p>` : ""}
      ${d.photoCount ? `<div class="photos">${Array.from({ length: d.photoCount }, (_, i) => `<a href="/api/incidents/${d.id}/photos/${i}?p=${encodeURIComponent(PASS)}" target="_blank"><img src="/api/incidents/${d.id}/photos/${i}?p=${encodeURIComponent(PASS)}" alt="Photo ${i + 1}"></a>`).join("")}</div>` : ""}
      ${d.hasReport ? `<p><a class="ghost linkbtn" href="/api/incidents/${d.id}/report?p=${encodeURIComponent(PASS)}" target="_blank">Open the rider’s bilingual report (PDF)</a></p>` : ""}
    </div>` : ""}

    <h3>Record fingerprint</h3>
    <div class="box"><div class="note">SHA-256 of the uploaded record: <code>${d.sha256}</code></div>
      <div class="row" style="margin-top:8px"><input id="fp" placeholder="Paste the fingerprint printed on the rider's report" style="flex:1"><button class="ghost" id="verify">Check</button></div>
      <div id="fpOut"></div></div>

    ${d.video && !a.path?.length ? `<h3>Dashcam clip</h3><video controls preload="metadata" src="/api/incidents/${d.id}/video-file?p=${encodeURIComponent(PASS)}"></video>` : ""}

    <h3>Gemini</h3>
    <div class="box ai">
      <div class="row"><button class="primary" id="sum">Neutral summary</button>${d.kind === "crash" ? `<button class="primary" id="so" ${d.video ? "" : "disabled"}>Second opinion from the dashcam video</button>` : ""}</div>
      <div id="sumOut">${d.summary ? `<p>${esc(d.summary)}</p>` : ""}</div>
      <div id="soOut">${d.secondOpinion ? soHtml(d.secondOpinion) : ""}</div>
      ${d.kind === "crash" && !d.video ? `<p class="note">Add the dashcam clip to get Gemini's second opinion:</p><input type="file" id="addVideo" accept="video/*">` : ""}
    </div>
    <p class="note">Gemini describes; plain code compares and verifies. CrashReplay never decides who is at fault.</p>`;

  if (a.path?.length) startReplay(a, d);
  charts.push(lineChart("#cSpeed", "Speed (km/h)", (t.speedSeriesKmh || []).map((p) => ({ x: p.tMs / 1000, y: p.v })), "#1A73E8"));
  charts.push(lineChart("#cG", "Force (g)", (a.gForce || []).map((p) => ({ x: p.tMs / 1000, y: p.g })), "#C2410C"));

  if ($("#del")) $("#del").onclick = async (e) => {
    if (e.target.dataset.armed !== "1") { e.target.dataset.armed = "1"; e.target.textContent = "Click again to delete"; return; }
    await api(`/api/incidents/${d.id}`, { method: "DELETE" });
    current = null;
    $("#detail").innerHTML = `<p class="muted empty">Deleted.</p>`;
    loadList();
  };
  $("#verify").onclick = async () => {
    const r = await api(`/api/incidents/${d.id}/verify`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ fingerprint: $("#fp").value }) });
    $("#fpOut").innerHTML = `<p><span class="tag ${r.status}">${r.status === "MATCHES" ? "Matches" : "Changed"}</span>${r.status === "MATCHES" ? "The uploaded record is exactly the one the phone saved." : "This record does not match the fingerprint on the report."}</p>`;
  };
  $("#sum").onclick = async (e) => {
    e.target.disabled = true; $("#sumOut").innerHTML = `<p class="note">Gemini is writing…</p>`;
    try { const r = await api(`/api/incidents/${d.id}/summary`, { method: "POST" }); $("#sumOut").innerHTML = `<p>${esc(r.summary)}</p>`; }
    catch (err) { $("#sumOut").innerHTML = `<p class="note">${esc(err.message)}</p>`; }
    e.target.disabled = false;
  };
  const so = $("#so");
  if (so) so.onclick = async (e) => {
    e.target.disabled = true; $("#soOut").innerHTML = `<p class="note">Gemini is watching the clip…</p>`;
    try { $("#soOut").innerHTML = soHtml(await api(`/api/incidents/${d.id}/second-opinion`, { method: "POST" })); }
    catch (err) { $("#soOut").innerHTML = `<p class="note">${esc(err.message)}</p>`; }
    e.target.disabled = false;
  };
  const add = $("#addVideo");
  if (add) add.onchange = async () => {
    const fd = new FormData(); fd.append("video", add.files[0]);
    $("#soOut").innerHTML = `<p class="note">Uploading the clip…</p>`;
    await api(`/api/incidents/${d.id}/video`, { method: "POST", body: fd });
    openIncident(d.id);
  };
}

// ------------------------------------------------------------------ replay
let replayStop = null;
function startReplay(a, d) {
  if (replayStop) replayStop();
  const cv = $("#rp"), ctx = cv.getContext("2d"), path = a.path, vid = $("#rv");
  const scrub = $("#rpScrub"), label = $("#rpLabel"), btn = $("#rpPlay");
  const off = d.videoOffsetMs;
  const xs = path.map((p) => p.x), ys = path.map((p) => p.y);
  const minX = Math.min(...xs), maxX = Math.max(...xs), minY = Math.min(...ys), maxY = Math.max(...ys);
  const pad = 40, span = Math.max(maxX - minX, maxY - minY, 10);
  const k = Math.min((cv.width - 2 * pad) / span, (cv.height - 2 * pad) / span);
  const cx = (cv.width - (maxX - minX) * k) / 2, cy = (cv.height - (maxY - minY) * k) / 2;
  const P = (p) => [cx + (p.x - minX) * k, cv.height - (cy + (p.y - minY) * k)];
  const at = (t) => path.reduce((b, p) => (Math.abs(p.tMs - t) < Math.abs(b.tMs - t) ? p : b), path[0]);
  const events = (a.timeline.events || []).filter((e) => e.type !== "STOPPED");
  let t = path[0].tMs, playing = false, last = 0, raf = 0;

  function line(points, color) {
    ctx.strokeStyle = color; ctx.beginPath();
    points.forEach((p, i) => { const [x, y] = P(p); if (i) ctx.lineTo(x, y); else ctx.moveTo(x, y); });
    ctx.stroke();
  }

  function draw() {
    ctx.fillStyle = "#0E1424"; ctx.fillRect(0, 0, cv.width, cv.height);
    ctx.lineWidth = 6; ctx.lineCap = "round";
    line(path, "#2A3654");
    line(path.filter((p) => p.tMs <= t), "#1A73E8");
    events.forEach((e) => {
      const [x, y] = P(at(e.tMs));
      ctx.beginPath(); ctx.arc(x, y, e.type === "IMPACT" ? 16 : 7, 0, 7);
      if (e.type === "IMPACT") { ctx.strokeStyle = "#E53935"; ctx.lineWidth = 4; ctx.stroke(); ctx.lineWidth = 6; }
      else { ctx.fillStyle = e.type === "HARD_BRAKE" ? "#E8710A" : "#00B8F0"; ctx.fill(); }
    });
    const cur = at(t), [x, y] = P(cur);
    ctx.save(); ctx.translate(x, y); ctx.rotate((cur.h * Math.PI) / 180);
    ctx.fillStyle = "#F2F4F8"; ctx.beginPath(); ctx.moveTo(0, -16); ctx.lineTo(10, 12); ctx.lineTo(-10, 12); ctx.closePath(); ctx.fill();
    ctx.restore();
    const near = events.find((e) => Math.abs(e.tMs - t) < 350);
    label.textContent = `${(t / 1000).toFixed(1)} s · ${cur.v.toFixed(1)} km/h${near ? " · " + near.type.replace(/_/g, " ").toLowerCase() : ""}`;
    if (a.trigger && Math.abs(t) < 400) { ctx.fillStyle = "#E53935"; ctx.font = "bold 28px DM Sans, Arial"; ctx.fillText("IMPACT", 20, 40); }
    scrub.value = t;
  }

  const videoTime = () => (t - off) / 1000;
  function syncVideo(force) {
    if (!vid || off == null) return;
    const vt = videoTime();
    if (vt < 0 || (vid.duration && vt > vid.duration)) return;
    if (force || Math.abs(vid.currentTime - vt) > 0.3) vid.currentTime = vt;
  }

  function loop(now) {
    if (!playing) return;
    const inVideo = vid && off != null && videoTime() >= 0 && videoTime() < (vid.duration || 0);
    if (inVideo && !vid.paused) t = vid.currentTime * 1000 + off;   // the video is the clock while it plays
    else t += now - (last || now);
    last = now;
    if (inVideo && vid.paused) { syncVideo(true); vid.play().catch(() => {}); }
    if (t >= path[path.length - 1].tMs) { t = path[path.length - 1].tMs; draw(); return stop(); }
    draw();
    raf = requestAnimationFrame(loop);
  }
  function stop() { playing = false; btn.textContent = "Play"; if (vid) vid.pause(); cancelAnimationFrame(raf); }
  btn.onclick = () => {
    if (playing) return stop();
    if (t >= path[path.length - 1].tMs) t = path[0].tMs;
    playing = true; last = 0; btn.textContent = "Pause";
    if (vid && off == null) vid.play().catch(() => {});
    raf = requestAnimationFrame(loop);
  };
  scrub.oninput = () => { stop(); t = Number(scrub.value); syncVideo(true); draw(); };
  if (vid) vid.addEventListener("loadedmetadata", () => syncVideo(true));
  draw();
  replayStop = stop;
}

function soHtml(r) {
  const v = r.video || {};
  return `<div class="box"><p><span class="tag ${r.verdict}">${r.verdict === "CONSISTENT" ? "Consistent" : r.verdict === "MISMATCH" ? "Mismatch" : "Unclear"}</span>${esc(r.explanation)}</p>
    <div class="note">Video: impact visible ${esc(v.impactVisible)}${v.impactVideoSeconds != null ? ` at ${fmt(v.impactVideoSeconds)} s` : ""}, contact side ${esc(v.contactSide)}. Sensors: ${esc(r.sensorZone)}.</div>
    ${(v.observations || []).length ? `<ul>${v.observations.map((o) => `<li>${esc(o)}</li>`).join("")}</ul>` : ""}
    ${(v.limitations || []).length ? `<div class="note">Limitations: ${v.limitations.map(esc).join("; ")}</div>` : ""}</div>`;
}

function lineChart(sel, label, data, color) {
  return new Chart($(sel), {
    type: "line",
    data: { datasets: [{ label, data, borderColor: color, borderWidth: 2, pointRadius: 0, tension: 0.2 }] },
    options: { maintainAspectRatio: false, animation: false, parsing: false,
      scales: { x: { type: "linear", title: { display: true, text: "seconds (0 = impact)" } }, y: { beginAtZero: true } },
      plugins: { legend: { labels: { boxWidth: 12 } } } },
  });
}

// ------------------------------------------------------------------- fleet
async function loadFleet() {
  const rows = await api("/api/fleet");
  $("#fleetTable tbody").innerHTML = rows.map((r) => `<tr><td><b>${esc(r.rider)}</b></td><td class="num">${r.rides}</td><td class="num">${r.crashes}</td>
    <td class="num">${r.hardBrakes}</td><td class="num">${r.swerves}</td><td class="num">${r.averageScore ?? "–"}</td>
    <td><button class="ghost" data-rider="${esc(r.rider)}">Gemini coaching</button></td></tr>`).join("") || `<tr><td colspan="7" class="muted">No shared rides yet.</td></tr>`;
  document.querySelectorAll("#fleetTable button").forEach((b) => (b.onclick = () => coach(b.dataset.rider, b)));
}

async function coach(rider, btn) {
  btn.disabled = true;
  $("#coach").innerHTML = `<div class="box ai"><p class="note">Gemini is writing coaching for ${esc(rider)}…</p></div>`;
  try {
    const r = await api(`/api/fleet/${encodeURIComponent(rider)}/coaching`, { method: "POST" });
    $("#coach").innerHTML = `<div class="box ai"><h3 style="margin-top:0">${esc(rider)}</h3><p>${esc(r.summary)}</p><ol>${r.tips.map((t) => `<li>${esc(t)}</li>`).join("")}</ol>
      <div class="note">From ${r.totals.rides} shared records, ${fmt(r.totals.distanceKm, 2)} km. Numbers are computed by CrashReplay; Gemini writes the words.</div></div>`;
  } catch (err) { $("#coach").innerHTML = `<div class="box"><p class="note">${esc(err.message)}</p></div>`; }
  btn.disabled = false;
}

// --------------------------------------------------------------------- map
let mapReady = null;
function loadMapsScript() {
  if (mapReady) return mapReady;
  mapReady = new Promise((resolve, reject) => {
    if (!CONFIG.mapsKey) return reject(new Error("The Google Maps key is not set yet."));
    window.__mapsLoaded = resolve;
    const s = document.createElement("script");
    s.src = `https://maps.googleapis.com/maps/api/js?key=${encodeURIComponent(CONFIG.mapsKey)}&loading=async&callback=__mapsLoaded`;
    s.onerror = () => reject(new Error("Google Maps could not load."));
    document.head.appendChild(s);
  });
  return mapReady;
}

const COLORS = { crash: "#C5221F", hard_brake: "#E8710A", swerve: "#1A73E8", pothole: "#7B1FA2" };
async function loadMap() {
  const pts = await api("/api/map");
  $("#mapMsg").textContent = `${pts.length} points from shared records.`;
  try { await loadMapsScript(); } catch (e) { $("#mapMsg").textContent = e.message; return; }
  const center = pts.length ? { lat: pts[0].lat, lng: pts[0].lon } : { lat: 12.9716, lng: 77.5946 };
  const { AdvancedMarkerElement } = await google.maps.importLibrary("marker");
  const map = new google.maps.Map($("#mapBox"), {
    center, zoom: 13, mapTypeControl: false, streetViewControl: false, mapId: "DEMO_MAP_ID",
  });
  const bounds = new google.maps.LatLngBounds();
  const LABEL = { crash: "Crash", hard_brake: "Hard brake", swerve: "Sharp swerve", pothole: "Pothole" };
  const info = new google.maps.InfoWindow();
  pts.forEach((p) => {
    const pos = { lat: p.lat, lng: p.lon };
    bounds.extend(pos);
    // A fixed-size dot, so points stay visible at any zoom.
    const dot = document.createElement("div");
    const size = p.kind === "crash" ? 22 : 16;
    dot.style.cssText = `width:${size}px;height:${size}px;border-radius:50%;background:${COLORS[p.kind]};border:2px solid #fff;box-shadow:0 1px 4px rgba(0,0,0,.4);cursor:pointer`;
    const m = new AdvancedMarkerElement({ map, position: pos, content: dot, title: LABEL[p.kind], zIndex: p.kind === "crash" ? 10 : 1 });
    m.addEventListener("gmp-click", () => {
      const box = document.createElement("div");
      box.innerHTML = `<b>${LABEL[p.kind]}</b>${p.peakG != null ? ` · ${fmt(p.peakG, 2)} g` : ""}<br>`;
      const link = document.createElement("a");
      link.href = "#"; link.textContent = "Open the record";
      link.onclick = (e) => { e.preventDefault(); info.close(); document.querySelector('nav button[data-tab="incidents"]').click(); openIncident(p.incident); };
      box.appendChild(link);
      info.setContent(box);
      info.open({ map, anchor: m });
    });
  });
  if (pts.length > 1) map.fitBounds(bounds);
}

// ----------------------------------------------------------------- copilot
async function loadChatIncidents() {
  const items = await api("/api/incidents");
  const sel = $("#chatIncident"), keep = sel.value;
  sel.innerHTML = `<option value="">None</option>` + items.filter((d) => d.kind === "crash")
    .map((d) => `<option value="${d.id}">${esc(d.rider)} · ${new Date(d.uploadedAt * 1000).toLocaleDateString()} · ${fmt(d.impact?.peakG)} g ${esc(d.impact?.zone || "")}</option>`).join("");
  sel.value = keep;
}

// Gemini answers in light markdown: bold, bullets and numbered steps.
function md(text) {
  return esc(text)
    .replace(/\*\*(.+?)\*\*/g, "<b>$1</b>")
    .replace(/^\s*[*-]\s+/gm, "• ");
}

function bubble(role, text) {
  const div = document.createElement("div");
  div.className = `msg ${role}`;
  if (role === "model") div.innerHTML = md(text); else div.textContent = text;
  $("#chat").appendChild(div);
  $("#chat").scrollTop = $("#chat").scrollHeight;
  return div;
}

$("#ask").addEventListener("submit", async (e) => {
  e.preventDefault();
  const q = $("#q").value.trim();
  if (!q) return;
  $("#q").value = "";
  bubble("user", q);
  const wait = bubble("model", "…");
  try {
    const r = await api("/api/copilot", { method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ question: q, incidentId: $("#chatIncident").value || null, lang: $("#chatLang").value, history: chatHistory }) });
    wait.innerHTML = md(r.answer);
    chatHistory.push({ role: "user", text: q }, { role: "model", text: r.answer });
  } catch (err) { wait.textContent = err.message; }
});

// --------------------------------------------------------------- live view
// New records appear without a refresh; a new crash raises a banner.
let seen = null;
async function poll() {
  if (!$("#gate").hidden) return;
  try {
    const items = await api("/api/incidents");
    if (seen) {
      const fresh = items.filter((d) => !seen.has(d.id));
      const updated = items.filter((d) => seen.has(d.id) && d.updatedAt > seen.get(d.id));
      if (fresh.length || updated.length) await loadList();
      if (fresh.length) {
        const crash = fresh.find((d) => d.kind === "crash");
        toast(crash ? `New crash from ${crash.rider}: ${fmt(crash.impact?.peakG)} g, ${crash.impact?.zone || ""}` : `New record from ${fresh[0].rider}`, (crash || fresh[0]).id);
      } else if (updated.length) {
        const u = updated[0];
        if (current && current.id === u.id) openIncident(u.id);
        else toast(`Updated from ${u.rider}: statement, photos or report added`, u.id);
      }
    }
    seen = new Map(items.map((d) => [d.id, d.updatedAt || 0]));
  } catch (_) {}
}

function toast(text, id) {
  const t = document.createElement("button");
  t.className = "toast";
  t.textContent = text + " · Open";
  t.onclick = () => { t.remove(); document.querySelector('nav button[data-tab="incidents"]').click(); openIncident(id); };
  document.body.appendChild(t);
  setTimeout(() => t.remove(), 15000);
}

// --------------------------------------------------------------------- start
(async () => {
  CONFIG = await fetch("/api/config").then((r) => r.json());
  if (CONFIG.passcodeRequired && !PASS) { showGate(); return; }
  const deep = location.hash.match(/^#incident=([\w-]+)/);
  await loadList(deep ? deep[1] : undefined).catch(() => {});
  poll();
  setInterval(poll, 5000);
})();

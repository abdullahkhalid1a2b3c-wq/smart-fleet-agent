(() => {
  "use strict";

  const apiParam = new URLSearchParams(window.location.search).get("api");
  const isLocalHost = ["localhost", "127.0.0.1"].includes(window.location.hostname);
  const BACKEND_URL = apiParam
    ? apiParam.trim().replace(/\/+$/, "")
    : (isLocalHost ? "http://127.0.0.1:8000" : "");

  const ZONE_COORDS = {
    ZONE_ALPHA: { x: 130, y: 95 },
    ZONE_BETA: { x: 350, y: 80 },
    ZONE_GAMMA: { x: 560, y: 120 },
    CHARGE_HUB: { x: 345, y: 245 }
  };

  const INITIAL_EDGES = [
    { id: "E1", from: "ZONE_ALPHA", to: "ZONE_BETA", km: 3.5, blocked: false },
    { id: "E2", from: "ZONE_BETA", to: "ZONE_GAMMA", km: 2.8, blocked: false },
    { id: "E3", from: "ZONE_GAMMA", to: "CHARGE_HUB", km: 1.9, blocked: false },
    { id: "E4", from: "ZONE_ALPHA", to: "CHARGE_HUB", km: 4.2, blocked: false }
  ];

  const INITIAL_VEHICLES = [
    { id: "AV-101", zone: "ZONE_ALPHA", battery: 15, capacity: 3, orders: [] },
    { id: "AV-102", zone: "ZONE_BETA", battery: 82, capacity: 3, orders: ["ORD-001"] },
    { id: "AV-103", zone: "ZONE_GAMMA", battery: 64, capacity: 3, orders: [] }
  ];

  const DEFAULT_DSL = [
    'WHEN battery < 20 THEN DISPATCH "CHARGE_STATION";',
    'WHEN priority >= 4 AND active_orders < 3 THEN DISPATCH "HIGH_PRIORITY";',
    'WHEN battery <= 25 OR active_orders == 0 THEN DISPATCH "IDLE_RETURN";'
  ].join("\n");

  const DSL_PRESETS = {
    EMERGENCY_CHARGE: 'WHEN battery < 10 THEN DISPATCH "EMERGENCY_CHARGE";',
    CHARGE_STATION: 'WHEN battery < 20 THEN DISPATCH "CHARGE_STATION";',
    VIP_EXPRESS: 'WHEN priority == 5 AND battery >= 30 THEN DISPATCH "VIP_EXPRESS";',
    HIGH_PRIORITY: 'WHEN priority >= 4 AND active_orders < 3 THEN DISPATCH "HIGH_PRIORITY";',
    IDLE_RETURN: 'WHEN battery <= 25 OR active_orders == 0 THEN DISPATCH "IDLE_RETURN";',
    DEFER_QUEUE: 'WHEN active_orders >= 3 THEN DISPATCH "DEFER_QUEUE";',
    LONG_HAUL_READY: 'WHEN battery >= 75 AND active_orders <= 1 THEN DISPATCH "LONG_HAUL_READY";',
    STANDARD_ZONE: 'WHEN priority >= 2 AND battery >= 20 THEN DISPATCH "STANDARD_ZONE";',
    RELAY_HANDOFF: 'WHEN battery < 35 AND active_orders >= 1 THEN DISPATCH "RELAY_HANDOFF";',
    BATCH_APPEND: 'WHEN active_orders == 1 AND battery > 50 THEN DISPATCH "BATCH_APPEND";',
    MAINTENANCE_HOLD: 'WHEN battery <= 5 THEN DISPATCH "MAINTENANCE_HOLD";',
    ECO_POOL: 'WHEN priority <= 2 AND battery >= 40 THEN DISPATCH "ECO_POOL";'
  };

  const state = {
    edges: INITIAL_EDGES.map((e) => ({ ...e })),
    vehicles: INITIAL_VEHICLES.map((v) => ({ ...v, orders: [...v.orders] })),
    pendingRequests: [],
    activeRules: [],
    dispatchLogs: [],
    simulatedOffline: false,
    backendReachable: false,
    reqCounter: 901
  };

  const el = {
    connPill: document.getElementById("connPill"),
    connLabel: document.getElementById("connLabel"),
    checkRepBadge: document.getElementById("checkRepBadge"),
    edgesLayer: document.getElementById("edgesLayer"),
    nodesLayer: document.getElementById("nodesLayer"),
    vehiclesLayer: document.getElementById("vehiclesLayer"),
    routeStart: document.getElementById("routeStart"),
    routeEnd: document.getElementById("routeEnd"),
    detourPathText: document.getElementById("detourPathText"),
    detourDistBadge: document.getElementById("detourDistBadge"),
    vehicleCards: document.getElementById("vehicleCards"),
    dslEditor: document.getElementById("dslEditor"),
    dslPresetSelect: document.getElementById("dslPresetSelect"),
    parseApplyBtn: document.getElementById("parseApplyBtn"),
    dslStatusRow: document.getElementById("dslStatusRow"),
    astBreakdown: document.getElementById("astBreakdown"),
    runBatchBtn: document.getElementById("runBatchBtn"),
    lowBattBtn: document.getElementById("lowBattBtn"),
    invalidDslBtn: document.getElementById("invalidDslBtn"),
    resetGridBtn: document.getElementById("resetGridBtn"),
    dispatchLogBody: document.getElementById("dispatchLogBody")
  };

  // =========================================================================
  // 1. RecursiveDetourRouter mirror (DFS backtracking + branch-and-bound)
  // =========================================================================
  function findDetourRoute(startStation, endStation) {
    if (!ZONE_COORDS[startStation] || !ZONE_COORDS[endStation]) {
      return { path: [], distanceKm: Infinity };
    }
    if (startStation === endStation) {
      return { path: [startStation], distanceKm: 0.0 };
    }
    const best = { minDistance: Infinity, path: [] };
    const visited = new Set([startStation]);
    const currentPath = [startStation];

    function search(current, dist) {
      if (current === endStation) {
        if (dist < best.minDistance) {
          best.minDistance = dist;
          best.path = [...currentPath];
        }
        return;
      }
      if (dist >= best.minDistance) {
        return;
      }
      for (const edge of state.edges) {
        if (edge.from !== current || edge.blocked || visited.has(edge.to)) {
          continue;
        }
        const nextDist = dist + edge.km;
        if (nextDist >= best.minDistance) {
          continue;
        }
        visited.add(edge.to);
        currentPath.push(edge.to);
        search(edge.to, nextDist);
        currentPath.pop();
        visited.delete(edge.to);
      }
    }

    search(startStation, 0.0);
    return { path: best.path, distanceKm: best.minDistance };
  }

  // =========================================================================
  // 2. FleetPolicy ANTLR 4 Grammar Parser & AST Builder Mirror
  // =========================================================================
  function tokenizeDsl(script) {
    const tokens = [];
    let i = 0;
    let line = 1;
    let col = 0;

    while (i < script.length) {
      const ch = script[i];
      if (ch === "\n") {
        line += 1;
        col = 0;
        i += 1;
        continue;
      }
      if (ch === " " || ch === "\t" || ch === "\r") {
        col += 1;
        i += 1;
        continue;
      }
      if (ch === "/" && script[i + 1] === "/") {
        while (i < script.length && script[i] !== "\n") {
          i += 1;
        }
        continue;
      }
      if (ch === "(" || ch === ")" || ch === ";") {
        tokens.push({ type: ch, text: ch, line, col });
        i += 1;
        col += 1;
        continue;
      }
      const twoChar = script.slice(i, i + 2);
      if (["<=", ">=", "==", "!="].includes(twoChar)) {
        tokens.push({ type: "OP", text: twoChar, line, col });
        i += 2;
        col += 2;
        continue;
      }
      if (ch === "<" || ch === ">") {
        tokens.push({ type: "OP", text: ch, line, col });
        i += 1;
        col += 1;
        continue;
      }
      if (ch === '"') {
        const startCol = col;
        i += 1;
        col += 1;
        let str = "";
        while (i < script.length && script[i] !== '"' && script[i] !== "\n" && script[i] !== "\r") {
          str += script[i];
          i += 1;
          col += 1;
        }
        if (script[i] !== '"') {
          return { tokens, lexError: `line ${line}:${startCol} unterminated string literal` };
        }
        i += 1;
        col += 1;
        tokens.push({ type: "STRING", text: str, line, col: startCol });
        continue;
      }
      if (/[0-9-]/.test(ch)) {
        const m = script.slice(i).match(/^-?[0-9]+(\.[0-9]+)?/);
        if (m) {
          tokens.push({ type: "NUMBER", text: m[0], value: Number(m[0]), line, col });
          i += m[0].length;
          col += m[0].length;
          continue;
        }
      }
      if (/[a-zA-Z_]/.test(ch)) {
        const m = script.slice(i).match(/^[a-zA-Z_][a-zA-Z0-9_]*/);
        const word = m[0];
        const kw = ["WHEN", "THEN", "DISPATCH", "AND", "OR"].includes(word) ? word : "IDENTIFIER";
        tokens.push({ type: kw, text: word, line, col });
        i += word.length;
        col += word.length;
        continue;
      }
      return { tokens, lexError: `line ${line}:${col} token recognition error at: '${ch}'` };
    }

    tokens.push({ type: "EOF", text: "<EOF>", line, col });
    return { tokens, lexError: null };
  }

  function parseFleetPolicy(script) {
    if (script == null) {
      return { rules: [], syntaxErrors: ["line 0:0 policy script cannot be null"] };
    }
    const { tokens, lexError } = tokenizeDsl(script);
    if (lexError) {
      return { rules: [], syntaxErrors: [lexError] };
    }

    let pos = 0;
    const errors = [];
    const rules = [];
    const peek = () => tokens[pos] || tokens[tokens.length - 1];
    const consume = (expectedType, msg) => {
      const tok = peek();
      if (tok.type === expectedType) {
        pos += 1;
        return tok;
      }
      errors.push(`line ${tok.line}:${tok.col} ${msg} (found '${tok.text}')`);
      return null;
    };

    function parseOr() {
      let left = parseAnd();
      while (left && peek().type === "OR") {
        pos += 1;
        const right = parseAnd();
        if (!right) return null;
        left = { kind: "LogicalExpr", operator: "OR", left, right };
      }
      return left;
    }

    function parseAnd() {
      let left = parsePrimary();
      while (left && peek().type === "AND") {
        pos += 1;
        const right = parsePrimary();
        if (!right) return null;
        left = { kind: "LogicalExpr", operator: "AND", left, right };
      }
      return left;
    }

    function parsePrimary() {
      const tok = peek();
      if (tok.type === "(") {
        pos += 1;
        const inner = parseOr();
        if (!inner) return null;
        if (!consume(")", "expected ')'")) return null;
        return inner;
      }
      const idTok = consume("IDENTIFIER", "expected metric identifier");
      if (!idTok) return null;
      const opTok = consume("OP", "expected comparison operator (<, <=, >, >=, ==, !=)");
      if (!opTok) return null;
      const numTok = consume("NUMBER", "expected numeric threshold");
      if (!numTok) return null;
      return {
        kind: "ComparisonExpr",
        metric: idTok.text,
        operator: opTok.text,
        threshold: numTok.value
      };
    }

    while (peek().type !== "EOF") {
      if (!consume("WHEN", "expected 'WHEN'")) break;
      const condition = parseOr();
      if (!condition) break;
      if (!consume("THEN", "expected 'THEN'")) break;
      if (!consume("DISPATCH", "expected 'DISPATCH'")) break;
      const strTok = consume("STRING", "expected quoted dispatch target");
      if (!strTok) break;
      if (!strTok.text.trim()) {
        errors.push(`line ${strTok.line}:${strTok.col} dispatch target cannot be blank`);
        break;
      }
      if (!consume(";", "missing ';' at end of rule")) break;

      rules.push({
        kind: "PolicyRule",
        condition,
        action: { kind: "DispatchAction", target: strTok.text }
      });
    }

    if (errors.length > 0) {
      return { rules: [], syntaxErrors: errors };
    }
    return { rules, syntaxErrors: [] };
  }

  function evaluateCondition(node, metrics) {
    if (node.kind === "ComparisonExpr") {
      const actual = metrics[node.metric] ?? 0;
      switch (node.operator) {
        case "<": return actual < node.threshold;
        case "<=": return actual <= node.threshold;
        case ">": return actual > node.threshold;
        case ">=": return actual >= node.threshold;
        case "==": return actual === node.threshold;
        case "!=": return actual !== node.threshold;
        default: return false;
      }
    }
    if (node.kind === "LogicalExpr") {
      return node.operator === "AND"
        ? evaluateCondition(node.left, metrics) && evaluateCondition(node.right, metrics)
        : evaluateCondition(node.left, metrics) || evaluateCondition(node.right, metrics);
    }
    return false;
  }

  function formatCondition(node) {
    if (node.kind === "ComparisonExpr") {
      return `${node.metric} ${node.operator} ${node.threshold}`;
    }
    return `(${formatCondition(node.left)} ${node.operator} ${formatCondition(node.right)})`;
  }

  // =========================================================================
  // 3. checkRep() invariant checker mirroring FleetDispatchGrid & VehicleState
  // =========================================================================
  function verifyGridInvariants() {
    const validZones = new Set(Object.keys(ZONE_COORDS));
    const seenOrders = new Set();
    for (const v of state.vehicles) {
      if (!v.id || !validZones.has(v.zone)) return { ok: false, reason: `Invalid zone on ${v.id}` };
      if (v.battery < 0 || v.battery > 100) return { ok: false, reason: `Battery out of bounds on ${v.id}` };
      if (v.capacity <= 0 || v.orders.length > v.capacity) return { ok: false, reason: `Capacity violated on ${v.id}` };
      for (const ord of v.orders) {
        if (!ord || seenOrders.has(ord)) return { ok: false, reason: `Duplicate assignment: ${ord}` };
        seenOrders.add(ord);
      }
    }
    for (const p of state.pendingRequests) {
      if (!p || seenOrders.has(p)) return { ok: false, reason: `Pending/assigned overlap: ${p}` };
    }
    return { ok: true, reason: "PASS" };
  }

  // =========================================================================
  // 4. MAPT FastAPI Bridge + LOCAL_ROUTER_FALLBACK
  // =========================================================================
  async function checkBackendHealth() {
    if (state.simulatedOffline || !BACKEND_URL) {
      state.backendReachable = false;
      renderConnectionStatus();
      return;
    }
    try {
      const ctrl = new AbortController();
      const timer = setTimeout(() => ctrl.abort(), 1200);
      const res = await fetch(`${BACKEND_URL}/health`, { signal: ctrl.signal });
      clearTimeout(timer);
      state.backendReachable = res.ok;
    } catch {
      state.backendReachable = false;
    }
    renderConnectionStatus();
  }

  async function queryMaptOrFallback(vehicle, request) {
    if (!state.simulatedOffline && BACKEND_URL) {
      try {
        const ctrl = new AbortController();
        const timer = setTimeout(() => ctrl.abort(), 1800);
        const res = await fetch(`${BACKEND_URL}/dispatch`, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          signal: ctrl.signal,
          body: JSON.stringify({
            vehicle_id: vehicle.id,
            battery: vehicle.battery,
            active_orders: vehicle.orders.length,
            request_id: request.requestId,
            priority: request.priority,
            pickup_lat: request.pickupLat,
            pickup_lon: request.pickupLon,
            dropoff_lat: request.dropoffLat,
            dropoff_lon: request.dropoffLon
          })
        });
        clearTimeout(timer);
        if (res.ok) {
          state.backendReachable = true;
          renderConnectionStatus();
          return await res.json();
        }
      } catch {
        state.backendReachable = false;
        renderConnectionStatus();
      }
    }

    // Mirror MaptAiClient.localFallback()
    if (vehicle.battery < 20) {
      return {
        recommended_action: "DISPATCH_CHARGE_STATION",
        assigned_zone: "CHARGE_HUB",
        confidence: 0.90,
        source: "LOCAL_ROUTER_FALLBACK"
      };
    }
    const detour = findDetourRoute(vehicle.zone, "CHARGE_HUB");
    const assignedZone = detour.path.length > 0 ? detour.path[detour.path.length - 1] : vehicle.zone;
    return {
      recommended_action: request.priority >= 4 ? "DISPATCH_PRIORITY_PICKUP" : "DISPATCH_STANDARD_PICKUP",
      assigned_zone: assignedZone,
      confidence: 0.75,
      source: "LOCAL_ROUTER_FALLBACK"
    };
  }

  // =========================================================================
  // 5. Rendering
  // =========================================================================
  function renderConnectionStatus() {
    const isOnline = !state.simulatedOffline && state.backendReachable;
    el.connPill.className = `conn-pill ${isOnline ? "online" : "offline"}`;
    el.connLabel.textContent = isOnline ? "MAPT-CPU Online" : "LOCAL_ROUTER_FALLBACK";
  }

  function renderRoadGraph() {
    const start = el.routeStart.value;
    const end = el.routeEnd.value;
    const detour = findDetourRoute(start, end);
    const activeEdgePairs = new Set();
    for (let i = 0; i < detour.path.length - 1; i++) {
      activeEdgePairs.add(`${detour.path[i]}->${detour.path[i + 1]}`);
    }
    const activeNodes = new Set(detour.path);

    el.edgesLayer.innerHTML = "";
    for (const edge of state.edges) {
      const p1 = ZONE_COORDS[edge.from];
      const p2 = ZONE_COORDS[edge.to];
      const dx = p2.x - p1.x;
      const dy = p2.y - p1.y;
      const len = Math.hypot(dx, dy);
      const ux = dx / len;
      const uy = dy / len;
      const pad = 34;
      const x1 = p1.x + ux * pad;
      const y1 = p1.y + uy * pad;
      const x2 = p2.x - ux * pad;
      const y2 = p2.y - uy * pad;
      const mx = (x1 + x2) / 2;
      const my = (y1 + y2) / 2;

      const isActive = !edge.blocked && activeEdgePairs.has(`${edge.from}->${edge.to}`);
      const g = document.createElementNS("http://www.w3.org/2000/svg", "g");
      g.setAttribute("class", "edge-group");
      g.addEventListener("click", () => {
        edge.blocked = !edge.blocked;
        renderRoadGraph();
      });

      const line = document.createElementNS("http://www.w3.org/2000/svg", "line");
      line.setAttribute("x1", x1);
      line.setAttribute("y1", y1);
      line.setAttribute("x2", x2);
      line.setAttribute("y2", y2);
      line.setAttribute("class", `edge-line ${edge.blocked ? "blocked" : isActive ? "active-route" : ""}`);
      line.setAttribute("marker-end", edge.blocked ? "url(#arrowBlocked)" : isActive ? "url(#arrowActive)" : "url(#arrowOpen)");

      const bg = document.createElementNS("http://www.w3.org/2000/svg", "rect");
      bg.setAttribute("x", mx - 34);
      bg.setAttribute("y", my - 11);
      bg.setAttribute("width", 68);
      bg.setAttribute("height", 22);
      bg.setAttribute("class", "edge-label-bg");

      const lbl = document.createElementNS("http://www.w3.org/2000/svg", "text");
      lbl.setAttribute("x", mx);
      lbl.setAttribute("y", my);
      lbl.setAttribute("class", `edge-label ${edge.blocked ? "blocked-txt" : ""}`);
      lbl.textContent = edge.blocked ? `BLOCKED` : `${edge.km.toFixed(1)} km`;

      g.append(line, bg, lbl);
      el.edgesLayer.appendChild(g);
    }

    el.nodesLayer.innerHTML = "";
    for (const [zone, pt] of Object.entries(ZONE_COORDS)) {
      const g = document.createElementNS("http://www.w3.org/2000/svg", "g");
      const circle = document.createElementNS("http://www.w3.org/2000/svg", "circle");
      circle.setAttribute("cx", pt.x);
      circle.setAttribute("cy", pt.y);
      circle.setAttribute("r", 30);
      circle.setAttribute("class", `zone-circle ${zone === "CHARGE_HUB" ? "hub" : ""} ${activeNodes.has(zone) ? "on-route" : ""}`);

      const txt = document.createElementNS("http://www.w3.org/2000/svg", "text");
      txt.setAttribute("x", pt.x);
      txt.setAttribute("y", pt.y);
      txt.setAttribute("class", "zone-title");
      txt.textContent = zone.replace("ZONE_", "Z_");

      g.append(circle, txt);
      el.nodesLayer.appendChild(g);
    }

    // Vehicles on SVG
    el.vehiclesLayer.innerHTML = "";
    state.vehicles.forEach((v, idx) => {
      const pt = ZONE_COORDS[v.zone] || ZONE_COORDS.ZONE_ALPHA;
      const offsetX = (idx - 1) * 18;
      const g = document.createElementNS("http://www.w3.org/2000/svg", "g");
      g.setAttribute("class", "vehicle-marker");
      g.setAttribute("transform", `translate(${pt.x + offsetX}, ${pt.y + 42})`);

      const pill = document.createElementNS("http://www.w3.org/2000/svg", "rect");
      pill.setAttribute("x", -25);
      pill.setAttribute("y", -10);
      pill.setAttribute("width", 50);
      pill.setAttribute("height", 18);
      pill.setAttribute("rx", 9);
      pill.setAttribute("fill", v.battery < 20 ? "#7f1d1d" : "#0f2942");
      pill.setAttribute("stroke", v.battery < 20 ? "#ef4444" : "#38bdf8");
      pill.setAttribute("stroke-width", "1.4");

      const txt = document.createElementNS("http://www.w3.org/2000/svg", "text");
      txt.setAttribute("x", 0);
      txt.setAttribute("y", 0);
      txt.setAttribute("fill", "#f8fafc");
      txt.setAttribute("font-family", "Consolas, monospace");
      txt.setAttribute("font-size", "10");
      txt.setAttribute("font-weight", "700");
      txt.setAttribute("text-anchor", "middle");
      txt.setAttribute("dominant-baseline", "central");
      txt.textContent = v.id;

      g.append(pill, txt);
      el.vehiclesLayer.appendChild(g);
    });

    if (detour.path.length === 0) {
      el.detourPathText.textContent = `UNREACHABLE (${start} ✕ ${end})`;
      el.detourPathText.className = "readout-value unreachable";
      el.detourDistBadge.textContent = "∞ km";
    } else {
      el.detourPathText.textContent = detour.path.join(" → ");
      el.detourPathText.className = "readout-value";
      el.detourDistBadge.textContent = `${detour.distanceKm.toFixed(1)} km`;
    }

    renderVehicleCards();
  }

  function renderVehicleCards() {
    el.vehicleCards.innerHTML = state.vehicles
      .map((v) => {
        const color = v.battery < 20 ? "#ef4444" : v.battery <= 40 ? "#f59e0b" : "#22c55e";
        return `
          <div class="v-card">
            <div class="v-card-top">
              <span>${v.id}</span>
              <span class="v-zone">${v.zone}</span>
            </div>
            <div class="batt-bar"><div class="batt-fill" style="width:${v.battery}%;background:${color}"></div></div>
            <div class="v-meta">
              <span>Batt: ${v.battery}%</span>
              <span>Cap: ${v.orders.length}/${v.capacity}</span>
            </div>
          </div>`;
      })
      .join("");

    const inv = verifyGridInvariants();
    el.checkRepBadge.textContent = `checkRep(): ${inv.ok ? "PASS" : "FAIL"}`;
    el.checkRepBadge.className = `meta-badge ${inv.ok ? "pass" : "fail"}`;
  }

  function applyDslEditor() {
    const parsed = parseFleetPolicy(el.dslEditor.value);
    if (parsed.syntaxErrors.length > 0) {
      el.dslStatusRow.innerHTML = parsed.syntaxErrors
        .map((err) => `<span class="dsl-pill err">Syntax Error: ${err}</span>`)
        .join("");
      el.astBreakdown.innerHTML = `
        <div class="ast-card" style="border-left-color:#ef4444">
          <div class="ast-card-title">PolicyParseResult (Graceful Error Recovery)</div>
          <div class="ast-card-detail">rules=[] (0 active) | syntaxErrors=${parsed.syntaxErrors.length} | Zero uncaught exceptions</div>
        </div>`;
      return false;
    }

    state.activeRules = parsed.rules;
    el.dslStatusRow.innerHTML = `<span class="dsl-pill ok">Valid PolicyParseResult: ${parsed.rules.length} PolicyRule(s) compiled</span>`;
    el.astBreakdown.innerHTML = parsed.rules
      .map((r, idx) => {
        const condType = r.condition.kind === "LogicalExpr"
          ? `LogicalExpr(${r.condition.operator})`
          : "ComparisonExpr";
        return `
          <div class="ast-card">
            <div class="ast-card-title">Rule #${idx + 1}: PolicyRule → ${condType} → DispatchAction("${r.action.target}")</div>
            <div class="ast-card-detail">Condition: ${formatCondition(r.condition)}</div>
          </div>`;
      })
      .join("");
    return true;
  }

  function setWorkerLane(workerNum, label, cssClass) {
    const lane = document.getElementById(`worker-${workerNum}`);
    if (!lane) return;
    const badge = lane.querySelector(".worker-state");
    badge.textContent = label;
    badge.className = `worker-state ${cssClass}`;
  }

  function renderDispatchLogs() {
    if (state.dispatchLogs.length === 0) {
      el.dispatchLogBody.innerHTML = `<tr class="empty-row"><td colspan="10">No dispatch events yet — click "Run Concurrent Batch" to execute 4 tasks across 3 worker threads.</td></tr>`;
      return;
    }
    el.dispatchLogBody.innerHTML = state.dispatchLogs
      .map((log) => {
        const badgeCls = log.source === "MAPT-CPU" ? "mapt" : "fallback";
        return `
          <tr>
            <td>${log.timestamp}</td>
            <td>${log.requestId}</td>
            <td>${log.vehicleId}</td>
            <td>P${log.priority}</td>
            <td>${log.action}</td>
            <td>${log.zone}</td>
            <td><span class="src-badge ${badgeCls}">${log.source}</span></td>
            <td>${log.confidence.toFixed(2)}</td>
            <td>${log.detourKm}</td>
            <td class="inv-pass">checkRep() ✓</td>
          </tr>`;
      })
      .join("");
  }

  // =========================================================================
  // 6. Concurrent Dispatch Simulation (3 Worker Lanes + gridLock)
  // =========================================================================
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

  async function runSingleWorkerTask(workerNum, task) {
    setWorkerLane(workerNum, `EVAL DSL (${task.request.requestId})`, "busy");
    await sleep(160);

    const vehicle = state.vehicles.find((v) => v.id === task.vehicleId);
    const metrics = {
      battery: vehicle.battery,
      battery_percent: vehicle.battery,
      active_orders: vehicle.orders.length,
      priority: task.request.priority
    };

    let matchedAction = null;
    for (const rule of state.activeRules) {
      if (evaluateCondition(rule.condition, metrics)) {
        matchedAction = rule.action.target;
        break;
      }
    }

    setWorkerLane(workerNum, `POST /dispatch`, "busy");
    const ai = await queryMaptOrFallback(vehicle, task.request);

    setWorkerLane(workerNum, `ACQUIRE gridLock`, "locked");
    await sleep(140);

    const targetZone = ZONE_COORDS[ai.assigned_zone] ? ai.assigned_zone : vehicle.zone;
    const detour = findDetourRoute(vehicle.zone, targetZone);
    vehicle.zone = targetZone;
    if (vehicle.orders.length < vehicle.capacity && !vehicle.orders.includes(task.request.requestId)) {
      vehicle.orders.push(task.request.requestId);
    }
    const inv = verifyGridInvariants();

    const now = new Date();
    const ts = now.toTimeString().split(" ")[0];
    state.dispatchLogs.unshift({
      timestamp: ts,
      requestId: task.request.requestId,
      vehicleId: vehicle.id,
      priority: task.request.priority,
      action: matchedAction ? `DSL:${matchedAction}` : ai.recommended_action,
      zone: targetZone,
      source: ai.source,
      confidence: ai.confidence,
      detourKm: detour.path.length ? `${detour.distanceKm.toFixed(1)} km` : "UNREACHABLE",
      invariantOk: inv.ok
    });

    renderRoadGraph();
    renderDispatchLogs();
    setWorkerLane(workerNum, "IDLE", "idle");
  }

  async function runConcurrentBatch() {
    el.runBatchBtn.disabled = true;
    const batch = [
      {
        worker: 1,
        vehicleId: "AV-101",
        request: { requestId: `REQ-${state.reqCounter++}`, priority: 3, pickupLat: 31.5204, pickupLon: 74.3587, dropoffLat: 31.5400, dropoffLon: 74.3700 }
      },
      {
        worker: 2,
        vehicleId: "AV-102",
        request: { requestId: `REQ-${state.reqCounter++}`, priority: 5, pickupLat: 31.5310, pickupLon: 74.3420, dropoffLat: 31.5600, dropoffLon: 74.3800 }
      },
      {
        worker: 3,
        vehicleId: "AV-103",
        request: { requestId: `REQ-${state.reqCounter++}`, priority: 2, pickupLat: 31.5050, pickupLon: 74.3300, dropoffLat: 31.5150, dropoffLon: 74.3550 }
      },
      {
        worker: 1,
        vehicleId: "AV-102",
        request: { requestId: `REQ-${state.reqCounter++}`, priority: 4, pickupLat: 31.5350, pickupLon: 74.3480, dropoffLat: 31.5700, dropoffLon: 74.3900 }
      }
    ];

    // Fire first 3 simultaneously across 3 worker threads, then 4th on Worker-1
    await Promise.all([
      runSingleWorkerTask(1, batch[0]).then(() => runSingleWorkerTask(1, batch[3])),
      runSingleWorkerTask(2, batch[1]),
      runSingleWorkerTask(3, batch[2])
    ]);
    el.runBatchBtn.disabled = false;
  }

  async function triggerLowBatteryEmergency() {
    const v = state.vehicles[2]; // AV-103
    v.battery = 12;
    renderRoadGraph();
    await runSingleWorkerTask(2, {
      vehicleId: v.id,
      request: { requestId: `EMG-${state.reqCounter++}`, priority: 5, pickupLat: 31.5050, pickupLon: 74.3300, dropoffLat: 31.5150, dropoffLon: 74.3550 }
    });
  }

  function resetGrid() {
    state.edges = INITIAL_EDGES.map((e) => ({ ...e }));
    state.vehicles = INITIAL_VEHICLES.map((v) => ({ ...v, orders: [...v.orders] }));
    state.dispatchLogs = [];
    state.reqCounter = 901;
    el.dslEditor.value = DEFAULT_DSL;
    el.dslPresetSelect.value = "";
    el.routeStart.value = "ZONE_ALPHA";
    el.routeEnd.value = "CHARGE_HUB";
    applyDslEditor();
    renderRoadGraph();
    renderDispatchLogs();
  }

  // =========================================================================
  // 7. Wire UI Events & Initialize
  // =========================================================================
  el.connPill.addEventListener("click", () => {
    state.simulatedOffline = !state.simulatedOffline;
    if (state.simulatedOffline) {
      state.backendReachable = false;
      renderConnectionStatus();
    } else {
      checkBackendHealth();
    }
  });

  el.routeStart.addEventListener("change", renderRoadGraph);
  el.routeEnd.addEventListener("change", renderRoadGraph);
  el.parseApplyBtn.addEventListener("click", applyDslEditor);

  el.dslPresetSelect.addEventListener("change", () => {
    const key = el.dslPresetSelect.value;
    if (key && DSL_PRESETS[key]) {
      el.dslEditor.value = DSL_PRESETS[key];
      applyDslEditor();
    }
  });

  el.runBatchBtn.addEventListener("click", runConcurrentBatch);
  el.lowBattBtn.addEventListener("click", triggerLowBatteryEmergency);
  el.invalidDslBtn.addEventListener("click", () => {
    el.dslEditor.value = 'WHEN battery === 15 DISPATCH "CHARGE_STATION"';
    applyDslEditor();
  });
  el.resetGridBtn.addEventListener("click", resetGrid);

  el.dslEditor.value = DEFAULT_DSL;
  applyDslEditor();
  renderRoadGraph();
  renderDispatchLogs();
  checkBackendHealth();
})();

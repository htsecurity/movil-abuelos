/*
 * AbueloOS · panel de la lista de espera (solo para quien gestiona el proyecto).
 * Sin librerías: fetch() a Supabase y nada más.
 * Seguridad: todos los datos se pintan con textContent / createElement (nunca innerHTML),
 * la sesión vive solo en sessionStorage y se borra al salir o al cerrar la pestaña.
 */
(function () {
  'use strict';

  if (window.top !== window.self) { document.documentElement.hidden = true; return; }

  var cfg = window.ABUELOOS_WAITLIST || {};
  var SUPA = String(cfg.supabaseUrl || '').trim().replace(/\/+$/, '');
  var KEY = String(cfg.supabaseKey || '').trim();
  var REPO = /^https:\/\/[^\s"<>]+$/.test(String(cfg.repoUrl || '')) ? String(cfg.repoUrl).replace(/\/+$/, '')
    : 'https://github.com/htsecurity/movil-abuelos';
  var URL_OK = /^https:\/\/[a-z0-9.-]+(:\d+)?$/i.test(SUPA) || /^http:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(SUPA);
  var CONFIGURED = !!(SUPA && KEY && URL_OK);

  var STORE = 'abueloos-waitlist-admin';
  var REFRESH_MS = 60000;
  var DAY_MS = 86400000;

  var FOR_WHOM = { madre_padre: 'Su madre o su padre', abuela_abuelo: 'Su abuela o su abuelo', otra_persona: 'Otra persona' };
  var ANDROID = { usa_el_suyo: 'Usará su Android', quiere_uno_nuevo: 'Quiere uno nuevo', no_lo_se: 'No lo sabe' };
  var CONTACT = { correo: 'Por correo', llamada: 'Con una llamada', whatsapp: 'Por WhatsApp' };
  var NONE = 'Sin responder';

  var rows = [];
  var lastLoaded = 0;
  var loading = false;
  var refreshing = null;

  function $(id) { return document.getElementById(id); }
  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = String(text);
    return e;
  }
  function svg(tag, attrs) {
    var e = document.createElementNS('http://www.w3.org/2000/svg', tag);
    for (var k in attrs) if (Object.prototype.hasOwnProperty.call(attrs, k)) e.setAttribute(k, String(attrs[k]));
    return e;
  }
  function clear(node) { while (node.firstChild) node.removeChild(node.firstChild); }
  function fmtInt(n) { return Number(n).toLocaleString('es-ES'); }

  // ---------- Vistas y mensajes ----------
  var VIEWS = ['view-noconfig', 'view-login', 'view-noaccess', 'view-dash'];
  function show(id) {
    VIEWS.forEach(function (v) { $(v).hidden = v !== id; });
    var s = getSession();
    $('who').hidden = !(s && (id === 'view-dash' || id === 'view-noaccess'));
    $('who-email').textContent = s ? (s.email || 'Sesión iniciada') : '';
  }
  function say(target, text, kind) {
    var p = $(target);
    p.dataset.pending = text || '';
    if (!text) { p.hidden = true; p.textContent = ''; return; }
    p.className = 'msg' + (kind ? ' ' + kind : '');
    // Show the live region first, then fill it, so screen readers announce the text.
    var wasHidden = p.hidden;
    p.hidden = false;
    if (wasHidden) {
      p.textContent = '';
      setTimeout(function () { if (p.dataset.pending === text) p.textContent = text; }, 50);
    } else {
      p.textContent = text;
    }
  }
  function msg(text, kind) { say('msg', text, kind); }

  // ---------- Sesión (solo sessionStorage) ----------
  function getSession() {
    try {
      var s = JSON.parse(sessionStorage.getItem(STORE) || 'null');
      return s && typeof s.access_token === 'string' ? s : null;
    } catch (e) { return null; }
  }
  function saveSession(s) { sessionStorage.setItem(STORE, JSON.stringify(s)); }
  function dropSession() { sessionStorage.removeItem(STORE); }

  function jwtClaims(token) {
    try {
      var part = String(token).split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
      part += '===='.slice(0, (4 - part.length % 4) % 4);
      var bin = atob(part), bytes = new Uint8Array(bin.length);
      for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
      return JSON.parse(new TextDecoder().decode(bytes)) || {};
    } catch (e) { return {}; }
  }
  function sessionFrom(accessToken, refreshToken, expiresIn, expiresAt, email) {
    var claims = jwtClaims(accessToken);
    var exp = expiresAt ? expiresAt * 1000
      : claims.exp ? claims.exp * 1000
      : Date.now() + (expiresIn > 0 ? expiresIn : 3600) * 1000;
    return { access_token: accessToken, refresh_token: refreshToken || '', expires_at: exp, email: email || claims.email || '' };
  }

  // Lee lo que deja el enlace mágico en la dirección (#access_token=… o #error=…) y lo quita.
  function takeHash() {
    var h = location.hash;
    if (!h || h.length < 2) return null;
    var p = new URLSearchParams(h.slice(1));
    if (!p.has('access_token') && !p.has('error') && !p.has('error_code') && !p.has('error_description')) return null;
    history.replaceState(null, '', location.pathname + location.search);
    if (p.has('error') || p.has('error_code') || p.has('error_description')) {
      return { error: p.get('error_code') || p.get('error') || '', description: p.get('error_description') || '' };
    }
    var at = p.get('access_token');
    if (!at) return null;
    return { session: sessionFrom(at, p.get('refresh_token'), parseInt(p.get('expires_in') || '0', 10), parseInt(p.get('expires_at') || '0', 10)) };
  }

  // ---------- Peticiones ----------
  function headers(bearer) {
    var h = { 'apikey': KEY, 'Content-Type': 'application/json' };
    if (bearer) h.Authorization = 'Bearer ' + bearer;
    else if (KEY.indexOf('eyJ') === 0) h.Authorization = 'Bearer ' + KEY;
    return h;
  }

  function AuthError() {}

  function refreshSession() {
    if (refreshing) return refreshing;
    var s = getSession();
    if (!s || !s.refresh_token) return Promise.resolve(null);
    refreshing = fetch(SUPA + '/auth/v1/token?grant_type=refresh_token', {
      method: 'POST', headers: headers(), body: JSON.stringify({ refresh_token: s.refresh_token })
    }).then(function (r) {
      return r.ok ? r.json() : null;
    }).then(function (j) {
      if (!j || typeof j.access_token !== 'string') return null;
      var ns = sessionFrom(j.access_token, j.refresh_token || s.refresh_token, j.expires_in, j.expires_at,
        (j.user && j.user.email) || '');
      if (!ns.email) ns.email = s.email;
      saveSession(ns);
      return ns;
    }).catch(function () { return null; }).then(function (ns) {
      refreshing = null;
      return ns;
    });
    return refreshing;
  }

  // Llama a una función de la base de datos con el token del usuario.
  // Un 401 renueva el token una vez; si vuelve a fallar, se cierra la sesión.
  async function rpc(name, body) {
    var s = getSession();
    if (!s) throw new AuthError();
    if (s.expires_at - Date.now() < 60000) {
      s = await refreshSession();
      if (!s) throw new AuthError();
    }
    var call = function (tok) {
      return fetch(SUPA + '/rest/v1/rpc/' + name, { method: 'POST', headers: headers(tok), body: JSON.stringify(body || {}) });
    };
    var r = await call(s.access_token);
    if (r.status === 401) {
      s = await refreshSession();
      if (!s) throw new AuthError();
      r = await call(s.access_token);
      if (r.status === 401) throw new AuthError();
    }
    return r;
  }

  async function readJson(r) {
    try { return await r.json(); } catch (e) { return null; }
  }

  // ---------- Entrar / salir ----------
  function redirectUrl() { return location.origin + location.pathname; }

  var cooldownTimer = null;
  function cooldown(seconds) {
    var btn = $('btn-login'), left = seconds;
    clearInterval(cooldownTimer);
    btn.disabled = true;
    btn.textContent = 'Reenviar en ' + left + ' s';
    cooldownTimer = setInterval(function () {
      left -= 1;
      if (left <= 0) { clearInterval(cooldownTimer); btn.disabled = false; btn.textContent = 'Enviarme el enlace'; }
      else btn.textContent = 'Reenviar en ' + left + ' s';
    }, 1000);
  }

  async function onLogin(ev) {
    ev.preventDefault();
    var input = $('login-email');
    var email = input.value.trim().toLowerCase();
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254) {
      say('login-status', 'Escribe un correo válido, por ejemplo nombre@ejemplo.com.', 'error');
      input.focus();
      return;
    }
    var btn = $('btn-login');
    btn.disabled = true;
    say('login-status', 'Enviando…');
    try {
      var r = await fetch(SUPA + '/auth/v1/otp?redirect_to=' + encodeURIComponent(redirectUrl()), {
        method: 'POST', headers: headers(), body: JSON.stringify({ email: email, create_user: false })
      });
      if (r.ok) {
        say('login-status', 'Listo. Si ' + email + ' tiene acceso, te llegará un correo con un enlace. ' +
          'Ábrelo en este mismo navegador. Mira también en «Spam».', 'ok');
        cooldown(60);
        return;
      }
      var j = await readJson(r) || {};
      var code = String(j.error_code || j.code || j.error || '');
      var text = String(j.msg || j.message || j.error_description || '');
      if (r.status === 429 || /rate/i.test(code)) {
        say('login-status', 'Has pedido demasiados enlaces seguidos. Espera un minuto y vuelve a probar.', 'error');
        cooldown(60);
        return;
      }
      if (/otp_disabled|signup|not.?found|user_not_found/i.test(code + ' ' + text)) {
        say('login-status', 'Ese correo no tiene cuenta en este proyecto. Créala en Supabase ' +
          '(Authentication → Users) y añádelo a la tabla waitlist_admins.', 'error');
      } else if (/redirect/i.test(code + ' ' + text)) {
        say('login-status', 'Supabase no acepta esta página como destino. Añade ' + redirectUrl() +
          ' en Authentication → URL Configuration → Redirect URLs.', 'error');
      } else {
        say('login-status', 'No se pudo enviar el enlace (error ' + r.status + '). Prueba otra vez en un rato.', 'error');
      }
      btn.disabled = false;
    } catch (e) {
      say('login-status', 'No se pudo conectar. Revisa tu conexión a internet y vuelve a probar.', 'error');
      btn.disabled = false;
    }
  }

  function wipeData() {
    rows = [];
    lastLoaded = 0;
    ['tbody', 'chart', 'chart-tbody', 'b-pref', 'b-who', 'b-android', 'b-prov', 'b-src'].forEach(function (id) { clear($(id)); });
    $('search').value = '';
  }

  async function logout(reason) {
    var s = getSession();
    dropSession();
    wipeData();
    msg('');
    show('view-login');
    if (reason === 'expired') say('login-status', 'Tu sesión ha caducado. Pide un enlace nuevo para volver a entrar.', 'error');
    else say('login-status', 'Has salido del panel.', 'ok');
    if (s && reason === 'user') {
      try { await fetch(SUPA + '/auth/v1/logout', { method: 'POST', headers: headers(s.access_token) }); } catch (e) { /* da igual */ }
    }
  }

  // ---------- Datos ----------
  function str(v, max) {
    if (v == null) return '';
    return String(v).slice(0, max || 300);
  }
  function normalise(r) {
    var d = new Date(r && r.created_at);
    return {
      id: r && r.id,
      created: isNaN(d) ? new Date(0) : d,
      email: str(r && r.email, 254),
      phone: /^\+[1-9]\d{7,14}$/.test(str(r && r.phone, 20)) ? str(r && r.phone, 20) : '',
      contact_pref: str(r && r.contact_pref, 20),
      name: str(r && r.name, 80),
      province: str(r && r.province, 60),
      for_whom: str(r && r.for_whom, 40),
      has_android: str(r && r.has_android, 40),
      source: str(r && r.source, 60)
    };
  }
  function label(map, v) { return v ? (map[v] || v) : NONE; }
  // +34600111222 -> +34 600 111 222; otros países tal cual.
  function fmtPhone(p) {
    var m = /^\+34(\d{3})(\d{3})(\d{3})$/.exec(p || '');
    return m ? '+34 ' + m[1] + ' ' + m[2] + ' ' + m[3] : (p || '');
  }
  function who(r) { return r.email || fmtPhone(r.phone) || 'esta persona'; }

  async function load(opts) {
    if (loading) return;
    loading = true;
    var btn = $('btn-refresh');
    btn.disabled = true;
    btn.textContent = 'Actualizando…';
    try {
      var r = await rpc('waitlist_admin_list', {});
      var data = await readJson(r);
      if (!r.ok || !Array.isArray(data)) {
        if (r.status >= 500) {
          show('view-dash');
          msg('Supabase ha dado un error (' + r.status + '). Prueba otra vez en un rato.', 'error');
        } else if (r.status === 404) {
          wipeData();
          show('view-noaccess');
          msg('No se encuentra la función waitlist_admin_list. ¿Has ejecutado el script SQL de la lista de espera?', 'error');
        } else {
          wipeData();
          msg('');
          show('view-noaccess');
        }
        return;
      }
      rows = data.map(normalise).sort(function (a, b) { return b.created - a.created; });
      lastLoaded = Date.now();
      show('view-dash');
      render();
      if (!opts || !opts.keepMsg) msg('');
    } catch (e) {
      if (e instanceof AuthError) { await logout('expired'); return; }
      msg('No se pudo conectar con Supabase. Revisa tu conexión y pulsa «Actualizar».', 'error');
    } finally {
      loading = false;
      btn.disabled = false;
      btn.textContent = 'Actualizar';
    }
  }

  // ---------- Pintar ----------
  function dayKey(d) {
    return d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0');
  }

  function render() {
    var now = Date.now();
    $('stat-total').textContent = fmtInt(rows.length);
    $('stat-24h').textContent = fmtInt(rows.filter(function (r) { return now - r.created <= DAY_MS; }).length);
    $('stat-7d').textContent = fmtInt(rows.filter(function (r) { return now - r.created <= 7 * DAY_MS; }).length);
    $('updated').textContent = 'Actualizado a las ' +
      new Date(lastLoaded).toLocaleTimeString('es-ES', { hour: '2-digit', minute: '2-digit' }) +
      '. Se actualiza solo cada minuto.';
    renderChart();
    renderBars('b-pref', count(function (r) {
      if (r.contact_pref) return label(CONTACT, r.contact_pref);
      return r.email && r.phone ? 'Sin preferencia (dejó los dos)' : r.phone ? 'Sin preferencia (solo teléfono)' : 'Sin preferencia (solo correo)';
    }), 0);
    renderBars('b-who', count(function (r) { return label(FOR_WHOM, r.for_whom); }), 0);
    renderBars('b-android', count(function (r) { return label(ANDROID, r.has_android); }), 0);
    renderBars('b-prov', count(function (r) { return r.province || 'Sin indicar'; }), 10);
    renderBars('b-src', count(function (r) { return r.source || 'Sin indicar'; }), 10);
    renderTable();
  }

  function count(fn) {
    var m = new Map();
    rows.forEach(function (r) { var k = fn(r); m.set(k, (m.get(k) || 0) + 1); });
    return Array.from(m, function (e) { return { label: e[0], n: e[1] }; })
      .sort(function (a, b) { return b.n - a.n || a.label.localeCompare(b.label, 'es'); });
  }

  function renderBars(id, entries, top) {
    var ul = $(id);
    clear(ul);
    if (!entries.length) { ul.appendChild(el('li', 'none', 'Sin datos todavía.')); return; }
    var total = rows.length || 1;
    var list = entries;
    if (top && entries.length > top) {
      list = entries.slice(0, top);
      var rest = entries.slice(top).reduce(function (s, e) { return s + e.n; }, 0);
      list.push({ label: 'Otras (' + (entries.length - top) + ')', n: rest });
    }
    var max = list.reduce(function (m, e) { return Math.max(m, e.n); }, 1);
    list.forEach(function (e) {
      var li = el('li');
      var head = el('div', 'bar-head');
      head.appendChild(el('span', 'bar-label', e.label));
      head.appendChild(el('span', 'bar-num', fmtInt(e.n) + ' · ' + Math.round(e.n * 100 / total) + ' %'));
      var track = el('div', 'bar-track');
      track.setAttribute('aria-hidden', 'true');
      var fill = el('div', 'bar-fill');
      fill.style.width = (e.n * 100 / max).toFixed(1) + '%';
      track.appendChild(fill);
      li.appendChild(head);
      li.appendChild(track);
      ul.appendChild(li);
    });
  }

  function niceStep(max) {
    if (max <= 4) return 1;
    var raw = max / 4, pow = Math.pow(10, Math.floor(Math.log10(raw))), f = raw / pow;
    return (f <= 1 ? 1 : f <= 2 ? 2 : f <= 5 ? 5 : 10) * pow;
  }

  function renderChart() {
    var box = $('chart'), tbody = $('chart-tbody');
    clear(box);
    clear(tbody);
    var days = [], counts = new Map(), today = new Date();
    today.setHours(12, 0, 0, 0);
    for (var i = 29; i >= 0; i--) {
      var d = new Date(today.getTime());
      d.setDate(today.getDate() - i);
      days.push(d);
      counts.set(dayKey(d), 0);
    }
    rows.forEach(function (r) {
      var k = dayKey(r.created);
      if (counts.has(k)) counts.set(k, counts.get(k) + 1);
    });
    var vals = days.map(function (d) { return counts.get(dayKey(d)); });
    var max = Math.max.apply(null, vals);
    var sum = vals.reduce(function (a, b) { return a + b; }, 0);
    var step = niceStep(max), ymax = Math.max(step, Math.ceil(max / step) * step);

    var W = Math.max(300, Math.round(box.clientWidth || 720)), H = 230, L = 36, R = 8, T = 22, B = 30;
    var plotW = W - L - R, plotH = H - T - B, slot = plotW / days.length;
    var bw = Math.min(24, slot - 2);
    var fmtLong = function (d) { return d.toLocaleDateString('es-ES', { weekday: 'long', day: 'numeric', month: 'long' }); };
    var fmtShort = function (d) { return d.toLocaleDateString('es-ES', { day: 'numeric', month: 'short' }); };

    var maxIdx = vals.lastIndexOf(max);
    var root = svg('svg', { viewBox: '0 0 ' + W + ' ' + H, role: 'img', 'aria-labelledby': 'chart-svg-title chart-svg-desc' });
    var t = svg('title', { id: 'chart-svg-title' }); t.textContent = 'Altas por día en los últimos 30 días';
    var desc = svg('desc', { id: 'chart-svg-desc' });
    desc.textContent = sum === 0 ? 'No hay altas en estos 30 días.'
      : 'En total ' + sum + ' altas. El día con más fue el ' + fmtLong(days[maxIdx]) + ', con ' + max + '. ' +
        'Los datos de cada día están en la tabla de debajo.';
    root.appendChild(t);
    root.appendChild(desc);

    for (var v = 0; v <= ymax; v += step) {
      var y = T + plotH - (v / ymax) * plotH;
      root.appendChild(svg('line', { x1: L, x2: W - R, y1: y, y2: y, 'class': v === 0 ? 'base-line' : 'grid-line' }));
      var lab = svg('text', { x: L - 8, y: y + 4, 'text-anchor': 'end', 'class': 'axis' });
      lab.textContent = fmtInt(v);
      root.appendChild(lab);
    }

    var tip = $('tip');
    days.forEach(function (d, idx) {
      var n = vals[idx];
      var cx = L + slot * idx + slot / 2, x = cx - bw / 2, base = T + plotH;
      var h = (n / ymax) * plotH;
      var bar = null;
      if (n > 0) {
        var top = base - h, rr = Math.min(4, h, bw / 2);
        bar = svg('path', {
          'class': 'bar',
          d: 'M' + x + ',' + base + 'V' + (top + rr) + 'Q' + x + ',' + top + ' ' + (x + rr) + ',' + top +
             'H' + (x + bw - rr) + 'Q' + (x + bw) + ',' + top + ' ' + (x + bw) + ',' + (top + rr) + 'V' + base + 'Z'
        });
        root.appendChild(bar);
      }
      if (idx === maxIdx && max > 0) {
        var vl = svg('text', { x: cx, y: base - h - 6, 'text-anchor': 'middle', 'class': 'val' });
        vl.textContent = fmtInt(max);
        root.appendChild(vl);
      }
      if (idx === days.length - 1 || (days.length - 1 - idx) % 7 === 0) {
        var xl = svg('text', { x: cx, y: H - 8, 'text-anchor': idx === days.length - 1 ? 'end' : 'middle', 'class': 'axis' });
        if (idx === days.length - 1) xl.setAttribute('x', String(Math.min(W - R, cx + bw / 2)));
        xl.textContent = idx === days.length - 1 ? 'hoy' : fmtShort(d);
        root.appendChild(xl);
      }
      var tipText = fmtLong(d) + ': ' + (n === 1 ? '1 alta' : fmtInt(n) + ' altas');
      var hit = svg('rect', { 'class': 'hit', x: L + slot * idx, y: T, width: slot, height: plotH });
      hit.addEventListener('mouseenter', function () {
        if (bar) bar.classList.add('on');
        tip.textContent = tipText;
        tip.hidden = false;
      });
      hit.addEventListener('mousemove', function (e) {
        var tw = tip.offsetWidth;
        tip.style.left = Math.max(4, Math.min(window.innerWidth - tw - 4, e.clientX - tw / 2)) + 'px';
        tip.style.top = Math.max(4, e.clientY - 44) + 'px';
      });
      hit.addEventListener('mouseleave', function () {
        if (bar) bar.classList.remove('on');
        tip.hidden = true;
      });
      root.appendChild(hit);

      var tr = el('tr');
      tr.appendChild(el('td', null, fmtLong(d)));
      tr.appendChild(el('td', null, fmtInt(n)));
      tbody.insertBefore(tr, tbody.firstChild);
    });
    box.appendChild(root);
  }

  function fmtDate(d) {
    return d.toLocaleString('es-ES', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' });
  }

  function haystack(r) {
    return [r.email, r.phone, fmtPhone(r.phone), r.name, r.province, r.source, label(CONTACT, r.contact_pref),
      label(FOR_WHOM, r.for_whom), label(ANDROID, r.has_android), fmtDate(r.created)]
      .join(' ').toLowerCase();
  }
  function fold(s) { return s.normalize('NFD').replace(/[̀-ͯ]/g, ''); }

  function filtered() {
    var q = fold($('search').value.trim().toLowerCase());
    if (!q) return rows;
    var words = q.split(/\s+/);
    return rows.filter(function (r) {
      var h = fold(haystack(r));
      return words.every(function (w) { return h.indexOf(w) !== -1; });
    });
  }

  function renderTable() {
    var tbody = $('tbody');
    clear(tbody);
    var list = filtered();
    var frag = document.createDocumentFragment();
    list.forEach(function (r) {
      var tr = el('tr');
      tr.appendChild(el('td', 'date', fmtDate(r.created)));
      tr.appendChild(el('td', 'email', r.email || '—'));
      var tdp = el('td', 'phone');
      if (r.phone) {
        var call = el('a', null, fmtPhone(r.phone));
        call.href = 'tel:' + r.phone;
        tdp.appendChild(call);
        var wa = el('a', 'wa', 'WhatsApp');
        wa.href = 'https://wa.me/' + r.phone.slice(1);
        wa.target = '_blank';
        wa.rel = 'noopener noreferrer';
        wa.setAttribute('aria-label', 'Abrir WhatsApp con ' + fmtPhone(r.phone));
        tdp.appendChild(document.createTextNode(' '));
        tdp.appendChild(wa);
      } else {
        tdp.textContent = '—';
      }
      tr.appendChild(tdp);
      tr.appendChild(el('td', null, r.contact_pref ? label(CONTACT, r.contact_pref) : '—'));
      tr.appendChild(el('td', null, r.name || '—'));
      tr.appendChild(el('td', null, r.province || '—'));
      tr.appendChild(el('td', null, r.for_whom ? label(FOR_WHOM, r.for_whom) : '—'));
      tr.appendChild(el('td', null, r.has_android ? label(ANDROID, r.has_android) : '—'));
      tr.appendChild(el('td', null, r.source || '—'));
      var td = el('td', 'act');
      var b = el('button', 'btn btn-small btn-del', 'Borrar');
      b.type = 'button';
      b.setAttribute('aria-label', 'Borrar a ' + who(r));
      b.addEventListener('click', function () { removeRow(r, b); });
      td.appendChild(b);
      tr.appendChild(td);
      frag.appendChild(tr);
    });
    tbody.appendChild(frag);
    $('empty').hidden = rows.length > 0;
    $('search-count').textContent = rows.length === 0 ? ''
      : list.length === rows.length ? 'Mostrando las ' + fmtInt(rows.length) + ' personas.'
      : 'Mostrando ' + fmtInt(list.length) + ' de ' + fmtInt(rows.length) + '.';
  }

  async function removeRow(r, btn) {
    if (!window.confirm('¿Borrar a ' + who(r) + ' de la lista de espera?\n\nSe borran todos sus datos y no se puede deshacer.')) return;
    btn.disabled = true;
    try {
      var res = await rpc('waitlist_admin_delete', { p_id: r.id });
      var ok = await readJson(res);
      if (res.ok && ok === true) msg('Borrado: ' + who(r) + '.', 'ok');
      else if (res.ok) msg('No se encontró a ' + who(r) + ' (quizá ya estaba borrado).', 'error');
      else msg('No se pudo borrar a ' + who(r) + ' (error ' + res.status + ').', 'error');
    } catch (e) {
      if (e instanceof AuthError) { await logout('expired'); return; }
      msg('No se pudo conectar para borrar. Prueba otra vez.', 'error');
    }
    await load({ keepMsg: true });
  }

  // ---------- Copiar correos y CSV ----------
  function allEmails() {
    var seen = new Set(), out = [];
    rows.forEach(function (r) {
      var e = r.email.trim();
      if (e && !seen.has(e.toLowerCase())) { seen.add(e.toLowerCase()); out.push(e); }
    });
    return out;
  }

  function allPhones() {
    var seen = new Set(), out = [];
    rows.forEach(function (r) {
      if (r.phone && !seen.has(r.phone)) { seen.add(r.phone); out.push(r.phone); }
    });
    return out;
  }

  async function copyText(text) {
    var ok = false;
    try { await navigator.clipboard.writeText(text); ok = true; } catch (e) {
      var ta = el('textarea');
      ta.value = text;
      ta.setAttribute('readonly', '');
      ta.className = 'sr-only';
      document.body.appendChild(ta);
      ta.select();
      try { ok = document.execCommand('copy'); } catch (e2) { ok = false; }
      document.body.removeChild(ta);
    }
    return ok;
  }

  async function copyEmails() {
    var list = allEmails();
    if (!list.length) { msg('No hay correos que copiar todavía.', 'error'); return; }
    if (await copyText(list.join(', '))) msg('Copiados ' + fmtInt(list.length) + ' correos. Pégalos en el campo «CCO» (copia oculta) para que nadie vea los correos de los demás.', 'ok');
    else msg('El navegador no dejó copiar. Usa «Descargar CSV» en su lugar.', 'error');
  }

  async function copyPhones() {
    var list = allPhones();
    if (!list.length) { msg('No hay teléfonos que copiar todavía.', 'error'); return; }
    if (await copyText(list.join('\n'))) msg('Copiados ' + fmtInt(list.length) + ' teléfonos, uno por línea. Si escribes por WhatsApp, hazlo uno a uno o con una lista de difusión, nunca en un grupo: en un grupo todos ven el número de los demás.', 'ok');
    else msg('El navegador no dejó copiar. Usa «Descargar CSV» en su lugar.', 'error');
  }

  // Cada celda va entre comillas; si empieza por = + - @ tabulador o retorno se le pone ' delante
  // para que Excel no la ejecute como fórmula.
  function csvCell(v) {
    var s = v == null ? '' : String(v);
    if (/^[=+\-@\t\r]/.test(s)) s = "'" + s;
    return '"' + s.replace(/"/g, '""') + '"';
  }

  function downloadCsv() {
    if (!rows.length) { msg('No hay datos que descargar todavía.', 'error'); return; }
    var head = ['Fecha', 'Correo', 'Teléfono', 'Prefiere', 'Nombre', 'Provincia', 'Para quién', 'Android', 'Fuente'];
    var lines = [head.map(csvCell).join(';')];
    rows.forEach(function (r) {
      lines.push([
        dayKey(r.created) + ' ' + String(r.created.getHours()).padStart(2, '0') + ':' + String(r.created.getMinutes()).padStart(2, '0'),
        r.email, fmtPhone(r.phone), r.contact_pref ? label(CONTACT, r.contact_pref) : '', r.name, r.province,
        r.for_whom ? label(FOR_WHOM, r.for_whom) : '',
        r.has_android ? label(ANDROID, r.has_android) : '',
        r.source
      ].map(csvCell).join(';'));
    });
    var blob = new Blob(['﻿' + lines.join('\r\n') + '\r\n'], { type: 'text/csv;charset=utf-8' });
    var url = URL.createObjectURL(blob);
    var a = el('a');
    a.href = url;
    a.download = 'lista-espera-abueloos-' + dayKey(new Date()) + '.csv';
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    setTimeout(function () { URL.revokeObjectURL(url); }, 10000);
    msg('Descargado el CSV con ' + fmtInt(rows.length) + ' personas. Guárdalo en un sitio seguro.', 'ok');
  }

  // ---------- Arranque ----------
  function start() {
    $('link-readme').href = REPO + '/blob/main/supabase/waitlist.sql';

    if (!CONFIGURED) {
      if (SUPA && !URL_OK) {
        $('noconfig-detail').textContent = 'La dirección de Supabase de config.js no es válida: debe empezar por https://.';
        $('noconfig-detail').hidden = false;
      }
      show('view-noconfig');
      return;
    }

    $('form-login').addEventListener('submit', onLogin);
    $('btn-logout').addEventListener('click', function () { logout('user'); });
    $('btn-retry').addEventListener('click', function () { load(); });
    $('btn-refresh').addEventListener('click', function () { load(); });
    $('btn-copy').addEventListener('click', copyEmails);
    $('btn-copy-phones').addEventListener('click', copyPhones);
    $('btn-csv').addEventListener('click', downloadCsv);
    var resizeTimer = null, lastWidth = $('chart').clientWidth;
    window.addEventListener('resize', function () {
      clearTimeout(resizeTimer);
      resizeTimer = setTimeout(function () {
        var w = $('chart').clientWidth;
        if (!$('view-dash').hidden && w && Math.abs(w - lastWidth) > 8) { lastWidth = w; renderChart(); }
      }, 150);
    });
    var searchTimer = null;
    $('search').addEventListener('input', function () {
      clearTimeout(searchTimer);
      searchTimer = setTimeout(renderTable, 120);
    });

    setInterval(function () {
      if (document.visibilityState === 'visible' && getSession() && !$('view-dash').hidden) load({ keepMsg: true });
    }, REFRESH_MS);
    document.addEventListener('visibilitychange', function () {
      if (document.visibilityState === 'visible' && getSession() && !$('view-dash').hidden &&
          Date.now() - lastLoaded > REFRESH_MS) load({ keepMsg: true });
    });

    window.addEventListener('hashchange', function () { if (handleLink()) enter(); });
    if (handleLink() !== false) enter();
  }

  // Devuelve false si el enlace traía un error (ya mostrado), true si traía sesión, null si no traía nada.
  function handleLink() {
    var fromLink = takeHash();
    if (!fromLink) return null;
    if (fromLink.error != null) {
      dropSession();
      wipeData();
      msg('');
      show('view-login');
      var expired = /expired|otp_expired|invalid/i.test(fromLink.error + ' ' + fromLink.description);
      say('login-status', expired
        ? 'El enlace ha caducado o ya se usó. Pide uno nuevo: llega en un momento.'
        : 'No se pudo entrar con ese enlace. Pide uno nuevo.',
        'error');
      return false;
    }
    wipeData();
    saveSession(fromLink.session);
    return true;
  }

  function enter() {
    if (getSession()) {
      say('login-status', '');
      show('view-dash');
      load();
    } else {
      show('view-login');
    }
  }

  start();
})();

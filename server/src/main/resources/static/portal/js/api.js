const API_BASE = window.location.origin; // same server — no CORS needed

/* ═══════════════ session ═══════════════ */
function getToken() { return localStorage.getItem('vd_token'); }
function getProfile() {
    try {
        const raw = localStorage.getItem('vd_profile');
        return raw ? JSON.parse(raw) : null;
    } catch (e) { return null; }
}
function saveSession(token, profile) {
    localStorage.setItem('vd_token', token);
    localStorage.setItem('vd_profile', JSON.stringify(profile));
}
function clearSession() {
    localStorage.removeItem('vd_token');
    localStorage.removeItem('vd_profile');
}
function requireLogin() {
    if (!getToken()) window.location.href = '/portal/login.html';
}

/** A message shown once on the login page (e.g. "session ended"). */
function setFlash(message) { try { sessionStorage.setItem('vd_flash', message); } catch (e) {} }
function takeFlash() {
    try {
        const m = sessionStorage.getItem('vd_flash');
        sessionStorage.removeItem('vd_flash');
        return m;
    } catch (e) { return null; }
}

let vdSessionEnding = false;
function endSession(message) {
    if (vdSessionEnding) return;
    vdSessionEnding = true;
    clearSession();
    setFlash(message || 'Your session has ended. Please sign in again.');
    window.location.href = '/portal/login.html';
}

/** Signs out on the server too, so the token cannot be reused. */
async function logout() {
    try {
        if (getToken()) {
            await fetch(API_BASE + '/api/employee/auth/logout', {
                method: 'POST',
                headers: { 'Authorization': 'Bearer ' + getToken() }
            });
        }
    } catch (e) { /* server unreachable — still sign out locally */ }
    clearSession();
    window.location.href = '/portal/login.html';
}

/* ═══════════════ small helpers ═══════════════ */
function esc(s) {
    if (s == null) return '';
    return String(s)
        .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

/** Server stamps look like "2026-12-14 10:30:00" or "2026-12-14" (already IST). Parsed without any timezone shift. */
function parseStamp(s) {
    if (!s) return null;
    const m = /^(\d{4})-(\d{2})-(\d{2})(?:[ T](\d{2}):(\d{2})(?::(\d{2}))?)?/.exec(String(s).trim());
    if (!m) return null;
    return new Date(+m[1], +m[2] - 1, +m[3], +(m[4] || 0), +(m[5] || 0), +(m[6] || 0));
}
const VD_PAD = n => String(n).padStart(2, '0');
/** → 14-12-2026 */
function fmtDate(s) {
    const d = parseStamp(s);
    return d ? VD_PAD(d.getDate()) + '-' + VD_PAD(d.getMonth() + 1) + '-' + d.getFullYear() : '-';
}
/** → 14-12-2026 10:30 AM */
function fmtDateTime(s) {
    const d = parseStamp(s);
    if (!d) return '-';
    let h = d.getHours();
    const ap = h >= 12 ? 'PM' : 'AM';
    h = h % 12 || 12;
    return fmtDate(s) + ' ' + VD_PAD(h) + ':' + VD_PAD(d.getMinutes()) + ' ' + ap;
}

/** Reads a response body as JSON; {} when it is not JSON. */
async function apiJson(resp) {
    try { return await resp.json(); } catch (e) { return {}; }
}
/** The server's message for a failed response, or the fallback. */
async function apiMessage(resp, fallback) {
    try {
        const text = await resp.clone().text();
        try {
            const j = JSON.parse(text);
            if (j && j.message) return j.message;
        } catch (e) { /* not JSON */ }
        if (text && text.length < 300 && !text.trim().startsWith('<')) return text;
    } catch (e) { /* ignore */ }
    return fallback || ('Server returned ' + resp.status + '.');
}

/* ═══════════════ toasts (success) ═══════════════ */
/** kind: 'ok' (default, green) | 'info' (blue) | 'attn' (amber) */
function toast(message, kind) {
    let wrap = document.querySelector('.toast-wrap');
    if (!wrap) {
        wrap = document.createElement('div');
        wrap.className = 'toast-wrap';
        document.body.appendChild(wrap);
    }
    const t = document.createElement('div');
    t.className = 'toast' + (kind && kind !== 'ok' ? ' ' + kind : '');
    const icon = document.createElement('span');
    icon.className = 'ti';
    icon.textContent = kind === 'info' ? 'ℹ' : kind === 'attn' ? '!' : '✔';
    const msg = document.createElement('span');
    msg.textContent = message;
    t.appendChild(icon);
    t.appendChild(msg);
    wrap.appendChild(t);
    setTimeout(() => {
        t.classList.add('out');
        setTimeout(() => t.remove(), 350);
    }, 3500);
}

/* ═══════════════ blocking dialogs (errors, confirms, prompts) ═══════════════ */
function vdEl(tag, cls, text) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
}
function vdBtn(text, cls, onClick) {
    const b = vdEl('button', cls, text);
    b.type = 'button';
    b.onclick = onClick;
    return b;
}
function vdModal(kind, title, nodes, buttons) {
    const backdrop = vdEl('div', 'modal-backdrop');
    const modal = vdEl('div', 'modal glass-panel' + (kind ? ' modal-' + kind : ''));
    modal.setAttribute('role', 'dialog');
    modal.setAttribute('aria-modal', 'true');
    modal.appendChild(vdEl('h3', null, title));
    nodes.forEach(n => modal.appendChild(n));
    const actions = vdEl('div', 'modal-actions');
    buttons.forEach(b => actions.appendChild(b));
    modal.appendChild(actions);
    backdrop.appendChild(modal);
    document.body.appendChild(backdrop);
    return { backdrop, close: () => backdrop.remove() };
}
function vdText(message) {
    const p = vdEl('p', null, message || '');
    p.style.whiteSpace = 'pre-line';
    p.style.color = 'var(--text)';
    p.style.fontSize = '14px';
    return p;
}

/** Blocking error dialog. Resolves when the person clicks OK. */
function showError(title, message) {
    return new Promise(resolve => {
        const ok = vdBtn('OK', 'btn-primary', () => {
            m.close();
            document.removeEventListener('keydown', onKey);
            resolve();
        });
        const m = vdModal('error', title || 'Something went wrong', [vdText(message)], [ok]);
        const onKey = e => { if (e.key === 'Escape' || e.key === 'Enter') { e.preventDefault(); ok.click(); } };
        document.addEventListener('keydown', onKey);
        ok.focus();
    });
}

/** Yes/no dialog. Resolves true / false. okClass: 'btn-primary' | 'btn-green' | 'btn-danger' | 'btn-warn' */
function showConfirm(title, message, okText, okClass) {
    return new Promise(resolve => {
        const done = v => { m.close(); document.removeEventListener('keydown', onKey); resolve(v); };
        const cancel = vdBtn('Cancel', 'btn-ghost', () => done(false));
        const ok = vdBtn(okText || 'Confirm', okClass || 'btn-primary', () => done(true));
        const kind = okClass === 'btn-danger' ? 'error' : okClass === 'btn-warn' ? 'warn' : okClass === 'btn-green' ? 'ok' : '';
        const m = vdModal(kind, title, [vdText(message)], [cancel, ok]);
        const onKey = e => { if (e.key === 'Escape') done(false); };
        document.addEventListener('keydown', onKey);
        ok.focus();
    });
}

/**
 * Text-entry dialog. Resolves the trimmed text, or null if cancelled.
 * options: { title, message, placeholder, multiline=true, okText, okClass, minLength=1, maxLength=500, value, kind }
 */
function showPrompt(options) {
    return new Promise(resolve => {
        const o = Object.assign({
            title: '', message: '', placeholder: '', multiline: true, okText: 'OK',
            okClass: 'btn-primary', minLength: 1, maxLength: 500, value: '', kind: ''
        }, options || {});

        const input = o.multiline ? vdEl('textarea') : vdEl('input');
        if (!o.multiline) input.type = 'text'; else input.rows = 4;
        input.placeholder = o.placeholder;
        input.maxLength = o.maxLength;
        input.value = o.value;
        const err = vdEl('div', 'error-text');

        const done = v => { m.close(); document.removeEventListener('keydown', onKey); resolve(v); };
        const cancel = vdBtn('Cancel', 'btn-ghost', () => done(null));
        const ok = vdBtn(o.okText, o.okClass, () => {
            const v = input.value.trim();
            if (v.length < o.minLength) {
                err.textContent = o.minLength <= 1 ? 'This field is required.'
                    : 'Please enter at least ' + o.minLength + ' characters.';
                input.focus();
                return;
            }
            done(v);
        });
        const nodes = o.message ? [vdText(o.message), input, err] : [input, err];
        const m = vdModal(o.kind, o.title, nodes, [cancel, ok]);
        const onKey = e => {
            if (e.key === 'Escape') done(null);
            else if (e.key === 'Enter' && !o.multiline) { e.preventDefault(); ok.click(); }
        };
        document.addEventListener('keydown', onKey);
        input.focus();
    });
}

/* ═══════════════ one-at-a-time connection / maintenance dialogs ═══════════════ */
let vdConnectionDialogOpen = false;
function showConnectionProblem(title, message) {
    if (vdConnectionDialogOpen) return;
    vdConnectionDialogOpen = true;
    showError(title, message).then(() => { vdConnectionDialogOpen = false; });
}

/* ═══════════════ API client ═══════════════ */
/**
 * options.silent = true  → never pop a dialog for connection / maintenance problems (use for background polling).
 * Returns the raw Response. A real "Not authenticated" 401 ends the session; any other status is left to the caller.
 */
async function apiFetch(path, options = {}) {
    const silent = !!options.silent;
    const fetchOptions = Object.assign({}, options);
    delete fetchOptions.silent;

    const headers = Object.assign({ 'Authorization': 'Bearer ' + getToken() }, options.headers || {});
    if (options.body) headers['Content-Type'] = 'application/json';
    fetchOptions.headers = headers;

    let resp;
    try {
        resp = await fetch(API_BASE + path, fetchOptions);
    } catch (e) {
        if (!silent) {
            showConnectionProblem('Cannot reach the server',
                'VaultDesk could not be reached. It may be restarting — please try again in a moment.');
        }
        throw e;
    }

    if (resp.status === 401) {
        const text = await resp.clone().text();
        if (/Not authenticated/i.test(text)) {
            endSession('Your session has ended. Please sign in again.');
            throw new Error('Not authenticated');
        }
        // any other 401 (e.g. "current password incorrect") is a normal answer for the caller
    } else if (resp.status === 503 && !silent) {
        showConnectionProblem('VaultDesk is under maintenance',
            await apiMessage(resp, 'VaultDesk is temporarily unavailable. Please try again shortly.'));
    }
    return resp;
}

const api = {
    get:  (path, opts) => apiFetch(path, Object.assign({ method: 'GET' }, opts)),
    post: (path, body, opts) => apiFetch(path, Object.assign({ method: 'POST', body: JSON.stringify(body || {}) }, opts)),
    put:  (path, body, opts) => apiFetch(path, Object.assign({ method: 'PUT', body: body ? JSON.stringify(body) : undefined }, opts)),
    del:  (path, opts) => apiFetch(path, Object.assign({ method: 'DELETE' }, opts))
};

/* ═══════════════ maintenance banner (shown on every page, including login) ═══════════════ */
async function checkMaintenanceBanner() {
    try {
        const resp = await fetch(API_BASE + '/api/system-status');
        const data = await resp.json();
        const existing = document.getElementById('maintBanner');
        if (data.minutesRemaining >= 0) {
            const when = data.minutesRemaining === 0 ? 'starting now' : 'in ' + data.minutesRemaining + ' min';
            const text = '⚠ Scheduled maintenance ' + when + ': ' + data.message;
            if (existing) { existing.textContent = text; return; }
            const banner = document.createElement('div');
            banner.id = 'maintBanner';
            banner.textContent = text;
            banner.style.cssText = 'background:#e67e22;color:#fff;padding:9px 16px;font-size:13px;font-weight:600;text-align:center;';
            document.body.prepend(banner);
        } else if (existing) {
            existing.remove();
        }
    } catch (e) { /* non-critical banner — ignore */ }
}
checkMaintenanceBanner();
setInterval(checkMaintenanceBanner, 60000);
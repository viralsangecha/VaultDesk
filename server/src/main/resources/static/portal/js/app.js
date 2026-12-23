(function () {
    'use strict';

    if (!getToken()) { window.location.href = '/portal/login.html'; return; }
    let profile = getProfile();
    if (!profile) { endSession('Your session has ended. Please sign in again.'); return; }

    const $ = id => document.getElementById(id);
    const content = $('content');
    const navButtons = document.querySelectorAll('.nav-btn[data-view]');
    const VIEWS = ['home', 'tickets', 'raise', 'pending', 'assets', 'settings'];
    const POLL_MS = 30000;
    const STATUS_CLASS = { 'Open': 'open', 'In Progress': 'progress', 'Resolved': 'resolved', 'Closed': 'closed' };
    const STATUS_COLOR = { 'Open': 'var(--red)', 'In Progress': 'var(--blue)', 'Resolved': 'var(--green)', 'Closed': 'var(--grey)' };

    const state = {
        view: 'home', renderId: 0,
        tickets: [], ticketsSig: '', filter: 'all', search: '',
        openId: null, detailSig: '', drafts: {},
        unread: 0, pending: 0, lastUnread: null, lastPending: null
    };

    /* ═════════ small html helpers ═════════ */
    function loadingHtml() { return '<div class="empty-state"><div class="spinner"></div></div>'; }
    function emptyHtml(icon, title, sub, extra) {
        return '<div class="empty-state"><div class="ei">' + icon + '</div>' +
            '<div style="font-weight:700;color:var(--ink);">' + esc(title) + '</div>' +
            (sub ? '<div style="font-size:13px;margin-top:4px;">' + esc(sub) + '</div>' : '') +
            (extra || '') + '</div>';
    }
    function statusChip(s) {
        if (s === 'Resolved') return '<span class="chip chip-attn">Awaiting your approval</span>';
        return '<span class="chip chip-' + (STATUS_CLASS[s] || 'closed') + '">' + esc(s) + '</span>';
    }
    function priorityChip(p) {
        const k = String(p || '').toLowerCase();
        return '<span class="chip chip-' + (['critical', 'high', 'medium', 'low'].includes(k) ? k : 'medium') + '">' + esc(p || '-') + '</span>';
    }
    function trackerHtml(status) {
        const steps = ['Open', 'In Progress', 'Resolved', 'Closed'];
        const cur = steps.indexOf(status);
        if (cur < 0) return '';
        return '<div class="tracker t-' + STATUS_CLASS[status] + '">' + steps.map((s, i) =>
            '<div class="step' + (i <= cur ? ' done' : '') + (i === cur ? ' current' : '') + '">' +
            '<div class="bar"></div><div class="lbl">' + s + '</div></div>').join('') + '</div>';
    }
    function calloutHtml(label, text, color) {
        if (!text) return '';
        return '<div class="callout callout-' + color + '"><div class="cl">' + esc(label) + '</div><div class="ct">' + esc(text) + '</div></div>';
    }
    function infoRow(k, v) {
        if (v == null || v === '') return '';
        return '<div class="info-row"><span class="k">' + esc(k) + '</span><span class="v">' + esc(v) + '</span></div>';
    }
    function countBy(list) {
        const c = { 'Open': 0, 'In Progress': 0, 'Resolved': 0, 'Closed': 0 };
        list.forEach(t => { if (c[t.status] !== undefined) c[t.status]++; });
        return c;
    }
    /** A resolved ticket closes itself 3 days after it was marked resolved. */
    function autoClose(t) {
        const start = parseStamp(t.requestedAt || t.resolvedAt);
        if (!start) return null;
        const ms = start.getTime() + 3 * 86400000 - Date.now();
        if (ms <= 0) return { text: 'Closing automatically soon', urgent: true };
        const d = Math.floor(ms / 86400000), h = Math.floor((ms % 86400000) / 3600000);
        return { text: 'Auto-closes in ' + (d > 0 ? d + 'd ' + h + 'h' : (h > 0 ? h + 'h' : 'under 1h')), urgent: ms < 86400000 };
    }
    function setTickets(list) {
        state.tickets = list;
        state.ticketsSig = JSON.stringify(list.map(t => [t.id, t.status, t.updatedAt]));
    }

    /* ═════════ network helpers ═════════ */
    async function getJson(path, opts) {
        const resp = await api.get(path, opts);
        if (!resp.ok) {
            const err = new Error('Request failed');
            if (!(opts && opts.silent)) await showError('Could not load data', await apiMessage(resp));
            throw err;
        }
        return resp.json();
    }
    async function safely(label, fn) {
        try { await fn(); }
        catch (e) {
            if (e && e.message === 'Not authenticated') return;
            console.error(e);
            content.innerHTML = emptyHtml('⚠', 'Could not load ' + label, 'Please check your connection and try again.',
                '<div style="margin-top:14px;"><button class="btn-primary" id="retryBtn">Try again</button></div>');
            const r = $('retryBtn');
            if (r) r.onclick = () => route();
        }
    }

    /* ═════════ navigation (every view has its own address) ═════════ */
    function setActive(view) {
        navButtons.forEach(b => b.classList.toggle('active', b.dataset.view === view));
    }
    function go(hash) {
        if (location.hash === hash) route(); else location.hash = hash;
    }
    async function route() {
        const parts = location.hash.replace(/^#/, '').split('/');
        const view = VIEWS.includes(parts[0]) ? parts[0] : 'home';
        state.view = view;
        state.openId = null;
        state.detailSig = '';
        setActive(view);
        closeNotifs();
        const my = ++state.renderId;
        window.scrollTo(0, 0);
        await safely(view === 'raise' ? 'the form' : view, async () => {
            if (view === 'home') await renderHome(my);
            else if (view === 'tickets') await renderTickets(my, parts[1]);
            else if (view === 'raise') await renderRaise(my);
            else if (view === 'pending') await renderPending(my);
            else if (view === 'assets') await renderAssets(my);
            else await renderSettings(my);
        });
    }
    navButtons.forEach(b => b.onclick = () => go('#' + b.dataset.view));
    window.addEventListener('hashchange', route);
    $('logoutBtn').onclick = () => logout();

    /* ═════════ attention: badges, bell, polling ═════════ */
    const bell = $('bellIcon'), bellCount = $('bellCount'), dd = $('notifDropdown');

    function setUnread(n) {
        state.unread = n;
        bellCount.textContent = n > 99 ? '99+' : n;
        bellCount.classList.toggle('hidden', n <= 0);
        bell.classList.toggle('ring', n > 0);
    }
    function setPending(n) {
        state.pending = n;
        const b = $('pendingBadge');
        b.textContent = n;
        b.classList.toggle('hidden', n <= 0);
        $('navPending').classList.toggle('attn', n > 0);
        document.title = (n > 0 ? '(' + n + ') Action needed — ' : '') + 'VaultDesk Employee';
    }
    async function refreshAttention(announce) {
        try {
            const [p, u] = await Promise.all([
                api.get('/api/employee/pending', { silent: true }),
                api.get('/api/employee/notifications/unread', { silent: true })
            ]);
            let pendingUp = false;
            if (p.ok) {
                const n = (await p.json()).length;
                if (announce && state.lastPending !== null && n > state.lastPending) {
                    pendingUp = true;
                    toast('A ticket was resolved — please approve or deny it', 'attn');
                }
                state.lastPending = n;
                setPending(n);
            }
            if (u.ok) {
                const n = (await u.json()).count || 0;
                if (announce && !pendingUp && state.lastUnread !== null && n > state.lastUnread) {
                    const d = n - state.lastUnread;
                    toast('You have ' + d + ' new notification' + (d > 1 ? 's' : ''), 'info');
                }
                state.lastUnread = n;
                setUnread(n);
            }
        } catch (e) { /* background check — ignore */ }
    }
    async function silentRefreshTickets() {
        if (state.view !== 'tickets' && state.view !== 'home') return;
        try {
            const resp = await api.get('/api/employee/tickets/' + profile.employeeId, { silent: true });
            if (!resp.ok) return;
            const list = await resp.json();
            const sig = JSON.stringify(list.map(t => [t.id, t.status, t.updatedAt]));
            if (sig === state.ticketsSig) return;
            if (state.view === 'home') { route(); return; }
            setTickets(list);
            drawTabs();
            drawList();
        } catch (e) { /* ignore */ }
    }
    async function silentRefreshOpenTicket() {
        if (state.view !== 'tickets' || !state.openId) return;
        const id = state.openId;
        try {
            const resp = await api.get('/api/employee/ticket/' + id, { silent: true });
            if (!resp.ok || state.openId !== id) return;
            const data = await resp.json();
            if (detailSigOf(data) === state.detailSig) return;
            const typing = document.activeElement && document.activeElement.id === 'cInput';
            if (typing) {
                const feed = $('cFeed');
                if (feed) feed.innerHTML = commentsHtml(data.comments || []);
            } else {
                renderDetail(data);
            }
        } catch (e) { /* ignore */ }
    }
    async function tick() {
        if (document.hidden) return;
        await refreshAttention(true);
        await silentRefreshTickets();
        await silentRefreshOpenTicket();
    }
    setInterval(tick, POLL_MS);
    document.addEventListener('visibilitychange', () => { if (!document.hidden) tick(); });

    /* ═════════ notifications dropdown ═════════ */
    const NOTIF_ICON = { STATUS_CHANGED: '🔄', COMMENT_ADDED: '💬', TICKET_ASSIGNED: '👤', TICKET_CREATED: '🎫' };
    function isResolvedNote(n) { return n.type === 'STATUS_CHANGED' && /changed to:\s*Resolved/i.test(n.message || ''); }
    function notifTarget(n) {
        if (isResolvedNote(n)) return '#pending';
        return n.referenceId > 0 ? '#tickets/' + n.referenceId : '#tickets';
    }
    function closeNotifs() { dd.classList.add('hidden'); }
    async function openNotifs() {
        dd.classList.remove('hidden');
        dd.innerHTML = '<div class="notif-head"><b>Notifications</b></div>' + loadingHtml();
        let list;
        try { list = await getJson('/api/employee/notifications'); }
        catch (e) { closeNotifs(); return; }
        drawNotifs(list);
    }
    function drawNotifs(list) {
        const unread = list.filter(n => n.isRead === 0).length;
        let h = '<div class="notif-head"><b>Notifications</b>' +
            (unread ? '<button class="link-btn" id="markAll">Mark all read</button>' : '') + '</div>';
        if (!list.length) {
            h += '<div class="notif-empty">No notifications yet.</div>';
        } else {
            h += list.map((n, i) =>
                '<div class="notif-row' + (n.isRead === 0 ? ' unread' : '') + (n.isRead === 0 && isResolvedNote(n) ? ' attn' : '') + '" data-i="' + i + '">' +
                '<span class="dot"></span><span class="ic">' + (NOTIF_ICON[n.type] || '📌') + '</span>' +
                '<div><div>' + esc(n.message) + '</div><div class="time">' + esc(fmtDateTime(n.createdAt)) + '</div></div></div>').join('');
        }
        dd.innerHTML = h;
        const mark = $('markAll');
        if (mark) mark.onclick = async () => {
            mark.disabled = true;
            try {
                const resp = await api.put('/api/employee/notifications/readall');
                if (resp.ok) {
                    toast('All notifications marked as read');
                    list.forEach(n => { n.isRead = 1; });
                    state.lastUnread = 0;
                    setUnread(0);
                    drawNotifs(list);
                } else {
                    mark.disabled = false;
                    await showError('Could not update notifications', await apiMessage(resp));
                }
            } catch (e) { mark.disabled = false; }
        };
        dd.querySelectorAll('.notif-row').forEach(row => row.onclick = async () => {
            const n = list[Number(row.dataset.i)];
            closeNotifs();
            try { if (n.isRead === 0) await api.put('/api/employee/notifications/' + n.id + '/read'); } catch (e) {}
            refreshAttention(false);
            go(notifTarget(n));
        });
    }
    bell.onclick = e => {
        e.stopPropagation();
        if (dd.classList.contains('hidden')) openNotifs(); else closeNotifs();
    };
    document.addEventListener('click', e => {
        if (!dd.classList.contains('hidden') && !dd.contains(e.target) && !bell.contains(e.target)) closeNotifs();
    });
    document.addEventListener('keydown', e => { if (e.key === 'Escape') closeNotifs(); });

    /* ═════════ approve / deny (used by the detail panel and the Pending page) ═════════ */
    async function approveTicket(id) {
        const yes = await showConfirm('Approve and close?',
            'Please confirm the problem is fixed. The ticket will be closed.', 'Yes, close it', 'btn-green');
        if (!yes) return false;
        try {
            const resp = await api.put('/api/employee/ticket/' + id + '/approve');
            if (resp.ok) { toast('Ticket closed. Thank you!'); return true; }
            await showError('Could not close the ticket', await apiMessage(resp));
        } catch (e) { /* dialog already shown */ }
        return false;
    }
    async function denyTicket(id) {
        const reason = await showPrompt({
            title: 'Reopen this ticket?',
            message: 'Tell us what is still not working. Our IT team will pick it up again.',
            placeholder: 'What is still not working…',
            minLength: 5, maxLength: 500, okText: 'Reopen ticket', okClass: 'btn-danger', kind: 'warn'
        });
        if (!reason) return false;
        try {
            const resp = await api.put('/api/employee/ticket/' + id + '/deny', { reason });
            if (resp.ok) { toast('Ticket reopened. Our IT team has been notified.'); return true; }
            await showError('Could not reopen the ticket', await apiMessage(resp));
        } catch (e) { /* dialog already shown */ }
        return false;
    }
    async function afterChange() {
        await refreshAttention(false);
        await route();
    }

    /* ═════════ HOME ═════════ */
    async function renderHome(my) {
        content.innerHTML = loadingHtml();
        const list = await getJson('/api/employee/tickets/' + profile.employeeId);
        if (my !== state.renderId) return;
        setTickets(list);
        const c = countBy(list);
        setPending(c['Resolved']);

        const tile = (n, label, color, attr, cls) =>
            '<div class="stat-tile' + (cls ? ' ' + cls : '') + '" style="--accent:' + color + ';" ' + attr + '>' +
            '<div class="n">' + n + '</div><div class="l">' + label + '</div></div>';

        let h = '<div class="page-title">Welcome, ' + esc(profile.name) + ' 👋</div>';
        h += '<div class="page-sub">' + esc([profile.designation, profile.empCode, profile.department].filter(Boolean).join(' • ')) + '</div>';

        if (c['Resolved'] > 0) {
            const n = c['Resolved'];
            h += '<div class="attention-banner"><span class="icon">⏳</span><div class="msg">' +
                '<b>' + n + ' ticket' + (n > 1 ? 's are' : ' is') + ' waiting for your approval</b>' +
                '<span>Our IT team marked ' + (n > 1 ? 'them' : 'it') + ' resolved. Please approve or reopen — resolved tickets close automatically after 3 days.</span></div>' +
                '<button class="btn-warn" id="bannerGo">Review now</button></div>';
        }

        h += '<div class="cards-row">' +
            tile(c['Open'], 'Open', 'var(--red)', 'data-filter="Open"') +
            tile(c['In Progress'], 'In progress', 'var(--blue)', 'data-filter="In Progress"') +
            tile(c['Resolved'], 'Awaiting your approval', 'var(--amber)', 'data-go="#pending"', c['Resolved'] > 0 ? 'attn' : '') +
            tile(c['Closed'], 'Closed', 'var(--grey)', 'data-filter="Closed"') + '</div>';

        h += '<div class="eyebrow">Recent tickets</div>';
        if (!list.length) {
            h += '<div class="card">' + emptyHtml('✉', 'No tickets yet', 'Raise your first ticket and our IT team will pick it up.',
                '<div style="margin-top:14px;"><button class="btn-primary" id="homeRaise">＋ Raise a ticket</button></div>') + '</div>';
        } else {
            h += '<div style="overflow-x:auto;"><table><thead><tr><th>Ticket</th><th>Title</th><th>Status</th><th>Raised</th></tr></thead><tbody>' +
                list.slice(0, 5).map(t =>
                    '<tr class="clickable' + (t.status === 'Resolved' ? ' row-attn' : '') + '" data-id="' + Number(t.id) + '">' +
                    '<td><b>' + esc(t.ticketNo) + '</b></td><td>' + esc(t.title) + '</td>' +
                    '<td>' + statusChip(t.status) + '</td><td>' + esc(fmtDate(t.createdAt)) + '</td></tr>').join('') +
                '</tbody></table></div>';
        }

        h += '<div class="eyebrow">Your information</div><div class="card" style="max-width:520px;">' +
            infoRow('Name', profile.name) + infoRow('Employee code', profile.empCode) +
            infoRow('Designation', profile.designation) + infoRow('Department', profile.department) +
            infoRow('Email', profile.email) + '</div>';

        content.innerHTML = h;
        content.querySelectorAll('[data-filter]').forEach(el => el.onclick = () => { state.filter = el.dataset.filter; go('#tickets'); });
        content.querySelectorAll('[data-go]').forEach(el => el.onclick = () => go(el.dataset.go));
        content.querySelectorAll('tr[data-id]').forEach(r => r.onclick = () => go('#tickets/' + r.dataset.id));
        const bg = $('bannerGo'); if (bg) bg.onclick = () => go('#pending');
        const hr = $('homeRaise'); if (hr) hr.onclick = () => go('#raise');
    }

    /* ═════════ MY TICKETS ═════════ */
    async function renderTickets(my, openArg) {
        content.innerHTML =
            '<div class="page-title">My Tickets</div>' +
            '<div class="page-sub">All support requests you have raised.</div>' +
            '<div class="filter-bar"><div class="tabs" id="tabs"></div>' +
            '<input type="text" id="tSearch" placeholder="Search tickets…" style="margin-left:auto;"></div>' +
            '<div class="split"><div class="list" id="tList">' + loadingHtml() + '</div>' +
            '<div class="detail hidden" id="tDetail"></div></div>';
        const list = await getJson('/api/employee/tickets/' + profile.employeeId);
        if (my !== state.renderId) return;
        setTickets(list);
        setPending(countBy(list)['Resolved']);
        const search = $('tSearch');
        search.value = state.search;
        search.oninput = () => { state.search = search.value.trim().toLowerCase(); drawList(); };
        drawTabs();
        drawList();
        const id = Number(openArg);
        if (openArg && !isNaN(id)) await openTicket(id);
    }
    function drawTabs() {
        const box = $('tabs'); if (!box) return;
        const c = countBy(state.tickets);
        const defs = [['all', 'All', state.tickets.length], ['Open', 'Open', c['Open']],
            ['In Progress', 'In progress', c['In Progress']], ['Resolved', 'Awaiting approval', c['Resolved']],
            ['Closed', 'Closed', c['Closed']]];
        box.innerHTML = defs.map(d =>
            '<button class="tab' + (state.filter === d[0] ? ' active' : '') + '" data-f="' + esc(d[0]) + '">' +
            esc(d[1]) + '<span class="count">' + d[2] + '</span></button>').join('');
        box.querySelectorAll('.tab').forEach(b => b.onclick = () => { state.filter = b.dataset.f; drawTabs(); drawList(); });
    }
    function drawList() {
        const box = $('tList'); if (!box) return;
        if (!state.tickets.length) {
            box.innerHTML = emptyHtml('✉', 'No tickets yet', 'Raise your first ticket and our IT team will pick it up.',
                '<div style="margin-top:14px;"><button class="btn-primary" id="emptyRaise">＋ Raise a ticket</button></div>');
            const b = $('emptyRaise'); if (b) b.onclick = () => go('#raise');
            return;
        }
        const q = state.search;
        const rows = state.tickets.filter(t =>
            (state.filter === 'all' || t.status === state.filter) &&
            (!q || [t.ticketNo, t.title, t.category].some(x => String(x || '').toLowerCase().includes(q))));
        if (!rows.length) { box.innerHTML = emptyHtml('🔍', 'No tickets match', 'Try a different filter or search.'); return; }
        box.innerHTML = '<div style="overflow-x:auto;"><table><thead><tr><th>Ticket</th><th>Title</th><th>Priority</th><th>Status</th><th>Raised</th></tr></thead><tbody>' +
            rows.map(t =>
                '<tr class="clickable' + (t.id === state.openId ? ' row-selected' : '') + (t.status === 'Resolved' ? ' row-attn' : '') + '" data-id="' + Number(t.id) + '">' +
                '<td><b>' + esc(t.ticketNo) + '</b></td><td>' + esc(t.title) + '</td><td>' + priorityChip(t.priority) + '</td>' +
                '<td>' + statusChip(t.status) + '</td><td>' + esc(fmtDate(t.createdAt)) + '</td></tr>').join('') +
            '</tbody></table></div>';
        box.querySelectorAll('tr[data-id]').forEach(r => r.onclick = () => openTicket(Number(r.dataset.id)));
    }
    function closeDetail() {
        state.openId = null;
        state.detailSig = '';
        history.replaceState(null, '', '#tickets');
        const p = $('tDetail');
        if (p) { p.classList.add('hidden'); p.innerHTML = ''; }
        drawList();
    }
    async function openTicket(id) {
        const my = state.renderId;
        const panel = $('tDetail'); if (!panel) return;
        state.openId = id;
        state.detailSig = '';
        history.replaceState(null, '', '#tickets/' + id);
        panel.classList.remove('hidden');
        panel.innerHTML = '<div class="card">' + loadingHtml() + '</div>';
        drawList();
        const resp = await api.get('/api/employee/ticket/' + id);
        if (my !== state.renderId || state.openId !== id) return;
        if (resp.status === 404) {
            panel.innerHTML = '<div class="card">' + emptyHtml('🔍', 'Ticket not found', 'It may not belong to your account.',
                '<div style="margin-top:12px;"><button class="btn-ghost" id="dClose">Close</button></div>') + '</div>';
            $('dClose').onclick = closeDetail;
            return;
        }
        if (!resp.ok) { await showError('Could not load the ticket', await apiMessage(resp)); closeDetail(); return; }
        renderDetail(await resp.json());
    }
    function detailSigOf(data) {
        return JSON.stringify([data.ticket.status, data.ticket.updatedAt, (data.comments || []).length, (data.cycles || []).length]);
    }
    function commentsHtml(list) {
        if (!list.length) return '<div class="muted" style="font-size:12px;">No comments yet.</div>';
        return list.map(c => {
            const mine = c.addedByType === 'EMPLOYEE' && c.addedBy === profile.employeeId;
            return '<div class="comment-bubble' + (mine ? ' mine' : '') + '"><div class="name">' +
                esc(mine ? 'You' : (c.addedByName || 'IT team')) + '</div>' +
                '<div style="white-space:pre-wrap;word-break:break-word;">' + esc(c.comment) + '</div>' +
                '<div class="time">' + esc(fmtDateTime(c.addedAt)) + '</div></div>';
        }).join('');
    }
    async function reloadComments(id) {
        const resp = await api.get('/api/employee/ticket/' + id + '/comments');
        if (!resp.ok) return;
        const feed = $('cFeed');
        if (feed && state.openId === id) feed.innerHTML = commentsHtml(await resp.json());
    }
    function renderDetail(data) {
        const panel = $('tDetail'); if (!panel) return;
        const t = data.ticket;
        const closed = t.status === 'Closed';
        state.detailSig = detailSigOf(data);

        let h = '<div class="card card-accent" style="--accent:' + (STATUS_COLOR[t.status] || 'var(--blue)') + ';">';
        h += '<div style="display:flex;justify-content:space-between;align-items:center;"><b style="color:var(--blue);">' +
            esc(t.ticketNo) + '</b><button class="link-btn" id="dClose" title="Close">✕</button></div>';
        h += '<div style="font-size:16px;font-weight:700;margin:6px 0 12px;">' + esc(t.title) + '</div>';
        h += trackerHtml(t.status);
        h += '<div style="margin-bottom:6px;">' + statusChip(t.status) + ' ' + priorityChip(t.priority) + '</div>';

        if (t.status === 'Resolved') {
            const ac = autoClose(t);
            h += calloutHtml('Waiting for your approval',
                'Our IT team marked this ticket as resolved. Please confirm the problem is fixed, or reopen it.' + (ac ? ' ' + ac.text + '.' : ''), 'amber');
            h += '<div style="display:flex;gap:8px;flex-wrap:wrap;margin-bottom:6px;">' +
                '<button class="btn-green" id="dApprove">✔ Approve &amp; close</button>' +
                '<button class="btn-danger" id="dDeny">✘ Not fixed — reopen</button></div>';
        }

        h += '<div style="margin-top:10px;">' +
            infoRow('Category', t.category) + infoRow('Asset', data.assetLabel) +
            infoRow('Assigned to', data.engineerName || 'Not assigned yet') + infoRow('Department', t.department) +
            infoRow('Raised', fmtDateTime(t.createdAt)) + (closed ? infoRow('Closed', fmtDateTime(t.updatedAt)) : '') + '</div>';

        h += '<div class="eyebrow">Description</div><div style="font-size:13px;white-space:pre-wrap;word-break:break-word;">' +
            esc(t.description || 'No description provided.') + '</div>';

        if ((t.status === 'Resolved' || closed) && t.resolution) h += calloutHtml('Resolution', t.resolution, 'green');
        if (t.status === 'In Progress' && t.reason) h += calloutHtml('Why you reopened it', t.reason, 'amber');

        if (data.cycles && data.cycles.length) {
            h += '<div class="eyebrow">History</div>';
            data.cycles.forEach((c, i) => {
                const reopened = c.outcome === 'In Progress';
                h += '<div class="cycle"><div class="ch">Round ' + (i + 1) + ' — ' + (reopened ? 'reopened by you' : 'closed') + '</div>' +
                    '<div>Resolved: ' + esc(fmtDateTime(c.resolvedAt)) + '</div>' +
                    (c.resolutionText ? '<div>Resolution: ' + esc(c.resolutionText) + '</div>' : '') +
                    '<div>' + (reopened ? 'Reopened' : 'Closed') + ': ' + esc(fmtDateTime(c.closedOrDeniedAt)) + '</div>' +
                    (c.reason ? '<div>' + (reopened ? 'Your reason: ' : '') + esc(c.reason) + '</div>' : '') + '</div>';
            });
        }

        h += '<div class="eyebrow">Comments</div><div id="cFeed" style="max-height:260px;overflow-y:auto;margin-bottom:10px;">' +
            commentsHtml(data.comments || []) + '</div>';
        if (closed) {
            h += '<div class="muted" style="font-size:12px;">This ticket is closed. If the problem comes back, please raise a new ticket.</div>';
        } else {
            h += '<textarea id="cInput" rows="2" maxlength="1000" placeholder="Write a comment…"></textarea>' +
                '<button class="btn-primary" id="cPost" style="margin-top:8px;">Post comment</button>';
        }
        h += '</div>';
        panel.innerHTML = h;

        $('dClose').onclick = closeDetail;
        const ap = $('dApprove'); if (ap) ap.onclick = async () => { if (await approveTicket(t.id)) await afterChange(); };
        const dn = $('dDeny'); if (dn) dn.onclick = async () => { if (await denyTicket(t.id)) await afterChange(); };

        const input = $('cInput');
        if (input) {
            input.value = state.drafts[t.id] || '';
            input.oninput = () => { state.drafts[t.id] = input.value; };
            $('cPost').onclick = async () => {
                const text = input.value.trim();
                if (!text) { input.focus(); return; }
                const btn = $('cPost'); btn.disabled = true;
                try {
                    const resp = await api.post('/api/employee/ticket/' + t.id + '/comments', { comment: text });
                    if (resp.status === 201) {
                        input.value = '';
                        delete state.drafts[t.id];
                        toast('Comment posted');
                        await reloadComments(t.id);
                    } else {
                        await showError('Could not post the comment', await apiMessage(resp));
                    }
                } catch (e) { /* dialog already shown */ }
                btn.disabled = false;
            };
        }
    }

    /* ═════════ RAISE TICKET ═════════ */
    async function renderRaise(my) {
        content.innerHTML = '<div class="page-title">Raise a ticket</div>' +
            '<div class="page-sub">Tell us what is wrong and our IT team will pick it up.</div>' + loadingHtml();
        let defaults = { assets: [], department: '' };
        try {
            const resp = await api.get('/api/employee/ticket-defaults');
            if (resp.ok) defaults = await resp.json();
        } catch (e) { /* dialog already shown; the form still works without assets */ }
        if (my !== state.renderId) return;

        const cats = ['Hardware', 'Software', 'SAP', 'CCTV', 'Printer', 'Drive', 'Zoho Mail', 'Adobe acrobat', 'IVMS', 'Network', 'General', 'other'];
        const assets = defaults.assets || [];
        const assetOpts = '<option value="0">No asset / not applicable</option>' + assets.map(a =>
            '<option value="' + Number(a.id) + '">' + esc(a.assetTag + ' — ' + a.name + (a.accessoryCount > 0 ? ' (+' + a.accessoryCount + ' accessories)' : '')) + '</option>').join('');

        content.innerHTML = '<div class="page-title">Raise a ticket</div>' +
            '<div class="page-sub">Tell us what is wrong and our IT team will pick it up.</div>' +
            '<div class="card card-accent form-center">' +
            (defaults.department ? '<div class="field-hint" style="margin:0 0 4px;">Department: <b>' + esc(defaults.department) + '</b></div>' : '') +
            '<label for="rtTitle">Title *</label><input type="text" id="rtTitle" maxlength="150" placeholder="Brief description of the issue">' +
            '<div class="field-hint">At least 5 characters.</div>' +
            '<label for="rtDesc">Description *</label><textarea id="rtDesc" rows="5" maxlength="2000" placeholder="What happened? What did you expect? Any error message?"></textarea>' +
            '<div class="field-hint" id="rtCount">0 / 2000 (at least 10)</div>' +
            '<label for="rtCategory">Category *</label><select id="rtCategory">' +
            cats.map(c => '<option' + (c === 'Hardware' ? ' selected' : '') + '>' + esc(c) + '</option>').join('') + '</select>' +
            '<label for="rtPriority">Priority *</label><select id="rtPriority">' +
            ['Low', 'Medium', 'High', 'Critical'].map(p => '<option' + (p === 'Medium' ? ' selected' : '') + '>' + p + '</option>').join('') + '</select>' +
            '<div class="field-hint">Critical = work completely stopped · High = major impact · Medium = normal · Low = minor</div>' +
            '<label for="rtAsset">Which asset has the issue?</label><select id="rtAsset"' + (assets.length ? '' : ' disabled') + '>' + assetOpts + '</select>' +
            (assets.length ? '' : '<div class="field-hint">No assets are assigned to you.</div>') +
            '<div class="error-text" id="rtError"></div>' +
            '<button class="btn-primary" id="rtSubmit" style="margin-top:12px;">Submit ticket</button></div>';

        const titleEl = $('rtTitle'), descEl = $('rtDesc'), errEl = $('rtError'), btn = $('rtSubmit');
        const clear = () => { errEl.textContent = ''; };
        titleEl.oninput = clear;
        descEl.oninput = () => { clear(); $('rtCount').textContent = descEl.value.length + ' / 2000 (at least 10)'; };

        btn.onclick = async () => {
            const title = titleEl.value.trim(), desc = descEl.value.trim();
            if (title.length < 5) { errEl.textContent = 'Please enter a title of at least 5 characters.'; titleEl.focus(); return; }
            if (desc.length < 10) { errEl.textContent = 'Please describe the issue in at least 10 characters.'; descEl.focus(); return; }
            const body = {
                title, description: desc,
                category: $('rtCategory').value, priority: $('rtPriority').value,
                reportedBy: profile.employeeId, assetId: parseInt($('rtAsset').value, 10) || 0
            };
            btn.disabled = true; btn.textContent = 'Submitting…';
            try {
                const resp = await api.post('/api/employee/tickets', body);
                if (resp.status === 201) {
                    const data = await apiJson(resp);
                    refreshAttention(false);
                    showTicketCreatedStub(data.ticketNo || 'Submitted', body.title, body.category, body.priority);
                    return;
                }
                await showError('Could not submit the ticket', await apiMessage(resp));
            } catch (e) { /* dialog already shown */ }
            btn.disabled = false; btn.textContent = 'Submit ticket';
        };
    }
    function showTicketCreatedStub(ticketNo, title, category, priority) {
        const backdrop = document.createElement('div');
        backdrop.className = 'ticket-modal-backdrop';
        const today = new Date().toLocaleDateString('en-GB').replace(/\//g, '-');
        backdrop.innerHTML =
            '<div class="ticket-stub"><div class="t-watermark"></div><div class="t-watermark">&nbsp;&nbsp;&nbsp;&nbsp;🐘</div><div class="t-watermark"></div>' +
            '<div class="t-header">TICKET CREATED<div class="t-symbol">✁</div></div>' +
            '<div class="t-body"><br><em>' + esc(title) + '</em><br>' + today + '<br>' + esc(category) + ' · Priority: ' + esc(priority) + '</div>' +
            '<div class="t-footer"><div class="t-number">Ref <span class="bold">' + esc(ticketNo) + '</span></div><div class="barcode"></div></div>' +
            '<div class="bg holographic"></div></div>' +
            '<svg class="filter"><filter id="ticket-bump"><feTurbulence result="noise" numOctaves="3" baseFrequency="0.7" type="fractalNoise"></feTurbulence>' +
            '<feSpecularLighting in="noise" result="specular" lighting-color="#fffffc" specularExponent="25" specularConstant="0.8" surfaceScale="0.15">' +
            '<fePointLight z="210" y="100" x="100"></fePointLight></feSpecularLighting>' +
            '<feComposite result="noise2" operator="in" in="specular" in2="SourceGraphic"></feComposite>' +
            '<feBlend mode="screen" in2="noise2" in="SourceGraphic"></feBlend></filter></svg>' +
            '<button class="ticket-modal-close" id="stubClose">Our IT team will connect shortly · View my tickets</button>';
        document.body.appendChild(backdrop);
        const finish = () => {
            document.removeEventListener('keydown', onKey);
            backdrop.remove();
            go('#tickets');
        };
        const onKey = e => { if (e.key === 'Escape' || e.key === 'Enter') finish(); };
        document.addEventListener('keydown', onKey);
        backdrop.addEventListener('click', e => { if (e.target === backdrop) finish(); });
        $('stubClose').onclick = finish;
    }

    /* ═════════ PENDING APPROVAL ═════════ */
    async function renderPending(my) {
        content.innerHTML = '<div class="page-title">Pending approval</div>' +
            '<div class="page-sub">Tickets our IT team marked as resolved. Please confirm they are fixed.</div>' + loadingHtml();
        const rows = await getJson('/api/employee/pending');
        if (my !== state.renderId) return;
        setPending(rows.length);
        state.lastPending = rows.length;

        let h = '<div class="page-title">Pending approval</div>' +
            '<div class="page-sub">Tickets our IT team marked as resolved. Please confirm they are fixed.</div>';
        if (!rows.length) {
            h += '<div class="card">' + emptyHtml('✔', 'Nothing is waiting for you', 'All your tickets are up to date.') + '</div>';
            content.innerHTML = h;
            return;
        }
        h += '<div class="callout callout-amber" style="margin-top:0;"><div class="cl">Good to know</div><div class="ct">' +
            'Resolved tickets close automatically 3 days after they were resolved. If the problem is not fixed, choose “Not fixed — reopen” and tell us why.</div></div>';
        h += rows.map(t => {
            const ac = autoClose(t);
            return '<div class="card approval-card" data-id="' + Number(t.id) + '">' +
                '<div class="ah"><div><b style="color:var(--blue);">' + esc(t.ticketNo) + '</b>' +
                '<div style="font-size:16px;font-weight:700;margin-top:2px;">' + esc(t.title) + '</div></div>' +
                (ac ? '<span class="autoclose' + (ac.urgent ? ' urgent' : '') + '">' + esc(ac.text) + '</span>' : '') + '</div>' +
                '<div style="margin-top:8px;">' + infoRow('Category', t.category) +
                infoRow('Resolved', fmtDateTime(t.resolvedAt || t.requestedAt)) + '</div>' +
                calloutHtml('Resolution', t.resolution || 'No resolution note was added.', 'green') +
                '<div class="actions"><button class="btn-green" data-act="approve">✔ Approve &amp; close</button>' +
                '<button class="btn-danger" data-act="deny">✘ Not fixed — reopen</button>' +
                '<button class="btn-ghost" data-act="view">View details</button></div></div>';
        }).join('');
        content.innerHTML = h;
        content.querySelectorAll('.approval-card').forEach(card => {
            const id = Number(card.dataset.id);
            card.querySelector('[data-act="approve"]').onclick = async () => { if (await approveTicket(id)) await afterChange(); };
            card.querySelector('[data-act="deny"]').onclick = async () => { if (await denyTicket(id)) await afterChange(); };
            card.querySelector('[data-act="view"]').onclick = () => go('#tickets/' + id);
        });
    }

    /* ═════════ MY ASSETS ═════════ */
    function assetStatusChip(s) {
        const cls = { 'Active': 'chip-resolved', 'In Repair': 'chip-high', 'Retired': 'chip-closed', 'Disposed': 'chip-critical' }[s] || 'chip-closed';
        return '<span class="chip ' + cls + '">' + esc(s || '-') + '</span>';
    }
    function warrantyHtml(s) {
        const d = parseStamp(s);
        if (!d) return '<span class="muted">-</span>';
        const days = Math.floor((d.getTime() - Date.now()) / 86400000);
        let extra = '';
        if (days < 0) extra = ' <span class="chip chip-critical">Expired</span>';
        else if (days <= 30) extra = ' <span class="chip chip-high">Expires soon</span>';
        return esc(fmtDate(s)) + extra;
    }
    async function renderAssets(my) {
        content.innerHTML = '<div class="page-title">My assets</div><div class="page-sub">Equipment currently assigned to you.</div>' + loadingHtml();
        const [assets, full] = await Promise.all([
            getJson('/api/employee/assets/' + profile.employeeId),
            getJson('/api/employee/assets-full/' + profile.employeeId)
        ]);
        if (my !== state.renderId) return;
        const acc = {};
        full.forEach(a => { acc[a.id] = a.linkedAssets || []; });

        let h = '<div class="page-title">My assets</div><div class="page-sub">Equipment currently assigned to you.</div>';
        if (!assets.length) {
            h += '<div class="card">' + emptyHtml('▣', 'No assets assigned', 'Contact the IT department if something is missing.') + '</div>';
        } else {
            h += '<div style="overflow-x:auto;"><table><thead><tr><th>Asset</th><th>Category</th><th>Make / model</th><th>Serial no.</th><th>Location</th><th>Warranty</th><th>Status</th></tr></thead><tbody>' +
                assets.map(a => {
                    const links = (acc[a.id] || []).map(l =>
                        '<div style="font-size:11px;color:var(--blue);margin-top:3px;">↳ ' + esc((l.asset_tag || '') + ' — ' + (l.name || '') + (l.category ? ' (' + l.category + ')' : '')) + '</div>').join('');
                    return '<tr><td><b>' + esc(a.assetTag) + '</b><div style="font-size:12px;">' + esc(a.name) + '</div>' + links + '</td>' +
                        '<td>' + esc(a.category) + '</td><td>' + esc([a.brand, a.model].filter(Boolean).join(' ') || '-') + '</td>' +
                        '<td>' + esc(a.serialNumber || '-') + '</td><td>' + esc(a.location || '-') + '</td>' +
                        '<td>' + warrantyHtml(a.warrantyExpiry) + '</td><td>' + assetStatusChip(a.status) + '</td></tr>';
                }).join('') + '</tbody></table></div>';
        }
        content.innerHTML = h;
    }

    /* ═════════ SETTINGS ═════════ */
    async function renderSettings() {
        content.innerHTML = '<div class="page-title form-center">Settings</div><div class="page-sub">Your details and password.</div>' +
            '<div style="display:flex;  flex-wrap:wrap; align-items:flex-start;">' +
            '<div class="card" style="flex:1; min-width:300px; max-width:520px;"><div class="eyebrow" style="margin-top:0;">Your details</div>' +
            infoRow('Name', profile.name) + infoRow('Employee code', profile.empCode) + infoRow('Designation', profile.designation) +
            infoRow('Department', profile.department) + infoRow('Email', profile.email) +
            '<div class="field-hint" style="margin-top:8px;">To change your name, department or email, please contact the IT department.</div></div>' +
            '<div class="card card-accent form-center" style="flex:1; min-width:300px; max-width:520px;"><div class="eyebrow" style="margin-top:0;">Change password</div>' +
            '<label for="pwCur">Current password</label><input type="password" id="pwCur" autocomplete="current-password">' +
            '<label for="pwNew">New password</label><input type="password" id="pwNew" placeholder="Minimum 6 characters" autocomplete="new-password">' +
            '<label for="pwCf">Confirm new password</label><input type="password" id="pwCf" autocomplete="new-password">' +
            '<div class="field-hint">You will stay signed in here; other devices are signed out.</div>' +
            '<div class="error-text" id="pwMsg"></div>' +
            '<button class="btn-warn" id="pwSave" style="margin-top:8px;">Change password</button></div></div>';

        $('pwSave').onclick = async () => {
            const cur = $('pwCur').value, nw = $('pwNew').value, cf = $('pwCf').value, msg = $('pwMsg');
            msg.textContent = '';
            if (!cur) { msg.textContent = 'Please enter your current password.'; return; }
            if (nw.length < 6) { msg.textContent = 'New password must be at least 6 characters.'; return; }
            if (nw === cur) { msg.textContent = 'Your new password must be different from the current one.'; return; }
            if (nw !== cf) { msg.textContent = 'Passwords do not match.'; return; }
            const btn = $('pwSave'); btn.disabled = true;
            try {
                const resp = await api.put('/api/employee/auth/password/' + profile.employeeId, { currentPassword: cur, newPassword: nw });
                if (resp.ok) {
                    toast('Password changed. Other devices were signed out.');
                    $('pwCur').value = ''; $('pwNew').value = ''; $('pwCf').value = '';
                } else {
                    await showError('Could not change password', await apiMessage(resp));
                }
            } catch (e) { /* dialog already shown */ }
            btn.disabled = false;
        };
    }

    /* ═════════ forced password change (temporary password) ═════════ */
    function forcePasswordChange() {
        return new Promise(resolve => {
            const field = (label, ph) => {
                const l = vdEl('label', null, label);
                const i = vdEl('input'); i.type = 'password'; i.placeholder = ph;
                return { l, i };
            };
            const cur = field('Current (temporary) password', 'Your current password');
            const nw = field('New password', 'Minimum 6 characters');
            const cf = field('Confirm new password', 'Re-enter new password');
            const err = vdEl('div', 'error-text');
            const out = vdBtn('Sign out', 'btn-ghost', () => logout());
            const save = vdBtn('Save and continue', 'btn-primary', async () => {
                err.textContent = '';
                if (!cur.i.value) { err.textContent = 'Please enter your current password.'; return; }
                if (nw.i.value.length < 6) { err.textContent = 'New password must be at least 6 characters.'; return; }
                if (nw.i.value === cur.i.value || nw.i.value === 'Welcome@123') { err.textContent = 'Please choose a password different from the temporary one.'; return; }
                if (nw.i.value !== cf.i.value) { err.textContent = 'Passwords do not match.'; return; }
                save.disabled = true;
                try {
                    const resp = await api.put('/api/employee/auth/password/' + profile.employeeId,
                        { currentPassword: cur.i.value, newPassword: nw.i.value });
                    if (resp.ok) { toast('Password updated'); m.close(); resolve(); return; }
                    await showError('Could not change password', await apiMessage(resp));
                } catch (e) { /* dialog already shown */ }
                save.disabled = false;
            });
            const m = vdModal('warn', 'Set a new password',
                [vdText('You are still using a temporary password. Please choose your own before continuing.'),
                    cur.l, cur.i, nw.l, nw.i, cf.l, cf.i, err], [out, save]);
            cur.i.focus();
        });
    }

    /* ═════════ start ═════════ */
    async function init() {
        $('sbName').textContent = profile.name || '';
        $('sbDesig').textContent = [profile.designation, profile.empCode].filter(Boolean).join(' • ');
        try {
            const resp = await api.get('/api/employee/me');
            if (resp.ok) {
                const me = await resp.json();
                profile = Object.assign({}, profile, {
                    name: me.name, empCode: me.empCode, designation: me.designation,
                    email: me.email, departmentId: me.departmentId, department: me.department
                });
                saveSession(getToken(), profile);
                $('sbName').textContent = profile.name || '';
                $('sbDesig').textContent = [profile.designation, profile.empCode].filter(Boolean).join(' • ');
                if (me.mustChangePassword) await forcePasswordChange();
            }
        } catch (e) { /* offline — the dialog was already shown */ }
        refreshAttention(false);
        route();
    }
    init();
})();
(function () {
    const $ = id => document.getElementById(id);
    const token = new URLSearchParams(window.location.search).get('token');
    let userType = 'EMPLOYEE';          // 'ADMIN' = staff account (desktop Admin app, no web sign-in)

    function show(name) {
        ['checkPanel', 'formPanel', 'donePanel', 'badPanel'].forEach(p =>
            $(p).classList.toggle('hidden', p !== name));
    }
    function showBad(text) {
        $('badText').textContent = text;
        show('badPanel');
    }

    /* ───────── check the link before showing the form ───────── */
    async function init() {
        if (!token) {
            showBad('This reset link is missing its code. Please use the link from your email, or request a new one.');
            return;
        }
        try {
            const resp = await fetch(API_BASE + '/api/reset-password/check?token=' + encodeURIComponent(token));
            const data = await resp.json().catch(() => ({}));
            if (data.valid) {
                userType = data.userType || 'EMPLOYEE';
                show('formPanel');
                $('newPwd').focus();
            } else {
                showBad('This reset link has expired or was already used. Links work once and expire after 30 minutes.');
            }
        } catch (ex) {
            await showError('Cannot reach the server',
                'VaultDesk could not be reached. It may be restarting — please try again in a moment.');
            show('formPanel');   // the final reset still checks the link on the server
        }
    }

    /* ───────── live "passwords match" hint ───────── */
    function updateHint() {
        const a = $('newPwd').value, b = $('confirmPwd').value, h = $('matchHint');
        if (!b) { h.innerHTML = '&nbsp;'; h.style.color = ''; return; }
        if (a === b) { h.textContent = '✔ Passwords match'; h.style.color = 'var(--green)'; }
        else { h.textContent = 'Passwords do not match yet'; h.style.color = 'var(--red)'; }
    }
    $('newPwd').addEventListener('input', updateHint);
    $('confirmPwd').addEventListener('input', updateHint);

    /* ───────── submit ───────── */
    $('resetForm').addEventListener('submit', async e => {
        e.preventDefault();
        const status = $('statusMsg'), btn = $('resetBtn');
        const nw = $('newPwd').value, cf = $('confirmPwd').value;
        status.textContent = '';

        if (nw.length < 6) { status.textContent = 'Password must be at least 6 characters.'; return; }
        if (nw === 'Welcome@123') { status.textContent = 'Please choose a password other than the default.'; return; }
        if (nw !== cf) { status.textContent = 'Passwords do not match.'; return; }

        btn.disabled = true;
        btn.textContent = 'Saving…';
        try {
            const resp = await fetch(API_BASE + '/api/reset-password', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ token, newPassword: nw })
            });
            const data = await resp.json().catch(() => ({}));

            if (resp.status === 200 && data.success) {
                toast('Password updated');
                showDone();
                return;
            }
            const msg = data.message || ('The server returned an error (' + resp.status + ').');
            if (resp.status === 400 && /invalid or has expired/i.test(msg)) {
                showBad('This reset link has expired or was already used. Links work once and expire after 30 minutes.');
            } else if (resp.status === 400) {
                status.textContent = msg;                       // a password rule, shown inline
            } else {
                await showError('Could not reset password', msg);
            }
        } catch (ex) {
            await showError('Cannot reach the server',
                'VaultDesk could not be reached. It may be restarting — please try again in a moment.');
        }
        btn.disabled = false;
        btn.textContent = 'Reset password';
    });

    /* ───────── success ───────── */
    function showDone() {
        show('donePanel');
        if (userType === 'ADMIN') {
            $('doneText').textContent =
                'Your password was changed. Open the VaultDesk Admin app and sign in with your new password. ' +
                'Any older sessions were signed out.';
            $('doneBtn').classList.add('hidden');
            return;
        }
        let left = 10;
        const text = () => 'Your password was changed and any older sessions were signed out. ' +
            'Taking you to sign in in ' + left + 's…';
        $('doneText').textContent = text();
        const go = () => { window.location.href = '/portal/login.html'; };
        $('doneBtn').onclick = go;
        const timer = setInterval(() => {
            left--;
            if (left <= 0) { clearInterval(timer); go(); }
            else $('doneText').textContent = text();
        }, 1000);
    }

    $('newLinkBtn').addEventListener('click', () => {
        window.location.href = '/portal/login.html?forgot=1';
    });

    init();
})();
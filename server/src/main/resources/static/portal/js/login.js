(function () {
    // already signed in? go straight to the portal
    if (getToken()) { window.location.href = '/portal/index.html'; return; }

    const $ = id => document.getElementById(id);
    const signinPanel = $('signinPanel'), changePanel = $('changePanel');
    const statusMsg = $('statusMsg'), changeMsg = $('changeMsg');
    const loginBtn = $('loginBtn'), changeBtn = $('changeBtn');
    let pending = null;   // { data: loginResponse, password: the temporary password just typed }

    function setBusy(btn, busy, text) {
        btn.disabled = busy;
        btn.textContent = text;
    }

    /** tone: 'amber' | 'green' | 'blue' */
    function showNotice(label, text, tone) {
        const box = $('noticeBox');
        box.className = 'callout callout-' + (tone || 'amber');
        if (tone === 'blue') box.className = 'callout';
        $('noticeLabel').textContent = label;
        $('noticeText').textContent = text;
    }

    // message left by an ended session, shown once
    const flash = takeFlash();
    if (flash) showNotice('Notice', flash, 'amber');

    $('togglePwd').addEventListener('click', () => {
        const f = $('password');
        const show = f.type === 'password';
        f.type = show ? 'text' : 'password';
        $('togglePwd').textContent = show ? 'Hide' : 'Show';
    });

    /* ───────── sign in ───────── */
    $('loginForm').addEventListener('submit', async e => {
        e.preventDefault();
        const username = $('username').value.trim();
        const password = $('password').value;
        statusMsg.textContent = '';
        if (!username || !password) {
            statusMsg.textContent = 'Please enter your username and password.';
            return;
        }
        setBusy(loginBtn, true, 'Signing in…');
        try {
            const resp = await fetch(API_BASE + '/api/employee/auth/login', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ username, password })
            });
            const data = await resp.json().catch(() => ({}));

            if (resp.status === 200 && data.success) {
                if (data.mustChangePassword) {
                    pending = { data, password };
                    showChangePanel(data.name);
                } else {
                    finishLogin(data);
                }
            } else if (resp.status === 401) {
                statusMsg.textContent = 'Invalid username or password.';
            } else if (resp.status === 429) {
                await showError('Too many failed attempts', data.message || 'Please wait a few minutes and try again.');
            } else {
                await showError('Could not sign in', data.message || ('The server returned an error (' + resp.status + ').'));
            }
        } catch (ex) {
            await showError('Cannot reach the server',
                'VaultDesk could not be reached. It may be restarting — please try again in a moment.');
        } finally {
            setBusy(loginBtn, false, 'Sign in');
        }
    });

    function finishLogin(data) {
        saveSession(data.token, {
            employeeId: data.employeeId,
            name: data.name,
            empCode: data.empCode,
            designation: data.designation,
            departmentId: data.departmentId,
            email: data.email
        });
        window.location.href = '/portal/index.html';
    }

    /* ───────── forced password change ───────── */
    function showChangePanel(name) {
        $('password').value = '';
        signinPanel.classList.add('hidden');
        changePanel.classList.remove('hidden');
        $('noticeBox').classList.add('hidden');
        $('changeSub').textContent = 'Hi ' + (name || 'there') +
            ', you are using a temporary password. Choose your own to continue.';
        changeMsg.textContent = '';
        $('newPwd').value = '';
        $('confirmPwd').value = '';
        $('newPwd').focus();
    }

    $('changeForm').addEventListener('submit', async e => {
        e.preventDefault();
        if (!pending) return;
        const nw = $('newPwd').value, cf = $('confirmPwd').value;
        changeMsg.textContent = '';
        if (nw.length < 6) { changeMsg.textContent = 'Password must be at least 6 characters.'; return; }
        if (nw === pending.password || nw === 'Welcome@123') {
            changeMsg.textContent = 'Please choose a password different from your temporary one.';
            return;
        }
        if (nw !== cf) { changeMsg.textContent = 'Passwords do not match.'; return; }

        setBusy(changeBtn, true, 'Saving…');
        try {
            const resp = await fetch(API_BASE + '/api/employee/auth/password/' + pending.data.employeeId, {
                method: 'PUT',
                headers: {
                    'Content-Type': 'application/json',
                    'Authorization': 'Bearer ' + pending.data.token
                },
                body: JSON.stringify({ currentPassword: pending.password, newPassword: nw })
            });
            const data = await resp.json().catch(() => ({}));
            if (resp.status === 200) {
                toast('Password updated');
                const done = pending.data;
                pending = null;
                setTimeout(() => finishLogin(done), 700);
                return;   // keep the button disabled while we redirect
            }
            await showError('Could not change password', data.message || ('The server returned an error (' + resp.status + ').'));
        } catch (ex) {
            await showError('Cannot reach the server',
                'VaultDesk could not be reached. It may be restarting — please try again in a moment.');
        }
        setBusy(changeBtn, false, 'Save and continue');
    });

    $('backLink').addEventListener('click', e => {
        e.preventDefault();
        if (pending) {
            // the temporary session was never saved — also end it on the server
            fetch(API_BASE + '/api/employee/auth/logout', {
                method: 'POST',
                headers: { 'Authorization': 'Bearer ' + pending.data.token }
            }).catch(() => {});
            pending = null;
        }
        changePanel.classList.add('hidden');
        signinPanel.classList.remove('hidden');
        $('username').focus();
    });

    /* ───────── forgot password ───────── */
    $('forgotLink').addEventListener('click', async e => {
        e.preventDefault();
        const username = await showPrompt({
            title: 'Reset your password',
            message: 'Enter your username. If it has an email address on file, we will send you a reset link.',
            multiline: false,
            placeholder: 'Username',
            value: $('username').value.trim(),
            okText: 'Send reset link',
            maxLength: 100
        });
        if (!username) return;
        try {
            const resp = await fetch(API_BASE + '/api/forgot-password', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ username, userType: 'EMPLOYEE' })
            });
            const data = await resp.json().catch(() => ({}));
            if (resp.status === 200) {
                showNotice('Check your email', data.message || 'If that username exists, a reset link has been sent.', 'green');
                toast('Reset request received', 'info');
            } else {
                await showError('Could not send reset link', data.message || ('The server returned an error (' + resp.status + ').'));
            }
        } catch (ex) {
            await showError('Cannot reach the server',
                'VaultDesk could not be reached. It may be restarting — please try again in a moment.');
        }
    });

        $('username').focus();
        if (new URLSearchParams(window.location.search).get('forgot') === '1') $('forgotLink').click();
})();
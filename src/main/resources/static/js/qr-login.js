// qr-login.js — passwordless login via QR scanned by an authenticated device.
(function () {
    const box = document.getElementById('qrBox');
    const status = document.getElementById('qrStatus');
    let pollTimer = null;
    let challengeId = null;

    async function bootstrap() {
        const res = await fetch('/web/auth/qr/start', { method: 'POST' });
        if (!res.ok) { status.textContent = 'failed to start'; return; }
        const json = await res.json();
        challengeId = json.challenge_id;
        const qr = qrcode(0, 'M');
        qr.addData(json.payload);
        qr.make();
        const image = new Image(240, 240);
        image.alt = 'QR';
        image.src = qr.createDataURL(6);
        box.replaceChildren(image);
        pollTimer = setInterval(poll, 2000);
        // Auto-stop after the challenge would have expired anyway
        setTimeout(stop, (json.ttl_seconds || 60) * 1000 + 5000);
    }

    async function poll() {
        if (!challengeId) return;
        const res = await fetch('/web/auth/qr/status?challenge_id=' + encodeURIComponent(challengeId));
        if (!res.ok) return;
        const json = await res.json();
        if (json.status === 'approved' && json.redirect) {
            stop();
            // Full reload — sidebar / icons / privacy / 2FA model attribute
            // all need to reflect the freshly authenticated user.
            window.location.href = json.redirect;
        } else if (json.status === 'expired') {
            stop();
            status.textContent = 'expired — refresh the page';
        }
    }

    function stop() {
        if (pollTimer) { clearInterval(pollTimer); pollTimer = null; }
    }

    bootstrap();
})();

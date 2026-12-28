// Require native WebAuthn JSON support so credential data stays in browser APIs.
window.AphroditeFactors = (() => {
    const credential = window.PublicKeyCredential;
    function supported(node) {
        return !!(isSecureContext && node.dataset.passkeyOrigin === location.origin && navigator.credentials
            && credential?.parseCreationOptionsFromJSON && credential.parseRequestOptionsFromJSON
            && credential.prototype.toJSON);
    }

    async function perform(result, creating, signal) {
        const {publicKey} = JSON.parse(result.options);
        const response = creating
            ? await navigator.credentials.create({publicKey: credential.parseCreationOptionsFromJSON(publicKey), signal})
            : await navigator.credentials.get({publicKey: credential.parseRequestOptionsFromJSON(publicKey), signal});
        if (!response) throw new Error('No credential');
        return JSON.stringify(response.toJSON());
    }

    function configure(form, method, fallback) {
        const app = method === 'totp';
        const code = form.elements.otp_code;
        const toggle = form.querySelector('[data-use-recovery]');
        function mode() {
            const recovery = toggle?.checked === true;
            code.maxLength = recovery ? 35 : app ? 6 : 7;
            code.pattern = recovery ? '(?:[A-Fa-f0-9]{8}-?){3}[A-Fa-f0-9]{8}' : app ? '[0-9]{6}' : '[0-9]{7}';
            code.inputMode = recovery ? 'text' : 'numeric';
            code.spellcheck = false;
            code.value = '';
            form.querySelector('.code-label').textContent = window.t(
                recovery ? 'ui.sec.code' : app ? 'ui.factors.code' : 'ui.account.code');
            form.querySelector('.factor-hint').textContent = window.t(
                recovery ? 'ui.sec.enterCode' : app ? 'ui.factors.enter' : fallback);
        }
        if (toggle) {
            toggle.disabled = toggle.checked = method === 'recovery';
            toggle.onchange = () => { mode(); code.focus(); };
        }
        mode();
    }
    return {supported, perform, configure};
})();

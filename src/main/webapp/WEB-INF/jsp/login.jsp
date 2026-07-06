<%@ include file="layout/head.jspf" %>
<body class="auth-page">
<div class="auth-shell">
    <aside class="auth-brand-panel">
        <div class="auth-brand-inner">
            <div class="auth-logo">🌹</div>
            <h2>Aphrodite</h2>
            <p class="auth-tagline">Messenger sicuro con crittografia end-to-end, chain ratchet e zero WebSocket.</p>
            <ul class="auth-features">
                <li><span class="feat-icon">🔒</span> Chat segreta E2E</li>
                <li><span class="feat-icon">⛓</span> Chain key ratchet su ogni richiesta</li>
                <li><span class="feat-icon">🛡</span> Cookie HttpOnly · SameSite Strict</li>
                <li><span class="feat-icon">📡</span> Real-time via SSE firmato</li>
            </ul>
        </div>
    </aside>
    <div class="auth-card">
        <h1><spring:message code="ui.login.title"/></h1>
        <div class="error" data-error hidden></div>
        <form action="/web/login" method="post" data-ajax>
            <label><spring:message code="ui.label.username"/>
                <input type="text" name="username" required autofocus placeholder="username">
            </label>
            <label><spring:message code="ui.label.password"/>
                <input type="password" name="password" required placeholder="••••••••">
            </label>
            <button type="submit" class="primary"><spring:message code="ui.login.submit"/></button>
        </form>
        <p class="muted"><spring:message code="ui.login.no_account"/> <a href="/register"><spring:message code="ui.register.submit"/></a></p>
        <p class="muted"><a href="/login/qr">QR Login →</a></p>
    </div>
</div>
<script src="/js/auth.js"></script>
</body>
</html>

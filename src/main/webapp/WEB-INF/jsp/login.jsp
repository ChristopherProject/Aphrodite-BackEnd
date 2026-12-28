<%@ include file="layout/head.jspf" %>
<body class="auth-page">
<%@ include file="layout/icons.jspf" %>
<main class="auth-card">
    <svg class="icon auth-mark" aria-hidden="true"><use href="#i-shell"/></svg>
    <h1><spring:message code="ui.login.title"/></h1>
    <form action="/web/login" method="post" data-ajax>
        <div class="error" role="alert" data-error hidden></div>
        <label><spring:message code="ui.label.username"/>
            <input type="text" name="username" autocomplete="username" required autofocus>
        </label>
        <label><spring:message code="ui.label.password"/>
            <input type="password" name="password" autocomplete="current-password" required>
        </label>
        <button type="submit" class="primary"><spring:message code="ui.login.submit"/></button>
    </form>
    <a class="auth-qr" href="/login/qr">
        <svg class="icon" aria-hidden="true" viewBox="0 0 24 24">
            <path d="M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14v3h3v4m4-7h-3m3 4v3m-7 0h.1"/>
        </svg>
        <spring:message code="ui.login.qr"/>
    </a>
    <p class="muted"><spring:message code="ui.login.no_account"/> <a href="/register"><spring:message code="ui.register.submit"/></a></p>
</main>
<script src="/js/auth.js"></script>
</body>
</html>

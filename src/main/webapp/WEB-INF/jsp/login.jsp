<%@ include file="layout/head.jspf" %>
<body class="auth-page">
<div class="auth-card">
    <h1><spring:message code="ui.login.title"/></h1>
    <div class="error" data-error hidden></div>
    <form action="/web/login" method="post" data-ajax>
        <label><spring:message code="ui.label.username"/>
            <input type="text" name="username" required autofocus>
        </label>
        <label><spring:message code="ui.label.password"/>
            <input type="password" name="password" required>
        </label>
        <button type="submit" class="primary"><spring:message code="ui.login.submit"/></button>
    </form>
    <p class="muted"><spring:message code="ui.login.no_account"/> <a href="/register"><spring:message code="ui.register.submit"/></a></p>
    <p class="muted"><a href="/login/qr">QR Login</a></p>
</div>
<script src="/js/auth.js"></script>
</body>
</html>

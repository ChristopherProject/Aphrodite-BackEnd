<%@ include file="layout/head.jspf" %>
<body class="auth-page">
<%@ include file="layout/icons.jspf" %>
<main class="auth-card">
    <svg class="icon auth-mark" aria-hidden="true"><use href="#i-shell"/></svg>
    <h1><spring:message code="ui.login.title"/></h1>
    <p id="loginStatus" role="status" hidden></p>
    <label class="shared-login"><input type="checkbox" id="sharedLogin"><span></span></label>
    <script src="/js/device.js"></script>
    <form id="loginForm" action="/web/login" method="post">
        <label><spring:message code="ui.label.username"/>
            <input type="text" name="username" autocomplete="username" required autofocus>
        </label>
        <label><spring:message code="ui.label.password"/>
            <input type="password" name="password" autocomplete="current-password" required>
        </label>
        <button type="submit" class="primary"><spring:message code="ui.login.submit"/></button>
        <button type="button" class="link" id="forgotPassword"><spring:message code="ui.account.forgot"/></button>
    </form>
    <form id="login2faForm" action="/web/login/2fa" method="post" hidden>
        <p class="muted factor-hint"><spring:message code="ui.twofactor.code_sent"/></p>
        <input type="hidden" name="challenge_id">
        <%@ include file="layout/account-code.jspf" %>
        <%@ include file="layout/use-recovery.jspf" %>
        <button type="submit" class="primary"><spring:message code="ui.login.submit"/></button>
        <button type="button" class="link" data-back><spring:message code="ui.account.back"/></button>
    </form>
    <form id="recoveryForm" method="post" hidden>
        <label><spring:message code="ui.label.username"/>
            <input name="username" autocomplete="username" required>
        </label>
        <label><spring:message code="ui.register.channel"/>
            <select name="channel">
                <option value="email"><spring:message code="ui.channel.email"/></option>
                <c:if test="${smsAvailable}"><option value="sms"><spring:message code="ui.channel.sms"/></option></c:if>
            </select>
        </label>
        <label><spring:message code="ui.account.email"/>
            <input type="email" name="email" autocomplete="email" required>
        </label>
        <button type="submit" class="primary"><spring:message code="ui.account.sendCode"/></button>
        <button type="button" class="link" data-back><spring:message code="ui.account.back"/></button>
    </form>
    <form id="resetForm" method="post" hidden>
        <p class="muted"><spring:message code="ui.account.recoveryHint"/></p>
        <input type="hidden" name="username" autocomplete="username">
        <%@ include file="layout/account-code.jspf" %>
        <label><spring:message code="ui.account.newPassword"/>
            <input type="password" name="new_password" minlength="8" maxlength="128" autocomplete="new-password" required>
        </label>
        <button type="submit" class="primary"><spring:message code="ui.account.reset"/></button>
        <button type="button" class="link" data-back><spring:message code="ui.account.back"/></button>
    </form>
    <div id="loginOptions">
        <button id="loginPasskey" type="button" class="link" data-passkey-origin="<c:out value='${passkeyOrigin}'/>" hidden>
            <spring:message code="ui.factors.login"/>
        </button>
        <a class="auth-qr" href="/login/qr">
            <svg class="icon" aria-hidden="true" viewBox="0 0 24 24">
                <path d="M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14v3h3v4m4-7h-3m3 4v3m-7 0h.1"/>
            </svg>
            <spring:message code="ui.login.qr"/>
        </a>
        <p class="muted"><spring:message code="ui.login.no_account"/> <a href="/register"><spring:message code="ui.register.submit"/></a></p>
    </div>
    <p class="muted"><a href="/beta"><spring:message code="ui.beta.link"/></a></p>
</main>
<script src="/js/i18n.js"></script>
<script src="/js/factors.js"></script>
<script src="/js/login.js"></script>
</body>
</html>

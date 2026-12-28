<%@ include file="layout/head.jspf" %>
<body class="auth-page">
<%@ include file="layout/icons.jspf" %>
<main class="auth-card">
    <svg class="icon auth-mark" aria-hidden="true"><use href="#i-shell"/></svg>
    <h1><spring:message code="ui.register.title"/></h1>
    <div class="error" role="alert" data-error hidden></div>

    <form id="registerStartForm">
        <label><spring:message code="ui.label.username"/>
            <input type="text" name="username" autocomplete="username" required autofocus>
        </label>
        <label><spring:message code="ui.label.password"/>
            <input type="password" name="password" autocomplete="new-password" minlength="8" required>
        </label>
        <div class="auth-phone">
            <label><spring:message code="ui.label.country_code"/>
                <input type="tel" name="country_code" autocomplete="tel-country-code" placeholder="+39" required>
            </label>
            <label><spring:message code="ui.label.number"/>
                <input type="tel" name="number" autocomplete="tel-national" required>
            </label>
        </div>
        <label><spring:message code="ui.channel.email"/>
            <input type="email" name="email" autocomplete="email">
        </label>
        <label><spring:message code="ui.register.channel"/>
            <select name="channel">
                <option value="email"><spring:message code="ui.channel.email"/></option>
                <option value="sms"><spring:message code="ui.channel.sms"/></option>
            </select>
        </label>
        <c:if test="${invitationRequired}">
            <label><spring:message code="ui.garden.inviteCode"/>
                <input type="text" name="invitation" maxlength="64" required autocomplete="off" spellcheck="false">
            </label>
        </c:if>
        <details class="garden-signup">
            <summary><spring:message code="ui.garden.signup"/></summary>
            <p><spring:message code="ui.garden.signupNote"/></p>
            <%@ include file="layout/garden-interests.jspf" %>
        </details>
        <button type="submit" class="primary"><spring:message code="ui.register.submit"/></button>
    </form>

    <form id="registerConfirmForm" hidden>
        <p class="muted"><spring:message code="ui.register.otp_sent"/></p>
        <input type="hidden" name="challenge_id">
        <label>OTP
            <input type="text" name="otp_code" inputmode="numeric" pattern="[0-9]{7}" required autocomplete="one-time-code">
        </label>
        <button type="submit" class="primary"><spring:message code="ui.register.confirm"/></button>
    </form>

    <p class="muted"><spring:message code="ui.register.have_account"/> <a href="/login"><spring:message code="ui.login.submit"/></a></p>
</main>
<script src="/js/register.js"></script>
</body>
</html>

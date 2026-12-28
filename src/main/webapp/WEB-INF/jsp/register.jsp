<%@ include file="layout/head.jspf" %>
<body class="auth-page">
<%@ include file="layout/icons.jspf" %>
<main class="auth-card">
    <svg class="icon auth-mark" aria-hidden="true"><use href="#i-shell"/></svg>
    <h1><spring:message code="ui.register.title"/></h1>
    <div class="error" role="alert" data-error data-retry="<spring:message code='ui.error.generic' htmlEscape='true'/>" hidden></div>

    <c:if test="${!beta.open()}"><p role="status"><spring:message code="ui.beta.paused"/></p></c:if>
    <c:if test="${beta.open()}">
    <form id="registerStartForm" method="post" action="/web/register/start">
        <label><spring:message code="ui.label.username"/>
            <input type="text" name="username" autocomplete="username" required autofocus minlength="3" maxlength="32" pattern="[A-Za-z0-9_]{3,32}">
        </label>
        <label><spring:message code="ui.label.password"/>
            <input type="password" name="password" autocomplete="new-password" minlength="8" maxlength="128" required>
        </label>
        <div class="auth-phone">
            <label><spring:message code="ui.label.country_code"/>
                <input type="tel" name="country_code" autocomplete="tel-country-code" pattern="[+][0-9]{1,4}" placeholder="+39" required>
            </label>
            <label><spring:message code="ui.label.number"/>
                <input type="tel" name="number" autocomplete="tel-national" pattern="[0-9]{4,15}" required>
            </label>
        </div>
        <label><spring:message code="ui.channel.email"/>
            <input type="email" name="email" autocomplete="email" maxlength="254" required>
        </label>
        <label><spring:message code="ui.register.channel"/>
            <select name="channel">
                <option value="email"><spring:message code="ui.channel.email"/></option>
                <c:if test="${smsAvailable}"><option value="sms"><spring:message code="ui.channel.sms"/></option></c:if>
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
        <c:if test="${beta.managed()}">
            <fieldset class="beta-accept">
                <legend><spring:message code="ui.beta.version"/> <c:out value="${beta.version()}"/></legend>
                <input type="hidden" name="beta_version" value="${beta.version()}">
                <p><a href="/beta#terms"><spring:message code="ui.beta.terms"/></a> ·
                   <a href="/beta#rules"><spring:message code="ui.beta.rules"/></a> ·
                   <a href="/beta#privacy"><spring:message code="ui.beta.privacy"/></a></p>
                <label><input type="checkbox" required name="adult" value="true"><spring:message code="ui.beta.adult"/></label>
                <label><input type="checkbox" required name="terms" value="true"><spring:message code="ui.beta.agree"/></label>
            </fieldset>
        </c:if>
        <button type="submit" class="primary"><spring:message code="ui.register.submit"/></button>
    </form>

    <form id="registerConfirmForm" method="post" action="/web/register/confirm" hidden>
        <p class="muted"><spring:message code="ui.register.otp_sent"/></p>
        <input type="hidden" name="challenge_id">
        <label>OTP
            <input type="text" name="otp_code" inputmode="numeric" pattern="[0-9]{7}" required autocomplete="one-time-code">
        </label>
        <button type="submit" class="primary"><spring:message code="ui.register.confirm"/></button>
    </form>

    </c:if>
    <p class="muted"><a href="/beta"><spring:message code="ui.beta.link"/></a></p>
    <p class="muted"><spring:message code="ui.register.have_account"/> <a href="/login"><spring:message code="ui.login.submit"/></a></p>
</main>
<c:if test="${beta.open()}"><script src="/js/register.js"></script></c:if>
</body>
</html>

<%@ include file="layout/head.jspf" %>
<body class="auth-page">
<div class="auth-card">
    <h1><spring:message code="ui.register.title"/></h1>
    <div class="error" data-error hidden></div>

    <form id="registerStartForm">
        <label><spring:message code="ui.label.username"/>
            <input type="text" name="username" required autofocus>
        </label>
        <label><spring:message code="ui.label.password"/>
            <input type="password" name="password" minlength="8" required>
        </label>
        <label><spring:message code="ui.label.country_code"/>
            <input type="text" name="country_code" placeholder="+39" required>
        </label>
        <label><spring:message code="ui.label.number"/>
            <input type="tel" name="number" required>
        </label>
        <label>Email
            <input type="email" name="email">
        </label>
        <label><spring:message code="ui.register.channel"/>
            <select name="channel">
                <option value="email"><spring:message code="ui.channel.email"/></option>
                <option value="sms"><spring:message code="ui.channel.sms"/></option>
            </select>
        </label>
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
</div>
<script src="/js/register.js"></script>
</body>
</html>

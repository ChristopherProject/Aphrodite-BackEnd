<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane">
        <header class="panel-header"><spring:message code="ui.menu.settings"/></header>
        <div class="profile-card">
            <h3><spring:message code="ui.privacy.title"/></h3>
            <form id="privacyForm" method="post" class="profile-form">
                <label><spring:message code="ui.privacy.last_seen"/>
                    <select name="last_seen">
                        <option value="everyone" ${privacy.last_seen == 'everyone' ? 'selected' : ''}><spring:message code="ui.privacy.everyone"/></option>
                        <option value="friends" ${privacy.last_seen == 'friends' ? 'selected' : ''}><spring:message code="ui.privacy.friends"/></option>
                        <option value="nobody" ${privacy.last_seen == 'nobody' ? 'selected' : ''}><spring:message code="ui.privacy.nobody"/></option>
                    </select>
                </label>
                <label><spring:message code="ui.privacy.calls"/>
                    <select name="calls">
                        <option value="everyone" ${privacy.calls == 'everyone' ? 'selected' : ''}><spring:message code="ui.privacy.everyone"/></option>
                        <option value="friends" ${privacy.calls == 'friends' ? 'selected' : ''}><spring:message code="ui.privacy.friends"/></option>
                        <option value="nobody" ${privacy.calls == 'nobody' ? 'selected' : ''}><spring:message code="ui.privacy.nobody"/></option>
                    </select>
                </label>
                <label><spring:message code="ui.privacy.messages"/>
                    <select name="messages">
                        <option value="everyone" ${privacy.messages == 'everyone' ? 'selected' : ''}><spring:message code="ui.privacy.everyone"/></option>
                        <option value="friends" ${privacy.messages == 'friends' ? 'selected' : ''}><spring:message code="ui.privacy.friends"/></option>
                        <option value="nobody" ${privacy.messages == 'nobody' ? 'selected' : ''}><spring:message code="ui.privacy.nobody"/></option>
                    </select>
                </label>
                <button type="submit" class="primary"><spring:message code="ui.account.save"/></button>
                <output role="status"></output>
            </form>
        </div>
        <div class="profile-card" id="appearanceSettings">
            <h3><spring:message code="ui.style.title"/></h3>
            <div class="profile-form">
                <label><spring:message code="ui.style.theme"/>
                    <select id="themeChoice">
                        <option value="light"><spring:message code="ui.style.light"/></option>
                        <option value="dark"><spring:message code="ui.style.dark"/></option>
                        <option value="auto"><spring:message code="ui.style.auto"/></option>
                    </select>
                </label>
                <label><spring:message code="ui.style.wall"/>
                    <select id="wallChoice">
                        <option value="sea"><spring:message code="ui.style.sea"/></option>
                        <option value="iris"><spring:message code="ui.style.iris"/></option>
                        <option value="sky"><spring:message code="ui.style.sky"/></option>
                        <option value="plain"><spring:message code="ui.style.plain"/></option>
                    </select>
                </label>
                <div class="wall-preview" aria-hidden="true"></div>
            </div>
        </div>
        <div class="profile-card" id="appSettings">
            <h3><spring:message code="ui.push.title"/></h3>
            <button type="button" class="primary" id="pushToggle" disabled><spring:message code="ui.push.enable"/></button>
            <p class="muted" role="status" id="pushStatus"></p>
            <button type="button" class="primary" id="installApp" hidden><spring:message code="ui.push.install"/></button>
            <p class="muted" id="installHint"><spring:message code="ui.push.hint"/></p>
        </div>
        <section class="profile-card security-card" id="securitySettings">
            <h3><spring:message code="ui.account.factor"/></h3>
            <c:choose>
                <c:when test="${twoFactorEnabled}">
                    <p class="status-on"><spring:message code="ui.account.factorOn"/> ·
                        <c:choose>
                            <c:when test="${twoFactorChannel == 'totp'}"><spring:message code="ui.factors.totp"/></c:when>
                            <c:when test="${twoFactorChannel == 'sms'}"><spring:message code="ui.channel.sms"/></c:when>
                            <c:otherwise><spring:message code="ui.channel.email"/></c:otherwise>
                        </c:choose>
                    </p>
                </c:when>
                <c:otherwise><p class="muted"><spring:message code="ui.account.factorOff"/></p></c:otherwise>
            </c:choose>
            <c:choose>
                <c:when test="${canEmail or canSms or canTotp or twoFactorEnabled}">
                    <form id="twofactorForm" class="profile-form" method="post">
                        <input type="hidden" name="enabled" value="${not twoFactorEnabled}">
                        <c:if test="${not twoFactorEnabled}">
                            <label><spring:message code="ui.register.channel"/>
                                <select name="channel">
                                    <c:if test="${canEmail}"><option value="email"><spring:message code="ui.channel.email"/></option></c:if>
                                    <c:if test="${canSms}"><option value="sms"><spring:message code="ui.channel.sms"/></option></c:if>
                                    <c:if test="${canTotp}"><option value="totp"><spring:message code="ui.factors.totp"/></option></c:if>
                                </select>
                            </label>
                        </c:if>
                        <%@ include file="layout/account-password.jspf" %>
                        <button type="submit" class="primary">
                            <c:choose>
                                <c:when test="${twoFactorEnabled}"><spring:message code="ui.account.disable"/></c:when>
                                <c:otherwise><spring:message code="ui.account.enable"/></c:otherwise>
                            </c:choose>
                        </button>
                        <output role="status"></output>
                    </form>
                    <form id="factorCode" class="profile-form" method="post" hidden>
                        <div id="totpSetup" hidden>
                            <p><spring:message code="ui.factors.scan"/></p>
                            <img alt="" id="totpImage">
                            <code id="totpSecret"></code>
                            <p class="muted"><spring:message code="ui.factors.keep"/></p>
                        </div>
                        <p class="muted factor-hint"><spring:message code="ui.account.confirmFactor"/></p>
                        <input type="hidden" name="challenge_id">
                        <%@ include file="layout/account-code.jspf" %>
                        <div class="security-actions">
                            <button type="button" class="link"><spring:message code="ui.action.cancel"/></button>
                            <button type="submit" class="primary"><spring:message code="ui.register.confirm"/></button>
                        </div>
                        <output role="status"></output>
                    </form>
                </c:when>
                <c:otherwise><p class="muted"><spring:message code="ui.account.unavailable"/></p></c:otherwise>
            </c:choose>
        </section>
        <section class="profile-card security-card" id="passkeyCard" data-passkey-origin="<c:out value='${passkeyOrigin}'/>">
            <h3><spring:message code="ui.factors.keys"/></h3>
            <p class="muted" id="passkeyHint"><spring:message code="ui.factors.hint"/></p>
            <form class="profile-form" id="addPasskey" method="post" hidden>
                <label><spring:message code="ui.factors.name"/>
                    <input type="text" name="label" maxlength="60" required autocomplete="off">
                </label>
                <%@ include file="layout/account-password.jspf" %>
                <button type="submit" class="primary"><spring:message code="ui.factors.add"/></button>
                <output role="status"></output>
            </form>
            <ul id="passkeyList"></ul>
            <form class="profile-form" id="removePasskey" method="post" hidden>
                <strong id="removeLabel"></strong>
                <input type="hidden" name="id">
                <%@ include file="layout/account-password.jspf" %>
                <div class="security-actions">
                    <button type="button" class="link"><spring:message code="ui.action.cancel"/></button>
                    <button type="submit" class="primary danger"><spring:message code="ui.factors.remove"/></button>
                </div>
                <output role="status"></output>
            </form>
            <output id="passkeyStatus" role="status"></output>
        </section>
        <section class="profile-card security-card">
            <div class="security-actions">
                <h3><spring:message code="ui.account.sessions"/></h3>
                <button type="button" class="link" id="refreshSessions"><spring:message code="ui.account.refresh"/></button>
            </div>
            <ul id="sessionList"></ul>
            <output id="sessionStatus" role="status"></output>
        </section>
        <section class="profile-card security-card">
            <h3><spring:message code="ui.account.data"/></h3>
            <details>
                <summary><spring:message code="ui.account.export"/></summary>
                <form id="exportForm" method="post" class="profile-form">
                    <p class="muted"><spring:message code="ui.account.exportHint"/></p>
                    <%@ include file="layout/account-password.jspf" %>
                    <button class="primary" type="submit"><spring:message code="ui.account.download"/></button>
                    <output role="status"></output>
                </form>
            </details>
            <details class="erase-account">
                <summary><spring:message code="ui.account.delete"/></summary>
                <form id="deleteForm" method="post" class="profile-form">
                    <p><spring:message code="ui.account.warning"/></p>
                    <label><span><spring:message code="ui.account.typeName"/> <strong><c:out value="${currentUser.username()}"/></strong></span>
                        <input name="confirmation" required autocomplete="off" spellcheck="false">
                    </label>
                    <%@ include file="layout/account-password.jspf" %>
                    <button type="submit" class="danger"><spring:message code="ui.account.permanent"/></button>
                    <output role="status"></output>
                </form>
            </details>
        </section>
    </section>
</main>
<script src="/js/factors.js"></script>
<script src="/js/settings.js"></script>
</body>
</html>

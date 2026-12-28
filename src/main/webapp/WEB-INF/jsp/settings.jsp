<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane">
        <header class="panel-header"><spring:message code="ui.menu.settings"/></header>
        <div class="profile-card">
            <h3><spring:message code="ui.privacy.title"/></h3>
            <form id="privacyForm" class="profile-form">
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
                <button type="submit" class="primary"><spring:message code="ui.action.publish"/></button>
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
    </section>
</main>
<script src="/js/settings.js"></script>
</body>
</html>

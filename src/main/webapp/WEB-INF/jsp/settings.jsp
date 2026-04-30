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
    </section>
</main>
<script src="/js/settings.js"></script>
</body>
</html>

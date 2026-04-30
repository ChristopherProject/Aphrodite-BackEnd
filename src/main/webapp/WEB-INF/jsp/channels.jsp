<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane">
        <header class="panel-header">
            <span>📢 <spring:message code="ui.menu.channels"/></span>
            <button id="newGroupBtn" class="primary"><spring:message code="ui.action.new_channel"/></button>
        </header>
        <ul class="contact-list">
            <c:forEach var="g" items="${groups}">
                <li class="contact" data-group-id="${g.group_id}">
                    <div class="avatar" style="display:flex;align-items:center;justify-content:center;color:white;font-weight:600;background:#e84393;">📢</div>
                    <div class="contact-meta">
                        <span class="contact-name">${g.name}</span>
                        <span class="muted" style="font-size:12px;">${g.member_count} <spring:message code="ui.label.subscribers"/></span>
                    </div>
                </li>
            </c:forEach>
        </ul>
    </section>
</main>

<dialog id="newGroupDialog">
    <form id="newGroupForm" data-is-channel="true">
        <label>Name
            <input type="text" name="name" required>
        </label>
        <label>Description
            <input type="text" name="description">
        </label>
        <input type="hidden" name="is_channel" value="true">
        <div class="dialog-actions">
            <button type="button" id="newGroupCancel"><spring:message code="ui.action.cancel"/></button>
            <button type="submit" class="primary"><spring:message code="ui.action.publish"/></button>
        </div>
    </form>
</dialog>
<script src="/js/groups.js"></script>
</body>
</html>

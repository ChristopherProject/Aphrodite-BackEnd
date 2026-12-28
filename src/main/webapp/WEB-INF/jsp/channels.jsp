<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane">
        <header class="panel-header">
            <span><spring:message code="ui.menu.channels"/></span>
            <button id="newGroupBtn" class="primary"><spring:message code="ui.action.new_channel"/></button>
        </header>
        <ul class="contact-list list-pane">
            <c:if test="${empty groups}">
                <li class="list-empty">
                    <svg class="icon" aria-hidden="true"><use href="#i-channels"/></svg>
                    <spring:message code="ui.channel.empty"/>
                </li>
            </c:if>
            <c:forEach var="g" items="${groups}">
                <li class="contact" data-group-id="${g.group_id}">
                    <div class="avatar placeholder tone-channel">
                        <svg class="icon" aria-hidden="true"><use href="#i-channels"/></svg>
                    </div>
                    <div class="contact-meta">
                        <span class="contact-name"><c:out value="${g.name}"/></span>
                        <span class="muted contact-sub">${g.member_count} <spring:message code="ui.label.subscribers"/></span>
                    </div>
                </li>
            </c:forEach>
        </ul>
    </section>
</main>

<dialog id="newGroupDialog" aria-labelledby="newGroupTitle">
    <h2 id="newGroupTitle"><spring:message code="ui.action.new_channel"/></h2>
    <form id="newGroupForm" data-is-channel="true">
        <label><spring:message code="ui.group.name"/>
            <input type="text" name="name" required>
        </label>
        <label><spring:message code="ui.group.description"/>
            <input type="text" name="description">
        </label>
        <input type="hidden" name="is_channel" value="true">
        <div class="dialog-actions">
            <button type="button" class="link" id="newGroupCancel"><spring:message code="ui.action.cancel"/></button>
            <button type="submit" class="primary"><spring:message code="ui.action.publish"/></button>
        </div>
    </form>
</dialog>
<script src="/js/groups.js"></script>
</body>
</html>

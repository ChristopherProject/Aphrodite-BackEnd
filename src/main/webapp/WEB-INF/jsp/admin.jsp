<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane">
        <header class="panel-header"><spring:message code="ui.admin.title"/></header>
        <div class="profile-card security-card">
            <a class="link" href="/admin/support"><spring:message code="ui.support.queue"/></a>
        </div>
        <details id="reportQueue" class="profile-card">
            <summary><spring:message code="ui.report.queue"/></summary>
            <div role="status"></div><ol></ol>
        </details>
        <table class="admin-table">
            <thead>
                <tr>
                    <th><spring:message code="ui.label.username"/></th>
                    <th>user_id</th>
                    <th>role</th>
                    <c:if test="${inspection}"><th><spring:message code="ui.label.last_seen"/></th></c:if>
                    <th></th>
                </tr>
            </thead>
            <tbody id="adminBody">
                <c:forEach var="u" items="${users}">
                    <tr data-user-id="${u.user_id}">
                        <td>${u.username}</td>
                        <td>${u.user_id}</td>
                        <td>${u.role}</td>
                        <c:if test="${inspection}"><td>${u.last_seen}</td></c:if>
                        <td>
                            <c:choose>
                                <c:when test="${u.banned}">
                                    <button class="primary" data-action="unban" data-user-id="${u.user_id}">
                                        <spring:message code="ui.admin.unban"/>
                                    </button>
                                </c:when>
                                <c:otherwise>
                                    <button class="danger" data-action="ban" data-user-id="${u.user_id}">
                                        <spring:message code="ui.admin.ban"/>
                                    </button>
                                </c:otherwise>
                            </c:choose>
                            <c:if test="${inspection}"><a href="/admin/inspect/${u.user_id}" class="link"><spring:message code="ui.admin.ghost"/></a></c:if>
                        </td>
                    </tr>
                </c:forEach>
            </tbody>
        </table>
    </section>
</main>
<script src="/js/admin.js"></script>
</body>
</html>

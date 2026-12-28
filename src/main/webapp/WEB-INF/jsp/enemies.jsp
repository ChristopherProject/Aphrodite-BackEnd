<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane">
        <header class="panel-header"><spring:message code="ui.label.blocked"/></header>
        <ul class="contact-list list-pane">
            <c:if test="${empty enemies}">
                <li class="list-empty"><spring:message code="ui.blocked.empty"/></li>
            </c:if>
            <c:forEach var="enemy" items="${enemies}">
                <li class="contact">
                    <img class="avatar" src="${empty enemy.profile_pic ? '/images/default-avatar.svg' : enemy.profile_pic}" alt="">
                    <div class="contact-meta">
                        <span class="contact-name"><c:out value="${enemy.username}"/></span>
                    </div>
                    <button class="link" data-action="remove-enemy" data-user-id="${enemy.user_id}">
                        <spring:message code="ui.action.unblock"/>
                    </button>
                </li>
            </c:forEach>
        </ul>
    </section>
</main>
<script src="/js/profile.js"></script>
</body>
</html>

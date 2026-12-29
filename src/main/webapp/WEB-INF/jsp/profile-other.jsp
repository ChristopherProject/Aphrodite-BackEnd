<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane">
        <header class="panel-header"><c:out value="${user.username}"/></header>
        <div class="profile-card profile-identity">
            <img class="avatar-lg" src="${empty user.profile_pic ? '/images/default-avatar.svg' : user.profile_pic}" alt="">
            <h2><c:out value="${user.username}"/></h2>
            <p class="muted"><c:out value="${user.biography}"/></p>
            <p class="garden-intent" id="gardenIntent" data-peer="<c:out value='${user.user_id}'/>" hidden></p>
            <dl id="gardenCard" class="garden-card-answers" hidden></dl>
            <div class="actions">
                <button class="primary" data-action="add-friend" data-user-id="${user.user_id}">
                    <spring:message code="ui.action.add_friend"/>
                </button>
                <button class="danger" data-action="add-enemy" data-user-id="${user.user_id}">
                    <spring:message code="ui.action.block"/>
                </button>
                <button type="button" class="link" data-report-kind="user" data-report-id="<c:out value='${user.user_id}'/>">
                    <spring:message code="ui.action.report"/>
                </button>
            </div>
        </div>
    </section>
</main>
<script src="/js/profile.js"></script>
</body>
</html>

<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane">
        <header class="panel-header"><spring:message code="ui.menu.profile"/></header>
        <div class="profile-card profile-identity">
            <img class="avatar-lg" src="${empty me.profile_pic ? '/images/default-avatar.svg' : me.profile_pic}" alt="">
            <h2><c:out value="${me.username}"/></h2>
            <p class="muted"><c:out value="${me.biography}"/></p>
            <p class="garden-intent" id="gardenIntent" hidden></p>
            <a class="garden-profile" href="/garden?view=preferences"><spring:message code="ui.garden.profile"/></a>
            <form id="bioForm" class="profile-form">
                <label><spring:message code="ui.label.biography"/>
                    <textarea name="biography" rows="3"><c:out value="${me.biography}"/></textarea>
                </label>
                <button type="submit" class="primary"><spring:message code="ui.action.edit"/></button>
            </form>
            <form id="photoForm" class="profile-form" enctype="multipart/form-data">
                <label><spring:message code="ui.action.upload"/>
                    <input type="file" name="photo" accept="image/*">
                </label>
                <button type="submit" class="primary"><spring:message code="ui.action.upload"/></button>
            </form>
        </div>
    </section>
</main>
<script src="/js/profile.js"></script>
</body>
</html>

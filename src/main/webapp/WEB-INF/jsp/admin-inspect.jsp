<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane">
        <header class="panel-header">
            <span><spring:message code="ui.admin.ghost"/> — ${inspect.username}</span>
            <a href="/admin" class="link"><spring:message code="ui.action.cancel"/></a>
        </header>
        <div class="profile-card">
            <img class="avatar-lg" src="${empty inspect.profile_pic ? '/images/default-avatar.png' : inspect.profile_pic}" alt="">
            <h2>${inspect.username}</h2>
            <p class="muted">user_id: ${inspect.user_id}</p>
            <p><c:out value="${inspect.biography}"/></p>
            <p>
                <strong>role:</strong> ${inspect.role} •
                <strong>banned:</strong> ${inspect.banned} •
                <strong>last_seen:</strong> ${inspect.last_seen}
            </p>
            <p>
                <strong><spring:message code="ui.admin.restrictions"/>:</strong>
                <c:forEach var="r" items="${inspect.restrictions}">
                    <span class="chip">${r}</span>
                </c:forEach>
            </p>

            <form id="restrictForm" class="profile-form">
                <label><spring:message code="ui.admin.restrictions"/> (comma-sep)
                    <input type="text" name="permissions" value="<c:forEach var='r' items='${inspect.restrictions}'>${r},</c:forEach>" placeholder="story,post,media,message,call">
                </label>
                <button type="submit" class="primary"><spring:message code="ui.action.publish"/></button>
            </form>

            <h3><spring:message code="ui.menu.chat"/></h3>
            <ul class="contact-list inspect-friends">
                <c:forEach var="friend" items="${inspect.friends}">
                    <li class="contact" data-peer-id="${friend.user_id}">
                        <img class="avatar" src="${empty friend.profile_pic ? '/images/default-avatar.png' : friend.profile_pic}" alt="">
                        <div class="contact-meta">
                            <span class="contact-name">${friend.username}</span>
                            <span class="muted" style="font-size:12px;">${friend.user_id}</span>
                        </div>
                    </li>
                </c:forEach>
            </ul>
            <h4 id="convoTitle" style="display:none"></h4>
            <div class="messages" id="ghostMessages" style="background:#f7f9fc; border-radius:8px;"></div>
        </div>
    </section>
</main>
<script>
    window.GHOST_TARGET = '<c:out value="${targetUserId}"/>';
</script>
<script src="/js/admin-inspect.js"></script>
</body>
</html>

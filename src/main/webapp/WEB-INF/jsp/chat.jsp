<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="chat-list" id="chatList">
        <header class="panel-header"><spring:message code="ui.menu.chat"/></header>
        <ul class="contact-list">
            <c:forEach var="friend" items="${friends}">
                <li class="contact" data-user-id="${friend.user_id}" data-username="${friend.username}">
                    <img class="avatar" src="${empty friend.profile_pic ? '/images/default-avatar.svg' : friend.profile_pic}" alt="">
                    <div class="contact-meta">
                        <span class="contact-name">${friend.username}</span>
                        <span class="contact-status" data-status-for="${friend.user_id}"></span>
                    </div>
                    <button class="call-btn" data-call-user="${friend.user_id}" title="Call">📞</button>
                </li>
            </c:forEach>
        </ul>
    </section>
    <section class="chat-pane" id="chatPane">
        <header class="panel-header" id="chatHeader">
            <span class="muted"><spring:message code="ui.label.no_chat_selected"/></span>
        </header>
        <button id="olderMessages" type="button" class="link" hidden><spring:message code="ui.chat.older"/></button>
        <div class="messages" id="messages"></div>
        <div id="chatStatus" role="status" hidden></div>
        <footer class="composer" id="composer" hidden style="position:relative;">
            <button id="stickerBtn" type="button" class="link" title="Stickers">😀</button>
            <input type="text" id="messageInput" placeholder="<spring:message code='ui.label.compose_placeholder'/>" autocomplete="off">
            <button id="voiceBtn" type="button" class="link" title="<spring:message code='ui.action.voice'/>">🎤</button>
            <button id="sendBtn" class="primary"><spring:message code="ui.action.send"/></button>
            <div class="sticker-picker" id="stickerPicker"></div>
        </footer>
    </section>
</main>
<script>
    window.APHRODITE = { meId: '${me.user_id}', meUsername: '${me.user_id != null ? me.user_id : ""}' };
</script>
<script src="/js/secret-chat-crypto.js"></script>
<script src="/js/secret-chat-store.js"></script>
<script src="/js/secret-chat-backup.js"></script>
<script src="/js/secret-chat.js"></script>
<script src="/js/i18n.js"></script>
<script src="/js/chat-history.js"></script>
<script src="/js/chat.js"></script>
<script src="/js/call.js"></script>
</body>
</html>

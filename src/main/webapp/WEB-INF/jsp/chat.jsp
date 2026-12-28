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
                    <div class="contact-calls">
                        <button type="button" class="call-btn" data-call-user="${friend.user_id}" data-call-mode="audio"
                                title="<spring:message code='ui.call.audio'/>" aria-label="<spring:message code='ui.call.audio'/>">
                            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7.5 3H5a2 2 0 0 0-2 2c0 8.8 7.2 16 16 16a2 2 0 0 0 2-2v-2.5a1 1 0 0 0-.8-1l-4.1-1-2.1 2.1a15 15 0 0 1-6.6-6.6l2.1-2.1-1-4.1a1 1 0 0 0-1-.8Z"/></svg>
                        </button>
                        <button type="button" class="call-btn" data-call-user="${friend.user_id}" data-call-mode="video"
                                title="<spring:message code='ui.call.video'/>" aria-label="<spring:message code='ui.call.video'/>">
                            <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="2" y="5" width="14" height="14" rx="3"/><path d="m16 10 6-4v12l-6-4Z"/></svg>
                        </button>
                    </div>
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
<script src="/js/viewer.js" data-user-id="<c:out value='${me.user_id}'/>"></script>
<script src="/js/secret-chat-crypto.js"></script>
<script src="/js/secret-chat-store.js"></script>
<script src="/js/secret-chat-backup.js"></script>
<script src="/js/secret-chat.js"></script>
<script src="/js/i18n.js"></script>
<script src="/js/chat-history.js"></script>
<script src="/js/chat.js"></script>
<script src="/js/call.js" data-ring-seconds="${callRingSeconds}"></script>
</body>
</html>

<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<c:set var="chatPage" value="true"/>
<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="chat-list" id="chatList">
        <header class="inbox">
            <div class="inbox-title">
                <h1><spring:message code='ui.title.app'/></h1>
                <button type="button" class="icon-btn" id="newChat" aria-pressed="false" title="<spring:message code='ui.chat.new'/>" aria-label="<spring:message code='ui.chat.new'/>"><svg class="icon" aria-hidden="true"><use href="#i-write"/></svg></button>
            </div>
            <label class="contact-search">
                <svg class="icon" aria-hidden="true"><use href="#i-search"/></svg>
                <input id="contactSearch" type="search" placeholder="<spring:message code='ui.chat.search'/>" aria-label="<spring:message code='ui.chat.search'/>" autocomplete="off">
            </label>
            <div class="filters">
                <button type="button" data-filter="all" aria-pressed="true"><spring:message code='ui.chat.all'/></button>
                <button type="button" data-filter="unread" aria-pressed="false"><spring:message code='ui.chat.unread'/></button>
                <button type="button" data-filter="online" aria-pressed="false"><spring:message code='ui.label.online'/></button>
            </div>
            <div class="choose-contact"><spring:message code='ui.chat.choose'/></div>
        </header>
        <ul class="contact-list">
            <c:forEach var="friend" items="${friends}">
                <li class="contact" data-user-id="${friend.user_id}" data-username="<c:out value='${friend.username}'/>">
                    <button class="contact-open" type="button">
                        <span class="avatar-wrap">
                            <c:choose>
                                <c:when test="${empty friend.profile_pic}">
                                    <span class="avatar placeholder"><c:out value="${fn:substring(friend.username,0,1)}"/></span>
                                </c:when>
                                <c:otherwise><img class="avatar" src="<c:out value='${friend.profile_pic}'/>" alt=""></c:otherwise>
                            </c:choose>
                        </span>
                        <span class="contact-meta">
                            <span class="contact-name"><c:out value="${friend.username}"/></span>
                            <time class="contact-time"></time>
                            <span class="contact-preview"></span>
                            <span class="contact-status" data-status-for="${friend.user_id}"></span>
                        </span>
                    </button>
                    <div class="contact-calls">
                        <button type="button" class="call-btn" data-call-user="${friend.user_id}" data-call-mode="audio"
                                title="<spring:message code='ui.call.audio'/>" aria-label="<spring:message code='ui.call.audio'/>"><svg class="icon" aria-hidden="true"><use href="#i-audio"/></svg></button>
                        <button type="button" class="call-btn" data-call-user="${friend.user_id}" data-call-mode="video"
                                title="<spring:message code='ui.call.video'/>" aria-label="<spring:message code='ui.call.video'/>"><svg class="icon" aria-hidden="true"><use href="#i-video"/></svg></button>
                    </div>
                </li>
            </c:forEach>
        </ul>
        <p id="noContacts" role="status" hidden><spring:message code='ui.chat.empty'/></p>
    </section>
    <section class="chat-pane" id="chatPane">
        <div class="chat-welcome"><svg class="icon" aria-hidden="true"><use href="#i-shell"/></svg><spring:message code='ui.label.no_chat_selected'/></div>
        <header class="panel-header" id="chatHeader" hidden>
            <button type="button" class="icon-btn" id="backToList" title="<spring:message code='ui.menu.chat'/>" aria-label="<spring:message code='ui.menu.chat'/>"><svg class="icon" aria-hidden="true"><use href="#i-back"/></svg></button>
            <span class="avatar-wrap" id="activeAvatar"></span>
            <div class="contact-meta">
                <strong class="contact-name" id="activeName"></strong>
                <span class="contact-status" id="activeStatus"></span>
            </div>
            <button type="button" class="icon-btn" id="audioCall" data-call-mode="audio" title="<spring:message code='ui.call.audio'/>" aria-label="<spring:message code='ui.call.audio'/>"><svg class="icon" aria-hidden="true"><use href="#i-audio"/></svg></button>
            <button type="button" class="icon-btn" id="videoCall" data-call-mode="video" title="<spring:message code='ui.call.video'/>" aria-label="<spring:message code='ui.call.video'/>"><svg class="icon" aria-hidden="true"><use href="#i-video"/></svg></button>
            <button type="button" class="icon-btn" id="secretToggle" aria-pressed="false" title="<spring:message code='ui.chat.secret'/>" aria-label="<spring:message code='ui.chat.secret'/>"><svg class="icon" aria-hidden="true"><use href="#i-lock"/></svg></button>
        </header>
        <button id="olderMessages" type="button" class="link" hidden><spring:message code='ui.chat.older'/></button>
        <div class="messages" id="messages"></div>
        <div id="chatStatus" role="status" hidden></div>
        <footer class="composer" id="composer" hidden>
            <button type="button" class="icon-btn" id="stickerBtn" aria-expanded="false" aria-controls="stickerPicker" title="<spring:message code='ui.chat.sticker'/>" aria-label="<spring:message code='ui.chat.sticker'/>"><svg class="icon" aria-hidden="true"><use href="#i-smile"/></svg></button>
            <button type="button" class="icon-btn" id="secretAttachBtn" hidden title="<spring:message code='ui.chat.attach'/>" aria-label="<spring:message code='ui.chat.attach'/>"><svg class="icon" aria-hidden="true"><use href="#i-attach"/></svg></button>
            <input type="text" id="messageInput" placeholder="<spring:message code='ui.label.compose_placeholder'/>" aria-label="<spring:message code='ui.label.compose_placeholder'/>" autocomplete="off">
            <button type="button" class="icon-btn" id="voiceBtn" title="<spring:message code='ui.action.voice'/>" aria-label="<spring:message code='ui.action.voice'/>"><svg class="icon" aria-hidden="true"><use href="#i-mic"/></svg></button>
            <button type="button" class="icon-btn" id="sendBtn" title="<spring:message code='ui.action.send'/>" aria-label="<spring:message code='ui.action.send'/>"><svg class="icon" aria-hidden="true"><use href="#i-send"/></svg></button>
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
<script src="/js/inbox.js"></script>
<script src="/js/chat.js"></script>
<script src="/js/call.js" data-ring-seconds="${callRingSeconds}"></script>
</body>
</html>

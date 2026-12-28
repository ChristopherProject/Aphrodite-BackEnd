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
                <button type="button" class="icon-btn" id="openSaved" title="<spring:message code='ui.personal.saved'/>" aria-label="<spring:message code='ui.personal.saved'/>">
                    <svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M5 4a1 1 0 0 1 1-1h12a1 1 0 0 1 1 1v17l-7-5-7 5z"/></svg>
                </button>
                <button type="button" class="icon-btn" id="searchEverywhere" title="<spring:message code='ui.direct.global'/>" aria-label="<spring:message code='ui.direct.global'/>"><svg class="icon" aria-hidden="true"><use href="#i-search"/></svg></button>
                <button type="button" class="icon-btn" id="manageFolders" title="<spring:message code='ui.direct.folders'/>" aria-label="<spring:message code='ui.direct.folders'/>"><svg class="icon" aria-hidden="true"><use href="#i-folder"/></svg></button>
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
                <button type="button" data-filter="archived" aria-pressed="false" title="<spring:message code='ui.direct.archived'/>" aria-label="<spring:message code='ui.direct.archived'/>"><svg class="icon" aria-hidden="true"><use href="#i-archive"/></svg></button>
            </div>
            <div class="filters" id="folderTabs" hidden></div>
            <div class="choose-contact"><spring:message code='ui.chat.choose'/></div>
            <div id="findContact" hidden></div>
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
                            <span class="contact-name"><c:out value="${friend.username}"/><svg class="icon pin-flag" aria-hidden="true"><use href="#i-pin"/></svg><svg class="icon muted-flag" aria-hidden="true"><use href="#i-mute"/></svg></span>
                            <span class="typing-label"><spring:message code="ui.direct.typing"/></span>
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
                <span id="activeTyping" hidden></span>
                <button type="button" class="link contact-sub" id="e2eeDetails"></button>
            </div>
            <button type="button" class="icon-btn" id="audioCall" data-call-mode="audio" title="<spring:message code='ui.call.audio'/>" aria-label="<spring:message code='ui.call.audio'/>"><svg class="icon" aria-hidden="true"><use href="#i-audio"/></svg></button>
            <button type="button" class="icon-btn" id="videoCall" data-call-mode="video" title="<spring:message code='ui.call.video'/>" aria-label="<spring:message code='ui.call.video'/>"><svg class="icon" aria-hidden="true"><use href="#i-video"/></svg></button>
            <button type="button" class="icon-btn" id="secretToggle" aria-pressed="false" title="<spring:message code='ui.chat.secret'/>" aria-label="<spring:message code='ui.chat.secret'/>"><svg class="icon" aria-hidden="true"><use href="#i-lock"/></svg></button>
            <details id="peerMenu">
                <summary class="icon-btn" aria-label="<spring:message code='ui.direct.options'/>"><svg class="icon" aria-hidden="true"><use href="#i-more"/></svg></summary>
                <div>
                    <button id="findMessages" type="button"><svg class="icon" aria-hidden="true"><use href="#i-search"/></svg><spring:message code='ui.direct.search'/></button>
                    <button type="button" data-pref="pinned"><svg class="icon" aria-hidden="true"><use href="#i-pin"/></svg><span><spring:message code='ui.direct.pin'/></span></button>
                    <button type="button" data-pref="muted"><svg class="icon" aria-hidden="true"><use href="#i-mute"/></svg><span><spring:message code='ui.direct.mute'/></span></button>
                    <button type="button" data-pref="archived"><svg class="icon" aria-hidden="true"><use href="#i-archive"/></svg><span><spring:message code='ui.direct.archive'/></span></button>
                </div>
            </details>
        </header>
        <button id="safetyCheck" class="safety-bar" type="button" hidden></button>
        <section id="messageSearch" hidden>
            <form>
                <svg class="icon" aria-hidden="true"><use href="#i-search"/></svg>
                <input type="search" required maxlength="100" placeholder="<spring:message code='ui.direct.search'/>" aria-label="<spring:message code='ui.direct.search'/>">
                <button class="link" type="submit"><spring:message code='ui.action.search'/></button>
                <button type="button" class="icon-btn" id="closeSearch" title="<spring:message code='ui.action.cancel'/>" aria-label="<spring:message code='ui.action.cancel'/>"><svg class="icon" aria-hidden="true"><use href="#i-close"/></svg></button>
            </form>
            <div id="matches" aria-live="polite"></div>
            <button id="moreMatches" type="button" class="link" hidden><spring:message code='ui.direct.more'/></button>
        </section>
        <div id="directPin" hidden>
            <button type="button" class="link" id="jumpPin"></button>
            <button type="button" class="icon-btn" id="unpinMessage" aria-label="<spring:message code='ui.personal.unpin'/>">×</button>
        </div>
        <button id="olderMessages" type="button" class="link" hidden><spring:message code='ui.chat.older'/></button>
        <div class="messages" id="messages"></div>
        <div id="chatStatus" role="status" hidden></div>
        <div id="e2eeStatus" role="status" class="room-chip" hidden></div>
        <div id="pendingTexts" hidden aria-live="polite"></div>
        <button id="sendPlan" class="link" type="button" hidden></button>
        <div id="quoteDraft" hidden><span></span><button type="button" class="icon-btn" id="cancelQuote" title="<spring:message code='ui.action.cancel'/>" aria-label="<spring:message code='ui.action.cancel'/>"><svg class="icon" aria-hidden="true"><use href="#i-close"/></svg></button></div>
        <footer class="composer" id="composer" hidden>
            <button type="button" class="icon-btn" id="stickerBtn" aria-expanded="false" aria-controls="stickerPicker" title="<spring:message code='ui.chat.sticker'/>" aria-label="<spring:message code='ui.chat.sticker'/>"><svg class="icon" aria-hidden="true"><use href="#i-smile"/></svg></button>
            <button type="button" class="icon-btn" id="secretAttachBtn" hidden title="<spring:message code='ui.chat.attach'/>" aria-label="<spring:message code='ui.chat.attach'/>"><svg class="icon" aria-hidden="true"><use href="#i-attach"/></svg></button>
            <button type="button" class="icon-btn" id="attachBtn" title="<spring:message code='ui.chat.attach'/>" aria-label="<spring:message code='ui.chat.attach'/>"><svg class="icon" aria-hidden="true"><use href="#i-attach"/></svg></button>
            <input id="attachment" type="file" accept="image/jpeg,image/png,video/mp4,audio/mpeg,audio/mp4,audio/webm,audio/ogg,.pdf,.zip,.txt,.csv" hidden>
            <input type="text" id="messageInput" maxlength="4096" placeholder="<spring:message code='ui.label.compose_placeholder'/>" aria-label="<spring:message code='ui.label.compose_placeholder'/>" autocomplete="off">
            <button type="button" class="icon-btn" id="planBtn" title="<spring:message code='ui.direct.plan'/>" aria-label="<spring:message code='ui.direct.plan'/>"><svg class="icon" aria-hidden="true"><use href="#i-clock"/></svg></button>
            <button type="button" class="icon-btn" id="voiceBtn" title="<spring:message code='ui.action.voice'/>" aria-label="<spring:message code='ui.action.voice'/>"><svg class="icon" aria-hidden="true"><use href="#i-mic"/></svg></button>
            <button type="button" class="icon-btn" id="sendBtn" title="<spring:message code='ui.action.send'/>" aria-label="<spring:message code='ui.action.send'/>"><svg class="icon" aria-hidden="true"><use href="#i-send"/></svg></button>
            <div class="sticker-picker" id="stickerPicker"></div>
        </footer>
    </section>
</main>
<dialog class="chat-dialog" id="planDialog" aria-labelledby="planTitle">
    <form>
        <h2 id="planTitle"><spring:message code="ui.direct.plan"/></h2>
        <label><spring:message code="ui.direct.schedule"/>
            <input id="sendAt" type="datetime-local" step="1">
        </label>
        <small><spring:message code="ui.direct.when"/></small>
        <label><spring:message code="ui.direct.expire"/>
            <select id="lifetime">
                <option value="0"><spring:message code="ui.direct.keep"/></option>
                <option value="10">10 s</option>
                <option value="60">1 min</option>
                <option value="3600">1 h</option>
                <option value="86400">24 h</option>
                <option value="604800"><spring:message code="ui.direct.week"/></option>
            </select>
        </label>
        <small><spring:message code="ui.direct.lifetimeHint"/></small>
        <div class="dialog-actions">
            <button type="reset" class="link"><spring:message code="ui.direct.clear"/></button>
            <button type="button" class="link" data-close><spring:message code="ui.action.cancel"/></button>
            <button type="submit" class="primary"><spring:message code="ui.direct.apply"/></button>
        </div>
    </form>
</dialog>
<dialog class="chat-dialog" id="folderDialog" aria-labelledby="folderTitle">
    <form>
        <h2 id="folderTitle"><spring:message code="ui.direct.folders"/></h2>
        <select id="folderPicker" aria-label="<spring:message code='ui.direct.folders'/>"></select>
        <input id="folderName" type="text" maxlength="40" required aria-label="<spring:message code='ui.direct.folderName'/>" placeholder="<spring:message code='ui.direct.folderName'/>">
        <div id="folderMembers"></div>
        <small role="alert"></small>
        <div class="dialog-actions">
            <button type="button" class="link" id="deleteFolder"><spring:message code="ui.action.delete"/></button>
            <button type="button" class="link" data-close><spring:message code="ui.action.cancel"/></button>
            <button type="submit" class="primary"><spring:message code="ui.direct.save"/></button>
        </div>
    </form>
</dialog>
<dialog class="chat-dialog" id="globalDialog" aria-labelledby="globalTitle">
    <h2 id="globalTitle"><spring:message code="ui.direct.global"/></h2>
    <form>
        <input type="search" required maxlength="200" placeholder="<spring:message code='ui.direct.globalHint'/>" aria-label="<spring:message code='ui.direct.globalHint'/>">
        <div class="dialog-actions">
            <button type="button" class="link" data-close><spring:message code="ui.action.cancel"/></button>
            <button type="submit" class="primary"><spring:message code="ui.action.search"/></button>
        </div>
    </form>
    <div id="globalMatches" aria-live="polite"></div>
    <button id="globalMore" type="button" class="link" hidden><spring:message code="ui.direct.more"/></button>
</dialog>
<dialog id="editDialog" aria-labelledby="editTitle">
    <form method="dialog">
        <h2 id="editTitle"><spring:message code='ui.action.edit'/></h2>
        <textarea required rows="4" aria-label="<spring:message code='ui.action.edit'/>"></textarea>
        <div class="dialog-actions">
            <button type="button" class="link"><spring:message code='ui.action.cancel'/></button>
            <button type="submit" class="primary" value="save"><spring:message code='ui.action.edit'/></button>
        </div>
    </form>
</dialog>
<script src="/js/nacl-fast.min.js"></script>
<script src="/js/qrcode.js"></script>
<script src="/js/jsQR.js"></script>
<script src="/js/secret-chat-crypto.js"></script>
<%@ include file="layout/chat-encryption.jspf" %>
<script src="/js/secret-chat-store.js"></script>
<script src="/js/secret-chat-backup.js"></script>
<script src="/js/secret-identity.js"></script>
<script src="/js/secret-chat.js"></script>
<script src="/js/secret-ui.js"></script>
<script src="/js/chat-history.js"></script>
<script src="/js/people.js"></script>
<script src="/js/inbox.js"></script>
<script src="/js/direct.js"></script>
<script src="/js/direct-outbox.js"></script>
<script src="/js/chat-tools.js"></script>
<script src="/js/chat.js"></script>
</body>
</html>

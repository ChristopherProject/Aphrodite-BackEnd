<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="feed-pane">
        <header class="panel-header">
            <span><spring:message code="ui.menu.feed"/></span>
            <button id="composeBtn" class="primary"><spring:message code="ui.action.compose"/></button>
        </header>
        <div class="feed" id="feedViewport">
            <section id="storyShelf" aria-label="<spring:message code='ui.story.title'/>">
                <button id="newStory" type="button" class="story-person"><span>+</span><spring:message code="ui.story.add"/></button>
                <div id="storyList"></div>
            </section>
            <div id="feed"></div>
            <div class="sentinel" id="feedSentinel"><spring:message code="ui.feed.loading"/></div>
        </div>
    </section>
</main>

<template id="commentThread">
    <section class="post-comments" aria-label="<spring:message code='ui.feed.comments'/>">
        <form>
            <input name="text" required maxlength="1000" aria-label="<spring:message code='ui.action.comment'/>"
                   placeholder="<spring:message code='ui.feed.comment_placeholder'/>">
            <button type="submit" class="primary"><spring:message code="ui.action.send"/></button>
        </form>
        <ol></ol>
        <div class="muted" role="status"></div>
        <button type="button" class="link" hidden><spring:message code="ui.feed.older_comments"/></button>
    </section>
</template>

<dialog id="composeDialog" aria-labelledby="composeTitle">
    <h2 id="composeTitle"><spring:message code="ui.action.compose"/></h2>
    <form id="composeForm" enctype="multipart/form-data">
        <textarea name="content" rows="4" aria-label="<spring:message code='ui.label.feed_compose_placeholder'/>"
                  placeholder="<spring:message code='ui.label.feed_compose_placeholder'/>"></textarea>
        <input type="file" name="media" aria-label="<spring:message code='ui.action.upload'/>" accept="image/*,video/mp4">
        <div class="dialog-actions">
            <button type="button" class="link" id="composeCancel"><spring:message code="ui.action.cancel"/></button>
            <button type="submit" class="primary"><spring:message code="ui.action.publish"/></button>
        </div>
    </form>
</dialog>

<dialog id="storyCompose" class="community-dialog" aria-labelledby="storyTitle">
    <form>
        <h2 id="storyTitle"><spring:message code="ui.story.add"/></h2>
        <p class="muted"><spring:message code="ui.story.explain"/></p>
        <input type="file" name="media" accept="image/jpeg,image/png,video/mp4" required aria-label="<spring:message code='ui.action.upload'/>">
        <div class="story-preview"></div>
        <textarea name="caption" rows="2" maxlength="500" placeholder="<spring:message code='ui.story.caption'/>" aria-label="<spring:message code='ui.story.caption'/>"></textarea>
        <p role="status"></p>
        <div class="dialog-actions">
            <button type="button" class="link"><spring:message code="ui.action.cancel"/></button>
            <button type="submit" class="primary"><spring:message code="ui.action.publish"/></button>
        </div>
    </form>
</dialog>
<dialog id="storyViewer" aria-labelledby="storyOwner">
    <header>
        <strong id="storyOwner"></strong>
        <span id="storyTime"></span>
        <button id="closeStory" type="button" aria-label="<spring:message code='ui.story.close'/>">×</button>
    </header>
    <div id="storyMedia"></div>
    <p id="storyCaption"></p>
    <details id="storyViews" hidden><summary><spring:message code="ui.story.viewers"/> <span></span></summary><p></p></details>
    <form id="storyReply" hidden>
        <input required maxlength="2000" autocomplete="off" placeholder="<spring:message code='ui.story.respond'/>" aria-label="<spring:message code='ui.story.respond'/>">
        <button type="submit">🔒 <spring:message code="ui.action.send"/></button>
    </form>
    <small role="status" id="replyStatus"></small>
    <footer>
        <button id="prevStory" type="button" aria-label="<spring:message code='ui.story.prev'/>">‹</button>
        <button id="deleteStory" type="button"><spring:message code="ui.action.delete"/></button>
        <button id="flagStory" data-report-kind="story" type="button"><spring:message code="ui.action.report"/></button>
        <button id="nextStory" type="button" aria-label="<spring:message code='ui.story.next'/>">›</button>
    </footer>
</dialog>
<script src="/js/nacl-fast.min.js"></script>
<script src="/js/secret-chat-crypto.js"></script>
<script src="/js/chat-e2ee.js"></script>
<script src="/js/stories.js"></script>
<script src="/js/feed.js"></script>
</body>
</html>

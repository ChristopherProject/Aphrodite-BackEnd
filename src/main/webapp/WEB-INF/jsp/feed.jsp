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

<script src="/js/viewer.js" data-user-id="<c:out value='${me.user_id}'/>"></script>
<script src="/js/i18n.js"></script>
<script src="/js/feed.js"></script>
</body>
</html>

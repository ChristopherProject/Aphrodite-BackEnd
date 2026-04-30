<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="feed-pane">
        <header class="panel-header">
            <span><spring:message code="ui.menu.feed"/></span>
            <button id="composeBtn" class="primary"><spring:message code="ui.action.compose"/></button>
        </header>
        <div class="feed" id="feed"></div>
        <div class="sentinel" id="feedSentinel"><spring:message code="ui.feed.loading"/></div>
    </section>
</main>

<dialog id="composeDialog">
    <form id="composeForm" enctype="multipart/form-data">
        <textarea name="content" rows="4" placeholder="<spring:message code='ui.label.feed_compose_placeholder'/>"></textarea>
        <input type="file" name="media" accept="image/*,video/mp4">
        <div class="dialog-actions">
            <button type="button" id="composeCancel"><spring:message code="ui.action.cancel"/></button>
            <button type="submit" class="primary"><spring:message code="ui.action.publish"/></button>
        </div>
    </form>
</dialog>

<script>
    window.APHRODITE = { meId: '${me.user_id}' };
</script>
<script src="/js/i18n.js"></script>
<script src="/js/feed.js"></script>
</body>
</html>

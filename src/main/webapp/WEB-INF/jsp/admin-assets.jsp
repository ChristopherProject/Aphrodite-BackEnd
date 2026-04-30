<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane">
        <header class="panel-header">🎨 <spring:message code="ui.admin.assets.title"/></header>
        <div class="profile-card" style="text-align:left;max-width:760px;">

            <h3>🖼 <spring:message code="ui.admin.assets.stickers"/></h3>
            <form id="stickerForm" enctype="multipart/form-data">
                <label><spring:message code="ui.admin.assets.shortcode"/>
                    <input type="text" name="shortcode" placeholder=":rotfl:" pattern=":[a-z0-9_-]{2,32}:" required>
                </label>
                <label><spring:message code="ui.action.upload"/>
                    <input type="file" name="file" accept="image/*" required>
                </label>
                <button type="submit" class="primary"><spring:message code="ui.action.publish"/></button>
            </form>
            <div class="sticker-grid" id="stickerGrid">
                <c:forEach var="s" items="${stickers}">
                    <div class="sticker-tile" data-id="${s.sticker_id}">
                        <img src="${s.image_url}" alt="${s.shortcode}">
                        <div class="muted">${s.shortcode}</div>
                        <button class="link" data-action="delete-sticker" data-id="${s.sticker_id}">×</button>
                    </div>
                </c:forEach>
            </div>

            <h3 style="margin-top:24px;">🛠 <spring:message code="ui.admin.assets.system_icons"/></h3>
            <p class="muted"><spring:message code="ui.admin.assets.system_icons_hint"/></p>
            <table class="admin-table">
                <thead><tr><th>key</th><th>preview</th><th>upload</th></tr></thead>
                <tbody>
                    <c:forEach var="key" items="${knownIconKeys}">
                        <tr>
                            <td><code>${key}</code></td>
                            <td>
                                <c:choose>
                                    <c:when test="${not empty icons[key]}"><img src="${icons[key]}" style="height:24px;"></c:when>
                                    <c:otherwise><span class="muted">(default)</span></c:otherwise>
                                </c:choose>
                            </td>
                            <td>
                                <form class="icon-form" data-key="${key}" enctype="multipart/form-data" style="display:flex;gap:6px;">
                                    <input type="file" name="file" accept="image/*" required>
                                    <button type="submit" class="primary">↑</button>
                                    <c:if test="${not empty icons[key]}">
                                        <button type="button" class="link" data-action="clear-icon" data-key="${key}">×</button>
                                    </c:if>
                                </form>
                            </td>
                        </tr>
                    </c:forEach>
                </tbody>
            </table>

        </div>
    </section>
</main>
<script src="/js/admin-assets.js"></script>
</body>
</html>

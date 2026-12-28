<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane" id="support" data-staff="${supportStaff == true}">
        <header class="panel-header">
            <c:choose>
                <c:when test="${supportStaff}">
                    <spring:message code="ui.support.queue"/>
                    <a class="link" href="/admin"><spring:message code="ui.admin.title"/></a>
                </c:when>
                <c:otherwise>
                    <spring:message code="ui.support.title"/>
                    <a class="link" href="/settings"><spring:message code="ui.menu.settings"/></a>
                </c:otherwise>
            </c:choose>
        </header>
        <c:if test="${not supportStaff}">
            <section class="profile-card security-card">
                <h3><spring:message code="ui.support.new"/></h3>
                <p><spring:message code="ui.support.hint"/></p>
                <form id="supportForm" class="profile-form" autocomplete="off" method="post">
                    <label><spring:message code="ui.support.category"/>
                        <select name="category">
                            <c:forEach var="kind" items="problem,feedback,account,privacy">
                                <option value="${kind}"><spring:message code="ui.support.${kind}"/></option>
                            </c:forEach>
                        </select>
                    </label>
                    <label><spring:message code="ui.support.describe"/>
                        <textarea name="text" rows="4" required maxlength="1500" aria-describedby="supportDisclosure"></textarea>
                    </label>
                    <small id="supportDisclosure"><spring:message code="ui.support.disclosure"/></small>
                    <button class="primary" type="submit" disabled><spring:message code="ui.support.submit"/></button>
                    <output role="status"></output>
                </form>
            </section>
        </c:if>
        <section class="profile-card security-card">
            <div class="security-actions">
                <h3><c:choose>
                    <c:when test="${supportStaff}"><spring:message code="ui.support.pending"/></c:when>
                    <c:otherwise><spring:message code="ui.support.mine"/></c:otherwise>
                </c:choose></h3>
                <button class="link" id="supportRefresh" type="button" disabled><spring:message code="ui.support.refresh"/></button>
            </div>
            <c:if test="${supportStaff}"><p class="muted"><spring:message code="ui.support.staffHint"/></p></c:if>
            <output id="supportStatus" role="status"></output>
            <div id="supportList"></div>
            <button type="button" class="link" id="supportMore" hidden><spring:message code="ui.support.more"/></button>
        </section>
    </section>
</main>
<script src="/js/support.js"></script>
</body>
</html>

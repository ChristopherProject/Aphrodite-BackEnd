<%@ include file="layout/head.jspf" %>
<body class="beta-page">
<%@ include file="layout/icons.jspf" %>
<main class="beta-layout">
    <header>
        <a class="beta-brand" href="/"><svg class="icon" aria-hidden="true"><use href="#i-shell"/></svg>Aphrodite</a>
        <nav aria-label="Languages"><a lang="it" href="/beta?lang=it">IT</a> <a lang="en" href="/beta?lang=en">EN</a> <a lang="ru" href="/beta?lang=ru">RU</a></nav>
    </header>
    <div class="beta-intro">
        <p>OPEN GARDEN · BETA</p>
        <h1><spring:message code="ui.beta.title"/></h1>
        <p><spring:message code="ui.beta.subtitle"/></p>
        <div class="beta-actions">
            <c:choose>
                <c:when test="${beta.open()}"><a href="/register"><spring:message code="ui.register.submit"/></a></c:when>
                <c:otherwise><strong><spring:message code="ui.beta.paused"/></strong></c:otherwise>
            </c:choose>
            <a href="/login"><spring:message code="ui.login.submit"/></a>
        </div>
    </div>
    <nav class="beta-jump" aria-label="Aphrodite">
        <a href="#rules"><spring:message code="ui.beta.rules"/></a>
        <a href="#terms"><spring:message code="ui.beta.terms"/></a>
        <a href="#privacy"><spring:message code="ui.beta.privacy"/></a>
        <a href="#delete"><spring:message code="ui.beta.delete"/></a>
        <a href="#help"><spring:message code="ui.beta.help"/></a>
    </nav>
    <section id="rules">
        <h2><spring:message code="ui.beta.rules"/></h2>
        <ul>
            <li><spring:message code="ui.beta.respect"/></li>
            <li><spring:message code="ui.beta.content"/></li>
            <li><spring:message code="ui.beta.meet"/></li>
            <li><spring:message code="ui.beta.report"/></li>
        </ul>
        <a href="/garden?view=guide"><spring:message code="ui.beta.guide"/></a>
    </section>
    <section id="terms">
        <h2><spring:message code="ui.beta.terms"/></h2>
        <c:if test="${not empty beta.version()}"><p><spring:message code="ui.beta.version"/> <strong><c:out value="${beta.version()}"/></strong></p></c:if>
        <p><spring:message code="ui.beta.access"/></p>
        <p><spring:message code="ui.beta.rights"/></p>
        <p><spring:message code="ui.beta.enforcement"/></p>
    </section>
    <section id="privacy">
        <h2><spring:message code="ui.beta.privacy"/></h2>
        <c:choose>
            <c:when test="${not empty beta.version()}">
                <h3><spring:message code="ui.beta.operator"/></h3>
                <p><c:out value="${beta.operator()}"/> · <a href="mailto:${beta.contact()}"><c:out value="${beta.contact()}"/></a></p>
            </c:when>
            <c:otherwise><p><strong><spring:message code="ui.beta.preview"/></strong></p></c:otherwise>
        </c:choose>
        <h3><spring:message code="ui.beta.data"/></h3>
        <p><spring:message code="ui.beta.account"/></p>
        <p><spring:message code="ui.beta.garden"/></p>
        <p><spring:message code="ui.beta.messaging"/></p>
        <p><spring:message code="ui.beta.tickets"/></p>
        <p><spring:message code="ui.beta.device"/></p>
        <c:if test="${not empty beta.version()}">
            <h3><spring:message code="ui.beta.basis"/></h3><p><c:out value="${beta.basis()}"/></p>
            <h3><spring:message code="ui.beta.partners"/></h3><p><c:out value="${beta.recipients()}"/></p>
            <h3><spring:message code="ui.beta.duration"/></h3><p><c:out value="${beta.retention()}"/></p>
        </c:if>
        <h3><spring:message code="ui.beta.requests"/></h3>
        <p><spring:message code="ui.beta.control"/></p>
    </section>
    <section id="delete">
        <h2><spring:message code="ui.beta.delete"/></h2>
        <p><spring:message code="ui.beta.steps"/></p>
        <p><spring:message code="ui.beta.remaining"/></p>
        <a href="/settings"><spring:message code="ui.beta.settings"/></a>
        <c:if test="${not empty beta.contact()}">
            <p><spring:message code="ui.beta.lost"/> <a href="mailto:${beta.contact()}?subject=Aphrodite%20-%20Account%20deletion"><c:out value="${beta.contact()}"/></a></p>
        </c:if>
    </section>
    <section id="help">
        <h2><spring:message code="ui.beta.help"/></h2>
        <p><spring:message code="ui.beta.safe"/></p>
        <a href="/support"><spring:message code="ui.beta.ticket"/></a>
        <c:if test="${not empty beta.contact()}"><p><a href="mailto:${beta.contact()}"><c:out value="${beta.contact()}"/></a></p></c:if>
    </section>
</main>
</body>
</html>

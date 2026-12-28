<%@ include file="layout/head.jspf" %>
<body class="auth-page">
<%@ include file="layout/icons.jspf" %>
<main class="auth-card auth-card--center">
    <svg class="icon auth-mark" aria-hidden="true"><use href="#i-shell"/></svg>
    <h1><spring:message code="ui.login.qr_title"/></h1>
    <p class="muted"><spring:message code="ui.login.qr_hint"/></p>
    <div id="qrBox" class="qr-box"></div>
    <p class="muted" id="qrStatus" role="status"><spring:message code="ui.login.qr_waiting"/></p>
    <p class="muted"><a href="/login"><spring:message code="ui.action.cancel"/></a></p>
</main>
<script src="https://cdn.jsdelivr.net/npm/qrcode@1.5.3/build/qrcode.min.js"></script>
<script src="/js/qr-login.js"></script>
</body>
</html>

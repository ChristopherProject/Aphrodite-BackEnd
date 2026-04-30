<%@ include file="layout/head.jspf" %>
<body class="auth-page">
<div class="auth-card" style="text-align:center;">
    <h1><spring:message code="ui.login.qr_title"/></h1>
    <p class="muted"><spring:message code="ui.login.qr_hint"/></p>
    <div id="qrBox" style="display:flex;justify-content:center;margin:18px 0;"></div>
    <p class="muted" id="qrStatus"><spring:message code="ui.login.qr_waiting"/></p>
    <p class="muted"><a href="/login"><spring:message code="ui.action.cancel"/></a></p>
</div>
<script src="https://cdn.jsdelivr.net/npm/qrcode@1.5.3/build/qrcode.min.js"></script>
<script src="/js/qr-login.js"></script>
</body>
</html>

<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main class="layout-main">
    <section class="profile-pane">
        <header class="panel-header"><spring:message code="ui.menu.profile"/></header>
        <div class="profile-card profile-identity">
            <img class="avatar-lg" src="${empty me.profile_pic ? '/images/default-avatar.svg' : me.profile_pic}" alt="">
            <h2><c:out value="${me.username}"/></h2>
            <p class="muted"><c:out value="${me.biography}"/></p>
            <p class="garden-intent" id="gardenIntent" hidden></p>
            <dl id="gardenCard" class="garden-card-answers" hidden></dl>
            <details class="garden-card-editor">
                <summary><spring:message code="ui.garden.cardEdit"/></summary>
                <form id="gardenCardForm" method="post" class="profile-form" autocomplete="off">
                    <fieldset disabled>
                        <legend><spring:message code="ui.garden.cardTitle"/></legend>
                        <label><spring:message code="ui.garden.cardMaking"/>
                            <input name="making" maxlength="120">
                        </label>
                        <label><spring:message code="ui.garden.cardLearning"/>
                            <input name="learning" maxlength="120">
                        </label>
                        <label><spring:message code="ui.garden.cardAsk"/>
                            <input name="ask" maxlength="120">
                        </label>
                        <label><spring:message code="ui.garden.cardAudience"/>
                            <select name="audience">
                                <option value="friends"><spring:message code="ui.garden.cardFriends"/></option>
                                <option value="everyone"><spring:message code="ui.garden.cardEveryone"/></option>
                            </select>
                        </label>
                        <p class="muted"><spring:message code="ui.garden.cardHint"/></p>
                        <div class="garden-actions">
                            <button type="submit" class="primary"><spring:message code="ui.garden.cardSave"/></button>
                            <button type="button" class="link" id="gardenCardClear"><spring:message code="ui.garden.cardClear"/></button>
                        </div>
                    </fieldset>
                    <p role="status"></p>
                    <button id="gardenCardRetry" class="link" type="button" hidden><spring:message code="ui.garden.refresh"/></button>
                </form>
            </details>
            <a class="garden-profile" href="/garden?view=preferences"><spring:message code="ui.garden.profile"/></a>
            <form id="bioForm" class="profile-form">
                <label><spring:message code="ui.label.biography"/>
                    <textarea name="biography" rows="3"><c:out value="${me.biography}"/></textarea>
                </label>
                <button type="submit" class="primary"><spring:message code="ui.action.edit"/></button>
            </form>
            <form id="photoForm" class="profile-form" enctype="multipart/form-data">
                <label><spring:message code="ui.action.upload"/>
                    <input type="file" name="photo" accept="image/*">
                </label>
                <button type="submit" class="primary"><spring:message code="ui.action.upload"/></button>
            </form>
        </div>
    </section>
</main>
<script src="/js/profile.js"></script>
</body>
</html>

<%@ include file="layout/head.jspf" %>
<body class="app">
<%@ include file="layout/sidebar.jspf" %>
<main id="garden" class="layout-main">
    <div class="garden-inner">
        <header class="garden-banner">
            <svg aria-hidden="true" focusable="false" viewBox="0 0 480 210" preserveAspectRatio="xMaxYMax slice">
                <defs>
                    <linearGradient id="gardenSky" x2="90%" y2="100%"><stop stop-color="#5446bb"/><stop offset="1" stop-color="#f8a9b5"/></linearGradient>
                    <g id="gardenCypress"><path fill="#283965" d="M-1 0h2v-24h-2Z"/><path fill="#376985" d="M0-9c-15 0-5-69 0-69S16-9 0-9Z"/></g>
                    <g id="gardenHouse"><path fill="#fff0d6" d="M0 0v-30a16 16 0 0 1 32 0V0Z"/><path d="M10 0v-16a6 6 0 0 1 12 0V0Z" fill="#725294"/></g>
                </defs>
                <path fill="url(#gardenSky)" d="M0 0h480v210H0Z"/>
                <circle cx="336" cy="94" r="80" fill="#ffdf98" opacity=".12"/>
                <circle cx="336" cy="94" r="64" fill="#ffedbe" opacity=".18"/>
                <circle cx="336" cy="94" r="52" fill="#ffe59e"/>
                <path d="M15 158Q103 120 186 134T337 116T480 92V210H0Z" fill="#a688dc"/>
                <path d="M0 166Q120 139 244 154T480 126V210H0Z" fill="#7266ba"/>
                <path d="M0 171Q170 153 300 163L480 119V210H0Z" fill="#6169bb"/>
                <use href="#gardenHouse" transform="translate(330 161) scale(.8)"/>
                <use href="#gardenHouse" transform="translate(365 153) scale(1.3)"/>
                <use href="#gardenCypress" transform="translate(320 175) scale(.8)"/>
                <use href="#gardenCypress" transform="translate(428 156) scale(1.4)"/>
                <use href="#gardenCypress" transform="translate(452 146)"/>
                <path d="M0 193C205 138 226 240 480 109V210H0Z" fill="#324178"/>
                <path d="M0 210Q177 134 300 210Z" fill="#4a49a4"/>
                <path d="M280 210q46-14 91-25t8-21" fill="none" stroke="#cfacdf" stroke-width="7" stroke-linecap="round"/>
                <g fill="#ffd28c">
                    <circle cx="343" cy="162" r="2"/><circle cx="353" cy="163" r="2"/><circle cx="364" cy="163" r="2"/>
                    <circle cx="392" cy="153" r="2.5"/><circle cx="402" cy="154" r="2.5"/><circle cx="412" cy="152" r="2.5"/>
                </g>
                <path d="M209 76q6 0 9 5 4-6 10-6m19-12q5-1 8 4 2-4 7-5" fill="none" stroke="#fff4dd" stroke-width="2.5" stroke-linecap="round"/>
                <path d="m418 20 2 7 6 2-6 2-2 7-2-7-6-2 6-2Z M269 18l4 4-4 4-4-4Z" fill="#fff4dd"/>
            </svg>
            <div class="garden-welcome">
                <strong>Open Garden</strong>
                <h1><spring:message code="ui.garden.title"/></h1>
                <p id="gardenWelcome" hidden><spring:message code="ui.garden.welcome"/></p>
                <div class="garden-actions">
                    <button id="gardenQuick" type="button" class="garden-button" aria-haspopup="dialog"><spring:message code="ui.garden.quick"/></button>
                    <button id="gardenHost" type="button" class="garden-button" aria-haspopup="dialog"><span aria-hidden="true">＋</span><spring:message code="ui.garden.host"/></button>
                </div>
            </div>
            <button id="gardenGuideOpen" type="button" class="garden-button" aria-haspopup="dialog" aria-controls="gardenGuide"><spring:message code="ui.garden.guide"/></button>
        </header>
        <section id="gardenCheck" hidden>
            <div><h2 id="gardenQuestion"></h2><p><spring:message code="ui.garden.invitation"/></p></div>
            <button type="button" class="primary" id="gardenAnswer"><spring:message code="ui.garden.respond"/></button>
        </section>
        <div class="garden-nav">
            <button id="gardenExplore" type="button" aria-pressed="true"><spring:message code="ui.garden.explore"/></button>
            <button id="gardenCalendar" type="button" aria-pressed="false"><spring:message code="ui.garden.calendar"/></button>
            <button id="gardenMet" type="button" aria-pressed="false"><spring:message code="ui.garden.met"/></button>
            <button id="gardenClubsOpen" type="button" aria-controls="gardenClubs"><spring:message code="ui.garden.communityTab"/></button>
            <button id="gardenTune" type="button" title="<spring:message code='ui.garden.profile'/>" aria-label="<spring:message code='ui.garden.profile'/>">
                <svg class="icon" aria-hidden="true" viewBox="0 0 24 24"><path d="M3 7h3m5 0h10M3 17h10m5 0h3"/><circle cx="8.5" cy="7" r="2.5"/><circle cx="15.5" cy="17" r="2.5"/></svg>
                <span><spring:message code="ui.garden.interests"/></span>
            </button>
        </div>
        <div id="gardenDiscovery">
            <div id="gardenFilters" role="group" aria-label="<spring:message code='ui.garden.interests'/>"></div>
            <div class="garden-where">
                <label for="gardenArea"><spring:message code="ui.garden.where"/></label>
                <select id="gardenArea">
                    <option value=""><spring:message code="ui.garden.anywhere"/></option>
                    <c:forEach var="place" items="online,milano,bergamo">
                        <option value="${place}"><spring:message code="ui.garden.${place}"/></option>
                    </c:forEach>
                </select>
                <label class="garden-line"><input id="gardenTonight" type="checkbox"><spring:message code="ui.garden.todayOnly"/></label>
                <a href="#gardenEvening" id="gardenEveningLink"><spring:message code="ui.garden.evening"/> ↓</a>
            </div>
        </div>
        <p id="gardenStatus" role="status"><spring:message code="ui.feed.loading"/></p>
        <button id="gardenRetry" class="garden-button" type="button" hidden><spring:message code="ui.garden.refresh"/></button>
        <div id="gardenEvents" tabindex="-1"></div>
        <div id="gardenEvening">
            <%@ include file="layout/garden-presence.jspf" %>
            <section id="gardenAvailability" class="garden-availability">
                <div>
                    <h2><spring:message code="ui.garden.tonight"/></h2>
                    <p id="gardenWatchHint"></p>
                    <label class="garden-line" id="gardenSoloLabel"><input type="checkbox" id="gardenWatchSolo"><spring:message code="ui.garden.includeSolo"/></label>
                </div>
                <button type="button" class="garden-button" id="gardenWatch" disabled></button>
                <span role="status"></span>
            </section>
        </div>
        <%@ include file="layout/garden-clubs.jspf" %>
        <c:if test="${currentUser != null && currentUser.role() == 'admin'}">
            <details id="gardenTotals">
                <summary><spring:message code="ui.garden.results"/></summary>
                <p><spring:message code="ui.garden.goal"/></p>
                <dl></dl>
                <section id="gardenSupply" hidden>
                    <h3><spring:message code="ui.garden.supply"/></h3>
                    <p id="gardenWeek"></p>
                    <ul id="gardenAreaSupply"></ul>
                    <p id="gardenShortage" hidden></p>
                </section>
                <section id="gardenInvitations" hidden>
                    <h3><spring:message code="ui.garden.invitations"/></h3>
                    <p><spring:message code="ui.garden.manual"/></p>
                    <p id="gardenSeats"></p>
                    <button class="garden-button" type="button" id="gardenIssue"><spring:message code="ui.garden.issue"/></button>
                    <output id="gardenCode" aria-live="polite"></output>
                    <ul id="gardenPending"></ul>
                </section>
                <span role="status"></span>
            </details>
        </c:if>
    </div>
</main>

<dialog id="gardenGuide" class="garden-dialog" aria-labelledby="gardenGuideTitle">
    <header>
        <h2 id="gardenGuideTitle"><spring:message code="ui.garden.guide"/></h2>
        <button type="button" data-close aria-label="<spring:message code='ui.action.cancel'/>">×</button>
    </header>
    <ol>
        <li><h3><spring:message code="ui.garden.pick"/></h3><p class="garden-note"><spring:message code="ui.garden.pickHint"/></p></li>
        <li><h3><spring:message code="ui.garden.arrive"/></h3><p class="garden-note"><spring:message code="ui.garden.arriveHint"/></p></li>
        <li><h3><spring:message code="ui.garden.contactChoice"/></h3><p class="garden-note"><spring:message code="ui.garden.contactHint"/></p></li>
    </ol>
    <p class="garden-note"><spring:message code="ui.garden.safety"/> <a href="/beta#rules"><spring:message code="ui.garden.rules"/></a></p>
    <div class="garden-actions">
        <button type="button" class="primary" id="gardenBrowse"><spring:message code="ui.garden.explore"/></button>
        <button type="button" class="garden-button" id="gardenChoose" disabled><spring:message code="ui.garden.profile"/></button>
    </div>
</dialog>

<dialog id="gardenNew" class="garden-dialog" aria-labelledby="gardenNewTitle">
    <header>
        <h2 id="gardenNewTitle"><spring:message code="ui.garden.host"/></h2>
        <button type="button" data-close aria-label="<spring:message code='ui.action.cancel'/>">×</button>
    </header>
    <form id="gardenCreate">
        <p class="garden-note"><spring:message code="ui.garden.createHint"/></p>
        <p id="gardenAgainHint" class="garden-note" hidden><spring:message code="ui.garden.againHint"/></p>
        <p id="gardenDraftHint" class="garden-note" hidden><spring:message code="ui.garden.draftHint"/></p>
        <label><spring:message code="ui.garden.name"/>
            <input name="title" maxlength="100" required placeholder="<spring:message code='ui.garden.example'/>">
        </label>
        <label><spring:message code="ui.garden.task"/>
            <textarea name="task" rows="3" maxlength="500" required placeholder="<spring:message code='ui.garden.taskExample'/>"></textarea>
        </label>
        <label><spring:message code="ui.garden.topic"/>
            <select name="interest">
                <c:forEach var="slug" items="gaming,art,coding,music,film,books,sport,other">
                    <option value="${slug}"><spring:message code="ui.garden.${slug}"/></option>
                </c:forEach>
            </select>
        </label>
        <label><spring:message code="ui.garden.start"/>
            <input name="start" type="datetime-local" required>
            <small id="gardenZone"></small>
        </label>
        <label><spring:message code="ui.garden.where"/>
            <select name="area">
                <c:forEach var="place" items="online,milano,bergamo">
                    <option value="${place}"><spring:message code="ui.garden.${place}"/></option>
                </c:forEach>
            </select>
            <small><spring:message code="ui.garden.areaHint"/></small>
        </label>
        <div class="garden-fields">
            <label><spring:message code="ui.garden.duration"/><input type="number" min="15" max="240" required value="45" name="duration"></label>
            <label><spring:message code="ui.garden.capacity"/><input type="number" min="2" max="12" required value="4" name="capacity"></label>
        </div>
        <label><spring:message code="ui.garden.soloSeats"/>
            <input name="soloSeats" type="number" min="0" max="3" value="0" required>
            <small><spring:message code="ui.garden.soloHint"/></small>
        </label>
        <label id="gardenWeeks"><spring:message code="ui.garden.weeks"/>
            <input name="weeks" type="number" min="1" max="8" value="1" required>
            <small><spring:message code="ui.garden.weekHint"/></small>
        </label>
        <label class="garden-line"><input type="checkbox" name="micOptional" checked><spring:message code="ui.garden.silent"/></label>
        <small><spring:message code="ui.garden.callLimit"/></small>
        <p role="status"></p>
        <button type="submit" class="primary"><spring:message code="ui.garden.publish"/></button>
    </form>
</dialog>

<dialog id="gardenOptions" class="garden-dialog" aria-labelledby="gardenOptionsTitle">
    <header>
        <h2 id="gardenOptionsTitle"><spring:message code="ui.garden.profile"/></h2>
        <button type="button" data-close aria-label="<spring:message code='ui.action.cancel'/>">×</button>
    </header>
    <form id="gardenPrefs">
        <p class="garden-note"><spring:message code="ui.garden.private"/></p>
        <%@ include file="layout/garden-interests.jspf" %>
        <label><spring:message code="ui.garden.intent"/>
            <select name="intent">
                <option value=""><spring:message code="ui.garden.undisclosed"/></option>
                <option value="friends"><spring:message code="ui.garden.friends"/></option>
                <option value="collab"><spring:message code="ui.garden.collab"/></option>
                <option value="both"><spring:message code="ui.garden.both"/></option>
            </select>
            <small><spring:message code="ui.garden.visibility"/></small>
        </label>
        <label class="garden-line"><input type="checkbox" id="gardenSuggest"><spring:message code="ui.garden.suggest"/></label>
        <p role="status"></p>
        <button type="submit" class="primary"><spring:message code="ui.garden.save"/></button>
    </form>
</dialog>

<dialog id="gardenDetail" class="garden-dialog" aria-labelledby="gardenDetailTitle">
    <header>
        <h2 id="gardenDetailTitle"></h2>
        <button type="button" data-close aria-label="<spring:message code='ui.action.cancel'/>">×</button>
    </header>
    <div id="gardenBody"></div>
    <p role="status"></p>
</dialog>

<dialog id="gardenResearch" class="garden-dialog" aria-labelledby="gardenResearchTitle">
    <header>
        <h2 id="gardenResearchTitle"></h2>
        <button type="button" data-close aria-label="<spring:message code='ui.action.cancel'/>">×</button>
    </header>
    <form id="gardenSurvey">
        <p class="garden-note"><spring:message code="ui.garden.surveyHint"/></p>
        <div id="gardenPeople"></div>
        <p role="status"></p>
        <button type="submit" class="primary"><spring:message code="ui.garden.sendSurvey"/></button>
        <button type="button" class="link" data-close><spring:message code="ui.garden.later"/></button>
    </form>
</dialog>
<script src="/js/nacl-fast.min.js"></script>
<script src="/js/secret-chat-crypto.js"></script>
<script src="/js/chat-e2ee.js"></script>
<script src="/js/garden-model.js"></script>
<script src="/js/garden-stats.js"></script>
<script src="/js/garden.js"></script>
<script src="/js/garden-presence.js"></script>
<script src="/js/garden-clubs.js"></script>
</body>
</html>

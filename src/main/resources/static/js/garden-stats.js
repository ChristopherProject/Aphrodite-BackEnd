// Only cohort-level counts are provided by the admin endpoint.
window.renderGardenStats = function renderGardenStats(list, data) {
    'use strict';
    const t = key => window.t('ui.garden.' + key);
    const locale = document.documentElement.lang.replace('_', '-') || 'it';
    const percent = new Intl.NumberFormat(locale, {style:'percent', maximumFractionDigits:1});
    const {enrolled, answered7, both, mutual} = data;
    function row(key, value) {
        const label = document.createElement('dt'), result = document.createElement('dd');
        label.textContent = t(key);
        result.textContent = String(value);
        list.append(label, result);
    }
    // Keep the denominator visible, especially when a single reply changes the rate considerably.
    const rate = value => value + '/' + enrolled + ' · ' + percent.format(value / enrolled);
    list.replaceChildren();
    row('enrolled', enrolled);
    if (!enrolled) {
        row('statsStatus',t('statsEmpty'));
        return;
    }
    // The original four counters may still be served during a rolling update.
    if (answered7 == null) {
        row('mature',data.mature);
        row('bothWaves',rate(both));
        row('mutual',rate(mutual));
        return;
    }
    row('statsStatus',t(data.closed30 === enrolled ? 'statsClosed' : 'statsProvisional'));
    row('statsAnswered7',data.opened7 ? rate(answered7) : t('statsWaiting'));
    row('bothWaves',data.mature ? rate(both) : t('statsWaiting'));
    row('mutual',data.mature ? rate(mutual) : t('statsWaiting'));
    row('statsOpened7',data.opened7);
    row('statsClosed7',data.closed7);
    row('statsMissed7',data.missed7);
    row('mature',data.mature);
    row('statsEligible30',data.eligible30);
    row('statsClosed30',data.closed30);
    row('statsMissed30',data.missed30);
};

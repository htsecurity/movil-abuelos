// Says «no» to cookies through the consent platform's own programming interface, and only when
// she has not chosen yet (a choice the family made earlier is never changed). Never accepts and
// never hides a consent dialog. Unknown platforms are left alone. Runs a few times, because the
// platforms load after the page.
(function () {
  if (window.__webNoConsentStarted) return;
  window.__webNoConsentStarted = true;
  var tries = 0;
  function reject() {
    try {
      var d = window.Didomi;
      if (d && typeof d.shouldConsentBeCollected === 'function' && d.shouldConsentBeCollected()
          && typeof d.setUserDisagreeToAll === 'function') {
        d.setUserDisagreeToAll();
        return 'didomi';
      }
    } catch (e) {}
    try {
      var o = window.OneTrust;
      if (o && typeof o.IsAlertBoxClosed === 'function' && !o.IsAlertBoxClosed()
          && typeof o.RejectAll === 'function') {
        o.RejectAll();
        return 'onetrust';
      }
    } catch (e) {}
    try {
      var c = window.Cookiebot;
      if (c && c.hasResponse === false && typeof c.submitCustomConsent === 'function') {
        c.submitCustomConsent(false, false, false);
        return 'cookiebot';
      }
    } catch (e) {}
    return '';
  }
  function step() {
    tries++;
    var done = reject();
    if (done) {
      console.info('consent rejected via ' + done);
      return;
    }
    if (tries < 8) setTimeout(step, 1000);
  }
  step();
})();

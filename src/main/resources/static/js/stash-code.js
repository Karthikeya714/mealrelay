// If someone opens a delivery QR code while signed out, the browser lands on the sign-in page with the code still
// after the "#". It is kept in this tab's session storage (never sent anywhere) so the handover page can pick it up
// after sign-in, and removed from the address bar.
(function () {
  var fromAddress = (window.location.hash || '').replace(/^#/, '');
  if (!/^[A-Za-z0-9_-]{43}$/.test(fromAddress)) {
    return;
  }
  try {
    window.sessionStorage.setItem('mealrelay-handover', fromAddress);
  } catch (e) {
    return;
  }
  if (window.history && window.history.replaceState) {
    window.history.replaceState(null, '', window.location.pathname + window.location.search);
  }
})();

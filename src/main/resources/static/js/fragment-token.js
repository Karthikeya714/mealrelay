// E-mail links look like /reset-password#<token>. A browser never sends the part after "#" to the server, so the token
// is not in any access log. This script copies it into the form (so it is sent in the request body) and removes it from
// the address bar. If the link was opened without it, the person can paste the code into the field.
(function () {
  var field = document.getElementById('token');
  if (!field) {
    return;
  }
  var fromAddress = (window.location.hash || '').replace(/^#/, '');
  if (/^[A-Za-z0-9_-]{43}$/.test(fromAddress)) {
    field.value = fromAddress;
    if (window.history && window.history.replaceState) {
      window.history.replaceState(null, '', window.location.pathname);
    }
  }
})();

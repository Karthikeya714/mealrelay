// Landing page of the volunteer's QR code (/recipient/handover#<token>). The part after "#" is never sent to the
// server by a browser, so it is not in any access log. This script reads it (or the copy the sign-in page kept while
// the person signed in), removes it from the address bar, and sends it to the server in a form (the request body).
(function () {
  var form = document.getElementById('autoForm');
  if (!form) {
    return;
  }
  var statusLine = document.getElementById('openStatus');
  var SHAPE = /^[A-Za-z0-9_-]{43}$/;
  var token = null;

  var fromAddress = (window.location.hash || '').replace(/^#/, '');
  if (SHAPE.test(fromAddress)) {
    token = fromAddress;
  }
  try {
    var kept = window.sessionStorage.getItem('mealrelay-handover');
    if (!token && kept && SHAPE.test(kept)) {
      token = kept;
    }
    window.sessionStorage.removeItem('mealrelay-handover');
  } catch (e) {
    // storage can be blocked; the code can still be pasted below
  }

  if (!token) {
    statusLine.textContent = 'Scan the volunteer\'s QR code, or paste the code below.';
    return;
  }
  if (window.history && window.history.replaceState) {
    window.history.replaceState(null, '', window.location.pathname);
  }
  statusLine.textContent = 'Checking the delivery code...';
  form.elements.code.value = token;
  form.submit();
})();

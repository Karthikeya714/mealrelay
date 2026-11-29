// Convenience only: after the first click, buttons of forms marked data-once are disabled so an
// impatient double click does not send the form twice. The server does not depend on this: a repeated
// request is answered safely by the service (see ReservationService), whatever this script does.
(function () {
  var forms = document.querySelectorAll('form[data-once]');
  Array.prototype.forEach.call(forms, function (form) {
    form.addEventListener('submit', function () {
      var buttons = form.querySelectorAll('button[type="submit"]');
      // disable after the browser has started sending, otherwise the click itself is cancelled
      setTimeout(function () {
        Array.prototype.forEach.call(buttons, function (button) {
          button.disabled = true;
        });
      }, 0);
    });
  });
})();

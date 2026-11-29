// Convenience only: hides the organization fields for volunteers.
// The server enforces the real rules (RegistrationService), whatever this script does.
(function () {
  var role = document.getElementById('role');
  var fields = document.getElementById('organization-fields');
  if (!role || !fields) {
    return;
  }
  function update() {
    fields.hidden = role.value === 'VOLUNTEER';
  }
  role.addEventListener('change', update);
  update();
})();

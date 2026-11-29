// "Use my current location" for the donor's pickup place. The browser asks the donor for permission when the button is
// pressed (never before), and the position goes into two hidden fields that are sent with the form. The server
// validates it again; this script only fills the fields.
//
// Browsers allow location only on secure pages: https, or http://localhost.
(function () {
  var button = document.getElementById('useMyLocation');
  if (!button) {
    return;
  }

  var latitude = document.getElementById('deviceLatitude');
  var longitude = document.getElementById('deviceLongitude');
  var clearButton = document.getElementById('clearMyLocation');
  var statusLine = document.getElementById('locationStatus');
  var addressInputs = ['pickupAddressLine', 'pickupCity', 'pickupPostalCode'].map(function (id) {
    return document.getElementById(id);
  }).filter(Boolean);

  var capturing = false;

  function say(text) {
    statusLine.textContent = text;
  }

  function hasPosition() {
    return latitude.value !== '' && longitude.value !== '';
  }

  function showClear(visible) {
    clearButton.classList.toggle('d-none', !visible);
  }

  function clear(message) {
    latitude.value = '';
    longitude.value = '';
    showClear(false);
    say(message);
  }

  function explain(error) {
    if (error && error.code === 1) { // PERMISSION_DENIED
      return 'Location access was blocked. To use it, allow location for this site in the browser (the icon next to the '
        + 'address), then press the button again. You can also just type the address.';
    }
    if (error && error.code === 2) { // POSITION_UNAVAILABLE
      return 'Your device could not work out where you are. Try again outdoors, or type the address.';
    }
    if (error && error.code === 3) { // TIMEOUT
      return 'Finding your location took too long. Press the button to try again, or type the address.';
    }
    return 'Your location could not be read. You can type the address instead.';
  }

  function round6(value) {
    return (Math.round(value * 1e6) / 1e6).toFixed(6);
  }

  function capture() {
    if (capturing) {
      return;
    }
    if (!window.isSecureContext || !navigator.geolocation) {
      say('This page cannot use your location because the address is not secure (https or localhost). '
        + 'Open MealRelay through a secure address, or type the address.');
      return;
    }
    capturing = true;
    button.disabled = true;
    say('Waiting for your permission and your location...');
    navigator.geolocation.getCurrentPosition(function (position) {
      capturing = false;
      button.disabled = false;
      var lat = position.coords.latitude;
      var lon = position.coords.longitude;
      if (typeof lat !== 'number' || typeof lon !== 'number' || isNaN(lat) || isNaN(lon)
          || Math.abs(lat) > 90 || Math.abs(lon) > 180 || (lat === 0 && lon === 0)) {
        clear('Your device gave an unusable location. Press the button to try again, or type the address.');
        return;
      }
      latitude.value = round6(lat);
      longitude.value = round6(lon);
      showClear(true);
      var accuracy = position.coords.accuracy;
      say('Location saved' + (typeof accuracy === 'number' && !isNaN(accuracy) ? ' (accurate to about ' + Math.round(accuracy) + ' m)' : '')
        + '. Recipients will be matched using it. Still fill in the address so the recipient can find you.');
    }, function (error) {
      capturing = false;
      button.disabled = false;
      clear(explain(error));
    }, { enableHighAccuracy: true, timeout: 15000, maximumAge: 0 });
  }

  button.addEventListener('click', capture);
  clearButton.addEventListener('click', function () {
    clear('The saved location was removed. The position will be worked out from the address.');
  });
  // a position taken at one place must not stay attached to a different address
  addressInputs.forEach(function (input) {
    input.addEventListener('input', function () {
      if (hasPosition()) {
        clear('You changed the address, so the saved location was removed. Press the button again if you are at the new place.');
      }
    });
  });

  showClear(hasPosition());
  if (!window.isSecureContext || !navigator.geolocation) {
    say('Your location can only be used on a secure address (https or localhost). You can type the address instead.');
  }
})();

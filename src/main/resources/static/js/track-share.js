// The volunteer's "Start sharing" button on a pickup that is on the way. After the volunteer presses it, the browser
// asks for location permission (never before) and this script sends the position to the server at most every 10
// seconds, until "Stop sharing", until the delivery ends, or until the page is closed. The server decides whether a
// position is accepted; this script only sends it. Browsers allow location only on https or http://localhost.
(function () {
  var card = document.getElementById('shareCard');
  if (!card) {
    return;
  }
  var startButton = document.getElementById('shareStart');
  var stopButton = document.getElementById('shareStop');
  var statusLine = document.getElementById('shareStatus');
  var locationUrl = card.getAttribute('data-location-url');
  var stopUrl = card.getAttribute('data-stop-url');
  var csrfHeader = card.getAttribute('data-csrf-header');
  var csrfToken = card.getAttribute('data-csrf-token');
  var storageKey = 'mealrelay-sharing-' + card.getAttribute('data-assignment');
  var SEND_EVERY_MS = 10000;

  var watchId = null;
  var lastSentAt = 0;
  var sending = false;

  function say(text) {
    statusLine.textContent = text;
  }

  function remember(on) {
    try {
      if (on) {
        sessionStorage.setItem(storageKey, '1');
      } else {
        sessionStorage.removeItem(storageKey);
      }
    } catch (e) {
      // storage can be blocked; sharing still works for this page view
    }
  }

  function post(url, body) {
    var headers = { 'Content-Type': 'application/json' };
    headers[csrfHeader] = csrfToken;
    return fetch(url, { method: 'POST', headers: headers, body: JSON.stringify(body || {}), credentials: 'same-origin' });
  }

  function showSharing(on) {
    startButton.classList.toggle('d-none', on);
    stopButton.classList.toggle('d-none', !on);
  }

  function stopWatching() {
    if (watchId !== null) {
      navigator.geolocation.clearWatch(watchId);
      watchId = null;
    }
    showSharing(false);
  }

  function send(position) {
    var now = Date.now();
    if (sending || now - lastSentAt < SEND_EVERY_MS) {
      return;
    }
    sending = true;
    lastSentAt = now;
    post(locationUrl, {
      latitude: position.coords.latitude,
      longitude: position.coords.longitude,
      accuracy: position.coords.accuracy
    }).then(function (response) {
      sending = false;
      if (response.status === 409) {
        stopWatching();
        remember(false);
        say('Sharing stopped: this pickup is no longer on the way.');
      } else if (response.ok) {
        say('Sharing your location. Last sent ' + new Date().toLocaleTimeString() + '.');
      } else {
        say('The server did not accept the position. Trying again.');
      }
    }).catch(function () {
      sending = false;
      say('No connection. Trying again.');
    });
  }

  function failed(error) {
    stopWatching();
    remember(false);
    if (error && error.code === 1) {
      say('Location permission was refused. Allow location for this site in the browser, then try again.');
    } else if (error && error.code === 3) {
      say('Your position could not be found in time. Try again where the signal is better.');
    } else {
      say('Your position is not available right now.');
    }
  }

  function start() {
    if (!navigator.geolocation) {
      say('This browser cannot share a location.');
      return;
    }
    if (watchId !== null) {
      return;
    }
    say('Waiting for permission and your position...');
    showSharing(true);
    remember(true);
    watchId = navigator.geolocation.watchPosition(send, failed, { enableHighAccuracy: true, maximumAge: 5000, timeout: 20000 });
  }

  function stop() {
    stopWatching();
    remember(false);
    post(stopUrl, {}).then(function () {
      say('Not sharing. Your last position was deleted.');
    }).catch(function () {
      say('Stopped on this device, but the server could not be reached to delete the last position. It is deleted automatically when the delivery ends.');
    });
  }

  startButton.addEventListener('click', start);
  stopButton.addEventListener('click', stop);

  // after a reload of the page, carry on if the volunteer had switched sharing on
  try {
    if (sessionStorage.getItem(storageKey) === '1') {
      start();
    }
  } catch (e) {
    // ignore
  }
})();

// The recipient's tracking map. It asks the server for the volunteer's latest position every 10 seconds and moves the
// marker. All text goes in with textContent. Map tiles come from OpenStreetMap; the map and its attribution are shown
// as the tile policy requires.
(function () {
  var mapElement = document.getElementById('trackMap');
  if (!mapElement || typeof L === 'undefined') {
    return;
  }
  var url = mapElement.getAttribute('data-position-url');
  var statusLine = document.getElementById('trackStatus');
  var etaLine = document.getElementById('trackEta');
  var noteLine = document.getElementById('trackNote');

  var map = L.map(mapElement).setView([20.5937, 78.9629], 5);
  L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 19,
    referrerPolicy: 'origin',
    attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
  }).addTo(map);

  var volunteerMarker = null;
  var destinationMarker = null;
  var fitted = false;

  function ageText(seconds) {
    if (seconds === null || seconds === undefined) {
      return '';
    }
    return seconds < 120 ? seconds + ' seconds ago' : Math.round(seconds / 60) + ' minutes ago';
  }

  function show(view) {
    if (view.destinationLatitude !== null && view.destinationLongitude !== null && !destinationMarker) {
      destinationMarker = L.circleMarker([view.destinationLatitude, view.destinationLongitude],
        { radius: 9, color: '#0d6efd', fillColor: '#0d6efd', fillOpacity: 0.8 }).addTo(map);
      destinationMarker.bindTooltip(view.destinationName || 'Your organization');
    }
    if (view.latitude !== null && view.longitude !== null) {
      var point = [view.latitude, view.longitude];
      var colour = view.state === 'LIVE' ? '#198754' : '#6c757d';
      if (!volunteerMarker) {
        volunteerMarker = L.circleMarker(point, { radius: 9, color: colour, fillColor: colour, fillOpacity: 0.9 }).addTo(map);
        volunteerMarker.bindTooltip('Volunteer');
      } else {
        volunteerMarker.setLatLng(point);
        volunteerMarker.setStyle({ color: colour, fillColor: colour });
      }
      if (!fitted) {
        var points = [point];
        if (destinationMarker) {
          points.push(destinationMarker.getLatLng());
        }
        map.fitBounds(L.latLngBounds(points), { padding: [40, 40], maxZoom: 16 });
        fitted = true;
      }
    } else if (destinationMarker && !fitted) {
      map.setView(destinationMarker.getLatLng(), 14);
      fitted = true;
    }

    if (view.state === 'LIVE') {
      statusLine.textContent = 'Live: the volunteer was seen ' + ageText(view.secondsSinceUpdate) + '.';
    } else if (view.state === 'STALE') {
      statusLine.textContent = 'Last seen ' + ageText(view.secondsSinceUpdate) + '.';
    } else if (view.state === 'WAITING_FOR_LOCATION') {
      statusLine.textContent = 'On the way, but not sharing a location.';
    } else {
      statusLine.textContent = 'Not on the way.';
    }
    if (view.etaMinutes !== null && view.etaMinutes !== undefined) {
      var kind = view.etaSource === 'ROAD' ? 'about' : 'roughly';
      etaLine.textContent = 'Arrives ' + kind + ' in ' + view.etaMinutes + ' min (' + view.distanceKm + ' km to go)';
    } else {
      etaLine.textContent = '';
    }
    noteLine.textContent = view.message || '';
  }

  function poll() {
    fetch(url, { credentials: 'same-origin', headers: { 'Accept': 'application/json' } })
      .then(function (response) {
        if (!response.ok) {
          throw new Error('status ' + response.status);
        }
        return response.json();
      })
      .then(show)
      .catch(function () {
        noteLine.textContent = 'Could not refresh. Trying again.';
      });
  }

  poll();
  window.setInterval(poll, 10000);
})();

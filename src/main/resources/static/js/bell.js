// Keeps the bell's unread count fresh without reloading the page: asks the server for the signed-in user's own count
// every 30 seconds while the page is visible, and once when the person returns to the tab. If the session has ended
// (the server redirects to the sign-in page) or the request fails, it simply stops; the page still works normally.
(function () {
  var bell = document.querySelector('[data-bell]');
  var badge = bell && bell.querySelector('[data-bell-badge]');
  if (!bell || !badge || typeof fetch !== 'function') {
    return;
  }

  var EVERY_MS = 30000;
  var timer = null;
  var stopped = false;

  function show(count) {
    if (typeof count !== 'number' || isNaN(count) || count < 0) {
      return;
    }
    badge.textContent = count > 99 ? '99+' : String(count);
    badge.classList.toggle('d-none', count === 0);
    bell.setAttribute('aria-label', count > 0 ? 'Notifications, ' + count + ' unread' : 'Notifications');
  }

  function refresh() {
    if (stopped || document.hidden) {
      return Promise.resolve();
    }
    return fetch(bell.getAttribute('href').replace(/\/?$/, '') + '/unread-count', {
      credentials: 'same-origin',
      redirect: 'manual',
      headers: { 'Accept': 'application/json' }
    }).then(function (response) {
      if (response.type === 'opaqueredirect' || !response.ok) {
        stopped = true; // signed out, or the server said no: stop asking
        return null;
      }
      return response.json();
    }).then(function (data) {
      if (data) {
        show(data.count);
      }
    }).catch(function () {
      // a passing network problem: try again at the next tick
    });
  }

  function start() {
    if (timer === null && !stopped) {
      timer = window.setInterval(refresh, EVERY_MS);
    }
  }

  document.addEventListener('visibilitychange', function () {
    if (!document.hidden) {
      refresh();
    }
  });
  start();
})();

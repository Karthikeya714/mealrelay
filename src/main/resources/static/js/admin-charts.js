// Draws the two charts on the administrator's dashboard from the data block in the page.
// The numbers come from the server (confirmed deliveries and donation statuses); nothing is estimated here.
(function () {
  var block = document.getElementById('chart-data');
  if (!block || typeof Chart === 'undefined') {
    return;
  }
  var data;
  try {
    data = JSON.parse(block.textContent);
  } catch (e) {
    return;
  }
  var green = '#198754';
  var palette = ['#198754', '#0dcaf0', '#0d6efd', '#212529', '#ffc107', '#adb5bd', '#fd7e14', '#dc3545'];

  var status = document.getElementById('statusChart');
  if (status && data.status && data.status.values.length) {
    new Chart(status, {
      type: 'doughnut',
      data: {
        labels: data.status.labels,
        datasets: [{ data: data.status.values, backgroundColor: palette }]
      },
      options: { plugins: { legend: { position: 'bottom' } } }
    });
  }

  var daily = document.getElementById('dailyChart');
  if (daily && data.daily && data.daily.labels.length) {
    new Chart(daily, {
      type: 'bar',
      data: {
        labels: data.daily.labels,
        datasets: [{
          label: 'Confirmed received (' + data.daily.unit + ')',
          data: data.daily.received.map(Number),
          backgroundColor: green
        }]
      },
      options: {
        scales: { y: { beginAtZero: true } },
        plugins: { legend: { display: false } }
      }
    });
  }
})();

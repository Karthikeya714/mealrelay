// In-app QR scanner for the delivery handover. It reads the camera, finds a QR code, and sends what it found to
// POST /recipient/scan, where the server extracts the token and opens the handover page. The server validates
// everything again; this script only saves the recipient from typing.
//
// Uses the browser's built-in BarcodeDetector when there is one, and the bundled jsQR library otherwise.
// Browsers allow the camera only on secure pages: https, or http://localhost.
(function () {
  var root = document.querySelector('[data-scanner]');
  if (!root) {
    return;
  }

  var video = document.getElementById('scanVideo');
  var canvas = document.getElementById('scanCanvas');
  var statusLine = document.getElementById('scanStatus');
  var startButton = document.getElementById('scanStart');
  var stopButton = document.getElementById('scanStop');
  var form = document.getElementById('scanForm');
  var input = document.getElementById('code');

  var DELIVERY_CODE = /\/recipient\/handover[\/#][A-Za-z0-9_-]{43}|^[A-Za-z0-9_-]{43}$/;
  var SCAN_EVERY_MS = 150;

  var stream = null;
  var running = false;
  var detector = null;
  var lastScan = 0;

  function say(text) {
    statusLine.textContent = text;
  }

  function showButtons(isRunning) {
    startButton.classList.toggle('d-none', isRunning);
    stopButton.classList.toggle('d-none', !isRunning);
  }

  function stop() {
    running = false;
    if (stream) {
      stream.getTracks().forEach(function (track) {
        track.stop();
      });
      stream = null;
    }
    video.srcObject = null;
    showButtons(false);
  }

  function found(text) {
    stop();
    say('Code found. Opening the handover page...');
    input.value = text;
    if (form.requestSubmit) {
      form.requestSubmit();
    } else {
      form.submit();
    }
  }

  function handle(text) {
    if (!text) {
      return false;
    }
    if (DELIVERY_CODE.test(text)) {
      found(text);
      return true;
    }
    say('That QR code is not a MealRelay delivery code. Keep scanning, or paste the link below.');
    return false;
  }

  function scanWithLibrary() {
    var width = video.videoWidth;
    var height = video.videoHeight;
    if (!width || !height || typeof jsQR !== 'function') {
      return null;
    }
    canvas.width = width;
    canvas.height = height;
    var context = canvas.getContext('2d', { willReadFrequently: true });
    context.drawImage(video, 0, 0, width, height);
    var image = context.getImageData(0, 0, width, height);
    var result = jsQR(image.data, width, height, { inversionAttempts: 'attemptBoth' });
    return result ? result.data : null;
  }

  function tick(now) {
    if (!running) {
      return;
    }
    if (now - lastScan >= SCAN_EVERY_MS && video.readyState >= 2) {
      lastScan = now;
      if (detector) {
        detector.detect(video).then(function (codes) {
          if (running && codes.length > 0) {
            handle(codes[0].rawValue);
          }
        }).catch(function () {
          detector = null; // fall back to the library from the next frame on
        });
      } else {
        var text = scanWithLibrary();
        if (text) {
          handle(text);
        }
      }
    }
    if (running) {
      window.requestAnimationFrame(tick);
    }
  }

  function explain(error) {
    var name = error && error.name;
    if (name === 'NotAllowedError' || name === 'SecurityError') {
      return 'The camera was blocked. Allow camera access in the browser (the icon next to the address), then press Start again. Or paste the link below.';
    }
    if (name === 'NotFoundError' || name === 'OverconstrainedError') {
      return 'No camera was found on this device. Paste the link below instead.';
    }
    if (name === 'NotReadableError') {
      return 'The camera is in use by another program. Close it and press Start again, or paste the link below.';
    }
    return 'The camera could not be started. Paste the link below instead.';
  }

  function start() {
    if (!window.isSecureContext || !navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      say('This page cannot use the camera because the address is not secure (https or localhost). '
        + 'Scan the QR code with your phone\'s camera app, or paste the link below.');
      return;
    }
    say('Starting the camera...');
    navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: 'environment' } }, audio: false })
      .then(function (mediaStream) {
        stream = mediaStream;
        video.srcObject = mediaStream;
        return video.play();
      })
      .then(function () {
        if (!stream) {
          return;
        }
        if ('BarcodeDetector' in window) {
          try {
            detector = new window.BarcodeDetector({ formats: ['qr_code'] });
          } catch (e) {
            detector = null;
          }
        }
        running = true;
        showButtons(true);
        say('Point the camera at the QR code on the volunteer\'s screen.');
        window.requestAnimationFrame(tick);
      })
      .catch(function (error) {
        stop();
        say(explain(error));
      });
  }

  startButton.addEventListener('click', start);
  stopButton.addEventListener('click', function () {
    stop();
    say('The camera is off.');
  });
  document.addEventListener('visibilitychange', function () {
    if (document.hidden && running) {
      stop();
      say('The camera was stopped because you left this page. Press Start to scan again.');
    }
  });
  window.addEventListener('pagehide', stop);

  if (!window.isSecureContext || !navigator.mediaDevices) {
    say('This page cannot use the camera because the address is not secure (https or localhost). '
      + 'Scan the QR code with your phone\'s camera app, or paste the link below.');
  }
})();

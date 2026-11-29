// Temperature against target from brewhouse readings, live on Brew Day and kept on the brew's page afterwards.
window.drawTempChart = function (box, readings) {
  function at(r) { return Date.parse(r.at); }
  function hhmm(ms) { return new Date(ms).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }); }
  var temps = [];
  readings.forEach(function (r) { if (r.tempC != null) temps.push(r.tempC); if (r.targetC != null) temps.push(r.targetC); });
  if (readings.length < 2 || !temps.length) { box.hidden = true; return; }
  var t0 = at(readings[0]), t1 = at(readings[readings.length - 1]);
  var lo = Math.floor(Math.min.apply(null, temps) - 1), hi = Math.ceil(Math.max.apply(null, temps) + 1);
  var W = 300, H = 120;
  function x(r) { return ((at(r) - t0) / Math.max(1, t1 - t0) * W).toFixed(1); }
  function y(v) { return (H - (v - lo) / (hi - lo) * H).toFixed(1); }
  function line(field) {
    var d = '', pen = 'M';
    readings.forEach(function (r) {
      if (r[field] == null) { pen = 'M'; return; }
      d += pen + x(r) + ' ' + y(r[field]) + ' '; pen = 'L';
    });
    return d;
  }
  box.innerHTML =
    '<div class="bh-chart-head"><span class="bh-key temp">Temperature</span><span class="bh-key target">Target</span></div>' +
    '<svg viewBox="0 0 ' + W + ' ' + H + '" preserveAspectRatio="none" role="img" aria-label="Temperature against target over the session">' +
    '<path class="target" d="' + line('targetC') + '"/><path class="temp" d="' + line('tempC') + '"/></svg>' +
    '<div class="bh-chart-axis"><span>' + hhmm(t0) + '</span><span>' + lo + '-' + hi + ' °C</span><span>' + hhmm(t1) + '</span></div>';
  box.hidden = false;
};

(function () {
  [].forEach.call(document.querySelectorAll('[data-readings]'), function (box) {
    window.drawTempChart(box, JSON.parse(document.getElementById(box.getAttribute('data-readings')).textContent));
  });
})();

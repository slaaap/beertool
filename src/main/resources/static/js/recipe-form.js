(function () {
  var form = document.getElementById('recipe-form');
  if (!form) return;

  var debounce, stats = document.getElementById('stats'), problem = document.createElement('p');
  problem.className = 'alert'; problem.hidden = true;
  stats.parentNode.insertBefore(problem, stats);

  window.recalc = function () {
    clearTimeout(debounce);
    debounce = setTimeout(function () {
      fetch('/recipes/calculate', { method: 'POST', body: new FormData(form) })
        .then(function (r) { return r.text().then(function (html) { return { ok: r.ok, html: html }; }); })
        .then(function (res) {
          var t = document.createElement('template');
          t.innerHTML = res.html;
          // Estimates for a form the server refused would be the last good ones, so they fade and say why.
          var refused = !res.ok && t.content.querySelector('.alert');
          [stats, document.getElementById('estimate-strip')].forEach(function (el) { el.classList.toggle('stale', !res.ok); });
          problem.hidden = res.ok;
          if (!res.ok) { problem.textContent = refused ? refused.textContent : 'These estimates are out of date.'; return; }
          t.content.querySelectorAll('[data-slot]').forEach(function (slot) {
            document.getElementById(slot.dataset.slot).innerHTML = slot.innerHTML;
          });
        });
    }, 400);
  };

  window.addRow = function (bodyId, protoSel) {
    var row = document.querySelector(protoSel).cloneNode(true);
    var body = document.getElementById(bodyId);
    body.appendChild(row);
    renumberRows(body.rows);
    syncRow(row);
  };

  window.addStageRow = function (key) {
    var stage = document.getElementById(key);
    var row = document.querySelector('#' + key + '-proto tr').cloneNode(true);
    stage.querySelector('tbody').appendChild(row);
    stage.hidden = false;
    renumberStages(stage.closest('.stages'));
    syncRow(row);
    row.querySelector('input[type=text]').focus();
  };

  function hideWhenEmpty(stage) {
    if (!stage.querySelector('tbody tr')) stage.hidden = true;
  }

  // A stage's rows are numbered across all of its sibling stages, since they post as one list.
  function renumberStages(container) {
    renumberRows(container.querySelectorAll('tbody tr'));
  }

  window.removeRow = function (button) {
    var row = button.closest('tr');
    var body = row.parentNode;
    var stage = row.closest('.stage');
    var stages = row.closest('.stages');
    row.remove();
    if (stage) {
      renumberStages(stages);
      hideWhenEmpty(stage);
    } else {
      renumberRows(body.rows);
    }
    recalc();
  };

  var boil = form.querySelector('input[name="boilTimeMin"]');

  function boilLimit() {
    if (!boil || boil.value === '') return NaN;
    return Number(boil.value);
  }

  function capAtBoil(input, capped) {
    var limit = capped ? boilLimit() : NaN;
    if (isNaN(limit)) {
      input.removeAttribute('max');
      return;
    }
    input.max = limit;
    if (input.value !== '' && Number(input.value) > limit) input.value = limit;
  }

  function syncStageRow(row, stage) {
    var time = row.querySelector('input[name$=".boilTimeMin"]');
    if (time) capAtBoil(time, stage.dataset.inBoil === '1');
  }

  function syncRow(row) {
    var stage = row.closest('.stage');
    if (stage) return syncStageRow(row, stage);

    var usage = row.querySelector('select[name$=".usage"]');
    if (!usage) return;

    var time = row.querySelector('input[name$=".boilTimeMin"]');
    if (!time) return;

    var selected = usage.selectedOptions[0];
    var takesTime = selected && selected.dataset.time === '1';
    time.disabled = !takesTime;
    if (!takesTime) {
      time.value = '';
      time.removeAttribute('max');
      return;
    }
    capAtBoil(time, selected.dataset.inBoil === '1');
  }

  function syncAllRows() {
    form.querySelectorAll('tbody tr').forEach(function (row) { syncRow(row); });
  }

  form.addEventListener('input', recalc);
  form.addEventListener('change', function (e) {
    if (e.target.tagName === 'SELECT') syncRow(e.target.closest('tr'));
  });
  if (boil) boil.addEventListener('input', syncAllRows);
  syncAllRows();
  document.querySelectorAll('#extra-proto tr').forEach(function (row) { syncRow(row); });
})();

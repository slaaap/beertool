(function () {
  var f = document.getElementById('settings-form');
  if (!f) return;
  function num(name) { var el = f.elements[name]; return el ? parseFloat(el.value) : NaN; }
  function set(id, v) { var el = document.getElementById(id); if (el) el.textContent = isFinite(v) ? v.toFixed(1) : '-'; }
  function update() {
    var post = num('preBoilVolumeL') - num('boilOffL');
    set('d-post', post);
    set('d-ferm', post - num('kettleRetentionL'));
  }
  f.addEventListener('input', update);
  update();
})();

(function () {
  window.rowAdd = function (key) {
    var body = document.getElementById(key + '-body');
    body.appendChild(document.querySelector('#' + key + '-proto tr').cloneNode(true));
    renumberRows(body.rows);
  };
  window.rowRemove = function (btn) {
    var body = btn.closest('tbody');
    btn.closest('tr').remove();
    renumberRows(body.rows);
  };
})();

(function () {
  [].forEach.call(document.querySelectorAll('time[data-local]'), function (t) {
    t.textContent = new Date(t.getAttribute('datetime')).toLocaleString([], { dateStyle: 'short', timeStyle: 'short' });
  });
})();

// A secret is shown once in a form's answer, so a reload must not post the form again and replace it.
(function () {
  var box = document.querySelector('.token-box[data-shown-at]');
  if (!box) return;
  history.replaceState(null, '', box.getAttribute('data-shown-at'));
  [].forEach.call(box.querySelectorAll('code.token'), function (code) {
    if (!navigator.clipboard) return;
    var btn = document.createElement('button');
    btn.type = 'button'; btn.className = 'btn small'; btn.textContent = 'Copy';
    btn.onclick = function () {
      navigator.clipboard.writeText(code.textContent).then(function () { btn.textContent = 'Copied'; });
    };
    code.after(btn);
  });
})();

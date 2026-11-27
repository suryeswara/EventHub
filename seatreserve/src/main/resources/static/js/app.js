/* EventHub page scripts. Every page still works without them; they only add convenience. */
(function () {
  'use strict';

  var $ = function (sel, root) { return (root || document).querySelector(sel); };
  var $$ = function (sel, root) { return Array.prototype.slice.call((root || document).querySelectorAll(sel)); };

  /* Mobile navigation */
  var navToggle = $('[data-nav-toggle]');
  var nav = $('#site-nav');
  if (navToggle && nav) {
    navToggle.addEventListener('click', function () {
      var open = nav.classList.toggle('is-open');
      navToggle.setAttribute('aria-expanded', open ? 'true' : 'false');
    });
  }

  /* Dismissable alerts */
  $$('[data-alert-close]').forEach(function (btn) {
    btn.addEventListener('click', function () {
      var alert = btn.closest('.alert');
      if (alert) { alert.remove(); }
    });
  });

  /* Stop double submits: disable the button once a form has been sent */
  $$('form[data-once]').forEach(function (form) {
    form.addEventListener('submit', function () {
      var btn = form.querySelector('button[type="submit"]');
      if (btn) {
        window.setTimeout(function () { btn.classList.add('is-loading'); btn.disabled = true; }, 0);
      }
    });
  });

  /* Theme toggle. The saved choice is applied by a small inline script in <head> before first paint. */
  var themeBtn = $('[data-theme-toggle]');
  if (themeBtn) {
    var syncTheme = function () {
      var dark = document.documentElement.getAttribute('data-theme') === 'dark';
      themeBtn.setAttribute('aria-pressed', dark ? 'true' : 'false');
      themeBtn.setAttribute('aria-label', dark ? 'Switch to light mode' : 'Switch to dark mode');
      themeBtn.setAttribute('title', dark ? 'Switch to light mode' : 'Switch to dark mode');
    };
    themeBtn.addEventListener('click', function () {
      var next = document.documentElement.getAttribute('data-theme') === 'dark' ? 'light' : 'dark';
      document.documentElement.setAttribute('data-theme', next);
      try { localStorage.setItem('eventhub-theme', next); } catch (e) { /* storage blocked: keep it for this page only */ }
      syncTheme();
    });
    syncTheme();
  }

  /* Notification badge: refresh the unread count in the background */
  var badge = $('[data-unread-badge]');
  if (badge && window.fetch) {
    var refreshBadge = function () {
      if (document.hidden) { return; }
      fetch(badge.getAttribute('data-url'), { credentials: 'same-origin', headers: { 'Accept': 'application/json' } })
        .then(function (r) { return r.ok ? r.json() : null; })
        .then(function (data) {
          if (!data) { return; }
          badge.textContent = data.count;
          badge.classList.toggle('is-hidden', !data.count);
        })
        .catch(function () { /* offline or signed out: leave the badge as it is */ });
    };
    window.setInterval(refreshBadge, 30000);
    document.addEventListener('visibilitychange', refreshBadge);
  }

  /* Seat map: tick several seats, see the total, then hold them all in one step */
  var holdForm = $('#hold-form');
  if (holdForm) {
    var max = Number(holdForm.getAttribute('data-max')) || 8;
    var price = Number(holdForm.getAttribute('data-price')) || 0;
    var boxes = $$('input[name="seatId"]', holdForm);
    var label = $('[data-selection-label]', holdForm);
    var meta = $('[data-selection-meta]', holdForm);
    var holdBtn = $('[data-selection-hold]', holdForm);
    var clearBtn = $('[data-selection-clear]', holdForm);
    var idleMeta = meta ? meta.innerHTML : '';

    var money = function (n) { return n === 0 ? 'Free' : '$' + n.toFixed(2); };
    var refresh = function () {
      var picked = boxes.filter(function (b) { return b.checked; });
      var n = picked.length;
      if (!label || !holdBtn) { return; }
      label.classList.toggle('is-empty', n === 0);
      holdBtn.disabled = n === 0;
      if (clearBtn) { clearBtn.hidden = n === 0; }
      if (n === 0) {
        label.textContent = 'Select seats on the map';
        meta.innerHTML = idleMeta;
        holdBtn.textContent = 'Hold selected seats';
        return;
      }
      label.textContent = n + (n === 1 ? ' seat selected' : ' seats selected');
      meta.textContent = picked.map(function (b) { return b.getAttribute('data-label'); }).join(' · ') + '  ·  ' + money(price * n);
      holdBtn.textContent = n === 1 ? 'Hold 1 seat' : 'Hold ' + n + ' seats';
    };
    boxes.forEach(function (box) {
      box.addEventListener('change', function () {
        var count = boxes.filter(function (b) { return b.checked; }).length;
        if (count > max) {
          box.checked = false;
          if (meta) { meta.textContent = 'You can pick up to ' + max + ' seats at a time.'; }
          return;
        }
        refresh();
      });
    });
    if (clearBtn) {
      clearBtn.addEventListener('click', function () { boxes.forEach(function (b) { b.checked = false; }); refresh(); });
    }
    holdForm.addEventListener('submit', function () {
      if (holdBtn) { window.setTimeout(function () { holdBtn.classList.add('is-loading'); holdBtn.disabled = true; }, 0); }
    });
    refresh();
  }

  /* Hold countdown. The server decides whether a hold is still valid; this only shows the time left. */
  var timers = $$('[data-countdown]');
  if (timers.length) {
    var tick = function () {
      timers.forEach(function (el) {
        var left = Math.max(0, Math.floor((Number(el.getAttribute('data-countdown')) - Date.now()) / 1000));
        var m = Math.floor(left / 60);
        var s = left % 60;
        el.textContent = (m < 10 ? '0' : '') + m + ':' + (s < 10 ? '0' : '') + s;
        var box = el.closest('.timer');
        if (box) { box.classList.toggle('is-low', left <= 60); }
        if (left === 0) {
          $$('[data-active-only]').forEach(function (n) { n.hidden = true; });
          $$('[data-expired-only]').forEach(function (n) { n.hidden = false; n.classList.remove('is-hidden'); });
        }
      });
    };
    tick();
    window.setInterval(tick, 1000);
  }

  /* Seat generator: add or remove sections and compare the total with the session capacity */
  var generator = $('[data-seat-generator]');
  if (generator) {
    var list = $('[data-sections]', generator);
    var template = $('template[data-section-template]', generator);
    var capacity = Number(generator.getAttribute('data-capacity'));
    var check = $('[data-capacity-check]', generator);
    var submit = $('[data-generate-submit]', generator);

    var update = function () {
      var total = 0;
      $$('.section-row', list).forEach(function (row) {
        var rows = Number($('[name="rows"]', row).value) || 0;
        var per = Number($('[name="seatsPerRow"]', row).value) || 0;
        total += rows * per;
      });
      var ok = total === capacity;
      check.classList.toggle('ok', ok);
      check.classList.toggle('bad', !ok);
      var diff = capacity - total;
      var msg;
      if (ok) {
        msg = total + ' of ' + capacity + ' seats. This matches the session capacity.';
      } else if (diff > 0) {
        msg = total + ' of ' + capacity + ' seats. Add ' + diff + ' more.';
      } else {
        msg = total + ' of ' + capacity + ' seats. Remove ' + (-diff) + '.';
      }
      $('[data-capacity-text]', check).textContent = msg;
      submit.disabled = !ok;
      var removable = $$('.section-row', list).length > 1;
      $$('[data-remove-section]', list).forEach(function (b) { b.hidden = !removable; });
    };

    generator.addEventListener('input', update);
    $('[data-add-section]', generator).addEventListener('click', function () {
      var node = template.content.firstElementChild.cloneNode(true);
      var names = $$('[name="section"]', list).map(function (i) { return i.value; });
      var next = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ'.split('').filter(function (c) { return names.indexOf(c) === -1; })[0];
      $('[name="section"]', node).value = next || '';
      list.appendChild(node);
      update();
    });
    list.addEventListener('click', function (e) {
      var btn = e.target.closest('[data-remove-section]');
      if (btn) { btn.closest('.section-row').remove(); update(); }
    });
    update();
  }
})();

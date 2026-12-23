/* Demo Pay page scripts. The pages work without them; these only add convenience. */
(function () {
  'use strict';

  var $ = function (sel, root) { return (root || document).querySelector(sel); };
  var $$ = function (sel, root) { return Array.prototype.slice.call((root || document).querySelectorAll(sel)); };

  /* Checkout page */
  var checkout = $('[data-gw-checkout]');
  if (checkout) {
    var form = $('[data-gw-form]', checkout);
    var payBtn = $('[data-gw-pay]', checkout);

    // Format the card number in groups of four, and the expiry as MM / YY.
    var number = $('[data-card-number]', checkout);
    if (number) {
      number.addEventListener('input', function () {
        var digits = number.value.replace(/\D/g, '').slice(0, 19);
        number.value = digits.replace(/(.{4})/g, '$1 ').trim();
      });
    }
    var expiry = $('[data-card-expiry]', checkout);
    if (expiry) {
      expiry.addEventListener('input', function () {
        var digits = expiry.value.replace(/\D/g, '').slice(0, 4);
        expiry.value = digits.length > 2 ? digits.slice(0, 2) + ' / ' + digits.slice(2) : digits;
      });
    }
    var cvv = $('[data-card-cvv]', checkout);
    if (cvv) {
      cvv.addEventListener('input', function () { cvv.value = cvv.value.replace(/\D/g, '').slice(0, 4); });
    }

    // "Use test data" buttons.
    $$('[data-fill-upi]', checkout).forEach(function (btn) {
      btn.addEventListener('click', function () {
        form.elements.upiId.value = btn.getAttribute('data-fill-upi');
      });
    });
    $$('[data-fill-card]', checkout).forEach(function (btn) {
      btn.addEventListener('click', function () {
        var digits = btn.getAttribute('data-fill-card');
        form.elements.cardNumber.value = digits.replace(/(.{4})/g, '$1 ').trim();
        form.elements.cardExpiry.value = '12 / 39';
        form.elements.cardCvv.value = '123';
        form.elements.cardName.value = 'Test Customer';
      });
    });

    // Show how long the payment session has left. The server decides whether it is still valid.
    var timer = $('[data-gw-timer]', checkout);
    var expires = Number(checkout.getAttribute('data-expires'));
    var expiredBox = $('[data-gw-expired]', checkout);
    var tick = function () {
      var left = Math.max(0, Math.floor((expires - Date.now()) / 1000));
      var m = Math.floor(left / 60);
      var s = left % 60;
      if (timer) { timer.textContent = (m < 10 ? '0' : '') + m + ':' + (s < 10 ? '0' : '') + s; }
      if (left === 0) {
        if (payBtn) { payBtn.disabled = true; }
        if (expiredBox) { expiredBox.hidden = false; }
        window.clearInterval(handle);
      }
    };
    var handle = window.setInterval(tick, 1000);
    if (expires) { tick(); }

    // Keep inactive method panels disabled so shared field names (like testResult) never collide.
    var syncPanels = function () {
      $$('.gw-method', checkout).forEach(function (methodBox) {
        var radio = $('input[name="method"]', methodBox);
        var active = !!(radio && radio.checked);
        $$('.gw-panel input, .gw-panel select, .gw-panel textarea', methodBox).forEach(function (el) {
          el.disabled = !active;
        });
      });
    };
    $$('input[name="method"]', checkout).forEach(function (radio) {
      radio.addEventListener('change', syncPanels);
    });
    syncPanels();

    // One submit only.
    if (form) {
      form.addEventListener('submit', function () {
        window.setTimeout(function () { payBtn.disabled = true; payBtn.textContent = 'Processing…'; }, 0);
      });
    }
  }

  /* Result page: show "processing" for a moment, then the result, then go back to the shop. */
  var result = $('[data-gw-result]');
  if (result) {
    var back = $('[data-gw-return]', result);
    window.setTimeout(function () {
      result.classList.add('is-done');
      window.setTimeout(function () { if (back) { back.submit(); } }, 2200);
    }, 1500);
  }
})();

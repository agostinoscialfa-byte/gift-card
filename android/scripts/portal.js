(() => {
  const clean = value => String(value || '').replace(/[\s\u00a0]+/g, ' ').trim();

  function isIssuer() {
    return ['https://www.getmybalance.com', 'https://getmybalance.com'].includes(location.origin)
      && window.top === window;
  }

  function fill(number, code) {
    if (!isIssuer()) return 'missing';
    if (!/^\d{16}$/.test(number) || !/^\d{6}$/.test(code)) return 'invalid';
    const card = document.getElementById('PrintText');
    const security = document.getElementById('SecurityCode');
    const form = card?.form;
    const target = form && new URL(form.action, location.href);
    if (!form || security?.form !== form || form.method.toLowerCase() !== 'post' ||
        target.origin !== location.origin ||
        !form.querySelector('input[type="hidden"][name="__RequestVerificationToken"]')) {
      return 'missing';
    }
    const button = Array.from(form.querySelectorAll('button')).find(item =>
      /^(look up card|cerca (?:la )?carta|verifica (?:la )?carta)$/i.test(clean(item.textContent)));
    if (!button || !card.getClientRects().length || !security.getClientRects().length) return 'missing';
    card.value = number;
    security.value = code;
    for (const field of [card, security]) {
      field.dispatchEvent(new Event('input', {bubbles:true}));
      field.dispatchEvent(new Event('change', {bubbles:true}));
    }
    if (button.disabled) return 'manual';
    button.click();
    return 'submitted';
  }

  function euroAmount(text) {
    const numberPattern = '(?:\\d{1,3}(?:[., ]\\d{3})+|\\d+)[.,]\\d{2}';
    const patterns = [
      new RegExp('^(?:EUR|€)\\s*(' + numberPattern + ')$', 'i'),
      new RegExp('^(' + numberPattern + ')\\s*(?:EUR|€)$', 'i'),
    ];
    const match = patterns.map(pattern => pattern.exec(clean(text))).find(Boolean);
    if (!match) return '';
    const raw = match[1];
    const decimal = raw.length - 3;
    const whole = raw.slice(0, decimal).replace(/[., ]/g, '').replace(/^0+(?=\d)/, '');
    return whole + '.' + raw.slice(-2);
  }

  function readBalance() {
    if (!isIssuer()) return '';
    const marker = /^(?:(?:current |remaining |available )?balance|balance available|saldo(?: disponibile| residuo| attuale)?|credito residuo)(?:[ :]+|$)/i;
    const amounts = new Set();
    for (const node of document.querySelectorAll('dt, th, label, strong, p, span, h2, h3, div')) {
      if (!node.getClientRects().length) continue;
      const label = clean(node.innerText);
      if (label.length > 64) continue;
      const match = marker.exec(label);
      if (!match) continue;
      const suffix = clean(label.slice(match[0].length));
      const next = node.nextElementSibling;
      const sibling = !suffix && next?.getClientRects().length ? clean(next.innerText) : '';
      const amount = euroAmount(suffix || sibling);
      if (amount) amounts.add(amount);
    }
    return amounts.size === 1 ? [...amounts][0] : '';
  }
  return {fill, readBalance, euroAmount};
})()

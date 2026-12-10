(() => {
  'use strict';
  const form = document.getElementById('feedbackForm');
  if (!form) return;
  const key = form.elements.namedItem('access_key').value;
  if (!key) return;
  const message = document.getElementById('feedbackMessage');
  const button = document.getElementById('feedbackSubmit');
  const status = document.getElementById('feedbackStatus');
  let busy = false;
  button.disabled = false;
  // Load the captcha only after interaction with the feedback form.
  let captchaLoaded = false;
  form.addEventListener('focusin', () => {
    if (captchaLoaded) return;
    captchaLoaded = true;
    const script = document.createElement('script');
    script.src = 'https://web3forms.com/client/script.js';
    script.async = true;
    script.defer = true;
    script.onerror = () => { status.textContent = '迷惑送信防止の確認を読み込めませんでした。ページを再読み込みしてください。'; };
    document.head.appendChild(script);
  });
  form.addEventListener('submit', async event => {
    event.preventDefault();
    if (busy) return;
    if (!message.value.trim() || message.value.length > 3000) {
      message.setAttribute('aria-invalid', 'true');
      status.textContent = '本文を1〜3,000文字で入力してください。';
      message.focus();
      return;
    }
    message.removeAttribute('aria-invalid');
    const token = form.querySelector('[name="h-captcha-response"]')?.value;
    if (!token) {
      status.textContent = '迷惑送信防止の「私は人間です」を確認してください。表示されない場合は少し待つか、ページを再読み込みしてください。';
      return;
    }
    if (form.elements.namedItem('botcheck').checked) return;
    busy = true;
    button.disabled = true;
    button.textContent = '送信中…';
    message.readOnly = true;
    status.textContent = '送信しています。';
    const payload = {
      access_key: key,
      subject: form.elements.namedItem('subject').value,
      from_name: form.elements.namedItem('from_name').value,
      message: message.value.trim(),
      botcheck: false,
      'h-captcha-response': token
    };
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 20000);
    try {
      const response = await fetch('https://api.web3forms.com/submit', {
        method: 'POST', headers: {'Content-Type': 'application/json', Accept: 'application/json'},
        body: JSON.stringify(payload), signal: controller.signal, credentials: 'omit', referrerPolicy: 'no-referrer'
      });
      const result = await response.json();
      if (!response.ok || result.success !== true) {
        status.textContent = response.status === 429
          ? '現在、送信件数の上限に達しているか、送信が集中しています。時間をおいてお試しください。本文は残しています。'
          : '送信できませんでした。本文は残しています。時間をおいて再度お試しください。';
        return;
      }
      message.value = '';
      status.textContent = '送信を受け付けました。ご連絡ありがとうございます。';
    } catch (_) {
      status.textContent = '送信結果を確認できませんでした。本文は残しています。既に届いている場合もあるため、連続送信はお控えください。';
    } finally {
      clearTimeout(timer);
      if (window.hcaptcha) window.hcaptcha.reset();
      busy = false;
      message.readOnly = false;
      button.disabled = false;
      button.textContent = '送信';
    }
  });
})();

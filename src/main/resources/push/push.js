(() => {
  'use strict';
  const root = document.getElementById('school-push');
  if (!root) return;
  root.innerHTML = `<details><summary>🔔 学校IDを選んで更新通知を受け取る・解除する（無料） <a href="#push-technology" id="push-technology-link" aria-haspopup="dialog">このテクノロジーの説明詳細</a></summary>
    <p>メールアドレス不要。この端末・ブラウザーで登録した学校の公開情報が変更されたときに通知します。収集日時だけの更新は通知しません。</p>
    <p>iPhone・iPadは、共有メニューなどから「ホーム画面に追加」し、そのアイコンから開いて登録してください（iOS / iPadOS 16.4以降）。</p>
    <form id="push-form"><label for="push-school">学校ID・学校名を選択</label>
      <select id="push-school" disabled><option value="">読み込み中…</option></select>
      <button type="button" id="push-add" disabled>学校を追加</button>
      <ul id="push-selected" aria-label="通知する学校"></ul>
      <button id="push-save" disabled>選択した学校で通知を登録・保存</button>
      <button type="button" id="push-test" disabled>テスト通知を受け取る</button>
      <button type="button" id="push-clear" disabled>このブラウザーの通知を全て解除</button>
    </form>
    <p id="push-status" role="status" aria-live="polite">通知機能を確認しています…</p>
    <p class="push-privacy">保存するもの：通知の配信先・暗号化用の情報・選択した学校ID・登録管理用の識別子。メールアドレス、氏名、IPアドレスは、この通知機能では保存しません。配信にはブラウザー提供元の通知サービスを使用します。登録管理用の識別子はこのブラウザーに保存します。端末ごとに登録が必要です。180日間登録の保存操作がない場合は自動削除します。通知は端末の設定・接続状況により遅延や未達があります。無料運用の登録上限は全体で1,000ブラウザーです。</p>
  </details>
  <dialog id="push-technology" aria-labelledby="push-technology-title">
    <header class="push-technology-header"><h2 id="push-technology-title" tabindex="-1" autofocus>Webプッシュ通知の仕組み</h2><button type="button" id="push-technology-close">閉じる</button></header>
    <p><strong>Webプッシュ通知</strong>は、メールアドレスを登録せずに、WebサイトからスマホやPCの通知欄へお知らせを届ける技術です。</p>
    <p>この学校アプリでは、次の流れで動きます。</p>
    <ol>
      <li><strong>学校を登録する</strong><p>利用者が<strong>ID＝77</strong>などの学校を選び、ブラウザーで通知を許可します。ブラウザーは、その端末へ通知を届けるための「配信先」と「暗号化用の鍵」を発行します。</p></li>
      <li><strong>登録内容を保存する</strong><p>学校アプリが、選択した学校IDと通知先を、既存の<strong>Neonのデータベース</strong>に保存します。Renderが再起動しても登録は残ります。メールアドレスや氏名は保存しません。登録管理用の識別子は、このブラウザーに保存します。</p></li>
      <li><strong>公開情報の変更を検出する</strong><p><strong>Helidonアプリ</strong>が、前回の公開内容と今回の内容を比較します。ID＝77の試験日・募集人数・科目などが変わった場合、ID＝77を登録した利用者向けに通知を作ります。取得日時だけの変更や、まだ公開していない更新候補では通知しません。</p></li>
      <li><strong>暗号化して配信する</strong><p>通知を暗号化し、ChromeならGoogleなど、ブラウザー提供元のプッシュ配信サービスへ送ります。送信元の認証には<strong>VAPID</strong>という仕組みを使います。</p></li>
      <li><strong>端末で表示する</strong><p>ブラウザーのバックグラウンド処理である<strong>Service Worker</strong>が通知を受け取り、OSへ表示を依頼します。サイトを開いていないときにも受信でき、通知を押すと学校アプリが開きます。</p></li>
    </ol>
    <h3>ブラウザーとOS、両方の通知許可が必要です</h3>
    <p>Chromeが受信していても、macOSやWindows側でChromeの通知がオフになっていると、通知欄に表示されない場合があります。ブラウザー側とOS側の両方で通知を許可してください。集中モードなどの設定も表示に影響します。</p>
    <p>iPhone・iPadは、iOS / iPadOS 16.4以降でサイトを「ホーム画面に追加」し、そのアイコンから開いて登録します。端末・ブラウザーごとの登録が必要です。</p>
    <h3>費用と保存する情報</h3>
    <p><strong>追加のメール配信契約や独自ドメインは不要です。</strong>このアプリは既存のRender・Neonの無料構成を使い、無料運用の上限を全体で1,000ブラウザーに設定しています。既存の無料枠を超えた場合は、通知が利用できなくなることがあります。</p>
    <p>保存するのは通知先・暗号化用の情報・選択した学校ID・登録管理用の識別子などです。この通知機能ではメールアドレス・氏名・IPアドレスを保存しません。配信にはブラウザー提供元の通知サービスも関わるため、すべてのデータの取り扱いがなくなるわけではありません。</p>
    <p>最後の登録保存から180日で期限切れとなります。端末の接続状態や設定、Renderの休止によって、通知が遅れたり届かなかったりする場合があります。登録後は「テスト通知を受け取る」で受信をご確認ください。</p>
  </dialog>`;
  const technology = root.querySelector('#push-technology');
  root.querySelector('#push-technology-link').addEventListener('click', event => {
    event.preventDefault();
    event.stopPropagation();
    technology.showModal();
  });
  root.querySelector('#push-technology-close').addEventListener('click', () => technology.close());
  const form = root.querySelector('form'), select = root.querySelector('select');
  const add = root.querySelector('#push-add'), save = root.querySelector('#push-save'), clear = root.querySelector('#push-clear');
  const test = root.querySelector('#push-test');
  const status = root.querySelector('#push-status'), list = root.querySelector('ul');
  let selected = new Set(), saved = new Set(), schools = [], registration, publicKey, token, busy = false;
  function message(text) { status.textContent = text; }
  function controls(disabled) { busy = disabled; [select, add, save, clear, test].forEach(el => { el.disabled = disabled; }); list.querySelectorAll('button').forEach(el => { el.disabled = disabled; }); }
  function render() {
    list.replaceChildren();
    [...selected].sort((a,b) => a-b).forEach(id => {
      const school = schools.find(s => s.id === id), item = document.createElement('li');
      const label = document.createElement('span'); label.textContent = `ID=${id} ${school?.name || ''}（${school?.category || ''}） `;
      const button = document.createElement('button'); button.type = 'button'; button.textContent = '選択から外す';button.disabled = busy;
      button.addEventListener('click', () => { selected.delete(id); render();message('選択を変更しました。「登録・保存」を押すと反映されます。'); });
      item.append(label, button); list.append(item);
    });
    if (!selected.size) { const item=document.createElement('li'); item.textContent='選択された学校はありません。';list.append(item); }
  }
  async function api(method, body, path = '/api/push/subscription') {
    const response = await fetch(path, { method, credentials:'same-origin', cache:'no-store',
      headers:{ 'Authorization':`Bearer ${token}`, 'X-School-Push':'1', ...(body ? {'Content-Type':'application/json'} : {}) },
      ...(body ? {body:JSON.stringify(body)} : {}) });
    const result=await response.json();
    if (!response.ok) throw new Error(result.error || '登録処理に失敗しました。');
    return result;
  }
  function base64url(bytes) { return btoa(String.fromCharCode(...bytes)).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,''); }
  function keyBytes(value) { return Uint8Array.from(atob(value.replace(/-/g,'+').replace(/_/g,'/') + '='.repeat((4-value.length%4)%4)),c=>c.charCodeAt(0)); }
  add.addEventListener('click', () => {
    if (!select.value) return;
    selected.add(Number(select.value));render();message('学校を選択しました。「登録・保存」を押すと反映されます。');
  });
  form.addEventListener('submit', async event => {
    event.preventDefault();if (busy) return;
    if (!selected.size) { clear.click();return; }
    // Request permission directly from the user's click, before any asynchronous network work.
    const permission = Notification.permission === 'default' ? Notification.requestPermission() : Promise.resolve(Notification.permission);
    controls(true);
    try {
      if (await permission !== 'granted') throw new Error('通知が許可されていません。ブラウザー・端末の通知設定をご確認ください。');
      let subscription=await registration.pushManager.getSubscription();
      if (!subscription) subscription=await registration.pushManager.subscribe({ userVisibleOnly:true,applicationServerKey:keyBytes(publicKey) });
      const result=await api('POST',{ schoolIds:[...selected],subscription:subscription.toJSON() });
      saved=new Set(result.schoolIds);selected=new Set(saved);render();message(`登録済み：${saved.size}校。この端末に更新通知が届きます。`);
    } catch(error) { message(error.message); }
    finally { controls(false); }
  });
  test.addEventListener('click', async () => {
    controls(true);
    try { await api('POST', undefined, '/api/push/test'); message('テスト通知を配信待ちに登録しました。端末の通知欄をご確認ください。届かない場合は通知設定・集中モードもご確認ください。'); }
    catch(error) { message(error.message); }
    finally { controls(false); }
  });
  clear.addEventListener('click', async () => {
    if (busy) return;controls(true);
    try {
      await api('DELETE'); saved.clear();selected.clear();render();
      const subscription=await registration.pushManager.getSubscription();
      if (subscription) await subscription.unsubscribe();
      message('このブラウザーの登録を全て解除しました。新たな更新通知は配信されません。既に配信済みの通知は残る場合があります。');
    } catch(error) { message(error.message); }
    finally { controls(false); }
  });
  async function init() {
    if (!window.isSecureContext || !('serviceWorker' in navigator) || !('PushManager' in window) || !('Notification' in window)) {
      message('この環境ではWebプッシュを利用できません。iPhoneはホーム画面に追加してから開いてください。');return;
    }
    const ios = /iPad|iPhone|iPod/.test(navigator.userAgent) || navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1;
    if (ios && !matchMedia('(display-mode: standalone)').matches && !navigator.standalone) {
      message('iPhone・iPadは、まず「ホーム画面に追加」し、そのアイコンから開いてください。');return;
    }
    try {
      const storageKey='school-push-owner-v1';token=localStorage.getItem(storageKey);
      if (!/^[A-Za-z0-9_-]{43}$/.test(token || '')) { token=base64url(crypto.getRandomValues(new Uint8Array(32)));localStorage.setItem(storageKey,token); }
      const response=await fetch('/api/push/config',{cache:'no-store'}), config=await response.json();
      if (!response.ok) throw new Error(config.error || '通知機能を利用できません。');
      schools=config.schools;publicKey=config.publicKey;
      select.replaceChildren(new Option('学校を選んでください',''));
      schools.forEach(s => select.add(new Option(`ID=${s.id} ${s.name}（${s.category}）`,s.id)));
      registration=await navigator.serviceWorker.register('/school-push-sw.js',{scope:'/'});
      registration=await navigator.serviceWorker.ready;
      const result=await api('GET');saved=new Set(result.schoolIds);selected=new Set(saved);render();controls(false);
      const subscription=await registration.pushManager.getSubscription();
      message(saved.size ? (subscription && Notification.permission==='granted' ? `登録済み：${saved.size}校。変更後は「登録・保存」を押してください。` : '保存済みの学校がありますが、このブラウザーの通知は無効です。「登録・保存」で再登録してください。') : '学校を選んで追加し、「登録・保存」を押してください。');
    } catch(error) { message(`通知設定を読み込めませんでした。${error.message}`); }
  }
  render();init();
})();

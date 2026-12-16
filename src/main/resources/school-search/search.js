'use strict';

(() => {
  const form = document.querySelector('#school-search-form');
  if (!form) return;
  const status = document.querySelector('#school-search-status');
  const results = document.querySelector('#school-search-results');
  const button = form.querySelector('button');

  function append(parent, tag, text) {
    const node = document.createElement(tag);
    node.textContent = text;
    parent.append(node);
    return node;
  }

  function link(parent, text, href, external = false) {
    const url = new URL(href, location.origin);
    if (!['http:', 'https:'].includes(url.protocol)) return;
    const anchor = append(parent, 'a', text);
    anchor.href = url.href;
    if (external) {
      anchor.target = '_blank';
      anchor.rel = 'noopener noreferrer';
    }
  }

  function render(data) {
    const modes = {ai:'AIで候補の順番を調整しました。',fallback:'AIを利用できなかったため、掲載データから検索しました。'};
    status.textContent = `${data.year}年度入学向け。${data.criteria.length ? data.criteria.join(' ／ ') + '。' : ''}${data.candidates.length}件の候補。${modes[data.method] ?? ''}`;
    if (!data.candidates.length) {
      append(results, 'p', '掲載データから条件に合う入試情報を確認できませんでした。試験月・入試区分・英語資格など、条件を変えてお試しください。');
      return;
    }
    append(results, 'p', '同じ学校でも入試区分や回で条件が異なります。出願可否や日程は公式資料でご確認ください。');
    const list = append(results, 'ol', '');
    for (const candidate of data.candidates) {
      const item = append(list, 'li', '');
      const heading = append(item, 'h3', '');
      link(heading, candidate.name, `#school-${candidate.id}`);
      append(item, 'p', [candidate.category, candidate.verification].filter(Boolean).join(' ／ '));
      const evidence = append(item, 'ul', '');
      for (const fact of candidate.evidence) {
        const row = append(evidence, 'li', `${fact.label}　${fact.text} `);
        link(row, '公式資料', fact.source, true);
      }
      const links = append(item, 'p', '');
      if (candidate.official) link(links, '学校公式サイト', candidate.official, true);
      const map = new URL('https://www.google.com/maps/search/');
      map.search = new URLSearchParams({api:'1',query:candidate.name});
      link(links, 'Google Mapsで学校を探す', map.href, true);
    }
  }

  form.addEventListener('submit', async event => {
    event.preventDefault();
    const values = new FormData(form);
    button.disabled = true;
    results.replaceChildren();
    results.setAttribute('aria-busy', 'true');
    status.textContent = '条件に合う学校を探しています…';
    try {
      const response = await fetch('/ai/recommend-schools', {
        method:'POST', headers:{'Content-Type':'application/json'},
        body:JSON.stringify({question:values.get('question'),useAi:values.has('useAi')})
      });
      const data = await response.json();
      if (response.ok) render(data);
      else status.textContent = data.error ?? '検索できませんでした。';
    } catch {
      status.textContent = '検索できませんでした。時間をおいてお試しください。';
    } finally {
      results.removeAttribute('aria-busy');
      button.disabled = false;
    }
  });
})();

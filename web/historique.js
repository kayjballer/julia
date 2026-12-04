(function () {
  var css = document.createElement('style');
  css.textContent =
    '#hb{all:initial;position:fixed;top:15px;left:50%;transform:translateX(-50%);z-index:4;background:#16131f;color:#cfc9e8;border:1px solid #2b2540;border-radius:16px;padding:6px 14px;font:13px/1.2 system-ui,sans-serif;cursor:pointer}' +
    '#hp{position:fixed;inset:0;z-index:9999;background:#000;color:#e8e6f0;font:15px/1.45 system-ui,sans-serif;display:none;flex-direction:column;padding-top:env(safe-area-inset-top,0px)}' +
    '#hp.on{display:flex}' +
    '#hh{display:flex;align-items:center;gap:8px;padding:12px 14px;border-bottom:1px solid #1d1a2b}' +
    '#hh b{flex:1;font-weight:600;font-size:17px}' +
    '#hp button{all:initial;background:#241d44;color:#e8e6f0;border-radius:14px;padding:7px 13px;font:14px/1.2 system-ui,sans-serif;cursor:pointer}' +
    '#hp button.q{all:initial;background:none;color:#8b88a0;padding:7px 13px;font:14px/1.2 system-ui,sans-serif;cursor:pointer}' +
    '#hl{flex:1;overflow:auto;padding:4px 0 20px}' +
    '.hr{display:flex;align-items:center;padding:12px 14px;border-bottom:1px solid #14121c}' +
    '.hr.cur .t{color:#a899ff}' +
    '.hr .m{flex:1;min-width:0}' +
    '.hr .t{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}' +
    '.hr .d{color:#8b88a0;font-size:12px}' +
    '.hv{padding:14px;display:flex;flex-direction:column;gap:8px}' +
    '.hv div{max-width:85%;padding:8px 12px;border-radius:16px;white-space:pre-wrap;word-break:break-word}' +
    '.hv .user{align-self:flex-end;background:#2a2350}' +
    '.hv .assistant{align-self:flex-start;background:#14121c}' +
    '.hn{padding:14px;color:#8b88a0;font-size:14px}';
  document.head.appendChild(css);

  var b = document.createElement('button'); b.id = 'hb'; b.textContent = 'Discussions';
  var p = document.createElement('div'); p.id = 'hp';
  p.innerHTML = '<div id="hh"><b id="ht">Discussions</b><button id="hnew">Nouvelle</button><button class="q" id="hx">Fermer</button></div><div id="hl"></div>';
  document.body.appendChild(b); document.body.appendChild(p);
  var L = p.querySelector('#hl'), T = p.querySelector('#ht');

  function api(q) { return fetch('/api/hist' + (q || '')).then(function (r) { return r.json(); }); }
  function el(tag, cls, txt) { var e = document.createElement(tag); if (cls) e.className = cls; if (txt != null) e.textContent = txt; return e; }

  function liste(d) {
    T.textContent = 'Discussions'; L.innerHTML = '';
    if (!d.liste.length) { L.appendChild(el('div', 'hn', 'Aucune discussion pour le moment. Parle ou écris à Niko pour en commencer une.')); return; }
    d.liste.forEach(function (x) {
      var r = el('div', 'hr' + (x.id === d.cur ? ' cur' : ''));
      var m = el('div', 'm'); m.appendChild(el('div', 't', x.titre)); m.appendChild(el('div', 'd', x.date + ', ' + x.n + ' messages'));
      m.onclick = function () { api('?id=' + x.id).then(vue); };
      var s = el('button', 'q', 'Supprimer');
      s.onclick = function () { if (confirm('Supprimer cette discussion ?')) api('?del=' + x.id).then(function () { api().then(liste); }); };
      r.appendChild(m); r.appendChild(s); L.appendChild(r);
    });
  }
  function vue(d) {
    var cur = d.liste.filter(function (x) { return x.id === d.cur; })[0];
    T.textContent = cur ? cur.titre : 'Discussion'; L.innerHTML = '';
    var v = el('div', 'hv');
    d.messages.forEach(function (m) { v.appendChild(el('div', m.role, m.content)); });
    L.appendChild(v);
    L.appendChild(el('div', 'hn', 'Cette discussion est active : Niko s’en souvient. Ferme cet écran, puis écris ou parle pour la continuer.'));
    var back = el('button', 'q', 'Retour à la liste'); back.onclick = function () { api().then(liste); };
    L.appendChild(back);
  }
  b.onclick = function () { p.classList.add('on'); api().then(liste); };
  p.querySelector('#hx').onclick = function () { p.classList.remove('on'); };
  p.querySelector('#hnew').onclick = function () { api('?new=1').then(function () { p.classList.remove('on'); }); };
})();

// Idioma: escolhido antes de desenhar a página (este arquivo é carregado no <head>), pra não piscar.
(() => {
  let lang = null;
  try { lang = localStorage.getItem('wu-lang'); } catch (e) {}
  if (lang !== 'pt' && lang !== 'en') lang = (navigator.language || 'pt').toLowerCase().startsWith('pt') ? 'pt' : 'en';
  document.documentElement.dataset.lang = lang;
  document.documentElement.lang = lang === 'pt' ? 'pt-BR' : 'en';
})();

const REPO = 'pdrgl777/wonderutils';
// Usado se a API do GitHub não responder
const FALLBACK = { version: '1.1.0', url: 'https://github.com/' + REPO + '/releases/download/v1.1.0/WonderUtils-1.1.0.jar' };

document.addEventListener('DOMContentLoaded', () => {
  const sw = document.getElementById('langSwitch');
  const sync = () => sw && sw.setAttribute('aria-checked', String(document.documentElement.dataset.lang === 'en'));
  sync();
  if (sw) sw.addEventListener('click', () => {
    const next = document.documentElement.dataset.lang === 'pt' ? 'en' : 'pt';
    document.documentElement.dataset.lang = next;
    document.documentElement.lang = next === 'pt' ? 'pt-BR' : 'en';
    try { localStorage.setItem('wu-lang', next); } catch (e) {}
    sync();
  });

  // Página de baixar: o botão aponta direto pro .jar do último release
  const install = document.getElementById('install');
  if (!install) return;
  const show = (r) => {
    install.href = r.url;
    document.querySelectorAll('.ver').forEach((el) => { el.textContent = r.version; });
  };
  show(FALLBACK);
  fetch('https://api.github.com/repos/' + REPO + '/releases/latest', { headers: { Accept: 'application/vnd.github+json' } })
    .then((res) => (res.ok ? res.json() : null))
    .then((rel) => {
      if (!rel) return;
      const jar = (rel.assets || []).find((a) => /\.jar$/i.test(a.name));
      if (jar) show({ version: rel.tag_name.replace(/^v/i, ''), url: jar.browser_download_url });
    })
    .catch(() => {});
});

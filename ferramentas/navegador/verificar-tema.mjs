/**
 * VERIFICAÇÃO DO TEMA CLARO/ESCURO E DO MENU CENTRAL NO NAVEGADOR REAL — KRONOS.
 *
 * PROPÓSITO DE NEGÓCIO: quem escolhe o tema claro precisa ler o painel inteiro com a mesma facilidade
 * do escuro, e os botões do topo precisam ficar no meio da tela. O teste do Gradle lê os arquivos;
 * este roteiro mede o que o Chromium desenha.
 *
 * INVARIANTES DO DOMÍNIO:
 *  - contraste WCAG AA (axe) em todos os painéis e em todas as páginas de erro, nos dois temas;
 *  - a página abre no tema lembrado antes de existir `<body>`; valor desconhecido abre no escuro;
 *  - o botão troca o tema, diz se está ligado (`aria-pressed`) e a escolha sobrevive à recarga;
 *  - no toque, a dica do botão não fica aberta por cima da página;
 *  - os botões do topo ficam juntos, no centro da tela (no canto, só a troca de cores), e nada rola para o lado, de 320 a 2560 px, também com o
 *    aviso "rodando" à vista;
 *  - Telemetria, Ajuda e Sobre abrem a tela deles sem trocar de área, pelo mouse e pelo teclado; no celular saem da barra;
 *  - só um botão do topo fica aceso por vez;
 *  - cada detector é calibrado com um defeito e com um caso legítimo: sem isso, sai 2.
 *
 * COMPORTAMENTO EM CASO DE FALHA: sai 0 (passou), 1 (reprovou) ou 2 (não verificou).
 *
 * USO: node verificar-tema.mjs [http://127.0.0.1:18099] [--disco]
 * --disco serve a árvore de trabalho e usa o servidor só para a API.
 */
import { chromium } from 'playwright';
import { readFileSync, existsSync, readdirSync } from 'node:fs';
import { dirname, extname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const AQUI = dirname(fileURLToPath(import.meta.url));
const BASE = (process.argv.slice(2).find((a) => a.startsWith('http')) || 'http://127.0.0.1:18099').replace(/\/$/, '');
const DISCO = process.argv.includes('--disco');
const AXE = readFileSync(join(AQUI, 'node_modules', 'axe-core', 'axe.min.js'), 'utf8');
const ESTATICO = join(AQUI, '..', '..', 'src', 'main', 'resources', 'static');
const TIPOS = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml',
  '.woff2': 'font/woff2', '.png': 'image/png', '.webp': 'image/webp', '.ico': 'image/x-icon' };
const LARGURAS = [320, 360, 390, 640, 641, 768, 900, 992, 993, 1024, 1100, 1101, 1200, 1366, 1920, 2560];
const TEMAS = ['escuro', 'claro'];

const ok = [];
const falhas = [];
const confere = (c, d) => (c ? ok : falhas).push(d);
const naoVerificou = (motivo) => { console.log('NAO VERIFICOU:', motivo); process.exit(2); };

let browser;
try { browser = await chromium.launch(); } catch (e) { naoVerificou('o Chromium não abriu — ' + e.message.split('\n')[0]); }
try {
  const r = await fetch(BASE + '/api/status');
  if (!r.ok) { throw new Error('HTTP ' + r.status); }
} catch (e) { await browser.close(); naoVerificou('servidor fora — ' + e.message); }

/** Página com a rede de fora bloqueada; `tema` é o que o navegador já lembrava (null = primeira visita). */
async function abrir({ caminho = '/', largura = 1366, toque = false, tema = null } = {}) {
  const ctx = await browser.newContext({ locale: 'pt-BR', viewport: { width: largura, height: 900 }, hasTouch: toque, isMobile: toque, reducedMotion: 'reduce' });
  await ctx.addInitScript((t) => {
    try {
      localStorage.setItem('kronos.idioma.interface', 'pt-BR');
      if (t && !sessionStorage.getItem('semeado')) { localStorage.setItem('kronos.tema', t); sessionStorage.setItem('semeado', '1'); }
    } catch { /* sem armazenamento */ }
    new MutationObserver((_, o) => {
      if (document.body) { window.__temaAntesDoCorpo = document.documentElement.dataset.tema || 'nenhum'; o.disconnect(); }
    }).observe(document, { childList: true, subtree: true });
  }, tema);
  await ctx.route('**/*', (route) => {
    const url = new URL(route.request().url());
    if (url.origin !== BASE) { return route.abort(); }
    if (DISCO && !url.pathname.startsWith('/api/')) {
      const arq = join(ESTATICO, decodeURIComponent(url.pathname === '/' ? '/index.html' : url.pathname));
      if (existsSync(arq) && extname(arq)) { return route.fulfill({ status: 200, contentType: TIPOS[extname(arq)] || 'application/octet-stream', body: readFileSync(arq) }); }
    }
    return route.continue();
  });
  const page = await ctx.newPage();
  const erros = [];
  page.on('pageerror', (e) => erros.push(e.message));
  await page.goto(BASE + caminho, { waitUntil: 'load' });
  await page.waitForTimeout(700);
  return { ctx, page, erros };
}
const temaDa = (page) => page.evaluate(() => document.documentElement.dataset.tema);
const contraste = (page) => page.evaluate(async () => {
  const r = await window.axe.run(document, { runOnly: ['color-contrast'] });
  return r.violations.flatMap((v) => v.nodes.map((n) => `${n.target.join(' ')} — ${(n.any[0] && n.any[0].message || '').replace(/^Element has /, '').slice(0, 130)}`));
});

/* ---------- calibração do detector de contraste ---------- */
{
  const { ctx, page } = await abrir();
  await page.evaluate(AXE);
  const sonda = (cor) => page.evaluate((c) => {
    document.body.innerHTML = `<main style="background:#ffffff"><p id="sonda" style="color:${c};background:#ffffff;font-size:16px">texto de sonda</p></main>`;
  }, cor);
  await sonda('#c8c8c8');
  const doente = (await contraste(page)).some((x) => x.includes('#sonda'));
  await sonda('#595959');
  const sao = !(await contraste(page)).some((x) => x.includes('#sonda'));
  await ctx.close();
  if (!doente || !sao) { await browser.close(); naoVerificou(`o detector de contraste não discrimina (doente=${doente}, são=${sao})`); }
}

/* ---------- abertura, troca e memória ---------- */
{
  const primeira = await abrir();
  confere(await temaDa(primeira.page) === 'escuro', 'primeira visita abre no escuro');
  const botao = primeira.page.locator('[data-trocar-tema]').first();
  confere(await botao.getAttribute('aria-pressed') === 'true', 'botão diz "Tema escuro" ligado');
  await botao.click();
  confere(await temaDa(primeira.page) === 'claro' && await botao.getAttribute('aria-pressed') === 'false', 'o clique troca para o claro e o botão acompanha');
  await primeira.page.reload({ waitUntil: 'load' });
  confere(await primeira.page.evaluate(() => window.__temaAntesDoCorpo) === 'claro', 'recarga: o claro entra antes do <body> (sem piscar)');
  await primeira.page.goto(BASE + '/errors/404.html', { waitUntil: 'load' });
  confere(await temaDa(primeira.page) === 'claro', 'a página de erro abre no mesmo tema');
  confere(primeira.erros.length === 0, `troca de tema sem erro de JavaScript ${primeira.erros.join(' | ')}`);
  await primeira.ctx.close();
  const invalido = await abrir({ tema: '"><script>' });
  confere(await temaDa(invalido.page) === 'escuro', 'valor desconhecido no navegador abre no escuro');
  await invalido.ctx.close();
  const toque = await abrir({ largura: 390, toque: true });
  await toque.page.locator('[data-trocar-tema]').first().tap();
  await toque.page.waitForTimeout(500);
  const aberta = await toque.page.evaluate(() => [...document.querySelectorAll('.barra-topo .dica__texto')].filter((d) => {
    const cs = getComputedStyle(d);
    return cs.visibility !== 'hidden' && cs.display !== 'none' && Number(cs.opacity) > 0.05;
  }).length);
  confere(await temaDa(toque.page) === 'claro' && aberta === 0, `toque: troca o tema e a dica não fica aberta (abertas: ${aberta})`);
  await toque.ctx.close();
}

/* ---------- menu das áreas no meio da tela ---------- */
const desvio = (page) => page.evaluate(() => {
  const b = [...document.querySelectorAll('.barra-topo button:not(.barra-movel-menu):not(.botao-tema)')].map((x) => x.getBoundingClientRect()).filter((x) => x.width);
  const vaos = b.slice(1).map((x, i) => x.left - b[i].right);
  const canto = document.querySelector('.botao-tema').getBoundingClientRect().left - Math.max(...b.map((x) => x.right));
  const largura = document.documentElement.clientWidth;
  return { d: Math.abs((Math.min(...b.map((x) => x.left)) + Math.max(...b.map((x) => x.right))) / 2 - largura / 2),
    rola: document.documentElement.scrollWidth - largura, n: b.length, canto,
    juntos: vaos.every((v) => v >= 0 && v <= 8) };
});
await Promise.all(LARGURAS.map(async (largura) => {
  const { ctx, page } = await abrir({ largura });
  for (const area of ['inicio', 'animes', 'leitura']) {
    await page.click(`[data-abrir-area="${area}"]`);
    await page.waitForTimeout(200);
    const m = await desvio(page);
    confere(m.d <= 1.5 && m.rola <= 0, `${largura}px ${area}: botões no centro (desvio ${m.d.toFixed(1)}px, sobra lateral ${m.rola}px)`);
    await page.evaluate(() => { document.getElementById('area-animes-rodando').hidden = false; });
    const r = await desvio(page);
    confere(r.d <= 1.5 && r.rola <= 0, `${largura}px ${area} com trabalho rodando: botões no centro (desvio ${r.d.toFixed(1)}px, sobra lateral ${r.rola}px)`);
    await page.evaluate(() => { document.getElementById('area-animes-rodando').hidden = true; });
    const quantos = largura <= 640 ? 3 : 6;
    confere(m.n === quantos && m.juntos && r.juntos && m.canto >= 0 && r.canto >= 0, `${largura}px ${area}: ${quantos} botões juntos, sem encostar na troca de cores (${m.n}, canto ${r.canto.toFixed(0)}px)`);
    for (const tela of ['telemetria', 'documentacao', 'sobre']) {
      const atalho = page.locator(`[data-tela-do-topo="${tela}"]`);
      if (largura <= 640) {
        confere(!(await atalho.isVisible()), `${largura}px ${area}: ${tela} fora da barra no celular`);
        continue;
      }
      await atalho.focus();
      await page.keyboard.press(tela === 'sobre' ? 'Space' : 'Enter');
      const aberta = await page.evaluate(() => ({ painel: document.querySelector('.panel.active')?.id, area: document.body.dataset.area,
        marcados: [...document.querySelectorAll('.seletor-area [aria-current="page"], .seletor-area [aria-pressed="true"]')].map((x) => x.dataset.telaDoTopo || x.dataset.abrirArea).join() }));
      confere(aberta.painel === `panel-${tela}` && aberta.area === area && aberta.marcados === tela,
        `${largura}px ${area}: ${tela} abre pelo topo sem trocar de área (${JSON.stringify(aberta)})`);
    }
    await page.click(`[data-abrir-area="${area}"]`);
    const acesos = await page.evaluate(() => [...document.querySelectorAll('.seletor-area [aria-current], .seletor-area [aria-pressed="true"]')].map((x) => x.dataset.telaDoTopo || x.dataset.abrirArea).join());
    confere(acesos === area, `${largura}px ${area}: voltar à área acende só o botão dela (${acesos})`);
  }
  if (largura === 1366) {
    await page.addStyleTag({ content: '.seletor-area{justify-self:start!important;margin-left:0!important;transform:translateX(-80px)}' });
    if ((await desvio(page)).d <= 1.5) { await browser.close(); naoVerificou('a medida do centro não acusou o menu deslocado'); }
  }
  await ctx.close();
}));

/* ---------- contraste em todos os painéis e páginas de erro, nos dois temas ---------- */
const paginas = readdirSync(join(ESTATICO, 'errors')).filter((f) => f.endsWith('.html') && f !== 'error.html');
await Promise.all(TEMAS.flatMap((tema) => [
  ...[1366, 390].map(async (largura) => {
    const { ctx, page, erros } = await abrir({ largura, tema });
    await page.evaluate(AXE);
    const alvos = await page.evaluate(() => [...document.querySelectorAll('.nav-item[data-target]')].filter((b) => b.id !== 'btn-menu-sair').map((b) => b.dataset.target));
    if (alvos.length < 20) { await browser.close(); naoVerificou(`só ${alvos.length} painéis encontrados`); }
    const vistos = new Set();
    for (const alvo of [null, ...alvos]) {
      if (alvo) { await page.evaluate((a) => document.querySelector(`.nav-item[data-target="${a}"]`).click(), alvo); }
      await page.waitForTimeout(450);
      const novos = (await contraste(page)).filter((x) => !vistos.has(x));
      novos.forEach((x) => vistos.add(x));
      confere(novos.length === 0, `contraste ${tema} ${largura}px ${alvo || 'home'}${novos.length ? ':\n      ' + novos.slice(0, 8).join('\n      ') + (novos.length > 8 ? `\n      … e mais ${novos.length - 8}` : '') : ''}`);
    }
    confere(erros.length === 0, `${tema} ${largura}px: sem erro de JavaScript ${[...new Set(erros)].join(' | ')}`);
    await ctx.close();
  }),
  (async () => {
    const { ctx, page } = await abrir({ caminho: '/errors/404.html', tema });
    for (const pagina of paginas) {
      await page.goto(`${BASE}/errors/${pagina}`, { waitUntil: 'load' });
      await page.waitForTimeout(150);
      await page.evaluate(AXE);
      const achados = await contraste(page);
      confere(achados.length === 0, `contraste ${tema} erro ${pagina}${achados.length ? ': ' + achados.slice(0, 4).join(' | ') : ''}`);
    }
    await ctx.close();
  })(),
]));

await browser.close();
console.log(`TEMA E MENU CENTRAL (${BASE}${DISCO ? ', árvore de trabalho' : ''}): ${ok.length} ok, ${falhas.length} falhas`);
falhas.forEach((f) => console.log('  [X] ' + f));
process.exit(falhas.length ? 1 : 0);

/**
 * VERIFICAÇÃO DOS MENUS EM TODA LARGURA DE TELA — KRONOS.
 *
 * PROPÓSITO DE NEGÓCIO: nenhum menu pode sumir, ser cortado ou ficar coberto, do celular de 320 px ao
 * monitor de 2560 px, e cada tela só pode mostrar o menu que é dela: Telemetria, Ajuda e Sobre não têm
 * menu lateral de Animes nem de Mangás e Novels. Este roteiro confere isso num Chromium de verdade.
 *
 * INVARIANTES DO DOMÍNIO:
 *  - mede todas as telas do menu, mais a home, em 17 larguras, com os dois lados de cada ponto de quebra;
 *  - barra do topo: os seis botões e a troca de cores inteiros na janela, sem nada por cima e sem texto cortado;
 *  - home, Telemetria, Ajuda e Sobre: nenhum item do menu lateral à vista, nem o botão Menu, e o Sair no cabeçalho;
 *  - nas áreas: menu lateral à vista ou, até 992 px, o botão Menu; a gaveta aberta não cobre a barra do topo e
 *    todo item dela é alcançado, sem corte;
 *  - controle de qualquer tela: dentro da janela e sem corte, salvo dentro de uma caixa que rola de lado;
 *  - o estouro é medido pela posição de cada controle: o `overflow-x: hidden` do <body> esconde o estouro
 *    de quem só olha a largura rolável;
 *  - em 1920 e 2560 px, bloco principal de tela não fica numa coluna central com sobra dos dois lados;
 *  - cada detector é calibrado com um defeito plantado e com a tela sem ele; se não discriminar, sai 2.
 *
 * COMPORTAMENTO EM CASO DE FALHA: sai 0 (passou), 1 (reprovou) ou 2 (não verificou: Chromium não abriu,
 * servidor fora ou detector que não discrimina).
 *
 * USO (na pasta ferramentas/navegador, com o KRONOS no ar):
 *   node verificar-menus.mjs [http://127.0.0.1:8099] [--disco] [--fotos=<pasta>]
 * --disco: serve HTML/CSS/JS de src/main/resources/static e usa o servidor só para a API. A prova de
 * entrega é SEM --disco. --fotos: grava uma captura por tela do topo e por gaveta, em cinco larguras.
 */
import { chromium } from 'playwright';
import { readFileSync, existsSync, mkdirSync } from 'node:fs';
import { dirname, extname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const AQUI = dirname(fileURLToPath(import.meta.url));
const ESTATICO = join(AQUI, '..', '..', 'src', 'main', 'resources', 'static');
const BASE = (process.argv.slice(2).find((a) => a.startsWith('http')) || 'http://127.0.0.1:8099').replace(/\/$/, '');
const DISCO = process.argv.includes('--disco');
const FOTOS = (process.argv.find((a) => a.startsWith('--fotos=')) || '').slice(8);
const LARGURAS = [320, 360, 390, 480, 640, 641, 768, 900, 992, 993, 1100, 1101, 1280, 1366, 1536, 1920, 2560];
const LARGURAS_DE_FOTO = [320, 768, 1024, 1366, 1920];
const GAVETA_ATE = 992;
const TELAS_SEM_MENU = ['inicio', 'telemetria', 'documentacao', 'sobre'];
const EXTERNO = /(^|\.)(google\.com|googleapis\.com|gstatic\.com|translate\.goog|shields\.io|github\.com|githubusercontent\.com)$/;
const TIPOS = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml',
  '.woff2': 'font/woff2', '.png': 'image/png', '.webp': 'image/webp', '.ico': 'image/x-icon' };

const falhas = new Map();
let conferencias = 0;
const anotar = (defeito, largura) => falhas.set(defeito, [...(falhas.get(defeito) || []), largura]);
const sair = async (codigo, texto) => { console.log(texto); await browser?.close(); process.exit(codigo); };

let browser;
try {
  browser = await chromium.launch();
  const r = await fetch(BASE + '/api/status');
  if (!r.ok) { throw new Error('HTTP ' + r.status); }
} catch (e) {
  await sair(2, 'NAO VERIFICOU: Chromium ou servidor fora — ' + e.message.split('\n')[0]);
}

/** Abre o painel em pt-BR, na área pedida, com tudo de fora bloqueado. */
async function abrir(largura, area) {
  const ctx = await browser.newContext({ locale: 'pt-BR', viewport: { width: largura, height: 800 }, reducedMotion: 'reduce' });
  await ctx.addInitScript((a) => { localStorage.setItem('kronos.idioma.interface', 'pt-BR'); localStorage.setItem('kronos.area', a); }, area);
  await ctx.route('**/*', (route) => {
    const url = new URL(route.request().url());
    if (EXTERNO.test(url.hostname)) { return route.abort(); }
    if (DISCO && url.origin === BASE && !url.pathname.startsWith('/api/')) {
      const arq = join(ESTATICO, decodeURIComponent(url.pathname === '/' ? '/index.html' : url.pathname));
      if (existsSync(arq)) { return route.fulfill({ status: 200, contentType: TIPOS[extname(arq)] || 'application/octet-stream', body: readFileSync(arq) }); }
    }
    return route.continue();
  });
  const page = await ctx.newPage();
  await page.goto(BASE + '/', { waitUntil: 'load' });
  await page.waitForTimeout(900);
  // os detectores ficam na página, para a calibração e a medição usarem exatamente os mesmos
  await page.evaluate(() => {
    const visivel = (el) => {
      const b = el.getBoundingClientRect();
      return el.checkVisibility({ visibilityProperty: true, opacityProperty: true }) && b.width > 1 && b.height > 1;
    };
    const nome = (el) => `${el.tagName.toLowerCase()}${el.id ? '#' + el.id : ''}${el.classList[0] ? '.' + el.classList[0] : ''} "${(el.getAttribute('aria-label') || el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 28)}"`;
    /** Fora da janela ou cortado por um ancestral que esconde o excesso. Caixa que rola de lado é alcançável. */
    const cortado = (el) => {
      const b = el.getBoundingClientRect();
      for (let p = el.parentElement; p && p !== document.body; p = p.parentElement) {
        const cs = getComputedStyle(p);
        if (/(auto|scroll)/.test(cs.overflowX)) { return null; }
        if (/(hidden|clip)/.test(cs.overflowX)) {
          const c = p.getBoundingClientRect();
          if (b.left < c.left - 1 || b.right > c.right + 1) { return 'cortado de lado por ' + nome(p); }
        }
        if (cs.position === 'fixed') { break; }
      }
      const vw = document.documentElement.clientWidth;
      return b.left < -1 || b.right > vw + 1 ? `fora da janela (${Math.round(b.left)} a ${Math.round(b.right)} de ${vw})` : null;
    };
    /** Algo por cima do meio do controle. Só vale para o que está dentro da altura da janela. */
    const coberto = (el) => {
      const b = el.getBoundingClientRect();
      const em = document.elementFromPoint((b.left + b.right) / 2, (b.top + b.bottom) / 2);
      return em && (el.contains(em) || em.contains(el)) ? null : 'coberto por ' + (em ? nome(em) : 'nada clicável');
    };
    const textoCortado = (el) => (el.scrollWidth > el.clientWidth + 1 ? 'texto maior que o botão' : null);
    const CONTROLES = 'button, a[href], input:not([type=hidden]), select, textarea, summary, [role=button], [role=tab]';
    window.medir = {
      topo: () => {
        const itens = [...document.querySelectorAll('.barra-topo .seletor-area-botao, .barra-topo .botao-tema')];
        const out = itens.length === 7 ? [] : [`barra do topo com ${itens.length} botões, e não 7`];
        for (const el of itens) {
          const mal = visivel(el) ? (cortado(el) || textoCortado(el) || coberto(el)) : 'escondido';
          if (mal) { out.push(`topo: ${nome(el)} ${mal}`); }
        }
        return out;
      },
      lateral: () => [...document.querySelectorAll('.sidebar, .sidebar .nav-item, #btn-menu-movel')].filter(visivel).map(nome),
      sairNoCabecalho: () => [...document.querySelectorAll('.main-header button')].some((b) => visivel(b) && /Sair/.test(b.textContent)),
      menuAlcancavel: () => visivel(document.querySelector('.sidebar')) || visivel(document.querySelector('#btn-menu-movel')),
      controles: () => {
        const raizes = [document.querySelector('.main-header'), document.querySelector('.panel.active'), document.querySelector('.app-footer')].filter(Boolean);
        return raizes.flatMap((r) => [...r.querySelectorAll(CONTROLES)]).filter(visivel)
          .map((el) => [el, cortado(el)]).filter(([, mal]) => mal).map(([el, mal]) => `${nome(el)} ${mal}`);
      },
      gaveta: async () => {
        const out = [];
        for (const el of document.querySelectorAll('.sidebar button, .sidebar h2, .sidebar .status-indicator')) {
          if (!visivel(el)) { continue; }
          el.scrollIntoView({ block: 'center' });
          await new Promise(requestAnimationFrame);
          const mal = cortado(el) || coberto(el);
          if (mal) { out.push(`menu lateral: ${nome(el)} ${mal}`); }
        }
        document.querySelector('.sidebar').scrollTop = 0;
        return out;
      },
      /** Bloco grande com mais de 4% de sobra dos dois lados do painel. Texto corrido não conta. */
      coluna: () => {
        const painel = document.querySelector('.panel.active');
        const p = painel.getBoundingClientRect();
        const jan = document.documentElement.clientWidth;
        const out = p.width < document.querySelector('.main-content').getBoundingClientRect().width * 0.9 ? [`painel com ${Math.round(p.width)} de ${jan} px`] : [];
        for (const el of painel.querySelectorAll(':scope > *, :scope > * > *, :scope > * > * > *')) {
          const b = el.getBoundingClientRect();
          const pai = el.parentElement.getBoundingClientRect();
          if (!visivel(el) || b.height < 40 || el.matches('p, span, i, button, a, svg, img, h1, h2, h3, h4, label, .material-symbols-outlined')) { continue; }
          const cs = getComputedStyle(el.parentElement);
          const cheio = pai.width - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);
          const irmaoDoLado = [...el.parentElement.children].some((i) => { const c = i.getBoundingClientRect(); return i !== el && c.width && c.top < b.bottom - 1 && c.bottom > b.top + 1; });
          const sobraEsq = b.left - pai.left - parseFloat(cs.paddingLeft);
          const sobraDir = pai.right - parseFloat(cs.paddingRight) - b.right;
          if (!irmaoDoLado && cheio > p.width * 0.6 && sobraEsq > cheio * 0.04 && sobraDir > cheio * 0.04) { out.push(`${nome(el)} no meio, com sobra de ${Math.round(sobraEsq)} e ${Math.round(sobraDir)} px`); }
          if (!irmaoDoLado && cheio > p.width * 0.9 && sobraEsq <= 2 && sobraDir > cheio * 0.25 && getComputedStyle(el).maxWidth !== 'none') { out.push(`${nome(el)} limitado por max-width, com sobra de ${Math.round(sobraDir)} px à direita`); }
        }
        return out;
      },
    };
  });
  return { ctx, page };
}

const mostrar = async (page, alvo) => {
  await page.evaluate((a) => document.querySelector(`.nav-item[data-target="${a}"]`).click(), alvo);
  await page.waitForTimeout(alvo === 'telemetria' || alvo === 'documentacao' ? 250 : 60);
};

/* ---------- calibração: cada detector acusa o defeito plantado e se cala sem ele ---------- */
{
  const { ctx, page } = await abrir(1920, 'animes');
  await mostrar(page, 'traducao');
  const casos = [
    ['topo', '.seletor-area-botao:nth-child(4){display:none!important}', /Telemetria.*escondido/],
    ['topo', '.sidebar{position:fixed!important;top:0!important;left:0!important;width:70%!important;z-index:960!important;height:100vh!important}', /Início.*coberto/],
    ['topo', '.seletor-area-botao{width:2rem!important;min-width:0!important;overflow:hidden!important;white-space:nowrap}', /texto maior/],
    ['controles', '.panel.active button{position:relative;left:3000px}', /fora da janela/],
    ['controles', '.panel.active form{overflow:hidden!important;width:5rem!important}.panel.active form input{width:40rem!important}', /cortado de lado/],
    ['gaveta', '.sidebar .nav-item{width:200%!important}', /cortado de lado|fora da janela/],
    ['coluna', '.panel.active > *{max-width:40rem;margin-inline:auto!important}', /no meio/],
  ];
  for (const [detector, css, esperado] of casos) {
    const antes = (await page.evaluate((d) => window.medir[d](), detector)).filter((x) => esperado.test(x));
    const estilo = await page.addStyleTag({ content: css });
    const doente = (await page.evaluate((d) => window.medir[d](), detector)).filter((x) => esperado.test(x));
    await estilo.evaluate((e) => e.remove());
    if (antes.length || !doente.length) {
      await sair(2, `NAO VERIFICOU: o detector "${detector}" não discrimina ${esperado} (sem defeito: ${antes.length}, com defeito: ${doente.length}) ${antes[0] || ''}`);
    }
  }
  const lateral = await page.evaluate(() => window.medir.lateral().length);
  if (!lateral) { await sair(2, 'NAO VERIFICOU: o detector do menu lateral não o enxerga numa tela de Animes'); }
  console.log(`calibrado: ${casos.length + 1} casos`);
  await ctx.close();
}

/* ---------- medição ---------- */
if (FOTOS) { mkdirSync(FOTOS, { recursive: true }); }
async function medirLargura(largura) {
  for (const area of ['animes', 'leitura']) {
    const { ctx, page } = await abrir(largura, area);
    const telas = await page.evaluate((a) => [...document.querySelectorAll('.nav-item[data-target]')]
      .filter((i) => i.id !== 'btn-menu-sair')
      .map((i) => [i.dataset.target, i.closest('.nav-menu [data-area]')?.dataset.area || 'comum'])
      .filter(([, doItem]) => doItem === a || doItem === 'comum').map(([t]) => t), area);
    const comOrigem = area === 'animes' ? [...telas, 'inicio'] : telas;
    for (const tela of comOrigem) {
      // entra sempre pela área, para a tela do topo ser vista como quem vem dela
      if (TELAS_SEM_MENU.includes(tela)) { await mostrar(page, telas[0]); }
      await mostrar(page, tela);
      conferencias++;
      const onde = `[${tela}${TELAS_SEM_MENU.includes(tela) ? ' vindo de ' + area : ''}]`;
      const r = await page.evaluate(() => ({ topo: window.medir.topo(), lateral: window.medir.lateral(), sair: window.medir.sairNoCabecalho(),
        menu: window.medir.menuAlcancavel(), controles: window.medir.controles(), coluna: window.medir.coluna() }));
      r.topo.forEach((d) => anotar(d, largura));
      r.controles.forEach((d) => anotar(`${onde} ${d}`.replace(/\(.*?\)/, ''), largura));
      if (largura >= 1920) { r.coluna.forEach((d) => anotar(`${onde} ${d}`.replace(/\d+ (e|px|de)/g, 'N $1'), largura)); }
      if (TELAS_SEM_MENU.includes(tela)) {
        if (r.lateral.length) { anotar(`${onde} mostra menu lateral de outra área (${r.lateral.length} itens)`.replace(/\d+ itens/, 'itens'), largura); }
        if (!r.sair) { anotar(`${onde} sem o botão Sair no cabeçalho`, largura); }
      } else if (!r.menu) { anotar(`${onde} sem menu lateral nem botão Menu`, largura); }
      if (FOTOS && LARGURAS_DE_FOTO.includes(largura) && (TELAS_SEM_MENU.includes(tela) || tela === telas[0])) {
        await page.screenshot({ path: join(FOTOS, `${tela}-${area}-${largura}.png`) });
      }
    }
    await mostrar(page, telas[0]);
    await page.evaluate(() => document.querySelectorAll('.nav-group').forEach((g) => g.classList.remove('fechado')));
    if (largura <= GAVETA_ATE) {
      await page.evaluate(() => document.querySelector('#btn-menu-movel').click());
      await page.waitForTimeout(150);
      (await page.evaluate(() => window.medir.topo())).forEach((d) => anotar(`[gaveta aberta] ${d}`, largura));
      if (FOTOS && LARGURAS_DE_FOTO.includes(largura)) { await page.screenshot({ path: join(FOTOS, `gaveta-${area}-${largura}.png`) }); }
    }
    (await page.evaluate(() => window.medir.gaveta())).forEach((d) => anotar(d, largura));
    await ctx.close();
  }
}
const fila = [...LARGURAS];
await Promise.all(Array.from({ length: 4 }, async () => { while (fila.length) { await medirLargura(fila.shift()); } }));

console.log(`${conferencias} telas conferidas em ${LARGURAS.length} larguras (${DISCO ? 'arquivos do disco' : 'o que o servidor entrega'})`);
for (const [defeito, onde] of falhas) { console.log(`  REPROVOU ${defeito} — em ${[...new Set(onde)].sort((a, b) => a - b).join(', ')} px`); }
await sair(falhas.size ? 1 : 0, falhas.size ? `REPROVOU: ${falhas.size} defeito(s)` : 'PASSOU: nenhum menu escondido, cortado, coberto ou de outra área');

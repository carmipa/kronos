/**
 * VERIFICAÇÃO DO QUADRO "FALAS SEM TRADUÇÃO" (2.3) NO NAVEGADOR REAL — KRONOS.
 *
 * PROPÓSITO DE NEGÓCIO: é a tela em que a pessoa escreve o que o modelo não traduziu. Este roteiro prova num Chromium de verdade
 * que ela mostra a legenda como texto, manda ao servidor só o que a pessoa viu e decidiu, não perde o que foi escrito quando
 * algo falha e diz o que fazer em cada desfecho.
 *
 * INVARIANTES DO DOMÍNIO:
 *  - não precisa do KRONOS no ar: os arquivos da tela vêm do disco e as rotas são respondidas aqui, com as formas que os
 *    controladores devolvem; nada do acervo é tocado;
 *  - cada cenário abre uma página nova e confere os pedidos que saíram, não só o que aparece;
 *  - largura de 320 a 2560 px, dicas, ícones e axe WCAG 2.2 AA com a lista montada.
 *
 * COMPORTAMENTO EM CASO DE FALHA: sai 0 (passou), 1 (reprovou) ou 2 (não verificou: o Chromium não abriu).
 *
 * USO (nesta pasta, depois de npm ci e npx playwright install chromium):
 *   node verificar-falas-sem-traducao.mjs [pasta dos arquivos da tela]
 */
import { chromium } from 'playwright';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, extname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const AQUI = dirname(fileURLToPath(import.meta.url));
const ESTATICO = process.argv[2] || join(AQUI, '..', '..', 'src', 'main', 'resources', 'static');
const BASE = 'http://kronos.teste';
const FALAS = '/api/corrigir-cache/pendentes';
const LEGENDA = '/api/traduzir/publicar-do-cache';
const TIPOS = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml',
  '.woff2': 'font/woff2', '.png': 'image/png', '.webp': 'image/webp', '.ico': 'image/x-icon' };
const ler = (arquivo) => readFileSync(join(AQUI, arquivo), 'utf8');

let browser;
try {
  browser = await chromium.launch();
} catch (e) {
  console.log('NAO VERIFICOU: o Chromium não abriu —', e.message.split('\n')[0]);
  process.exit(2);
}

/* ---------- o servidor de mentira ---------- */
const fala = (indice, ingles, mais = {}) => ({ indices: [indice], original: ingles, ingles, trechos: [ingles], preenchidos: [],
  naLegenda: null, horario: '00:01:02', motivo: 'a resposta repetiu o inglês', antes: 'Antes.', depois: 'Depois.', ...mais });
const episodio = (nome, falas) => ({ cache: `Obra/${nome}.cache.json`, obra: 'Obra', episodio: nome, versao: `${nome}-v1`, falas });
const lista = (episodios, completos = [], falhas = []) => ({ caches: 26, episodios, completos, falhas });
const guardadas = (faltam, versao = 'nova') => ({ escritas: 1, emIngles: 0, faltam, versao, recusas: [] });
const gerada = (mais = {}) => ({ situacao: 'GERADA', legenda: 'E:\\Obra\\ep_PT-BR.ass', faltam: 0, comOutroTexto: 0, avisos: [], ...mais });
const recusa = (codigo, mensagem) => ({ codigo, corpo: { mensagem } });

/**
 * PROPÓSITO DE NEGÓCIO: abre a tela 2.3 com as respostas do cenário e anota cada pedido do quadro.
 * INVARIANTES DO DOMÍNIO: cada rota responde na ordem dada, e repete a última; nada sai para a rede.
 * COMPORTAMENTO EM CASO DE FALHA: resposta 'queda' derruba a conexão, como um servidor que parou.
 */
async function abrir({ listas = [], guardar = [], gerar = [], largura = 1366, espera = 0 }) {
  const ctx = await browser.newContext({ locale: 'pt-BR', viewport: { width: largura, height: 900 }, reducedMotion: 'reduce' });
  await ctx.addInitScript(() => { try { localStorage.setItem('kronos.idioma.interface', 'pt-BR'); } catch { /* sem armazenamento */ } });
  const pedidos = [];
  const filas = { listas: [...listas], guardar: [...guardar], gerar: [...gerar] };
  const proxima = (fila) => (fila.length > 1 ? fila.shift() : fila[0]);
  await ctx.route('**/*', async (rota) => {
    const pedido = rota.request();
    const url = new URL(pedido.url());
    if (url.origin !== BASE) { return rota.abort(); }
    if (url.pathname === FALAS || url.pathname === LEGENDA) {
      const post = pedido.method() === 'POST';
      pedidos.push(post ? { rota: url.pathname, corpo: pedido.postDataJSON() } : { rota: url.pathname, busca: url.search });
      const resposta = proxima(url.pathname === LEGENDA ? filas.gerar : post ? filas.guardar : filas.listas)
        || recusa(500, 'pedido que o cenário não esperava');
      if (espera) { await new Promise((ok) => setTimeout(ok, espera)); }
      if (resposta === 'queda') { return rota.abort(); }
      const gravados = resposta.recusas && (resposta.recusas.length ? [] : pedido.postDataJSON().falas
        .map((f) => (f.manterEmIngles ? f.original : f.trechos.join('|'))));
      return rota.fulfill({ status: resposta.codigo || 200, json: resposta.corpo || { ...resposta, gravados } });
    }
    if (url.pathname.startsWith('/api/')) { return rota.fulfill({ status: 404, json: { mensagem: 'fora do cenário' } }); }
    const arquivo = join(ESTATICO, decodeURIComponent(url.pathname === '/' ? '/index.html' : url.pathname));
    return existsSync(arquivo) ? rota.fulfill({ contentType: TIPOS[extname(arquivo)] || 'application/octet-stream', body: readFileSync(arquivo) })
      : rota.fulfill({ status: 404, body: '' });
  });
  const page = await ctx.newPage();
  const erros = [];
  page.on('pageerror', (e) => erros.push(e.message));
  await page.goto(BASE + '/', { waitUntil: 'load' });
  await page.evaluate(() => document.querySelector('.nav-item[data-target="correcao"]').click());
  await page.locator('#quadro-falas').waitFor({ state: 'visible' });
  return { ctx, page, pedidos, erros };
}

const parado = (page) => page.waitForFunction(() => !document.querySelector('#quadro-falas [aria-disabled]'));
const clicar = async (page, botao) => { await page.click(`#btn-falas-${botao}`); await parado(page); };
/** O que a pessoa lê em cada elemento: sem o nome do ícone nem o texto da dica. */
const textos = (page, seletor) => page.locator(seletor).evaluateAll((elementos) => elementos.map((elemento) => {
  const copia = elemento.cloneNode(true);
  copia.querySelectorAll('.material-symbols-outlined, .dica').forEach((n) => n.remove());
  return copia.textContent.trim();
}));
const situacao = async (page) => (await textos(page, '#falas-situacao'))[0];
const resultado = (page) => textos(page, '#falas-resultado p');
const campos = (page) => page.locator('#falas-lista textarea');
/** O título de cada episódio, só dentro da lista: a página tem outros `summary`, de outras telas. */
const titulos = (page) => page.locator('#falas-lista summary');

/* ---------- cenários ---------- */
const cenarios = [];
const cenario = (nome, corpo) => cenarios.push([nome, corpo]);
const igual = (obtido, esperado, oQue) => {
  const [a, b] = [JSON.stringify(obtido), JSON.stringify(esperado)];
  if (a !== b) { throw new Error(`${oQue}: veio ${a}, era para ser ${b}`); }
};
const tem = (texto, pedaco, oQue) => {
  if (!String(texto).includes(pedaco)) { throw new Error(`${oQue}: falta "${pedaco}" em "${String(texto).slice(0, 400)}"`); }
};

cenario('mostra o que falta, com o texto da legenda como texto', async (fim) => {
  const { page, pedidos } = await fim(abrir({ listas: [lista([
    episodio('ep1', [fala(3, 'Say <b>hi</b>', { indices: [3, 9, 12], horario: null, motivo: null }), fala(5, 'Title', { trechos: [] })]),
    episodio('ep2', [fala(7, 'Red blue', { trechos: ['Red', 'blue'] })])
  ], [episodio('ep3', []), episodio('ep4', [])], ['Obra/x.cache.json: arquivo truncado'])] }));
  igual(await page.locator('#btn-falas-guardar').isVisible(), false, 'botão de guardar antes da lista');
  await page.fill('#correcao-entrada', 'D:\\copia & outra');
  await clicar(page, 'mostrar');
  igual(pedidos, [{ rota: FALAS, busca: '?entrada=D%3A%5Ccopia+%26+outra&contextoId=' }], 'pedido da lista');
  igual(await situacao(page), '3 falas sem tradução em 2 episódios. Outros 2 episódios estão completos e só falta gerar a legenda.', 'situação');
  igual(await resultado(page), ['Não consegui abrir Obra/x.cache.json: arquivo truncado. Os outros estão na lista.'], 'arquivo que não abriu');
  const primeira = page.locator('.falas-fala').first();
  igual(await primeira.locator('dd').allTextContents(),
    ['horário não registrado', 'Antes.', 'Say <b>hi</b>', 'Depois.', 'motivo não registrado'], 'contexto da fala');
  igual(await primeira.locator('dd[lang=en]').getAttribute('translate'), 'no', 'inglês fora do tradutor da página');
  tem(await primeira.textContent(), 'Aparece 3 vezes neste episódio; a tradução vale para todas.', 'fala repetida');
  const letras = page.locator('.falas-fala').nth(1);
  igual(await letras.locator('textarea').count(), 0, 'texto letra a letra sem campo');
  tem(await letras.textContent(), 'Texto montado letra a letra', 'texto letra a letra');
  const trechos = page.locator('.falas-fala').nth(2);
  igual(await trechos.locator('textarea').count(), 2, 'um campo por trecho');
  tem(await trechos.textContent(), 'Trecho 2 de 2: blue', 'rótulo do trecho');
  igual(await page.locator('#falas-completos li').allTextContents(), ['Obra: ep3', 'Obra: ep4'], 'episódios completos');
});

cenario('sem nada faltando, diz quantos caches conferiu', async (fim) => {
  const { page } = await fim(abrir({ listas: [lista([])] }));
  await clicar(page, 'mostrar');
  igual(await situacao(page), 'Nenhuma fala sem tradução: 26 caches conferidos.', 'situação');
  igual(await page.locator('#btn-falas-guardar').isVisible() || await page.locator('#btn-falas-gerar').isVisible(), false, 'botões sem o que fazer');
});

cenario('sem cache nenhum para conferir, manda olhar a obra e a pasta', async (fim) => {
  const { page } = await fim(abrir({ listas: [{ caches: 0, episodios: [], completos: [], falhas: [] }] }));
  await clicar(page, 'mostrar');
  igual(await situacao(page), 'Não encontrei cache para conferir. Veja a obra e a pasta escolhidas no alto da tela.', 'situação');
});

cenario('guarda o que foi escrito e só gera a final quando não falta mais nada', async (fim) => {
  const { page, pedidos } = await fim(abrir({ listas: [lista([episodio('ep1', [fala(3, 'One'), fala(5, 'Two')])])],
    guardar: [guardadas(1, 'ep1-v2'), guardadas(0, 'ep1-v3')], gerar: [gerada({ comOutroTexto: 1, avisos: ['Confira a legenda.'] })] }));
  await clicar(page, 'mostrar');
  await page.fill('#correcao-entrada', 'C:\\outra pasta');
  await campos(page).nth(0).fill('Um\nsó');
  await clicar(page, 'guardar');
  igual(pedidos.slice(1), [{ rota: FALAS, corpo: { entrada: '', cache: 'Obra/ep1.cache.json', versao: 'ep1-v1',
    falas: [{ indices: [3], original: 'One', trechos: ['Um\nsó'], manterEmIngles: false }] } }], 'primeiro pedido, sem gerar');
  igual(await resultado(page), ['Obra: ep1: 1 fala guardada. Ainda falta 1, e a legenda final não foi gerada.'], 'falta uma');
  igual(await campos(page).nth(0).evaluate((c) => c.readOnly), true, 'fala guardada não fica aberta');
  igual(await page.locator('.falas-conta').textContent(), '1 fala', 'conta do episódio');
  await page.locator('.falas-fala').nth(1).locator('input[type=checkbox]').check();
  igual(await campos(page).nth(1).isDisabled(), true, 'manter em inglês fecha o campo');
  await clicar(page, 'guardar');
  igual(pedidos.slice(2), [{ rota: FALAS, corpo: { entrada: '', cache: 'Obra/ep1.cache.json', versao: 'ep1-v2',
    falas: [{ indices: [5], original: 'Two', trechos: [''], manterEmIngles: true }] } },
  { rota: LEGENDA, corpo: { entrada: '', cache: 'Obra/ep1.cache.json' } }], 'segundo pedido, com a versão nova, e a legenda');
  igual(await resultado(page), ['Obra: ep1: 1 fala guardada.',
    'Obra: ep1: legenda final gerada em E:\\Obra\\ep_PT-BR.ass. A parcial, se havia uma, continua na pasta.',
    'Obra: ep1: 1 fala ficou com o texto que você mudou direto na legenda, e não com o que está guardado no cache.',
    'Confira a legenda.'], 'desfecho');
});

cenario('corrige a fala que acabou de guardar, e a final sai de novo', async (fim) => {
  const { page, pedidos } = await fim(abrir({ listas: [lista([episodio('ep1', [fala(3, 'One'), fala(5, 'Two')])])],
    guardar: [guardadas(1, 'v2'), guardadas(1, 'v3'), guardadas(0, 'v4'), guardadas(0, 'v5')], gerar: [gerada()] }));
  const falas = page.locator('.falas-fala');
  const aberta = (posicao) => page.evaluate((i) => [...document.querySelectorAll('.falas-fala')[i].querySelectorAll('textarea, input')]
    .map((c) => `${c.readOnly || c.disabled ? 'fechado' : 'aberto'}${document.activeElement === c ? ' com foco' : ''}`), posicao);
  const doServidor = (quantos) => pedidos.slice(-quantos).map((p) => (p.corpo.falas ? [p.corpo.versao, ...p.corpo.falas] : p.rota));
  await clicar(page, 'mostrar');
  await campos(page).nth(0).fill('Via');
  await clicar(page, 'guardar');
  igual(await page.getByRole('button', { name: /^Corrigir/ }).count(), 1, 'só a fala guardada tem o botão');
  igual(await page.locator('.falas-fala-guardada').count(), 1, 'aparência de fala guardada');
  await falas.nth(0).getByRole('button', { name: 'Corrigir: One' }).focus();
  await page.keyboard.press('Enter');
  igual(await aberta(0), ['aberto com foco', 'aberto'], 'fala reaberta');
  igual(await page.locator('.falas-guardada, .falas-fala-guardada').count(), 0, 'a marca sai');
  await campos(page).nth(0).fill('Vai');
  await clicar(page, 'guardar');
  igual(doServidor(1), [['v2', { indices: [3], original: 'One', trechos: ['Vai'], manterEmIngles: false, guardado: 'Via' }]], 'correção');
  igual(await aberta(0), ['fechado', 'fechado'], 'fala guardada de novo');

  await falas.nth(1).locator('input').check();
  await clicar(page, 'guardar');
  await falas.nth(1).getByRole('button', { name: 'Corrigir: Two' }).click();
  igual(await aberta(1), ['fechado', 'aberto com foco'], 'a que ficou em inglês reabre na caixa');
  await falas.nth(1).locator('input').uncheck();
  await campos(page).nth(1).fill('Dois');
  await clicar(page, 'guardar');
  igual(doServidor(2), [['v4', { indices: [5], original: 'Two', trechos: ['Dois'], manterEmIngles: false, guardado: 'Two' }], LEGENDA],
    'correção depois da final');
  igual((await resultado(page))[0], 'Obra: ep1: 1 fala guardada.', 'desfecho');
});

cenario('a correção por guardar não some quando a lista é mostrada de novo', async (fim) => {
  const { page, pedidos } = await fim(abrir({ listas: [lista([episodio('ep1', [fala(3, 'One'), fala(5, 'Two'), fala(6, 'Six')])]), lista([episodio('ep1', [fala(6, 'Six')])])],
    guardar: [guardadas(1), { escritas: 0, emIngles: 0, faltam: 1, versao: 'nova', recusas: [{ indice: 3, mensagem: 'Faltou escrever a tradução.' }] }] }));
  const pergunta = () => page.evaluate(() => !window.dispatchEvent(new Event('beforeunload', { cancelable: true })));
  await clicar(page, 'mostrar');
  await campos(page).nth(0).fill('Via');
  await campos(page).nth(1).fill('Dois');
  await clicar(page, 'guardar');
  await page.getByRole('button', { name: 'Corrigir: One' }).click();
  await page.getByRole('button', { name: 'Corrigir: Two' }).click();
  igual(await pergunta(), false, 'pergunta com a fala só reaberta');
  await campos(page).nth(0).fill('');
  await clicar(page, 'guardar');
  igual(pedidos.at(-1).corpo.falas.map((f) => [f.trechos[0], f.guardado]), [['', 'Via'], ['Dois', 'Dois']], 'a reaberta vai mesmo em branco');
  igual(await page.locator('.falas-problema:visible').allTextContents(), ['Faltou escrever a tradução.'], 'recusa na fala');
  await campos(page).nth(0).fill('Vai');
  igual(await pergunta(), true, 'pergunta com a correção escrita');
  await clicar(page, 'mostrar');
  igual(await resultado(page), ['Obra: ep1: a fala "One" já foi guardada e não volta para a lista. O texto que estava no campo era: Vai'], 'aviso');
});

cenario('sem nada escrito, não manda nada', async (fim) => {
  const { page, pedidos } = await fim(abrir({ listas: [lista([episodio('ep1', [fala(3, 'One')])])] }));
  await clicar(page, 'mostrar');
  await campos(page).first().fill('  \n ');
  await clicar(page, 'guardar');
  igual(pedidos.length, 1, 'pedidos');
  igual(await resultado(page), ['Escreva ao menos uma tradução ou marque Manter em inglês.'], 'aviso');
});

cenario('o campo vem com o texto da legenda, e a pessoa só confirma', async (fim) => {
  const { page, pedidos } = await fim(abrir({ listas: [lista([episodio('ep1', [
    fala(3, 'One', { preenchidos: ['Um'], naLegenda: 'Um' }), fala(5, 'Two', { trechos: ['Two', 'x'], naLegenda: 'Dois' })])])],
  guardar: [guardadas(1)] }));
  await clicar(page, 'mostrar');
  igual(await campos(page).first().inputValue(), 'Um', 'campo preenchido');
  tem(await page.locator('.falas-fala').first().textContent(), 'O campo já vem com o texto que está na legenda. Confira e guarde.', 'aviso do campo');
  tem(await page.locator('.falas-fala').nth(1).textContent(), 'Na legendaDois', 'texto da legenda que não cabe nos trechos');
  await clicar(page, 'guardar');
  igual(pedidos[1].corpo.falas.map((f) => f.trechos), [['Um']], 'só a fala preenchida');
});

cenario('com muitas falas, cada episódio abre no clique, e o que não foi visto não é guardado', async (fim) => {
  const muitas = (nome) => episodio(nome, Array.from({ length: 16 }, (_, i) => fala(i, `Line ${i}`, i ? {} : { preenchidos: ['Linha'], naLegenda: 'Linha' })));
  const { page, pedidos } = await fim(abrir({ listas: [lista([muitas('ep1'), muitas('ep2')])], guardar: [guardadas(15)] }));
  await clicar(page, 'mostrar');
  igual(await campos(page).count(), 0, 'campos com tudo recolhido');
  await titulos(page).nth(1).click();
  await campos(page).first().waitFor();
  igual(await campos(page).count(), 16, 'campos do episódio aberto');
  await titulos(page).nth(1).click();
  await titulos(page).nth(1).click();
  igual(await campos(page).count(), 16, 'abrir de novo não monta outra vez');
  await clicar(page, 'guardar');
  igual(pedidos.slice(1).map((p) => p.corpo.cache), ['Obra/ep2.cache.json'], 'só o episódio aberto');
});

cenario('com o KRONOS ocupado, para no primeiro e nada se perde', async (fim) => {
  const { page, pedidos } = await fim(abrir({ listas: [lista([episodio('ep1', [fala(3, 'One')]), episodio('ep2', [fala(3, 'Two')])])],
    guardar: [recusa(409, 'Outra operação do KRONOS está rodando.')] }));
  await clicar(page, 'mostrar');
  await campos(page).nth(0).fill('Um');
  await campos(page).nth(1).fill('Dois');
  await clicar(page, 'guardar');
  igual(pedidos.length, 2, 'pedidos');
  igual(await resultado(page), ['Obra: ep1: Outra operação do KRONOS está rodando.'], 'aviso');
  igual([await campos(page).nth(0).inputValue(), await campos(page).nth(0).evaluate((c) => c.readOnly)], ['Um', false], 'campo');
});

cenario('episódio que mudou não impede os outros, e o texto volta na lista nova', async (fim) => {
  const dois = () => lista([episodio('ep1', [fala(3, 'One'), fala(4, 'Other', { preenchidos: ['Outra'], naLegenda: 'Outra' })]),
    ...Array.from({ length: 30 }, (_, i) => episodio(`x${i}`, [fala(3, 'Two')]))]);
  const { page, pedidos } = await fim(abrir({ listas: [dois()], guardar: [recusa(412, 'o cache mudou.'), guardadas(1)] }));
  await clicar(page, 'mostrar');
  await titulos(page).nth(0).click();
  await titulos(page).nth(1).click();
  await campos(page).nth(2).waitFor();
  await campos(page).nth(0).fill('Um');
  await campos(page).nth(1).fill('');
  await campos(page).nth(2).fill('Dois');
  await clicar(page, 'guardar');
  igual(pedidos.length, 3, 'os dois episódios foram mandados');
  igual((await resultado(page))[0], 'Obra: ep1: o cache mudou.', 'aviso');
  await clicar(page, 'mostrar');
  igual(await campos(page).count(), 2, 'só o episódio com texto por guardar volta aberto');
  igual([await campos(page).nth(0).inputValue(), await campos(page).nth(1).inputValue()], ['Um', ''], 'textos que voltaram');
});

cenario('o texto por guardar é da pasta dele, e o navegador pergunta antes de fechar a página', async (fim) => {
  const { page } = await fim(abrir({ listas: [lista([episodio('ep1', [fala(3, 'One'), fala(5, 'Two', { preenchidos: ['Dois\nsó'], naLegenda: 'Dois\nsó' })])])],
    guardar: [guardadas(0)], gerar: [gerada()] }));
  const pergunta = () => page.evaluate(() => !window.dispatchEvent(new Event('beforeunload', { cancelable: true })));
  const naPasta = async (pasta) => { await page.fill('#correcao-entrada', pasta); await clicar(page, 'mostrar'); };
  await naPasta('');
  igual(await pergunta(), false, 'pergunta sem nada escrito');
  await campos(page).first().fill('Um');
  await naPasta('C:\\outra');
  igual([await campos(page).first().inputValue(), await pergunta()], ['', true], 'na outra pasta');
  await naPasta('');
  igual(await campos(page).first().inputValue(), 'Um', 'de volta à pasta');
  await campos(page).first().fill('');
  igual(await pergunta(), false, 'pergunta depois de apagar');
  const caixa = page.locator('#falas-lista input[type=checkbox]').first();
  await caixa.check();
  const [dialogo] = await Promise.all([page.waitForEvent('dialog'), page.close({ runBeforeUnload: true })]);
  igual(dialogo.type(), 'beforeunload', 'pergunta do navegador');
  await dialogo.dismiss();
  await naPasta('');
  igual([await caixa.isChecked(), await campos(page).first().isDisabled()], [true, true], 'caixa marcada volta marcada');
  await clicar(page, 'guardar');
  igual(await pergunta(), false, 'pergunta depois de guardar');
});

cenario('fala recusada mostra o problema nela, recebe o foco e nada é dado como guardado', async (fim) => {
  const { page } = await fim(abrir({ listas: [lista([episodio('ep1', [fala(3, 'One'), fala(5, 'Two')])])],
    guardar: [{ escritas: 0, emIngles: 0, faltam: 2, versao: 'ep1-v1', recusas: [{ indice: 5, mensagem: 'Há um trecho em branco.' }] }, guardadas(0)],
    gerar: [gerada()] }));
  await clicar(page, 'mostrar');
  await campos(page).nth(0).fill('Um');
  await campos(page).nth(1).fill('Dois');
  await clicar(page, 'guardar');
  igual(await resultado(page), ['Obra: ep1: nada foi guardado. Acerte 1 fala marcada e guarde de novo.'], 'aviso');
  igual(await page.locator('.falas-problema:visible').allTextContents(), ['Há um trecho em branco.'], 'problema na fala');
  igual(await campos(page).nth(1).evaluate((c) => document.activeElement === c), true, 'foco no campo a acertar');
  igual(await page.locator('.falas-guardada').count(), 0, 'nenhuma fala dada como guardada');
  await clicar(page, 'guardar');
  igual(await page.locator('.falas-problema:visible').count(), 0, 'o problema some quando a fala é aceita');
  igual(await page.locator('.falas-guardada').count(), 2, 'falas guardadas');
});

cenario('servidor que cai vira uma frase, e os botões voltam', async (fim) => {
  const { page } = await fim(abrir({ listas: [lista([episodio('ep1', [fala(3, 'One')])]), 'queda'], guardar: ['queda'] }));
  await clicar(page, 'mostrar');
  await campos(page).first().fill('Um');
  await clicar(page, 'guardar');
  tem((await resultado(page))[0], 'O que você escreveu continua na tela.', 'aviso ao guardar');
  igual(await campos(page).first().inputValue(), 'Um', 'campo');
  await clicar(page, 'mostrar');
  tem((await resultado(page))[0], 'O KRONOS não respondeu', 'aviso ao mostrar');
  igual([await situacao(page), await campos(page).count()], ['', 1], 'a lista de antes continua, e não fica "Procurando"');
});

cenario('recusa da lista aparece e deixa a lista de antes', async (fim) => {
  const { page } = await fim(abrir({ listas: [lista([episodio('ep1', [fala(3, 'One')])]), recusa(400, 'Pasta de cache não encontrada: x')] }));
  await clicar(page, 'mostrar');
  await clicar(page, 'mostrar');
  igual(await resultado(page), ['Pasta de cache não encontrada: x'], 'aviso');
  igual(await campos(page).count(), 1, 'lista');
});

cenario('cada situação em que a final não sai diz o que fazer', async (fim) => {
  const antesDa21 = 'Se você já corrigiu esta obra à mão, marque antes essas correções (página Solução de problemas): sem a marca, a 2.1 pode trocá-las.';
  const nomes = ['a', 'b', 'c', 'd', 'e', 'f'];
  const { page, pedidos } = await fim(abrir({ listas: [lista([], nomes.map((nome) => episodio(nome, [])))], gerar: [
    { situacao: 'SEM_COPIA', legenda: null, faltam: 0, comOutroTexto: 0, avisos: [] },
    { situacao: 'LEGENDA_FORA', legenda: 'E:\\Obra\\c_PT-BR.ass', faltam: 0, comOutroTexto: 0, avisos: [] },
    { situacao: 'NAO_CORRESPONDE', legenda: null, faltam: 0, comOutroTexto: 0, avisos: [] },
    { situacao: 'FALTAM_FALAS', legenda: null, faltam: 2, comOutroTexto: 0, avisos: [] },
    gerada(), recusa(500, 'Não consegui gerar a legenda final, e a que já existia ficou no lugar: disco cheio')] }));
  await clicar(page, 'mostrar');
  igual(await situacao(page), 'Nenhuma fala sem tradução: 26 caches conferidos. 6 episódios estão completos e só falta gerar a legenda.', 'situação');
  await clicar(page, 'gerar');
  igual(pedidos.length, 7, 'um pedido por episódio');
  igual(await resultado(page), [
    `Obra: a: as falas estão guardadas. O KRONOS não tem cópia da última legenda publicada; rode a 2.1 uma vez para gerar a final. ${antesDa21}`,
    'Obra: b: as falas estão guardadas, mas a última legenda não está mais em E:\\Obra\\c_PT-BR.ass. Ligue o disco, ou devolva o arquivo, e clique em Gerar a legenda final.',
    `Obra: c: a última legenda publicada não corresponde a este cache. Rode a 2.1 para gerar a final. ${antesDa21}`,
    'Obra: d: ainda falta tradução no cache. Clique em Mostrar para ver a lista de agora.',
    'Obra: e: legenda final gerada em E:\\Obra\\ep_PT-BR.ass. A parcial, se havia uma, continua na pasta.',
    'Obra: f: as falas estão guardadas. Não consegui gerar a legenda final, e a que já existia ficou no lugar: disco cheio'], 'frases');
  igual(await page.locator('#falas-completos li').allTextContents(), ['Obra: a', 'Obra: b', 'Obra: c', 'Obra: f'], 'quem continua na lista');
});

cenario('gerar com o KRONOS ocupado para no primeiro', async (fim) => {
  const { page, pedidos } = await fim(abrir({ listas: [lista([], [episodio('a', []), episodio('b', [])])], gerar: [recusa(409, 'Ocupado.')] }));
  await clicar(page, 'mostrar');
  await clicar(page, 'gerar');
  igual(pedidos.length, 2, 'pedidos');
  igual(await page.locator('#falas-completos li').count(), 2, 'os dois continuam na lista');
});

cenario('clique duplo manda um pedido só, e o foco fica no botão', async (fim) => {
  const { page, pedidos } = await fim(abrir({ listas: [lista([episodio('ep1', [fala(3, 'One')])])], guardar: [guardadas(0)], gerar: [gerada()], espera: 150 }));
  await page.dblclick('#btn-falas-mostrar');
  await parado(page);
  igual(pedidos.length, 1, 'mostrar');
  await campos(page).first().fill('Um');
  await page.dblclick('#btn-falas-guardar');
  await parado(page);
  igual(pedidos.length, 3, 'guardar e gerar');
  igual(await page.evaluate(() => document.activeElement.id), 'btn-falas-guardar', 'foco');
});

cenario('só com o teclado: mostrar, escrever, guardar', async (fim) => {
  const { page, pedidos } = await fim(abrir({ listas: [lista([episodio('ep1', [fala(3, 'One')])])], guardar: [guardadas(0)], gerar: [gerada()] }));
  await page.focus('#btn-falas-mostrar');
  await page.keyboard.press('Enter');
  await parado(page);
  const caminho = [];
  for (let i = 0; i < 12 && await page.evaluate(() => document.activeElement.id) !== 'btn-falas-guardar'; i++) {
    await page.keyboard.press('Tab');
    const onde = await page.evaluate(() => document.activeElement.tagName + (document.activeElement.type === 'checkbox' ? ':caixa' : ''));
    caminho.push(onde);
    if (onde === 'TEXTAREA') { await page.keyboard.type('Um'); }
  }
  igual(caminho, ['SUMMARY', 'BUTTON', 'TEXTAREA', 'INPUT:caixa', 'BUTTON', 'BUTTON'], 'ordem do Tab');
  await page.keyboard.press('Enter');
  await parado(page);
  igual(pedidos.map((p) => p.rota), [FALAS, FALAS, LEGENDA], 'pedidos');
});

cenario('de 320 a 2560 px nada passa da borda; dicas, ícones e axe limpos', async (fim) => {
  const larga = 'Supercalifragilisticexpialidocious'.repeat(4);
  const { page } = await fim(abrir({ listas: [lista([episodio(`ep_${larga}`, [fala(3, larga, { trechos: ['Red', larga], motivo: larga }),
    fala(5, 'Two', { preenchidos: ['Dois'], naLegenda: 'Dois' }), fala(6, 'Title', { trechos: [] })])], [episodio(larga, [])])],
  guardar: [guardadas(2), { escritas: 0, emIngles: 0, faltam: 2, versao: 'v', recusas: [{ indice: 3, mensagem: `Problema ${larga}` }] }] }));
  await clicar(page, 'mostrar');
  await clicar(page, 'guardar');
  await campos(page).first().fill('Vermelho');
  await clicar(page, 'guardar');
  igual([await page.locator('.falas-problema:visible').count(), await page.getByRole('button', { name: /^Corrigir/ }).count()], [1, 1], 'uma recusada e uma guardada');
  await page.addScriptTag({ content: readFileSync(join(AQUI, 'node_modules', 'axe-core', 'axe.min.js'), 'utf8') });
  await page.addScriptTag({ content: ler('dica-varredura.js') });
  await page.addScriptTag({ content: ler('icone-varredura.js') });
  const problemas = [];
  for (const largura of [320, 360, 390, 768, 1024, 1366, 1920, 2560]) {
    await page.setViewportSize({ width: largura, height: 900 });
    const medida = await page.evaluate(() => {
      const quadro = document.getElementById('quadro-falas').getBoundingClientRect();
      return { documento: document.documentElement.scrollWidth, janela: document.documentElement.clientWidth,
        fora: [...document.querySelectorAll('#quadro-falas *:not(.dica__texto)')].filter((e) => e.getClientRects().length
          && getComputedStyle(e).visibility !== 'hidden' && e.getBoundingClientRect().right > quadro.right + 1).map((e) => e.className || e.tagName),
        campo: document.querySelector('#falas-lista textarea').getBoundingClientRect().width / quadro.width };
    });
    if (medida.documento > medida.janela + 1) { problemas.push(`${largura}: documento com ${medida.documento}`); }
    if (medida.fora.length) { problemas.push(`${largura}: fora do quadro ${medida.fora.slice(0, 3).join(', ')}`); }
    if (medida.campo < (largura < 700 ? 0.6 : 0.4)) { problemas.push(`${largura}: campo com ${Math.round(medida.campo * 100)}% do quadro`); }
    if (largura === 390 || largura === 1366) {
      problemas.push(...await page.evaluate(async (tela) => {
        const quadro = document.getElementById('quadro-falas');
        const r = await window.axe.run(quadro, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'] } });
        return [...window.varreduraDica(quadro).map((f) => `${f.elemento}: ${f.problema}`), ...window.varreduraIcone(quadro).map((f) => `${f.elemento}: ${f.problema}`),
          ...r.violations.map((v) => `${v.id}: ${v.nodes[0].target}`)].map((p) => `${tela}: ${p}`);
      }, largura));
    }
  }
  igual(problemas, [], 'problemas');
});

/* ---------- execução ---------- */
let falhas = 0;
for (const [nome, corpo] of cenarios) {
  let aberta;
  try {
    await corpo(async (promessa) => { aberta = await promessa; return aberta; });
    igual(aberta.erros, [], 'erros de JavaScript na página');
    console.log('  ok   ', nome);
  } catch (erro) {
    falhas++;
    console.log('  FALHA', nome, '—', erro.message.split('\n')[0]);
  }
  await aberta?.ctx.close();
}
await browser.close();
console.log(`\n${cenarios.length - falhas} ok, ${falhas} falha(s)`);
process.exit(falhas ? 1 : 0);

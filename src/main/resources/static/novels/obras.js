/**
 * N1 Obras: a estante e a importação de um livro.
 *
 * PROPÓSITO DE NEGÓCIO: põe um volume japonês (TXT ou EPUB) no acervo, com os capítulos conferidos pela pessoa.
 *
 * INVARIANTES DO DOMÍNIO: nada é gravado antes de clicar em Importar. O que vai ao servidor são posições de capítulo,
 * nunca o texto. A importação usa o arquivo que foi examinado, mesmo que o campo tenha mudado depois.
 *
 * COMPORTAMENTO EM CASO DE FALHA: a recusa aparece junto do que a causou, e a divisão feita à mão continua na tela.
 */
import { abrirTela, aviso, avisarAntesDeSair, avisoDaRecusa, botao, campo, criar, daObra, icone, pedir, perguntar,
    quantos, umaVez } from './elementosNovels.js?v=1.0';
import { alternar, comecar, dividir, juntar, paragrafos, paraImportar } from './divisaoNovels.js?v=1.0';
import { abrirGlossarioDa } from './glossario.js?v=1.0';

const PARAGRAFOS_POR_VEZ = 200;
const TAMANHO_DO_TITULO = 40;
const NOME_DA_CODIFICACAO = { 'UTF-8': 'Unicode (UTF-8)', 'UTF-16': 'Unicode (UTF-16)', Shift_JIS: 'Japonês (Shift JIS)',
    'EUC-JP': 'Japonês (EUC-JP)' };

const el = (id) => document.getElementById(id);

/** O livro na mesa: `{ arquivo, codificacao, sha256, livro, partes, mexeu }`, ou nulo. */
let mesa = null;

/**
 * PROPÓSITO DE NEGÓCIO: mostra um parágrafo com a leitura em cima do kanji, como no livro.
 * INVARIANTES DO DOMÍNIO: nenhuma letra some: o que não é leitura entra como texto.
 * COMPORTAMENTO EM CASO DE FALHA: marca de leitura incompleta aparece como está no arquivo.
 */
function comLeitura(texto) {
    const partes = [];
    let fim = 0;
    for (const achado of texto.matchAll(/(?:｜([^｜《》]+)|([\p{Script=Han}々〆ヶ]+))《([^《》]+)》/gu)) {
        partes.push(texto.slice(fim, achado.index), criar('ruby', {}, achado[1] || achado[2], criar('rp', {}, '《'),
            criar('rt', {}, achado[3]), criar('rp', {}, '》')));
        fim = achado.index + achado[0].length;
    }
    return [...partes, texto.slice(fim)];
}

/** O começo de um parágrafo sem as marcas de leitura, para servir de título. */
const comoTitulo = (texto) => [...texto.replace(/《[^》]*》|｜/g, '').trim()].slice(0, TAMANHO_DO_TITULO).join('');

const nomeDoArquivo = (caminho) => caminho.replace(/^"|"$/g, '').split(/[\\/]/).pop();

/* --- estante --- */

/**
 * PROPÓSITO DE NEGÓCIO: mostra o que já foi importado, por série.
 * INVARIANTES DO DOMÍNIO: ficha que não abriu aparece como aviso, nunca some.
 * COMPORTAMENTO EM CASO DE FALHA: diz o motivo no lugar da lista.
 */
async function mostrarEstante() {
    const resposta = await pedir('obras');
    const lista = el('novels-estante');
    if (resposta.erro) {
        lista.replaceChildren(avisoDaRecusa(resposta));
        return;
    }
    const { series, problemas } = resposta.dados;
    el('novels-series').replaceChildren(...series.map(serie => criar('option', { value: serie.nome })));
    const vazia = series.length || problemas.length ? null
        : aviso('info', 'A estante está vazia. Escolha um arquivo abaixo para importar o primeiro volume.');
    lista.replaceChildren(...problemas.map(problema => aviso('aviso', problema)), ...series.map(serieNaEstante),
        ...(vazia ? [vazia] : []));
}

function serieNaEstante(serie) {
    const volumes = serie.obras.length ? criar('ul', { class: 'nov-lista' }, serie.obras.map(obra => volume(serie, obra)))
        : aviso('info', 'Nenhum volume nesta série. O glossário dela continua guardado.');
    return criar('section', { class: 'nov-serie' },
        criar('h3', {}, icone('collections_bookmark'), daObra(serie.nome)),
        criar('div', { class: 'nov-botoes' }, botao('Abrir o glossário', 'dictionary', () => abrirGlossarioDa(serie.pasta))),
        volumes);
}

function volume(serie, { pasta, ficha }) {
    const pergunta = criar('div', { class: 'nov-avisos', role: 'status' });
    const total = ficha.capitulos.reduce((soma, capitulo) => soma + capitulo.paragrafos, 0);
    const deFora = ficha.paragrafosForaDaImportacao
        ? `, e ${quantos(ficha.paragrafosForaDaImportacao, 'parágrafo ficou', 'parágrafos ficaram')} de fora` : '';
    const tirar = botao('Tirar da estante', 'delete', () => perguntar(pergunta,
        ['Tirar ', daObra(ficha.titulo), ' da estante? O seu arquivo original não é tocado. O volume importado vai para a '
            + 'pasta de removidos do acervo.'],
        [{ rotulo: 'Deixar na estante', icone: 'arrow_back', acao: () => tirar.focus() },
            { rotulo: 'Tirar da estante', icone: 'delete', acao: () => tirarDaEstante(serie.pasta, pasta) }]));
    return criar('li', { class: 'nov-cartao' },
        criar('h4', {}, icone('book_2'), daObra(ficha.titulo)),
        criar('p', {}, `${quantos(ficha.capitulos.length, 'capítulo', 'capítulos')}, `
            + `${quantos(total, 'parágrafo', 'parágrafos')}${deFora}.`),
        criar('p', { class: 'nov-ajuda' }, 'Veio de ', daObra(ficha.arquivoDeOrigem), ` em ${dataCurta(ficha.importadaEm)}.`),
        ...ficha.avisos.map(texto => aviso('aviso', texto)),
        criar('details', {}, criar('summary', {}, icone('format_list_numbered'), 'Ver os capítulos'),
            criar('ol', { class: 'nov-capitulos-da-ficha' }, ficha.capitulos.map(capitulo => criar('li', {},
                daObra(capitulo.titulo), ` (${quantos(capitulo.paragrafos, 'parágrafo', 'parágrafos')})`)))),
        criar('div', { class: 'nov-botoes' }, tirar), pergunta);
}

function dataCurta(iso) {
    const data = new Date(iso);
    return Number.isNaN(data.getTime()) ? 'data desconhecida' : data.toLocaleDateString('pt-BR');
}

async function tirarDaEstante(serie, obra) {
    const resposta = await pedir('remover', { serie, obra });
    await mostrarEstante();
    const avisos = el('novels-estante-avisos');
    avisos.replaceChildren(resposta.erro ? avisoDaRecusa(resposta) : aviso('sucesso', resposta.dados.mensagem));
    el('novels-estante-titulo').focus();
}

/* --- exame do arquivo --- */

/** Pergunta antes de trocar uma divisão feita à mão por um exame novo. */
function pedirExame(evento) {
    evento.preventDefault();
    const arquivo = el('novels-arquivo').value;
    if (!mesa?.mexeu) {
        umaVez(el('btn-novels-examinar'), 'Lendo o livro…', () => examinar(arquivo));
        return;
    }
    perguntar(el('novels-examinar-avisos'), ['Você mudou os capítulos de ', daObra(nomeDoArquivo(mesa.arquivo)),
        ' e ainda não importou. Examinar agora desfaz essas mudanças.'],
    [{ rotulo: 'Continuar conferindo', icone: 'arrow_back', acao: () => el('novels-conferir-titulo').focus() },
        { rotulo: 'Examinar e desfazer', icone: 'search',
            acao: () => umaVez(el('btn-novels-examinar'), 'Lendo o livro…', () => examinar(arquivo)) }]);
}

/**
 * PROPÓSITO DE NEGÓCIO: lê o arquivo e mostra a divisão sugerida, ou as amostras quando a codificação é duvidosa.
 * INVARIANTES DO DOMÍNIO: a resposta de um exame é do arquivo pedido, e não do que está no campo agora.
 * COMPORTAMENTO EM CASO DE FALHA: diz o motivo e mantém o livro que já estava na mesa.
 */
async function examinar(arquivo, codificacao = null) {
    const avisos = el('novels-examinar-avisos');
    const resposta = await pedir('examinar', { arquivo, codificacao });
    if (resposta.erro) {
        avisos.replaceChildren(avisoDaRecusa(resposta));
        return;
    }
    const { sha256, jaImportadoEm, leitura } = resposta.dados;
    if (!leitura.livro) {
        guardarNaMesa(null);
        avisos.replaceChildren(...escolhaDaCodificacao(arquivo, leitura.amostras));
        return;
    }
    avisos.replaceChildren();
    guardarNaMesa({ arquivo, codificacao: leitura.livro.codificacao, sha256, livro: leitura.livro, jaImportadoEm,
        partes: comecar(leitura.livro.capitulos), mexeu: false });
    el('novels-titulo').value = leitura.livro.titulo || nomeDoArquivo(arquivo).replace(/\.[^.]+$/, '');
    el('novels-conferir-titulo').focus();
}

function escolhaDaCodificacao(arquivo, amostras) {
    return [aviso('aviso', 'O arquivo não diz como as letras japonesas foram gravadas. Escolha o trecho que está legível.'),
        criar('ul', { class: 'nov-lista nov-grade' }, amostras.map(amostra => {
            const usar = botao('Usar esta', 'check', () => umaVez(usar, 'Lendo o livro…', () => examinar(arquivo, amostra.codificacao)));
            return criar('li', { class: 'nov-cartao' },
                criar('h4', { translate: 'no' }, icone('text_fields'), NOME_DA_CODIFICACAO[amostra.codificacao] || amostra.codificacao),
                criar('p', { class: 'nov-trecho', lang: 'ja', translate: 'no' }, amostra.texto),
                criar('p', { class: 'nov-ajuda' }, amostra.ilegiveis
                    ? `${quantos(amostra.ilegiveis, 'letra ilegível', 'letras ilegíveis')} no arquivo inteiro.`
                    : 'Nenhuma letra ilegível no arquivo inteiro.'),
                criar('div', { class: 'nov-botoes' }, usar));
        }))];
}

/* --- conferência dos capítulos --- */

function guardarNaMesa(nova) {
    mesa = nova;
    el('novels-quadro-conferir').hidden = !mesa;
    el('novels-importar-avisos').replaceChildren();
    if (!mesa) return;
    el('novels-conferir-arquivo').replaceChildren(daObra(nomeDoArquivo(mesa.arquivo)));
    el('novels-conferir-avisos').replaceChildren(
        ...(mesa.jaImportadoEm ? [aviso('aviso', 'Este arquivo já está na estante, em ', daObra(mesa.jaImportadoEm),
            '. Para importar de novo, tire esse volume antes.')] : []),
        ...mesa.livro.avisos.map(texto => aviso('aviso', texto)));
    mostrarPartes();
}

/** Troca a divisão e põe o foco no capítulo que mudou, para quem usa teclado não voltar ao topo. */
function mudarPartes(partes, foco) {
    mesa.partes = partes;
    mesa.mexeu = true;
    mostrarPartes();
    el('novels-partes').children[foco]?.querySelector('input').focus();
}

function mostrarPartes() {
    el('novels-partes').replaceChildren(...mesa.partes.map(parteNaLista));
    mostrarResumo();
}

function mostrarResumo() {
    const fora = mesa.partes.filter(parte => !parte.dentro).length;
    const dentro = mesa.partes.length - fora;
    el('novels-resumo').textContent = `${dentro === 1 ? 'Entra' : 'Entram'} ${quantos(dentro, 'capítulo', 'capítulos')}, com `
        + `${quantos(paragrafos(mesa.partes, true), 'parágrafo', 'parágrafos')}.`
        + (fora ? ` ${fora === 1 ? 'Fica' : 'Ficam'} de fora ${quantos(fora, 'parte', 'partes')}, com `
            + `${quantos(paragrafos(mesa.partes, false), 'parágrafo', 'parágrafos')}.` : '');
}

function parteNaLista(parte, i) {
    const titulo = criar('input', { type: 'text', lang: 'ja', translate: 'no', maxlength: '200' });
    titulo.value = parte.titulo;
    titulo.addEventListener('input', () => {
        mesa.partes[i].titulo = titulo.value;
        mesa.mexeu = true;
    });
    const texto = criar('div', { class: 'nov-texto' });
    const abrir = criar('details', {}, criar('summary', {}, icone('subject'), 'Ver o texto e dividir'), texto);
    abrir.addEventListener('toggle', () => {
        if (abrir.open && !texto.children.length) mostrarTexto(texto, i, parte.inicio);
    });
    const acoes = [parte.dentro
        ? botao('Deixar de fora', 'visibility_off', () => mudarPartes(alternar(mesa.partes, i), i))
        : botao('Trazer de volta', 'visibility', () => mudarPartes(alternar(mesa.partes, i), i))];
    if (i > 0) acoes.unshift(botao('Juntar ao anterior', 'merge', () => mudarPartes(juntar(mesa.partes, i), i - 1)));
    return criar('li', { class: 'nov-cartao', 'data-dentro': parte.dentro },
        campo(`Parte ${i + 1}`, 'title', titulo),
        criar('p', { class: 'nov-ajuda' }, `${quantos(parte.fim - parte.inicio, 'parágrafo', 'parágrafos')}. `
            + (parte.dentro ? 'Entra na importação.' : 'Fica de fora: não será importada nem traduzida.')),
        criar('div', { class: 'nov-botoes' }, acoes), abrir);
}

/** Mostra os parágrafos aos poucos: um capítulo pode ter mais de mil. */
function mostrarTexto(regiao, i, desde) {
    const parte = mesa.partes[i];
    const ate = Math.min(desde + PARAGRAFOS_POR_VEZ, parte.fim);
    const novos = [];
    for (let p = desde; p < ate; p++) {
        const { texto } = mesa.livro.paragrafos[p];
        novos.push(criar('div', { class: 'nov-paragrafo' }, criar('p', { lang: 'ja', translate: 'no' }, comLeitura(texto)),
            p === parte.inicio ? null : botao('Começar capítulo aqui', 'splitscreen',
                () => mudarPartes(dividir(mesa.partes, i, p, comoTitulo(texto)), i + 1))));
    }
    regiao.append(...novos);
    if (ate < parte.fim) {
        const mais = botao(`Mostrar mais (faltam ${(parte.fim - ate).toLocaleString('pt-BR')})`, 'expand_more', () => {
            mais.remove();
            const primeiro = regiao.children.length;
            mostrarTexto(regiao, i, ate);
            regiao.children[primeiro].querySelector('button').focus();
        });
        regiao.append(mais);
    }
}

/* --- importação --- */

/**
 * PROPÓSITO DE NEGÓCIO: grava o volume com a divisão que está na tela.
 * INVARIANTES DO DOMÍNIO: vai o arquivo e o código do exame; se o arquivo mudou no disco, o servidor recusa.
 * COMPORTAMENTO EM CASO DE FALHA: diz o motivo ao lado do botão e mantém tudo na tela.
 */
async function importar() {
    const avisos = el('novels-importar-avisos');
    const resposta = await pedir('importar', { arquivo: mesa.arquivo, codificacao: mesa.codificacao, sha256: mesa.sha256,
        serie: el('novels-serie').value, titulo: el('novels-titulo').value, capitulos: paraImportar(mesa.partes) });
    if (resposta.erro) {
        avisos.replaceChildren(avisoDaRecusa(resposta));
        return;
    }
    const titulo = el('novels-titulo').value.trim();
    guardarNaMesa(null);
    el('novels-arquivo').value = '';
    await mostrarEstante();
    el('novels-estante-avisos').replaceChildren(aviso('sucesso', daObra(titulo), ' entrou na estante. O próximo passo é o '
        + 'glossário da série.'), criar('div', { class: 'nov-botoes' },
        botao('Abrir o glossário', 'dictionary', () => abrirGlossarioDa(resposta.dados.serie))));
    el('novels-estante-titulo').focus();
}

/**
 * PROPÓSITO DE NEGÓCIO: liga a tela N1 e os atalhos do início da área.
 * INVARIANTES DO DOMÍNIO: a estante só é lida quando a tela abre, para as outras telas não pagarem por ela.
 * COMPORTAMENTO EM CASO DE FALHA: sem o painel na página, não faz nada.
 */
export function initNovelsObras() {
    if (!el('panel-novels-obras')) return;
    document.querySelectorAll('[data-abrir-tela]').forEach(atalho =>
        atalho.addEventListener('click', () => abrirTela(atalho.dataset.abrirTela)));
    el('btn-menu-novels-obras').addEventListener('click', () => {
        el('novels-estante-avisos').replaceChildren();
        mostrarEstante();
    });
    el('form-novels-examinar').addEventListener('submit', pedirExame);
    el('btn-novels-importar').addEventListener('click', () =>
        umaVez(el('btn-novels-importar'), 'Importando…', importar));
    avisarAntesDeSair(() => mesa?.mexeu);
}

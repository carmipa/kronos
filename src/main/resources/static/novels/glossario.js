/**
 * N2 Glossário: os nomes de uma série e como eles saem em português.
 *
 * PROPÓSITO DE NEGÓCIO: a mesma pessoa, máquina ou lugar sai com o mesmo nome em todos os volumes da série.
 *
 * INVARIANTES DO DOMÍNIO: nada é gravado antes de clicar em Salvar. O número da linha na tela é o mesmo que o servidor
 * cita quando recusa. Trocar de série com mudança por salvar pergunta antes.
 *
 * COMPORTAMENTO EM CASO DE FALHA: a recusa aparece ao lado do botão, e o que foi digitado continua na tela.
 */
import { abrirTela, aviso, avisarAntesDeSair, avisoDaRecusa, botao, campo, criar, icone, idiomaDe, pedir, perguntar, quantos,
    umaVez } from './elementosNovels.js?v=1.2';

const TIPOS = { PESSOA: 'Pessoa', MAQUINA: 'Máquina', FACCAO: 'Facção', LUGAR: 'Lugar', PATENTE: 'Patente', TERMO: 'Outro termo' };
const GENEROS = { NAO_INFORMADO: 'Não informado', FEMININO: 'Feminino', MASCULINO: 'Masculino' };

const el = (id) => document.getElementById(id);

/** A série aberta: `{ pasta, versao, mexeu }`, ou nulo. */
let aberta = null;
/** As séries da estante, com os volumes de cada uma. */
let series = [];
let quandoAbrir = null;

/** Abre a N2 já na série pedida. */
export function abrirGlossarioDa(pasta) {
    quandoAbrir = pasta;
    abrirTela('novels-glossario');
}

const linhas = () => [...el('glossario-termos').children];
const lerLinha = (linha) => Object.fromEntries([...linha.querySelectorAll('[data-parte]')]
    .map(controle => [controle.dataset.parte, controle.value]));

function escolha(parte, opcoes, valor) {
    const lista = criar('select', { 'data-parte': parte },
        Object.entries(opcoes).map(([chave, rotulo]) => criar('option', { value: chave }, rotulo)));
    lista.value = valor;
    return lista;
}

function texto(parte, valor, atributos) {
    const entrada = criar('input', { type: 'text', 'data-parte': parte, maxlength: '100', translate: 'no', autocomplete: 'off',
        ...atributos });
    entrada.value = valor;
    return entrada;
}

/** A língua dos volumes da série aberta, ou nulo quando ela tem volumes em línguas diferentes ou nenhum. */
function linguaDoOriginal() {
    const volumes = series.find(serie => serie.pasta === aberta.pasta)?.obras || [];
    const linguas = new Set(volumes.map(volume => idiomaDe(volume.ficha.idioma).lang));
    return linguas.size === 1 ? [...linguas][0] : null;
}

/** Uma linha do glossário. O gênero só aparece em pessoa, que é quem o português precisa concordar. */
function novaLinha({ japones = '', portugues = '', tipo = 'TERMO', genero = 'NAO_INFORMADO' } = {}) {
    const linha = criar('li', { class: 'nov-cartao nov-termo' });
    const campoGenero = campo('Gênero', 'wc', escolha('genero', GENEROS, genero));
    linha.append(criar('strong', { class: 'nov-numero' }),
        campo('Original', 'translate', texto('japones', japones, { lang: linguaDoOriginal() })),
        campo('Português', 'spellcheck', texto('portugues', portugues, { lang: 'pt-BR' })),
        campo('O que é', 'category', escolha('tipo', TIPOS, tipo)), campoGenero,
        botao('Apagar linha', 'delete', () => {
            const vizinha = linha.nextElementSibling || linha.previousElementSibling;
            linha.remove();
            mudou();
            (vizinha?.querySelector('input') || el('btn-glossario-termo')).focus();
        }), criar('p', { class: 'nov-ajuda nov-falta' }));
    return linha;
}

/** Refaz os números, o que falta em cada linha e a contagem. */
function atualizar() {
    let completos = 0;
    let aCompletar = 0;
    linhas().forEach((linha, i) => {
        const { japones, portugues, tipo } = lerLinha(linha);
        const falta = [japones.trim() ? null : 'o original', portugues.trim() ? null : 'o português'].filter(Boolean);
        linha.querySelector('.nov-numero').textContent = `Linha ${i + 1}`;
        linha.querySelector('[data-parte="genero"]').closest('.nov-campo').hidden = tipo !== 'PESSOA';
        linha.querySelector('.nov-falta').textContent = falta.length === 2 ? 'Linha em branco: não será salva.'
            : falta.length ? `Falta ${falta[0]}: ainda não vale na tradução.` : '';
        if (falta.length === 1) aCompletar++;
        if (!falta.length) completos++;
    });
    el('glossario-contagem').textContent = `${quantos(completos, 'termo completo', 'termos completos')}, `
        + `${aCompletar.toLocaleString('pt-BR')} a completar.` + (aberta?.mexeu ? ' Há mudanças por salvar.' : '');
}

function mudou() {
    aberta.mexeu = true;
    atualizar();
}

/** Esconde as linhas que não têm o texto procurado. Elas continuam no glossário. */
function filtrar() {
    const busca = el('glossario-busca').value.trim().toLocaleLowerCase('pt-BR');
    let escondidas = 0;
    linhas().forEach(linha => {
        const { japones, portugues } = lerLinha(linha);
        linha.hidden = Boolean(busca) && !`${japones}\n${portugues}`.toLocaleLowerCase('pt-BR').includes(busca);
        if (linha.hidden) escondidas++;
    });
    el('glossario-busca-resultado').textContent = escondidas
        ? `${quantos(escondidas, 'linha escondida', 'linhas escondidas')} pela busca. Salvar guarda todas.` : '';
}

function limparBusca() {
    el('glossario-busca').value = '';
    filtrar();
}

/* --- abrir e salvar --- */

/**
 * PROPÓSITO DE NEGÓCIO: carrega o que está salvo de uma série.
 * INVARIANTES DO DOMÍNIO: a versão que veio junto volta ao salvar, para uma aba não apagar a outra. Resposta de uma
 * série que já não é a escolhida é descartada.
 * COMPORTAMENTO EM CASO DE FALHA: diz o motivo e não deixa editar.
 */
async function abrir(pasta) {
    el('glossario-quadro').hidden = true;
    aberta = null;
    if (!pasta) return;
    const resposta = await pedir(`glossario?serie=${encodeURIComponent(pasta)}`);
    if (el('glossario-serie').value !== pasta) return;
    if (resposta.erro) {
        el('glossario-serie-avisos').replaceChildren(avisoDaRecusa(resposta));
        return;
    }
    el('glossario-serie-avisos').replaceChildren();
    el('glossario-avisos').replaceChildren();
    mostrar(pasta, resposta.dados);
}

function mostrar(pasta, { glossario, versao }) {
    aberta = { pasta, versao, mexeu: false };
    el('glossario-termos').replaceChildren(...glossario.termos.map(novaLinha));
    el('glossario-quadro').hidden = false;
    atualizar();
    limparBusca();
}

async function salvar() {
    const pasta = aberta.pasta;
    const enviados = JSON.stringify(linhas().map(lerLinha));
    const resposta = await pedir('glossario', { serie: pasta, versao: aberta.versao, termos: JSON.parse(enviados) });
    const avisos = el('glossario-avisos');
    if (resposta.erro) {
        avisos.replaceChildren(avisoDaRecusa(resposta));
        if (resposta.codigo === 409) {
            limparBusca();
            avisos.append(criar('div', { class: 'nov-botoes' },
                botao('Descartar o que digitei e carregar o salvo', 'refresh', () => abrir(pasta))));
        }
        return;
    }
    if (JSON.stringify(linhas().map(lerLinha)) === enviados) {
        mostrar(pasta, resposta.dados);
    } else {
        // Digitou enquanto salvava: o que está na tela é mais novo que o salvo.
        aberta.versao = resposta.dados.versao;
        atualizar();
    }
    avisos.replaceChildren(aviso('sucesso', 'Glossário salvo.'));
}

/** Traz os nomes que o anime da mesma série já usa. O original fica em branco: a pessoa escreve como está no livro. */
async function trazerNomes() {
    const avisos = el('glossario-avisos');
    const obra = el('glossario-anime').value;
    if (!obra) {
        avisos.replaceChildren(aviso('aviso', 'Escolha o anime de onde trazer os nomes.'));
        return;
    }
    const resposta = await pedir(`grafias/nomes?obra=${encodeURIComponent(obra)}`);
    if (resposta.erro) {
        avisos.replaceChildren(avisoDaRecusa(resposta));
        return;
    }
    const jaTem = new Set(linhas().map(linha => lerLinha(linha).portugues.trim().toLocaleLowerCase('pt-BR')));
    const novos = resposta.dados.filter(nome => !jaTem.has(nome.toLocaleLowerCase('pt-BR')));
    if (!novos.length) {
        avisos.replaceChildren(aviso('info', resposta.dados.length ? 'Todos os nomes desse anime já estão aqui.'
            : 'Esse anime não tem nome próprio guardado.'));
        return;
    }
    el('glossario-termos').append(...novos.map(nome => novaLinha({ portugues: nome })));
    limparBusca();
    mudou();
    avisos.replaceChildren(aviso('sucesso', `${quantos(novos.length, 'nome trazido', 'nomes trazidos')}. No campo `
        + 'Original, escreva cada um como aparece no livro e clique em Salvar. Os outros podem ser apagados.'));
}

/* --- séries --- */

/** Atualiza as listas ao abrir a tela, sem tocar no que está sendo editado. */
async function mostrarSeries() {
    const avisos = el('glossario-serie-avisos');
    const [estante, animes] = await Promise.all([pedir('obras'), pedir('grafias')]);
    if (estante.erro) {
        avisos.replaceChildren(avisoDaRecusa(estante));
        return;
    }
    const lista = el('glossario-serie');
    series = estante.dados.series;
    lista.replaceChildren(criar('option', { value: '' }, 'Escolha a série'),
        ...series.map(serie => criar('option', { value: serie.pasta, translate: 'no' }, serie.nome)));
    if (!animes.erro) {
        const escolhido = el('glossario-anime').value;
        el('glossario-anime').replaceChildren(criar('option', { value: '' }, 'Escolha o anime'),
            ...animes.dados.map(({ id, nome }) => criar('option', { value: id, translate: 'no' }, nome)));
        el('glossario-anime').value = escolhido;
    }
    lista.value = aberta?.pasta || '';
    avisos.replaceChildren(...(series.length ? [] : [aviso('info', 'Ainda não há série. Ela nasce quando você importa o primeiro volume.'),
        criar('div', { class: 'nov-botoes' }, botao('Importar um volume', 'library_books', () => abrirTela('novels-obras')))]));
    const pedida = quandoAbrir || (series.length === 1 && !aberta ? series[0].pasta : null);
    quandoAbrir = null;
    if (pedida && pedida !== aberta?.pasta) trocarSerie(pedida);
}

function trocarSerie(pasta) {
    const lista = el('glossario-serie');
    if (!aberta?.mexeu) {
        lista.value = pasta;
        abrir(pasta);
        return;
    }
    lista.value = aberta.pasta;
    perguntar(el('glossario-serie-avisos'), ['Este glossário tem mudanças que não foram salvas. Trocar de série desfaz essas '
        + 'mudanças.'],
    [{ rotulo: 'Continuar nesta série', icone: 'arrow_back', acao: () => lista.focus() },
        { rotulo: 'Trocar e desfazer', icone: 'refresh', acao: () => {
            lista.value = pasta;
            abrir(pasta);
        } }]);
}

/**
 * PROPÓSITO DE NEGÓCIO: liga a tela N2.
 * INVARIANTES DO DOMÍNIO: as séries são lidas cada vez que a tela abre, porque a N1 pode ter criado uma.
 * COMPORTAMENTO EM CASO DE FALHA: sem o painel na página, não faz nada.
 */
export function initNovelsGlossario() {
    if (!el('panel-novels-glossario')) return;
    el('btn-menu-novels-glossario').addEventListener('click', mostrarSeries);
    el('glossario-serie').addEventListener('change', (evento) => trocarSerie(evento.target.value));
    el('glossario-termos').addEventListener('input', mudou);
    el('glossario-busca').addEventListener('input', filtrar);
    el('btn-glossario-termo').addEventListener('click', () => {
        limparBusca();
        const linha = novaLinha();
        el('glossario-termos').append(linha);
        mudou();
        linha.querySelector('input').focus();
    });
    el('btn-glossario-trazer').addEventListener('click', () => umaVez(el('btn-glossario-trazer'), 'Trazendo…', trazerNomes));
    el('btn-glossario-salvar').addEventListener('click', () => umaVez(el('btn-glossario-salvar'), 'Salvando…', salvar));
    avisarAntesDeSair(() => aberta?.mexeu);
}

/**
 * Peças de página e pedidos ao servidor das telas de novels (N1 a N3).
 *
 * PROPÓSITO DE NEGÓCIO: monta campos, avisos e perguntas do mesmo jeito nas telas da área.
 *
 * INVARIANTES DO DOMÍNIO: texto do livro, do servidor ou da pessoa entra sempre como texto, nunca como HTML. O texto
 * da obra fica fora do tradutor da página.
 *
 * COMPORTAMENTO EM CASO DE FALHA: servidor fora do ar volta como código 0, com a frase do que fazer.
 */
import { mensagemDoErro } from '../js/app.js';

/**
 * PROPÓSITO DE NEGÓCIO: cria um elemento com atributos e filhos.
 * INVARIANTES DO DOMÍNIO: filho que é texto entra como texto.
 * COMPORTAMENTO EM CASO DE FALHA: filho e atributo nulos são ignorados.
 */
export function criar(nome, atributos, ...filhos) {
    const elemento = document.createElement(nome);
    Object.entries(atributos || {}).filter(([, valor]) => valor !== null && valor !== undefined)
        .forEach(([atributo, valor]) => elemento.setAttribute(atributo, valor));
    elemento.append(...filhos.flat().filter(filho => filho !== null && filho !== undefined));
    return elemento;
}

/** O ícone antes de um rótulo. Só reforça o texto: o leitor de tela e o tradutor da página o ignoram. */
export const icone = (nome) => criar('span',
    { class: 'material-symbols-outlined icone-rotulo', 'aria-hidden': 'true', translate: 'no' }, nome);

/** Nome de obra, de arquivo ou trecho do livro: o tradutor da página não mexe. */
export const daObra = (texto, atributos = {}) => criar('span', { translate: 'no', class: 'nov-da-obra', ...atributos }, texto);

/**
 * PROPÓSITO DE NEGÓCIO: mostra um parágrafo com a leitura em cima do kanji, como no livro.
 * INVARIANTES DO DOMÍNIO: nenhuma letra some: o que não é leitura entra como texto.
 * COMPORTAMENTO EM CASO DE FALHA: marca de leitura incompleta aparece como está no arquivo.
 */
export function comLeitura(texto) {
    const partes = [];
    let fim = 0;
    for (const achado of texto.matchAll(/(?:｜([^｜《》]+)|([\p{Script=Han}々〆ヶ]+))《([^《》]+)》/gu)) {
        partes.push(texto.slice(fim, achado.index), criar('ruby', {}, achado[1] || achado[2], criar('rp', {}, '《'),
            criar('rt', {}, achado[3]), criar('rp', {}, '》')));
        fim = achado.index + achado[0].length;
    }
    return [...partes, texto.slice(fim)];
}

const IDIOMAS = { JAPONES: { lang: 'ja', nome: 'japonês' }, INGLES: { lang: 'en', nome: 'inglês' } };

/** A língua do original: a etiqueta para o navegador e o leitor de tela, e o nome para a pessoa. Nulos quando não se sabe. */
export const idiomaDe = (idioma) => IDIOMAS[idioma] || { lang: null, nome: null };

/** "1 capítulo" ou "3 capítulos". */
export const quantos = (numero, um, varios) => `${numero.toLocaleString('pt-BR')} ${numero === 1 ? um : varios}`;

/** Um botão com ícone e texto. */
export function botao(rotulo, nomeDoIcone, aoClicar, atributos = {}) {
    const elemento = criar('button', { type: 'button', class: 'btn btn-secondary', ...atributos }, icone(nomeDoIcone),
        criar('span', {}, rotulo));
    elemento.addEventListener('click', aoClicar);
    return elemento;
}

/** Um campo com o rótulo em cima. O rótulo envolve o controle, para dispensar `id` em lista que cresce. */
export const campo = (rotulo, nomeDoIcone, controle) => criar('label', { class: 'nov-campo' },
    criar('span', { class: 'nov-rotulo' }, icone(nomeDoIcone), rotulo), controle);

const ICONE_DO_AVISO = { info: 'info', sucesso: 'check_circle', aviso: 'warning', erro: 'error' };

/** Uma linha de aviso. O ícone acompanha o tipo, para ele não depender só da cor. */
export const aviso = (tipo, ...partes) => criar('p', { class: `nov-aviso nov-aviso-${tipo}` },
    icone(ICONE_DO_AVISO[tipo]), criar('span', {}, ...partes));

/** A recusa do servidor na tela. Na vitrine pública a função não existe, e isso não é defeito. */
export const avisoDaRecusa = (resposta) => aviso(resposta.codigo === 403 ? 'info' : 'erro', resposta.erro);

/**
 * PROPÓSITO DE NEGÓCIO: pergunta antes de fazer algo que custa trabalho.
 * INVARIANTES DO DOMÍNIO: o foco vai para a primeira resposta, que é a que não muda nada. Qualquer resposta fecha a
 * pergunta.
 * COMPORTAMENTO EM CASO DE FALHA: pergunta não respondida não faz nada.
 *
 * @param {HTMLElement} regiao onde a pergunta aparece
 * @param {Array} partes o texto da pergunta
 * @param {{rotulo: string, icone: string, acao?: Function}[]} respostas
 */
export function perguntar(regiao, partes, respostas) {
    const botoes = respostas.map(resposta => botao(resposta.rotulo, resposta.icone, () => {
        regiao.replaceChildren();
        resposta.acao?.();
    }));
    regiao.replaceChildren(aviso('aviso', ...partes), criar('div', { class: 'nov-botoes' }, ...botoes));
    botoes[0].focus();
}

/**
 * PROPÓSITO DE NEGÓCIO: impede o clique duplo e diz que o pedido está andando.
 * INVARIANTES DO DOMÍNIO: um pedido por vez em cada botão. Ele continua alcançável pelo teclado, e o texto volta ao
 * que era.
 * COMPORTAMENTO EM CASO DE FALHA: erro na ação libera o botão do mesmo jeito.
 */
export async function umaVez(elemento, enquanto, acao) {
    if (elemento.getAttribute('aria-disabled') === 'true') return;
    const rotulo = elemento.querySelector('span:last-child');
    const antes = rotulo.textContent;
    elemento.setAttribute('aria-disabled', 'true');
    rotulo.textContent = enquanto;
    try {
        await acao();
    } finally {
        elemento.removeAttribute('aria-disabled');
        rotulo.textContent = antes;
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: fala com o servidor. Sem corpo é leitura; com corpo é pedido.
 * INVARIANTES DO DOMÍNIO: a recusa volta com o código, porque a tela reage diferente a cada um.
 * COMPORTAMENTO EM CASO DE FALHA: nunca lança. Servidor que não respondeu volta com código 0.
 *
 * @returns {Promise<{dados?: object, codigo?: number, erro?: string}>}
 */
export async function pedir(rota, corpo) {
    let resposta;
    let texto;
    try {
        resposta = await fetch(`/api/novels/${rota}`, corpo === undefined ? undefined : {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(corpo)
        });
        texto = await resposta.text();
    } catch {
        return { codigo: 0, erro: 'O KRONOS não respondeu. Veja se ele continua aberto nesta máquina e tente de novo.' };
    }
    if (!resposta.ok) {
        return { codigo: resposta.status, erro: mensagemDoErro(texto, `O servidor respondeu com o código ${resposta.status}.`) };
    }
    try {
        return { dados: JSON.parse(texto) };
    } catch {
        return { codigo: resposta.status, erro: 'A resposta do KRONOS veio incompleta. Tente de novo.' };
    }
}

/** Avisa antes de fechar ou recarregar a página com trabalho que ainda não foi gravado. */
export function avisarAntesDeSair(haTrabalho) {
    window.addEventListener('beforeunload', (evento) => {
        if (haTrabalho()) evento.preventDefault();
    });
}

/** Abre outra tela pelo item do menu, que é quem troca painel, título e área. */
export const abrirTela = (alvo) => document.getElementById(`btn-menu-${alvo}`).click();

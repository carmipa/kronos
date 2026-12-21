/**
 * Peças de página e pedidos ao servidor da tela 1.5.
 *
 * PROPÓSITO DE NEGÓCIO: monta cartões, avisos e perguntas do mesmo jeito na lista de arquivos e na revisão.
 *
 * INVARIANTES DO DOMÍNIO: texto que vem do servidor ou da pessoa entra sempre como texto, nunca como HTML. Texto
 * da legenda, palavra e nome de arquivo ficam fora do tradutor da página.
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

/** Texto da legenda, palavra ou nome de arquivo: o tradutor da página não mexe. */
export const fixo = (texto) => criar('span', { translate: 'no', class: 'ocr-fixo' }, texto);

/** "1 fala" ou "3 falas". */
export const quantas = (numero, uma, varias) => `${numero.toLocaleString('pt-BR')} ${numero === 1 ? uma : varias}`;

/** Um botão com ícone e texto. */
export function botao(rotulo, nomeDoIcone, aoClicar, atributos = {}) {
    const elemento = criar('button', { type: 'button', class: 'btn btn-secondary', ...atributos }, icone(nomeDoIcone),
        criar('span', {}, rotulo));
    elemento.addEventListener('click', aoClicar);
    return elemento;
}

/**
 * PROPÓSITO DE NEGÓCIO: separa os nomes de arquivo de uma frase do servidor, para o tradutor da página não mexer
 * neles.
 * INVARIANTES DO DOMÍNIO: a frase sai inteira, na mesma ordem.
 * COMPORTAMENTO EM CASO DE FALHA: nome que não está na frase não muda nada.
 */
export function comNomes(texto, nomes) {
    const maioresAntes = [...new Set(nomes.filter(Boolean))].sort((a, b) => b.length - a.length);
    if (!maioresAntes.length) return [texto];
    const literais = maioresAntes.map(nome => nome.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|');
    return texto.split(new RegExp(`(${literais})`)).filter(Boolean)
        .map(parte => (maioresAntes.includes(parte) ? fixo(parte) : parte));
}

const ICONE_DO_AVISO = { info: 'info', sucesso: 'check_circle', aviso: 'warning', erro: 'error' };

/** Uma linha de aviso. O ícone acompanha o tipo, para ele não depender só da cor. */
export const aviso = (tipo, ...partes) => criar('p', { class: `ocr-aviso ocr-aviso-${tipo}` },
    icone(ICONE_DO_AVISO[tipo]), criar('span', {}, ...partes));

/**
 * PROPÓSITO DE NEGÓCIO: pergunta antes de fazer algo que pode custar trabalho.
 * INVARIANTES DO DOMÍNIO: o foco vai para a resposta que não muda nada, que é a primeira. Qualquer resposta fecha a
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
    regiao.replaceChildren(aviso('aviso', ...partes), criar('div', { class: 'ocr-botoes' }, ...botoes));
    botoes[0].focus();
}

/**
 * PROPÓSITO DE NEGÓCIO: manda um pedido da tela ao servidor.
 * INVARIANTES DO DOMÍNIO: a recusa volta com o código, porque a tela reage diferente a cada um.
 * COMPORTAMENTO EM CASO DE FALHA: nunca lança. Servidor que não respondeu volta com código 0.
 *
 * @returns {Promise<{dados?: object, codigo?: number, erro?: string}>}
 */
export async function pedir(rota, corpo) {
    let resposta;
    let texto;
    try {
        resposta = await fetch(`/api/legendas-ocr/${rota}`, {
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

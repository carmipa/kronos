/**
 * Rascunho da revisão da tela 1.5, no armazenamento deste navegador.
 *
 * PROPÓSITO DE NEGÓCIO: fechar a página, ou a legenda mudar no disco, não apaga o que a pessoa já decidiu.
 *
 * INVARIANTES DO DOMÍNIO: um rascunho por legenda e por versão dela. Só sai depois de gravado no servidor, ou
 * quando a pessoa descarta.
 *
 * COMPORTAMENTO EM CASO DE FALHA: navegador sem armazenamento, ou cheio, devolve false e a tela avisa; a revisão
 * continua funcionando.
 */
const PREFIXO = 'kronos.legendasOcr.rascunho:';

/** A mesma pasta escrita de dois jeitos ("C:\\a\\" e "c:/a") é a mesma legenda. */
const chaveDa = (saida, arquivo) => PREFIXO + JSON.stringify([
    saida.trim().replaceAll('\\', '/').replace(/\/+$/, '').toLowerCase(), arquivo]) + ':';

/**
 * PROPÓSITO DE NEGÓCIO: lê os rascunhos de uma legenda, do mais novo para o mais velho.
 * INVARIANTES DO DOMÍNIO: rascunho que não se consegue ler é deixado onde está, e não vira decisão.
 * COMPORTAMENTO EM CASO DE FALHA: sem armazenamento, lista vazia.
 *
 * @returns {{versao: string, quando: number, revisao: object}[]}
 */
export function lerRascunhos(saida, arquivo) {
    const prefixo = chaveDa(saida, arquivo);
    try {
        return Object.keys(localStorage).filter(chave => chave.startsWith(prefixo)).flatMap(chave => {
            try {
                const { quando, revisao } = JSON.parse(localStorage.getItem(chave));
                return [revisao?.falas, revisao?.perdidas].every(Array.isArray) ? [{ versao: chave.slice(prefixo.length), quando, revisao }] : [];
            } catch {
                return [];
            }
        }).sort((a, b) => b.quando - a.quando);
    } catch {
        return [];
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: guarda a revisão de uma versão da legenda.
 * INVARIANTES DO DOMÍNIO: revisão nula, ou sem fala mexida, tira o rascunho dessa versão. Palavra aceita sozinha não
 * muda fala nenhuma e não vira rascunho.
 * COMPORTAMENTO EM CASO DE FALHA: devolve false quando não deu para guardar.
 */
export function guardarRascunho(saida, arquivo, versao, revisao) {
    try {
        const chave = chaveDa(saida, arquivo) + versao;
        if (revisao?.falas.length || revisao?.perdidas.length) {
            localStorage.setItem(chave, JSON.stringify({ quando: Date.now(), revisao }));
        } else {
            localStorage.removeItem(chave);
        }
        return true;
    } catch {
        return false;
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: apaga os rascunhos de uma legenda, menos o da versão que continua em uso.
 * INVARIANTES DO DOMÍNIO: só é chamado com as decisões já gravadas, descartadas ou copiadas para a outra versão.
 * COMPORTAMENTO EM CASO DE FALHA: sem armazenamento não há o que apagar.
 */
export function apagarRascunhos(saida, arquivo, menosAVersao = null) {
    lerRascunhos(saida, arquivo).filter(({ versao }) => versao !== menosAVersao)
        .forEach(({ versao }) => guardarRascunho(saida, arquivo, versao, null));
}

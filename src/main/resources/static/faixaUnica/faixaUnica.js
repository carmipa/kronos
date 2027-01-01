import { logNoConsole, mostrarAlerta } from '../js/app.js';
import { armarAvisoSonoro, tocarAvisoSonoro, mensagemDoAviso } from '../js/avisoSonoro.js';

const PAINEL_HTML = 'faixaUnica/faixaUnica.html?v=1.0';
const CONSOLE = 'console-faixa-unica';

/**
 * Como cada estado do servidor aparece na tabela do exame, e se o arquivo fica de fora da geração.
 * O resumo tem a forma para um arquivo e a forma para vários.
 */
const SITUACOES = {
    GERADA: { icone: 'check_circle', texto: 'Pode gerar', resumo: ['pode ser gerado', 'podem ser gerados'] },
    GERADA_COM_AVISO: { icone: 'warning', texto: 'Pode gerar, com aviso', resumo: ['pode ser gerado, com aviso', 'podem ser gerados, com aviso'] },
    EM_DIA: { icone: 'task_alt', texto: 'Já está em dia', resumo: ['já está em dia', 'já estão em dia'] },
    RECUSADA: { icone: 'block', texto: 'Fica de fora', resumo: ['fica de fora', 'ficam de fora'], fora: true },
    NAO_VERIFICADA: { icone: 'error', texto: 'Não deu para verificar', resumo: ['não pôde ser verificado', 'não puderam ser verificados'], fora: true }
};

const NAO_EXAMINADOS = ['não foi examinado, porque o exame foi interrompido',
    'não foram examinados, porque o exame foi interrompido'];

const campo = (id) => document.getElementById(id);
const caminhos = () => ({
    entrada: campo('faixa-unica-entrada').value.trim(),
    saida: campo('faixa-unica-saida').value.trim()
});

/** O pedido em andamento, ou null. Enquanto existe, os dois botões ficam desligados. */
let ocupada = null;

/**
 * PROPÓSITO DE NEGÓCIO: liga ou desliga os botões e diz, em texto, por que estão desligados.
 *
 * INVARIANTES DO DOMÍNIO: sem pasta de entrada ou com um pedido em andamento, nada pode ser pedido. O botão desligado
 * continua ao alcance do teclado, para o leitor de tela dizer o motivo; quem barra o clique é {@link umPorVez}.
 *
 * COMPORTAMENTO EM CASO DE FALHA: não lança; a conferência da pasta é do servidor.
 */
function atualizarBotoes() {
    const semPasta = !caminhos().entrada;
    for (const id of ['btn-faixa-unica-examinar', 'btn-faixa-unica-gerar']) {
        campo(id).setAttribute('aria-disabled', String(semPasta || ocupada !== null));
    }
    campo('faixa-unica-estado').textContent = ocupada
        || (semPasta ? 'Escolha a pasta das legendas para liberar os botões.'
            : 'Examinar não grava nada. Gerar cria as faixas na pasta de saída.');
}

/**
 * PROPÓSITO DE NEGÓCIO: tira da tela o resultado de um exame que já não vale.
 *
 * INVARIANTES DO DOMÍNIO: a tabela nunca fica ao lado de uma pasta que não foi a examinada.
 *
 * COMPORTAMENTO EM CASO DE FALHA: sem resultado na tela, não faz nada.
 */
function esconderResultado() {
    campo('faixa-unica-resultado').hidden = true;
    campo('faixa-unica-linhas').replaceChildren();
}

/**
 * PROPÓSITO DE NEGÓCIO: cria um ícone da tela, que só reforça o texto ao lado.
 *
 * INVARIANTES DO DOMÍNIO: escondido do leitor de tela e da tradução automática.
 *
 * COMPORTAMENTO EM CASO DE FALHA: não lança.
 *
 * @param {string} nome nome do desenho na fonte de ícones
 * @returns {HTMLSpanElement}
 */
function icone(nome) {
    const span = document.createElement('span');
    span.className = 'material-symbols-outlined icone-rotulo';
    span.setAttribute('aria-hidden', 'true');
    span.setAttribute('translate', 'no');
    span.textContent = nome;
    return span;
}

/**
 * PROPÓSITO DE NEGÓCIO: monta uma célula, com o nome da coluna que aparece quando a tabela vira cartões.
 *
 * INVARIANTES DO DOMÍNIO: nome de arquivo e motivo entram como texto, nunca como HTML.
 *
 * COMPORTAMENTO EM CASO DE FALHA: sem conteúdo, mostra um traço.
 *
 * @param {string} coluna
 * @param {...(Node|string)} conteudo
 * @returns {HTMLTableCellElement}
 */
function celula(coluna, ...conteudo) {
    const td = document.createElement('td');
    const rotulo = document.createElement('span');
    rotulo.className = 'td-rotulo';
    rotulo.textContent = coluna;
    td.append(rotulo, ...(conteudo.length ? conteudo : ['—']));
    return td;
}

/**
 * PROPÓSITO DE NEGÓCIO: a linha de um arquivo examinado.
 *
 * INVARIANTES DO DOMÍNIO: todo motivo enviado pelo servidor aparece; quem fica de fora tem destaque e texto, não só cor.
 *
 * COMPORTAMENTO EM CASO DE FALHA: estado desconhecido aparece com o nome que veio e conta como fora.
 *
 * @param {{arquivo: string, estado: string, motivos: string[], legendas: number}} r
 * @returns {HTMLTableRowElement}
 */
function linha(r) {
    const situacao = SITUACOES[r.estado] || { icone: 'error', texto: r.estado, fora: true };
    const tr = document.createElement('tr');
    tr.classList.toggle('faixa-unica-fora', situacao.fora === true);
    const nome = document.createElement('span');
    nome.setAttribute('translate', 'no');
    nome.textContent = r.arquivo;
    const motivos = document.createElement('ul');
    for (const motivo of r.motivos) {
        const item = document.createElement('li');
        item.textContent = motivo;
        motivos.append(item);
    }
    tr.append(
        celula('Arquivo', nome),
        celula('Situação', icone(situacao.icone), ` ${situacao.texto}`),
        celula('Legendas na faixa', ...(r.legendas > 0 ? [String(r.legendas)] : [])),
        celula('Motivo ou aviso', ...(r.motivos.length ? [motivos] : [])));
    return tr;
}

/**
 * PROPÓSITO DE NEGÓCIO: mostra o resultado do exame, com os arquivos que ficam de fora primeiro.
 *
 * INVARIANTES DO DOMÍNIO: a soma do resumo é o total de arquivos, incluindo os que não chegaram a ser abertos.
 *
 * COMPORTAMENTO EM CASO DE FALHA: relatório sem arquivos mostra a tabela vazia e o total zero.
 *
 * @param {{resultados: Array, naoTratados: number}} relatorio
 */
function mostrarResultado(relatorio) {
    const resultados = relatorio.resultados;
    const partes = Object.entries(SITUACOES)
        .map(([estado, s]) => [resultados.filter(r => r.estado === estado).length, s.resumo])
        .concat([[relatorio.naoTratados, NAO_EXAMINADOS]])
        .filter(([quantos]) => quantos > 0)
        .map(([quantos, [um, varios]]) => `${quantos} ${quantos === 1 ? um : varios}`);
    campo('faixa-unica-resumo').textContent =
        `Arquivos: ${resultados.length + relatorio.naoTratados}. ${partes.join('; ')}. Nada foi gravado.`;
    const ficaDentro = (r) => (SITUACOES[r.estado] && !SITUACOES[r.estado].fora ? 1 : 0);
    campo('faixa-unica-linhas').replaceChildren(
        ...[...resultados].sort((a, b) => ficaDentro(a) - ficaDentro(b)).map(linha));
    const quadro = campo('faixa-unica-resultado');
    quadro.hidden = false;
    quadro.focus();
}

/**
 * PROPÓSITO DE NEGÓCIO: envia um pedido ao servidor e devolve a resposta já lida.
 *
 * INVARIANTES DO DOMÍNIO: a recusa do servidor chega à pessoa com o motivo que ele deu.
 *
 * COMPORTAMENTO EM CASO DE FALHA: recusa lança Error com o motivo; queda da conexão lança Error marcado com
 * semResposta, porque o servidor pode ter continuado o trabalho.
 *
 * @param {'examinar'|'gerar'} rota
 * @param {{entrada: string, saida: string}} pedido
 * @returns {Promise<object>}
 */
async function pedir(rota, pedido) {
    let resposta;
    let dados;
    try {
        resposta = await fetch(`/api/faixa-unica/${rota}`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(pedido)
        });
        dados = await resposta.json();
    } catch (causa) {
        const erro = new Error(resposta ? `resposta ilegível (HTTP ${resposta.status})` : causa.message);
        erro.semResposta = true;
        throw erro;
    }
    if (!resposta.ok) throw new Error(dados.erro || dados.mensagem || `HTTP ${resposta.status}`);
    return dados;
}

/**
 * PROPÓSITO DE NEGÓCIO: espera a fila do KRONOS ficar livre, que é quando a geração terminou.
 *
 * INVARIANTES DO DOMÍNIO: o pedido de gerar só entra na fila; sem esta espera, "aceito" pareceria "terminado".
 *
 * COMPORTAMENTO EM CASO DE FALHA: sem notícia da fila, avisa no console e devolve false.
 *
 * @returns {Promise<boolean>} true só quando a fila foi vista livre
 */
async function acompanharConclusao() {
    try {
        for (;;) {
            const resposta = await fetch('/api/pipeline/status', { cache: 'no-store' });
            if (!resposta.ok) {
                logNoConsole(CONSOLE, `Não foi possível acompanhar a fila (HTTP ${resposta.status}).`, 'aviso');
                return false;
            }
            const dados = await resposta.json();
            if (dados.mensagem === 'livre') return true;
            await new Promise(resolve => setTimeout(resolve, 1000));
        }
    } catch (erro) {
        logNoConsole(CONSOLE, `Não foi possível acompanhar o estado da fila: ${erro.message}`, 'aviso');
        return false;
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: faz um pedido de cada vez e sempre devolve os botões no fim.
 *
 * INVARIANTES DO DOMÍNIO: clique repetido não vira segundo pedido.
 *
 * COMPORTAMENTO EM CASO DE FALHA: a falha aparece no console e num aviso; sem resposta do servidor, o texto diz que
 * o trabalho pode ter continuado.
 *
 * @param {string} andamento texto mostrado enquanto o pedido corre
 * @param {() => Promise<void>} trabalho
 */
async function umPorVez(andamento, trabalho) {
    if (ocupada !== null || !caminhos().entrada) return;
    ocupada = andamento;
    atualizarBotoes();
    try {
        await trabalho();
    } catch (erro) {
        const texto = erro.semResposta
            ? `A resposta do servidor não chegou (${erro.message}). O trabalho pode continuar: veja o quadro final no console antes de pedir de novo.`
            : erro.message;
        logNoConsole(CONSOLE, texto, 'erro');
        mostrarAlerta(texto, 'erro');
    } finally {
        ocupada = null;
        atualizarBotoes();
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: examina a pasta e mostra a tabela, sem gravar.
 *
 * INVARIANTES DO DOMÍNIO: resposta de uma pasta que já foi trocada na tela é descartada.
 *
 * COMPORTAMENTO EM CASO DE FALHA: quem chama mostra o motivo; a tabela antiga já saiu da tela.
 */
async function examinar() {
    esconderResultado();
    const pedido = caminhos();
    const relatorio = await pedir('examinar', pedido);
    const agora = caminhos();
    if (agora.entrada !== pedido.entrada || agora.saida !== pedido.saida) {
        mostrarAlerta('As pastas mudaram durante o exame. Examine de novo para ver o resultado das atuais.', 'aviso');
        return;
    }
    mostrarResultado(relatorio);
}

/**
 * PROPÓSITO DE NEGÓCIO: pede a geração, espera terminar e avisa com som.
 *
 * INVARIANTES DO DOMÍNIO: a pasta de saída aparece no console assim que o pedido é aceito; o fim só é anunciado com a
 * fila livre.
 *
 * COMPORTAMENTO EM CASO DE FALHA: recusa não é anunciada como início; sem notícia da fila, o texto diz que o fim não
 * foi confirmado.
 */
async function gerar() {
    const estadoDoSom = armarAvisoSonoro();
    esconderResultado();
    const aceite = await pedir('gerar', caminhos());
    logNoConsole(CONSOLE, mensagemDoAviso(estadoDoSom), estadoDoSom === 'armado' ? 'info' : 'aviso');
    logNoConsole(CONSOLE, `${aceite.mensagem} Pasta de saída: ${aceite.saida}`, 'info');
    if (await acompanharConclusao()) {
        mostrarAlerta('A geração da faixa única terminou. Veja no console quantas saíram e quais ficaram de fora.', 'info');
        tocarAvisoSonoro();
    } else {
        const texto = 'Não foi possível confirmar o fim da geração. Ela pode continuar no servidor: espere o quadro final no console antes de começar outra.';
        logNoConsole(CONSOLE, texto, 'aviso');
        mostrarAlerta(texto, 'aviso');
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: carrega a tela 1.6 e liga os botões dela.
 *
 * INVARIANTES DO DOMÍNIO: a tela é carregada uma vez só.
 *
 * COMPORTAMENTO EM CASO DE FALHA: a tela mostra que não carregou, e as outras continuam funcionando.
 */
export async function initFaixaUnica() {
    const painel = document.getElementById('panel-faixa-unica');
    if (!painel || painel.dataset.moduloCarregado === 'true') return;
    try {
        const resposta = await fetch(PAINEL_HTML);
        if (!resposta.ok) throw new Error(`HTTP ${resposta.status}`);
        painel.innerHTML = await resposta.text();
        painel.dataset.moduloCarregado = 'true';
    } catch (erro) {
        console.error('Falha ao carregar a tela da faixa única:', erro);
        painel.innerHTML = '<div class="glass-card"><p class="card-desc">Não foi possível carregar esta tela. Recarregue a página.</p></div>';
        return;
    }
    const mudou = () => { esconderResultado(); atualizarBotoes(); };
    for (const id of ['faixa-unica-entrada', 'faixa-unica-saida']) {
        campo(id).addEventListener('input', mudou);
        campo(id).addEventListener('change', mudou);
    }
    // O Limpar geral (app.js) esvazia os campos sem avisar ninguém.
    painel.querySelector('.btn-clear-form').addEventListener('click', () => setTimeout(mudou, 0));
    campo('form-faixa-unica').addEventListener('submit', (evento) => evento.preventDefault());
    campo('btn-faixa-unica-examinar').addEventListener('click', () =>
        umPorVez('Examinando... Cada arquivo aparece no console assim que fica pronto.', examinar));
    campo('btn-faixa-unica-gerar').addEventListener('click', () =>
        umPorVez('Gerando as faixas... O andamento aparece no console.', gerar));
    atualizarBotoes();
    document.dispatchEvent(new CustomEvent('faixa-unica:painel-carregado'));
}

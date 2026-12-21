/**
 * Tela 1.5: transforma a legenda em imagem (Blu-ray e DVD) em legenda de texto.
 *
 * PROPÓSITO DE NEGÓCIO: a pessoa escolhe a pasta, vê o que vai acontecer com cada arquivo, converte os que marcou e
 * revisa só as falas com dúvida.
 *
 * INVARIANTES DO DOMÍNIO: procurar não grava nada. A lista só vale para a pasta e a obra com que foi feita: mudou o
 * campo, é preciso procurar de novo. Legenda mudada fora do KRONOS não pode ser marcada.
 *
 * COMPORTAMENTO EM CASO DE FALHA: recusa ou servidor fora do ar vira uma frase ao lado do botão usado, e o botão volta.
 */
import { logNoConsole, mostrarAlerta } from '../js/app.js';
import { armarAvisoSonoro, mensagemDoAviso, tocarAvisoSonoro } from '../js/avisoSonoro.js';
import { aviso, botao, comNomes, criar, fixo, icone, pedir, perguntar, quantas } from './elementosOcr.js?v=1.0';
import { lerRascunhos } from './rascunhoOcr.js?v=1.0';
import { ligarRevisao } from './revisaoOcr.js?v=1.0';

const CONSOLE = 'console-legendas-ocr';
const PAGINA_DE_AJUDA = 'etapa-1.5-legendas-em-imagem';

const TIPOS = { PGS: 'Blu-ray (PGS)', VOBSUB: 'DVD (VobSub)' };

/** O ícone e a frase de cada situação, e se o arquivo pode ser marcado para converter. */
const SITUACOES = {
    NOVA: { glifo: 'pending', frase: () => 'Ainda não convertida', converte: true },
    PRONTA: { glifo: 'check_circle', frase: () => 'Pronta', converte: true },
    PARCIAL: { glifo: 'checklist', converte: true,
        frase: ({ pendentes }) => (pendentes ? `Convertida, com ${quantas(pendentes, 'fala', 'falas')} para conferir` : 'Convertida, falta conferir') },
    EDITADA: { glifo: 'edit_note', frase: () => 'Mudada fora do KRONOS', converte: false },
    RECUSADA: { glifo: 'block', frase: () => 'Não dá para converter', converte: false }
};

const elemento = (id) => document.getElementById(id);
const escrever = (texto, tipo = 'info') => logNoConsole(CONSOLE, texto, tipo);
const mesmoPedido = (um, outro) => JSON.stringify(um) === JSON.stringify(outro);

/** A pasta de um caminho que pode ser de um arquivo só. */
const pastaDe = (caminho) => (/\.(sup|idx|sub)$/i.test(caminho) ? caminho.replace(/[\\/][^\\/]*$/, '') : caminho);

/** Botão desligado enquanto a resposta não vem. A trava da obra lê a marca e não o religa no meio. */
function ocupar(alvo, sim) {
    alvo.dataset.emAndamento = String(sim);
    alvo.disabled = sim;
    alvo.setAttribute('aria-busy', String(sim));
}

/**
 * PROPÓSITO DE NEGÓCIO: espera a conversão terminar, para então refazer a lista e avisar com som.
 * INVARIANTES DO DOMÍNIO: o pedido de conversão só entra na fila; quem diz que acabou é a fila livre.
 * COMPORTAMENTO EM CASO DE FALHA: sem conseguir perguntar pela fila, devolve false, e a tela não diz que terminou.
 *
 * @returns {Promise<boolean>} true só quando a fila foi vista livre
 */
async function acompanharConclusao() {
    try {
        for (;;) {
            const resposta = await fetch('/api/pipeline/status', { cache: 'no-store' });
            if (!resposta.ok) {
                escrever(`Não foi possível acompanhar a fila (HTTP ${resposta.status}).`, 'aviso');
                return false;
            }
            const dados = await resposta.json();
            if (dados.mensagem === 'livre') return true;
            await new Promise(resolve => setTimeout(resolve, 1000));
        }
    } catch (erro) {
        escrever(`Não foi possível acompanhar a fila: ${erro.message}`, 'aviso');
        return false;
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: liga a tela: procurar, converter e abrir a revisão.
 * INVARIANTES DO DOMÍNIO: uma busca e uma conversão por vez. Dá para revisar uma legenda enquanto outra é convertida.
 * COMPORTAMENTO EM CASO DE FALHA: página sem o painel não liga nada.
 */
export function initLegendasOcr() {
    const form = elemento('form-legendas-ocr');
    if (!form) return;
    const entrada = elemento('legendas-ocr-entrada');
    const saida = elemento('legendas-ocr-saida');
    const contexto = elemento('legendas-ocr-contexto');
    const topoEhMusica = elemento('legendas-ocr-topo');
    const botaoProcurar = elemento('btn-ocr-procurar');
    const botaoConverter = elemento('btn-ocr-converter');
    const quadro = elemento('ocr-quadro-arquivos');
    const area = elemento('ocr-arquivos-area');
    const avisosDaBusca = elemento('ocr-procurar-avisos');
    const avisosDaConversao = elemento('ocr-converter-avisos');

    /** A última lista: pedido, arquivos, marcados (nomes) e indisponivel. */
    let lista = null;
    /** A conversão em curso: o pedido e os nomes dos arquivos. */
    let conversao = null;
    let procurando = false;
    let refazerDepois = false;
    let saidaSugerida = '';

    const revisao = ligarRevisao({
        registrar: escrever,
        aoSalvar: () => { if (lista) refazerLista(); },
        emConversao: (pasta, nome) => conversao?.pedido.saida === pasta && conversao.nomes.includes(nome)
    });

    const pedidoDosCampos = () => ({
        entrada: entrada.value.trim(), saida: saida.value.trim() || pastaDe(entrada.value.trim()), contexto: contexto.value
    });

    const temRascunho = ({ nome }) => lerRascunhos(lista.pedido.saida, nome).length > 0
        || revisao.temNaoSalva(lista.pedido.saida, nome);

    /* ---------- lista de arquivos ---------- */

    /**
     * PROPÓSITO DE NEGÓCIO: abre a legenda clicada para revisar.
     * INVARIANTES DO DOMÍNIO: um pedido por clique.
     * COMPORTAMENTO EM CASO DE FALHA: o motivo aparece abaixo da lista, e o foco volta ao botão.
     */
    async function abrirRevisao(nome, evento) {
        const clicado = evento.currentTarget;
        clicado.disabled = true;
        const abriu = await revisao.abrir(lista.pedido, nome);
        clicado.disabled = false;
        if (abriu) {
            montarLista();
        } else if (document.activeElement === document.body) {
            clicado.focus();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra um arquivo: o que ele é, em que pé está e o que vai acontecer se for convertido.
     * INVARIANTES DO DOMÍNIO: só tem caixa de marcar o arquivo que pode ser convertido. Legenda mudada fora do KRONOS
     * não abre para revisar.
     * COMPORTAMENTO EM CASO DE FALHA: situação que a tela não conhece aparece sem caixa de marcar.
     */
    function montarArquivo(arquivo, posicao) {
        const { nome, tipo, legenda, situacao, pendentes, explicacao } = arquivo;
        const convertendo = Boolean(conversao) && mesmoPedido(conversao.pedido, lista.pedido) && conversao.nomes.includes(nome);
        const { glifo, frase, converte } = SITUACOES[situacao] || { ...SITUACOES.RECUSADA, frase: () => situacao };
        const id = `ocr-arquivo-${posicao}`;
        const titulo = [icone('document_scanner'), criar('span', { id: `${id}-nome`, class: 'ocr-fixo', translate: 'no' }, nome),
            ` ${TIPOS[tipo] || ''}`];
        const doArquivo = { 'aria-describedby': `${id}-nome` };

        let cabecalho = criar('p', { class: 'ocr-arquivo-nome' }, criar('span', {}, titulo));
        if (converte && !conversao && !lista.indisponivel) {
            const caixa = criar('input', { type: 'checkbox', id, 'aria-describedby': `${id}-estado` });
            caixa.checked = lista.marcados.has(nome);
            caixa.addEventListener('change', () => lista.marcados[caixa.checked ? 'add' : 'delete'](nome));
            cabecalho = criar('label', { class: 'ocr-arquivo-nome', for: id }, caixa, criar('span', {}, titulo));
        }
        const abrir = (rotulo, glifoDoBotao) => criar('div', { class: 'ocr-botoes' },
            botao(rotulo, glifoDoBotao, (evento) => abrirRevisao(nome, evento), doArquivo));
        const acao = convertendo ? null
            : situacao === 'PARCIAL' ? abrir(pendentes ? `Revisar ${quantas(pendentes, 'fala', 'falas')}` : 'Revisar', 'rule')
                : situacao === 'PRONTA' ? abrir('Abrir a legenda pronta', 'visibility') : null;

        return criar('li', { class: 'ocr-arquivo', 'data-situacao': convertendo ? 'CONVERTENDO' : situacao }, cabecalho,
            criar('p', { class: 'ocr-estado', id: `${id}-estado` }, icone(convertendo ? 'sync' : glifo),
                criar('span', {}, convertendo ? 'Convertendo agora' : frase(arquivo))),
            criar('p', { class: 'ocr-ajuda' }, comNomes(explicacao || '', [nome, legenda])),
            acao && temRascunho(arquivo) ? criar('p', { class: 'ocr-ajuda' }, icone('history'),
                'Há decisões sem salvar nesta legenda. Elas voltam quando você abrir.') : null,
            acao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe na tela a lista que veio do servidor.
     * INVARIANTES DO DOMÍNIO: sem o necessário para ler imagens nesta máquina, o botão de converter some, e o motivo fica
     * escrito no lugar dele.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    function montarLista() {
        const { arquivos, indisponivel } = lista;
        elemento('ocr-arquivos-conta').textContent = String(arquivos.length);
        elemento('ocr-arquivos').replaceChildren(...arquivos.map(montarArquivo));
        const daParaConverter = !indisponivel && arquivos.some(({ situacao }) => SITUACOES[situacao]?.converte);
        elemento('ocr-converter-acoes').hidden = !daParaConverter;
        conferirCampos();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede converter ou revisar com uma lista que não é mais a da pasta escrita no campo.
     * INVARIANTES DO DOMÍNIO: voltar o campo ao que era religa a lista.
     * COMPORTAMENTO EM CASO DE FALHA: sem lista, não faz nada.
     */
    function conferirCampos() {
        if (!lista) return;
        const mudou = !mesmoPedido(lista.pedido, pedidoDosCampos());
        area.disabled = mudou;
        elemento('ocr-lista-velha').hidden = !mudou;
    }

    /** O que a pessoa precisa saber sobre a pasta, além da lista. */
    const avisosDaPasta = ({ indisponivel, avisoObra, pastasDentro }) => [
        indisponivel ? aviso('erro', `Não dá para converter nesta máquina: ${indisponivel}`) : null,
        avisoObra ? aviso('aviso', avisoObra) : null,
        pastasDentro ? aviso('info', `Esta pasta tem ${quantas(pastasDentro, 'pasta', 'pastas')} dentro. O KRONOS não olha dentro `
            + 'delas: para converter o que houver lá, escolha cada uma.') : null
    ].filter(Boolean);

    /**
     * PROPÓSITO DE NEGÓCIO: procura as legendas em imagem da pasta e mostra a lista.
     * INVARIANTES DO DOMÍNIO: resposta de campos que já mudaram é jogada fora. Ao refazer a lista sozinha, o que a
     * pessoa marcou continua marcado, menos o arquivo que mudou de situação.
     * COMPORTAMENTO EM CASO DE FALHA: a lista anterior fica como estava.
     *
     * @param {object} pedido
     * @param {boolean} sozinha a tela está refazendo a lista, sem a pessoa pedir
     */
    async function procurar(pedido, sozinha = false) {
        if (procurando) {
            refazerDepois = refazerDepois || sozinha;
            return;
        }
        procurando = true;
        if (!sozinha) {
            ocupar(botaoProcurar, true);
            avisosDaBusca.replaceChildren(aviso('info', 'Procurando legendas em imagem...'));
        }
        const { dados, erro } = await pedir('examinar', pedido);
        procurando = false;
        if (!sozinha) {
            ocupar(botaoProcurar, false);
            avisosDaBusca.replaceChildren();
        }
        if (erro) {
            avisosDaBusca.replaceChildren(aviso('erro', sozinha ? 'Não consegui atualizar a lista. ' : '', erro));
            if (!sozinha) botaoProcurar.focus();
        } else if (sozinha ? !lista || !mesmoPedido(lista.pedido, pedido) : !mesmoPedido(pedido, pedidoDosCampos())) {
            if (!sozinha) avisosDaBusca.replaceChildren(aviso('aviso', 'Você mudou os campos durante a busca. Procure de novo.'));
        } else {
            mostrarResposta(pedido, dados, sozinha);
        }
        if (refazerDepois) {
            refazerDepois = false;
            if (lista) await procurar(lista.pedido, true);
        }
    }

    function mostrarResposta(pedido, dados, sozinha) {
        const antes = new Map(sozinha ? lista.arquivos.map(({ nome, situacao }) => [nome, situacao]) : []);
        const continuaMarcado = ({ nome, situacao, marcado }) => (antes.get(nome) === situacao ? lista.marcados.has(nome) : marcado);
        lista = { pedido, arquivos: dados.arquivos, indisponivel: dados.indisponivel,
            marcados: new Set(dados.arquivos.filter(continuaMarcado).map(({ nome }) => nome)) };
        quadro.hidden = !dados.arquivos.length;
        const avisos = avisosDaPasta(dados);
        if (!dados.arquivos.length) {
            avisosDaBusca.replaceChildren(aviso('aviso', 'Não achei legenda em imagem nesta pasta. O KRONOS lê .sup (Blu-ray) e '
                + '.idx com o .sub de mesmo nome ao lado (DVD). Se a legenda ainda está dentro do vídeo, tire-a antes na etapa 1.2.'),
                ...avisos);
            if (!sozinha) botaoProcurar.focus();
            return;
        }
        elemento('ocr-arquivos-avisos').replaceChildren(...avisos);
        if (!sozinha) avisosDaConversao.replaceChildren();
        montarLista();
        if (!sozinha) elemento('ocr-arquivos-titulo').focus();
    }

    const refazerLista = () => procurar(lista.pedido, true);

    /* ---------- conversão ---------- */

    /**
     * PROPÓSITO DE NEGÓCIO: converte os arquivos marcados.
     * INVARIANTES DO DOMÍNIO: arquivo com decisão sem salvar pede confirmação antes. Enquanto converte, não há caixa para
     * marcar nem segundo pedido.
     * COMPORTAMENTO EM CASO DE FALHA: recusa ou fim não confirmado é dito, e a tela volta a aceitar pedido.
     */
    async function converter(confirmado = false) {
        if (conversao || procurando) return;
        const { pedido, arquivos, marcados } = lista;
        const escolhidos = arquivos.filter(({ nome }) => marcados.has(nome));
        const nomes = escolhidos.map(({ nome }) => nome);
        if (!nomes.length) {
            avisosDaConversao.replaceChildren(aviso('aviso', 'Marque pelo menos um arquivo para converter.'));
            return;
        }
        const comRascunho = escolhidos.filter(temRascunho);
        if (comRascunho.length && !confirmado) {
            perguntar(avisosDaConversao, ['Há decisões sem salvar em ', ...comRascunho.flatMap(({ nome }, posicao) =>
                [posicao ? ', ' : null, fixo(nome)]), '. Depois de converter de novo, só voltam as decisões das falas que saírem '
                + 'iguais. Para não perder nenhuma, salve a revisão antes.'], [
                { rotulo: 'Não converter agora', icone: 'close', acao: () => botaoConverter.focus() },
                { rotulo: 'Converter mesmo assim', icone: 'play_arrow', acao: () => converter(true) }
            ]);
            return;
        }

        conversao = { pedido, nomes };
        ocupar(botaoConverter, true);
        montarLista();
        const somDaMaquina = armarAvisoSonoro();
        escrever(mensagemDoAviso(somDaMaquina), somDaMaquina === 'armado' ? 'info' : 'aviso');
        escrever(`Pedindo a conversão de ${quantas(nomes.length, 'arquivo', 'arquivos')}: ${nomes.join(', ')}`);
        const andamento = aviso('info', `Convertendo ${quantas(nomes.length, 'arquivo', 'arquivos')}. O andamento aparece no console, `
            + 'no fim desta tela. Enquanto isso, você pode revisar outra legenda.');
        avisosDaConversao.replaceChildren(andamento);
        const { codigo, erro } = await pedir('converter', { ...pedido, topoEhMusica: topoEhMusica.checked, arquivos: nomes });
        if (erro) {
            escrever(`A conversão não começou. ${erro}`, 'erro');
            liberar(aviso('erro', codigo === 0 ? '' : 'A conversão não começou. ', ...comNomes(erro, nomes)));
            return;
        }
        if (await acompanharConclusao()) {
            escrever('Fim da conversão. O relatório acima diz o que saiu de cada arquivo.');
            mostrarAlerta('Conversão das legendas em imagem encerrada. Confira a lista.', 'info');
            tocarAvisoSonoro();
            liberar(aviso('info', 'A conversão terminou. A lista acima mostra o que falta conferir, e o relatório está no console.'));
            revisao.avisarConvertidas(pedido.saida, nomes);
            if (lista && mesmoPedido(lista.pedido, pedido)) await refazerLista();
        } else {
            mostrarAlerta('Não consegui confirmar o fim da conversão. Veja o console.', 'aviso');
            liberar(aviso('aviso', 'Não consegui saber se a conversão terminou; ela pode continuar no KRONOS. Espere o relatório '
                + 'aparecer no console e procure de novo.'));
        }
    }

    function liberar(ultimoAviso) {
        conversao = null;
        ocupar(botaoConverter, false);
        avisosDaConversao.replaceChildren(ultimoAviso);
        if (lista) montarLista();
    }

    /* ---------- ligações ---------- */

    form.addEventListener('submit', (evento) => {
        evento.preventDefault();
        procurar(pedidoDosCampos());
    });
    botaoConverter.addEventListener('click', () => converter());

    entrada.addEventListener('input', () => {
        if (!saida.value.trim() || saida.value === saidaSugerida) {
            saidaSugerida = pastaDe(entrada.value.trim());
            saida.value = saidaSugerida;
        }
    });
    [entrada, saida].forEach(campo => campo.addEventListener('input', conferirCampos));
    contexto.addEventListener('change', conferirCampos);

    // O botão Limpar é da página inteira e só mexe em texto e obra: o resto da tela é zerado aqui, depois dele.
    form.querySelector('.btn-clear-form').addEventListener('click', () => setTimeout(() => {
        topoEhMusica.checked = false;
        saidaSugerida = '';
        lista = null;
        quadro.hidden = true;
        avisosDaBusca.replaceChildren();
    }));

    elemento('link-ocr-ajuda').addEventListener('click', (evento) => {
        evento.preventDefault();
        elemento('btn-menu-documentacao').click();
        document.querySelector(`.doc-nav-item[data-pagina="${PAGINA_DE_AJUDA}"]`).click();
    });
}

/**
 * Quadro "Falas sem tradução" da tela 2.3.
 *
 * PROPÓSITO DE NEGÓCIO: a pessoa vê as falas que o modelo não traduziu, escreve a tradução, e a legenda final sai sem rodar a
 * 2.1 de novo.
 *
 * INVARIANTES DO DOMÍNIO: quem decide o que pode ser guardado é o servidor. O texto da legenda entra na página só como texto,
 * nunca como HTML. O que a pessoa escreveu só sai do campo depois que o servidor confirmou, e com texto por guardar o navegador
 * pergunta antes de fechar a página. Só vai para o servidor a fala que ela viu: a do episódio recolhido, mesmo com o campo já
 * preenchido, não vai. A fala guardada pode ser corrigida até a lista ser mostrada de novo.
 *
 * COMPORTAMENTO EM CASO DE FALHA: toda recusa vira uma frase no quadro, com o que fazer em seguida; o que não foi guardado
 * continua na tela.
 */
import { mensagemDoErro } from '../js/app.js';

const ROTA_FALAS = '/api/corrigir-cache/pendentes';
const ROTA_LEGENDA = '/api/traduzir/publicar-do-cache';

/** Até quantas falas a lista abre todos os episódios; acima disso cada um abre quando a pessoa clica. */
const ABRE_TUDO_ATE = 30;

const DICA_CAMPO = 'Escreva só o que aparece na tela. Enter quebra a linha. A formatação da fala volta sozinha.';
const DICA_TRECHO = 'A cor ou o tamanho muda no meio desta fala. Traduza cada trecho no campo dele.';
const DICA_CORRIGIR = 'Reabre esta fala para acertar o texto. Depois clique em Guardar e gerar: a legenda final sai de novo, com a correção.';
const DICA_INGLES = 'Use quando o inglês já está certo, como num nome. A fala conta como pronta e nenhuma etapa automática a muda.';

/** O ícone de cada tipo de aviso, para o tipo não depender só da cor. */
const ICONE_DO_AVISO = { info: 'info', sucesso: 'check_circle', aviso: 'warning', erro: 'error' };

let sequencia = 0;

/**
 * PROPÓSITO DE NEGÓCIO: cria um elemento da lista.
 * INVARIANTES DO DOMÍNIO: filho que é texto entra como texto, e nunca é lido como HTML.
 * COMPORTAMENTO EM CASO DE FALHA: filho nulo é ignorado.
 */
function criar(nome, atributos, ...filhos) {
    const elemento = document.createElement(nome);
    Object.entries(atributos || {}).forEach(([atributo, valor]) => elemento.setAttribute(atributo, valor));
    elemento.append(...filhos.filter(filho => filho !== null));
    return elemento;
}

/**
 * PROPÓSITO DE NEGÓCIO: o ícone que vem antes de um rótulo ou de um aviso.
 * INVARIANTES DO DOMÍNIO: só reforça o texto: o leitor de tela e o tradutor da página o ignoram.
 * COMPORTAMENTO EM CASO DE FALHA: não lança.
 */
const icone = (nome) => criar('span', { class: 'material-symbols-outlined icone-rotulo', 'aria-hidden': 'true', translate: 'no' }, nome);

/**
 * PROPÓSITO DE NEGÓCIO: "1 fala" ou "3 falas".
 * INVARIANTES DO DOMÍNIO: só 1 é singular.
 * COMPORTAMENTO EM CASO DE FALHA: não lança.
 */
const quantas = (numero, uma, varias) => `${numero} ${numero === 1 ? uma : varias}`;

/**
 * PROPÓSITO DE NEGÓCIO: manda um pedido ao servidor.
 * INVARIANTES DO DOMÍNIO: a recusa volta com o código, porque a tela reage de um jeito a cada um.
 * COMPORTAMENTO EM CASO DE FALHA: servidor fora do ar lança; recusa volta com a frase dele.
 *
 * @returns {Promise<{dados?: object, codigo?: number, erro?: string}>}
 */
async function pedir(rota, corpo) {
    const resposta = await fetch(rota, corpo === undefined ? { cache: 'no-store' } : {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(corpo)
    });
    const texto = await resposta.text();
    return resposta.ok ? { dados: JSON.parse(texto) }
        : { codigo: resposta.status, erro: mensagemDoErro(texto, `O servidor respondeu com o código ${resposta.status}.`) };
}

/**
 * PROPÓSITO DE NEGÓCIO: liga o quadro.
 * INVARIANTES DO DOMÍNIO: a pasta e a obra são as da tela, lidas no clique em Mostrar; guardar e gerar usam a pasta da lista que
 * está à vista, e não a que estiver escrita no campo depois.
 * COMPORTAMENTO EM CASO DE FALHA: página sem o quadro não liga nada.
 *
 * @param {function(): {entrada: string, contextoId: string}} montarRequisicao a pasta e a obra escolhidas na tela
 */
export function initFalasSemTraducao(montarRequisicao) {
    const quadro = document.getElementById('quadro-falas');
    if (!quadro) return;
    const situacao = document.getElementById('falas-situacao');
    const lista = document.getElementById('falas-lista');
    const resultado = document.getElementById('falas-resultado');
    const linhaGuardar = document.getElementById('falas-linha-guardar');
    const linhaGerar = document.getElementById('falas-linha-gerar');
    const nomesCompletos = document.getElementById('falas-completos');
    const botoes = ['btn-falas-mostrar', 'btn-falas-guardar', 'btn-falas-gerar'].map(id => document.getElementById(id));

    /** A pasta da lista à vista. */
    let entrada = '';
    let episodios = [];
    let completos = [];
    let trabalhando = false;
    /** O que a pessoa escreveu e ainda não guardou, para não se perder quando a lista é mostrada de novo. */
    const rascunhos = new Map();

    /**
     * PROPÓSITO DE NEGÓCIO: identifica uma fala entre uma lista e outra.
     * INVARIANTES DO DOMÍNIO: pasta, episódio e o inglês dela.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const chave = (episodio, fala) => JSON.stringify([entrada, episodio.cache, fala.original]);

    /**
     * PROPÓSITO DE NEGÓCIO: escreve uma linha com o que aconteceu.
     * INVARIANTES DO DOMÍNIO: entra na região que o leitor de tela anuncia.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const dizer = (texto, tipo = 'info') => {
        resultado.append(criar('p', { class: `falas-aviso falas-aviso-${tipo}` }, icone(ICONE_DO_AVISO[tipo]), ' ', texto));
    };

    /**
     * PROPÓSITO DE NEGÓCIO: escreve o resumo da lista.
     * INVARIANTES DO DOMÍNIO: substitui o anterior; vazio apaga.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const resumir = (texto) => situacao.replaceChildren(...(texto ? [icone('info'), ` ${texto}`] : []));

    /**
     * PROPÓSITO DE NEGÓCIO: o que está escrito numa fala agora.
     * INVARIANTES DO DOMÍNIO: um texto por campo, e a caixa de manter em inglês.
     * COMPORTAMENTO EM CASO DE FALHA: só vale para fala já montada na tela.
     */
    const escrito = (fala) => ({ textos: fala.campos.map(campo => campo.value), ingles: fala.manter.checked });

    /**
     * PROPÓSITO DE NEGÓCIO: guarda à parte o que está escrito na tela e ainda não foi guardado no cache.
     * INVARIANTES DO DOMÍNIO: só a fala em que a pessoa mexeu; a que ela esvaziou também conta, senão o texto antigo voltaria.
     * COMPORTAMENTO EM CASO DE FALHA: episódio que nunca foi aberto não tem campo e é pulado.
     *
     * @returns {string[]} um aviso, com o texto, para cada correção por guardar: a fala já guardada não volta na lista nova
     */
    const anotarRascunhos = () => {
        const correcoes = [];
        episodios.forEach(episodio => episodio.falas.filter(fala => fala.linha).forEach(fala => {
            const agora = escrito(fala);
            if (JSON.stringify(agora) === fala.semMexer) {
                rascunhos.delete(chave(episodio, fala));
            } else if (fala.gravado === undefined) {
                rascunhos.set(chave(episodio, fala), agora);
            } else {
                correcoes.push(`${episodio.nome}: a fala "${fala.ingles}" já foi guardada e não volta para a lista. O texto que estava `
                    + `no campo era: ${agora.textos.join(' / ')}`);
            }
        }));
        return correcoes;
    };

    /**
     * PROPÓSITO DE NEGÓCIO: monta um campo de tradução com o rótulo e a dica.
     * INVARIANTES DO DOMÍNIO: a fala inteira tem um campo; a que muda de formatação no meio tem um por trecho, com o inglês dele.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const montarCampo = (fala, trecho, posicao, idIngles) => {
        const id = `fala-${++sequencia}`;
        const campo = criar('textarea', { id, rows: '2', lang: 'pt-BR', spellcheck: 'true', 'aria-describedby': idIngles });
        const unico = fala.trechos.length === 1;
        const rotulo = criar('label', { for: id, 'data-tooltip': unico ? DICA_CAMPO : DICA_TRECHO },
            icone('translate'), unico ? ' Tradução' : ` Trecho ${posicao + 1} de ${fala.trechos.length}: `,
            unico ? null : criar('span', { translate: 'no', lang: 'en' }, trecho));
        fala.campos.push(campo);
        return criar('div', { class: 'form-group' }, rotulo, campo);
    };

    /**
     * PROPÓSITO DE NEGÓCIO: monta a linha de uma fala: o que ajuda a traduzir e os campos para escrever.
     * INVARIANTES DO DOMÍNIO: o texto da legenda não passa pelo tradutor da página. O que a pessoa já tinha escrito volta; sem
     * isso, entra o texto que a legenda já tem no lugar do inglês.
     * COMPORTAMENTO EM CASO DE FALHA: o que não se sabe aparece como não registrado.
     */
    const montarFala = (episodio, fala) => {
        const idIngles = `fala-${++sequencia}`;
        fala.campos = [];
        const contexto = criar('dl', { class: 'falas-contexto' });
        const dado = (rotulo, texto, atributos) => texto && contexto.append(criar('div', {},
            criar('dt', {}, rotulo), criar('dd', atributos || {}, texto)));
        dado('Horário', fala.horario || 'horário não registrado');
        dado('Antes', fala.antes, { translate: 'no' });
        dado('Inglês', fala.ingles, { translate: 'no', lang: 'en', id: idIngles, class: 'falas-ingles' });
        dado('Depois', fala.depois, { translate: 'no' });
        dado('Na legenda', fala.preenchidos.length ? null : fala.naLegenda, { translate: 'no' });
        dado('Por que ficou sem tradução', fala.motivo || 'motivo não registrado');

        const escrita = criar('div', { class: 'falas-escrita' });
        fala.trechos.forEach((trecho, posicao) => escrita.append(montarCampo(fala, trecho, posicao, idIngles)));
        const nota = texto => escrita.append(criar('p', { class: 'falas-nota' }, texto));
        if (!fala.trechos.length) {
            nota('Texto montado letra a letra: não dá para escrever aqui. Rode a 2.1 de novo ou marque Manter em inglês.');
        }
        if (fala.preenchidos.length) {
            nota('O campo já vem com o texto que está na legenda. Confira e guarde.');
        }
        if (fala.indices.length > 1) {
            nota(`Aparece ${fala.indices.length} vezes neste episódio; a tradução vale para todas.`);
        }
        const idCaixa = `fala-${++sequencia}`;
        fala.manter = criar('input', { type: 'checkbox', id: idCaixa, 'aria-describedby': idIngles });
        escrita.append(criar('div', { class: 'form-group' }, criar('label', { for: idCaixa, class: 'checkbox-label' }, fala.manter,
            ' ', icone('lock'), ' Manter em inglês ', criar('span', { class: 'help-icon', 'data-tooltip': DICA_INGLES }, '?'))));
        fala.problema = criar('p', { class: 'falas-nota falas-problema', id: `fala-${++sequencia}`, hidden: '' });
        escrita.append(fala.problema);

        const escrever = ({ textos, ingles }) => {
            fala.campos.forEach((campo, posicao) => { campo.value = textos[posicao] || ''; });
            fala.manter.checked = ingles;
        };
        escrever({ textos: fala.preenchidos, ingles: false });
        fala.semMexer = JSON.stringify(escrito(fala));
        const rascunho = rascunhos.get(chave(episodio, fala));
        if (rascunho) escrever(rascunho);
        const acertarCampos = () => fala.campos.forEach(campo => { campo.disabled = fala.manter.checked; });
        fala.manter.addEventListener('change', acertarCampos);
        acertarCampos();
        fala.linha = criar('li', { class: 'falas-fala' }, contexto, escrita);
        return fala.linha;
    };

    /**
     * PROPÓSITO DE NEGÓCIO: escreve quantas falas faltam no título de um episódio.
     * INVARIANTES DO DOMÍNIO: a que já foi guardada não conta.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const contar = (episodio) => {
        const faltam = episodio.falas.filter(fala => !fala.guardada).length;
        episodio.conta.textContent = faltam ? quantas(faltam, 'fala', 'falas') : 'nada falta';
    };

    /**
     * PROPÓSITO DE NEGÓCIO: abre um episódio, montando as falas dele na primeira vez.
     * INVARIANTES DO DOMÍNIO: abrir de novo não monta outra vez, para não apagar o que foi escrito.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const abrir = (episodio) => {
        episodio.caixa.open = true;
        if (!episodio.montado) {
            episodio.montado = true;
            episodio.caixa.append(criar('ol', { class: 'falas-lista' }, ...episodio.falas.map(fala => montarFala(episodio, fala))));
        }
    };

    /**
     * PROPÓSITO DE NEGÓCIO: monta um episódio da lista, recolhido.
     * INVARIANTES DO DOMÍNIO: as falas só são montadas quando ele abre: a lista de todas as obras passa de 300.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const montarEpisodio = (episodio) => {
        episodio.conta = criar('span', { class: 'falas-conta' });
        episodio.caixa = criar('details', { class: 'falas-episodio' }, criar('summary', {},
            icone('movie'), ' ', criar('span', { class: 'falas-nome', translate: 'no' }, episodio.nome), ' ', episodio.conta));
        episodio.caixa.addEventListener('toggle', () => { if (episodio.caixa.open) abrir(episodio); });
        contar(episodio);
        return episodio.caixa;
    };

    /**
     * PROPÓSITO DE NEGÓCIO: mostra os botões que têm o que fazer e diz de quais episódios só falta a legenda.
     * INVARIANTES DO DOMÍNIO: botão sem nada para fazer não aparece.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const acertarBotoes = () => {
        linhaGuardar.hidden = !episodios.length;
        linhaGerar.hidden = !completos.length;
        nomesCompletos.replaceChildren(...completos.map(episodio => criar('li', {}, episodio.nome)));
    };

    /**
     * PROPÓSITO DE NEGÓCIO: faz uma operação do quadro de cada vez.
     * INVARIANTES DO DOMÍNIO: o segundo clique não faz nada enquanto o primeiro não acaba. Os botões continuam no lugar e com o
     * foco, só marcados como indisponíveis.
     * COMPORTAMENTO EM CASO DE FALHA: servidor fora do ar vira uma frase, e os botões voltam.
     */
    const umaDeCadaVez = (operacao) => async () => {
        if (trabalhando) return;
        trabalhando = true;
        botoes.forEach(botao => botao.setAttribute('aria-disabled', 'true'));
        resultado.replaceChildren();
        try {
            await operacao();
        } catch (erro) {
            dizer(`O KRONOS não respondeu (${erro.message}). O que você escreveu continua na tela. Clique em Mostrar para ver o que `
                + 'já foi guardado.', 'erro');
        } finally {
            trabalhando = false;
            botoes.forEach(botao => botao.removeAttribute('aria-disabled'));
        }
    };

    /**
     * PROPÓSITO DE NEGÓCIO: procura e mostra as falas sem tradução.
     * INVARIANTES DO DOMÍNIO: não altera nada no disco. O que a pessoa escreveu e não guardou volta para o campo, com o episódio
     * aberto. Só diz que não falta nada quando conferiu algum cache.
     * COMPORTAMENTO EM CASO DE FALHA: recusa do servidor deixa a lista que já estava na tela.
     */
    const mostrar = async () => {
        const pedido = montarRequisicao();
        resumir('Procurando…');
        const resposta = await pedir(`${ROTA_FALAS}?${new URLSearchParams(pedido)}`).finally(() => resumir(''));
        if (resposta.erro) {
            dizer(resposta.erro, 'erro');
            return;
        }
        anotarRascunhos().forEach(aviso => dizer(aviso, 'aviso'));
        entrada = pedido.entrada;
        ({ episodios, completos } = resposta.dados);
        [...episodios, ...completos].forEach(episodio => { episodio.nome = `${episodio.obra}: ${episodio.episodio}`; });
        lista.replaceChildren(...episodios.map(montarEpisodio));
        const falas = episodios.reduce((soma, episodio) => soma + episodio.falas.length, 0);
        episodios.filter(episodio => falas <= ABRE_TUDO_ATE || episodio.falas.some(fala => rascunhos.has(chave(episodio, fala))))
            .forEach(abrir);
        acertarBotoes();
        const outros = episodios.length ? 'Outros ' : '';
        resumir((falas
            ? `${quantas(falas, 'fala', 'falas')} sem tradução em ${quantas(episodios.length, 'episódio', 'episódios')}.`
            : resposta.dados.caches
                ? `Nenhuma fala sem tradução: ${quantas(resposta.dados.caches, 'cache conferido', 'caches conferidos')}.`
                : 'Não encontrei cache para conferir. Veja a obra e a pasta escolhidas no alto da tela.')
            + (completos.length === 1 ? ` ${outros ? 'Outro' : 'Um'} episódio está completo e só falta gerar a legenda.` : '')
            + (completos.length > 1 ? ` ${outros}${completos.length} episódios estão completos e só falta gerar a legenda.` : ''));
        resposta.dados.falhas.forEach(falha => dizer(`Não consegui abrir ${falha}. Os outros estão na lista.`, 'aviso'));
    };

    /**
     * PROPÓSITO DE NEGÓCIO: gera a legenda final de um episódio completo e diz o que aconteceu.
     * INVARIANTES DO DOMÍNIO: episódio completo sem legenda gerada continua na lista dos completos, para tentar de novo.
     * COMPORTAMENTO EM CASO DE FALHA: toda situação em que a legenda não sai tem a frase dela, com o que fazer.
     *
     * @returns {Promise<boolean>} false quando o KRONOS está ocupado e não adianta continuar com os outros
     */
    const gerar = async (episodio) => {
        const { dados, codigo, erro } = await pedir(ROTA_LEGENDA, { entrada, cache: episodio.cache });
        const nome = episodio.nome;
        completos = completos.filter(outro => outro !== episodio);
        if (dados?.situacao === 'GERADA') {
            dizer(`${nome}: legenda final gerada em ${dados.legenda}. A parcial, se havia uma, continua na pasta.`, 'sucesso');
            if (dados.comOutroTexto) {
                dizer(`${nome}: ${quantas(dados.comOutroTexto, 'fala ficou', 'falas ficaram')} com o texto que você mudou direto na `
                    + 'legenda, e não com o que está guardado no cache.', 'aviso');
            }
            dados.avisos.forEach(aviso => dizer(aviso, 'aviso'));
            return true;
        }
        if (dados?.situacao !== 'FALTAM_FALAS') completos.push(episodio);
        const guardadas = `${nome}: as falas estão guardadas`;
        const antesDa21 = 'Se você já corrigiu esta obra à mão, marque antes essas correções (página Solução de problemas): '
            + 'sem a marca, a 2.1 pode trocá-las.';
        dizer({
            FALTAM_FALAS: `${nome}: ainda falta tradução no cache. Clique em Mostrar para ver a lista de agora.`,
            SEM_COPIA: `${guardadas}. O KRONOS não tem cópia da última legenda publicada; rode a 2.1 uma vez para gerar `
                + `a final. ${antesDa21}`,
            LEGENDA_FORA: `${guardadas}, mas a última legenda não está mais em ${dados?.legenda}. Ligue o disco, ou devolva o `
                + 'arquivo, e clique em Gerar a legenda final.',
            NAO_CORRESPONDE: `${nome}: a última legenda publicada não corresponde a este cache. Rode a 2.1 para gerar a final. ${antesDa21}`
        }[dados?.situacao] || `${guardadas}. ${erro}`, 'aviso');
        return codigo !== 409;
    };

    /**
     * PROPÓSITO DE NEGÓCIO: o que a pessoa decidiu sobre uma fala, no formato que o servidor recebe.
     * INVARIANTES DO DOMÍNIO: campo em branco não é decisão, menos na fala reaberta, para ela não parecer guardada. A correção
     * leva o texto que estava no cache. Quem confere se os trechos estão completos é o servidor.
     * COMPORTAMENTO EM CASO DE FALHA: fala guardada, ou que não foi vista, devolve nulo.
     */
    const decisao = (fala) => {
        if (!fala.linha || fala.guardada) return null;
        const { textos, ingles } = escrito(fala);
        return ingles || fala.gravado !== undefined || textos.some(texto => texto.trim())
            ? { indices: fala.indices, original: fala.original, trechos: textos, manterEmIngles: ingles, guardado: fala.gravado } : null;
    };

    /**
     * PROPÓSITO DE NEGÓCIO: mostra na própria fala por que ela não foi guardada.
     * INVARIANTES DO DOMÍNIO: sem problema, a marca some.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const marcarProblema = (fala, texto) => {
        fala.problema.textContent = texto || '';
        fala.problema.hidden = !texto;
        fala.campos.forEach(campo => campo.setAttribute('aria-invalid', String(Boolean(texto))));
    };

    /**
     * PROPÓSITO DE NEGÓCIO: fecha os campos de uma fala, ou os abre de novo.
     * INVARIANTES DO DOMÍNIO: a aparência acompanha o estado.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const fechar = (fala, fechada) => {
        fala.guardada = fechada;
        fala.campos.forEach(campo => { campo.readOnly = fechada; });
        fala.manter.disabled = fechada;
        fala.linha.classList.toggle('falas-fala-guardada', fechada);
    };

    /**
     * PROPÓSITO DE NEGÓCIO: deixa a fala guardada à vista, sem os campos abertos, com o botão para corrigir um erro de digitação.
     * INVARIANTES DO DOMÍNIO: só depois que o servidor confirmou; o texto que ele gravou fica na fala, porque a correção só vale
     * sobre ele. Quem reabre a fala já cai no lugar de escrever.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const marcarGuardada = (fala, gravado) => {
        fala.gravado = gravado;
        fala.semMexer = JSON.stringify(escrito(fala));
        fechar(fala, true);
        const corrigir = criar('button', { type: 'button', class: 'btn btn-secondary', 'aria-label': `Corrigir: ${fala.ingles}`,
            'data-tooltip': DICA_CORRIGIR }, icone('edit'), ' Corrigir');
        const marca = criar('div', { class: 'falas-guardada' }, criar('p', { class: 'falas-nota' }, icone('check_circle'), ' Guardada'), corrigir);
        corrigir.addEventListener('click', () => {
            marca.remove();
            fechar(fala, false);
            (fala.campos.find(campo => !campo.disabled) || fala.manter).focus();
        });
        fala.linha.querySelector('.falas-escrita').prepend(marca);
    };

    /**
     * PROPÓSITO DE NEGÓCIO: guarda as falas escritas de um episódio e, se não falta mais nada, gera a legenda final.
     * INVARIANTES DO DOMÍNIO: a versão do episódio passa a ser a que o servidor gravou, para a próxima vez valer.
     * COMPORTAMENTO EM CASO DE FALHA: com uma fala recusada nada do episódio é guardado, e cada uma mostra o problema dela.
     *
     * @returns {Promise<boolean>} false quando o KRONOS está ocupado e não adianta continuar com os outros
     */
    const guardarEpisodio = async (episodio, escritas) => {
        escritas.forEach(({ fala }) => marcarProblema(fala, null));
        const { dados, codigo, erro } = await pedir(ROTA_FALAS, {
            entrada, cache: episodio.cache, versao: episodio.versao, falas: escritas.map(escrita => escrita.decisao)
        });
        if (erro) {
            dizer(`${episodio.nome}: ${erro}`, 'erro');
            return codigo !== 409;
        }
        if (dados.recusas.length) {
            dados.recusas.forEach(recusa => marcarProblema(
                escritas.find(({ fala }) => fala.indices[0] === recusa.indice).fala, recusa.mensagem));
            dizer(`${episodio.nome}: nada foi guardado. Acerte ${quantas(dados.recusas.length, 'fala marcada', 'falas marcadas')} `
                + 'e guarde de novo.', 'erro');
            return true;
        }
        episodio.versao = dados.versao;
        escritas.forEach(({ fala }, posicao) => marcarGuardada(fala, dados.gravados[posicao]));
        contar(episodio);
        const guardadas = quantas(escritas.length, 'fala guardada', 'falas guardadas');
        if (dados.faltam) {
            dizer(`${episodio.nome}: ${guardadas}. Ainda ${dados.faltam === 1 ? 'falta' : 'faltam'} ${dados.faltam}, e a legenda `
                + 'final não foi gerada.');
            return true;
        }
        dizer(`${episodio.nome}: ${guardadas}.`);
        return gerar(episodio);
    };

    /**
     * PROPÓSITO DE NEGÓCIO: guarda tudo o que foi escrito, um episódio de cada vez.
     * INVARIANTES DO DOMÍNIO: o que falha num episódio não impede os outros, menos quando o KRONOS está ocupado.
     * COMPORTAMENTO EM CASO DE FALHA: com fala recusada, o foco vai para o primeiro campo a acertar.
     */
    const guardar = async () => {
        const comEscrita = episodios.map(episodio => ({ episodio, escritas: episodio.falas
            .map(fala => ({ fala, decisao: decisao(fala) })).filter(escrita => escrita.decisao) }))
            .filter(({ escritas }) => escritas.length);
        if (!comEscrita.length) {
            dizer('Escreva ao menos uma tradução ou marque Manter em inglês.', 'aviso');
        }
        for (const { episodio, escritas } of comEscrita) {
            if (!await guardarEpisodio(episodio, escritas)) break;
        }
        acertarBotoes();
        lista.querySelector('[aria-invalid="true"]')?.focus();
    };

    /**
     * PROPÓSITO DE NEGÓCIO: gera a legenda final de todos os episódios completos da lista.
     * INVARIANTES DO DOMÍNIO: são os que estão escritos na tela, e não os que existirem na hora do clique.
     * COMPORTAMENTO EM CASO DE FALHA: com o KRONOS ocupado para no primeiro; os outros continuam na lista.
     */
    const gerarCompletos = async () => {
        for (const episodio of [...completos]) {
            if (!await gerar(episodio)) break;
        }
        acertarBotoes();
    };

    [mostrar, guardar, gerarCompletos].forEach((operacao, posicao) =>
        botoes[posicao].addEventListener('click', umaDeCadaVez(operacao)));
    window.addEventListener('beforeunload', (evento) => {
        const correcoes = anotarRascunhos();
        if (rascunhos.size || correcoes.length) evento.preventDefault();
    });
}

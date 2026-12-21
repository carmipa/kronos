/**
 * Revisão das falas lidas da imagem, na tela 1.5.
 *
 * PROPÓSITO DE NEGÓCIO: a pessoa compara a imagem com o texto lido, acerta o que saiu errado e termina a legenda sem
 * abrir outro programa.
 *
 * INVARIANTES DO DOMÍNIO: nada é gravado no servidor antes do botão Salvar, e tudo pode ser desfeito até lá. A
 * legenda à vista guarda a pasta e a obra com que foi aberta: mudar os campos no alto da tela não muda onde ela
 * salva. Decisão não salva fica num rascunho deste navegador.
 *
 * COMPORTAMENTO EM CASO DE FALHA: recusa, legenda que mudou no disco e servidor fora do ar viram uma frase com o que
 * fazer, e as decisões continuam na tela.
 */
import { criarRevisao, escreverTempo } from './decisoesOcr.js?v=1.0';
import { apagarRascunhos, guardarRascunho, lerRascunhos } from './rascunhoOcr.js?v=1.0';
import { aviso, botao, comNomes, criar, fixo, icone, pedir, perguntar, quantas } from './elementosOcr.js?v=1.0';

/** Cartões montados por vez. Montar centenas de uma vez deixa a digitação e a rolagem lentas. */
const POR_PAGINA = 50;
/** Palavras mostradas antes do botão que mostra o resto. */
const PALAVRAS_DE_INICIO = 12;
const ESPERA_DO_RASCUNHO_MS = 300;
/** Altura mínima de uma linha de texto da imagem, em rem. Abaixo disto a imagem para de encolher e rola para o lado. */
const MENOR_LINHA = 1.375;

const elemento = (id) => document.getElementById(id);

/** O nome da ação desfeita, com as palavras da legenda fora do tradutor da página. */
const emPartes = (descricao) => descricao.map(parte => (typeof parte === 'string' ? parte : fixo(parte.fixo)));

/**
 * PROPÓSITO DE NEGÓCIO: diz em palavras em que pé está uma fala.
 * INVARIANTES DO DOMÍNIO: a cor do cartão só acompanha esta frase.
 * COMPORTAMENTO EM CASO DE FALHA: não lança.
 *
 * @returns {[string, string, string]} o tipo, o ícone e a frase
 */
function descrever({ linha, marca, mexida, textoMudou, fimMudou, erroTexto, erroTempo, faltaTexto, decidida }) {
    if (marca.naoEhFala) return ['decidida', 'block', 'Decidida: não é fala. Ao salvar, sai de vez, mesmo se converter de novo'];
    if (erroTexto || erroTempo) return ['erro', 'error', 'Falta acertar: veja o aviso neste cartão'];
    if (decidida) {
        const como = marca.porPalavra ? 'as palavras desta fala já foram resolvidas'
            : textoMudou && fimMudou ? 'texto e tempo corrigidos'
                : textoMudou ? 'texto corrigido' : fimMudou ? 'tempo corrigido' : 'está certa como está';
        return ['decidida', 'check_circle', `Decidida: ${como}`];
    }
    if (mexida) {
        const falta = faltaTexto ? 'compare o texto com a imagem e clique em Está certo' : 'confira o fim da fala';
        return ['meio', 'pending', `${textoMudou ? 'Texto mudado' : 'Tempo mudado'}. Falta: ${falta}`];
    }
    return linha.duvida ? ['aberta', 'radio_button_unchecked', 'Sem decisão']
        : ['aberta', 'search', 'Sem dúvida: está aqui por causa da busca'];
}

/**
 * PROPÓSITO DE NEGÓCIO: liga o quadro da revisão.
 * INVARIANTES DO DOMÍNIO: uma legenda aberta por vez, e um pedido por vez.
 * COMPORTAMENTO EM CASO DE FALHA: página sem o quadro devolve null.
 *
 * @param {{aoSalvar: Function, registrar: Function, emConversao: Function}} tela o que ela faz depois de salvar, onde
 *        escreve no console, e se uma legenda está sendo convertida agora
 */
export function ligarRevisao({ aoSalvar, registrar, emConversao }) {
    const quadro = elemento('ocr-quadro-revisao');
    if (!quadro) return null;
    const titulo = elemento('ocr-revisao-titulo');
    const area = elemento('ocr-revisao-area');
    const regiao = elemento('ocr-revisao-avisos');
    const regiaoAbrir = elemento('ocr-abrir-avisos');
    const contagem = elemento('ocr-contagem');
    const acaoFeita = elemento('ocr-acao-feita');
    const tituloLista = elemento('ocr-lista-titulo');

    /** A legenda aberta: pedido, arquivo, legenda, revisao, visiveis (números das falas da lista), pagina e busca. */
    let aberta = null;
    let ocupada = false;
    let relogioDoRascunho = null;
    let rascunhoFalhou = false;
    let mudouSemGuardar = false;
    /** Os cartões da página à vista, por número da fala. */
    let cartoes = new Map();
    let linhasDePalavra = [];

    const dizer = (...partes) => acaoFeita.replaceChildren(
        ...(partes.length ? [icone('info'), criar('span', {}, ...partes)] : []));

    /* ---------- rascunho ---------- */

    /**
     * PROPÓSITO DE NEGÓCIO: guarda agora o que a pessoa decidiu.
     * INVARIANTES DO DOMÍNIO: sem decisão nenhuma, tira o rascunho desta versão. Só grava se algo mudou nesta aba, para
     * não apagar o rascunho feito em outra aba com a mesma legenda aberta.
     * COMPORTAMENTO EM CASO DE FALHA: avisa uma vez que é preciso salvar antes de fechar a página.
     */
    function guardarAgora() {
        clearTimeout(relogioDoRascunho);
        if (!aberta || !mudouSemGuardar) return;
        const { pedido, arquivo, revisao } = aberta;
        const guardou = guardarRascunho(pedido.saida, arquivo, revisao.versao, revisao.paraGuardar());
        if (!guardou && !rascunhoFalhou && revisao.contagem().mexidas) {
            regiao.append(aviso('aviso', 'Este navegador não está guardando o rascunho. Salve a revisão antes de fechar ou '
                + 'recarregar a página.'));
        }
        rascunhoFalhou = !guardou;
        mudouSemGuardar = !guardou;
    }

    const guardarLogo = () => {
        mudouSemGuardar = true;
        clearTimeout(relogioDoRascunho);
        relogioDoRascunho = setTimeout(guardarAgora, ESPERA_DO_RASCUNHO_MS);
    };

    const temNaoSalva = () => Boolean(aberta) && aberta.revisao.contagem().mexidas > 0;
    const estaAberta = (saida, arquivo) => aberta?.pedido.saida === saida && aberta.arquivo === arquivo;

    /**
     * PROPÓSITO DE NEGÓCIO: põe de volta as decisões que ficaram por salvar e conta o que voltou.
     * INVARIANTES DO DOMÍNIO: o rascunho de outra versão só é apagado depois de copiado para a versão atual.
     * COMPORTAMENTO EM CASO DE FALHA: sem rascunho, não diz nada.
     *
     * @param {object|null} resto o que ficou por decidir numa revisão que acabou de ser salva
     */
    function restaurar(resto) {
        const { pedido, arquivo, revisao } = aberta;
        const guardados = lerRascunhos(pedido.saida, arquivo);
        const guardado = resto ? { versao: guardados[0]?.versao, revisao: resto }
            : guardados.find(({ versao }) => versao === revisao.versao) || guardados[0];
        if (!guardado) return;
        const mesmaVersao = guardado.versao === revisao.versao;
        const { voltaram, perdidas } = revisao.restaurar(guardado.revisao, mesmaVersao);
        if (!mesmaVersao && guardarRascunho(pedido.saida, arquivo, revisao.versao, revisao.paraGuardar())) {
            apagarRascunhos(pedido.saida, arquivo, revisao.versao);
        }
        if (resto) {
            if (voltaram) regiao.append(aviso('info', `${quantas(voltaram, 'fala mexida ainda tem', 'falas mexidas ainda têm')} dúvida.`));
            return;
        }
        if (voltaram) {
            const quando = new Date(guardado.quando).toLocaleString('pt-BR', { dateStyle: 'short', timeStyle: 'short' });
            regiao.append(aviso('info', `Rascunho de ${quando} restaurado: `
                + `${quantas(voltaram, 'fala mexida ainda não estava salva', 'falas mexidas ainda não estavam salvas')}.`
                + (mesmaVersao ? '' : ' A legenda mudou depois disso, e só voltaram as falas que continuam iguais.')));
        }
        if (perdidas) {
            regiao.append(criar('details', { class: 'ocr-perdidas' },
                criar('summary', {}, icone('history'), quantas(perdidas, 'decisão antiga não voltou', 'decisões antigas não voltaram'),
                    ': a fala mudou, ou já foi gravada'),
                criar('ul', {}, ...revisao.perdidas().map(({ numero, inicioMs, texto }) => criar('li', {},
                    `Fala ${numero}, em ${escreverTempo(inicioMs)}: `, texto === null ? 'não é fala' : fixo(texto))))));
        }
    }

    /* ---------- cartões ---------- */

    /**
     * PROPÓSITO DE NEGÓCIO: mostra a imagem da fala, ou diz por que não há imagem.
     * INVARIANTES DO DOMÍNIO: só entra imagem que veio dentro da resposta do KRONOS, nunca um endereço de fora. Imagem
     * mais larga que o cartão rola dentro dele, também pelo teclado.
     * COMPORTAMENTO EM CASO DE FALHA: sem imagem, a frase diz se a correção vale para a próxima conversão.
     */
    function montarImagem(linha) {
        if (!linha.png?.startsWith('data:image/')) {
            return criar('p', { class: 'ocr-sem-imagem' }, icone('image'), linha.imagem
                ? 'A imagem não veio junto com o rascunho. Para vê-la, procure esta fala pelo texto.'
                : 'Não achei a imagem desta fala no arquivo. Confira no vídeo. A correção entra nesta legenda, mas não volta '
                    + 'sozinha se você converter o arquivo de novo.');
        }
        const imagem = criar('img', { src: linha.png, alt: `Imagem da fala ${linha.numero}` });
        const moldura = criar('div', { class: 'ocr-imagem' }, imagem);
        const quadroDaImagem = criar('div', {}, moldura);
        imagem.addEventListener('load', () => {
            const larguraPorAltura = imagem.naturalWidth / imagem.naturalHeight;
            const natural = imagem.naturalWidth / 16;
            imagem.style.minWidth = `${Math.min(natural, larguraPorAltura * MENOR_LINHA * linha.texto.split('\n').length)}rem`;
            if (moldura.scrollWidth <= moldura.clientWidth) return;
            moldura.tabIndex = 0;
            moldura.setAttribute('role', 'group');
            moldura.setAttribute('aria-label', `Imagem da fala ${linha.numero}, mais larga que a tela: role para o lado`);
            quadroDaImagem.append(criar('p', { class: 'ocr-ajuda' }, icone('arrow_forward'), 'A imagem continua: role para o lado.'));
        });
        return quadroDaImagem;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o cartão de uma fala: imagem, por que há dúvida, texto, tempo e botões.
     * INVARIANTES DO DOMÍNIO: o campo do fim só aparece quando a dúvida é de tempo. O texto da legenda não passa pelo
     * tradutor da página nem pelo corretor do navegador.
     * COMPORTAMENTO EM CASO DE FALHA: o que não vale aparece em texto, ligado ao campo.
     */
    function montarCartao(numero) {
        const { linha } = aberta.revisao.situacao(numero);
        const id = (parte) => `ocr-fala-${numero}-${parte}`;
        const estado = criar('p', { class: 'ocr-estado', id: id('estado') });
        const erroTexto = criar('p', { class: 'ocr-erro', id: id('erro-texto') });
        const erroFim = criar('p', { class: 'ocr-erro', id: id('erro-fim') });
        const texto = criar('textarea', { id: id('texto'), lang: 'en', spellcheck: 'false', translate: 'no',
            rows: String(Math.max(2, linha.texto.split('\n').length)),
            'aria-describedby': `${id('motivos')} ${id('erro-texto')} ${id('estado')}` });
        const motivos = criar('ul', { class: 'ocr-motivos', id: id('motivos') },
            linha.motivos.map(motivo => criar('li', {}, motivo)),
            linha.palavras.length ? criar('li', {}, linha.palavras.length === 1 ? 'palavra para conferir: ' : 'palavras para conferir: ',
                linha.palavras.flatMap((palavra, posicao) => [posicao ? ', ' : null, fixo(palavra)])) : null);
        const fim = linha.tempo ? criar('input', { type: 'text', id: id('fim'), translate: 'no', autocomplete: 'off',
            'aria-describedby': `${id('ajuda-fim')} ${id('erro-fim')}` }) : null;
        const campoFim = fim && criar('div', { class: 'form-group' },
            criar('label', { for: id('fim') }, icone('schedule'), `Fim da fala ${numero}`),
            criar('small', { class: 'ocr-ajuda', id: id('ajuda-fim') }, 'Quando ela sai da tela: hora, minuto, segundo e '
                + `centésimo, como 0:01:03,50. Ela entra em ${escreverTempo(linha.inicioMs)}.`),
            fim, erroFim);
        const voltar = botao('Voltar ao texto lido', 'history', () => {
            aberta.revisao.voltarAoOriginal(numero);
            depoisDaAcao(`Fala ${numero} de volta ao texto lido da imagem.`);
            texto.focus();
        });

        texto.addEventListener('input', () => { aberta.revisao.escreverTexto(numero, texto.value); depoisDaAcao(); });
        fim?.addEventListener('input', () => { aberta.revisao.escreverFim(numero, fim.value); depoisDaAcao(); });
        [texto, fim].forEach(campo => campo?.addEventListener('keydown', (evento) => {
            if (evento.key !== 'Enter' || !(evento.ctrlKey || evento.metaKey)) return;
            evento.preventDefault();
            if (!linha.duvida || confirmar(numero)) irParaProxima(numero);
        }));

        const raiz = criar('li', { class: 'ocr-cartao' },
            criar('div', { class: 'ocr-cartao-topo' },
                criar('h5', {}, icone('tag'), `Fala ${numero}`),
                criar('span', { class: 'ocr-tempo' }, icone('schedule'),
                    `${escreverTempo(linha.inicioMs)} até ${escreverTempo(linha.fimMs) || 'não se sabe'}`),
                estado),
            criar('div', { class: 'ocr-cartao-corpo' }, montarImagem(linha),
                criar('div', { class: 'ocr-escrita' }, motivos,
                    criar('div', { class: 'form-group' },
                        criar('label', { for: id('texto') }, icone('notes'), `Texto da fala ${numero}`), texto, erroTexto),
                    campoFim,
                    criar('div', { class: 'ocr-botoes' },
                        linha.duvida ? botao('Está certo', 'check', () => confirmar(numero)) : null,
                        botao('Não é fala', 'block', () => {
                            aberta.revisao.marcarNaoEhFala(numero);
                            depoisDaAcao(`Fala ${numero} sai da legenda quando você salvar. Até lá, dá para desfazer.`);
                        }), voltar))));
        cartoes.set(numero, { raiz, estado, texto, fim, erroTexto, erroFim, voltar, recusa: null });
        return raiz;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe no cartão o que está decidido agora.
     * INVARIANTES DO DOMÍNIO: não monta o cartão de novo, para o foco e o cursor não saírem do lugar.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    function atualizarCartao(numero) {
        const cartao = cartoes.get(numero);
        const situacao = aberta.revisao.situacao(numero);
        const { marca, mexida } = situacao;
        const erroTexto = situacao.erroTexto || (cartao.recusa?.campo === 'texto' ? cartao.recusa.erro : null);
        const erroTempo = situacao.erroTempo || (cartao.recusa?.campo === 'fim' ? cartao.recusa.erro : null);
        const [tipo, glifo, frase] = descrever({ ...situacao, erroTexto, erroTempo });
        if (cartao.raiz.dataset.estado !== tipo || cartao.estado.lastChild?.textContent !== frase) {
            cartao.raiz.dataset.estado = tipo;
            cartao.estado.replaceChildren(icone(glifo), criar('span', {}, frase));
        }
        if (cartao.texto.value !== marca.texto) cartao.texto.value = marca.texto;
        if (cartao.fim && cartao.fim.value !== marca.fim) cartao.fim.value = marca.fim;
        [[cartao.texto, cartao.erroTexto, erroTexto], [cartao.fim, cartao.erroFim, erroTempo]].forEach(([campo, onde, erro]) => {
            if (!campo) return;
            campo.setAttribute('aria-invalid', String(Boolean(erro)));
            onde.replaceChildren(...(erro ? [icone('error'), criar('span', {}, erro)] : []));
        });
        cartao.voltar.hidden = !mexida;
    }

    /* ---------- contagem, palavras e nomes ---------- */

    /**
     * PROPÓSITO DE NEGÓCIO: escreve "X de Y decididas".
     * INVARIANTES DO DOMÍNIO: só muda o texto quando o número muda, para o leitor de tela não repetir a frase a cada
     * letra digitada.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    function atualizarContagem() {
        const { comDuvida, decididas, outras } = aberta.revisao.contagem();
        const frase = (comDuvida ? `${decididas} de ${comDuvida} decididas` : 'Nenhuma fala com dúvida')
            + (outras ? `, e mais ${quantas(outras, 'fala corrigida', 'falas corrigidas')} fora das dúvidas` : '');
        if (contagem.textContent !== frase) contagem.textContent = frase;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o bloco das palavras desconhecidas, para decidir cada uma uma vez só.
     * INVARIANTES DO DOMÍNIO: nada é sugerido como certo: o campo da troca começa vazio.
     * COMPORTAMENTO EM CASO DE FALHA: legenda sem palavra desconhecida esconde o bloco.
     */
    function montarPalavras() {
        const palavras = aberta.revisao.palavras();
        elemento('ocr-quadro-palavras').hidden = !palavras.length;
        elemento('ocr-palavras-conta').textContent = String(palavras.length);
        linhasDePalavra = palavras.map(({ palavra, falas, primeira }, posicao) => {
            const idPalavra = `ocr-palavra-${posicao}`;
            const daPalavra = { 'aria-describedby': idPalavra };
            const estado = criar('p', { class: 'ocr-palavra-estado' });
            const campo = criar('input', { type: 'text', id: `${idPalavra}-nova`, lang: 'en', spellcheck: 'false', translate: 'no',
                autocomplete: 'off', ...daPalavra });
            const trocar = () => trocarPalavra(palavra, campo);
            campo.addEventListener('keydown', (evento) => {
                if (evento.key !== 'Enter') return;
                evento.preventDefault();
                trocar();
            });
            const raiz = criar('li', { class: 'ocr-palavra-linha' },
                criar('p', {}, criar('strong', { id: idPalavra, class: 'ocr-fixo', translate: 'no', lang: 'en' }, palavra),
                    ` em ${quantas(falas, 'fala', 'falas')}`),
                estado,
                criar('div', { class: 'ocr-botoes' },
                    botao('Ver uma fala', 'visibility', () => irPara(primeira), daPalavra),
                    botao('Está certa em todas', 'done_all', () => aceitarPalavra(palavra), daPalavra)),
                criar('div', { class: 'form-group' },
                    criar('label', { for: `${idPalavra}-nova` }, icone('find_replace'), 'Trocar em todas por...'),
                    criar('div', { class: 'ocr-campo-e-botao' }, campo, botao('Trocar', 'sync', trocar, daPalavra))));
            raiz.hidden = posicao >= PALAVRAS_DE_INICIO;
            return { raiz, estado, palavra };
        });
        elemento('ocr-palavras').replaceChildren(...linhasDePalavra.map(({ raiz }) => raiz));
        const resto = palavras.length - PALAVRAS_DE_INICIO;
        const mostrar = elemento('btn-ocr-mais-palavras');
        mostrar.hidden = resto <= 0;
        mostrar.lastElementChild.textContent = `Mostrar mais ${quantas(resto, 'palavra', 'palavras')}`;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz em texto o que já foi decidido em cada palavra.
     * INVARIANTES DO DOMÍNIO: não monta a lista de novo, para o foco não sair do botão.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    function atualizarPalavras() {
        const situacoes = new Map(aberta.revisao.palavras().map(situacao => [situacao.palavra, situacao]));
        linhasDePalavra.forEach(({ raiz, estado, palavra }) => {
            const { aceita, troca, aparece } = situacoes.get(palavra);
            const resolvida = aceita || !aparece;
            raiz.dataset.estado = resolvida ? 'decidida' : 'aberta';
            estado.replaceChildren(icone(resolvida ? 'check_circle' : 'radio_button_unchecked'), criar('span', {},
                troca ? ['Trocada por ', fixo(troca.nova), ` em ${quantas(troca.falas, 'fala', 'falas')}`]
                    : aceita ? 'Aceita como certa' : aparece ? 'Sem decisão' : 'Já não aparece nestas falas'));
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra os nomes que o programa aceitou por se repetirem, porque um nome lido errado sempre
     * igual também se repete.
     * INVARIANTES DO DOMÍNIO: mostra todos, cada um com a busca dele.
     * COMPORTAMENTO EM CASO DE FALHA: sem nome aceito, o bloco some.
     */
    function montarNomes(nomes) {
        elemento('ocr-quadro-nomes').hidden = !nomes.length;
        elemento('ocr-nomes-conta').textContent = String(nomes.length);
        elemento('ocr-nomes').replaceChildren(...nomes.map(({ nome, falas }, posicao) => {
            const idNome = `ocr-nome-${posicao}`;
            return criar('li', { class: 'ocr-nome-linha' },
                criar('span', {}, criar('strong', { id: idNome, class: 'ocr-fixo', translate: 'no', lang: 'en' }, nome),
                    ` em ${quantas(falas, 'fala', 'falas')}`),
                botao('Ver as falas', 'search', () => { elemento('ocr-busca').value = nome; procurar(); }, { 'aria-describedby': idNome }));
        }));
    }

    /* ---------- lista e páginas ---------- */

    /**
     * PROPÓSITO DE NEGÓCIO: monta a página de cartões à vista, das dúvidas ou da busca.
     * INVARIANTES DO DOMÍNIO: no máximo uma página de cartões na tela. O que a busca deixou de fora é dito.
     * COMPORTAMENTO EM CASO DE FALHA: lista vazia diz o que fazer.
     */
    function montarLista() {
        const { busca, visiveis } = aberta;
        const paginas = Math.max(1, Math.ceil(visiveis.length / POR_PAGINA));
        const inicio = aberta.pagina * POR_PAGINA;
        const daPagina = visiveis.slice(inicio, inicio + POR_PAGINA);
        cartoes = new Map();
        elemento('ocr-falas').replaceChildren(...daPagina.map(montarCartao));
        daPagina.forEach(atualizarCartao);

        tituloLista.replaceChildren(icone(busca ? 'search' : 'checklist'), ...(busca
            ? [visiveis.length ? `${quantas(visiveis.length, 'fala', 'falas')} com ` : 'Nenhuma fala com ', fixo(busca.termo)]
            : [visiveis.length ? `Falas para conferir: ${visiveis.length.toLocaleString('pt-BR')}` : 'Nenhuma fala para conferir']));
        const daBusca = !visiveis.length ? 'Tente só um pedaço da palavra. Ela pode ter sido lida com uma letra trocada.'
            : busca?.cortadas ? `Outras ${busca.cortadas.toLocaleString('pt-BR')} têm esse texto e ficaram de fora. `
                + 'Escreva mais letras para achar menos falas, ou salve estas e procure de novo.' : '';
        elemento('ocr-lista-ajuda').textContent = busca ? daBusca
            : visiveis.length ? 'Compare cada imagem com o texto. Ctrl+Enter no texto confirma a fala e vai para a próxima sem decisão.'
                : 'Viu um erro no vídeo? Procure a fala no campo acima.';
        elemento('btn-ocr-voltar-duvidas').hidden = !busca;
        elemento('ocr-troca-da-busca').hidden = !busca || !visiveis.length;

        elemento('ocr-paginas').hidden = paginas === 1;
        elemento('btn-ocr-pagina-anterior').hidden = aberta.pagina === 0;
        elemento('btn-ocr-pagina-seguinte').hidden = aberta.pagina === paginas - 1;
        elemento('ocr-pagina-atual').textContent = `Página ${aberta.pagina + 1} de ${paginas}: falas ${inicio + 1} a `
            + `${inicio + daPagina.length} da lista de ${visiveis.length.toLocaleString('pt-BR')}`;
        atualizarContagem();
        atualizarPalavras();
    }

    const mostrarDuvidas = () => {
        Object.assign(aberta, { busca: null, visiveis: aberta.revisao.daRevisao(), pagina: 0 });
        montarLista();
    };

    const irParaTopoDaLista = () => {
        tituloLista.focus({ preventScroll: true });
        tituloLista.scrollIntoView({ block: 'start' });
    };

    const mudarPagina = (passo) => {
        aberta.pagina += passo;
        montarLista();
        irParaTopoDaLista();
    };

    /**
     * PROPÓSITO DE NEGÓCIO: leva a pessoa até uma fala, abrindo a página certa.
     * INVARIANTES DO DOMÍNIO: fala que não está na lista da busca volta para a lista das dúvidas.
     * COMPORTAMENTO EM CASO DE FALHA: fala desconhecida não faz nada.
     */
    function irPara(numero, campo = 'texto') {
        if (!aberta.visiveis.includes(numero)) mostrarDuvidas();
        const posicao = aberta.visiveis.indexOf(numero);
        if (posicao < 0) return;
        const pagina = Math.floor(posicao / POR_PAGINA);
        if (pagina !== aberta.pagina) {
            aberta.pagina = pagina;
            montarLista();
        }
        const cartao = cartoes.get(numero);
        cartao[campo].focus({ preventScroll: true });
        cartao.raiz.scrollIntoView({ block: 'center' });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: passa para a próxima fala depois de decidir uma.
     * INVARIANTES DO DOMÍNIO: na lista das dúvidas vai à próxima sem decisão; na busca, à fala seguinte da lista.
     * COMPORTAMENTO EM CASO DE FALHA: sem próxima, diz que acabou e leva ao botão de salvar.
     */
    function irParaProxima(depoisDe) {
        const { busca, visiveis, revisao } = aberta;
        const naBusca = busca && depoisDe !== undefined;
        const proxima = naBusca ? visiveis[visiveis.indexOf(depoisDe) + 1] ?? null : revisao.proximaSemDecisao(depoisDe);
        if (proxima !== null) {
            irPara(proxima);
            return;
        }
        dizer(naBusca ? 'Fim da lista da busca. Salve a revisão, ou volte às falas com dúvida.'
            : 'Não falta decidir nenhuma fala. Salve a revisão.');
        elemento('btn-ocr-salvar').focus();
    }

    /* ---------- decisões ---------- */

    const depoisDaAcao = (...partes) => {
        if (partes.length) dizer(...partes);
        cartoes.forEach((cartao, numero) => {
            cartao.recusa = null;
            atualizarCartao(numero);
        });
        atualizarContagem();
        atualizarPalavras();
        guardarLogo();
    };

    /**
     * PROPÓSITO DE NEGÓCIO: confirma a fala como está escrita agora.
     * INVARIANTES DO DOMÍNIO: texto vazio ou fim que não vale não confirma.
     * COMPORTAMENTO EM CASO DE FALHA: o motivo aparece no cartão, e o foco vai para o campo com erro.
     *
     * @returns {boolean} se a fala ficou decidida
     */
    function confirmar(numero) {
        const recusa = aberta.revisao.confirmar(numero);
        if (!recusa) {
            depoisDaAcao(`Fala ${numero} confirmada.`);
            return true;
        }
        const cartao = cartoes.get(numero);
        cartao.recusa = recusa;
        atualizarCartao(numero);
        cartao[recusa.campo].focus();
        return false;
    }

    const quantasDecididas = (numero) => (numero ? ` ${quantas(numero, 'fala ficou decidida', 'falas ficaram decididas')}.`
        : ' Nenhuma fala ficou decidida: as que têm essa palavra ainda têm outra dúvida, ou já estavam decididas.');

    const aceitarPalavra = (palavra) => {
        const decididas = aberta.revisao.aceitarPalavra(palavra);
        depoisDaAcao(fixo(palavra), ' aceita como certa.', quantasDecididas(decididas));
    };

    /**
     * PROPÓSITO DE NEGÓCIO: troca uma palavra em todas as falas e diz quantas mudaram.
     * INVARIANTES DO DOMÍNIO: nada muda sem a palavra nova escrita.
     * COMPORTAMENTO EM CASO DE FALHA: palavra que não aparece inteira em fala nenhuma é dita, e nada muda.
     *
     * @param {number[]|null} so as falas onde trocar; null vale para todas as que estão abertas
     */
    function trocarPalavra(palavra, campo, so = null) {
        const nova = campo.value.trim();
        if (!palavra || !nova || nova === palavra) {
            dizer(!palavra || !nova ? 'Escreva a palavra certa antes de trocar.' : 'A palavra nova é igual à que já está lá.');
            campo.focus();
            return;
        }
        const { falas, decididas } = aberta.revisao.trocarPalavra(palavra, nova, so);
        if (!falas) {
            dizer('Nenhuma fala tem ', fixo(palavra), ' como palavra inteira, escrita assim. Nada mudou.');
            return;
        }
        campo.value = '';
        depoisDaAcao(fixo(palavra), ' trocada por ', fixo(nova), ` em ${quantas(falas, 'fala', 'falas')}.`,
            so ? null : quantasDecididas(decididas));
    }

    const desfazer = () => {
        const desfeita = aberta.revisao.desfazer();
        if (desfeita) {
            depoisDaAcao('Desfeito: ', ...emPartes(desfeita), '.');
        } else {
            dizer('Não há o que desfazer.');
        }
    };

    const descartar = () => {
        const { mexidas } = aberta.revisao.contagem();
        if (!mexidas) {
            dizer('Não há decisão para descartar.');
            return;
        }
        perguntar(regiao, [`Descartar o que você fez em ${quantas(mexidas, 'fala', 'falas')}? O texto volta a ser o lido da imagem.`], [
            { rotulo: 'Não descartar', icone: 'close', acao: () => elemento('btn-ocr-descartar').focus() },
            { rotulo: 'Descartar', icone: 'delete_sweep', acao: () => {
                aberta.revisao.descartarTudo();
                depoisDaAcao('Decisões descartadas. O botão Desfazer traz de volta.');
                elemento('btn-ocr-desfazer').focus();
            } }
        ]);
    };

    /* ---------- servidor ---------- */

    const travar = (sim) => {
        ocupada = sim;
        area.disabled = sim;
        quadro.setAttribute('aria-busy', String(sim));
    };

    const levarAoTitulo = () => {
        titulo.focus({ preventScroll: true });
        quadro.scrollIntoView({ block: 'start' });
    };

    /**
     * PROPÓSITO DE NEGÓCIO: avisa que a legenda no disco não é mais a que está na tela, e oferece reabrir.
     * INVARIANTES DO DOMÍNIO: as decisões continuam na tela e no rascunho.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    function avisarQueMudou(frase) {
        const { pedido, arquivo, legenda, revisao } = aberta;
        guardarAgora();
        const { mexidas } = revisao.contagem();
        regiao.replaceChildren(aviso('erro', ...comNomes(frase, [arquivo, legenda])),
            aviso('info', mexidas ? `O que você fez em ${quantas(mexidas, 'fala', 'falas')} continua nesta tela. Clique em Abrir de novo: `
                + 'volta o que foi decidido nas falas que não mudaram, e o resto aparece numa lista.'
                : 'Clique em Abrir de novo para ver a legenda atual.'),
            criar('div', { class: 'ocr-botoes' },
                botao('Abrir de novo', 'refresh', () => abrir(pedido, arquivo, { semPerguntar: true }))));
        levarAoTitulo();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: abre uma legenda para revisar.
     * INVARIANTES DO DOMÍNIO: com decisão não salva em outra legenda, pergunta antes de trocar. As decisões guardadas
     * voltam sozinhas.
     * COMPORTAMENTO EM CASO DE FALHA: a legenda que já estava aberta continua como estava.
     *
     * @param {{entrada: string, saida: string, contexto: string}} pedido
     * @param {string} arquivo
     * @param {{semPerguntar?: boolean, resto?: object, avisos?: Node[]}} opcoes {@code resto} e {@code avisos} vêm de
     *        uma revisão que acabou de ser salva
     * @returns {Promise<boolean>} se abriu
     */
    async function abrir(pedido, arquivo, { semPerguntar = false, resto = null, avisos = [] } = {}) {
        if (ocupada) {
            regiaoAbrir.replaceChildren(aviso('info', 'Ainda estou esperando a resposta do pedido anterior. Quando ela vier, clique '
                + 'de novo.'));
            return false;
        }
        if (!semPerguntar && temNaoSalva() && !estaAberta(pedido.saida, arquivo)) {
            guardarAgora();
            const { mexidas } = aberta.revisao.contagem();
            perguntar(regiaoAbrir, [fixo(aberta.arquivo), ` tem ${quantas(mexidas, 'fala mexida', 'falas mexidas')} sem salvar. `,
                rascunhoFalhou ? 'Este navegador não guarda rascunho: ao abrir outra legenda, isso se perde.'
                    : 'Isso fica guardado neste navegador e volta quando você abrir esta legenda de novo.'], [
                { rotulo: 'Continuar na legenda aberta', icone: 'arrow_back', acao: levarAoTitulo },
                { rotulo: 'Abrir a outra', icone: 'arrow_forward', acao: () => abrir(pedido, arquivo, { semPerguntar: true }) }
            ]);
            return false;
        }
        guardarAgora();
        travar(true);
        regiaoAbrir.replaceChildren(aviso('info', 'Abrindo ', fixo(arquivo),
            '. As imagens são lidas do arquivo de novo, e isso pode levar um minuto.'));
        regiaoAbrir.scrollIntoView({ block: 'nearest' });
        const { dados, erro } = await pedir('revisao/abrir', { ...pedido, arquivo, busca: null });
        travar(false);
        if (erro) {
            regiaoAbrir.replaceChildren(aviso('erro', 'Não abri ', fixo(arquivo), '. ', ...comNomes(erro, [arquivo])));
            return false;
        }
        aberta = { pedido, arquivo, legenda: dados.legenda, revisao: criarRevisao(dados), visiveis: [], pagina: 0, busca: null };
        rascunhoFalhou = false;
        mudouSemGuardar = false;
        regiaoAbrir.replaceChildren();
        regiao.replaceChildren(...avisos);
        elemento('ocr-busca').value = '';
        elemento('ocr-busca-erro').replaceChildren();
        elemento('ocr-revisao-arquivo').textContent = arquivo;
        elemento('ocr-revisao-resumo').replaceChildren('Legenda ', fixo(dados.legenda), `: ${quantas(dados.falas, 'fala', 'falas')}, `
            + (dados.pendentes ? `${dados.pendentes.toLocaleString('pt-BR')} para conferir.` : 'nenhuma para conferir.'));
        quadro.hidden = false;
        dizer();
        restaurar(resto);
        montarPalavras();
        montarNomes(dados.nomesAceitos);
        mostrarDuvidas();
        levarAoTitulo();
        return true;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: procura falas pelo texto, inclusive em legenda pronta.
     * INVARIANTES DO DOMÍNIO: a fala que a pessoa já mexeu aparece com o que ela decidiu. Se a legenda mudou no disco, o
     * que foi achado não se mistura com o que está aberto.
     * COMPORTAMENTO EM CASO DE FALHA: a lista à vista continua.
     */
    async function procurar() {
        if (ocupada) return;
        const campo = elemento('ocr-busca');
        const termo = campo.value.trim();
        const recusar = (...partes) => {
            elemento('ocr-busca-erro').replaceChildren(icone('error'), criar('span', {}, ...partes));
            campo.focus();
        };
        elemento('ocr-busca-erro').replaceChildren();
        if (termo.length < 2) {
            recusar('Escreva pelo menos 2 letras.');
            return;
        }
        travar(true);
        dizer('Procurando ', fixo(termo), '...');
        const { dados, erro } = await pedir('revisao/abrir', { ...aberta.pedido, arquivo: aberta.arquivo, busca: termo });
        travar(false);
        dizer();
        if (erro) {
            recusar(...comNomes(erro, [aberta.arquivo, aberta.legenda]));
            return;
        }
        if (dados.versao !== aberta.revisao.versao) {
            avisarQueMudou('A legenda mudou no disco desde que você abriu.');
            return;
        }
        aberta.revisao.juntar(dados.linhas);
        Object.assign(aberta, { busca: { termo, cortadas: dados.cortadas }, visiveis: dados.linhas.map(({ numero }) => numero), pagina: 0 });
        elemento('ocr-troca-de').value = termo;
        montarLista();
        irParaTopoDaLista();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava as falas decididas.
     * INVARIANTES DO DOMÍNIO: enquanto o servidor não responde, a revisão inteira fica desligada: nada escrito nesse
     * meio tempo se perde. O rascunho só sai depois que o servidor confirmou, e o que ainda não estava decidido volta
     * na legenda reaberta.
     * COMPORTAMENTO EM CASO DE FALHA: recusa ou falta de resposta deixa tudo na tela e no rascunho.
     */
    async function salvar() {
        if (ocupada) return;
        const { pedido, arquivo, legenda, revisao } = aberta;
        const { comErro, porGravar, mexidas } = revisao.contagem();
        if (emConversao(pedido.saida, arquivo)) {
            dizer('Não salvei: este arquivo está sendo convertido agora. Espere a conversão terminar.');
            return;
        }
        if (comErro.length) {
            irPara(comErro[0], revisao.situacao(comErro[0]).erroTexto ? 'texto' : 'fim');
            dizer(`Não salvei: a fala ${comErro[0]} tem um erro. Acerte o que o cartão diz e salve de novo.`);
            return;
        }
        if (!porGravar) {
            dizer(mexidas ? 'Não salvei: as falas mexidas ainda têm dúvida. Compare cada uma com a imagem e clique em Está certo.'
                : 'Ainda não há decisão para salvar.');
            return;
        }
        guardarAgora();
        travar(true);
        dizer(`Salvando ${quantas(porGravar, 'fala', 'falas')}...`);
        const { dados, codigo, erro } = await pedir('revisao/salvar',
            { ...pedido, arquivo, versao: revisao.versao, correcoes: revisao.correcoes() });
        travar(false);
        dizer();
        if (erro) {
            registrar(`${arquivo}: a revisão não foi salva. ${erro}`, 'erro');
            if (codigo === 409) {
                avisarQueMudou(`Não salvei: ${erro}`);
                return;
            }
            regiao.replaceChildren(aviso('erro', 'Não salvei. ', ...comNomes(erro, [arquivo, legenda])),
                aviso('info', `O que você fez em ${quantas(mexidas, 'fala', 'falas')} continua nesta tela.`,
                    codigo === 0 ? ' Se ao salvar de novo a tela disser que a legenda mudou, é porque ela chegou a ser gravada: '
                        + 'clique em Abrir de novo.' : null));
            levarAoTitulo();
            return;
        }
        const resto = revisao.paraGuardar(true);
        apagarRascunhos(pedido.saida, arquivo);
        guardarRascunho(pedido.saida, arquivo, revisao.versao, resto);
        registrar(`${arquivo}: ${dados.mensagem}`, 'sucesso');
        const avisos = [aviso('sucesso', ...comNomes(dados.mensagem, [arquivo, dados.legenda]))];
        if (dados.pronta) {
            avisos.push(criar('div', { class: 'ocr-botoes' },
                botao('Traduzir na etapa 2.1', 'translate', () => elemento('btn-menu-traducao').click())));
        }
        // As falas gravadas saem já: se a reabertura falhar, salvar de novo não pode mandá-las outra vez.
        aberta = null;
        aoSalvar();
        if (!await abrir(pedido, arquivo, { resto, avisos })) {
            quadro.hidden = true;
            regiaoAbrir.prepend(...avisos);
        }
    }

    /* ---------- ligações ---------- */

    const aoClicar = (id, acao) => elemento(id).addEventListener('click', acao);
    aoClicar('btn-ocr-salvar', salvar);
    aoClicar('btn-ocr-desfazer', desfazer);
    aoClicar('btn-ocr-descartar', descartar);
    aoClicar('btn-ocr-proxima', () => irParaProxima());
    aoClicar('btn-ocr-voltar-duvidas', () => { mostrarDuvidas(); irParaTopoDaLista(); });
    aoClicar('btn-ocr-pagina-anterior', () => mudarPagina(-1));
    aoClicar('btn-ocr-pagina-seguinte', () => mudarPagina(1));
    aoClicar('btn-ocr-mais-palavras', (evento) => {
        linhasDePalavra.forEach(({ raiz }) => { raiz.hidden = false; });
        evento.currentTarget.hidden = true;
        linhasDePalavra[PALAVRAS_DE_INICIO].raiz.querySelector('button').focus();
    });
    elemento('ocr-form-busca').addEventListener('submit', (evento) => { evento.preventDefault(); procurar(); });
    elemento('ocr-troca-da-busca').addEventListener('submit', (evento) => {
        evento.preventDefault();
        trocarPalavra(elemento('ocr-troca-de').value.trim(), elemento('ocr-troca-por'), aberta.visiveis);
    });
    window.addEventListener('beforeunload', (evento) => {
        guardarAgora();
        if (temNaoSalva()) evento.preventDefault();
    });
    window.addEventListener('pagehide', guardarAgora);

    return {
        abrir,
        temNaoSalva: (saida, arquivo) => estaAberta(saida, arquivo) && temNaoSalva(),
        /** A legenda aberta, se acabou de ser convertida de novo, precisa ser reaberta antes de salvar. */
        avisarConvertidas(saida, arquivos) {
            if (!ocupada && arquivos.some(arquivo => estaAberta(saida, arquivo))) {
                avisarQueMudou(`${aberta.arquivo} acabou de ser convertido de novo.`);
            }
        }
    };
}

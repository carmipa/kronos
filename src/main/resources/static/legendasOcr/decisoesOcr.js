/**
 * Decisões da revisão da tela 1.5, sem tocar na página.
 *
 * PROPÓSITO DE NEGÓCIO: guarda o que a pessoa decidiu em cada fala lida da imagem, deixa desfazer e diz o que
 * já pode ser gravado.
 *
 * INVARIANTES DO DOMÍNIO: nenhuma fala fica decidida sem um gesto da pessoa. Uma palavra trocada em todas as
 * falas muda o texto, mas a fala que tem outra dúvida continua sem decisão. Só vai para o servidor a fala decidida.
 *
 * COMPORTAMENTO EM CASO DE FALHA: decisão que não vale (texto vazio, tempo errado) devolve o motivo e não muda
 * nada.
 */

const LETRA_OU_NUMERO = '[\\p{L}\\d]';
/** Finais do inglês que grudam num nome: "Zor's", "Zor'll". */
const FINAL_DO_INGLES = '(?:s|ll|re|ve|d|m)';

const ERRO_TEXTO_VAZIO = 'A fala está sem texto. Escreva o que aparece na imagem, ou use "Não é fala".';

/**
 * PROPÓSITO DE NEGÓCIO: acha uma palavra no texto sem confundi-la com pedaço de outra.
 * INVARIANTES DO DOMÍNIO: "Zor" não está em "Zorvath" nem em "Mc'Zor", e está em "Zor's". Maiúscula e minúscula
 * contam, porque a palavra veio escrita assim da legenda.
 * COMPORTAMENTO EM CASO DE FALHA: sinal que a expressão regular usa entra como texto comum.
 */
function procurada(palavra) {
    const literal = palavra.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    return new RegExp(`(?<!${LETRA_OU_NUMERO})(?<!\\p{L}['’])${literal}(?!${LETRA_OU_NUMERO})`
        + `(?!['’](?!${FINAL_DO_INGLES}(?!${LETRA_OU_NUMERO}))\\p{L})`, 'gu');
}

/**
 * PROPÓSITO DE NEGÓCIO: diz se a palavra ainda está na fala.
 * INVARIANTES DO DOMÍNIO: a mesma regra da troca.
 * COMPORTAMENTO EM CASO DE FALHA: palavra vazia não está em fala nenhuma.
 */
function contemPalavra(texto, palavra) {
    return Boolean(palavra) && procurada(palavra).test(texto);
}

/**
 * PROPÓSITO DE NEGÓCIO: troca uma palavra inteira num texto.
 * INVARIANTES DO DOMÍNIO: a palavra nova entra ao pé da letra, mesmo com sinal como "$".
 * COMPORTAMENTO EM CASO DE FALHA: palavra que não está devolve o mesmo texto e zero.
 */
function trocarNoTexto(texto, palavra, nova) {
    let vezes = 0;
    return { texto: palavra ? texto.replace(procurada(palavra), () => { vezes++; return nova; }) : texto, vezes };
}

/**
 * PROPÓSITO DE NEGÓCIO: escreve um tempo como a legenda escreve: h:mm:ss,cc.
 * INVARIANTES DO DOMÍNIO: centésimos cortados, sem arredondar para o segundo seguinte.
 * COMPORTAMENTO EM CASO DE FALHA: tempo que não é número vira texto vazio.
 */
export function escreverTempo(ms) {
    if (!Number.isFinite(ms) || ms < 0) return '';
    const centesimos = Math.floor(ms / 10);
    const dois = (numero) => String(numero).padStart(2, '0');
    return `${Math.floor(centesimos / 360000)}:${dois(Math.floor(centesimos / 6000) % 60)}:`
        + `${dois(Math.floor(centesimos / 100) % 60)},${dois(centesimos % 100)}`;
}

/**
 * PROPÓSITO DE NEGÓCIO: lê o tempo que a pessoa escreveu.
 * INVARIANTES DO DOMÍNIO: só h:mm:ss,cc, com vírgula ou ponto; minuto e segundo vão até 59.
 * COMPORTAMENTO EM CASO DE FALHA: formato errado devolve null.
 */
function lerTempo(texto) {
    const partes = /^(\d{1,2}):([0-5]\d):([0-5]\d)[,.](\d{2})$/.exec(texto.trim());
    if (!partes) return null;
    const [horas, minutos, segundos, centesimos] = partes.slice(1).map(Number);
    return ((horas * 60 + minutos) * 60 + segundos) * 1000 + centesimos * 10;
}

/**
 * PROPÓSITO DE NEGÓCIO: reconhece a mesma fala entre uma abertura da legenda e outra.
 * INVARIANTES DO DOMÍNIO: começo, imagem e texto lido têm de ser os mesmos. O número não entra, porque muda
 * quando uma fala anterior sai da legenda.
 * COMPORTAMENTO EM CASO DE FALHA: não lança.
 */
const identidade = (linha) => JSON.stringify([linha.inicioMs, linha.imagem, linha.texto]);

/**
 * PROPÓSITO DE NEGÓCIO: começa a revisão de uma legenda aberta.
 * INVARIANTES DO DOMÍNIO: cada ação entra no histórico inteira: desfazer uma troca em 40 falas é um passo só.
 * COMPORTAMENTO EM CASO DE FALHA: número de fala desconhecido não muda nada.
 *
 * @param {{versao: string, linhas: object[]}} aberta a resposta do servidor
 */
export function criarRevisao(aberta) {
    /** @type {Map<number, object>} */
    const linhas = new Map(aberta.linhas.map(linha => [linha.numero, linha]));
    /** Só as falas mexidas. Cada marca é trocada inteira, nunca alterada, para o histórico poder guardá-la. */
    let marcas = new Map();
    let aceitas = new Set();
    let trocas = new Map();
    let perdidas = [];
    let historico = [];

    const marcaDe = (linha) => marcas.get(linha.numero) || {
        texto: linha.texto, confirmada: false, editada: false, porPalavra: false,
        fim: escreverTempo(linha.fimMs), fimConfirmado: false, naoEhFala: false
    };

    const erroDoFim = (linha, marca) => {
        const fim = marca.fim === escreverTempo(linha.fimMs) ? linha.fimMs : lerTempo(marca.fim);
        if (!Number.isFinite(fim)) return 'Escreva o fim como 0:01:03,50 (hora, minuto, segundo e centésimo).';
        return fim > linha.inicioMs ? null
            : `O fim precisa ser depois do começo da fala, que é ${escreverTempo(linha.inicioMs)}.`;
    };

    /**
     * PROPÓSITO DE NEGÓCIO: diz em que pé está uma fala: o que mudou, o que falta e se ela já pode ser gravada.
     * INVARIANTES DO DOMÍNIO: quem mexeu só no texto ainda deve o tempo, quando a dúvida também é de tempo.
     * COMPORTAMENTO EM CASO DE FALHA: erro de texto ou de tempo vem na resposta, e a fala não conta como decidida.
     */
    function situacao(numero) {
        const linha = linhas.get(numero);
        const marca = marcaDe(linha);
        const textoMudou = marca.texto !== linha.texto;
        const fimMudou = linha.tempo && marca.fim !== escreverTempo(linha.fimMs);
        const mexida = marca.naoEhFala || marca.confirmada || marca.fimConfirmado || textoMudou || fimMudou;
        const erroTexto = !marca.naoEhFala && mexida && !marca.texto.trim() ? ERRO_TEXTO_VAZIO : null;
        const erroTempo = !marca.naoEhFala && linha.tempo && (fimMudou || marca.fimConfirmado)
            ? erroDoFim(linha, marca) : null;
        const textoEmDuvida = linha.duvida && linha.motivos.length > (linha.tempo ? 1 : 0);
        const faltaTexto = textoEmDuvida && !marca.confirmada && !(marca.editada && textoMudou);
        const faltaTempo = linha.tempo && !marca.fimConfirmado && !fimMudou;
        const decidida = marca.naoEhFala
            || (mexida && !faltaTexto && !faltaTempo && !erroTexto && !erroTempo);
        return { linha, marca, mexida, textoMudou, fimMudou, erroTexto, erroTempo, faltaTexto, faltaTempo, decidida };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: faz uma ação e guarda como era antes, para desfazer. A descrição vem em pedaços, e o
     * pedaço {fixo} é texto da legenda, que a tela não deixa o tradutor da página mexer.
     * INVARIANTES DO DOMÍNIO: letras digitadas em seguida no mesmo campo são uma ação só. Marca que volta a ser
     * igual ao que veio do servidor sai da lista de mexidas.
     * COMPORTAMENTO EM CASO DE FALHA: ação que não mudou nada não entra no histórico.
     */
    function agir(descricao, acao, campo = null) {
        const antes = { marcas, aceitas, trocas, perdidas };
        marcas = new Map(marcas);
        aceitas = new Set(aceitas);
        trocas = new Map(trocas);
        acao();
        const iguais = JSON.stringify([[...antes.marcas], [...antes.aceitas], [...antes.trocas], antes.perdidas])
            === JSON.stringify([[...marcas], [...aceitas], [...trocas], perdidas]);
        const ultimo = historico[historico.length - 1];
        if (!iguais && !(campo && ultimo && ultimo.campo === campo)) {
            historico.push({ descricao, campo, antes });
        }
    }

    const marcar = (linha, mudanca) => {
        marcas.set(linha.numero, { ...marcaDe(linha), ...mudanca });
        if (!situacao(linha.numero).mexida) marcas.delete(linha.numero);
    };

    const resolvida = (palavra, texto) => aceitas.has(palavra) || !contemPalavra(texto, palavra);

    /**
     * PROPÓSITO DE NEGÓCIO: depois de aceitar ou trocar uma palavra, confirma as falas que só tinham essa dúvida.
     * INVARIANTES DO DOMÍNIO: a fala tem um motivo só, tem palavra desconhecida e todas já foram resolvidas. A que
     * tem outra dúvida, ou dúvida de tempo, continua para a pessoa olhar.
     * COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    const confirmarPorPalavra = (palavra) => {
        let quantas = 0;
        linhas.forEach(linha => {
            if (!linha.duvida || linha.tempo || linha.motivos.length !== 1 || !linha.palavras.includes(palavra)) return;
            const { marca, decidida } = situacao(linha.numero);
            if (decidida || !marca.texto.trim() || !linha.palavras.every(outra => resolvida(outra, marca.texto))) return;
            marcar(linha, { confirmada: true, porPalavra: true });
            quantas++;
        });
        return quantas;
    };

    const numeros = () => [...linhas.keys()].sort((a, b) => a - b);

    return {
        versao: aberta.versao,
        situacao,

        /** As falas da lista principal: as com dúvida e as que a pessoa mexeu, na ordem da legenda. */
        daRevisao: () => numeros().filter(numero => linhas.get(numero).duvida || marcas.has(numero)),

        /** Junta falas achadas pela busca. A que já estava aqui fica como está, com a imagem se ela faltava. */
        juntar(novas) {
            novas.forEach(nova => {
                const atual = linhas.get(nova.numero);
                linhas.set(nova.numero, atual ? { ...atual, png: atual.png || nova.png } : nova);
            });
        },

        contagem() {
            const situacoes = numeros().map(situacao);
            const comDuvida = situacoes.filter(({ linha }) => linha.duvida);
            return {
                comDuvida: comDuvida.length,
                decididas: comDuvida.filter(({ decidida }) => decidida).length,
                outras: situacoes.filter(({ linha, decidida }) => !linha.duvida && decidida).length,
                comErro: situacoes.filter(({ erroTexto, erroTempo }) => erroTexto || erroTempo).map(({ linha }) => linha.numero),
                porGravar: situacoes.filter(({ decidida }) => decidida).length,
                mexidas: marcas.size
            };
        },

        /** A próxima fala com dúvida e sem decisão, dando a volta na lista; null quando não falta nenhuma. */
        proximaSemDecisao(depoisDe = -Infinity) {
            const abertas = numeros().filter(numero => linhas.get(numero).duvida && !situacao(numero).decidida);
            return abertas.find(numero => numero > depoisDe) ?? abertas[0] ?? null;
        },

        /**
         * PROPÓSITO DE NEGÓCIO: a pessoa olhou a imagem e disse que a fala está certa como está escrita agora.
         * INVARIANTES DO DOMÍNIO: vale para o texto e para o tempo.
         * COMPORTAMENTO EM CASO DE FALHA: texto vazio ou tempo que não vale devolve o motivo e não confirma.
         *
         * @returns {{campo: string, erro: string}|null}
         */
        confirmar(numero) {
            const linha = linhas.get(numero);
            const marca = marcaDe(linha);
            if (!marca.texto.trim()) return { campo: 'texto', erro: ERRO_TEXTO_VAZIO };
            const erro = linha.tempo ? erroDoFim(linha, marca) : null;
            if (erro) return { campo: 'fim', erro };
            agir([`a confirmação da fala ${numero}`], () => marcar(linha,
                { confirmada: true, fimConfirmado: Boolean(linha.tempo), naoEhFala: false, porPalavra: false }));
            return null;
        },

        escreverTexto(numero, texto) {
            const linha = linhas.get(numero);
            agir([`o texto da fala ${numero}`], () => marcar(linha,
                { texto, editada: true, confirmada: false, porPalavra: false, naoEhFala: false }), `texto:${numero}`);
        },

        escreverFim(numero, fim) {
            const linha = linhas.get(numero);
            agir([`o tempo da fala ${numero}`], () => marcar(linha, { fim, fimConfirmado: false, naoEhFala: false }),
                `fim:${numero}`);
        },

        marcarNaoEhFala(numero) {
            agir([`"Não é fala" na fala ${numero}`], () => marcar(linhas.get(numero), { naoEhFala: true }));
        },

        voltarAoOriginal(numero) {
            agir([`a volta da fala ${numero} ao texto lido`], () => marcas.delete(numero));
        },

        /** Aceita a palavra como certa. Devolve quantas falas ficaram decididas com isso. */
        aceitarPalavra(palavra) {
            let decididas = 0;
            agir(['a palavra ', { fixo: palavra }, ' como certa'], () => {
                aceitas.add(palavra);
                decididas = confirmarPorPalavra(palavra);
            });
            return decididas;
        },

        /**
         * PROPÓSITO DE NEGÓCIO: troca uma palavra em todas as falas de uma vez.
         * INVARIANTES DO DOMÍNIO: só palavra inteira; fala marcada como "Não é fala" não muda.
         * COMPORTAMENTO EM CASO DE FALHA: palavra que não aparece devolve zero.
         *
         * @param {number[]|null} so as falas onde trocar; null vale para todas as que estão abertas
         */
        trocarPalavra(palavra, nova, so = null) {
            let falas = 0;
            let decididas = 0;
            agir(['a troca de ', { fixo: palavra }, ' por ', { fixo: nova }], () => {
                (so || numeros()).forEach(numero => {
                    const linha = linhas.get(numero);
                    const marca = marcaDe(linha);
                    const troca = trocarNoTexto(marca.texto, palavra, nova);
                    if (marca.naoEhFala || !troca.vezes) return;
                    marcar(linha, { texto: troca.texto });
                    falas++;
                });
                if (falas) {
                    trocas.set(palavra, { nova, falas });
                    if (contemPalavra(nova, palavra)) aceitas.add(palavra);
                    decididas = confirmarPorPalavra(palavra);
                }
            });
            return { falas, decididas };
        },

        /** Cada palavra desconhecida das falas com dúvida, da que aparece em mais falas para a que aparece em menos. */
        palavras() {
            const falasDe = new Map();
            linhas.forEach(linha => linha.duvida && new Set(linha.palavras).forEach(palavra =>
                falasDe.set(palavra, [...(falasDe.get(palavra) || []), linha.numero])));
            return [...falasDe].map(([palavra, falas]) => ({
                palavra, falas: falas.length, primeira: Math.min(...falas),
                aceita: aceitas.has(palavra), troca: trocas.get(palavra) || null,
                aparece: falas.some(numero => !marcas.get(numero)?.naoEhFala
                    && contemPalavra(marcaDe(linhas.get(numero)).texto, palavra))
            })).sort((a, b) => b.falas - a.falas || a.palavra.localeCompare(b.palavra));
        },

        descartarTudo() {
            agir(['o descarte das decisões'], () => {
                marcas = new Map();
                aceitas = new Set();
                trocas = new Map();
                perdidas = [];
            });
        },

        /** Desfaz a última ação e devolve o que ela era, em pedaços; {fixo} é texto da legenda. */
        desfazer() {
            const ultimo = historico.pop();
            if (ultimo) ({ marcas, aceitas, trocas, perdidas } = ultimo.antes);
            return ultimo?.descricao || null;
        },

        /**
         * PROPÓSITO DE NEGÓCIO: as falas decididas, no formato que o servidor recebe.
         * INVARIANTES DO DOMÍNIO: a fala com texto trocado e ainda com dúvida não vai, senão ela sairia da lista
         * sem ninguém ter olhado. O fim só vai quando a dúvida era de tempo, inclusive o que a pessoa confirmou
         * como estava.
         * COMPORTAMENTO EM CASO DE FALHA: sem decisão nenhuma, lista vazia.
         */
        correcoes: () => numeros().map(situacao).filter(({ decidida }) => decidida).map(({ linha, marca, fimMudou }) => ({
            numero: linha.numero,
            inicioMs: linha.inicioMs,
            imagem: linha.imagem,
            texto: marca.naoEhFala ? linha.texto : marca.texto,
            fimMs: marca.naoEhFala || !linha.tempo ? null : fimMudou ? lerTempo(marca.fim) : linha.fimMs,
            naoEhFala: marca.naoEhFala
        })),

        perdidas: () => perdidas,

        /**
         * PROPÓSITO DE NEGÓCIO: o que precisa ficar guardado para a revisão continuar depois.
         * INVARIANTES DO DOMÍNIO: vai o texto da fala, nunca a imagem, que encheria o armazenamento do navegador.
         * COMPORTAMENTO EM CASO DE FALHA: revisão sem decisão devolve listas vazias.
         *
         * @param {boolean} soAbertas deixa de fora as falas decididas, que o servidor acabou de gravar
         */
        paraGuardar(soAbertas = false) {
            const falas = [...marcas].filter(([numero]) => !(soAbertas && situacao(numero).decidida))
                .map(([numero, marca]) => ({ linha: { ...linhas.get(numero), png: null }, marca }));
            return { falas, aceitas: [...aceitas], trocas: [...trocas], perdidas: soAbertas ? [] : perdidas };
        },

        /**
         * PROPÓSITO DE NEGÓCIO: põe de volta as decisões guardadas.
         * INVARIANTES DO DOMÍNIO: com a mesma versão da legenda, tudo volta. Com outra versão, só volta a decisão da
         * fala que continua igual; a outra fica numa lista, com o texto que a pessoa tinha escrito.
         * COMPORTAMENTO EM CASO DE FALHA: guardado vazio não muda nada.
         *
         * @returns {{voltaram: number, perdidas: number}}
         */
        restaurar(guardado, mesmaVersao) {
            const porIdentidade = new Map([...linhas.values()].map(linha => [identidade(linha), linha]));
            aceitas = new Set(guardado.aceitas);
            trocas = new Map(guardado.trocas);
            perdidas = [...guardado.perdidas];
            guardado.falas.forEach(({ linha, marca }) => {
                if (mesmaVersao && !linhas.has(linha.numero)) linhas.set(linha.numero, linha);
                const atual = mesmaVersao ? linhas.get(linha.numero) : porIdentidade.get(identidade(linha));
                if (atual) {
                    marcas.set(atual.numero, marca);
                } else {
                    perdidas.push({ numero: linha.numero, inicioMs: linha.inicioMs,
                        texto: marca.naoEhFala ? null : marca.texto });
                }
            });
            return { voltaram: marcas.size, perdidas: perdidas.length };
        }
    };
}

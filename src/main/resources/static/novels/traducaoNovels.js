/**
 * N3 Tradução: escolher capítulos, traduzir com o modelo deste computador e ler o resultado.
 *
 * PROPÓSITO DE NEGÓCIO: a pessoa traduz um capítulo, lê ao lado do original e decide se vale seguir com o volume.
 *
 * INVARIANTES DO DOMÍNIO: refazer o que já foi traduzido só depois de uma pergunta. O modelo que vai ao servidor é o que
 * a tela conferiu na hora do clique. Os números vêm sempre do servidor: a tela não calcula o que falta.
 *
 * COMPORTAMENTO EM CASO DE FALHA: a recusa aparece junto do que a causou. Fechar a página não para a rodada: ao voltar, a
 * tela mostra onde ela está.
 */
import { armarAvisoSonoro, tocarAvisoSonoro } from '../js/avisoSonoro.js';
import { mostrarAlerta } from '../js/app.js';
import { abrirTela, aviso, avisoDaRecusa, botao, comLeitura, criar, daObra, icone, idiomaDe, pedir, perguntar,
    quantos, umaVez } from './elementosNovels.js?v=1.2';

const CANAL = 'novels-traducao';
const INTERVALO_MS = 3000;
const PARAGRAFOS_POR_VEZ = 200;
const PRONTOS = ['VALE', 'COM_ALERTA', 'DA_PESSOA', 'DA_PESSOA_A_CONFERIR'];
const ESTADO = {
    FALTA: ['schedule', 'Ainda sem tradução.'],
    COM_ALERTA: ['warning', 'Traduzido. Confira:'],
    PENDENTE: ['error', 'Pendente:'],
    A_REFAZER: ['history', 'Traduzido com outro modelo, outra regra ou outra grafia do glossário.'],
    DA_PESSOA: ['person', 'Escrito por você.'],
    DA_PESSOA_A_CONFERIR: ['person_alert', 'Escrito por você, mas o glossário mudou depois. Confira.']
};

const el = (id) => document.getElementById(id);
const consulta = (rota, parametros) => pedir(`traducao/${rota}?${new URLSearchParams(parametros)}`);

/** Os volumes da estante, na ordem do seletor: `{ serie, obra, nome, nomeDaSerie, lang }`. */
let volumes = [];
/** O volume aberto: o mesmo de `volumes`, com os `capitulos`, ou nulo. */
let aberto = null;
/** O volume que outra tela pediu para abrir. */
let pedido = null;
let marcados = new Set();
let modelo = '';
let lendo = null;
let rodando = false;
let espera = null;

/** Abre esta tela já com o volume escolhido. */
export function abrirTraducaoDe(serie, obra) {
    pedido = { serie, obra };
    abrirTela('novels-traducao');
}

const soma = (capitulo, ...estados) => estados.reduce((total, estado) => total + (capitulo.quantos[estado] || 0), 0);
const mesmoVolume = (a, b) => a && b && a.serie === b.serie && a.obra === b.obra;

/* --- volume e modelo --- */

/**
 * PROPÓSITO DE NEGÓCIO: deixa a tela em dia toda vez que ela abre.
 * INVARIANTES DO DOMÍNIO: uma rodada em andamento manda na escolha do volume, a não ser que outra tela tenha pedido um.
 * COMPORTAMENTO EM CASO DE FALHA: diz o motivo e mantém o que já estava na tela.
 */
async function aoAbrir() {
    const [obras, rodada] = await Promise.all([pedir('obras'), pedir('traducao/rodada'), conferirModelo()]);
    const avisos = el('novels-traducao-avisos');
    if (obras.erro) {
        avisos.replaceChildren(avisoDaRecusa(obras));
        return;
    }
    avisos.replaceChildren();
    volumes = obras.dados.series.flatMap(serie => serie.obras.map(obra => ({ serie: serie.pasta, obra: obra.pasta,
        nome: obra.ficha.titulo, nomeDaSerie: serie.nome, lang: idiomaDe(obra.ficha.idioma).lang })));
    if (!volumes.length) {
        avisos.replaceChildren(aviso('info', 'A estante está vazia. Importe um volume para poder traduzir.'),
            criar('div', { class: 'nov-botoes' }, botao('Importar um volume', 'library_books', () => abrirTela('novels-obras'))));
    }
    const emAndamento = rodada.dados && rodada.dados.situacao !== 'LIVRE' ? rodada.dados : null;
    const preferido = pedido || emAndamento || aberto;
    pedido = null;
    montarSeletor(volumes.findIndex(volume => mesmoVolume(volume, preferido)));
    await abrirVolume();
    if (rodada.dados) mostrarRodada(rodada.dados);
}

function montarSeletor(escolhido) {
    const lista = el('novels-traducao-volume');
    const series = new Map();
    volumes.forEach((volume, i) => {
        if (!series.has(volume.serie)) series.set(volume.serie, criar('optgroup', { label: volume.nomeDaSerie }));
        series.get(volume.serie).append(criar('option', { value: i }, volume.nome));
    });
    lista.replaceChildren(criar('option', { value: '' }, 'Escolha o volume'), ...series.values());
    lista.value = escolhido >= 0 ? String(escolhido) : '';
}

/** Pergunta ao servidor qual modelo está carregado. Devolve `true` quando dá para traduzir. */
async function conferirModelo() {
    const resposta = await pedir('traducao/modelo');
    const pronto = !resposta.erro && resposta.dados.pronto;
    modelo = pronto ? resposta.dados.modelo : '';
    el('novels-traducao-modelo').replaceChildren(pronto
        ? aviso('sucesso', 'O modelo que vai traduzir é ', criar('strong', { translate: 'no' }, modelo), '.')
        : resposta.erro ? avisoDaRecusa(resposta) : aviso('aviso', 'Ainda não dá para traduzir. ', resposta.dados.mensagem));
    return pronto;
}

async function abrirVolume() {
    const escolhido = volumes[el('novels-traducao-volume').value];
    const mudou = !mesmoVolume(escolhido, aberto);
    if (mudou) {
        marcados = new Set();
        fecharLeitura();
        el('novels-traducao-pergunta').replaceChildren();
    }
    aberto = escolhido ? { ...escolhido, capitulos: mudou ? [] : aberto.capitulos } : null;
    if (!aberto) {
        el('novels-traducao-capitulos-quadro').hidden = true;
        return;
    }
    if (await atualizarVolume() && mudou) {
        const primeiro = aberto.capitulos.find(capitulo => soma(capitulo, 'FALTA', 'PENDENTE'));
        if (primeiro) marcados.add(primeiro.numero);
        mostrarCapitulos();
    }
}

/** Busca de novo as contagens do volume aberto. Resposta de um volume que já não está na tela é ignorada. */
async function atualizarVolume() {
    const deste = aberto;
    const resposta = await consulta('volume', { serie: deste.serie, obra: deste.obra, modelo });
    if (aberto !== deste) return false;
    const avisos = el('novels-traducao-avisos');
    if (resposta.erro) {
        avisos.replaceChildren(avisoDaRecusa(resposta));
        return false;
    }
    avisos.replaceChildren();
    aberto.capitulos = resposta.dados;
    el('novels-traducao-capitulos-quadro').hidden = false;
    mostrarCapitulos();
    return true;
}

/* --- capítulos --- */

function mostrarCapitulos() {
    el('novels-traducao-capitulos').replaceChildren(...aberto.capitulos.map(capituloNaLista));
    mostrarResumo();
}

function capituloNaLista(capitulo) {
    const marca = criar('input', { type: 'checkbox' });
    marca.checked = marcados.has(capitulo.numero);
    marca.addEventListener('change', () => {
        marcados[marca.checked ? 'add' : 'delete'](capitulo.numero);
        escolhaMudou();
        mostrarResumo();
    });
    const prontos = soma(capitulo, ...PRONTOS);
    const conferir = soma(capitulo, 'COM_ALERTA', 'DA_PESSOA_A_CONFERIR');
    const partes = [`${prontos.toLocaleString('pt-BR')} de ${quantos(soma(capitulo, ...Object.keys(capitulo.quantos)),
        'parágrafo pronto', 'parágrafos prontos')}`];
    if (conferir) partes.push(`${conferir} para conferir`);
    if (soma(capitulo, 'PENDENTE')) partes.push(quantos(soma(capitulo, 'PENDENTE'), 'pendente', 'pendentes'));
    if (soma(capitulo, 'A_REFAZER')) partes.push(`${soma(capitulo, 'A_REFAZER')} de outra versão`);
    return criar('li', { class: 'nov-cartao' },
        criar('label', { class: 'nov-escolha' }, marca, icone('article'), criar('span', {}, `Capítulo ${capitulo.numero}: `,
            daObra(capitulo.titulo, { lang: aberto.lang }))),
        capitulo.problema ? aviso('erro', capitulo.problema) : criar('p', { class: 'nov-ajuda' }, `${partes.join(', ')}.`),
        capitulo.problema ? null : criar('div', { class: 'nov-botoes' },
            botao('Ler', 'chrome_reader_mode', () => abrirLeitura(capitulo.numero))));
}

const escolhidos = () => aberto.capitulos.filter(capitulo => marcados.has(capitulo.numero) && !capitulo.problema);
const totalDe = (capitulos, ...estados) => capitulos.reduce((total, capitulo) => total + soma(capitulo, ...estados), 0);

function mostrarResumo() {
    const lista = escolhidos();
    el('novels-traducao-resumo').textContent = lista.length
        ? `${quantos(lista.length, 'capítulo escolhido', 'capítulos escolhidos')}, com `
            + `${quantos(totalDe(lista, 'FALTA', 'PENDENTE'), 'parágrafo', 'parágrafos')} para traduzir.`
        : 'Nenhum capítulo escolhido.';
}

/** A pergunta aberta conta os capítulos que estavam marcados. Com outros marcados, a resposta valeria para mais do que ela disse. */
function escolhaMudou() {
    el('novels-traducao-pergunta').replaceChildren();
}

function marcar(quais) {
    marcados = new Set(quais.map(capitulo => capitulo.numero));
    escolhaMudou();
    mostrarCapitulos();
}

/* --- rodada --- */

/**
 * PROPÓSITO DE NEGÓCIO: começa a rodada com os capítulos marcados, perguntando antes quando há tradução de outra versão.
 * INVARIANTES DO DOMÍNIO: modelo e contagens são conferidos de novo no clique, porque a pessoa pode ter trocado o modelo
 * no LM Studio com a tela aberta.
 * COMPORTAMENTO EM CASO DE FALHA: diz o que falta e não começa nada.
 */
async function pedirTraducao() {
    armarAvisoSonoro();
    const pergunta = el('novels-traducao-pergunta');
    pergunta.replaceChildren();
    if (!escolhidos().length) {
        pergunta.replaceChildren(aviso('aviso', 'Marque pelo menos um capítulo.'));
        return;
    }
    if (!await conferirModelo()) {
        pergunta.replaceChildren(aviso('erro', 'O modelo não está pronto. Abra o LM Studio, carregue o modelo e tente de novo.'));
        return;
    }
    if (!await atualizarVolume()) return;
    const lista = escolhidos();
    const falta = totalDe(lista, 'FALTA', 'PENDENTE');
    const velhos = totalDe(lista, 'A_REFAZER');
    if (!velhos) {
        if (falta) await iniciar(false);
        else pergunta.replaceChildren(aviso('info', 'Os capítulos escolhidos já estão traduzidos.'));
        return;
    }
    perguntar(pergunta, [`${quantos(velhos, 'parágrafo foi traduzido', 'parágrafos foram traduzidos')} com outro modelo, outra `
        + 'regra ou outra grafia do glossário. Refazer troca o texto; a versão de agora fica copiada na pasta do volume.'],
    [{ rotulo: 'Não traduzir agora', icone: 'arrow_back', acao: () => el('btn-novels-traduzir').focus() },
        ...(falta ? [{ rotulo: 'Traduzir só o que falta', icone: 'playlist_add_check', acao: () => iniciar(false) }] : []),
        { rotulo: 'Refazer também esses', icone: 'refresh', acao: () => iniciar(true) }]);
}

async function iniciar(refazer) {
    const resposta = await pedir('traducao/iniciar', { serie: aberto.serie, obra: aberto.obra,
        capitulos: escolhidos().map(capitulo => capitulo.numero), modelo, refazer });
    if (resposta.erro) {
        el('novels-traducao-pergunta').replaceChildren(avisoDaRecusa(resposta));
    }
    await acompanhar();
    if (rodando) el('btn-novels-parar').focus();
}

async function parar() {
    const resposta = await pedir('traducao/parar', {});
    if (resposta.erro) el('novels-traducao-pergunta').replaceChildren(avisoDaRecusa(resposta));
    await acompanhar();
}

/** Pergunta onde a rodada está. Só volta a perguntar enquanto ela existir. */
async function acompanhar() {
    clearTimeout(espera);
    const resposta = await pedir('traducao/rodada');
    if (!resposta.erro) {
        mostrarRodada(resposta.dados);
        return;
    }
    el('novels-traducao-andamento').replaceChildren(avisoDaRecusa(resposta));
    if (rodando) agendar();
}

function agendar() {
    clearTimeout(espera);
    espera = setTimeout(acompanhar, INTERVALO_MS);
}

/**
 * PROPÓSITO DE NEGÓCIO: mostra em que parágrafo a rodada está ou como a última terminou.
 * INVARIANTES DO DOMÍNIO: Traduzir e Parar nunca aparecem juntos. Quando a rodada acaba, as contagens são buscadas de novo.
 * COMPORTAMENTO EM CASO DE FALHA: situação que esta tela não conhece aparece como rodando, e o Parar continua à mão.
 */
function mostrarRodada({ situacao, serie, obra, passo, ultima }) {
    const estava = rodando;
    rodando = situacao !== 'LIVRE';
    const tinhaFoco = document.activeElement === el('btn-novels-parar');
    el('btn-novels-traduzir').hidden = rodando;
    el('btn-novels-parar').hidden = !rodando || situacao === 'PARANDO';
    const volume = volumes.find(candidato => mesmoVolume(candidato, { serie, obra }));
    const nome = volume && !mesmoVolume(volume, aberto) ? [daObra(volume.nome), ': '] : [];
    const quadro = el('novels-traducao-andamento');
    if (rodando) {
        quadro.replaceChildren(aviso('info', ...nome, textoDoPasso(situacao, passo)), ...(passo?.total
            ? [criar('progress', { class: 'nov-progresso', max: passo.total, value: passo.feitos,
                'aria-label': 'Parágrafos feitos neste capítulo' })] : []));
        agendar();
        return;
    }
    clearTimeout(espera);
    quadro.replaceChildren(...(ultima ? [aviso({ CONCLUIDA: 'sucesso', FALHOU: 'erro' }[ultima.desfecho] || 'aviso',
        ...nome, ultima.mensagem, ultima.traduzidos || ultima.pendentes
            ? ` Nesta rodada: ${quantos(ultima.traduzidos, 'traduzido', 'traduzidos')} e `
                + `${quantos(ultima.pendentes, 'pendente', 'pendentes')}.` : '')] : []));
    if (tinhaFoco) el('novels-traducao-capitulos-titulo').focus();
    if (estava && aberto) {
        atualizarVolume();
        if (lendo && mesmoVolume(aberto, { serie, obra })) abrirLeitura(lendo.numero, false);
    }
}

function textoDoPasso(situacao, passo) {
    if (situacao === 'NA_FILA') return 'Esperando a vez: há outro trabalho do KRONOS usando o modelo.';
    if (situacao === 'PARANDO') return 'Parando…';
    if (!passo) return 'Começando…';
    const pendentes = passo.pendentes ? ` ${quantos(passo.pendentes, 'pendente', 'pendentes')} até agora.` : '';
    return `Capítulo ${passo.capitulo} (${passo.ordem} de ${passo.capitulos}): ${passo.feitos.toLocaleString('pt-BR')} de `
        + `${quantos(passo.total, 'parágrafo', 'parágrafos')}.${pendentes}`;
}

/* --- leitura --- */

function fecharLeitura() {
    lendo = null;
    el('novels-leitura-quadro').hidden = true;
}

/** Abre um capítulo com o original ao lado do português. Depois de uma rodada ele é relido sem levar o foco. */
async function abrirLeitura(numero, comFoco = true) {
    const deste = aberto;
    const resposta = await consulta('capitulo', { serie: deste.serie, obra: deste.obra, numero, modelo });
    if (!mesmoVolume(aberto, deste)) return;
    if (resposta.erro) {
        el('novels-traducao-avisos').replaceChildren(avisoDaRecusa(resposta));
        return;
    }
    lendo = { ...resposta.dados, lang: deste.lang };
    el('novels-leitura-quadro').hidden = false;
    el('novels-leitura-capitulo').replaceChildren(`Capítulo ${lendo.numero}: `, daObra(lendo.titulo, { lang: lendo.lang }));
    mostrarLeitura();
    if (comFoco) el('novels-leitura-titulo').focus();
}

function mostrarLeitura() {
    const soOsQuePedemOlhar = el('novels-leitura-filtro').checked;
    const linhas = lendo.linhas.filter(linha => !soOsQuePedemOlhar || !['VALE', 'FALTA', 'DA_PESSOA'].includes(linha.estado));
    const texto = el('novels-leitura-texto');
    texto.replaceChildren();
    el('novels-leitura-vazia').replaceChildren(...(linhas.length ? []
        : [aviso('info', 'Nenhum parágrafo deste capítulo pede conferência.')]));
    maisLinhas(texto, linhas, 0);
}

function maisLinhas(texto, linhas, desde) {
    texto.append(...linhas.slice(desde, desde + PARAGRAFOS_POR_VEZ).map(linhaDaLeitura));
    const faltam = linhas.length - desde - PARAGRAFOS_POR_VEZ;
    el('novels-leitura-mais').replaceChildren(...(faltam > 0
        ? [botao(`Mostrar mais (faltam ${faltam.toLocaleString('pt-BR')})`, 'expand_more', () => {
            maisLinhas(texto, linhas, desde + PARAGRAFOS_POR_VEZ);
            texto.children[desde + PARAGRAFOS_POR_VEZ].focus();
        })] : []));
}

function linhaDaLeitura(linha) {
    const [simbolo, frase] = ESTADO[linha.estado] || [];
    const pendente = linha.estado === 'PENDENTE';
    const explicacao = pendente ? `${frase} ${linha.motivo}.${linha.detalhe ? ` ${linha.detalhe}` : ''}`
        : [frase, ...linha.alertas].filter(Boolean).join(' ');
    return criar('li', { class: 'nov-linha', 'data-estado': linha.estado, 'data-pausa': linha.pausaAntes || null, tabindex: '-1' },
        criar('p', { class: 'nov-original', lang: lendo.lang, translate: 'no' }, comLeitura(linha.original)),
        criar('div', { class: 'nov-traduzido' },
            linha.traducao && !pendente ? criar('p', { lang: 'pt-BR', translate: 'no' }, linha.traducao) : null,
            explicacao ? criar('p', { class: 'nov-nota' }, icone(simbolo), criar('span', {}, explicacao)) : null,
            linha.traducao && pendente ? criar('details', {}, criar('summary', {}, icone('visibility'), 'Ver a resposta recusada'),
                criar('p', { translate: 'no' }, linha.traducao)) : null));
}

/**
 * PROPÓSITO DE NEGÓCIO: liga a tela N3.
 * INVARIANTES DO DOMÍNIO: nada é pedido ao servidor antes de a tela abrir. O aviso de fim toca mesmo com outra tela aberta.
 * COMPORTAMENTO EM CASO DE FALHA: sem o painel na página, não faz nada.
 */
export function initNovelsTraducao() {
    if (!el('panel-novels-traducao')) return;
    el('btn-menu-novels-traducao').addEventListener('click', aoAbrir);
    el('novels-traducao-volume').addEventListener('change', abrirVolume);
    el('btn-novels-modelo').addEventListener('click', () => umaVez(el('btn-novels-modelo'), 'Conferindo…', async () => {
        await conferirModelo();
        if (aberto) await atualizarVolume();
    }));
    el('btn-novels-marcar').addEventListener('click', () =>
        marcar(aberto.capitulos.filter(capitulo => soma(capitulo, 'FALTA', 'PENDENTE'))));
    el('btn-novels-desmarcar').addEventListener('click', () => marcar([]));
    el('btn-novels-traduzir').addEventListener('click', () => umaVez(el('btn-novels-traduzir'), 'Conferindo…', pedirTraducao));
    el('btn-novels-parar').addEventListener('click', () => umaVez(el('btn-novels-parar'), 'Parando…', parar));
    el('novels-leitura-filtro').addEventListener('change', mostrarLeitura);
    el('btn-novels-leitura-fechar').addEventListener('click', () => {
        fecharLeitura();
        el('novels-traducao-capitulos-titulo').focus();
    });
    window.addEventListener('kronos:traducao-finalizada', (evento) => {
        if (evento.detail?.canal !== CANAL) return;
        const concluida = String(evento.detail.dados || '').startsWith('CONCLUIDA');
        mostrarAlerta(concluida ? 'A tradução da novel terminou.' : 'A tradução da novel parou ou deixou pendências. Veja na N3.',
            concluida ? 'sucesso' : 'aviso');
        tocarAvisoSonoro();
        acompanhar();
    });
}

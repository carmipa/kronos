import { logNoConsole, mostrarAlerta } from './app.js';
import { descreverCausa } from './causasPendencia.js?v=1.0';

const ROTA = '/api/traduzir/pausadas';
const TELAS = [
    { canal: 'traducao', area: 'rodadas-pausadas-traducao', consoleId: 'console-traducao' },
    { canal: 'traducao-sem-lore', area: 'rodadas-pausadas-sem-lore', consoleId: 'console-traducao-sem-lore' }
];

/**
 * PROPÓSITO DE NEGÓCIO: mostra nas telas 2.1 e 2.2 as rodadas que o freio pausou e deixa Paulo escolher entre
 * continuar e encerrar.
 * INVARIANTES DO DOMÍNIO: o servidor é a fonte: a lista é relida quando a página abre, quando um lote termina,
 * quando a aba volta a ser vista e depois de cada escolha. As falas entram como texto, nunca como HTML.
 * COMPORTAMENTO EM CASO DE FALHA: resposta ruim ao abrir a página não mostra cartão nem erro; os cartões que já
 * estavam na tela ficam como estavam.
 */
export function iniciarRodadasPausadas() {
    window.addEventListener('kronos:traducao-finalizada', atualizar);
    document.addEventListener('visibilitychange', () => {
        if (!document.hidden) atualizar();
    });
    atualizar();
}

async function atualizar() {
    let pausadas;
    try {
        const resposta = await fetch(ROTA);
        if (!resposta.ok) return;
        pausadas = await resposta.json();
    } catch (erro) {
        console.warn('Rodadas pausadas não lidas:', erro);
        return;
    }
    if (!Array.isArray(pausadas)) return;
    TELAS.forEach((tela) => {
        document.getElementById(tela.area)?.replaceChildren(
            ...pausadas.filter((pausa) => pausa.canal === tela.canal).map((pausa) => montarCartao(pausa, tela)));
    });
}

function montarCartao(pausa, tela) {
    const [causa, explica, fazer] = descreverCausa(pausa.causaPrincipal);
    const cartao = elemento('section', 'rodada-pausada');
    const titulo = elemento('h3');
    titulo.append(icone('pause_circle'), ' Rodada pausada: falta sua decisão');
    cartao.append(titulo,
        elemento('p', '', `${numero(pausa.pendentes)} de ${numero(pausa.falas)} falas ficaram sem tradução em `
            + `${numero(pausa.episodios)} episódios: ${numero(pausa.percentual)}%, e o limite é ${numero(pausa.limite)}%. `
            + 'O que já foi traduzido está salvo.'),
        linha('movie', 'Obra', pausa.obra),
        linha('folder_open', 'Pasta', pausa.pasta, true),
        linha('error', 'Causa principal', `${causa} (${numero(pausa.falasDaCausa)} falas). ${explica}`),
        linha('build', 'O que fazer', `${fazer} Se precisar corrigir algo, encerre, corrija e rode a pasta de novo.`));
    if (pausa.exemplos.length > 0) {
        const lista = elemento('ul');
        lista.translate = false;
        lista.append(...pausa.exemplos.map((fala) => elemento('li', '', fala.original)));
        cartao.append(linha('subtitles', 'Exemplos de falas sem tradução', ''), lista);
    }
    const continuar = botao('Continuar mesmo assim', 'play_arrow', 'btn-primary');
    const encerrar = botao('Encerrar', 'stop_circle', 'btn-secondary');
    const decidir = async (acao) => {
        continuar.disabled = true;
        encerrar.disabled = true;
        await enviarEscolha(pausa.rodada, acao, tela);
        continuar.disabled = false;
        encerrar.disabled = false;
        atualizar();
    };
    continuar.addEventListener('click', () => decidir('continuar'));
    encerrar.addEventListener('click', () => decidir('encerrar'));
    const acoes = elemento('div', 'correcao-actions');
    acoes.append(continuar, encerrar);
    cartao.append(elemento('p', '', `Continuar traduz ${pausa.arquivosRestantes === 1
        ? 'o arquivo que falta' : `os ${numero(pausa.arquivosRestantes)} arquivos que faltam`}, sem pausar de novo. `
        + 'Encerrar não apaga nada.'), acoes);
    return cartao;
}

async function enviarEscolha(rodada, acao, tela) {
    try {
        const resposta = await fetch(`${ROTA}/${encodeURIComponent(rodada)}/${acao}`, { method: 'POST' });
        const corpo = await resposta.json().catch(() => ({}));
        const mensagem = corpo.mensagem || `O servidor respondeu ${resposta.status}.`;
        logNoConsole(tela.consoleId, mensagem, resposta.ok ? 'sucesso' : 'aviso');
        mostrarAlerta(mensagem, resposta.ok ? 'sucesso' : 'aviso');
    } catch (erro) {
        mostrarAlerta(`A escolha não chegou ao servidor: ${erro.message}`, 'erro');
    }
}

function linha(nomeIcone, rotulo, texto, tecnico = false) {
    const p = elemento('p');
    const forte = elemento('strong');
    forte.append(icone(nomeIcone), ` ${rotulo}:`);
    const valor = elemento('span', '', texto);
    if (tecnico) valor.translate = false;
    p.append(forte, ' ', valor);
    return p;
}

function botao(texto, nomeIcone, classe) {
    const b = elemento('button', `btn ${classe}`);
    b.type = 'button';
    const glifo = icone(nomeIcone);
    glifo.className = 'material-symbols-outlined btn-icon';
    b.append(glifo, elemento('span', '', texto));
    return b;
}

function icone(nome) {
    const glifo = elemento('span', 'material-symbols-outlined icone-rotulo', nome);
    glifo.setAttribute('aria-hidden', 'true');
    glifo.setAttribute('translate', 'no');
    return glifo;
}

function elemento(tag, classe = '', texto = '') {
    const no = document.createElement(tag);
    if (classe) no.className = classe;
    if (texto) no.textContent = texto;
    return no;
}

function numero(valor) {
    return Number(valor).toLocaleString('pt-BR', { maximumFractionDigits: 1 });
}

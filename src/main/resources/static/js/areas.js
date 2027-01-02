/**
 * ÁREAS DO KRONOS — "Início", "Animes" e "Mangás e Novels", trocadas pelos botões do topo.
 *
 * PROPÓSITO DE NEGÓCIO: legenda de anime e livro têm etapas diferentes. Com tudo num menu só, quem
 * veio traduzir um episódio teria de procurar no meio das telas de leitura, e o contrário também.
 * Aqui o mesmo menu lateral mostra só os grupos da área aberta, mais os que servem às duas. A home
 * (Início) não tem menu lateral: ele só aparece depois que a pessoa entra numa área. Por isso
 * Telemetria, Ajuda (a Documentação) e Sobre também têm botão no topo: dali se chega a eles de
 * qualquer lugar.
 *
 * INVARIANTES DO DOMÍNIO:
 *  - o que esconde os grupos e o menu é o CSS, a partir de `data-area` no `<body>`; o HTML já nasce
 *    em `inicio`, para o menu não piscar na home enquanto a página carrega;
 *  - trocar de área só troca o que está à vista: nenhum trabalho para, nenhum formulário se perde;
 *  - Telemetria, Ajuda e Sobre não são de área nenhuma: abertas, o `<body>` ganha `data-tela-sem-menu` e o CSS
 *    tira o menu lateral (antes ficava à vista o menu da última área, sem relação com a tela);
 *  - tela `comum` (Telemetria, Documentação…) não muda a área nem é guardada como última tela;
 *  - Telemetria, Ajuda e Sobre passam pelo item do menu: título, painel e menu mudam juntos;
 *  - só um botão do topo fica aceso: o da tela comum aberta por ele ou, sem ela, o da área;
 *  - o navegador lembra a área e a última tela de cada uma, mas a escolha de quem já clicou e o
 *    endereço explícito (`/#traducao`) vencem a memória;
 *  - lembrança que aponta para tela inexistente ou de outra área é descartada.
 *
 * COMPORTAMENTO EM CASO DE FALHA: sem armazenamento no navegador, abre no Início e lembra só até
 * fechar a aba. Sem os botões na página, não liga nada e devolve `false`. Se o servidor não
 * responder se há trabalho em andamento, o aviso some: ele nunca afirma o que não conseguiu saber.
 */

const CHAVE_AREA = 'kronos.area';
const CHAVE_TELAS = 'kronos.areaUltimaTela';
const AREAS = ['inicio', 'animes', 'leitura'];
const AREA_PADRAO = 'inicio';
const INTERVALO_ANDAMENTO_MS = 10000;
/** O aviso de fim sai de dentro do trabalho; a fila só fica livre logo depois. */
const ESPERA_DO_FIM_MS = 1000;

let ultimaTela = {};
let alguemEscolheuTela = false;
let proximaConsulta = null;
let abrirItem = (item) => item.click();

/**
 * PROPÓSITO DE NEGÓCIO: lê uma lembrança do navegador.
 * INVARIANTES DO DOMÍNIO: nunca lança.
 * COMPORTAMENTO EM CASO DE FALHA: devolve `null` com o armazenamento bloqueado ou vazio.
 */
function ler(chave) {
    try {
        return localStorage.getItem(chave);
    } catch (e) {
        return null;
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: guarda uma lembrança no navegador.
 * INVARIANTES DO DOMÍNIO: nunca lança; a tela já trocou quando isto roda.
 * COMPORTAMENTO EM CASO DE FALHA: armazenamento bloqueado deixa a lembrança só nesta aba.
 */
function gravar(chave, valor) {
    try {
        localStorage.setItem(chave, valor);
    } catch (e) {
        // sem armazenamento a escolha vale até fechar a aba
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: lê a última tela de cada área.
 * INVARIANTES DO DOMÍNIO: só devolve texto por área conhecida; o conteúdo do navegador não é confiável.
 * COMPORTAMENTO EM CASO DE FALHA: valor ilegível vira objeto vazio.
 */
function lerUltimasTelas() {
    const telas = {};
    try {
        const guardado = JSON.parse(ler(CHAVE_TELAS) || '{}') || {};
        AREAS.forEach((area) => {
            if (typeof guardado[area] === 'string') telas[area] = guardado[area];
        });
    } catch (e) {
        return {};
    }
    return telas;
}

/** Itens do menu que abrem tela (o Sair é ação, não tela). */
const itensDeTela = () => [...document.querySelectorAll('.nav-menu .nav-item[data-target]')];

/** Área do item: a dele ou a do grupo em que está; `comum` serve às duas. */
const areaDoItem = (item) => item.closest('.nav-menu [data-area]')?.dataset.area || 'comum';

const areaAtual = () => document.body.dataset.area;

/**
 * PROPÓSITO DE NEGÓCIO: mostra os grupos da área e marca o botão dela no topo.
 * INVARIANTES DO DOMÍNIO: exatamente um botão fica marcado, também para o leitor de tela.
 * COMPORTAMENTO EM CASO DE FALHA: área desconhecida não muda nada.
 */
function mostrarArea(area) {
    if (!AREAS.includes(area)) return;
    document.body.dataset.area = area;
    acenderArea(area);
}

/** Acende o botão da área e apaga os outros; `null` apaga todos. */
function acenderArea(area) {
    document.querySelectorAll('[data-abrir-area]').forEach((botao) => {
        botao.setAttribute('aria-pressed', String(botao.dataset.abrirArea === area));
    });
}

/**
 * PROPÓSITO DE NEGÓCIO: mostra no topo onde a pessoa está: Telemetria, Ajuda, Sobre ou a área aberta.
 * INVARIANTES DO DOMÍNIO: só um botão do topo fica aceso, também para o leitor de tela; a área não muda. Tela com
 * botão próprio no topo esconde o menu lateral, que é da área; ao sair dela o menu volta.
 * COMPORTAMENTO EM CASO DE FALHA: tela sem botão no topo acende o da área aberta.
 */
function marcarTelaDoTopo(tela) {
    let temBotao = false;
    document.querySelectorAll('[data-tela-do-topo]').forEach((botao) => {
        const aberta = botao.dataset.telaDoTopo === tela;
        temBotao ||= aberta;
        if (aberta) botao.setAttribute('aria-current', 'page');
        else botao.removeAttribute('aria-current');
    });
    document.body.toggleAttribute('data-tela-sem-menu', temBotao);
    acenderArea(temBotao ? null : document.body.dataset.area);
}

/**
 * PROPÓSITO DE NEGÓCIO: abre a última tela usada na área, ou a primeira dela.
 * INVARIANTES DO DOMÍNIO: nunca abre tela de outra área.
 * COMPORTAMENTO EM CASO DE FALHA: área sem tela nenhuma só troca o menu.
 */
function abrirUltimaTela(area) {
    const itens = itensDeTela().filter((item) => areaDoItem(item) === area);
    const alvo = itens.find((item) => item.dataset.target === ultimaTela[area]) || itens[0];
    if (alvo) abrirItem(alvo);
}

/** Lê uma rota do servidor. Resposta ausente ou inesperada vira objeto vazio. */
async function consultar(rota) {
    try {
        const resposta = await fetch(rota);
        return resposta.ok ? await resposta.json() : {};
    } catch (e) {
        return {};
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: diz no topo em que área há trabalho rodando, para quem está em outra.
 * INVARIANTES DO DOMÍNIO: a fila é uma só, então no máximo uma área fica marcada. A rota da novel só é consultada com a
 * fila ocupada: na vitrine ela é recusada, e recusa repetida parece ataque.
 * COMPORTAMENTO EM CASO DE FALHA: resposta ausente ou inesperada esconde o aviso; tenta de novo no
 * próximo intervalo.
 */
async function atualizarAndamento() {
    const avisos = { animes: document.getElementById('area-animes-rodando'),
        leitura: document.getElementById('area-leitura-rodando') };
    if (!avisos.animes || !avisos.leitura) return;
    const ocupada = (await consultar('/api/pipeline/status')).mensagem === 'ocupada';
    const novel = ocupada && ['RODANDO', 'PARANDO'].includes((await consultar('/api/novels/traducao/rodada')).situacao);
    avisos.animes.hidden = !ocupada || novel;
    avisos.leitura.hidden = !novel;
    consultarDaquiA(INTERVALO_ANDAMENTO_MS);
}

/** Marca a próxima consulta e desmarca a que estava marcada: nunca há duas esperando. */
function consultarDaquiA(ms) {
    clearTimeout(proximaConsulta);
    proximaConsulta = setTimeout(atualizarAndamento, ms);
}

/**
 * PROPÓSITO DE NEGÓCIO: liga os botões do topo e já mostra o menu da área lembrada.
 * INVARIANTES DO DOMÍNIO: ver o cabeçalho do arquivo; chamar depois de a navegação estar ligada.
 * COMPORTAMENTO EM CASO DE FALHA: sem botões ou sem menu devolve `false` e a página fica no Início. Botão do
 * topo que aponta para tela inexistente não faz nada; a catraca das áreas impede que isso seja publicado.
 *
 * @param {(item: HTMLElement) => void} abrirItemDoMenu abre a tela do item e expande o grupo dele
 * @returns {boolean} `true` quando as áreas ficaram ligadas
 */
export function inicializarAreas(abrirItemDoMenu) {
    const botoes = document.querySelectorAll('[data-abrir-area]');
    const menu = document.querySelector('.nav-menu');
    if (!botoes.length || !menu) return false;

    if (abrirItemDoMenu) abrirItem = abrirItemDoMenu;
    ultimaTela = lerUltimasTelas();
    const lembrada = ler(CHAVE_AREA);
    mostrarArea(AREAS.includes(lembrada) ? lembrada : AREA_PADRAO);

    menu.addEventListener('click', (evento) => {
        const item = evento.target.closest('.nav-item[data-target]');
        if (!item) return;
        alguemEscolheuTela = true;
        marcarTelaDoTopo(item.dataset.target);
        const area = areaDoItem(item);
        if (!AREAS.includes(area)) return;
        ultimaTela[area] = item.dataset.target;
        mostrarArea(area);
        gravar(CHAVE_AREA, area);
        gravar(CHAVE_TELAS, JSON.stringify(ultimaTela));
    });
    botoes.forEach((botao) => {
        botao.addEventListener('click', () => {
            mostrarArea(botao.dataset.abrirArea);
            abrirUltimaTela(botao.dataset.abrirArea);
        });
    });
    document.querySelectorAll('[data-tela-do-topo]').forEach((botao) => {
        botao.addEventListener('click', () => {
            const item = itensDeTela().find((i) => i.dataset.target === botao.dataset.telaDoTopo);
            if (item) abrirItem(item);
        });
    });
    window.addEventListener('kronos:traducao-finalizada', () => consultarDaquiA(ESPERA_DO_FIM_MS));
    atualizarAndamento();
    return true;
}

/**
 * PROPÓSITO DE NEGÓCIO: volta para onde a pessoa estava quando recarrega a página.
 * INVARIANTES DO DOMÍNIO: não age se alguma tela já foi escolhida, por clique ou pelo endereço, enquanto
 * a página carregava.
 * COMPORTAMENTO EM CASO DE FALHA: sem lembrança válida, fica na primeira tela da área.
 */
export function abrirTelaLembrada() {
    if (!alguemEscolheuTela && document.querySelector('[data-abrir-area]')) abrirUltimaTela(areaAtual());
}

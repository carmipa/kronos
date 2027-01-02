import { mostrarAlerta } from '../js/app.js';

/**
 * PROPÓSITO DE NEGÓCIO: dá aos diagramas as cores do tema em uso.
 * INVARIANTES DO DOMÍNIO: as cores vêm de css/tema.css (`--diagrama-…`); vale para os próximos
 * desenhos, os que já estão na tela só mudam quando redesenhados.
 * COMPORTAMENTO EM CASO DE FALHA: lança o erro do próprio Mermaid; quem chama já conferiu que ele
 * carregou.
 */
function configurarMermaid() {
    const { atual, cor } = window.kronosTema;
    const texto = cor('--diagrama-texto');
    const no = cor('--diagrama-no');
    const borda = cor('--diagrama-borda');
    const grupo = cor('--diagrama-grupo');
    const fundo = cor('--diagrama-fundo');
    const nota = cor('--diagrama-nota');
    mermaid.initialize({
        startOnLoad: false,
        theme: atual() === 'claro' ? 'default' : 'dark',
        themeVariables: {
            primaryColor: no,
            primaryTextColor: texto,
            primaryBorderColor: borda,
            lineColor: cor('--diagrama-linha'),
            secondaryColor: grupo,
            tertiaryColor: fundo,
            background: fundo,
            mainBkg: no,
            nodeBorder: cor('--diagrama-contorno'),
            clusterBkg: grupo,
            titleColor: texto,
            edgeLabelBackground: grupo,
            actorBkg: no,
            actorBorder: borda,
            actorTextColor: texto,
            noteBkgColor: nota,
            noteTextColor: texto,
            activationBorderColor: cor('--diagrama-ativo'),
            activationBkgColor: nota,
            sequenceNumberColor: texto
        }
    });
}

/**
 * Painel "Documentação": busca o markdown bruto de docs/*.md via
 * /api/docs/{pagina} (ver DocumentacaoController no backend) e renderiza no
 * navegador com marked.js (Markdown → HTML) e mermaid.js (diagramas), sem
 * sair da aplicação. As mesmas páginas são a documentação oficial do
 * repositório no GitHub — aqui elas só são exibidas, nunca duplicadas.
 */
export function initDocumentacao() {
    const painel = document.getElementById('panel-documentacao');
    if (!painel) return;

    if (typeof marked === 'undefined' || typeof mermaid === 'undefined') {
        console.warn('[Documentação] marked.js/mermaid.js não carregados — painel de documentação ficará limitado.');
        return;
    }

    marked.setOptions({ gfm: true, breaks: false, pedantic: false });

    configurarMermaid();

    const elWelcome    = document.getElementById('doc-welcome');
    const elLoading    = document.getElementById('doc-loading');
    const elError      = document.getElementById('doc-error');
    const elErrorMsg   = document.getElementById('doc-error-msg');
    const elMarkdown   = document.getElementById('doc-markdown-view');
    const elBreadcrumb = document.getElementById('doc-breadcrumb-atual');

    let paginaAtual = '';
    let mdAtual = '';

    function mostrar(estado) {
        elWelcome.style.display  = estado === 'welcome'  ? '' : 'none';
        elLoading.style.display  = estado === 'loading'  ? '' : 'none';
        elError.style.display    = estado === 'error'    ? '' : 'none';
        elMarkdown.style.display = estado === 'markdown' ? '' : 'none';
    }

    function marcarAtivo(pagina) {
        document.querySelectorAll('.doc-nav-item').forEach(btn => {
            btn.classList.toggle('active', btn.dataset.pagina === pagina);
        });
    }

    // Links markdown do tipo "(02-instalacao.md)" viram navegação interna do
    // painel em vez de tentar abrir um arquivo .md cru no navegador.
    /**
     * PROPÓSITO DE NEGÓCIO: a tela já tem o título principal (h1 do cabeçalho); o "# Título" de
     * cada .md virava um SEGUNDO h1, e o leitor de tela perdia a hierarquia da página.
     *
     * INVARIANTES DO DOMÍNIO: cada título desce um nível (h1 vira h2 ... h6 fica h6) e leva a
     * classe do nível original (md-h1 ... md-h6), que é o que o CSS estiliza: a aparência não muda.
     * O .md continua com "#" — ele também é a documentação do GitHub.
     *
     * COMPORTAMENTO EM CASO DE FALHA: raiz sem títulos não muda; nada é lançado.
     */
    function rebaixarTitulos(raiz) {
        raiz.querySelectorAll('h1, h2, h3, h4, h5, h6').forEach((titulo) => {
            const nivel = Number(titulo.tagName[1]);
            const novo = document.createElement('h' + Math.min(6, nivel + 1));
            for (const atributo of titulo.attributes) novo.setAttribute(atributo.name, atributo.value);
            novo.classList.add('md-h' + nivel);
            novo.innerHTML = titulo.innerHTML;
            titulo.replaceWith(novo);
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o link de uma página da documentação para outra abre
     * dentro do programa, em vez de tirar a pessoa da tela.
     * INVARIANTES DO DOMÍNIO: o nome da página pode ter ponto, porque as páginas
     * das telas levam o número delas (`etapa-1.5-….md`), e a âncora pode ter
     * acento; link para fora do programa não é tocado.
     * COMPORTAMENTO EM CASO DE FALHA: link que não casa fica como veio.
     */
    function sanitizarLinks(html) {
        return html.replace(
            /href="(?:\.\/|\.\.\/)*(?:[a-zA-Z0-9_\-]+\/)?([a-zA-Z0-9_\-][a-zA-Z0-9_.\-]*)\.md(#[^"]*)?"/g,
            (_m, nome) => 'href="javascript:void(0)" data-pagina="' + nome + '" class="doc-md-link"'
        );
    }

    // Imagens em docs/*.md apontam para "../src/main/resources/static/img/..."
    // (caminho relativo correto para o GitHub renderizar o arquivo dentro de
    // docs/). Aqui reescreve para a URL raiz "/img/..." que o Quarkus
    // realmente serve, já que o markdown é injetado na página em "/".
    function sanitizarImagens(html) {
        return html.replace(
            /src="(?:\.\.\/)+src\/main\/resources\/static\/(img\/[^"]+)"/g,
            'src="/$1"'
        );
    }

    function renderizarMermaid() {
        elMarkdown.querySelectorAll('pre code.language-mermaid').forEach((code) => {
            const pre = code.parentElement;
            if (!pre || !pre.parentNode) return;
            const div = document.createElement('div');
            div.className = 'mermaid';
            div.textContent = code.textContent;
            pre.parentNode.replaceChild(div, pre);
        });
        const nos = elMarkdown.querySelectorAll('.mermaid');
        nos.forEach((no) => { no.dataset.fonte = no.textContent; });
        desenhar(nos);
    }

    /** Um desenho por vez: o Mermaid não aceita dois `run` ao mesmo tempo. */
    let desenhoAtual = Promise.resolve();
    function desenhar(nos) {
        if (nos.length === 0) return;
        desenhoAtual = desenhoAtual
            .then(() => mermaid.run({ nodes: nos }))
            .catch((e) => console.warn('[Mermaid]', e));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: refaz os diagramas da página aberta nas cores do tema novo.
     * INVARIANTES DO DOMÍNIO: parte do texto original guardado em `data-fonte`, nunca do desenho; só
     * desenha com a página à vista, porque escondido o Mermaid mede zero e o diagrama sai torto.
     * COMPORTAMENTO EM CASO DE FALHA: diagrama que não redesenha fica registrado no console do
     * navegador, e o texto da página continua legível.
     */
    function redesenharDiagramas() {
        if (!temaPendente || elMarkdown.offsetParent === null) return;
        temaPendente = false;
        const nos = [...elMarkdown.querySelectorAll('.mermaid')].filter((no) => no.dataset.fonte);
        desenhoAtual = desenhoAtual.then(() => {
            configurarMermaid();
            nos.forEach((no) => {
                no.removeAttribute('data-processed');
                no.textContent = no.dataset.fonte;
            });
        });
        desenhar(nos);
    }

    let temaPendente = false;
    document.addEventListener('kronos:tema-trocado', () => {
        temaPendente = true;
        redesenharDiagramas();
    });
    // Tema trocado em outra tela: os diagramas esperam a documentação voltar a aparecer
    new IntersectionObserver(redesenharDiagramas).observe(elMarkdown);

    /**
     * PROPÓSITO DE NEGÓCIO: a página escolhida no índice abre pelo começo, mesmo com a pessoa no fim da anterior.
     * INVARIANTES DO DOMÍNIO: quem rola é a janela. Só sobe quando o começo já passou da vista; em tela estreita o
     * índice fica acima do texto, e o destino é o texto, não o índice. Roda antes de trocar o
     * conteúdo: com a página curta do carregamento, a conta diria que já está no começo.
     * COMPORTAMENTO EM CASO DE FALHA: sem nada a rolar, a tela fica como está.
     */
    function voltarAoComecoDaPagina() {
        const indiceAcima = getComputedStyle(document.querySelector('#panel-documentacao .doc-sidebar')).position === 'static';
        const destino = document.querySelector(indiceAcima ? '#panel-documentacao .doc-content-area' : '#panel-documentacao .doc-layout');
        if (indiceAcima || destino.getBoundingClientRect().top < 0) destino.scrollIntoView({ block: 'start' });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no celular o índice fica recolhido num botão, para o texto aparecer logo.
     * INVARIANTES DO DOMÍNIO: só muda a classe `indice-aberto`, que o CSS usa até 768 px; no computador o índice
     * está sempre à vista. O botão diz ao leitor de tela se o índice está aberto.
     * COMPORTAMENTO EM CASO DE FALHA: sem o botão na página, não faz nada.
     */
    const btnIndice = document.getElementById('btn-doc-indice');
    function mostrarIndice(aberto) {
        if (!btnIndice) return;
        btnIndice.closest('.doc-sidebar').classList.toggle('indice-aberto', aberto);
        btnIndice.setAttribute('aria-expanded', String(aberto));
        document.getElementById('btn-doc-indice-texto').textContent = aberto ? 'Fechar o índice' : 'Abrir o índice';
    }
    btnIndice?.addEventListener('click', () => mostrarIndice(btnIndice.getAttribute('aria-expanded') !== 'true'));

    function carregarPagina(pagina, titulo) {
        mostrarIndice(false);
        if (!pagina) {
            voltarAoComecoDaPagina();
            mostrar('welcome');
            marcarAtivo('');
            elBreadcrumb.textContent = 'Visão Geral';
            paginaAtual = '';
            mdAtual = '';
            return;
        }

        if (pagina === paginaAtual && elMarkdown.style.display !== 'none') return;

        voltarAoComecoDaPagina();
        mostrar('loading');
        marcarAtivo(pagina);
        elBreadcrumb.textContent = titulo || pagina;
        paginaAtual = pagina;

        fetch('/api/docs/' + encodeURIComponent(pagina))
            .then(res => {
                if (!res.ok) throw new Error('HTTP ' + res.status);
                return res.text();
            })
            .then(md => {
                mdAtual = md;
                // Remove as linhas de navegação anterior/próximo (tabela markdown)
                // — dentro do painel isso é redundante com o menu lateral.
                const mdLimpo = md
                    .replace(/^\s*\|.*?\[←[^\]]+\].*?\|.*?\n?$/gm, '')
                    .replace(/^\s*\|.*?\[[^\]]+→\].*?\|.*?\n?$/gm, '');

                let html = marked.parse(mdLimpo);
                html = sanitizarLinks(html);
                html = sanitizarImagens(html);
                elMarkdown.innerHTML = html;
                rebaixarTitulos(elMarkdown);

                elMarkdown.querySelectorAll('a.doc-md-link').forEach(a => {
                    const pg = a.dataset.pagina;
                    a.addEventListener('click', () => {
                        const btn = document.querySelector('.doc-nav-item[data-pagina="' + pg + '"]');
                        carregarPagina(pg, btn ? btn.dataset.titulo : pg);
                    });
                });

                renderizarMermaid();
                mostrar('markdown');
            })
            .catch(err => {
                console.error('[Documentação]', err);
                elErrorMsg.textContent = 'Não foi possível carregar "' + pagina + '". ' + err.message;
                mostrar('error');
            });
    }

    document.querySelectorAll('.doc-nav-item').forEach(btn => {
        btn.addEventListener('click', () => carregarPagina(btn.dataset.pagina, btn.dataset.titulo));
    });

    document.querySelectorAll('.doc-welcome-card').forEach(card => {
        card.addEventListener('click', () => carregarPagina(card.dataset.pagina, card.dataset.titulo));
    });

    const btnCopiar = document.getElementById('btn-doc-copiar');
    if (btnCopiar) {
        btnCopiar.addEventListener('click', async () => {
            if (!mdAtual) {
                mostrarAlerta('Selecione uma página de documentação primeiro.', 'aviso');
                return;
            }
            try {
                await navigator.clipboard.writeText(mdAtual);
                mostrarAlerta('Markdown copiado para a área de transferência!', 'sucesso');
            } catch (e) {
                mostrarAlerta('Não foi possível copiar automaticamente.', 'erro');
            }
        });
    }

    const btnExportar = document.getElementById('btn-doc-exportar');
    if (btnExportar) {
        btnExportar.addEventListener('click', () => {
            if (!mdAtual) {
                mostrarAlerta('Selecione uma página de documentação primeiro.', 'aviso');
                return;
            }
            const blob = new Blob([mdAtual], { type: 'text/markdown;charset=utf-8' });
            const url = URL.createObjectURL(blob);
            const a = document.createElement('a');
            a.href = url;
            a.download = (paginaAtual || 'documentacao') + '.md';
            document.body.appendChild(a);
            a.click();
            document.body.removeChild(a);
            URL.revokeObjectURL(url);
        });
    }

    const btnImprimir = document.getElementById('btn-doc-imprimir');
    if (btnImprimir) {
        btnImprimir.addEventListener('click', () => window.print());
    }

    mostrar('welcome');
}

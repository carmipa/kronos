/**
 * TEMA CLARO E ESCURO — aplica a escolha da pessoa e liga o botão de sol e lua do topo.
 *
 * PROPÓSITO DE NEGÓCIO: quem trabalha de dia ou lê capítulos longos pode preferir fundo claro; quem
 * revisa legenda à noite, o escuro. A escolha vale para o painel inteiro e para as páginas de erro.
 *
 * INVARIANTES DO DOMÍNIO:
 *  - carrega na `<head>`, sem `defer` nem `type="module"`: o tema entra antes da primeira pintura, e
 *    quem escolheu o claro não vê a tela piscar em escuro;
 *  - o escuro é o padrão; o que o navegador lembrar só vale se for um dos dois nomes conhecidos;
 *  - trocar o tema só muda cores: nenhum trabalho para e nenhum formulário se perde. Quem desenha
 *    fora do CSS (gráfico, diagrama) escuta `kronos:tema-trocado` e se redesenha;
 *  - as cores ficam em `css/tema.css`, e aqui não há nenhuma.
 *
 * COMPORTAMENTO EM CASO DE FALHA: com o armazenamento do navegador bloqueado, o tema troca do mesmo
 * jeito e volta ao escuro na próxima abertura. Sem o botão na página, só aplica o tema lembrado.
 */
(function () {
    'use strict';

    const CHAVE = 'kronos.tema';
    const TEMAS = ['escuro', 'claro'];
    const PADRAO = 'escuro';
    const raiz = document.documentElement;

    /**
     * PROPÓSITO DE NEGÓCIO: descobre com que tema a página abre.
     * INVARIANTES DO DOMÍNIO: só devolve um nome de `TEMAS`; o conteúdo do navegador não é confiável.
     * COMPORTAMENTO EM CASO DE FALHA: armazenamento bloqueado, vazio ou com outro valor dá o escuro.
     */
    function lembrado() {
        try {
            const valor = localStorage.getItem(CHAVE);
            return TEMAS.includes(valor) ? valor : PADRAO;
        } catch (e) {
            return PADRAO;
        }
    }

    /** Tema em uso agora. */
    function atual() {
        return raiz.dataset.tema === 'claro' ? 'claro' : 'escuro';
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê uma cor do tema em uso, para quem pinta fora do CSS.
     * INVARIANTES DO DOMÍNIO: recebe o nome da variável de `css/tema.css` (ex.: `--accent-cyan`).
     * COMPORTAMENTO EM CASO DE FALHA: variável inexistente devolve texto vazio.
     */
    function cor(variavel) {
        return getComputedStyle(raiz).getPropertyValue(variavel).trim();
    }

    /** Cor com transparência a partir de um canal (`--realce-rgb`), no formato que o canvas entende. */
    function corComForca(canal, forca) {
        return `rgba(${cor(canal).split(/\s+/).join(', ')}, ${forca})`;
    }

    /** O nome do botão não muda ("Tema escuro"); o que muda é estar ou não ligado. */
    function marcarBotoes() {
        document.querySelectorAll('[data-trocar-tema]').forEach((botao) => {
            botao.setAttribute('aria-pressed', String(atual() === 'escuro'));
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca o tema da página toda e lembra a escolha.
     * INVARIANTES DO DOMÍNIO: nome desconhecido não muda nada; o aviso sai depois das cores novas.
     * COMPORTAMENTO EM CASO DE FALHA: sem armazenamento, a escolha vale até recarregar.
     */
    function trocar(tema) {
        if (!TEMAS.includes(tema)) return;
        raiz.dataset.tema = tema;
        try {
            localStorage.setItem(CHAVE, tema);
        } catch (e) {
            // sem armazenamento a escolha vale até recarregar
        }
        marcarBotoes();
        document.dispatchEvent(new CustomEvent('kronos:tema-trocado', { detail: { tema } }));
    }

    raiz.dataset.tema = lembrado();
    window.kronosTema = { atual, cor, corComForca, trocar };

    document.addEventListener('DOMContentLoaded', marcarBotoes);
    document.addEventListener('click', (e) => {
        const botao = e.target.closest?.('[data-trocar-tema]');
        if (!botao) return;
        trocar(atual() === 'escuro' ? 'claro' : 'escuro');
        // No toque o foco fica no botão, e a dica ficaria aberta por cima da página
        if (e.pointerType === 'touch' || e.pointerType === 'pen') {
            botao.closest('.dica')?.setAttribute('data-fechada', '');
        }
    });
})();

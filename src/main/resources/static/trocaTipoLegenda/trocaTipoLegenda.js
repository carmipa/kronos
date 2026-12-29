import { logNoConsole, mostrarAlerta } from '../js/app.js';

const PAINEL_HTML = 'trocaTipoLegenda/trocaTipoLegenda.html?v=3.8';

/** A pasta da auditoria que está na tela e quantas legendas ela tem; null sem auditoria válida. */
let escaneada = null;

/** O mesmo para a aba Cor da Fonte, que tem a própria busca; null sem busca válida. */
let examinadaParaCor = null;

/**
 * PROPÓSITO DE NEGÓCIO: escreve o nome da coluna dentro da célula, para a tabela continuar legível
 * quando vira cartão em tela estreita e o cabeçalho some.
 *
 * INVARIANTES DO DOMÍNIO: o texto é o mesmo do título da coluna; no formato de tabela ele fica
 * escondido pelo CSS, então o nome nunca aparece duas vezes.
 *
 * COMPORTAMENTO EM CASO DE FALHA: só monta texto fixo desta tela; não consulta nada e não lança erro.
 */
const rotuloDaCelula = (coluna) => `<span class="td-rotulo">${coluna}</span>`;

/**
 * PROPÓSITO DE NEGÓCIO: a primeira linha de toda confirmação que grava diz em qual pasta, para ninguém
 * alterar as legendas de outra obra por causa de um caminho esquecido no campo.
 *
 * INVARIANTES DO DOMÍNIO: a contagem só aparece quando é a da pasta mostrada.
 *
 * COMPORTAMENTO EM CASO DE FALHA: sem auditoria dessa pasta, sai só o caminho.
 */
function linhaDaPasta(pasta, contagem = escaneada) {
    if (contagem?.pasta !== pasta) return `Pasta: ${pasta}\n\n`;
    return `Pasta: ${pasta} (${contagem.total} legenda${contagem.total === 1 ? '' : 's'})\n\n`;
}

/** Texto do que ficou nas subpastas (a 1.3 só lê a pasta escolhida); vazio quando não há nada. */
function textoSubpastas(n) {
    if (n > 0) return `${n} legenda(s) em subpastas não entram nesta ferramenta: escolha a subpasta para tratá-las.`;
    if (n < 0) return 'Não deu para conferir se há legendas nas subpastas.';
    return '';
}

function escapeHtml(texto) {
    return String(texto ?? '')
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

async function carregarPainelHtml() {
    const painel = document.getElementById('panel-troca-tipo-legenda');
    if (!painel || painel.dataset.moduloCarregado === 'true') {
        return painel;
    }

    const resposta = await fetch(PAINEL_HTML);
    if (!resposta.ok) {
        throw new Error(`Falha ao carregar ${PAINEL_HTML}`);
    }

    painel.innerHTML = await resposta.text();
    painel.dataset.moduloCarregado = 'true';
    return painel;
}

/**
 * Alterna entre as três ferramentas do menu, que rodam em momentos diferentes do fluxo:
 * troca de fontes antes de traduzir, achatamento de estilos e cor da fonte depois.
 *
 * A auditoria de fontes e o card de substituição pertencem à aba 1 — ficam ocultos
 * enquanto outra aba está aberta e voltam ao estado anterior no retorno, para que uma
 * tabela de fontes não fique pendurada embaixo do botão de outra ferramenta.
 */
function vincularAbas() {
    const abas = Array.from(document.querySelectorAll('#panel-troca-tipo-legenda .troca-aba'));
    if (abas.length === 0) return;

    const cardsDaAbaFontes = () => [
        document.getElementById('area-auditoria-resultado'),
        document.getElementById('card-correcao-desbloqueado')
    ].filter(Boolean);

    // Guarda o que estava visível na aba 1 para restaurar sem "ressuscitar" card fechado.
    let visiveisNaAbaFontes = null;

    const ativar = (nome) => {
        abas.forEach(aba => {
            const ativa = aba.dataset.aba === nome;
            aba.classList.toggle('ativo', ativa);
            aba.setAttribute('aria-selected', String(ativa));
        });
        document.querySelectorAll('#panel-troca-tipo-legenda .troca-aba-painel').forEach(painel => {
            painel.classList.toggle('hidden', painel.id !== `painel-aba-${nome}`);
        });

        if (nome !== 'fontes') {
            if (visiveisNaAbaFontes === null) {
                visiveisNaAbaFontes = cardsDaAbaFontes()
                    .filter(card => !card.classList.contains('hidden'))
                    .map(card => card.id);
            }
            cardsDaAbaFontes().forEach(card => card.classList.add('hidden'));
        } else if (visiveisNaAbaFontes !== null) {
            const restaurar = visiveisNaAbaFontes;
            visiveisNaAbaFontes = null;
            cardsDaAbaFontes()
                .filter(card => escaneada && restaurar.includes(card.id))
                .forEach(card => card.classList.remove('hidden'));
        }
    };

    abas.forEach(aba => aba.addEventListener('click', () => ativar(aba.dataset.aba)));
}

function vincularEventos() {
    const btnEscanear = document.getElementById('btn-escanear-fontes');
    const btnAplicar = document.getElementById('btn-aplicar-substituicoes');
    const btnForcarArial = document.getElementById('btn-forcar-arial');
    const btnAchatar = document.getElementById('btn-achatar-estilos');
    const btnLimpar = document.querySelector('.btn-clear-form[data-form="form-troca-tipo-legenda"]');
    const inputEntrada = document.getElementById('troca-tipo-legenda-entrada');
    
    const areaResultado = document.getElementById('area-auditoria-resultado');
    const cardCorrecao = document.getElementById('card-correcao-desbloqueado');
    const tabelaFontesCorpo = document.querySelector('#tabela-fontes tbody');
    const tituloCorrecaoFontes = document.getElementById('titulo-correcao-fontes');
    const textoCorrecaoFontes = document.getElementById('texto-correcao-fontes');
    
    const badgeTotal = document.getElementById('badge-total-arquivos');
    const badgeProblemas = document.getElementById('badge-arquivos-problemas');
    const btnToggleOk = document.getElementById('btn-toggle-arquivos-ok');
    const avisoSubpastas = document.getElementById('aviso-subpastas-troca');

    if (!btnEscanear || !inputEntrada || !tabelaFontesCorpo) return;

    let ultimoResultadoAuditoria = null;
    let mostrarArquivosOk = false;

    const renderizarTabelaAuditoria = (data) => {
        tabelaFontesCorpo.innerHTML = '';

        if (!data.arquivos || data.arquivos.length === 0) {
            tabelaFontesCorpo.innerHTML = `<tr><td colspan="6" style="text-align:center; color: var(--text-muted);">Nenhum arquivo de legenda nesta pasta.</td></tr>`;
            if (btnToggleOk) btnToggleOk.classList.add('hidden');
            return;
        }

        // Ilegível é um terceiro grupo, sempre visível: antes caía em "OK", escondido atrás de
        // "Mostrar OK", e a tela dizia que nenhuma legenda precisava de alteração.
        const comErro = (arq) => Boolean(arq.erroLeitura);
        const arquivosComErro = data.arquivos.filter(comErro);
        const arquivosComProblemas = data.arquivos.filter(arq =>
            !comErro(arq) && (arq.fontes || []).some(fonteInfo => fonteInfo.problematica)
        );
        const arquivosOk = data.arquivos.filter(arq =>
            !comErro(arq) && !(arq.fontes || []).some(fonteInfo => fonteInfo.problematica)
        );
        const arquivosVisiveis = mostrarArquivosOk
            ? [...arquivosComErro, ...arquivosComProblemas, ...arquivosOk]
            : [...arquivosComErro, ...arquivosComProblemas];

        if (btnToggleOk) {
            if (arquivosOk.length > 0) {
                btnToggleOk.classList.remove('hidden');
                // o ícone do rótulo vai junto do texto, que muda a cada clique
                btnToggleOk.innerHTML = '<span class="material-symbols-outlined icone-rotulo" aria-hidden="true" translate="no">visibility</span>'
                    + (mostrarArquivosOk ? `Ocultar ${arquivosOk.length} OK` : `Mostrar ${arquivosOk.length} OK`);
            } else {
                btnToggleOk.classList.add('hidden');
            }
        }

        if (arquivosVisiveis.length === 0) {
            tabelaFontesCorpo.innerHTML = `
                <tr>
                    <td colspan="6" style="text-align:center; color: var(--accent-green); font-weight: 700;">
                        Nenhuma legenda precisa de alteração. ${arquivosOk.length} arquivo(s) estão OK.
                    </td>
                </tr>
            `;
            return;
        }

        arquivosVisiveis.forEach(arq => {
            const nomeArq = arq.arquivo;
            const nomeArqSeguro = escapeHtml(nomeArq);
            const tipoLegenda = escapeHtml(arq.tipoLegenda || 'ASS/SSA');
            if (comErro(arq)) {
                const trErro = document.createElement('tr');
                trErro.className = 'linha-auditoria-problema';
                trErro.innerHTML = `
                    <td class="td-arquivo-legenda" title="${nomeArqSeguro}">${rotuloDaCelula('Arquivo')}<strong>${nomeArqSeguro}</strong></td>
                    <td>${rotuloDaCelula('Tipo')}<span class="meta-badge">${tipoLegenda}</span></td>
                    <td>${rotuloDaCelula('Diagnóstico')}<strong style="color: var(--accent-red);">Erro de leitura</strong></td>
                    <td>${rotuloDaCelula('Fonte(s)')}<code>${escapeHtml(arq.erroLeitura)}</code></td>
                    <td>${rotuloDaCelula('Ação Sugerida')}<span style="color: var(--accent-yellow);">Conferir o arquivo: não abriu como .ass/.ssa</span></td>
                    <td>${rotuloDaCelula('Decisão')}<span style="color: var(--text-muted);">Fica de fora: nenhum botão altera este arquivo</span></td>
                `;
                tabelaFontesCorpo.appendChild(trErro);
                return;
            }
            const fontesProblematicas = (arq.fontes || []).filter(fonteInfo => fonteInfo.problematica);
            const fontesDoArquivo = (arq.fontes || []);
            const temProblema = fontesProblematicas.length > 0;
            const tr = document.createElement('tr');
            if (temProblema) {
                tr.className = 'linha-auditoria-problema';
            }

            const diagnosticoHtml = temProblema
                ? '<span class="status-badge pulse-red">Problema</span>'
                : '<span class="status-badge pulse-green">OK</span>';

            const fontesHtml = temProblema
                ? fontesProblematicas.map(fonteInfo => {
                    const estiloSeguro = escapeHtml(fonteInfo.estilo);
                    const fonteAtualSegura = escapeHtml(fonteInfo.fonteAtual);
                    const fonteSugeridaSegura = escapeHtml(fonteInfo.fonteSugerida);
                    return `<code>${estiloSeguro}: ${fonteAtualSegura} -> ${fonteSugeridaSegura}</code>`;
                }).join('<br>')
                : fontesDoArquivo.map(fonteInfo => {
                    const estiloSeguro = escapeHtml(fonteInfo.estilo);
                    const fonteAtualSegura = escapeHtml(fonteInfo.fonteAtual);
                    return `<code>${estiloSeguro}: ${fonteAtualSegura}</code>`;
                }).join('<br>') || '<span style="color: var(--text-muted);">Sem estilos declarados</span>';

            const acaoHtml = temProblema
                ? '<strong style="color: var(--accent-green);">Substituir por Arial</strong>'
                : '<span style="color: var(--text-muted);">OK automático; Arial manual disponível</span>';

            const decisaoHtml = temProblema
                ? '<span class="status-badge pulse-red">Alterar se aplicar lote</span>'
                : '<span class="status-badge pulse-green">Operador decide</span>';

            tr.innerHTML = `
                <td class="td-arquivo-legenda" title="${nomeArqSeguro}">${rotuloDaCelula('Arquivo')}<strong>${nomeArqSeguro}</strong></td>
                <td>${rotuloDaCelula('Tipo')}<span class="meta-badge">${tipoLegenda}</span></td>
                <td>${rotuloDaCelula('Diagnóstico')}${diagnosticoHtml}</td>
                <td>${rotuloDaCelula('Fonte(s)')}${fontesHtml}</td>
                <td>${rotuloDaCelula('Ação Sugerida')}${acaoHtml}</td>
                <td>${rotuloDaCelula('Decisão')}${decisaoHtml}</td>
            `;
            tabelaFontesCorpo.appendChild(tr);
        });
    };

    if (btnToggleOk) {
        btnToggleOk.addEventListener('click', () => {
            if (!ultimoResultadoAuditoria) return;
            mostrarArquivosOk = !mostrarArquivosOk;
            renderizarTabelaAuditoria(ultimoResultadoAuditoria);
        });
    }

    // Ação do Botão: Escanear Fontes
    btnEscanear.addEventListener('click', async () => {
        const caminho = inputEntrada.value.trim();
        if (!caminho) {
            mostrarAlerta('Informe a pasta com as legendas a serem auditadas!', 'erro');
            return;
        }

        logNoConsole('console-troca-tipo-legenda', `Iniciando escaneamento de fontes em: ${caminho}`, 'info');
        btnEscanear.disabled = true;

        // Oculta cards antigos
        areaResultado.classList.add('hidden');
        cardCorrecao.classList.add('hidden');
        if (btnAplicar) btnAplicar.disabled = false;
        if (btnForcarArial) btnForcarArial.disabled = false;
        if (btnToggleOk) {
            btnToggleOk.classList.add('hidden');
        }
        if (avisoSubpastas) {
            avisoSubpastas.classList.add('hidden');
            document.getElementById('aviso-subpastas-troca-texto').textContent = '';
        }
        ultimoResultadoAuditoria = null;
        escaneada = null;
        mostrarArquivosOk = false;
        tabelaFontesCorpo.innerHTML = '';

        try {
            const res = await fetch('/api/troca-legenda/escanear', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ diretorioLegendas: caminho })
            });

            const data = await res.json().catch(() => ({}));

            if (!res.ok) {
                throw new Error(data.erro || 'Falha ao realizar auditoria de fontes');
            }
            if (inputEntrada.value.trim() !== caminho) {
                logNoConsole('console-troca-tipo-legenda', 'A pasta mudou durante o escaneamento. Escaneie de novo.', 'aviso');
                return;
            }
            escaneada = { pasta: caminho, total: data.totalArquivosAnalisados };

            // Exibir a área de resultados
            areaResultado.classList.remove('hidden');
            const totalComErro = data.totalComErroLeitura || 0;
            badgeTotal.textContent = `${data.totalArquivosAnalisados} arquivos`;
            badgeProblemas.textContent = `${data.totalComProblemas} com problemas`
                + (totalComErro > 0 ? ` · ${totalComErro} ilegível(is)` : '');

            if (data.totalComProblemas > 0 || totalComErro > 0) {
                badgeProblemas.className = 'meta-badge score'; // Destaca em vermelho/rosa
            } else {
                badgeProblemas.className = 'meta-badge genre'; // Destaca em verde
            }

            const avisoDasSubpastas = textoSubpastas(data.legendasEmSubpastas ?? 0);
            if (avisoSubpastas && avisoDasSubpastas) {
                document.getElementById('aviso-subpastas-troca-texto').textContent = avisoDasSubpastas;
                avisoSubpastas.classList.remove('hidden');
            }

            ultimoResultadoAuditoria = data;
            renderizarTabelaAuditoria(data);

            const temProblemas = data.totalComProblemas > 0;
            const temArquivos = data.totalArquivosAnalisados > 0;

            if (temArquivos) {
                cardCorrecao.classList.remove('hidden');
                if (btnAplicar) btnAplicar.disabled = !temProblemas;
                if (btnForcarArial) btnForcarArial.disabled = false;
                if (tituloCorrecaoFontes) {
                    tituloCorrecaoFontes.textContent = temProblemas
                        ? 'Fontes Legacy/ANSI Detectadas'
                        : 'Normalização Manual Disponível';
                }
                if (textoCorrecaoFontes) {
                    textoCorrecaoFontes.textContent = temProblemas
                        ? 'Alto risco de renderização incorreta de acentos PT-BR. Você pode aplicar a correção automática ou forçar Arial em todos os estilos.'
                        : 'A auditoria automática não encontrou problema obrigatório, mas você pode trocar os Fontname dos estilos para Arial se a legenda estiver ruim na TV.';
                }
            }

            if (totalComErro > 0) {
                logNoConsole('console-troca-tipo-legenda', `${totalComErro} arquivo(s) não abriram como .ass/.ssa e ficam de fora; o motivo está na tabela.`, 'aviso');
            }
            if (avisoDasSubpastas) {
                logNoConsole('console-troca-tipo-legenda', avisoDasSubpastas, 'aviso');
            }
            if (!temArquivos) {
                cardCorrecao.classList.add('hidden');
                logNoConsole('console-troca-tipo-legenda', 'Auditoria concluída: nenhuma legenda .ass/.ssa nesta pasta.', 'aviso');
                mostrarAlerta('Nenhuma legenda nesta pasta.' + (avisoDasSubpastas ? ' ' + avisoDasSubpastas : ''), 'aviso');
            } else if (temProblemas) {
                logNoConsole('console-troca-tipo-legenda', `Auditoria concluída: ${data.totalComProblemas} de ${data.totalArquivosAnalisados} arquivos possuem fontes vietnamitas legadas de alto risco. Área de substituição liberada!`, 'aviso');
                mostrarAlerta('Auditoria concluída! Fontes legadas problemáticas foram detectadas.', 'aviso');
            } else if (totalComErro > 0) {
                logNoConsole('console-troca-tipo-legenda', `Auditoria concluída: nenhuma fonte antiga nos arquivos lidos, mas ${totalComErro} não puderam ser lidos.`, 'aviso');
                mostrarAlerta(`${totalComErro} arquivo(s) não puderam ser lidos — veja a tabela.`, 'aviso');
            } else {
                logNoConsole('console-troca-tipo-legenda', `Auditoria concluída: ${data.totalArquivosAnalisados} arquivo(s) analisado(s). Normalização manual para Arial disponível.`, 'sucesso');
                mostrarAlerta('Auditoria concluída. Se quiser, você pode normalizar as fontes para Arial.', 'sucesso');
            }

        } catch (err) {
            logNoConsole('console-troca-tipo-legenda', `Erro: ${err.message}`, 'erro');
            mostrarAlerta(err.message, 'erro');
        } finally {
            btnEscanear.disabled = false;
        }
    });

    // O que está na tela é a auditoria da pasta escaneada: mudou o campo, ela e os botões saem juntos.
    inputEntrada.addEventListener('input', () => {
        if (!escaneada || inputEntrada.value.trim() === escaneada.pasta) return;
        escaneada = null;
        areaResultado.classList.add('hidden');
        cardCorrecao.classList.add('hidden');
    });

    const aplicarTrocaFontes = async (forcarArial) => {
            if (!escaneada) return;
            const caminho = escaneada.pasta;
            if (forcarArial) {
                // O texto antigo dizia "somente o cabeçalho" e "não altera as falas": a operação também
                // troca o \fn de fonte antiga dentro das falas e grava no próprio arquivo.
                const ok = window.confirm(linhaDaPasta(caminho)
                    + 'Forçar Arial GRAVA NO PRÓPRIO ARQUIVO cada .ass/.ssa desta pasta (as subpastas não entram).\n\n'
                    + 'O Fontname de todos os estilos vira Arial e, nas falas e comentários, o \\fn de fonte '
                    + 'vietnamita antiga vira \\fnArial. Não achata estilos, não remove efeitos e não muda o '
                    + 'texto visível nem os tempos.\n\n'
                    + 'Antes de gravar, cada arquivo alterado é copiado para backups/troca_tipo_legenda_<data>/.\n\n'
                    + 'Continuar?');
                if (!ok) return;
            }

            logNoConsole('console-troca-tipo-legenda',
                forcarArial
                    ? `Solicitando normalização manual de fontes para Arial em: ${caminho}`
                    : `Solicitando substituição de fontes em lote em: ${caminho}`,
                'info');
            if (forcarArial && btnForcarArial) btnForcarArial.disabled = true;
            if (!forcarArial && btnAplicar) btnAplicar.disabled = true;

            try {
                const res = await fetch('/api/troca-legenda/aplicar', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ diretorioLegendas: caminho, forcarArial })
                });

                const data = await res.json().catch(() => ({}));

                if (!res.ok) {
                    throw new Error(data.erro || 'Falha ao iniciar substituição de fontes');
                }

                logNoConsole('console-troca-tipo-legenda', data.mensagem || 'Substituição iniciada.', 'sucesso');
                mostrarAlerta(
                    forcarArial
                        ? 'Normalização para Arial iniciada! Acompanhe os logs.'
                        : 'Processo de substituição de fontes iniciado! Acompanhe os logs.',
                    'sucesso');

                // Oculta a área de substituição para evitar duplo clique
                cardCorrecao.classList.add('hidden');
            } catch (err) {
                logNoConsole('console-troca-tipo-legenda', `Erro: ${err.message}`, 'erro');
                mostrarAlerta(err.message, 'erro');
                if (forcarArial && btnForcarArial) btnForcarArial.disabled = false;
                if (!forcarArial && btnAplicar) btnAplicar.disabled = false;
            }
    };

    // Ação do Botão: Aplicar Substituições
    if (btnAplicar) {
        btnAplicar.addEventListener('click', () => aplicarTrocaFontes(false));
    }

    if (btnForcarArial) {
        btnForcarArial.addEventListener('click', () => aplicarTrocaFontes(true));
    }

    // Ação do Botão: Achatar Estilos Decorativos (OP/ED/Sign -> Default)
    if (btnAchatar) {
        btnAchatar.addEventListener('click', async () => {
            const caminho = inputEntrada.value.trim();
            if (!caminho) {
                mostrarAlerta('Informe a pasta com as legendas a serem achatadas!', 'erro');
                return;
            }
            const ok = window.confirm(linhaDaPasta(caminho)
                + 'Achatar estilos decorativos grava os .ass NO LOCAL (com backup automático em backups/).\n\n'
                + 'Aberturas/encerramentos e placas de fonte diferente do Default viram legenda branca simples '
                + '(sem posição/fade). Diálogo comum e o Karaokê Simples não são tocados.\n\nContinuar?');
            if (!ok) return;

            logNoConsole('console-troca-tipo-legenda', `Solicitando achatamento de estilos decorativos em: ${caminho}`, 'info');
            btnAchatar.disabled = true;
            try {
                const res = await fetch('/api/troca-legenda/achatar-estilos', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ diretorioLegendas: caminho })
                });
                const data = await res.json().catch(() => ({}));
                if (!res.ok) {
                    throw new Error(data.erro || 'Falha ao iniciar o achatamento de estilos');
                }
                logNoConsole('console-troca-tipo-legenda', data.mensagem || 'Achatamento iniciado.', 'sucesso');
                mostrarAlerta('Achatamento de estilos decorativos iniciado! Acompanhe os logs.', 'sucesso');
            } catch (err) {
                logNoConsole('console-troca-tipo-legenda', `Erro: ${err.message}`, 'erro');
                mostrarAlerta(err.message, 'erro');
            } finally {
                btnAchatar.disabled = false;
            }
        });
    }

    // Ação de Limpeza do Formulário
    if (btnLimpar) {
        btnLimpar.addEventListener('click', () => {
            areaResultado.classList.add('hidden');
            cardCorrecao.classList.add('hidden');
            tabelaFontesCorpo.innerHTML = '';
            ultimoResultadoAuditoria = null;
            escaneada = null;
            mostrarArquivosOk = false;
            if (btnToggleOk) {
                btnToggleOk.classList.add('hidden');
            }
            logNoConsole('console-troca-tipo-legenda', 'Formulário e resultados limpos.', 'info');
        });
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: liga a aba Cor da Fonte: lista os estilos da pasta, deixa a pessoa escolher
 * quais mudam e manda gravar a cor nova.
 *
 * INVARIANTES DO DOMÍNIO: só grava na pasta que foi procurada, com os estilos marcados na tabela e
 * depois de confirmação que diz pasta, cor e estilos. Mudou o campo da pasta, a lista sai da tela.
 * Botão desabilitado sempre diz o motivo em texto.
 *
 * COMPORTAMENTO EM CASO DE FALHA: erro do servidor vai para o console e o alerta, e nada é gravado
 * por esta tela; resposta de uma pasta que já não está no campo é descartada.
 */
function vincularCor() {
    const inputEntrada = document.getElementById('troca-tipo-legenda-entrada');
    const btnExaminar = document.getElementById('btn-examinar-estilos');
    const btnAplicar = document.getElementById('btn-aplicar-cor');
    const btnLimpar = document.querySelector('.btn-clear-form[data-form="form-troca-tipo-legenda"]');
    const area = document.getElementById('area-cor-estilos');
    const corpo = document.querySelector('#tabela-estilos-cor tbody');
    const resumo = document.getElementById('resumo-cor');
    const aviso = document.getElementById('aviso-cor');
    const avisoTexto = document.getElementById('aviso-cor-texto');
    const motivo = document.getElementById('motivo-cor-desabilitada');
    const inputCor = document.getElementById('cor-nova');
    const amostra = document.getElementById('amostra-cor');
    if (!inputEntrada || !btnExaminar || !btnAplicar || !area || !corpo || !inputCor) return;

    const console13 = (mensagem, tipo) => logNoConsole('console-troca-tipo-legenda', mensagem, tipo);
    const estilosMarcados = () => Array.from(corpo.querySelectorAll('input[type="checkbox"]:checked'))
        .map(caixa => caixa.value);
    let gravando = false;

    const pintarAmostra = () => { amostra.style.color = inputCor.value; };

    const atualizarBotao = () => {
        const total = estilosMarcados().length;
        btnAplicar.disabled = gravando || total === 0;
        motivo.textContent = total === 0
            ? 'Marque pelo menos um estilo na tabela para liberar o botão.'
            : `${total} estilo(s) marcado(s) para mudar de cor.`;
    };

    const esconder = () => {
        examinadaParaCor = null;
        area.classList.add('hidden');
        corpo.innerHTML = '';
    };

    const celulaCores = (cores) => (cores || []).length === 0
        ? '<span class="cor-ajuda">Não deu para ler</span>'
        : cores.map(cor => `<span class="cor-atual"><span class="cor-quadro" data-cor="${escapeHtml(cor)}" aria-hidden="true"></span><code>${escapeHtml(cor)}</code></span>`).join(' ');

    const desenhar = (estilos) => {
        corpo.innerHTML = estilos.map((estilo, i) => `
            <tr>
                <td>${rotuloDaCelula('Mudar')}<input type="checkbox" id="estilo-cor-${i}" value="${escapeHtml(estilo.nome)}" ${estilo.sugerido ? 'checked' : ''}></td>
                <td>${rotuloDaCelula('Estilo')}<label for="estilo-cor-${i}"><strong translate="no">${escapeHtml(estilo.nome)}</strong></label></td>
                <td>${rotuloDaCelula('Linhas')}${estilo.falas} em ${estilo.arquivos} arquivo(s)</td>
                <td>${rotuloDaCelula('Cor atual')}${celulaCores(estilo.cores)}</td>
                <td class="cor-exemplo">${rotuloDaCelula('Exemplo')}${escapeHtml(estilo.exemplo || 'Só desenho, sem texto')}</td>
                <td>${rotuloDaCelula('Observação')}${escapeHtml(estilo.motivo || (estilo.preservadas > 0
                    ? `${estilo.preservadas} linha(s) de placa ou música mantêm a cor de antes` : 'Fala'))}</td>
            </tr>`).join('');
        corpo.querySelectorAll('.cor-quadro').forEach(quadro => {
            quadro.style.backgroundColor = quadro.dataset.cor;
        });
        atualizarBotao();
    };

    inputCor.addEventListener('input', pintarAmostra);
    corpo.addEventListener('change', atualizarBotao);
    inputEntrada.addEventListener('input', () => {
        if (examinadaParaCor && inputEntrada.value.trim() !== examinadaParaCor.pasta) esconder();
    });
    if (btnLimpar) btnLimpar.addEventListener('click', esconder);

    btnExaminar.addEventListener('click', async () => {
        const caminho = inputEntrada.value.trim();
        if (!caminho) {
            mostrarAlerta('Informe a pasta com as legendas!', 'erro');
            return;
        }
        console13(`Procurando os estilos das legendas em: ${caminho}`, 'info');
        btnExaminar.disabled = true;
        esconder();
        try {
            const res = await fetch('/api/troca-legenda/estilos', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ diretorioLegendas: caminho })
            });
            const data = await res.json().catch(() => ({}));
            if (!res.ok) throw new Error(data.erro || 'Falha ao procurar os estilos');
            if (inputEntrada.value.trim() !== caminho) {
                console13('A pasta mudou durante a busca. Procure de novo.', 'aviso');
                return;
            }

            const avisos = [textoSubpastas(data.legendasEmSubpastas ?? 0),
                ...(data.errosDeLeitura || []).map(erro => `Não abriu e fica de fora: ${erro}`)].filter(Boolean);
            avisos.forEach(texto => console13(texto, 'aviso'));
            if ((data.estilos || []).length === 0) {
                console13('Nenhum estilo com fala nas legendas .ass/.ssa desta pasta.', 'aviso');
                mostrarAlerta(['Nenhum estilo com fala nesta pasta.', ...avisos].join(' '), 'aviso');
                return;
            }

            examinadaParaCor = { pasta: caminho, total: data.totalArquivos };
            resumo.textContent = `${data.estilos.length} estilo(s) em ${data.totalArquivos} legenda(s). Confira os marcados antes de mudar a cor.`;
            avisoTexto.textContent = avisos.join(' ');
            aviso.classList.toggle('hidden', avisos.length === 0);
            desenhar(data.estilos);
            pintarAmostra();
            area.classList.remove('hidden');
            console13(`Busca concluída: ${data.estilos.length} estilo(s) em ${data.totalArquivos} legenda(s).`, 'sucesso');
        } catch (err) {
            console13(`Erro: ${err.message}`, 'erro');
            mostrarAlerta(err.message, 'erro');
        } finally {
            btnExaminar.disabled = false;
        }
    });

    btnAplicar.addEventListener('click', async () => {
        const estilos = estilosMarcados();
        if (!examinadaParaCor || gravando || estilos.length === 0) return;
        const caminho = examinadaParaCor.pasta;
        const cor = inputCor.value.toUpperCase();
        const ok = window.confirm(linhaDaPasta(caminho, examinadaParaCor)
            + `Mudar a cor GRAVA NO PRÓPRIO ARQUIVO cada .ass/.ssa desta pasta (as subpastas não entram).\n\n`
            + `Cor nova: ${cor}\nEstilos: ${estilos.join(', ')}\n\n`
            + 'O texto e os tempos não mudam. Antes de gravar, cada arquivo alterado é copiado para '
            + 'backups/cor_da_fonte_<data>/.\n\nContinuar?');
        if (!ok) return;

        console13(`Solicitando a cor ${cor} para ${estilos.join(', ')} em: ${caminho}`, 'info');
        gravando = true;
        atualizarBotao();
        try {
            const res = await fetch('/api/troca-legenda/cor', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ diretorioLegendas: caminho, cor, estilos })
            });
            const data = await res.json().catch(() => ({}));
            if (!res.ok) throw new Error(data.erro || 'Falha ao iniciar a troca de cor');
            console13(data.mensagem || 'Troca de cor iniciada.', 'sucesso');
            mostrarAlerta('Troca de cor iniciada! Acompanhe os logs.', 'sucesso');
            // A lista mostrava a cor de antes: sai da tela para ninguém repetir em cima dela.
            esconder();
        } catch (err) {
            console13(`Erro: ${err.message}`, 'erro');
            mostrarAlerta(err.message, 'erro');
        } finally {
            gravando = false;
            atualizarBotao();
        }
    });
}

export async function initTrocaTipoLegenda() {
    try {
        await carregarPainelHtml();
        vincularAbas();
        vincularEventos();
        vincularCor();
        document.dispatchEvent(new CustomEvent('troca-tipo-legenda:painel-carregado'));
    } catch (err) {
        console.error('[Menu Troca Tipo Legenda] Erro ao inicializar módulo:', err);
        const painel = document.getElementById('panel-troca-tipo-legenda');
        if (painel) {
            painel.innerHTML = '<div class="glass-card"><p class="card-desc">Não foi possível carregar a interface de Troca de Tipo de Legenda.</p></div>';
        }
    }
}

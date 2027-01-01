import { logNoConsole, mostrarAlerta } from '../js/app.js';
// O MESMO módulo da Tradução Local, da Revisão de Lore e da 3.3 — nunca uma cópia: invariante 10
// do projeto. Pedido de Paulo em 2026-09-02: o remux é a etapa mais longa do pipeline (vídeo de
// gigabytes por episódio, uma temporada inteira por lote) e era justamente a que terminava em
// silêncio, com o operador longe da máquina.
import { armarAvisoSonoro, tocarAvisoSonoro, mensagemDoAviso } from '../js/avisoSonoro.js';

/**
 * PROPÓSITO DE NEGÓCIO: segura o botão até a fila do pipeline reportar "livre", que é o
 * instante em que o ÚLTIMO arquivo do lote terminou de ser remuxado e publicado.
 *
 * INVARIANTES DO DOMÍNIO: o POST apenas ENFILEIRA — ele responde na hora e o trabalho roda em
 * segundo plano. Sem esta espera, "terminou", "falhou" e "ainda rodando" saem iguais para quem
 * saiu de perto, e o aviso sonoro tocaria no aceite da fila em vez de no fim do trabalho.
 *
 * COMPORTAMENTO EM CASO DE FALHA: rede caída ou status indisponível encerra a espera com aviso
 * no console e devolve false: o botão é liberado e a tela não diz que o lote terminou.
 *
 * @returns {Promise<boolean>} true só quando a fila foi vista livre
 */
async function acompanharConclusao() {
    try {
        for (;;) {
            const resposta = await fetch('/api/pipeline/status', { cache: 'no-store' });
            if (!resposta.ok) {
                logNoConsole('console-remuxer',
                    `Não foi possível acompanhar a fila (HTTP ${resposta.status}).`, 'aviso');
                return false;
            }
            const dados = await resposta.json();
            if (dados.mensagem === 'livre') return true;
            await new Promise(resolve => setTimeout(resolve, 1000));
        }
    } catch (erro) {
        logNoConsole('console-remuxer', `Não foi possível acompanhar o estado da fila: ${erro.message}`, 'aviso');
        return false;
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: diz qual das três opções da faixa pt_br_unica está marcada.
 *
 * INVARIANTES DO DOMÍNIO: 'com' (montar com a faixa) é o padrão; 'sem' monta sem ela e
 * 'acrescentar' só a põe em MKVs já prontos.
 *
 * COMPORTAMENTO EM CASO DE FALHA: página antiga em cache, sem as opções, devolve 'com', que é
 * também o padrão do servidor.
 *
 * @returns {'com'|'sem'|'acrescentar'}
 */
function modoDaFaixaUnica() {
    return document.querySelector('input[name="remuxer-modo"]:checked')?.value || 'com';
}

/** Pasta que o servidor cria quando o destino fica em branco, conforme a opção marcada. */
function pastaPadraoDoModo() {
    return modoDaFaixaUnica() === 'acrescentar' ? 'mkv_com_pt_br_unica' : 'mkv_final_ptbr';
}

/**
 * PROPÓSITO DE NEGÓCIO: troca os rótulos e as ajudas dos campos conforme a opção marcada, para a
 * pessoa saber que pasta cada campo espera.
 *
 * INVARIANTES DO DOMÍNIO: os textos dos dois modos já estão na página e só um aparece por vez; o
 * sincronismo fica desligado, com o motivo escrito, quando só se acrescenta a faixa.
 *
 * COMPORTAMENTO EM CASO DE FALHA: campo que não existir na página é pulado; o envio lê a opção
 * marcada, e não o que a tela mostra.
 */
function aplicarModo() {
    const acrescentar = modoDaFaixaUnica() === 'acrescentar';
    document.querySelectorAll('#panel-remuxer [data-remuxer-modo]').forEach(el => {
        el.hidden = (el.dataset.remuxerModo === 'acrescentar') !== acrescentar;
    });
    const sincronismo = document.getElementById('remuxer-sync-offset');
    if (sincronismo) sincronismo.disabled = acrescentar;
    const legendas = document.getElementById('remuxer-legendas');
    if (legendas) {
        legendas.placeholder = acrescentar
            ? "Vazio = procura 'traducao_ptbr_unica' dentro da pasta dos MKVs"
            : "Vazio = procura 'traducao_ptbr' dentro da pasta de vídeos";
    }
}

/**
 * PROPÓSITO DE NEGÓCIO: mantém o cartão de destino dizendo, em português e antes do clique,
 * para onde os MKVs vão — a subpasta padrão ou a pasta escolhida.
 *
 * INVARIANTES DO DOMÍNIO: campo em branco SEMPRE significa a subpasta padrão dentro da pasta de
 * vídeos, nunca "não vai gravar"; o texto exibido é o caminho digitado, sem reinterpretação. O
 * cartão acompanha a opção marcada e o botão Limpar, que volta à opção inicial.
 *
 * COMPORTAMENTO EM CASO DE FALHA: se o cartão não existir na página (tela antiga em cache), a
 * função não faz nada e o envio do formulário continua funcionando — o resumo é conveniência,
 * não pré-requisito.
 */
function sincronizarCartaoDeDestino() {
    const campo = document.getElementById('remuxer-destino');
    const etiqueta = document.getElementById('remuxer-destino-etiqueta');
    const resumo = document.getElementById('remuxer-destino-resumo');
    if (!campo || !etiqueta || !resumo) return;

    const alvoTexto = resumo.querySelector('span:last-child');

    const atualizar = () => {
        const escolhido = campo.value.trim();
        etiqueta.textContent = escolhido ? 'pasta escolhida' : 'pasta padrão';
        etiqueta.classList.toggle('escolhido', Boolean(escolhido));
        if (!alvoTexto) return;
        alvoTexto.innerHTML = escolhido
            ? 'Vai gravar em <code translate="no"></code>.'
            : 'Vai gravar em <code translate="no"></code>, dentro da pasta de vídeos.';
        // textContent, não interpolação: nome de pasta do acervo tem colchete e acento, e
        // um caminho digitado não pode virar HTML.
        alvoTexto.querySelector('code').textContent = escolhido || pastaPadraoDoModo();
    };

    campo.addEventListener('input', atualizar);
    campo.addEventListener('change', atualizar);

    const trocarModo = () => { aplicarModo(); atualizar(); };
    const form = document.getElementById('form-remuxer');
    form?.querySelectorAll('input[name="remuxer-modo"]').forEach(opcao =>
        opcao.addEventListener('change', trocarModo));
    // O Limpar geral (app.js) só esvazia textos e listas, e sem avisar ninguém.
    form?.querySelector('.btn-clear-form')?.addEventListener('click', () => {
        const inicial = document.getElementById('remuxer-modo-com');
        if (inicial) inicial.checked = true;
        const sincronismo = document.getElementById('remuxer-sync-offset');
        if (sincronismo) sincronismo.value = '';
        setTimeout(trocarModo, 0);
    });
    trocarModo();
}

/**
 * PROPÓSITO DE NEGÓCIO: coleta as opções da etapa final, solicita o remux seguro
 * e encaminha ao console o aceite ou a recusa real da API.
 * INVARIANTES DO DOMÍNIO: offset é inteiro dentro de 24 horas; política de
 * preservação das legendas é sempre enviada explicitamente; o destino do MKV é
 * declarado no console ANTES do envio, dizendo se é o padrão ou o escolhido — o
 * operador não deve descobrir onde o arquivo foi parar procurando no disco. A opção da faixa
 * pt_br_unica é lida uma vez, no clique, e vale para o lote inteiro.
 * COMPORTAMENTO EM CASO DE FALHA: HTTP 400/409 e falha de rede são exibidos sem
 * anunciar que o remux começou.
 */
export function initRemuxer() {
    const form = document.getElementById('form-remuxer');
    if (!form) return;

    // Evita duplicar o listener se a inicialização for executada múltiplas vezes
    if (form.dataset.listenerRegistered === 'true') return;
    form.dataset.listenerRegistered = 'true';

    sincronizarCartaoDeDestino();

    form.addEventListener('submit', async (e) => {
        e.preventDefault();
        
        const submitBtn = form.querySelector('button[type="submit"]');
        if (submitBtn) {
            submitBtn.disabled = true;
            submitBtn.style.opacity = '0.6';
            submitBtn.style.cursor = 'not-allowed';
        }

        // A trava de obra já desabilita este botão até a escolha (2026-09-02, ordem de Paulo:
        // a 5.1 deixou de ser tela auxiliar). Esta checagem é a segunda camada: botão
        // desabilitado é UI, e o painel é reinjetado por fetch — uma reaplicação que falhe
        // deixaria o botão vivo sem ninguém ver. Regra do projeto: esconder botão não é
        // autorização.
        const selectContexto = document.getElementById('remuxer-contexto');
        const opcaoObra = selectContexto?.selectedOptions?.[0];
        if (!opcaoObra || opcaoObra.disabled) {
            logNoConsole('console-remuxer',
                'Escolha a obra antes de iniciar o remux — os MKVs publicados levam o nome dela.', 'erro');
            mostrarAlerta('Escolha a obra antes de iniciar o remux!', 'erro');
            if (submitBtn) {
                submitBtn.disabled = false;
                submitBtn.style.opacity = '';
                submitBtn.style.cursor = '';
            }
            return;
        }
        const nomeDaObra = opcaoObra.text.trim();

        const entrada = document.getElementById('remuxer-videos').value.trim();
        // `saida` é o nome histórico do campo no contrato da API, mas o que ele carrega é a
        // pasta das LEGENDAS. Quem diz onde o MKV final é gravado é `pastaDestino`.
        const saida = document.getElementById('remuxer-legendas').value.trim();
        const campoDestino = document.getElementById('remuxer-destino');
        const pastaDestino = campoDestino ? campoDestino.value.trim() : '';
        const syncOffsetRaw = document.getElementById('remuxer-sync-offset').value.trim();
        const modo = modoDaFaixaUnica();
        const soAcrescentarFaixaUnica = modo === 'acrescentar';
        const incluirFaixaUnica = modo !== 'sem';
        const syncOffsetMs = syncOffsetRaw && !soAcrescentarFaixaUnica ? parseInt(syncOffsetRaw, 10) : null;
        // As legendas originais SEMPRE sobrevivem (decisão do Paulo, 2026-07-29). O campo segue
        // no corpo para não quebrar contrato, e o servidor o ignora — não existe mais caminho
        // que apague faixa. O checkbox da tela é só informativo, marcado e desabilitado.
        const preservarLegendasOriginais = true;

        if (syncOffsetMs !== null && (!Number.isInteger(syncOffsetMs) || Math.abs(syncOffsetMs) > 86400000)) {
            logNoConsole('console-remuxer', 'Sincronismo inválido: use um inteiro entre -86400000 e 86400000 ms.', 'erro');
            if (submitBtn) {
                submitBtn.disabled = false;
                submitBtn.style.opacity = '';
                submitBtn.style.cursor = '';
            }
            return;
        }

        // Este clique É o gesto que libera o áudio no navegador — um AudioContext criado fora de
        // um gesto do usuário nasce 'suspended' e não emite som, sem erro e sem log. O estado é
        // DITO agora, em três valores: quem vai sair de perto durante um lote de horas precisa
        // saber ANTES se pode confiar no som, não depois de perder o fim.
        const estadoAviso = armarAvisoSonoro();
        logNoConsole('console-remuxer', mensagemDoAviso(estadoAviso),
            estadoAviso === 'armado' ? 'info' : 'aviso');

        logNoConsole('console-remuxer', soAcrescentarFaixaUnica
            ? 'Solicitando a faixa pt_br_unica em MKVs já prontos...'
            : 'Solicitando remux de vídeos com legendas traduzidas...', 'info');
        logNoConsole('console-remuxer', `Obra: ${nomeDaObra}`, 'info');
        logNoConsole('console-remuxer', `Pasta de Vídeos: ${entrada}`, 'info');
        if (saida) logNoConsole('console-remuxer', `${soAcrescentarFaixaUnica ? 'Pasta das faixas pt_br_unica' : 'Pasta de Legendas'}: ${saida}`, 'info');
        logNoConsole('console-remuxer', pastaDestino
            ? `Destino dos MKVs finais: ${pastaDestino} (escolhido)`
            : `Destino dos MKVs finais: subpasta "${pastaPadraoDoModo()}" dentro da pasta de vídeos (padrão)`, 'info');
        if (syncOffsetMs) logNoConsole('console-remuxer', `Sincronismo manual: ${syncOffsetMs}ms`, 'info');
        logNoConsole('console-remuxer', soAcrescentarFaixaUnica
            ? 'Faixas do MKV: todas preservadas. Só entra a pt_br_unica, como primeira legenda.'
            : 'Faixas originais: preservadas. A PT-BR completa entra como legenda padrão.', 'info');
        if (!soAcrescentarFaixaUnica) {
            logNoConsole('console-remuxer', incluirFaixaUnica
                ? 'Faixa pt_br_unica: incluída como primeira legenda. Episódio sem ela pronta fica pendente.'
                : 'Faixa pt_br_unica: não incluída.', 'info');
        }

        try {
            const res = await fetch('/api/remuxar', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ entrada, saida, syncOffsetMs, preservarLegendasOriginais, pastaDestino,
                    incluirFaixaUnica, soAcrescentarFaixaUnica })
            });

            if (!res.ok) {
                const erroTexto = await res.text();
                let mensagem = erroTexto;
                try {
                    mensagem = JSON.parse(erroTexto).mensagem || erroTexto;
                } catch (_) {
                    // Resposta textual permanece como está.
                }
                throw new Error(mensagem || 'Erro interno ao iniciar remuxer');
            }

            const data = await res.json();
            logNoConsole('console-remuxer', 'Remuxer aceito pela fila; acompanhe o resultado real abaixo.', 'sucesso');
            if (data.mensagem) {
                logNoConsole('console-remuxer', data.mensagem, 'info');
            }

            // Daqui até "livre" é o lote inteiro rodando: um MKV de gigabytes por episódio.
            if (await acompanharConclusao()) {
                // O alerta VISUAL vem primeiro e SEMPRE: som depende de permissão do navegador, de
                // volume e de a aba não estar no mudo. Se o som fosse a única rede, "terminou"
                // ficaria indistinguível de "ainda rodando" justamente quando o navegador recusa.
                logNoConsole('console-remuxer',
                    'Remux do lote encerrado. O quadro acima diz o que foi publicado.', 'info');
                mostrarAlerta('Remux finalizado! Confira o status no console.', 'info');
                tocarAvisoSonoro();
            } else {
                logNoConsole('console-remuxer', 'Fim da passada NÃO confirmado: ela pode continuar no servidor. '
                    + 'Espere o quadro final aparecer no console antes de começar outra.', 'aviso');
                mostrarAlerta('Fim NÃO confirmado: o trabalho pode continuar no servidor. Veja o console.', 'aviso');
            }
        } catch (err) {
            logNoConsole('console-remuxer', `Erro ao iniciar remuxer: ${err.message}`, 'erro');
        } finally {
            // O botão fica preso enquanto a fila trabalha (o `await` acima) e volta ao fim do
            // lote. O debounce de 3s que existia aqui protegia só contra a rajada de cliques —
            // e deixava o botão vivo durante horas de remux, convidando a um segundo disparo
            // que o servidor recusaria com 409.
            if (submitBtn) {
                submitBtn.disabled = false;
                submitBtn.style.opacity = '';
                submitBtn.style.cursor = '';
            }
        }
    });
}

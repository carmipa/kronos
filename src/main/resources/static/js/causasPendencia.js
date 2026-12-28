const MODELO = 'Veja no LM Studio se o modelo carregado é o certo.';
const MODELO_E_OBRA = 'Veja no LM Studio se o modelo carregado é o certo, e se a obra escolhida é a desta pasta.';

/**
 * PROPÓSITO DE NEGÓCIO: diz em palavras simples cada causa de fala sem tradução e o que fazer a respeito.
 * Usado pela telemetria e pelo cartão da rodada pausada: [nome, explicação, o que fazer].
 * INVARIANTES DO DOMÍNIO: os códigos são os da lista única de causas do programa (CausaRaizPendencia).
 * COMPORTAMENTO EM CASO DE FALHA: código fora da lista aparece como veio, sem explicação (ver descreverCausa).
 */
const CAUSAS_PENDENCIA = {
    MARCADORES_CORROMPIDOS: ['Formatação estragada', 'O modelo perdeu ou mudou as marcas de itálico, posição ou cor.', MODELO],
    RESPOSTA_TRUNCADA: ['Resposta cortada', 'O modelo atingiu o limite de tamanho e a fala chegou pela metade.', 'Aumente max-tokens no application.yml e reinicie o KRONOS.'],
    IDENTIFICADOR_NUMERICO_ALTERADO: ['Número trocado', 'A tradução mudou ou perdeu um número do original.', MODELO],
    ESTRUTURA_DIVERGENTE: ['Linhas diferentes', 'A resposta veio com outra quantidade de falas ou de quebras.', MODELO],
    CONTEUDO_NAO_ANCORADO: ['Conteúdo inventado', 'O português estava limpo, mas dizia outra coisa.', MODELO_E_OBRA],
    RECUSA_DO_MODELO: ['Modelo não traduziu', 'O modelo comentou a tarefa ou se recusou a fazê-la.', MODELO],
    RESIDUO: ['Sobrou outro idioma', 'A tradução ficou com palavras em inglês ou em outro idioma.', MODELO_E_OBRA],
    VAZIA: ['Resposta vazia', 'O modelo não devolveu texto.', 'Veja no LM Studio se o modelo continua carregado e sem erro.'],
    ECO: ['Repetiu o original', 'O modelo devolveu a fala em inglês, sem traduzir.', MODELO],
    OUTRA: ['Outra causa', 'Nenhuma das causas conhecidas. Se crescer, falta uma causa nesta lista.', 'Leia os exemplos e o console antes de decidir.']
};

export function descreverCausa(codigo) {
    return CAUSAS_PENDENCIA[codigo] ?? [codigo, '', CAUSAS_PENDENCIA.OUTRA[2]];
}

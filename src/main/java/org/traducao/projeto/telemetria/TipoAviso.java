package org.traducao.projeto.telemetria;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: o motivo de um aviso como código fechado. O aviso local cita a fala ou o verso que
 * falhou, e isso não vai para o dataset público; o motivo vai, e é ele que serve a quem estuda as falhas.
 *
 * <p>INVARIANTES DO DOMÍNIO: a ordem importa: o motivo mais específico vem antes do que também casaria. Do
 * texto do aviso nada é aproveitado além do código e, no aviso de omissão, da quantidade.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: aviso desconhecido vira {@link #OUTRO}, nunca o texto dele.
 */
enum TipoAviso {
    ITALICO_DESCARTADO("Itálico descartado"),
    REFEITA_SEM_MARCADOR("Refeita sem marcador"),
    OBRA_DIVERGENTE_DO_CONTEXTO("NÃO confere com o contexto", "NAO confere com o contexto"),
    CACHE_INVALIDADO("do cache anterior invalidada"),
    LINHA_PESADA_MANTIDA("Linha ASS pesada mantida"),
    ENTRADA_JA_TRADUZIDA("Entrada parece já traduzida"),
    LETRA_REVISADA_MANTIDA("revisada por você foi mantida"),
    PALAVRA_FORA_DO_DICIONARIO("Palavra fora do dicionario", "Palavra fora do dicionário"),
    SERVIDOR_LLM_INDISPONIVEL("Servidor LLM indisponível"),
    SERVIDOR_LLM_RECUSOU("servidor LLM recusou"),
    FALHA_DE_COMUNICACAO("falhou na comunicação"),
    TAGS_CORROMPIDAS("tags corrompidas pelo LLM"),
    ECO_DO_ORIGINAL("devolveu o texto original sem tradução"),
    SEM_TRADUCAO_ACEITAVEL("não produziu tradução aceitável"),
    MARCADOR_PERDIDO("perdeu os marcadores", "Marcadores de formatacao", "Marcadores de formatação", "Marcador perdido"),
    TAGS_OU_QUEBRAS_DIVERGENTES("tags ASS/SSA ou quebras"),
    LOCUTOR_INVENTADO("Locutor/narração inventado"),
    DESPROPORCIONAL("Tradução desproporcional"),
    NUMERO_ALTERADO("identificador numérico alterado"),
    ENTIDADE_TROCADA("Entidade trocada"),
    EXEMPLO_DO_PROMPT_COPIADO("Exemplo do prompt copiado"),
    POLARIDADE_INVERTIDA("Polaridade invertida"),
    PERGUNTA_PERDIDA("Pergunta perdida"),
    RECUSA_OU_META_RESPOSTA("Recusa/meta-resposta", "Meta-resposta"),
    PREAMBULO("Preâmbulo detectado"),
    RESIDUO_DE_INGLES("Resíduo gringo", "Resíduo em inglês"),
    OUTRO_IDIOMA("Idioma incorreto", "Palavra de outro idioma"),
    CENSURA_OU_MARKDOWN("Censura/markdown"),
    CONTAGEM_DE_LINHAS_DIVERGENTE("linha(s) para"),
    CAMADA_UNICA_SEM_TRADUCAO("de camada única"),
    SEM_RESPOSTA("não retornou tradução"),
    VERSO_PERDIDO("Verso perdido"),
    /** O registro local guarda até 30 avisos por execução e só a contagem do resto. */
    OMITIDO_NO_REGISTRO("avisos omitidos"),
    OUTRO;

    /** O motivo vem no começo; mais adiante o aviso cita a fala, que pode conter qualquer palavra. */
    private static final int ALCANCE = 170;
    private static final Pattern OMITIDOS = Pattern.compile("^\\(\\+(\\d{1,9}) avisos omitidos");

    private final List<String> sinais;

    TipoAviso(String... sinais) {
        this.sinais = List.of(sinais);
    }

    /** O código do aviso; ver o cabeçalho da classe. */
    static TipoAviso de(String aviso) {
        if (aviso == null) {
            return OUTRO;
        }
        if (OMITIDOS.matcher(aviso).find()) {
            return OMITIDO_NO_REGISTRO;
        }
        String comeco = aviso.substring(0, Math.min(ALCANCE, aviso.length()));
        for (TipoAviso tipo : values()) {
            if (tipo != OMITIDO_NO_REGISTRO && tipo.sinais.stream().anyMatch(comeco::contains)) {
                return tipo;
            }
        }
        return OUTRO;
    }

    /** Quantos avisos este texto representa: um, ou o total que o registro local resumiu. */
    static int quantidade(String aviso) {
        Matcher omitidos = OMITIDOS.matcher(aviso == null ? "" : aviso);
        return omitidos.find() ? Integer.parseInt(omitidos.group(1)) : 1;
    }
}

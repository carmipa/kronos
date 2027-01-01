package org.traducao.projeto.novels.domain.traducao;

import org.traducao.projeto.novels.domain.GeneroPessoa;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Termo;

import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o que o modelo recebe junto do parágrafo: as regras da tradução, os nomes da série que aparecem
 * ali e o que veio logo antes.
 *
 * <p>INVARIANTES DO DOMÍNIO: não usa a lore nem o prompt dos animes. Só leva os termos do próprio parágrafo. Não traz
 * frase de exemplo, porque o modelo local copia o exemplo para a tradução. Mudou o texto das regras, a conferência ou o
 * acabamento de um idioma, sobe a versão dele: é ela que diz que a tradução guardada ficou velha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem termos e sem contexto, os blocos deles não aparecem.
 */
public final class PromptDeNovel {

    private static final int VERSAO_DO_JAPONES = 2;
    private static final int VERSAO_DO_INGLES = 2;
    static final int PARAGRAFOS_DE_CONTEXTO = 3;
    static final int LETRAS_DE_CONTEXTO = 1_200;

    private static final String REGRAS_DO_JAPONES = """
        Você é tradutor literário. Traduza um trecho de um romance do japonês para o português do Brasil.

        Regras:
        - Traduza tudo, frase por frase. Não resuma, não pule e não acrescente nada.
        - Mantenha quem fala, quem faz a ação e o tempo da narração.
        - Mantenha negações, perguntas, números e quantidades.
        - Use português natural de livro, com o tom do original: formal, informal ou rude.
        - Não deixe nenhuma palavra em japonês e não use outro idioma.
        - Escreva os nomes próprios com letras do nosso alfabeto.
        - Responda só com a tradução, em uma linha, sem comentário, nota ou título.""";

    private static final String REGRAS_DO_INGLES = """
        Você é tradutor literário. Traduza um trecho de um romance do inglês para o português do Brasil.

        Regras:
        - Traduza tudo, frase por frase. Não resuma, não pule e não acrescente nada.
        - Mantenha quem fala, quem faz a ação e o tempo da narração.
        - Mantenha negações, perguntas, números e quantidades.
        - Use português natural de livro, com o tom do original: formal, informal ou rude.
        - Não traduza ao pé da letra expressão que não existe em português.
        - Mantenha as aspas onde começa e onde termina cada fala.
        - Não deixe nenhuma palavra em inglês, a não ser nome próprio, e não use outro idioma.
        - Dê uma versão só, sem outra opção nem explicação.
        - Responda só com a tradução, em uma linha, sem comentário, nota ou título.""";

    private PromptDeNovel() {
    }

    /** Sobe quando muda o jeito de traduzir desse idioma. */
    static int versao(IdiomaDeOrigem idioma) {
        return switch (idioma) {
            case JAPONES -> VERSAO_DO_JAPONES;
            case INGLES -> VERSAO_DO_INGLES;
        };
    }

    /** As regras, os nomes do parágrafo e o contexto. */
    public static String montar(IdiomaDeOrigem idioma, List<Termo> termos, List<String> contexto) {
        StringBuilder prompt = new StringBuilder(switch (idioma) {
            case JAPONES -> REGRAS_DO_JAPONES;
            case INGLES -> REGRAS_DO_INGLES;
        });
        if (!termos.isEmpty()) {
            prompt.append("\n\nNomes desta série. Use exatamente estas formas:");
            termos.forEach(termo -> prompt.append("\n- ").append(termo.japones()).append(" = ")
                .append(termo.portugues()).append(descricao(termo)));
        }
        if (!contexto.isEmpty()) {
            prompt.append("\n\nO que vem logo antes no livro, já traduzido. Serve para entender a cena. "
                + "Não traduza de novo e não repita:");
            contexto.forEach(anterior -> prompt.append("\n").append(anterior));
        }
        return prompt.toString();
    }

    /** Os últimos trechos que cabem no limite, na ordem do livro. */
    public static List<String> queCabem(List<String> anteriores) {
        List<String> cabem = new ArrayList<>();
        int letras = 0;
        for (int i = anteriores.size() - 1; i >= 0 && cabem.size() < PARAGRAFOS_DE_CONTEXTO; i--) {
            letras += anteriores.get(i).length();
            if (letras > LETRAS_DE_CONTEXTO) {
                break;
            }
            cabem.addFirst(anteriores.get(i));
        }
        return cabem;
    }

    private static String descricao(Termo termo) {
        return switch (termo.tipo()) {
            case PESSOA -> termo.genero() == GeneroPessoa.FEMININO ? " (pessoa, feminino)"
                : termo.genero() == GeneroPessoa.MASCULINO ? " (pessoa, masculino)" : " (pessoa)";
            case MAQUINA -> " (máquina)";
            case FACCAO -> " (grupo)";
            case LUGAR -> " (lugar)";
            case PATENTE -> " (patente ou cargo)";
            case TERMO -> "";
        };
    }
}

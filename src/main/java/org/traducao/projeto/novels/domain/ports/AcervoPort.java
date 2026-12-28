package org.traducao.projeto.novels.domain.ports;

import org.traducao.projeto.novels.domain.Capitulo;
import org.traducao.projeto.novels.domain.Estante;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.Obra;
import org.traducao.projeto.novels.domain.traducao.ParagrafoTraduzido;
import org.traducao.projeto.novels.domain.traducao.TraducaoDoCapitulo;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: guarda as obras e o glossário de cada série na máquina de quem lê.
 *
 * <p>INVARIANTES DO DOMÍNIO: a obra aparece inteira ou não aparece. O mesmo arquivo não entra duas vezes. Remover
 * tira da estante sem apagar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@link org.traducao.projeto.novels.domain.AcervoMudouException} quando o disco
 * não está como a tela mostrava; {@link org.traducao.projeto.novels.domain.NovelException} nas outras recusas.
 */
public interface AcervoPort {

    /** Onde a obra foi guardada. */
    record Local(String serie, String obra) {
    }

    /** O glossário e a versão dele, que volta na hora de salvar. */
    record GlossarioGuardado(Glossario glossario, String versao) {
    }

    Estante estante();

    Local guardar(String nomeDaSerie, Obra ficha, List<Capitulo> capitulos);

    /** A ficha do volume, com a lista de capítulos. */
    Obra ficha(String serie, String obra);

    Capitulo capitulo(String serie, String obra, int numero);

    /** A tradução guardada do capítulo; vazia quando ele nunca foi traduzido. */
    TraducaoDoCapitulo traducao(String serie, String obra, int numero);

    /**
     * Junta o parágrafo à tradução que está no disco agora e devolve como ela ficou. O que a pessoa escreveu ou aprovou
     * não é trocado.
     */
    TraducaoDoCapitulo guardarParagrafo(String serie, String obra, int numero, ParagrafoTraduzido paragrafo);

    /** Copia a tradução do capítulo para uma pasta com a data, antes de refazer o que já existe. */
    void copiarTraducao(String serie, String obra, int numero);

    void remover(String serie, String obra);

    GlossarioGuardado glossario(String serie);

    GlossarioGuardado salvarGlossario(String serie, String versao, Glossario glossario);
}

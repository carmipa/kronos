package org.traducao.projeto.novels.domain.ports;

import org.traducao.projeto.novels.domain.Capitulo;
import org.traducao.projeto.novels.domain.Estante;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.Obra;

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

    void remover(String serie, String obra);

    GlossarioGuardado glossario(String serie);

    GlossarioGuardado salvarGlossario(String serie, String versao, Glossario glossario);
}

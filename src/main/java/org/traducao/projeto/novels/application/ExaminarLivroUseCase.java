package org.traducao.projeto.novels.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.novels.domain.Leitura;
import org.traducao.projeto.novels.domain.ports.AcervoPort;
import org.traducao.projeto.novels.domain.ports.LeitorDeLivroPort;

import java.nio.file.Path;

/**
 * PROPÓSITO DE NEGÓCIO: mostra o livro e a divisão sugerida antes de guardar qualquer coisa.
 *
 * <p>INVARIANTES DO DOMÍNIO: não grava nada. O {@code sha256} volta na importação, para garantir que o arquivo é o
 * mesmo que a pessoa conferiu.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: passa adiante a recusa de quem leu o arquivo.
 */
@ApplicationScoped
public class ExaminarLivroUseCase {

    /** @param jaImportadoEm série e volume que vieram deste mesmo arquivo, ou nulo */
    public record Exame(String sha256, String jaImportadoEm, Leitura leitura) {
    }

    private final LeitorDeLivroPort leitor;
    private final AcervoPort acervo;

    public ExaminarLivroUseCase(LeitorDeLivroPort leitor, AcervoPort acervo) {
        this.leitor = leitor;
        this.acervo = acervo;
    }

    public Exame examinar(Path arquivo, String codificacao) {
        Leitura leitura = leitor.ler(arquivo, codificacao);
        String sha256 = leitor.sha256(arquivo);
        return new Exame(sha256, acervo.estante().ondeEsta(sha256).orElse(null), leitura);
    }
}

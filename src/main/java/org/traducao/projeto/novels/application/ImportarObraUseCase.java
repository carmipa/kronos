package org.traducao.projeto.novels.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.novels.domain.AcervoMudouException;
import org.traducao.projeto.novels.domain.Capitulo;
import org.traducao.projeto.novels.domain.DivisaoCapitulo;
import org.traducao.projeto.novels.domain.Leitura;
import org.traducao.projeto.novels.domain.LivroLido;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.Obra;
import org.traducao.projeto.novels.domain.ports.AcervoPort;
import org.traducao.projeto.novels.domain.ports.LeitorDeLivroPort;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: guarda o livro no acervo com a divisão em capítulos que a pessoa conferiu.
 *
 * <p>INVARIANTES DO DOMÍNIO: o texto vem do arquivo, relido agora, e nunca da tela. As posições dos capítulos só valem
 * para o arquivo que foi examinado; por isso o conteúdo é conferido antes e depois da leitura.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo trocado desde o exame lança {@link AcervoMudouException}; campo faltando ou
 * livro em língua que o KRONOS não traduz lança {@link NovelException}. Nos três casos nada é gravado.
 */
@ApplicationScoped
public class ImportarObraUseCase {

    private static final int TAMANHO_MAXIMO_DO_NOME = 200;

    public record Pedido(Path arquivo, String codificacao, String sha256, String serie, String titulo,
                         List<DivisaoCapitulo> capitulos) {
    }

    private final LeitorDeLivroPort leitor;
    private final AcervoPort acervo;

    public ImportarObraUseCase(LeitorDeLivroPort leitor, AcervoPort acervo) {
        this.leitor = leitor;
        this.acervo = acervo;
    }

    public AcervoPort.Local importar(Pedido pedido) {
        String serie = nome("o nome da série", pedido.serie());
        String titulo = nome("o título do volume", pedido.titulo());
        conferirArquivo(pedido);
        Leitura leitura = leitor.ler(pedido.arquivo(), pedido.codificacao());
        conferirArquivo(pedido);
        LivroLido livro = leitura.livro();
        if (livro == null) {
            throw new NovelException("Escolha a codificação do arquivo antes de importar.");
        }
        if (livro.idioma() == null) {
            throw new NovelException(LivroLido.SEM_IDIOMA);
        }
        DivisaoCapitulo.conferir(pedido.capitulos(), livro.paragrafos().size());

        List<Capitulo> capitulos = new ArrayList<>();
        List<Obra.ResumoCapitulo> resumos = new ArrayList<>();
        int dentro = 0;
        for (DivisaoCapitulo divisao : pedido.capitulos()) {
            Capitulo capitulo = new Capitulo(capitulos.size() + 1, divisao.titulo().strip(),
                livro.paragrafos().subList(divisao.inicio(), divisao.fim()));
            capitulos.add(capitulo);
            resumos.add(new Obra.ResumoCapitulo(capitulo.numero(), capitulo.titulo(), capitulo.paragrafos().size()));
            dentro += divisao.quantidade();
        }
        return acervo.guardar(serie, new Obra(titulo, pedido.arquivo().getFileName().toString(), pedido.sha256(),
            livro.codificacao(), OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString(),
            livro.paragrafos().size() - dentro, livro.avisos(), resumos, livro.idioma()), capitulos);
    }

    private void conferirArquivo(Pedido pedido) {
        if (!leitor.sha256(pedido.arquivo()).equals(pedido.sha256())) {
            throw new AcervoMudouException("O arquivo mudou depois que você o examinou. Examine de novo.");
        }
    }

    private static String nome(String qual, String valor) {
        if (valor == null || valor.isBlank()) {
            throw new NovelException("Escreva " + qual + ".");
        }
        if (valor.strip().length() > TAMANHO_MAXIMO_DO_NOME) {
            throw new NovelException("Encurte " + qual + ": o limite é de " + TAMANHO_MAXIMO_DO_NOME + " letras.");
        }
        return valor.strip();
    }
}

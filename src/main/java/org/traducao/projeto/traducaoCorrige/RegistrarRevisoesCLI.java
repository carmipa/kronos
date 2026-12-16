package org.traducao.projeto.traducaoCorrige;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.traducaoCorrige.application.RegistrarRevisoesNoCacheUseCase;
import org.traducao.projeto.traducaoCorrige.application.RegistrarRevisoesNoCacheUseCase.Relatorio;
import org.traducao.projeto.traducaoCorrige.domain.ContagemDeAutoria;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: a linha de comando de uma operação feita uma vez por acervo: registrar no cache as
 * revisões anteriores a esse registro existir. Roda sozinha, sem subir a aplicação, porque ela tem de estar
 * fechada enquanto os arquivos mudam.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem {@code --aplicar} só mostra o que faria; argumento desconhecido para antes de
 * ler qualquer coisa, para um erro de digitação não virar outra operação. Não faz parte do menu nem dos modos
 * da aplicação.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: termina com 0 quando a lista inteira foi atendida, 1 quando sobrou fala
 * divergente ou arquivo com falha, e 2 quando não chegou a examinar o acervo.
 */
public final class RegistrarRevisoesCLI {

    static final int TUDO_ATENDIDO = 0;
    static final int SOBROU_ALGO = 1;
    static final int NAO_EXAMINOU = 2;

    private static final String USO = """
        Uso: RegistrarRevisoesCLI --lista=<arquivo.tsv> [--cache=<pasta>] [--aplicar] [--desfazer]
          --lista     as falas revisadas, uma por linha
          --cache     a pasta de caches; sem ela, a pasta cache do KRONOS
          --aplicar   grava; sem ela, é só um ensaio
          --desfazer  tira o registro dos arquivos da lista, para voltar a uma versão anterior do KRONOS
        Feche o KRONOS antes de aplicar. Uma versão anterior a este registro não abre os arquivos gravados aqui.""";

    private RegistrarRevisoesCLI() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: entrada pelo terminal.
     *
     * <p>INVARIANTES DO DOMÍNIO: o código de saída é o de {@link #executar}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public static void main(String[] args) {
        System.exit(executar(args, System.out));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: entende os argumentos, roda a operação e mostra o resultado por obra.
     *
     * <p>INVARIANTES DO DOMÍNIO: a última linha diz se algo foi gravado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança para argumento, lista ou pasta com problema; diz o motivo e
     * devolve {@link #NAO_EXAMINOU}.
     */
    static int executar(String[] args, PrintStream saida) {
        Path lista = null;
        Path cache = DiretorioBaseKronos.resolver("cache");
        boolean aplicar = false;
        boolean desfazer = false;
        try {
            for (String arg : args) {
                if (arg.startsWith("--lista=")) {
                    lista = Path.of(arg.substring("--lista=".length()));
                } else if (arg.startsWith("--cache=")) {
                    cache = Path.of(arg.substring("--cache=".length()));
                } else if (arg.equals("--aplicar")) {
                    aplicar = true;
                } else if (arg.equals("--desfazer")) {
                    desfazer = true;
                } else {
                    saida.println("Argumento desconhecido: " + TextoEmUmaLinha.semControles(arg) + "\n" + USO);
                    return NAO_EXAMINOU;
                }
            }
            if (lista == null) {
                saida.println(USO);
                return NAO_EXAMINOU;
            }
            ObjectMapper json = new ObjectMapper();
            RegistrarRevisoesNoCacheUseCase operacao =
                new RegistrarRevisoesNoCacheUseCase(new CacheManutencaoService(json), json);
            Relatorio relatorio = desfazer
                ? operacao.desfazer(cache, lista, aplicar) : operacao.registrar(cache, lista, aplicar);
            mostrar(relatorio, aplicar, saida);
            ContagemDeAutoria total = relatorio.total();
            return total.divergentes() + total.falhas() > 0 ? SOBROU_ALGO : TUDO_ATENDIDO;
        } catch (IOException | InvalidPathException e) {
            saida.println("Nada foi examinado nem gravado: " + TextoEmUmaLinha.semControles(e.getMessage()));
            return NAO_EXAMINOU;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tabela por obra, as falas divergentes e os arquivos com falha.
     *
     * <p>INVARIANTES DO DOMÍNIO: colunas separadas por tabulação, para colar numa planilha; nenhuma divergência
     * nem falha é resumida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static void mostrar(Relatorio relatorio, boolean aplicar, PrintStream saida) {
        saida.println(String.join("\t", "obra", "arquivos", "marcadas", "já marcadas", "registradas",
            "já registradas", "sem registro", "retiradas", "divergentes", "falhas"));
        for (Map.Entry<String, ContagemDeAutoria> obra : relatorio.obras().entrySet()) {
            saida.println(linha(obra.getKey(), obra.getValue()));
        }
        saida.println(linha("TOTAL", relatorio.total()));
        listar("Falas da lista que não foram marcadas, porque o cache mudou:", relatorio.divergencias(), saida);
        listar("Arquivos que ficaram como estavam:", relatorio.falhas(), saida);
        saida.println(aplicar
            ? "Aplicado. A versão anterior de cada arquivo que mudou está em backups/traducao-cache."
            : "ENSAIO: nada foi gravado. Para gravar, feche o KRONOS e rode com --aplicar.");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma linha da tabela.
     *
     * <p>INVARIANTES DO DOMÍNIO: na ordem do cabeçalho.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String linha(String nome, ContagemDeAutoria c) {
        return nome + "\t" + c.arquivos() + "\t" + c.marcadas() + "\t" + c.jaMarcadas() + "\t" + c.registradas() + "\t"
            + c.jaRegistradas() + "\t" + c.semRegistro() + "\t" + c.retiradas() + "\t" + c.divergentes() + "\t"
            + c.falhas();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um bloco do relatório, só quando há o que dizer.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma linha por item.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia não imprime nada.
     */
    private static void listar(String titulo, List<String> itens, PrintStream saida) {
        if (!itens.isEmpty()) {
            saida.println(titulo);
            itens.forEach(item -> saida.println("  " + item));
        }
    }
}

package org.traducao.projeto.renomearArquivos.presentation.web;

import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.renomearArquivos.application.RenomeadorUseCase;
import org.traducao.projeto.renomearArquivos.domain.ResultadoRenomeacao;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: o caminho colado do "Copiar como caminho" do Explorer vem entre aspas, e simular,
 * aplicar e reverter têm de aceitá-lo como as outras etapas. Antes respondiam um erro em inglês.
 *
 * <p>INVARIANTES DO DOMÍNIO: o caminho sem aspas chega igual ao caso de uso.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra a pasta recebida ou o corpo da resposta.
 */
class RenomearArquivosCaminhoTest {

    private final List<Path> pastas = new ArrayList<>();
    private final RenomearArquivosController controller = new RenomearArquivosController();
    private final List<Function<RenomearArquivosRequest, Response>> rotas =
        List.of(controller::simular, controller::aplicar, controller::reverter);

    {
        controller.renomeadorUseCase = new RenomeadorUseCase() {
            @Override
            public ResultadoRenomeacao simularComResultado(Path pasta, String nomePadrao, Integer temporada) {
                return recebeu(pasta);
            }

            @Override
            public ResultadoRenomeacao aplicarRenomeacao(Path pasta, String nomePadrao, Integer temporada) {
                return recebeu(pasta);
            }

            @Override
            public ResultadoRenomeacao reverterRenomeacao(Path pasta) {
                return recebeu(pasta);
            }
        };
    }

    private ResultadoRenomeacao recebeu(Path pasta) {
        pastas.add(pasta);
        return null;
    }

    private static RenomearArquivosRequest pedido(String caminho) {
        return new RenomearArquivosRequest(caminho, "Show", 1);
    }

    @Test
    @DisplayName("caminho entre aspas ou com espaço em volta chega igual ao caminho limpo, nas três rotas")
    void caminhoEntreAspasEAceito(@TempDir Path pasta) {
        for (Function<RenomearArquivosRequest, Response> rota : rotas) {
            for (String texto : List.of(pasta.toString(), "\"" + pasta + "\"", "  \"" + pasta + "\" ")) {
                rota.apply(pedido(texto));
            }
        }
        assertEquals(java.util.Collections.nCopies(9, pasta), pastas);
    }

    @Test
    @DisplayName("texto que não forma caminho é recusado em português")
    void textoQueNaoFormaCaminhoERecusado() {
        for (Function<RenomearArquivosRequest, Response> rota : rotas) {
            Response r = rota.apply(pedido("a\0b"));
            assertEquals(400, r.getStatus());
            assertEquals(Map.of("error", "O texto informado não forma um caminho de pasta válido: a\0b"), r.getEntity());
        }
        assertEquals(List.of(), pastas);
    }
}

package org.traducao.projeto.novels.infrastructure.modelo;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.ports.ConferenciaPort;
import org.traducao.projeto.novels.domain.traducao.Suspeita;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;

/**
 * PROPÓSITO DE NEGÓCIO: pergunta ao validador das legendas, em vez de copiar as regras dele.
 *
 * <p>INVARIANTES DO DOMÍNIO: a mensagem do validador traz o texto traduzido; daqui só sai a {@link Suspeita}. Frases como
 * "não tenho acesso" ele só absolve lendo o original em inglês. Com original japonês, recusaria diálogo correto, e por isso
 * aqui elas são dúvida. O original só vai ao validador quando é em inglês.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: motivo que este código não conhece vira {@link Suspeita#TALVEZ_CONVERSA}.
 */
@ApplicationScoped
public class ConferenciaDasLegendas implements ConferenciaPort {

    private static final String DEPENDE_DO_ORIGINAL = "\" sem apoio no original): ";

    private final ValidadorTraducaoService validador;
    private final DetectorTraducaoIdenticaService copias;

    public ConferenciaDasLegendas(ValidadorTraducaoService validador, DetectorTraducaoIdenticaService copias) {
        this.validador = validador;
        this.copias = copias;
    }

    @Override
    public Suspeita suspeita(IdiomaDeOrigem idioma, String originalSemNomes, String traducaoSemNomes) {
        boolean ingles = idioma == IdiomaDeOrigem.INGLES;
        if (ingles && copias.pareceNaoTraduzida(originalSemNomes, traducaoSemNomes)) {
            return Suspeita.COPIA;
        }
        try {
            validador.validarFala(traducaoSemNomes, ingles ? originalSemNomes : null);
            return Suspeita.NENHUMA;
        } catch (AlucinacaoDetectadaException e) {
            return switch (e.motivo()) {
                case RESIDUO -> Suspeita.OUTRO_IDIOMA;
                case RECUSA -> e.getMessage().contains(DEPENDE_DO_ORIGINAL) ? Suspeita.TALVEZ_CONVERSA
                    : Suspeita.CONVERSA_DO_MODELO;
                case OUTRO -> traducaoSemNomes.indexOf('*') >= 0 ? Suspeita.ASTERISCO : Suspeita.TALVEZ_CONVERSA;
                default -> Suspeita.TALVEZ_CONVERSA;
            };
        }
    }
}

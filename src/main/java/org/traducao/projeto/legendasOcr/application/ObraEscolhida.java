package org.traducao.projeto.legendasOcr.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.lore.domain.VeredictoObraContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: confere a obra que a pessoa escolheu na tela. É pelos nomes dela que o programa sabe
 * que palavra estranha é nome e que palavra é erro de leitura.
 *
 * <p>INVARIANTES DO DOMÍNIO: "sem obra" é escolha válida. Obra que não existe nunca vira "sem obra". Pasta que
 * parece de outra obra dá aviso, julgado pela mesma regra que bloqueia a tradução; aqui não bloqueia, porque
 * trocar a obra depois só muda o que fica para revisar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: obra que não existe lança com {@code OBRA_DESCONHECIDA}.
 */
@ApplicationScoped
public class ObraEscolhida {

    private final GerenciadorContexto lore;
    private final ValidadorCompatibilidadeObraContexto validador;

    public ObraEscolhida(GerenciadorContexto lore, ValidadorCompatibilidadeObraContexto validador) {
        this.lore = lore;
        this.validador = validador;
    }

    /** O id que o resto da etapa usa; vazio quer dizer sem obra. */
    public String conferir(String contexto) {
        if (contexto == null || contexto.isBlank()) {
            return ProvedorContexto.ID_SEM_LORE;
        }
        if (!lore.existeContexto(contexto)) {
            throw new ConversaoOcrException(CausaFalha.OBRA_DESCONHECIDA,
                "A obra escolhida não existe no KRONOS. Escolha outra na lista");
        }
        return contexto;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: avisa antes de converter que a pasta tem nome de outra obra.
     *
     * <p>INVARIANTES DO DOMÍNIO: olha o nome da pasta e, se ninguém o reconhece, o da pasta em que ela está,
     * que é o lugar comum de {@code Obra/legendas}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que nenhuma obra reconhece não dá aviso.
     */
    Optional<String> aviso(Path entrada, String idObra) {
        Path pasta = Files.isDirectory(entrada) ? entrada : entrada.getParent();
        return Stream.of(Optional.ofNullable(pasta), Optional.ofNullable(pasta).map(Path::getParent))
            .flatMap(Optional::stream).map(Path::getFileName).filter(Objects::nonNull).map(Path::toString)
            .filter(nome -> !lore.idsQueReconhecem(nome).isEmpty()).findFirst()
            .flatMap(nome -> avisoDe(nome, idObra, lore.idsQueReconhecem(nome)));
    }

    private Optional<String> avisoDe(String pasta, String idObra, Set<String> ids) {
        VeredictoObraContexto veredicto = validador.avaliar(pasta, idObra, ids);
        if (veredicto == VeredictoObraContexto.CASA || veredicto == VeredictoObraContexto.INDETERMINADO) {
            return Optional.empty();
        }
        String obras = lore.getProvedores().stream().filter(obra -> ids.contains(obra.getId()))
            .map(ProvedorContexto::getNomeExibicao).sorted().collect(Collectors.joining(" ou "));
        return Optional.of(ProvedorContexto.ehSemLore(idObra)
            ? "A pasta \"" + pasta + "\" parece de " + obras + ", e você não escolheu obra. Com a obra escolhida, os "
                + "nomes dela não ficam para revisar"
            : "A pasta \"" + pasta + "\" parece de outra obra: " + obras + ". Confira a obra escolhida");
    }
}

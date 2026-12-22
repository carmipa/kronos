package org.traducao.projeto.apiDadosAnime.presentation.web;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.traducao.projeto.apiDadosAnime.application.ObterMetadataAnimeUseCase;
import org.traducao.projeto.apiDadosAnime.domain.model.AnimeMetadata;

import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: entrega aos formulários a capa e os dados oficiais da obra, para o
 * operador conferir de relance que escolheu a obra certa antes de traduzir.
 * <p>
 * INVARIANTES DO DOMÍNIO: a decisão de qual obra procurar e se o resultado confere mora no
 * caso de uso; o controller só repassa o caminho/nome e o identificador da obra escolhida.
 * <p>
 * COMPORTAMENTO EM CASO DE FALHA: sem capa que confira, responde 404 e a tela esconde o banner.
 */
@RestController
@RequestMapping("/api/metadata")
public class AnimeMetadataController {

    private final ObterMetadataAnimeUseCase obterMetadataAnimeUseCase;

    public AnimeMetadataController(ObterMetadataAnimeUseCase obterMetadataAnimeUseCase) {
        this.obterMetadataAnimeUseCase = obterMetadataAnimeUseCase;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: capa do que o operador escolheu — a obra do seletor, quando houver;
     * senão, o nome da pasta.
     * <p>
     * INVARIANTES DO DOMÍNIO: {@code obra} é o identificador da lore (o {@code value} do seletor);
     * ausente ou vazio, vale o comportamento anterior, por {@code caminho}.
     * <p>
     * COMPORTAMENTO EM CASO DE FALHA: 404 quando nenhuma fonte devolve capa que confira.
     */
    @GetMapping
    public ResponseEntity<AnimeMetadata> obterMetadata(
            @RequestParam(name = "caminho") String caminho,
            @RequestParam(name = "obra", required = false) String obra) {
        Optional<AnimeMetadata> metadataOpt = obterMetadataAnimeUseCase.executar(caminho, obra);
        return metadataOpt.map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}

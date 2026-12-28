package org.traducao.projeto.novels.presentation.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.traducao.projeto.core.presentation.web.RespostaPadrao;
import org.traducao.projeto.novels.domain.AcervoMudouException;
import org.traducao.projeto.novels.domain.JaTraduzindoException;
import org.traducao.projeto.novels.domain.NovelException;

import java.util.function.Supplier;

/**
 * PROPÓSITO DE NEGÓCIO: responde do mesmo jeito em todas as rotas de novels.
 *
 * <p>INVARIANTES DO DOMÍNIO: a pessoa recebe o motivo escrito. O log leva só o tipo do problema, nunca o título, o caminho
 * nem um trecho.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: 409 quando o disco mudou ou já há uma tradução em andamento; 400 nas outras recusas,
 * inclusive no corpo {@code null}, que é JSON válido.
 */
final class RespostaDeNovel {

    private static final Logger log = LoggerFactory.getLogger(RespostaDeNovel.class);

    private RespostaDeNovel() {
    }

    static ResponseEntity<?> responder(Object pedido, Supplier<Object> acao) {
        return responder(() -> {
            if (pedido == null) {
                throw new NovelException("O pedido chegou vazio. Recarregue a página e tente de novo.");
            }
            return acao.get();
        });
    }

    static ResponseEntity<?> responder(Supplier<Object> acao) {
        try {
            return ResponseEntity.ok(acao.get());
        } catch (AcervoMudouException | JaTraduzindoException e) {
            return ResponseEntity.status(409).body(new RespostaPadrao(e.getMessage()));
        } catch (NovelException e) {
            log.warn("Pedido da área de novels recusado: {}", e.getCause() == null ? "regra da tela"
                : e.getCause().getClass().getSimpleName());
            return ResponseEntity.badRequest().body(new RespostaPadrao(e.getMessage()));
        }
    }
}

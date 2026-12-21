package org.traducao.projeto.legendasOcr.domain.ports;

import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;

import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * PROPÓSITO DE NEGÓCIO: abre um arquivo de legenda em imagem e entrega cada desenho com o seu tempo.
 * Cada formato (PGS de Blu-ray, VobSub de DVD) tem a sua implementação.
 *
 * <p>INVARIANTES DO DOMÍNIO: nenhuma imagem some; a que não pôde ser montada sai com o problema
 * dito. A ordem de entrega é a de SAÍDA da tela; quem precisa da ordem de entrada ordena depois.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo quebrado lança {@code LeituraImagemException}. O que já
 * foi entregue antes disso não vale como leitura completa, e quem chama deve descartar.
 */
public interface LeitorImagemLegendaPort {

    TipoImagem tipo();

    void ler(Path arquivo, Consumer<ImagemLegenda> destino);
}

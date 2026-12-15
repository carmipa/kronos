package org.traducao.projeto.legenda.infrastructure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.core.util.ArquivoAtomicoUtil;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: reconstrói o arquivo {@code .ass} a partir de um
 * {@link DocumentoLegenda}, repetindo o cabeçalho original e as linhas não
 * traduzíveis byte a byte, e trocando apenas o campo Text dos eventos
 * {@code Dialogue} pela versão traduzida. É o par de saída do {@link LeitorLegendaAss}.
 *
 * <p>INVARIANTES DO DOMÍNIO: o EOL e o BOM do documento original são reproduzidos na
 * saída; a escrita é atômica — grava em arquivo temporário e substitui o destino via
 * {@link org.traducao.projeto.core.util.ArquivoAtomicoUtil#substituirAtomico}. Cada evento
 * sai em uma linha só: a quebra de linha crua dentro do texto passa por
 * {@link EventoLegenda#semQuebraCrua} antes de ser gravada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: erro de I/O de escrita lança
 * {@link ArquivoLegendaException}, sem deixar o arquivo de destino truncado (a
 * substituição atômica só ocorre após a gravação completa do temporário).
 */
@Component
public class EscritorLegendaAss {

    private static final Logger log = LoggerFactory.getLogger(EscritorLegendaAss.class);

    /** Quantos índices de evento o aviso de ajuste cita; o total sai sempre. */
    private static final int INDICES_NO_AVISO = 20;

    private static final char BOM = '﻿';

    /**
     * PROPÓSITO DE NEGÓCIO: grava a legenda no disco, com cada fala inteira na própria linha.
     *
     * <p>INVARIANTES DO DOMÍNIO: texto sem quebra de linha crua é gravado como está, e o arquivo sai
     * com os mesmos bytes de sempre. A linha que não é fala nem comentário (texto nulo) vai inteira
     * no prefixo e não é tocada. Quando algum texto foi ajustado, sai um aviso por arquivo, e só
     * depois de a gravação terminar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de I/O lança {@link ArquivoLegendaException}, o destino
     * fica como estava e nenhum aviso de ajuste é emitido.
     */
    public void escrever(Path destino, DocumentoLegenda documento) {
        StringBuilder conteudo = new StringBuilder();
        if (documento.comBom()) {
            conteudo.append(BOM);
        }
        conteudo.append(documento.cabecalho());

        List<Integer> ajustados = new ArrayList<>();
        for (EventoLegenda evento : documento.eventos()) {
            conteudo.append(evento.prefixo());
            if (evento.temTexto()) {
                String texto = EventoLegenda.semQuebraCrua(evento.texto());
                if (!texto.equals(evento.texto())) {
                    ajustados.add(evento.indice());
                }
                conteudo.append(texto);
            }
            conteudo.append(documento.quebraDeLinha());
        }

        // Escreve num arquivo temporario e so substitui o destino com um move
        // atomico ao final. Isso evita que uma falha de IO no meio da escrita
        // (disco, antivirus, processo concorrente segurando o arquivo) deixe o
        // .ass de saida truncado/vazio: o pior caso passa a ser "fica com a
        // versao anterior", nunca "fica vazio e quebra o remux depois".
        try {
            Path pasta = destino.toAbsolutePath().getParent();
            if (pasta != null) {
                Files.createDirectories(pasta);
            }
            Path temp = Files.createTempFile(pasta, destino.getFileName().toString(), ".tmp");
            try {
                Files.writeString(temp, conteudo.toString(), StandardCharsets.UTF_8);
                ArquivoAtomicoUtil.substituirAtomico(temp, destino);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException e) {
            throw new ArquivoLegendaException("Falha ao escrever arquivo de legenda: " + destino, e);
        }
        if (!ajustados.isEmpty()) {
            log.warn(avisoDeAjuste(destino, ajustados, "o texto trazia quebra de linha crua,"
                + " que cortaria a fala: no meio ela virou \\N, na ponta ela saiu"));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o aviso de que o texto gravado não é, caractere por caractere, o
     * que foi pedido, para quem investigar a legenda achar o arquivo e as falas. Serve aos dois
     * escritores, para o aviso ter uma forma só.
     *
     * <p>INVARIANTES DO DOMÍNIO: diz sempre o nome do arquivo, o total e até 20 índices; passando
     * disso, diz quantos ficaram de fora. O texto sai pronto, para ir ao log sem parâmetro de
     * formatação: com parâmetro, o caminho do log pode comer o apóstrofo do nome do arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; lista vazia produz um aviso de zero eventos, e
     * por isso quem chama só o emite quando houve ajuste.
     */
    static String avisoDeAjuste(Path destino, List<Integer> indices, String motivo) {
        String citados = indices.stream().limit(INDICES_NO_AVISO).map(String::valueOf)
            .collect(Collectors.joining(", "));
        int deFora = indices.size() - INDICES_NO_AVISO;
        return "Legenda " + destino.getFileName() + ": " + indices.size()
            + " evento(s) gravado(s) com o texto ajustado (" + motivo + "); índice(s): " + citados
            + (deFora > 0 ? " e mais " + deFora : "");
    }

}

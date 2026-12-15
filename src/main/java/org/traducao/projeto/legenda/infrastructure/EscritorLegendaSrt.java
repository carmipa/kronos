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
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: Reescreve um .srt a partir do {@link DocumentoLegenda},
 * preservando numeração e timestamps (guardados no índice e no {@code prefixo}
 * do evento) e trocando apenas o texto pela versão traduzida. É o par de saída
 * do {@link LeitorLegendaSrt}.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada evento vira um bloco SRT válido (índice, linha
 * de tempo, texto, linha em branco de separação); as marcas {@code \N} de quebra
 * interna voltam a ser quebras reais no EOL do documento; nenhuma linha vazia entra
 * no meio da fala, porque ela encerraria a deixa; escrita atômica.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: erro de IO → {@link ArquivoLegendaException},
 * sem deixar arquivo truncado (grava em temporário e move atomicamente).
 */
@Component
public class EscritorLegendaSrt {

    private static final Logger log = LoggerFactory.getLogger(EscritorLegendaSrt.class);

    private static final char BOM = '﻿';

    /**
     * PROPÓSITO DE NEGÓCIO: diz como o texto de uma fala volta do disco depois de gravado no
     * {@code .srt}. É o que este escritor grava, e é o esperado de quem confere o arquivo relido.
     *
     * <p>INVARIANTES DO DOMÍNIO: a quebra de linha crua segue {@link EventoLegenda#semQuebraCrua}.
     * Saem as linhas que o leitor toma por fim da deixa ({@link LeitorLegendaSrt#linhaVazia}): marca
     * {@code \N} dupla ou na ponta do texto e linha só de espaços. As outras linhas ficam como estão,
     * inclusive com os espaços das pontas, unidas por {@code \N}. No {@code .ass} essas marcas são
     * legítimas, e por isso a regra mora aqui e não no domínio.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo devolve nulo; texto só de linhas vazias devolve vazio;
     * nunca lança.
     */
    public static String textoComoSeraRelido(String texto) {
        String semCrua = EventoLegenda.semQuebraCrua(texto);
        if (semCrua == null) {
            return null;
        }
        return Arrays.stream(semCrua.split("\\\\N", -1))
            .filter(linha -> !LeitorLegendaSrt.linhaVazia(linha))
            .collect(Collectors.joining("\\N"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava a legenda no disco, com cada fala inteira dentro da própria deixa.
     *
     * <p>INVARIANTES DO DOMÍNIO: grava o resultado de {@link #textoComoSeraRelido}, com a marca
     * {@code \N} trocada pelo fim de linha do documento. Texto nulo sai como texto vazio. Quando algum
     * texto foi ajustado, sai um aviso por arquivo, e só depois de a gravação terminar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de IO lança {@link ArquivoLegendaException}, o destino
     * fica como estava e nenhum aviso de ajuste é emitido.
     */
    public void escrever(Path destino, DocumentoLegenda documento) {
        String eol = documento.quebraDeLinha() != null ? documento.quebraDeLinha() : "\n";

        StringBuilder conteudo = new StringBuilder();
        if (documento.comBom()) {
            conteudo.append(BOM);
        }
        List<Integer> ajustados = new ArrayList<>();
        for (EventoLegenda evento : documento.eventos()) {
            String pedido = evento.temTexto() ? evento.texto() : "";
            String texto = textoComoSeraRelido(pedido);
            if (!texto.equals(pedido)) {
                ajustados.add(evento.indice());
            }
            conteudo.append(evento.indice()).append(eol);
            conteudo.append(evento.prefixo()).append(eol); // prefixo = linha "start --> end"
            conteudo.append(texto.replace("\\N", eol)).append(eol);
            conteudo.append(eol); // linha em branco separando os blocos
        }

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
            throw new ArquivoLegendaException("Falha ao escrever arquivo SRT: " + destino, e);
        }
        if (!ajustados.isEmpty()) {
            log.warn(EscritorLegendaAss.avisoDeAjuste(destino, ajustados,
                "o texto trazia quebra de linha crua ou linha vazia, que encerraria a deixa no meio da fala"));
        }
    }
}

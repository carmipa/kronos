package org.traducao.projeto.legenda.infrastructure;

import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.io.MotivoDaFalha;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: guarda a legenda como estava antes de uma tela gravar por cima dela, para o
 * dono do acervo poder voltar atrás.
 *
 * <p>INVARIANTES DO DOMÍNIO: as cópias ficam na pasta do programa, em {@code backups/<tela>/}, uma
 * pasta por rodada, nunca junto das legendas (uma cópia ali seria lida como legenda). A subpasta é
 * repetida, cada arquivo tem a sua cópia, e a primeira da rodada nunca é trocada: ela é a versão de
 * antes de a tela mexer.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@link #guardar} lança, e quem chama não grava a legenda.
 */
public final class CopiaDaLegenda {

    private static final DateTimeFormatter CARIMBO = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private final Path pasta;
    private final Copiador copiador;
    private final Map<Path, Path> feitas = new HashMap<>();

    /**
     * PROPÓSITO DE NEGÓCIO: o jeito de copiar o arquivo. Na tela é sempre o do sistema; o teste troca por um
     * que deixa a cópia pela metade, o que o disco faz sem avisar.
     * <p>INVARIANTES DO DOMÍNIO: o destino ainda não existe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException}; cópia incompleta é achada depois.
     */
    interface Copiador {
        void copiar(Path legenda, Path copia) throws IOException;
    }

    CopiaDaLegenda(Path pasta, Copiador copiador) {
        this.pasta = pasta;
        this.copiador = copiador;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: abre as cópias de uma rodada da tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: nada é criado no disco até a primeira cópia, para a rodada que não
     * muda nada não deixar pasta vazia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só calcula o caminho; não lança.
     */
    public static CopiaDaLegenda daRodada(String tela, String operacao) {
        return new CopiaDaLegenda(DiretorioBaseKronos
            .resolver("backups", tela, operacao + "_" + LocalDateTime.now().format(CARIMBO))
            .toAbsolutePath().normalize(),
            (legenda, copia) -> Files.copy(legenda, copia, StandardCopyOption.COPY_ATTRIBUTES));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: copia a legenda e devolve o caminho inteiro da cópia, para a tela mostrar.
     *
     * <p>INVARIANTES DO DOMÍNIO: os bytes da cópia são conferidos com os da legenda. Os dois caminhos
     * são resolvidos antes, então a cópia não sai da pasta da rodada. Legenda fora de {@code raiz}
     * entra só com o nome, e o nome repetido ganha número em vez de ficar sem cópia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não pode ser criada, disco cheio ou cópia diferente
     * da legenda lançam {@link IOException} com o motivo e a pasta; a legenda não é tocada.
     */
    public Path guardar(Path legenda, Path raiz) throws IOException {
        Path origem = legenda.toAbsolutePath().normalize();
        Path feita = feitas.get(origem);
        if (feita != null) {
            return feita;
        }
        Path base = raiz.toAbsolutePath().normalize();
        Path destino = pasta.resolve(origem.startsWith(base) ? base.relativize(origem) : origem.getFileName());
        try {
            Files.createDirectories(destino.getParent());
            Path copia = semTrocarOutra(destino);
            copiador.copiar(origem, copia);
            if (Files.mismatch(origem, copia) != -1) {
                throw new IOException("a cópia saiu diferente da legenda");
            }
            feitas.put(origem, copia);
            return copia;
        } catch (IOException e) {
            throw new IOException(MotivoDaFalha.doSistema(e) + ", em " + destino.getParent(), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha um nome livre para a cópia de um arquivo que tem o nome de outro.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca devolve um caminho ocupado; a extensão fica no fim.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; se outro programa ocupar o nome logo depois, a
     * cópia falha em vez de trocar o arquivo dele.
     */
    private static Path semTrocarOutra(Path destino) {
        String nome = destino.getFileName().toString();
        int ponto = nome.contains(".") ? nome.lastIndexOf('.') : nome.length();
        Path livre = destino;
        for (int n = 2; Files.exists(livre); n++) {
            livre = destino.resolveSibling(nome.substring(0, ponto) + " (" + n + ")" + nome.substring(ponto));
        }
        return livre;
    }
}

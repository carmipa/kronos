package org.traducao.projeto.novels.infrastructure;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.novels.domain.Leitura;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.ports.LeitorDeLivroPort;
import org.traducao.projeto.novels.infrastructure.epub.LeitorEpub;
import org.traducao.projeto.novels.infrastructure.txt.LeitorTxt;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * PROPÓSITO DE NEGÓCIO: escolhe o leitor pelo tipo do arquivo.
 *
 * <p>INVARIANTES DO DOMÍNIO: só TXT e EPUB, e o arquivo é aberto só para leitura.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: outro tipo, ou arquivo que não abre, lança {@link NovelException}.
 */
@ApplicationScoped
public class LeitorDeLivro implements LeitorDeLivroPort {

    @Override
    public Leitura ler(Path arquivo, String codificacao) {
        String nome = arquivo.getFileName().toString().toLowerCase(Locale.ROOT);
        if (nome.endsWith(".epub")) {
            return LeitorEpub.ler(arquivo);
        }
        if (nome.endsWith(".txt")) {
            return LeitorTxt.ler(arquivo, codificacao);
        }
        throw new NovelException("Escolha um arquivo .txt ou .epub.");
    }

    @Override
    public String sha256(Path arquivo) {
        try (InputStream conteudo = Files.newInputStream(arquivo);
             DigestInputStream resumo = new DigestInputStream(conteudo, MessageDigest.getInstance("SHA-256"))) {
            resumo.transferTo(java.io.OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(resumo.getMessageDigest().digest());
        } catch (IOException e) {
            throw new NovelException("Não foi possível ler o arquivo. Feche o programa que está com ele aberto e tente de novo.", e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

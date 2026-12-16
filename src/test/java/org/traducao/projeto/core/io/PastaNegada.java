package org.traducao.projeto.core.io;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * PROPÓSITO DE NEGÓCIO: uma pasta que o sistema não deixa listar, como a de outro usuário ou a de um
 * disco com defeito, para as telas que percorrem pastas provarem o que fazem com ela.
 *
 * <p>INVARIANTES DO DOMÍNIO: a recusa é a do sistema de arquivos, sem imitação, e é conferida antes do
 * cenário. A permissão de antes volta no {@link #close}, senão a pasta temporária não pode ser apagada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sistema que não tem permissão por pasta, ou que continua listando,
 * pula o teste em vez de aprovar.
 */
public final class PastaNegada implements AutoCloseable {

    private final AclFileAttributeView permissoes;
    private final List<AclEntry> antes;

    /**
     * PROPÓSITO DE NEGÓCIO: nega a listagem da pasta ao próprio dono.
     * <p>INVARIANTES DO DOMÍNIO: só a listagem; o resto da permissão fica como estava.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem como negar, pula o teste.
     */
    public PastaNegada(Path pasta) throws IOException {
        permissoes = Files.getFileAttributeView(pasta, AclFileAttributeView.class);
        assumeTrue(permissoes != null, "o sistema não tem lista de permissões por pasta");
        antes = permissoes.getAcl();
        List<AclEntry> negada = new ArrayList<>(antes);
        negada.addFirst(AclEntry.newBuilder().setType(AclEntryType.DENY).setPrincipal(permissoes.getOwner())
            .setPermissions(AclEntryPermission.LIST_DIRECTORY).build());
        permissoes.setAcl(negada);
        if (aindaLista(pasta)) {
            close();
            assumeTrue(false, "a pasta continuou sendo listada");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere que o cenário é o que o teste pensa que é.
     * <p>INVARIANTES DO DOMÍNIO: só lista; não muda nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a recusa do sistema é o resultado esperado.
     */
    private static boolean aindaLista(Path pasta) {
        try (DirectoryStream<Path> conteudo = Files.newDirectoryStream(pasta)) {
            return conteudo != null;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a pasta para a limpeza do teste.
     * <p>INVARIANTES DO DOMÍNIO: a lista volta igual à de antes.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro do sistema reprova o teste.
     */
    @Override
    public void close() throws IOException {
        permissoes.setAcl(antes);
    }
}

package org.traducao.projeto.legendasOcr;

import org.junit.jupiter.api.Assumptions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: tira de quem roda o teste uma permissão numa pasta, como acontece com a pasta de outro
 * usuário ou protegida pelo Windows.
 *
 * <p>INVARIANTES DO DOMÍNIO: ao fechar, a pasta volta às permissões que tinha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fora do Windows o teste é pulado dizendo NAO VERIFICADO.
 */
public record PastaProibida(AclFileAttributeView acesso, List<AclEntry> antes) implements AutoCloseable {

    public static PastaProibida para(Path pasta, AclEntryPermission permissao) throws IOException {
        AclFileAttributeView acesso = Files.getFileAttributeView(pasta, AclFileAttributeView.class);
        Assumptions.assumeTrue(acesso != null, "NAO VERIFICADO: a proibicao por usuario e do Windows");
        List<AclEntry> antes = acesso.getAcl();
        List<AclEntry> proibido = new ArrayList<>(antes);
        proibido.addFirst(AclEntry.newBuilder().setType(AclEntryType.DENY)
            .setPrincipal(pasta.getFileSystem().getUserPrincipalLookupService()
                .lookupPrincipalByName(System.getProperty("user.name")))
            .setPermissions(permissao).build());
        acesso.setAcl(proibido);
        return new PastaProibida(acesso, antes);
    }

    @Override
    public void close() throws IOException {
        acesso.setAcl(antes);
    }
}

package org.traducao.projeto.core.execucao;

import io.quarkus.runtime.LaunchMode;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * PROPÓSITO DE NEGÓCIO: escreve no log, a cada subida, qual versão do KRONOS está no ar, e reconhece quando
 * o modo de desenvolvimento trocou o código sem recompilar o arquivo de versão.
 *
 * <p>INVARIANTES DO DOMÍNIO: a segunda subida no mesmo processo só acontece por recarga a quente, e a partir
 * dela a versão leva a marca de alterada. A contagem fica numa propriedade do processo porque as classes
 * são carregadas de novo a cada recarga e perderiam qualquer campo estático.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não impede a subida; fora do desenvolvimento só anuncia.
 */
@ApplicationScoped
public class VersaoNoBoot {

    static final String JA_SUBIU = "kronos.versao.ja-subiu";

    private static final Logger log = LoggerFactory.getLogger(VersaoNoBoot.class);

    void anunciar(@Observes StartupEvent evento) {
        reconhecerRecarga(LaunchMode.current() == LaunchMode.DEVELOPMENT);
        log.info("Versao do KRONOS: {} | log desta execucao: {}",
            VersaoDoPrograma.atual(), IdentidadeDaExecucao.atual().execucao());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se esta subida é uma recarga com código trocado.
     *
     * <p>INVARIANTES DO DOMÍNIO: só vale em desenvolvimento.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida (recarga só de configuração) marca como alterada: a marca
     * a mais pede conferência, a falta dela culparia o commit errado.
     */
    static void reconhecerRecarga(boolean desenvolvimento) {
        if (desenvolvimento && System.setProperty(JA_SUBIU, "sim") != null) {
            VersaoDoPrograma.marcarAlterada();
        }
    }
}

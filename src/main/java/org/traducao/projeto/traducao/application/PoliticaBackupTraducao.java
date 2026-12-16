package org.traducao.projeto.traducao.application;

import org.traducao.projeto.core.io.DiretorioBaseKronos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: política de backup e arquivamento da Tradução Local — preserva
 * cada geração de legenda e de cache antes de qualquer substituição autorizada e
 * centraliza a gravação do cache com backup obrigatório, isolando essa responsabilidade
 * da orquestração de {@link ProcessarArquivoUseCase} (FASE F, R3).
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Toda substituição autorizada (retradução ou sobrescrita) copia a versão anterior
 *       para uma pasta EXCLUSIVA em {@code backups/} — com atributos preservados — ANTES
 *       de alterar o original; nenhum backup anterior é sobrescrito.</li>
 *   <li>O arquivamento de cache para retradução NUNCA remove o cache do caminho ativo:
 *       apenas copia. Retirar o arquivo antes de a nova geração existir abriria uma
 *       janela de perda total do episódio se a execução fosse interrompida.</li>
 *   <li>O cache passa sempre pela porta de gravação do serviço de cache: toda gravação que
 *       muda o conteúdo deixa antes a versão anterior em backup, com ou sem retradução, e a
 *       cópia do início da retradução é feita pela mesma porta.</li>
 *   <li>Cache que mudou depois que o episódio o leu não é substituído: quem grava diz de que
 *       versão partiu.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Falha de I/O no backup vira {@link ArquivoLegendaException} e ABORTA a operação — a
 * versão anterior permanece recuperável e o fluxo não prossegue como se o backup tivesse
 * ocorrido. As primitivas estáticas propagam {@link IOException} para o chamador converter.
 */
@Component
public class PoliticaBackupTraducao {

    private static final Logger log = LoggerFactory.getLogger(PoliticaBackupTraducao.class);

    private final CacheTraducaoService cacheService;
    private final ConsoleUILogger uiLogger;

    /**
     * PROPÓSITO DE NEGÓCIO: injeta o serviço de cache (para a gravação com backup) e o logger da
     * UI (para sinalizar ao operador cada preservação de geração anterior).
     *
     * <p>INVARIANTES DO DOMÍNIO: guarda as referências recebidas; não as substitui nem cria
     * implementação própria.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida os argumentos; a injeção CDI garante os beans.
     *
     * @param cacheService serviço proprietário da persistência do cache
     * @param uiLogger canal de mensagens operacionais acompanhado pelo operador
     */
    public PoliticaBackupTraducao(CacheTraducaoService cacheService, ConsoleUILogger uiLogger) {
        this.cacheService = cacheService;
        this.uiLogger = uiLogger;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: inicia uma retradução integral do episódio preservando o
     * cache anterior — o operador liberou explicitamente refazer a obra do zero.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma cópia fiel e conferida passa a existir em
     * {@code backups/traducao-cache/<obra>/<arquivo>.versoes/} ANTES de a tradução começar, e o
     * cache ativo NÃO é removido nem alterado — a geração anterior deixa de valer apenas em
     * memória, para o episódio sobreviver a uma interrupção no meio da retradução. Caches de
     * outras obras nunca são tocados.
     *
     * <p>Devolve a carga desta execução: nenhuma entrada do programa a reaproveitar, as falas revisadas por uma
     * pessoa, que atravessam a retradução, a cópia, para a gravação
     * do fim aproveitá-la como backup sem copiar a mesma geração de novo, e a versão copiada, para
     * uma correção feita durante a retradução não ser substituída.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha ao copiar, e cache que não abre, viram
     * {@link ArquivoLegendaException} e abortam o processamento: sem abrir o cache não dá para saber que
     * falas uma pessoa revisou.
     *
     * <p>HISTÓRICO: até 2026-07-22 o arquivamento apagava o cache logo após copiá-lo, deixando o
     * caminho ativo vazio durante toda a tradução seguinte. Uma interrupção nessa janela perdia
     * o episódio inteiro — foi o caso do S00E02 do 08th MS Team.
     *
     * @param reusoEntreModelos se a execução sem retradução aproveitaria o cache de outro modelo
     * @return a carga sem entradas; {@code copiaDaGeracao} é {@code null} quando o cache não existe
     */
    public CacheTraducaoService.ResultadoCarga arquivarCacheAntesDaRetraducao(Path arquivoCache,
            boolean reusoEntreModelos) {
        CacheTraducaoService.ResultadoCarga carga =
            cacheService.preservarAntesDaRetraducao(arquivoCache, reusoEntreModelos);
        Path backupCache = carga.copiaDaGeracao();
        if (backupCache != null) {
            log.warn("Retradução liberada: cache anterior preservado em {} e ignorado nesta execução, menos as falas "
                + "revisadas por uma pessoa (o arquivo ativo permanece até a nova geração ser gravada).", backupCache);
            uiLogger.log("[ CACHE REINICIADO ] O programa vai refazer as falas dele; as que você revisou são mantidas. "
                + "Geração anterior preservada em: " + backupCache);
        }
        return carga;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: preserva a versão PT-BR atualmente publicada antes de uma
     * substituição autorizada, permitindo recuperação após uma revisão ruim.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada substituição recebe uma pasta exclusiva em
     * {@code backups/traducao}; o arquivo original é copiado com seus atributos e nunca é
     * alterado antes de o backup terminar com sucesso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ArquivoLegendaException} e impede a
     * escrita da nova saída final, mantendo intacta a versão anterior.
     */
    public Path criarBackupAntesSobrescrita(Path arquivoFinal) {
        Path raizBackup = DiretorioBaseKronos.resolver("backups", "traducao").toAbsolutePath().normalize();
        try {
            Path backup = copiarParaBackupExclusivo(arquivoFinal, raizBackup);
            log.info("Backup da tradução final criado em {}", backup);
            uiLogger.log("[ BACKUP ] Tradução anterior preservada em: " + backup);
            return backup;
        } catch (IOException e) {
            throw new ArquivoLegendaException(
                "Falha ao criar backup obrigatório antes de sobrescrever: " + arquivoFinal, e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: promove a nova geração validada do cache da obra selecionada
     * sem perder a versão que sustentava a legenda anterior.
     *
     * <p>INVARIANTES DO DOMÍNIO: toda gravação que muda o conteúdo deixa a versão anterior
     * restaurável — com ou sem retradução —, porque o serviço de cache faz o backup antes da
     * troca; conteúdo idêntico não regrava; cache que não é mais {@code versaoLida} não é
     * substituído. A cópia feita no início do episódio (retradução
     * liberada, ou geração anterior à troca de lore ou modelo) é entregue ao serviço e, com os
     * mesmos bytes, dispensa outra cópia da mesma geração. Caches de outros episódios ou obras não
     * são acessados.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha no backup ou na gravação lança
     * {@link ArquivoLegendaException}, e cache que mudou no meio do episódio lança
     * {@link CacheTraducaoService.CacheEmConflitoException}; o destino anterior permanece
     * recuperável, os bytes novos ficam guardados ao lado do cache (o caminho vai na mensagem) e a
     * legenda final não prossegue como se o cache tivesse sido atualizado.
     *
     * @param motivo operação que grava, registrada no nome do backup e no manifesto
     * @param copiaJaFeita cópia do cache ativo feita no início do episódio, ou {@code null}
     * @param versaoLida a versão do cache que a carga deste episódio leu
     * @return a cópia da versão que esta gravação substituiu, ou {@code null} se ela não substituiu nenhuma
     */
    public Path salvarCacheDaExecucao(
            Path arquivoCache,
            ProvenienciaCache proveniencia,
            List<EntradaCache> entradas,
            String motivo,
            Path copiaJaFeita,
            CacheTraducaoService.VersaoLida versaoLida) {
        return cacheService.salvar(arquivoCache, proveniencia, entradas, motivo, copiaJaFeita, versaoLida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda no cache o que a legenda publicada não recebeu: o progresso de um episódio
     * que parou no meio (o operador apertou Parar, o modelo caiu), ou o valor antigo de uma fala que o modelo
     * de recuperação traduziu. A rede de segurança é a mesma da gravação do fim.
     *
     * <p>INVARIANTES DO DOMÍNIO: as mesmas de {@link #salvarCacheDaExecucao}, e o cache continua com a data
     * de modificação que tinha: guardar esses valores não o faz passar à frente da legenda publicada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: as mesmas de {@link #salvarCacheDaExecucao}; data que não pôde ser
     * mantida é falha de gravação, com o cache ativo intacto. Quem chama não pode deixar essa falha tomar
     * o lugar do sinal de parada.
     *
     * @param motivo operação que grava, registrada no nome do backup e no manifesto
     * @param copiaJaFeita cópia do cache ativo feita no início do episódio, ou {@code null}
     * @param versaoLida a versão do cache que a carga deste episódio leu
     * @return a cópia da versão que esta gravação substituiu, ou {@code null} se ela não substituiu nenhuma
     */
    public Path salvarCacheMantendoAData(
            Path arquivoCache,
            ProvenienciaCache proveniencia,
            List<EntradaCache> entradas,
            String motivo,
            Path copiaJaFeita,
            CacheTraducaoService.VersaoLida versaoLida) {
        return cacheService.salvarMantendoAData(arquivoCache, proveniencia, entradas, motivo, copiaJaFeita,
            versaoLida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: copia uma tradução (ou cache) publicada para uma pasta
     * exclusiva de histórico antes que uma nova versão ocupe o mesmo caminho final.
     *
     * <p>INVARIANTES DO DOMÍNIO: cria um diretório novo por operação, preserva os
     * atributos do arquivo e nunca substitui um backup anterior.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga {@link IOException}; o chamador converte
     * a falha em bloqueio da operação.
     */
    public static Path copiarParaBackupExclusivo(Path arquivoFinal, Path raizBackup) throws IOException {
        Files.createDirectories(raizBackup);
        Path pastaBackup = Files.createTempDirectory(raizBackup, "sobrescrita_");
        Path backup = pastaBackup.resolve(arquivoFinal.getFileName()).normalize();
        return Files.copy(arquivoFinal, backup, StandardCopyOption.COPY_ATTRIBUTES);
    }
}

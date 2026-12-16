package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.traducao.projeto.core.io.DiretorioBaseKronos;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;

/**
 * PROPÓSITO DE NEGÓCIO: o serviço de cache de produção, num volume que não aceita mudar a data dos arquivos
 * (compartilhamento de rede, permissão negada). Os testes das outras fatias o usam para parar uma tradução no
 * meio exatamente aí.
 *
 * <p>INVARIANTES DO DOMÍNIO: só a data é simulada; leitura, backup, troca e manifesto são os de verdade, na
 * raiz operacional dos testes. A porta é trocada no campo do serviço porque o construtor dele é único (a
 * injeção depende disso) e a porta não é visível fora da fatia.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: campo renomeado lança {@link ReflectiveOperationException}, e o teste
 * reprova em vez de rodar com o volume comum.
 */
public final class CacheEmVolumeSemData {

    /** O motivo que a tela tem de mostrar. */
    public static final String MOTIVO = "o volume não aceita datas";

    private CacheEmVolumeSemData() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o serviço nesse volume.
     *
     * <p>INVARIANTES DO DOMÍNIO: ler a data funciona; definir sempre falha com {@link #MOTIVO}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public static CacheTraducaoService servico() throws ReflectiveOperationException {
        ObjectMapper mapper = new ObjectMapper();
        CacheTraducaoService servico = new CacheTraducaoService(mapper);
        Field gravacao = CacheTraducaoService.class.getDeclaredField("gravacao");
        gravacao.setAccessible(true);
        gravacao.set(servico, new GravacaoSeguraCache(() -> DiretorioBaseKronos.resolver("backups", "traducao-cache"),
            mapper, Clock.systemUTC(), Files::readAllBytes, new GravacaoSeguraCache.DataDoArquivo() {
                @Override
                public FileTime ler(Path arquivo) throws IOException {
                    return GravacaoSeguraCache.DATA_DO_DISCO.ler(arquivo);
                }

                @Override
                public void definir(Path arquivo, FileTime data) throws IOException {
                    throw new IOException(MOTIVO);
                }
            }));
        return servico;
    }
}

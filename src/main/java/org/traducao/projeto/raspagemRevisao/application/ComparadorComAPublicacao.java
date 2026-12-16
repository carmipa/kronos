package org.traducao.projeto.raspagemRevisao.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.cachetraducao.infrastructure.TextosDoRegistro;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.raspagemRevisao.domain.PublicacaoAnterior;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: lê o registro da última publicação da legenda em revisão e, no fim, anota nele as falas que a
 * legenda e o cache passaram a ter iguais. É o mesmo registro que a Tradução Local consulta, e por isso as duas telas
 * decidem igual e uma não desfaz a outra.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>A fala do registro só vale quando é a mesma da legenda: os dois arquivos têm o mesmo número de linhas ou, quando a
 *       pessoa incluiu ou apagou alguma, a fala começa e termina na mesma hora nos dois.</li>
 *   <li>Itálico e quebra de linha crua não são mudança de ninguém: os textos saem daqui sem eles.</li>
 *   <li>O registro lido é o da publicação que gerou a legenda, escolhido por {@link RegistrosDaPublicacao} como na Tradução
 *       Local. O anotado é sempre o da pasta desta legenda: quando o lido é o de outra pasta, o daqui nasce com o conteúdo
 *       dele, e o de lá não muda, porque a legenda de lá também não mudou.</li>
 *   <li>Só o texto da fala é anotado. A data continua a da publicação, como {@link TextosDoRegistro} explica.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Nada aqui para a revisão. Registro que não há, que não abre ou que não é desta legenda vira
 * {@link PublicacaoAnterior#NENHUMA}; registro que não grava devolve a causa, para a tela dizer.
 */
@Service
public class ComparadorComAPublicacao {

    private static final Logger log = LoggerFactory.getLogger(ComparadorComAPublicacao.class);

    private final LeitorLegendaAss leitor;
    private final EscritorLegendaAss escritor;
    private final RemovedorItalico removedorItalico;
    private final RegistrosDaPublicacao registros;

    /**
     * PROPÓSITO DE NEGÓCIO: reúne quem lê e quem grava o registro, que tem o formato da legenda, e a regra do itálico.
     * <p>INVARIANTES DO DOMÍNIO: guarda as referências recebidas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação do serviço.
     */
    public ComparadorComAPublicacao(
            LeitorLegendaAss leitor, EscritorLegendaAss escritor, RemovedorItalico removedorItalico) {
        this.leitor = leitor;
        this.escritor = escritor;
        this.removedorItalico = removedorItalico;
        this.registros = new RegistrosDaPublicacao(
            arquivo -> leitor.ler(arquivo).eventos().stream().map(EventoLegenda::texto).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto da fala como ele é comparado.
     * <p>INVARIANTES DO DOMÍNIO: vale para a legenda, o registro e o cache; sem isso a regra do itálico pareceria correção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo devolve nulo.
     */
    String comparavel(String texto) {
        return EventoLegenda.semQuebraCrua(removedorItalico.remover(texto));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê o que o programa tinha escrito nesta legenda.
     * <p>INVARIANTES DO DOMÍNIO: os da classe. Só lê.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o da classe, com a causa no log.
     *
     * @param arquivoCache o cache do episódio; os registros ficam ao lado dele
     * @param arquivoLegenda a legenda em revisão
     * @param legenda o conteúdo dela
     */
    PublicacaoAnterior ler(Path arquivoCache, Path arquivoLegenda, DocumentoLegenda legenda) {
        try {
            Path lido = registros.queGerou(arquivoCache, arquivoLegenda);
            if (lido == null) {
                return PublicacaoAnterior.NENHUMA;
            }
            FileTime data = Files.getLastModifiedTime(lido);
            DocumentoLegenda documento = leitor.ler(lido);
            TextosDoRegistro.TextosDeAntes emConflito = TextosDoRegistro.textosDeAntes(lido);
            if (emConflito.falha() != null) {
                log.warn("{} não abriu: {}", TextosDoRegistro.conflitosDe(lido), emConflito.falha());
            }
            Map<Integer, EventoLegenda> daLegenda = new HashMap<>();
            legenda.eventos().forEach(evento -> daLegenda.putIfAbsent(evento.indice(), evento));
            boolean mesmasLinhas = ParesPorTempo.mesmaQuantidade(legenda, documento);
            Map<Integer, String> registrados = new HashMap<>();
            Map<Integer, String> textosDeAntes = new HashMap<>();
            for (EventoLegenda registrado : documento.eventos()) {
                EventoLegenda par = daLegenda.get(registrado.indice());
                if (registrado.isDialogo() && par != null
                    && (mesmasLinhas || ParesPorTempo.tempoDe(par).equals(ParesPorTempo.tempoDe(registrado)))) {
                    registrados.put(registrado.indice(), comparavel(registrado.texto()));
                    textosDeAntes.put(registrado.indice(), comparavel(
                        emConflito.textos().getOrDefault(registrado.indice(), registrado.texto())));
                }
            }
            return registrados.isEmpty() ? PublicacaoAnterior.NENHUMA
                : new PublicacaoAnterior(lido, data, documento, registrados, textosDeAntes);
        } catch (RuntimeException | IOException naoAbriu) {
            log.warn("Registro da última publicação de {} não lido: {}", arquivoLegenda,
                TextoEmUmaLinha.semControles(naoAbriu.getMessage()));
            return PublicacaoAnterior.NENHUMA;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: anota no registro as falas que a legenda e o cache têm iguais. Sem isso a próxima correção do
     * cache parece, na Tradução Local, um conflito com a legenda, e não chega.
     *
     * <p>INVARIANTES DO DOMÍNIO: os da classe. Chama-se depois de a legenda estar gravada: registro à frente dela diria que
     * a fala antiga é correção de alguém.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve a causa numa linha só; o registro fica como estava.
     *
     * @param textos o texto de cada fala, pelo índice; vazio não faz nada
     * @return a causa de não ter gravado, ou vazio
     */
    Optional<String> anotar(PublicacaoAnterior anterior, Path arquivoCache, Path arquivoLegenda,
            Map<Integer, String> textos) {
        if (anterior.lido() == null || textos.isEmpty()) {
            return Optional.empty();
        }
        try {
            Path daPasta = RegistrosDaPublicacao.basePorPastaDeSaida(arquivoCache, arquivoLegenda);
            TextosDoRegistro.acertar(anterior.lido(), anterior.dataDoLido(), anterior.documento(), daPasta, textos,
                escritor::escrever);
            RegistrosDaPublicacao.anotarPasta(daPasta, arquivoLegenda);
            return Optional.empty();
        } catch (RuntimeException | IOException naoDeu) {
            String causa = TextoEmUmaLinha.semControles(naoDeu.getMessage());
            log.warn("Registro da publicação de {} não acertado: {}", arquivoLegenda, causa);
            return Optional.of(causa);
        }
    }
}

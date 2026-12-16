package org.traducao.projeto.traducaoCorrige.application;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;

import java.util.Optional;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;

/**
 * PROPÓSITO DE NEGÓCIO: aplica ao menu Correção do Cache a mesma decisão de
 * validade usada pela Tradução Local, distinguindo falha real de nome, sigla,
 * número, termo de lore, karaokê ou efeito que deve permanecer intocado.
 *
 * <p>INVARIANTES DO DOMÍNIO: entrada protegida nunca é enviada ao Google/LLM;
 * tradução idêntica autorizada pela lore é válida; vazio, fallback não
 * autorizado e resposta rejeitada pelo validador são candidatos à correção,
 * menos a fala que uma pessoa revisou: essa vence a conferência.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: campos ausentes são classificados como
 * {@code IGNORADA}; exceções do validador viram {@code INVALIDA} com motivo.
 */
@Service
public class ClassificadorEntradaCacheService {

    /**
     * {@code ROMAJI_TRADUZIDO}: o cache guarda uma tradução para uma linha que é LÍNGUA ORIGINAL —
     * exatamente o dano que o pipeline causou antes das correções de 2026-07-25 e que nenhuma
     * mudança de código desfaz sozinha, porque o resultado já está gravado. Precisa de correção:
     * invalidar a tradução devolve a linha ao pipeline, que agora preserva em vez de traduzir.
     *
     * <p>{@code REVISADA}: a conferência estranhou a tradução, mas uma pessoa a escreveu ou corrigiu. A fala
     * fica como está, e a tela diz o que foi estranhado.
     */
    public enum Status { VALIDA, VAZIA, NAO_TRADUZIDA, INVALIDA, PROTEGIDA, IGNORADA, ROMAJI_TRADUZIDO, REVISADA }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve status e justificativa estáveis para
     * auditoria e para os três modos de manutenção.
     *
     * <p>INVARIANTES DO DOMÍNIO: status nunca é nulo; motivo sempre é legível.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: record imutável sem efeitos colaterais.
     */
    public record Classificacao(Status status, String motivo) {
        /**
         * PROPÓSITO DE NEGÓCIO: informa se a entrada deve ser limpa ou preenchida.
         * <p>INVARIANTES DO DOMÍNIO: válida/protegida/ignorada/revisada nunca vira candidata.
         * <p>COMPORTAMENTO EM CASO DE FALHA: retorna decisão booleana estável.
         */
        public boolean precisaCorrecao() {
            return status == Status.VAZIA || status == Status.NAO_TRADUZIDA || status == Status.INVALIDA
                || status == Status.ROMAJI_TRADUZIDO;
        }
    }

    private final DetectorTraducaoIdenticaService detectorIdentica;
    private final ValidadorTraducaoService validador;
    private final PoliticaEstiloMusical politicaEstiloMusical;
    private final DetectorEfeitoKaraokeService detectorKaraoke;
    private final ProtecaoLegendaAssService protecaoAss;

    /**
     * PROPÓSITO DE NEGÓCIO: reúne num classificador as blindagens da Tradução Local.
     * <p>INVARIANTES DO DOMÍNIO: todas as proteções participam da decisão canônica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede o uso do serviço.
     */
    public ClassificadorEntradaCacheService(
        DetectorTraducaoIdenticaService detectorIdentica,
        ValidadorTraducaoService validador,
        PoliticaEstiloMusical politicaEstiloMusical,
        DetectorEfeitoKaraokeService detectorKaraoke,
        ProtecaoLegendaAssService protecaoAss
    ) {
        this.detectorIdentica = detectorIdentica;
        this.validador = validador;
        this.politicaEstiloMusical = politicaEstiloMusical;
        this.detectorKaraoke = detectorKaraoke;
        this.protecaoAss = protecaoAss;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se uma entrada do banco precisa ser mantida,
     * invalidada ou reparada.
     *
     * <p>INVARIANTES DO DOMÍNIO: proteções visuais são avaliadas antes do
     * conteúdo; a lore ativa participa da decisão de tradução idêntica; o que
     * seria candidato à correção e foi revisado por uma pessoa sai
     * {@code REVISADA}, com o mesmo motivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conteúdo inválido retorna uma
     * classificação segura em vez de lançar para o lote inteiro.
     */
    public Classificacao classificar(ObjectNode entrada) {
        Classificacao conferencia = conferir(entrada, texto(entrada, "traduzido"));
        return conferencia.precisaCorrecao() && revisada(entrada)
            ? new Classificacao(Status.REVISADA, conferencia.motivo()) : conferencia;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere a tradução que uma correção automática propõe, antes de ela ser gravada. A que
     * não passa aqui voltaria a ser acusada na execução seguinte.
     *
     * <p>INVARIANTES DO DOMÍNIO: a régua é a da tradução já gravada, então nada que o cache aceita é recusado; a
     * entrada recebida não muda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve o motivo da recusa; vazio quando a proposta passa.
     */
    public Optional<String> recusaDaProposta(ObjectNode entrada, String proposta) {
        Classificacao conferencia = conferir(entrada, proposta);
        return conferencia.precisaCorrecao() ? Optional.of(conferencia.motivo()) : Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a tradução desta entrada é de uma pessoa, para nenhuma correção automática do
     * cache a trocar.
     *
     * <p>INVARIANTES DO DOMÍNIO: a resposta é a de {@link AutoriaDaFala}; tradução vazia não é revisão, mesmo
     * marcada, e continua sendo preenchida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo ausente vale como ausente; não lança.
     */
    public static boolean revisada(ObjectNode entrada) {
        return AutoriaDaFala.de(texto(entrada, "original"), texto(entrada, "traduzido"), texto(entrada, "origem"),
            texto(entrada, "impressao")).revisao();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere uma tradução da entrada, a gravada ou a proposta, sem perguntar quem a
     * escreveu.
     *
     * <p>INVARIANTES DO DOMÍNIO: a ordem das proteções é a descrita em {@link #classificar}; nunca responde
     * {@code REVISADA}; a tradução é julgada com o original ao lado, como na Tradução Local, e a fala que ele
     * sustenta ("não recebi", "Take", "déjà vu") não é defeito.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conteúdo inválido vira classificação, não exceção.
     */
    private Classificacao conferir(ObjectNode entrada, String traduzido) {
        String original = texto(entrada, "original");
        String estilo = texto(entrada, "estilo");
        if (original == null || original.isBlank()) {
            return new Classificacao(Status.IGNORADA, "Entrada sem texto original");
        }
        // ANTES de qualquer proteção: uma linha de LÍNGUA ORIGINAL que tem tradução gravada é dano
        // consumado, não conteúdo protegido. Se ela cair na regra de proteção abaixo, o cache
        // devolve "PROTEGIDA" e CONGELA o estrago — foi o que aconteceu com as linhas de romaji do
        // OP/ED que viraram salada ("Sonna sekai..." → "Sonhonaa sekai...") e continuaram sendo
        // aplicadas na legenda a cada reprocessamento.
        if (detectorKaraoke.devePreservarKaraokeOriginal(estilo, original)) {
            // ASSIMETRIA DELIBERADA: preservar pode errar para o lado de não traduzir (custa uma
            // linha de música sem tradução); APAGAR cache destrói trabalho e precisa do sinal de
            // ALTA CONFIANÇA — estilo que se declara romaji ou escrita japonesa no texto. A
            // heurística de sílabas NÃO serve aqui: português também decompõe em sílabas abertas
            // ("E eu, assim, sozinha" pontua 75%), e apagar por causa dela destruiria tradução boa.
            boolean altaConfianca = detectorKaraoke.eEstiloDeRomaji(estilo)
                || detectorKaraoke.temEscritaJaponesa(original);
            if (altaConfianca && traduzido != null && !traduzido.isBlank() && !traduzido.equals(original)) {
                return new Classificacao(Status.ROMAJI_TRADUZIDO,
                    "Camada original (romaji) com tradução gravada no cache");
            }
            return new Classificacao(Status.PROTEGIDA, "Língua original preservada");
        }
        // REGRA DE ESCOPO (Paulo, 2026-07-25, ver traducao.SeletorEventosTraduziveis): estilo
        // musical é veto ABSOLUTO. Música e karaokê — inclusive em inglês — são da fatia
        // traducaoKaraoke, que sabe lidar com KFX, camadas e timing por sílaba. A exceção
        // "&& !eKaraokeOuMusicaTraduzivel(...)" que existia aqui readmitia letra em inglês na
        // correção do cache, ou seja, entregava a uma etapa de MANUTENÇÃO um trabalho que a etapa
        // de TRADUÇÃO recusa de propósito — e a Opção 4 nem grava essas linhas no cache (medido:
        // o cache do 08th ep02 tem 267 entradas e zero "Song ENG", contra 70 no .ass).
        if (estilo != null && politicaEstiloMusical.estiloIgnorado(estilo)) {
            return new Classificacao(Status.PROTEGIDA, "Estilo protegido");
        }
        if (detectorKaraoke.eEfeitoKaraoke(original)
            && !detectorKaraoke.eKaraokeOuMusicaTraduzivel(estilo, original)) {
            return new Classificacao(Status.PROTEGIDA, "Karaokê/efeito protegido");
        }
        if (protecaoAss.deveIgnorarIntervencaoIa(estilo, original)) {
            return new Classificacao(Status.PROTEGIDA, "Linha ASS gráfica protegida");
        }
        if (traduzido == null || traduzido.isBlank()) {
            return new Classificacao(Status.VAZIA, "Tradução vazia");
        }
        if (detectorIdentica.pareceNaoTraduzida(original, traduzido)) {
            return new Classificacao(Status.NAO_TRADUZIDA, "Tradução igual ao original, sem termo da lore que a justifique");
        }
        try {
            validador.validarFala(traduzido, original);
            return new Classificacao(Status.VALIDA, "Tradução válida");
        } catch (AlucinacaoDetectadaException e) {
            return new Classificacao(Status.INVALIDA, e.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê campos textuais opcionais sem espalhar casts
     * frágeis pelos casos de uso.
     *
     * <p>INVARIANTES DO DOMÍNIO: nulo JSON e campo ausente resultam em nulo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança para tipos JSON escalares;
     * usa a representação textual fornecida pelo Jackson.
     */
    public static String texto(ObjectNode entrada, String campo) {
        return entrada == null || entrada.get(campo) == null || entrada.get(campo).isNull()
            ? null : entrada.get(campo).asText();
    }
}

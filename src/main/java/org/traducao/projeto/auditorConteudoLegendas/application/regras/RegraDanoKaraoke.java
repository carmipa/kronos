package org.traducao.projeto.auditorConteudoLegendas.application.regras;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.auditorConteudoLegendas.domain.AnomaliaConteudo;
import org.traducao.projeto.auditorConteudoLegendas.domain.RegraAuditoriaConteudo;
import org.traducao.projeto.auditorConteudoLegendas.domain.TempoEventoUtil;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.application.LetraTraduzidaService;
import org.traducao.projeto.legenda.application.LetraTraduzidaService.Destino;
import org.traducao.projeto.legenda.application.LetraTraduzidaService.Letra;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: detecta dano de tradução em karaokê/música comparando cada evento
 * traduzido com o original. Usa o {@link DetectorEfeitoKaraokeService} e o
 * {@link LetraTraduzidaService} como fonte única de verdade, a mesma régua da tradução, correção e
 * revisão.
 *
 * <p>INVARIANTES DO DOMÍNIO: letra japonesa/romaji alterada é CRITICAL; a letra em inglês que a
 * Tradução de Karaokê (4.1) traduz por decisão é música traduzível, e nela só expansão anormal e
 * tag {@code \k} perdida são acusadas. Sem o dicionário, a letra em dúvida sai como NÃO
 * VERIFICADA, e não como dano. Linha com texto no original que ficou só de tags/comentário
 * na tradução é ERROR (verso ou fala apagado) — o controle que cobre o que a regra de arquivo
 * único deixou de acusar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: evento sem par ou sem texto é ignorado; nunca lança.
 */
@ApplicationScoped
public class RegraDanoKaraoke implements RegraAuditoriaConteudo {

    private final DetectorEfeitoKaraokeService detectorKaraoke;
    private final LetraTraduzidaService letraTraduzida;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem reconhece a música e quem separa a letra traduzida da estragada.
     * <p>INVARIANTES DO DOMÍNIO: os dois são os mesmos das telas 4.1 e 4.2.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public RegraDanoKaraoke(DetectorEfeitoKaraokeService detectorKaraoke, LetraTraduzidaService letraTraduzida) {
        this.detectorKaraoke = detectorKaraoke;
        this.letraTraduzida = letraTraduzida;
    }

    @Override
    public String getNome() {
        return "Dano Estrutural em Karaoke/Musica";
    }

    @Override
    public List<AnomaliaConteudo> auditar(DocumentoLegenda original, DocumentoLegenda traduzido) {
        List<AnomaliaConteudo> anomalias = new ArrayList<>();
        Map<Integer, EventoLegenda> mapOriginal = original.eventos().stream()
            .collect(Collectors.toMap(EventoLegenda::indice, Function.identity(), (a, b) -> a));
        Map<Letra, Destino> letras = letraTraduzida.julgar(traduzido.eventos().stream()
            .filter(t -> t.isDialogo() && t.temTexto())
            .filter(t -> mapOriginal.containsKey(t.indice()) && mapOriginal.get(t.indice()).temTexto())
            .map(t -> letra(mapOriginal.get(t.indice()), t)).toList());

        for (EventoLegenda eventoTrad : traduzido.eventos()) {
            if (!eventoTrad.isDialogo() || !eventoTrad.temTexto()) {
                continue;
            }

            EventoLegenda eventoOrig = mapOriginal.get(eventoTrad.indice());
            if (eventoOrig == null || !eventoOrig.temTexto()) {
                continue;
            }

            String textoOrig = eventoOrig.texto();
            // Controle compensatório (auditoria de 08/10): a regra de arquivo único deixou de
            // acusar a linha só de tags em estilo de música e a nota só de comentário, porque no
            // ORIGINAL elas são o portador de efeito e a nota do fansub. Com o par na mão dá para
            // separar: se o original tinha texto, a tradução apagou o verso/a fala.
            if (TempoEventoUtil.ehLinhaSemFalaDeProposito(eventoTrad)
                && !extrairTextoVisivelAss(textoOrig).isEmpty()) {
                anomalias.add(new AnomaliaConteudo(
                    AnomaliaConteudo.TipoSeveridade.ERROR,
                    getNome(),
                    "A linha tinha texto visível no original e ficou só com tags/comentário na tradução "
                        + "(verso ou fala apagado).",
                    eventoOrig,
                    eventoTrad,
                    "Restaure o texto da linha a partir do original e traduza de novo."
                ));
                continue;
            }
            // A letra em inglês é a que a 4.1 traduz de propósito: não é romaji, ainda que as palavras
            // se decomponham em sílabas ("Take me home") ou o estilo seja o do japonês.
            Destino letra = letras.get(letra(eventoOrig, eventoTrad));
            boolean musicaTraduzivel = letra == Destino.TRADUZIDA
                || detectorKaraoke.eKaraokeOuMusicaTraduzivel(eventoOrig.estilo(), textoOrig);
            if (letra == null && !musicaTraduzivel) {
                continue;
            }

            String visivelOriginal = extrairTextoVisivelAss(textoOrig);
            String visivelTraduzido = extrairTextoVisivelAss(eventoTrad.texto());

            if (letra == Destino.ESTRAGADA && !visivelOriginal.equals(visivelTraduzido)) {
                anomalias.add(new AnomaliaConteudo(
                    AnomaliaConteudo.TipoSeveridade.CRITICAL,
                    getNome(),
                    "Karaoke japones/romaji foi alterado na traducao; deveria permanecer intacto.",
                    eventoOrig,
                    eventoTrad,
                    "A 4.2 Correção de Karaokê devolve a letra japonesa da original; a letra em inglês já "
                        + "traduzida fica como está."
                ));
                continue;
            }
            if (letra == Destino.NAO_VERIFICADA && !visivelOriginal.equals(visivelTraduzido)) {
                anomalias.add(new AnomaliaConteudo(
                    AnomaliaConteudo.TipoSeveridade.WARNING,
                    getNome(),
                    "NÃO VERIFICADO: sem o dicionário de inglês não dá para saber se esta letra foi traduzida "
                        + "ou estragada.",
                    eventoOrig,
                    eventoTrad,
                    "Confira se o hunspell está instalado e audite de novo, ou compare a linha à mão."
                ));
                continue;
            }

            if (musicaTraduzivel && visivelOriginal.length() > 5
                && extrairTextoVisivelAss(LetraTraduzidaService.traducaoDe(textoOrig, eventoTrad.texto())).length()
                    > visivelOriginal.length() * 2.5) {
                anomalias.add(new AnomaliaConteudo(
                    AnomaliaConteudo.TipoSeveridade.WARNING,
                    getNome(),
                    "O texto da musica sofreu expansao anormal na traducao (possivel alucinacao do LLM).",
                    eventoOrig,
                    eventoTrad,
                    "Revise a linha; se for alucinação, corrija a letra no cache da Tradução de Karaokê (4.1) "
                        + "e rode a 4.1 de novo."
                ));
            }

            if (detectorKaraoke.temTagKaraoke(textoOrig) && !detectorKaraoke.temTagKaraoke(eventoTrad.texto())) {
                anomalias.add(new AnomaliaConteudo(
                    AnomaliaConteudo.TipoSeveridade.WARNING,
                    getNome(),
                    "As tags de timing de karaoke (\\k) sumiram na traducao.",
                    eventoOrig,
                    eventoTrad,
                    "Restaure as tags originais pela Correcao de Karaoke."
                ));
            }
        }
        return anomalias;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as duas versões de uma linha, para saber se a diferença é tradução ou dano.
     * <p>INVARIANTES DO DOMÍNIO: o estilo é o da original.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private static Letra letra(EventoLegenda original, EventoLegenda traduzida) {
        return new Letra(original.estilo(), original.texto(), traduzida.texto());
    }

    private String extrairTextoVisivelAss(String texto) {
        if (texto == null) {
            return "";
        }
        return texto.replaceAll("\\{[^}]+\\}", "")
            .replace("\\N", " ")
            .replace("\\n", " ")
            .replace("\\h", " ")
            .strip();
    }
}

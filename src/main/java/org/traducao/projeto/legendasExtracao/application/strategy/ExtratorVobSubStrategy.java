package org.traducao.projeto.legendasExtracao.application.strategy;

import org.springframework.stereotype.Component;
import org.traducao.projeto.legendasExtracao.domain.FaixaLegenda;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: acha no vídeo a legenda de DVD (VobSub), que é imagem.
 *
 * <p>INVARIANTES DO DOMÍNIO: reconhece os nomes do mkvmerge ({@code VobSub}, {@code S_VOBSUB}) e do ffprobe
 * ({@code dvd_subtitle}); a do Blu-ray (PGS) e a da TV ({@code S_DVBSUB}, {@code dvb_subtitle}) não são dela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: vídeo sem essa faixa devolve {@link Optional#empty()}; nunca lança.
 */
@Component
public class ExtratorVobSubStrategy implements ExtratorStrategy {

    @Override
    public boolean suporta(FormatoLegenda formato) {
        return formato == FormatoLegenda.VOBSUB;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escolhe a faixa VobSub de diálogo completo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma escolha da PGS (ver {@link FaixaDeLetreiro}): a reduzida só sai se não
     * houver outra; havendo inglesa, só as inglesas disputam; entre as restantes vence a padrão ou a por/eng,
     * senão a primeira.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem faixa VobSub, {@link Optional#empty()}; nunca lança.
     */
    @Override
    public Optional<FaixaLegenda> selecionarMelhorFaixa(List<FaixaLegenda> faixasDisponiveis) {
        return FaixaDeLetreiro.melhorImagem(faixasDisponiveis.stream()
                .filter(ExtratorVobSubStrategy::ehVobSub)
                .toList());
    }

    private static boolean ehVobSub(FaixaLegenda faixa) {
        String codec = (faixa.codec() + " " + faixa.codecId()).toUpperCase(Locale.ROOT);
        return codec.contains("VOBSUB") || codec.contains("DVD_SUBTITLE");
    }
}

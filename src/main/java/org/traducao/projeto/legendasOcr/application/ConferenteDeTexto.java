package org.traducao.projeto.legendasOcr.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.legendasOcr.domain.AvisosDeLeitura;
import org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta;
import org.traducao.projeto.legendasOcr.domain.Conserto;
import org.traducao.projeto.legendasOcr.domain.ConsertosSeguros;
import org.traducao.projeto.legendasOcr.domain.EspacosFalsos;
import org.traducao.projeto.legendasOcr.domain.TextoConferido;
import org.traducao.projeto.legendasOcr.domain.TextoLido;
import org.traducao.projeto.legendasOcr.domain.Vocabulario;
import org.traducao.projeto.legendasOcr.domain.ports.DicionarioInglesPort;
import org.traducao.projeto.legendasOcr.domain.ports.NomesDaObraPort;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: confere a leitura de um arquivo inteiro. Conserta o que tem uma correção só e
 * separa, com o motivo, as falas que uma pessoa precisa olhar.
 *
 * <p>INVARIANTES DO DOMÍNIO: sai uma fala para cada leitura, na mesma ordem. O arquivo é julgado de uma
 * vez, porque o nome repetido e a conta da tinta dependem dele todo. O dicionário é chamado no máximo
 * três vezes, seja qual for o tamanho do arquivo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem dicionário ou sem a obra a conferência inteira falha. Nunca
 * devolve fala como boa sem ter conferido.
 */
@ApplicationScoped
public class ConferenteDeTexto {

    /**
     * PROPÓSITO DE NEGÓCIO: o resultado da conferência de um arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code tinta} diz se a conta da tinta valeu neste arquivo.
     * {@code nomesAceitos} são as palavras de fora do dicionário que passaram porque o arquivo as repete.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
     */
    public record Conferencia(List<TextoConferido> falas, ConferenciaDeTinta tinta, Set<String> nomesAceitos) {
    }

    private final DicionarioInglesPort dicionario;
    private final NomesDaObraPort nomesDaObra;

    public ConferenteDeTexto(DicionarioInglesPort dicionario, NomesDaObraPort nomesDaObra) {
        this.dicionario = dicionario;
        this.nomesDaObra = nomesDaObra;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: descobre antes do OCR, que leva minutos, que falta o dicionário ou a obra.
     *
     * <p>INVARIANTES DO DOMÍNIO: pergunta uma palavra de verdade às mesmas fontes que {@link #conferir} usa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: os mesmos erros de {@link #conferir}.
     */
    public void exigirFontes(String idObra) throws InterruptedException {
        nomesDaObra.termos(idObra);
        dicionario.conhecidas(Set.of("the"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere todas as leituras de um arquivo com os nomes da obra escolhida.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code DicionarioIndisponivelException} sem dicionário;
     * {@link InterruptedException} quando a execução é parada; o erro da obra desconhecida passa adiante.
     */
    public Conferencia conferir(List<TextoLido> lidos, String idObra) throws InterruptedException {
        Vocabulario vocabulario = new Vocabulario(nomesDaObra.termos(idObra));
        EspacosFalsos espacos = new EspacosFalsos(lidos);
        List<String> textos = new ArrayList<>(lidos.stream().map(espacos::semFolga).toList());
        List<String> juntos = lidos.stream().map(espacos::comLetrasJuntas).toList();
        List<String> todos = Stream.concat(textos.stream(), juntos.stream()).distinct().toList();
        perguntar(vocabulario, todos, AvisosDeLeitura::palavras);
        perguntar(vocabulario, todos, texto -> ConsertosSeguros.hipoteses(texto, vocabulario));

        List<Set<Conserto>> consertos = new ArrayList<>();
        List<OptionalInt> pecas = new ArrayList<>();
        List<Integer> diferencas = new ArrayList<>();
        for (int i = 0; i < textos.size(); i++) {
            Set<Conserto> feitos = EnumSet.noneOf(Conserto.class);
            if (!textos.get(i).equals(lidos.get(i).texto())) {
                feitos.add(Conserto.ESPACO);
            }
            String texto = ConsertosSeguros.peloTexto(textos.get(i), juntos.get(i), vocabulario, feitos);
            OptionalInt doDesenho = texto.isBlank() ? OptionalInt.empty() : lidos.get(i).imagem().pecas();
            doDesenho.ifPresent(n -> diferencas.add(n - ConferenciaDeTinta.pecasDoTexto(texto)));
            textos.set(i, texto);
            consertos.add(feitos);
            pecas.add(doDesenho);
        }
        ConferenciaDeTinta tinta = ConferenciaDeTinta.para(diferencas);
        for (int i = 0; i < textos.size() && tinta != ConferenciaDeTinta.DESLIGADA; i++) {
            if (pecas.get(i).isPresent()) {
                textos.set(i, ConsertosSeguros.pelaTinta(
                    textos.get(i), pecas.get(i).getAsInt(), vocabulario, consertos.get(i)));
            }
        }

        perguntar(vocabulario, textos, AvisosDeLeitura::palavras);
        AvisosDeLeitura avisos = new AvisosDeLeitura(textos, vocabulario, tinta);
        List<TextoConferido> falas = new ArrayList<>();
        for (int i = 0; i < textos.size(); i++) {
            falas.add(new TextoConferido(lidos.get(i), textos.get(i), consertos.get(i),
                avisos.de(lidos.get(i), textos.get(i), pecas.get(i))));
        }
        return new Conferencia(List.copyOf(falas), tinta, avisos.nomesAceitos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras que a tela de revisão mostra, julgadas pela regra que põe a fala em
     * dúvida na conversão.
     *
     * <p>INVARIANTES DO DOMÍNIO: as duas listas têm uma posição para cada texto, na ordem recebida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
     *
     * @param desconhecidas as que deixam a fala em dúvida
     * @param aceitas as que só passam porque o arquivo as repete
     * @param falasPorNomeAceito em quantas falas está cada nome aceito
     */
    public record PalavrasEstranhas(List<List<String>> desconhecidas, List<List<String>> aceitas,
                                    Map<String, Integer> falasPorNomeAceito) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: julga as palavras de uma legenda já gravada, para a revisão.
     *
     * <p>INVARIANTES DO DOMÍNIO: olha os textos como estão agora, com o que a pessoa já corrigiu. Fala não lida
     * vem com texto vazio e não tem palavra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: os mesmos erros de {@link #conferir}.
     */
    public PalavrasEstranhas palavrasEstranhas(List<String> textos, String idObra) throws InterruptedException {
        Vocabulario vocabulario = new Vocabulario(nomesDaObra.termos(idObra));
        perguntar(vocabulario, textos, AvisosDeLeitura::palavras);
        AvisosDeLeitura avisos = new AvisosDeLeitura(textos, vocabulario, ConferenciaDeTinta.DESLIGADA);
        return new PalavrasEstranhas(textos.stream().map(avisos::desconhecidas).toList(),
            textos.stream().map(avisos::aceitas).toList(), avisos.falasPorNomeAceito(textos));
    }

    private void perguntar(Vocabulario vocabulario, List<String> textos,
                           Function<String, Collection<String>> palavras) throws InterruptedException {
        Set<String> faltam = vocabulario.semResposta(
            textos.stream().flatMap(texto -> palavras.apply(texto).stream()).toList());
        if (!faltam.isEmpty()) {
            vocabulario.guardar(faltam, dicionario.conhecidas(faltam));
        }
    }
}

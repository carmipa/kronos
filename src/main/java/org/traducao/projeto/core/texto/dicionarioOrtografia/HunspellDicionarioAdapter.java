package org.traducao.projeto.core.texto.dicionarioOrtografia;

import jakarta.enterprise.context.ApplicationScoped;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * PROPÓSITO DE NEGÓCIO: implementa o dicionário do idioma chamando o {@code hunspell} instalado no
 * sistema — o mesmo verificador que LibreOffice, Firefox e Chrome usam, com centenas de milhares de
 * formas do português.
 *
 * <h2>Por que ferramenta do sistema e não biblioteca no build</h2>
 * O projeto já trata verificadores externos assim: ffmpeg e mkvmerge são pré-requisitos declarados,
 * instalados por Chocolatey, e o código só os invoca. Um dicionário embarcado no repositório
 * significaria versionar 4 MB de dados de idioma e mantê-los; um binding JNI significaria
 * dependência nativa no build, que quebra o Docker de outra forma. Chamar o binário mantém o build
 * limpo e o mesmo código funciona em Linux, onde o hunspell também existe.
 *
 * <p>Pré-requisito: {@code choco install hunspell.portable} mais o dicionário do idioma
 * ({@code pt_BR.dic}/{@code pt_BR.aff}). Ausente, este adaptador se declara indisponível e nada é
 * verificado — nunca "está tudo certo".
 *
 * <h2>Um processo por LOTE, e o porquê</h2>
 * O custo é o spawn do processo, não a palavra: medido em 13/08/2026 com o verificador do sistema,
 * 7.432 formas distintas do Zeta saíram em 12,6 s — 1,7 ms cada, e a maior parte disso é o
 * arranque. Uma chamada por fala multiplicaria o arranque por centenas; por isso a porta pede
 * {@link Collection} e o modo {@code -a} do hunspell lê a lista inteira pelo stdin.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Cada palavra vai numa linha própria, prefixada por {@code ^} — o modo {@code -a} trata a
 *       linha como texto e sem o prefixo uma palavra com espaço acidental viraria duas.</li>
 *   <li>Só responde o que o hunspell marcou com {@code &} (desconhecida com sugestão) ou {@code #}
 *       (desconhecida sem sugestão). Linha em branco e {@code *}/{@code +}/{@code -} são aceites.</li>
 *   <li>Timeout curto: um verificador travado não pode segurar a tradução de um episódio.</li>
 *   <li>Conversa com o processo na codificação que o {@code .aff} do dicionário declara, e palavra
 *       que o dicionário não pôde ver INTEIRA nunca sai como conhecida — ver
 *       {@link #resolverDicionario()}.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Binário ausente, dicionário ausente, timeout ou saída inesperada devolvem conjunto VAZIO e
 * {@link #disponivel()} falso. Nunca lança, nunca acusa por engano.
 */
@ApplicationScoped
public class HunspellDicionarioAdapter implements DicionarioOrtograficoPort {

    private static final Logger log = LoggerFactory.getLogger(HunspellDicionarioAdapter.class);

    /** Um episódio grande tem centenas de formas distintas; 20 s é folga larga sobre os 12,6 s medidos. */
    private static final long TIMEOUT_SEGUNDOS = 20;

    /**
     * Quantas formas distintas vão ao processo de uma vez.
     *
     * <p>800 fica abaixo da mediana medida no acervo (940 formas por arquivo), então o episódio
     * comum continua sendo uma ou duas chamadas. O que muda é o extremo: {@code CCA} tem 2.743
     * formas e {@code F91} 2.719 — numa chamada só eles estouram o {@link #TIMEOUT_SEGUNDOS} e,
     * pior, levavam junto TODAS as palavras do arquivo, porque o timeout devolve mapa vazio.
     */
    private static final int TAMANHO_DO_LOTE = 800;

    /**
     * Memória do que já foi perguntado a ESTE dicionário nesta execução.
     *
     * <h2>Por que a memória mora aqui e não em quem chama</h2>
     * O custo do hunspell é o ARRANQUE do processo, não a palavra — está escrito assim no
     * {@code CorretorOrtograficoLegenda}, que por isso tem memória própria há tempos. Só que essa
     * memória cobre um caminho: o da correção de acento em português. Quem pergunta por outro
     * caminho — o classificador de idiomas, e o portão de inglês criado em 24/08/2026 — pagava o
     * arranque de novo, uma vez por fala.
     *
     * <p>Duas estruturas e não um mapa só: "palavra conhecida" e "palavra desconhecida SEM
     * sugestão" produziriam a mesma entrada vazia, e essa é justamente a ambiguidade que este
     * projeto não aceita.
     */
    private final Set<String> jaConhecidas = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private final java.util.Map<String, Set<String>> jaDesconhecidas =
        new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Quantas palavras a memória guarda — visível ao PACOTE para o teste poder olhar.
     *
     * <h2>Por que esta costura existe</h2>
     * A invariante "dicionário fora do ar NÃO memoriza" não tinha como ser observada de fora: com
     * o hunspell ausente, {@code desconhecidas()} devolve vazio nos dois casos, e {@code vazio}
     * significa tanto "todas as palavras estão certas" quanto "não perguntei a ninguém". A
     * mutação que liga a memorização mesmo com o processo morto não derrubava teste nenhum.
     *
     * <p>Sem este método a guarda ficaria só argumentada. Guarda que nunca foi vista reprovando o
     * caso doente pode estar aprovando por cegueira — e memória envenenada é o pior tipo: a
     * consulta seguinte encontra resposta e nunca mais pergunta.
     */
    int palavrasMemorizadas() {
        return jaConhecidas.size() + jaDesconhecidas.size();
    }

    /**
     * Quantas vezes o processo externo foi arrancado — visível ao PACOTE, pela mesma razão de
     * {@link #palavrasMemorizadas()}: a propriedade não tem como ser observada de fora.
     *
     * <h2>Por que a contagem, e não o tempo</h2>
     * O custo do hunspell depende de QUANTAS formas ele não conhece, não de quantas recebe:
     * medido em 26/08/2026, 800 formas reais saem em 1,0 s e 800 inventadas em 27,6 s — 0,6 ms
     * contra 34 ms, 50×. Um teste que fixasse tempo estaria selando a máquina, não o código.
     *
     * <p>O que este contador sela é a ESTRUTURA: acima do tamanho do lote, a consulta vira mais de
     * uma chamada. Isso é determinístico, não depende de máquina, e a mutação (lote gigante)
     * derruba na hora.
     */
    int consultasAoProcesso() {
        return consultasAoProcesso.get();
    }

    private final java.util.concurrent.atomic.AtomicInteger consultasAoProcesso =
        new java.util.concurrent.atomic.AtomicInteger();

    private final String executavel;
    private final String idioma;
    private volatile Boolean disponivel;

    /**
     * Onde o dicionário mora e em que codificação ele conversa — resolvidos uma vez, na primeira
     * consulta. Ver {@link #resolverDicionario()}.
     */
    private volatile DicionarioResolvido resolvido;

    /** O aviso de dicionário sem {@code .aff} localizado sai uma vez só por adaptador. */
    private final java.util.concurrent.atomic.AtomicBoolean avisouSemAff =
        new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * O que o adaptador passa ao processo: o alvo do {@code -d} e a codificação do diálogo.
     *
     * @param alvo      caminho completo sem extensão quando o {@code .aff} foi achado (o hunspell
     *                  carrega EXATAMENTE o arquivo cuja codificação foi lida), ou o nome do idioma
     * @param charset   codificação em que o processo lê a entrada e escreve a saída
     * @param nomeNoAff o nome da codificação como o {@code .aff} a declara, repassado no {@code -i}
     * @param achouAff  se a codificação veio do {@code .aff} ou é a suposição UTF-8
     */
    record DicionarioResolvido(String alvo, java.nio.charset.Charset charset, String nomeNoAff,
                               boolean achouAff) {
    }

    public HunspellDicionarioAdapter() {
        this("hunspell", "pt_BR");
    }

    HunspellDicionarioAdapter(String executavel, String idioma) {
        this(executavel, idioma, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: costura para o teste exercitar a REDE do byte ilegível — o caminho de
     * quando o {@code .aff} não é achado e a codificação é suposta. Sem ela, nesta máquina o
     * {@code .aff} é sempre achado e a rede nunca rodaria em teste.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code null} usa {@link #pastasDeBusca()}, a ordem do hunspell.
     */
    HunspellDicionarioAdapter(String executavel, String idioma, java.util.List<java.nio.file.Path> pastas) {
        this.executavel = executavel;
        this.idioma = idioma;
        this.pastasInjetadas = pastas;
    }

    private final java.util.List<java.nio.file.Path> pastasInjetadas;

    /**
     * PROPÓSITO DE NEGÓCIO: pergunta ao hunspell, de uma vez, quais das formas ele não conhece.
     *
     * <p>INVARIANTES DO DOMÍNIO: preserva a grafia recebida; entrada vazia não dispara processo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conjunto vazio e o adaptador passa a se declarar
     * indisponível, para o relatório poder dizer "não verificado".
     */
    @Override
    public Set<String> desconhecidas(Collection<String> palavras) {
        return sugestoes(palavras).keySet();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma consulta devolve, de uma vez, o que é desconhecido E o que o
     * hunspell propõe no lugar.
     *
     * <p>INVARIANTES DO DOMÍNIO: as duas informações vêm da MESMA linha da saída do modo
     * {@code -a} — separá-las em duas chamadas pagaria o arranque do processo duas vezes e
     * abriria a chance de as respostas divergirem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapa vazio e {@link #disponivel()} passa a false.
     */
    @Override
    public java.util.Map<String, Set<String>> sugestoes(Collection<String> palavras) {
        if (palavras == null || palavras.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<String, Set<String>> fora = new java.util.LinkedHashMap<>();
        Set<String> ineditas = new LinkedHashSet<>();
        for (String palavra : palavras) {
            if (palavra == null) {
                continue;
            }
            if (jaConhecidas.contains(palavra)) {
                continue;
            }
            Set<String> lembrada = jaDesconhecidas.get(palavra);
            if (lembrada != null) {
                fora.put(palavra, lembrada);
            } else {
                ineditas.add(palavra);
            }
        }
        if (ineditas.isEmpty()) {
            return fora;
        }
        // EM LOTES. O comentario do TIMEOUT supunha "centenas de formas distintas"; medido no
        // acervo em 26/08/2026 a mediana e 940 por arquivo, e os dois filmes passam de 2.700
        // (`CCA` 2.743, `F91` 2.719). Numa chamada unica eles estouram os 20 s — e o estouro nao
        // custava aquelas palavras, custava TODAS as do arquivo: a passada da tela 3.3 sobre o
        // acervo ficou 15 minutos parada no CCA sem verificar uma palavra sequer.
        //
        // Loteado, um lote lento derruba so o proprio lote, e o resto do arquivo continua sendo
        // verificado: "nao achei nada" e "nao tive como
        // olhar" nao podem sair iguais para o arquivo inteiro.
        java.util.Map<String, Set<String>> novas = new java.util.LinkedHashMap<>();
        java.util.List<String> pendentes = new java.util.ArrayList<>(ineditas);
        for (int inicio = 0; inicio < pendentes.size(); inicio += TAMANHO_DO_LOTE) {
            java.util.List<String> lote =
                pendentes.subList(inicio, Math.min(inicio + TAMANHO_DO_LOTE, pendentes.size()));
            java.util.Map<String, Set<String>> doLote = consultarProcesso(lote);
            novas.putAll(doLote);
            // SO memoriza o lote que respondeu. Guardar "conhecida" com o dicionario fora do ar
            // envenenaria a memoria: a proxima consulta acharia resposta na memoria e devolveria
            // "esta tudo certo" sem nunca ter perguntado — o zero por cegueira que este projeto
            // persegue em todo lugar.
            if (Boolean.TRUE.equals(disponivel)) {
                for (String palavra : lote) {
                    Set<String> achado = doLote.get(palavra);
                    if (achado == null) {
                        jaConhecidas.add(palavra);
                    } else {
                        jaDesconhecidas.put(palavra, achado);
                    }
                }
            }
        }
        fora.putAll(novas);
        return fora;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a consulta que realmente arranca o processo externo.
     *
     * <p>INVARIANTES DO DOMÍNIO: idêntica ao que {@link #sugestoes(Collection)} fazia antes da
     * memória entrar — a memória não mudou uma resposta, só evitou repetir a pergunta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapa vazio e {@link #disponivel()} passa a false.
     */
    private java.util.Map<String, Set<String>> consultarProcesso(Collection<String> palavras) {
        consultasAoProcesso.incrementAndGet();
        DicionarioResolvido dic = resolverDicionario();
        // Palavra que a codificacao do dicionario nao representa nao existe nele: o macron de
        // "opçāo" num dicionario Latin-1. Mandada assim mesmo, o codificador troca a letra por '?',
        // o hunspell ve "opç" e "o", nenhuma linha devolvida se chama "opçāo" — e ela passava
        // por CONHECIDA. Fica desconhecida sem perguntar.
        java.nio.charset.CharsetEncoder codificador = dic.charset().newEncoder();
        java.util.Map<String, Set<String>> irrepresentaveis = new java.util.LinkedHashMap<>();
        Set<String> candidatas = new LinkedHashSet<>();
        for (String palavra : palavras) {
            if (codificador.canEncode(palavra)) {
                candidatas.add(palavra);
            } else {
                irrepresentaveis.put(palavra, Set.of());
            }
        }
        try {
            ProcessBuilder pb = new ProcessBuilder(
                executavel, "-a", "-d", dic.alvo(), "-i", dic.nomeNoAff());
            pb.redirectErrorStream(true);
            Process p = pb.start();

            // A LEITURA VAI PARA OUTRA THREAD, e isto não é elegância: escrever tudo e só depois
            // ler é DEADLOCK. O buffer do pipe no Windows tem alguns KB; quando a resposta do
            // hunspell o enche, ele bloqueia esperando alguém ler, e eu bloqueio esperando
            // escrever. Nenhum dos dois sai, e o waitFor com timeout nem chega a ser chamado —
            // ele está DEPOIS. Com 4.688 formas de um episódio a saída passa de 200 KB, muito
            // além do buffer.
            java.util.Map<String, Set<String>> achados = new java.util.concurrent.ConcurrentHashMap<>();
            java.util.concurrent.atomic.AtomicBoolean ilegivel = new java.util.concurrent.atomic.AtomicBoolean();
            // O cabecalho "@(#) International Ispell..." so sai quando o dicionario CARREGOU. Sem
            // ele, a saida e a mensagem de erro do hunspell — e nenhuma linha "&"/"#" nela.
            java.util.concurrent.atomic.AtomicBoolean carregou = new java.util.concurrent.atomic.AtomicBoolean();
            java.util.concurrent.atomic.AtomicReference<String> primeiraLinha = new java.util.concurrent.atomic.AtomicReference<>();
            Thread leitor = new Thread(() -> {
                try (BufferedReader leitura = new BufferedReader(
                        new InputStreamReader(p.getInputStream(), dic.charset()))) {
                    String linha;
                    while ((linha = leitura.readLine()) != null) {
                        primeiraLinha.compareAndSet(null, linha);
                        if (linha.startsWith("@(#)")) {
                            carregou.set(true);
                        }
                        String palavra = palavraDaLinha(linha);
                        if (palavra != null && palavra.indexOf('�') >= 0) {
                            ilegivel.set(true);
                        }
                        if (palavra != null && candidatas.contains(palavra)) {
                            achados.put(palavra, sugestoesDaLinha(linha));
                        }
                    }
                } catch (Exception ignorado) {
                    // Fim de stream por processo encerrado é desfecho normal aqui.
                }
            }, "hunspell-" + idioma);
            leitor.setDaemon(true);
            leitor.start();

            try (BufferedWriter escrita = new BufferedWriter(
                    new OutputStreamWriter(p.getOutputStream(), dic.charset()))) {
                for (String palavra : candidatas) {
                    // '^' força o modo -a a tratar a linha inteira como uma entrada só.
                    escrita.write("^" + palavra);
                    escrita.newLine();
                }
            }

            // O leitor precisa terminar de drenar ANTES de o resultado ser lido, senão a última
            // parte da resposta se perde e palavras erradas passariam como válidas.
            leitor.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SEGUNDOS));

            if (!p.waitFor(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                log.warn("hunspell não respondeu em {}s; nada foi verificado.", TIMEOUT_SEGUNDOS);
                disponivel = false;
                return java.util.Map.of();
            }
            if (p.exitValue() != 0 || !carregou.get()) {
                // DICIONARIO AUSENTE (medido em 09/10/2026 com "-d xx_YY"): o binario existe, sai
                // com 1 e escreve so "Can't open affix or dictionary files". Antes deste ponto o
                // adaptador se declarava DISPONIVEL e nao acusava palavra nenhuma — todo o idioma
                // passava por conhecido, e numa maquina sem o de_DE toda palavra virava alema.
                if (disponivel == null) {
                    log.warn("Dicionário {} não carregou (saída {}: {}). Nada foi verificado neste idioma.",
                        idioma, p.exitValue(), primeiraLinha.get());
                }
                disponivel = false;
                return java.util.Map.of();
            }
            disponivel = true;
            if (ilegivel.get()) {
                // Rede de segurança para quando a codificação é SUPOSTA (o .aff não foi achado) e
                // está errada: a saída voltou com byte que não decodifica, a palavra foi partida
                // pelo caminho e a linha devolvida não casa com nenhuma candidata. Toda candidata
                // com letra fora do ASCII é suspeita de ter sido partida — desconhecida, nunca
                // conhecida por omissão.
                log.warn("hunspell ({}) respondeu em codificação diferente de {}: palavras com acento "
                    + "deste lote ficam como DESCONHECIDAS, não verificadas.", idioma, dic.charset());
                for (String palavra : candidatas) {
                    if (!achados.containsKey(palavra) && palavra.chars().anyMatch(c -> c > 0x7F)) {
                        achados.put(palavra, Set.of());
                    }
                }
            }
            achados.putAll(irrepresentaveis);
            return achados;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return java.util.Map.of();
        } catch (Exception e) {
            // Só o PRIMEIRO fracasso vira aviso: repetir por episódio encheria o console de ruído
            // sobre um pré-requisito que o operador já sabe que falta.
            if (disponivel == null) {
                log.warn("Dicionário do sistema indisponível ({}). A ortografia NÃO será verificada. "
                        + "Instale com: choco install hunspell.portable", e.getMessage());
            }
            disponivel = false;
            return java.util.Map.of();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: descobre em que codificação o dicionário deste idioma conversa, lendo a
     * linha {@code SET} do próprio {@code .aff}, e passa a apontar o {@code -d} para AQUELE arquivo.
     *
     * <h2>O prejuízo que obrigou a existir, medido em 09/10/2026</h2>
     * O adaptador mandava {@code -i UTF-8} para todo idioma e lia a resposta em UTF-8. O
     * {@code de_DE.aff} desta máquina declara {@code SET ISO8859-1}, e o hunspell 1.7.0 do Windows
     * conversa na codificação do dicionário: {@code Açãoaria} chegava como {@code AÃ§Ã£oaria},
     * saía partida em {@code "A?"}, {@code "?"} e {@code "oaria"}, nenhuma linha devolvida se
     * chamava {@code Açãoaria} — e ela passava por palavra ALEMÃ conhecida. Toda palavra com acento
     * que o português recusava virava {@link VeredictoPalavra#TERMO_ALEMAO} ("preservar"),
     * inclusive a invenção do modelo na letra do Break Blade ({@code "I'd act on all of my
     * feelings" => "Açãoaria em todos os meus sentimentos."}). E o alemão de verdade também
     * quebrava: {@code Straße} saía {@code "Stra?"}. Conversando em Latin-1, as três respostas
     * acertam: {@code Açãoaria} e {@code Resonância} desconhecidas, {@code Straße} e
     * {@code Walküre} conhecidas.
     *
     * <h2>Por que ler o .aff, e não perguntar ao hunspell</h2>
     * O {@code -D} desta versão lista o caminho de busca e não diz qual arquivo carregou, e o
     * {@code -i} não converte nada. A única fonte da codificação é a linha {@code SET} do arquivo
     * — e, achado o arquivo, o {@code -d} recebe o caminho dele, então o dicionário carregado é
     * EXATAMENTE o que foi lido, nunca outro de mesmo nome achado antes no caminho de busca.
     *
     * <p>INVARIANTES DO DOMÍNIO: resolve uma vez por adaptador; procura na ordem do próprio
     * hunspell ({@code .}, {@code DICPATH}, a pasta padrão da plataforma); {@code .aff} sem
     * {@code SET} é ISO8859-1, que é o padrão do hunspell.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code .aff} não achado, ilegível ou com codificação que
     * o Java não conhece cai na suposição UTF-8 (o comportamento anterior), com aviso UMA vez — e a
     * rede do byte ilegível em {@link #consultarProcesso} impede que a suposição errada aprove
     * palavra partida.
     */
    private DicionarioResolvido resolverDicionario() {
        DicionarioResolvido atual = resolvido;
        if (atual != null) {
            return atual;
        }
        java.util.Optional<java.nio.file.Path> aff = localizarAff(idioma,
            pastasInjetadas != null ? pastasInjetadas : pastasDeBusca());
        DicionarioResolvido novo;
        if (aff.isPresent()) {
            String nome = codificacaoDoAff(aff.get());
            java.nio.charset.Charset cs = charsetJava(nome);
            String arquivo = aff.get().toString();
            String alvo = arquivo.substring(0, arquivo.length() - ".aff".length());
            novo = cs == null
                ? new DicionarioResolvido(alvo, StandardCharsets.UTF_8, "UTF-8", false)
                : new DicionarioResolvido(alvo, cs, nome, true);
        } else {
            novo = new DicionarioResolvido(idioma, StandardCharsets.UTF_8, "UTF-8", false);
        }
        if (!novo.achouAff() && avisouSemAff.compareAndSet(false, true)) {
            log.warn("Dicionário {}: .aff não localizado ou codificação desconhecida — suposta UTF-8. "
                + "Palavra com acento que voltar ilegível fica DESCONHECIDA.", idioma);
        }
        resolvido = novo;
        return novo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as pastas onde o hunspell procura dicionário, na ordem dele — a
     * medida em 09/10/2026 com {@code hunspell -D}: diretório corrente, {@code DICPATH}, e a
     * pasta padrão da plataforma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; variável ausente só encurta a lista.
     */
    static java.util.List<java.nio.file.Path> pastasDeBusca() {
        java.util.List<java.nio.file.Path> pastas = new java.util.ArrayList<>();
        pastas.add(java.nio.file.Path.of("."));
        String dicpath = System.getenv("DICPATH");
        if (dicpath != null) {
            for (String p : dicpath.split(java.io.File.pathSeparator)) {
                if (!p.isBlank()) {
                    pastas.add(java.nio.file.Path.of(p.strip()));
                }
            }
        }
        if (java.io.File.separatorChar == '\\') {
            pastas.add(java.nio.file.Path.of("C:\\Hunspell"));
        } else {
            pastas.add(java.nio.file.Path.of("/usr/share/hunspell"));
            pastas.add(java.nio.file.Path.of("/usr/share/myspell"));
            pastas.add(java.nio.file.Path.of("/usr/share/myspell/dicts"));
        }
        return pastas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o primeiro {@code <idioma>.aff} que existe nas pastas, na ordem dada.
     * Idioma que já é caminho (tem separador) é usado como está.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: vazio quando nenhum existe; nunca lança.
     */
    static java.util.Optional<java.nio.file.Path> localizarAff(String idioma,
                                                                java.util.List<java.nio.file.Path> pastas) {
        if (idioma == null || idioma.isBlank()) {
            return java.util.Optional.empty();
        }
        try {
            if (idioma.contains("/") || idioma.contains("\\")) {
                java.nio.file.Path direto = java.nio.file.Path.of(idioma + ".aff");
                return java.nio.file.Files.isRegularFile(direto)
                    ? java.util.Optional.of(direto.toAbsolutePath())
                    : java.util.Optional.empty();
            }
            for (java.nio.file.Path pasta : pastas) {
                java.nio.file.Path aff = pasta.resolve(idioma + ".aff");
                if (java.nio.file.Files.isRegularFile(aff)) {
                    return java.util.Optional.of(aff.toAbsolutePath());
                }
            }
        } catch (RuntimeException e) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome da codificação que o {@code .aff} declara na linha {@code SET}.
     *
     * <p>INVARIANTES DO DOMÍNIO: lê em ISO-8859-1, que decodifica qualquer byte — a linha
     * {@code SET} é ASCII em toda codificação que o hunspell aceita. Sem {@code SET}, o padrão do
     * hunspell: {@code ISO8859-1}. A marca de ordem de bytes do UTF-8 no início do arquivo é
     * descartada antes de procurar: o {@code pt_BR.aff} desta máquina abre com ela, colada no
     * {@code SET UTF-8} da linha 1 — sem o descarte a linha não casava, o português era lido como
     * Latin-1 e {@code fatidico} perdia a sugestão {@code fatídico} (a suíte pegou, 09/10/2026).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ilegível devolve {@code null}.
     */
    static String codificacaoDoAff(java.nio.file.Path aff) {
        try (BufferedReader leitura = java.nio.file.Files.newBufferedReader(aff, StandardCharsets.ISO_8859_1)) {
            String linha;
            boolean primeira = true;
            while ((linha = leitura.readLine()) != null) {
                if (primeira && linha.startsWith("ï»¿")) {
                    linha = linha.substring(3);
                }
                primeira = false;
                String limpa = linha.strip();
                if (limpa.startsWith("SET ") || limpa.startsWith("SET\t")) {
                    String nome = limpa.substring(4).strip();
                    return nome.isEmpty() ? "ISO8859-1" : nome.split("\\s+")[0];
                }
            }
            return "ISO8859-1";
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz o nome que o hunspell usa ({@code ISO8859-1},
     * {@code microsoft-cp1251}) para o {@link java.nio.charset.Charset} do Java.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome nulo ou desconhecido devolve {@code null} — quem
     * chama cai na suposição declarada, nunca numa codificação inventada.
     */
    static java.nio.charset.Charset charsetJava(String nomeNoAff) {
        if (nomeNoAff == null || nomeNoAff.isBlank()) {
            return null;
        }
        String nome = nomeNoAff.strip();
        java.util.List<String> tentativas = java.util.List.of(
            nome,
            nome.replaceFirst("(?i)^ISO8859-", "ISO-8859-"),
            nome.replaceFirst("(?i)^microsoft-cp", "windows-"));
        for (String t : tentativas) {
            try {
                return java.nio.charset.Charset.forName(t);
            } catch (RuntimeException ignorado) {
                // Tenta a próxima grafia.
            }
        }
        return null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: extrai as formas que o hunspell propõe no lugar da desconhecida.
     *
     * <p>INVARIANTES DO DOMÍNIO: o modo {@code -a} devolve
     * {@code & palavra N offset: sug1, sug2} para desconhecida COM sugestão e {@code # palavra
     * offset} para sem sugestão. A ordem do verificador é preservada — quem consome usa isso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem {@code ':'} devolve conjunto vazio.
     */
    private static Set<String> sugestoesDaLinha(String linha) {
        int dois = linha.indexOf(':');
        if (dois < 0 || dois + 1 >= linha.length()) {
            return Set.of();
        }
        Set<String> s = new LinkedHashSet<>();
        for (String sug : linha.substring(dois + 1).split(",")) {
            String limpa = sug.trim();
            if (!limpa.isEmpty()) {
                s.add(limpa);
            }
        }
        return s;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: extrai a forma desconhecida de uma linha do modo {@code -a}.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code &} traz palavra, contagem, offset e sugestões;
     * {@code #} traz palavra e offset. Qualquer outro prefixo é aceite ou ruído.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha malformada devolve {@code null} — e isso é
     * DESCARTE CONSCIENTE de linha que não casa o contrato, não de linha que não entendi.
     */
    private static String palavraDaLinha(String linha) {
        if (linha == null || linha.length() < 3) {
            return null;
        }
        char tipo = linha.charAt(0);
        if (tipo != '&' && tipo != '#') {
            return null;
        }
        String[] partes = linha.substring(2).split(" ");
        return partes.length > 0 && !partes[0].isBlank() ? partes[0] : null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o verificador respondeu ao menos uma vez nesta execução.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code null} (nunca chamado) conta como INDISPONÍVEL — quem
     * pergunta antes de usar recebe a resposta conservadora, e "não verificado" jamais é
     * apresentado como "verificado e limpo".
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code false}.
     */
    @Override
    public boolean disponivel() {
        return Boolean.TRUE.equals(disponivel);
    }

    @Override
    public String descricao() {
        return "hunspell (" + idioma + ")";
    }
}




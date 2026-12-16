package org.traducao.projeto.revisaoLore.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.traducao.projeto.cachetraducao.domain.CacheDocumento;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.lore.LoreDeTeste;
import org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto;
import org.traducao.projeto.lore.domain.ProvedorPromptRevisaoLore;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.qualidadeTraducao.application.EnforcadorTermosLore;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.revisaoLore.domain.RespostaRevisorLore;
import org.traducao.projeto.revisaoLore.domain.EntradaAuditoriaRevisaoLore;
import org.traducao.projeto.revisaoLore.domain.ResultadoRevisaoLore;
import org.traducao.projeto.revisaoLore.domain.StatusRevisaoLoreLlm;
import org.traducao.projeto.revisaoLore.domain.ports.RevisorLoreLlmPort;
import org.traducao.projeto.revisaoLore.infrastructure.RevisaoLoreAuditoriaCache;
import org.traducao.projeto.revisaoLore.infrastructure.RevisaoLoreLogPersistencia;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: a Revisão de Lore de verdade sobre uma pasta de teste, com o que ela imprime, o que
 * grava e o que registra ao alcance das provas.
 *
 * <p>INVARIANTES DO DOMÍNIO: a lore da obra é a de produção, mais as trocas que o caso pedir; só o modelo e o
 * destino da auditoria são de mentira. Cópias e relatórios vão para dentro da pasta do teste, e a base anterior
 * volta no {@link #close}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: erro de leitura ou escrita sai como {@link IOException} e reprova.
 */
final class CenaDaRevisaoDeLore implements AutoCloseable {

    private static final String CABECALHO = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize
        Style: Default,Arial,20

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    final List<String> pedidosAoModelo = new ArrayList<>();
    final List<EntradaAuditoriaRevisaoLore> auditoria = new ArrayList<>();
    StatusRevisaoLoreLlm modelo = new StatusRevisaoLoreLlm(true, true, "modelo de mentira");
    Optional<String> respostaDoModelo = Optional.empty();
    RespostaRevisorLore.Falta faltaDoModelo = RespostaRevisorLore.Falta.SEM_RESPOSTA;
    ResultadoRevisaoLore resultado;
    String tela = "";
    private final Path raiz;
    private final String obra;
    private final ProvedorPromptRevisaoLore lore;
    private final List<EntradaCache> cache = new ArrayList<>();
    private final String baseAnterior;

    /**
     * PROPÓSITO DE NEGÓCIO: prepara a obra, com as trocas do caso somadas às da tabela dela.
     * <p>INVARIANTES DO DOMÍNIO: a base anterior é guardada antes da troca.
     * <p>COMPORTAMENTO EM CASO DE FALHA: obra que não existe reprova.
     */
    CenaDaRevisaoDeLore(Path raiz, String obra, Map<String, String> trocasDoCaso) {
        this.raiz = raiz;
        this.obra = obra;
        this.lore = comTrocas(LoreDeTeste.revisao(obra), trocasDoCaso);
        this.baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.resolve("kronos").toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a obra de produção com algumas trocas a mais na tabela.
     * <p>INVARIANTES DO DOMÍNIO: nomes, equivalências e prompt são os da obra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem trocas a mais, a tabela é a da obra; não lança.
     */
    private static ProvedorPromptRevisaoLore comTrocas(ProvedorPromptRevisaoLore real, Map<String, String> trocas) {
        Map<String, String> tabela = new LinkedHashMap<>(real.correcoesTerminologia());
        tabela.putAll(trocas);
        return new ProvedorPromptRevisaoLore() {
            /** {@inheritDoc} */
            @Override
            public String getId() {
                return real.getId();
            }

            /** {@inheritDoc} */
            @Override
            public String getNomeExibicao() {
                return real.getNomeExibicao();
            }

            /** {@inheritDoc} */
            @Override
            public String obterPromptSistema() {
                return real.obterPromptSistema();
            }

            /** {@inheritDoc} */
            @Override
            public Set<String> termosProtegidos() {
                return real.termosProtegidos();
            }

            /** {@inheritDoc} */
            @Override
            public Map<String, List<String>> equivalenciasAceitas() {
                return real.equivalenciasAceitas();
            }

            /** {@inheritDoc} A tabela da obra e as trocas do caso. */
            @Override
            public Map<String, String> correcoesTerminologia() {
                return tabela;
            }
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe no cache da obra uma fala que a pessoa revisou.
     * <p>INVARIANTES DO DOMÍNIO: a marca é a que a pessoa escreve à mão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só guarda; a gravação acontece em {@link #revisar}.
     */
    CenaDaRevisaoDeLore comFalaRevisada(String ingles, String portugues) {
        cache.add(new EntradaCache(cache.size(), "Default", ingles, portugues, "en", "pt-br", "REVISAO_HUMANA", null));
        return this;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe no cache da obra uma fala que ninguém revisou.
     * <p>INVARIANTES DO DOMÍNIO: sem marca e sem assinatura do programa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só guarda; a gravação acontece em {@link #revisar}.
     */
    CenaDaRevisaoDeLore comFalaSemRevisao(String ingles, String portugues) {
        cache.add(new EntradaCache(cache.size(), "Default", ingles, portugues, "en", "pt-br", null, null));
        return this;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a revisão numa legenda com estas falas e devolve as falas relidas do disco.
     * <p>INVARIANTES DO DOMÍNIO: inglês e português alternados, na ordem da legenda; a tela fica guardada mesmo
     * quando a revisão é recusada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: recusa da revisão e erro de disco propagam.
     */
    List<String> revisar(String... inglesEportugues) throws IOException {
        StringBuilder en = new StringBuilder(CABECALHO);
        StringBuilder pt = new StringBuilder(CABECALHO);
        for (int i = 0; i < inglesEportugues.length; i += 2) {
            String fala = "Dialogue: 0,0:00:%02d.00,0:00:%02d.00,Default,,0,0,0,,".formatted(i, i + 1);
            en.append(fala).append(inglesEportugues[i]).append('\n');
            pt.append(fala).append(inglesEportugues[i + 1]).append('\n');
        }
        Path pastaEn = Files.createDirectories(raiz.resolve("en"));
        Path pastaPt = Files.createDirectories(raiz.resolve("pt"));
        Files.writeString(pastaEn.resolve("ep.ass"), en);
        Files.writeString(pastaPt.resolve("ep_PT-BR.ass"), pt);
        gravarCache();
        PrintStream anterior = System.out;
        ByteArrayOutputStream capturada = new ByteArrayOutputStream();
        System.setOut(new PrintStream(capturada, true, StandardCharsets.UTF_8));
        try {
            resultado = useCase().executar(pastaEn, pastaPt, obra, true);
        } finally {
            System.setOut(anterior);
            tela = capturada.toString(StandardCharsets.UTF_8);
        }
        return new LeitorLegendaAss().ler(pastaPt.resolve("ep_PT-BR.ass")).eventos().stream()
            .map(EventoLegenda::texto).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha da tela que traz o trecho dado.
     * <p>INVARIANTES DO DOMÍNIO: a primeira, sem as cores do console.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma linha reprova com a tela inteira.
     */
    String linha(String trecho) {
        return tela.lines().map(linha -> linha.replaceAll("\u001B\\[[0-9;]*m", "")).filter(l -> l.contains(trecho))
            .findFirst().orElseThrow(() -> new AssertionError("nenhuma linha com \"" + trecho + "\" em:\n" + tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os desfechos que a auditoria guardou, na ordem das falas.
     * <p>INVARIANTES DO DOMÍNIO: só leitura.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    List<String> desfechos() {
        return auditoria.stream().map(EntradaAuditoriaRevisaoLore::resultado).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a pasta base que estava valendo antes do teste.
     * <p>INVARIANTES DO DOMÍNIO: sem base anterior, a propriedade some.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @Override
    public void close() {
        if (baseAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava o cache da obra na pasta de cache do teste.
     * <p>INVARIANTES DO DOMÍNIO: sem falas guardadas, nenhum arquivo é criado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private void gravarCache() throws IOException {
        if (cache.isEmpty()) {
            return;
        }
        Path arquivo = raiz.resolve("cache/obra/ep.cache.json");
        Files.createDirectories(arquivo.getParent());
        new ObjectMapper().writeValue(arquivo.toFile(), new CacheDocumento(
            new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, obra, "hash", "modelo", "en", "pt-br"), cache));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a Revisão de Lore montada com as peças de produção.
     * <p>INVARIANTES DO DOMÍNIO: só o modelo, a auditoria e as pastas são do teste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: peça obrigatória ausente estoura na montagem.
     */
    private RevisarLoreUseCase useCase() {
        MascaradorTags mascarador = new MascaradorTags();
        ProtecaoLegendaAssService protecao = new ProtecaoLegendaAssService();
        AlcanceRevisaoLore alcance = new AlcanceRevisaoLore(new PoliticaEstiloMusical(List.of("Song JP")),
            new DetectorEfeitoKaraokeService(), protecao, mascarador);
        RevisaoLoreAuditoriaCache guardaAuditoria = new RevisaoLoreAuditoriaCache(new ObjectMapper()) {
            /** {@inheritDoc} Guarda em memória. */
            @Override
            public synchronized void registrar(EntradaAuditoriaRevisaoLore entrada) {
                auditoria.add(entrada);
            }
        };
        return new RevisarLoreUseCase(new LeitorLegendaAss(), new EscritorLegendaAss(), mascarador,
            new DetectorTermosLoreService(), new ValidadorTraducaoService(LoreAtivaFake.vazia()), modelo(),
            new GerenciadorPromptRevisaoLore(List.of(lore)), new TelemetriaService(), new RevisaoLoreLogPersistencia(),
            guardaAuditoria, alcance, protecao, new CorretorLoreDeterministico(new EnforcadorTermosLore()),
            new GerenciadorContexto(List.of(LoreDeTeste.obra(obra))), new ValidadorCompatibilidadeObraContexto(),
            new LeitorRevisadasDaObra(new CacheManutencaoService(new ObjectMapper()),
                raiz.resolve("cache").toString()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o modelo de mentira, que guarda cada pedido e responde o que o caso mandou.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma chamada de rede.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem resposta programada, devolve vazio, como o modelo que não responde.
     */
    private RevisorLoreLlmPort modelo() {
        return new RevisorLoreLlmPort() {
            /** {@inheritDoc} */
            @Override
            public StatusRevisaoLoreLlm verificarDisponibilidade() {
                return modelo;
            }

            /** {@inheritDoc} */
            @Override
            public RespostaRevisorLore revisar(String prompt, String original, String traducao, List<String> problemas) {
                pedidosAoModelo.add(original);
                return respostaDoModelo.map(RespostaRevisorLore::de).orElse(RespostaRevisorLore.sem(faltaDoModelo));
            }
        };
    }
}

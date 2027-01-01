# 🧬 Esqueleto do Projeto

[← Catracas & Fronteiras](catracas-e-fronteiras.md) | [Arquitetura →](arquitetura.md)

---

## O que esta página é

A árvore **completa** do código: todo pacote, toda pasta e o nome de **todas as classes**.

> **Ela é gerada do disco, nunca digitada.** A catraca
> `CatracaEsqueletoDoProjetoAtualizadoTest` é o gerador **e** a guarda: se alguém criar,
> apagar, mover ou renomear uma classe sem regravar esta página, o build reprova apontando
> a primeira linha divergente. Documento que descreve estrutura envelhece em silêncio —
> nada quebra quando ele mente, e por isso ele precisa de teste, não de confiança.

Para regravar depois de mexer no código:

```shell
gradlew test --tests "*CatracaEsqueletoDoProjetoAtualizadoTest*" -Dkronos.esqueleto.regravar=true
```

| | quantidade |
|---|---:|
| pacotes de topo | **31** |
| fatias funcionais | **24** |
| peers | **5** |
| infra transversal | **2** |
| classes em `src/main` | **790** |
| classes em `src/test` | **714** |

---

## Mapa de um olhar

```mermaid
graph TB
    G0["<b>Preparação</b><br/>analisadorMidia (21)<br/>legendasExtracao (30)<br/>legendasOcr (64)<br/>trocaTipoLegenda (33)<br/>faixaUnica (30)<br/>auditorConteudoLegendas (25)"]:::fatia
    G1["<b>Tradução</b><br/>traducao (97)<br/>traducaoCorrige (30)<br/>raspagemCorrecao (11)<br/>correcaoLegendas (15)"]:::fatia
    G2["<b>Qualidade</b><br/>raspagemRevisao (66)<br/>revisaoLore (26)<br/>revisaoConcordancia (9)"]:::fatia
    G3["<b>Karaokê</b><br/>traducaoKaraoke (38)<br/>novoKaraoke (11)"]:::fatia
    G4["<b>Finalização</b><br/>remuxer (22)<br/>renomearArquivos (9)"]:::fatia
    G5["<b>Sistema</b><br/>telemetria (34)<br/>mapaProjeto (6)<br/>apiDadosAnime (11)<br/>mcp (1)<br/>sistema (3)<br/>vitrine (5)"]:::fatia
    PEERS["<b>🧱 peers</b><br/><i>importáveis por qualquer fatia</i><br/>cachetraducao (10)<br/>legenda (24)<br/>llm (6)<br/>lore (24)<br/>qualidadeTraducao (21)"]:::peer
    BASE["<b>⚙️ infra transversal</b><br/>config (2)<br/>core (46)"]:::base
    G0 --> PEERS
    G1 --> PEERS
    G2 --> PEERS
    G3 --> PEERS
    G4 --> PEERS
    G5 --> PEERS
    PEERS --> BASE
    classDef fatia fill:#312e81,stroke:#818CF8,color:#F9FAFB
    classDef peer fill:#14532d,stroke:#4ADE80,color:#F9FAFB
    classDef base fill:#1e293b,stroke:#6B7280,color:#F9FAFB
```

---

## Fatias funcionais

Uma etapa do pipeline cada. **Fatia não importa fatia** — quem prova são os
`Fronteira*ArchTest` ([Catracas & Fronteiras](catracas-e-fronteiras.md)).

### Preparação

#### `analisadorMidia` — 21 classes

```text
analisadorMidia/
├── application/
│   ├── AnalisarMidiaUseCase.java
│   ├── BarraProgressoAnalise.java
│   ├── ClassificadorLegendaService.java
│   ├── LocalizadorVideosService.java
│   ├── RelatorioMidiaTextoFormatter.java
│   └── TelemetriaMidiaMapper.java
├── domain/
│   ├── exceptions/
│   │   └── AnaliseStreamException.java
│   ├── AnalisadorException.java
│   ├── AnexoInfo.java
│   ├── AudioInfo.java
│   ├── AuditoriaResultado.java
│   ├── CapituloInfo.java
│   ├── ContainerInfo.java
│   ├── FalhaAnalise.java
│   ├── LegendaInfo.java
│   ├── ResultadoAnaliseLote.java
│   └── VideoInfo.java
├── infrastructure/
│   └── adapters/
│       └── FfprobeAdapter.java
└── presentation/
    ├── ui/
    │   └── ConsoleAnalisadorLogger.java
    ├── web/
    │   └── AnaliseMidiaController.java
    └── AnalisadorMidiaCLI.java
```

#### `legendasExtracao` — 30 classes

```text
legendasExtracao/
├── application/
│   ├── strategy/
│   │   ├── ExtratorAssStrategy.java
│   │   ├── ExtratorPgsStrategy.java
│   │   ├── ExtratorSrtStrategy.java
│   │   ├── ExtratorStrategy.java
│   │   ├── ExtratorVobSubStrategy.java
│   │   └── FaixaDeLetreiro.java
│   ├── ConferenciaDeFalas.java
│   ├── ExtrairLegendaUseCase.java
│   ├── ParVobSub.java
│   ├── TextoDaFaixa.java
│   └── ValidadorSaidaExtracao.java
├── domain/
│   ├── exceptions/
│   │   ├── ExtracaoTimeoutException.java
│   │   └── FormatoLegendaInvalidoException.java
│   ├── ports/
│   │   └── ExtratorVideoPort.java
│   ├── ExtratorException.java
│   ├── FaixaLegenda.java
│   ├── FormatoLegenda.java
│   ├── ItemExtracao.java
│   ├── RelatorioExtracao.java
│   └── StatusExtracao.java
├── infrastructure/
│   ├── adapters/
│   │   ├── FfmpegAdapter.java
│   │   └── MkvToolNixAdapter.java
│   └── config/
│       ├── ExtracaoBeansConfig.java
│       └── ExtratorProperties.java
└── presentation/
    ├── ui/
    │   ├── ConsoleExtratorLogger.java
    │   ├── FechamentoExtracaoRenderer.java
    │   └── TabelaExtracaoRenderer.java
    ├── web/
    │   ├── ExtracaoLegendaController.java
    │   └── ExtracaoRequest.java
    └── ExtratorCLI.java
```

#### `legendasOcr` — 64 classes

```text
legendasOcr/
├── application/
│   ├── ArquivosDaPasta.java
│   ├── ConferenteDeTexto.java
│   ├── ConversorDeLegendaEmImagem.java
│   ├── ConverterPastaUseCase.java
│   ├── DecisoesDaRevisao.java
│   ├── ExaminarPastaUseCase.java
│   ├── ImagensDasFalas.java
│   ├── LegendaEscrita.java
│   ├── LeitorDeTexto.java
│   ├── LeitorEmLotes.java
│   ├── LeituraDeImagens.java
│   ├── MontadorDeAss.java
│   ├── ObraEscolhida.java
│   ├── RevisarLegendaUseCase.java
│   ├── SaidaDaLegenda.java
│   └── UmaGravacaoPorVez.java
├── domain/
│   ├── ports/
│   │   ├── CorrecoesPort.java
│   │   ├── DesenhoEmPngPort.java
│   │   ├── DicionarioInglesPort.java
│   │   ├── GravadorLegendaPort.java
│   │   ├── LeitorImagemLegendaPort.java
│   │   ├── MotorOcrPort.java
│   │   ├── NomesDaObraPort.java
│   │   └── TelemetriaOcrPort.java
│   ├── AvisosDeLeitura.java
│   ├── BitmapCinza.java
│   ├── CausaFalha.java
│   ├── ConferenciaDeTinta.java
│   ├── Conserto.java
│   ├── ConsertosSeguros.java
│   ├── ConversaoOcrException.java
│   ├── Correcao.java
│   ├── DicionarioIndisponivelException.java
│   ├── Duvida.java
│   ├── EspacosFalsos.java
│   ├── ExecucaoOcr.java
│   ├── FormasDeLeitura.java
│   ├── ImagemLegenda.java
│   ├── LegendaMudouException.java
│   ├── LeituraImagemException.java
│   ├── MotorOcrException.java
│   ├── Palavras.java
│   ├── ProblemaImagem.java
│   ├── ResumoDaRodada.java
│   ├── RevisaoDaLegenda.java
│   ├── TempoDaLegenda.java
│   ├── TextoConferido.java
│   ├── TextoLido.java
│   ├── TipoImagem.java
│   └── Vocabulario.java
├── infrastructure/
│   ├── pgs/
│   │   ├── DecodificadorPgs.java
│   │   └── LeitorPgs.java
│   ├── vobsub/
│   │   ├── DecodificadorVobSub.java
│   │   └── LeitorVobSub.java
│   ├── windows/
│   │   └── OcrWindows.java
│   ├── AssinaturaDaLegenda.java
│   ├── CorrecoesEmJson.java
│   ├── DesenhoEmPng.java
│   ├── DicionarioInglesHunspell.java
│   ├── GravadorAss.java
│   ├── NomesDaObraLore.java
│   └── TelemetriaOcrAdapter.java
└── presentation/
    ├── ui/
    │   └── FechamentoOcrRenderer.java
    └── web/
        └── LegendasOcrController.java
```

#### `trocaTipoLegenda` — 33 classes

```text
trocaTipoLegenda/
├── application/
│   ├── AchatadorEstilosDecorativosService.java
│   ├── AchatarEstilosUseCase.java
│   ├── AuditoriaFontesService.java
│   ├── ContagemDeEstilos.java
│   ├── CorDaFonteService.java
│   ├── CorDaFonteUseCase.java
│   ├── LegendasDaPasta.java
│   ├── TabelaDeEstilos.java
│   └── TrocaTipoLegendaUseCase.java
├── domain/
│   ├── exceptions/
│   │   └── TrocaTipoLegendaException.java
│   ├── ports/
│   │   ├── ArmazenamentoBackupPort.java
│   │   ├── AuditoriaTrocaFontePort.java
│   │   ├── ClassificadorCamadaMusicalPort.java
│   │   ├── ConsoleTrocaPort.java
│   │   ├── LegendaIoPort.java
│   │   └── TelemetriaTrocaPort.java
│   ├── AuditoriaFonteInfo.java
│   ├── AuditoriaLegendaResultado.java
│   ├── ClassificacaoCamadas.java
│   ├── CorDaFonte.java
│   ├── EntradaAuditoriaTrocaFonte.java
│   ├── EstiloEncontrado.java
│   ├── ResultadoExameEstilos.java
│   ├── ResultadoGeralAuditoria.java
│   └── ResultadoTrocaFonte.java
├── infrastructure/
│   ├── ArmazenamentoBackupKronosAdapter.java
│   ├── ClassificadorCamadaMusicalLegendaAdapter.java
│   ├── CodificacaoDaLegenda.java
│   ├── ConsoleTrocaAnsiAdapter.java
│   ├── LegendaIoAssAdapter.java
│   ├── TelemetriaTrocaAdapter.java
│   └── TrocaTipoLegendaAuditoriaCache.java
└── presentation/
    └── TrocaTipoLegendaController.java
```

#### `faixaUnica` — 30 classes

```text
faixaUnica/
├── application/
│   ├── ConferenciaDaFaixa.java
│   ├── EscritaDaFaixa.java
│   ├── GerarFaixaUnicaUseCase.java
│   ├── LugarNaTela.java
│   ├── MontadorDeTempos.java
│   ├── PalavrasDeLigacao.java
│   ├── SeletorDeFalas.java
│   ├── TempoCoberto.java
│   └── TextoDaFala.java
├── domain/
│   ├── exceptions/
│   │   └── FaixaUnicaException.java
│   ├── ports/
│   │   ├── ConsoleFaixaPort.java
│   │   ├── FonteDaLegendaPort.java
│   │   ├── IdiomaDaFrasePort.java
│   │   ├── SaidaDaFaixaPort.java
│   │   └── TelemetriaFaixaPort.java
│   ├── EstadoDaFaixa.java
│   ├── FalaNoTempo.java
│   ├── FatiaDaFaixa.java
│   ├── IdiomaDaFrase.java
│   ├── MotivoDescarte.java
│   ├── PapelDaFala.java
│   ├── RelatorioDaFaixa.java
│   ├── ResultadoDaFaixa.java
│   └── Selecao.java
├── infrastructure/
│   ├── ConsoleFaixaAnsiAdapter.java
│   ├── FonteDaLegendaAdapter.java
│   ├── IdiomaDaFraseAdapter.java
│   ├── SaidaDaFaixaAdapter.java
│   └── TelemetriaFaixaAdapter.java
└── presentation/
    └── FaixaUnicaController.java
```

#### `auditorConteudoLegendas` — 25 classes

```text
auditorConteudoLegendas/
├── application/
│   ├── regras/
│   │   ├── arquivounico/
│   │   │   ├── RegraEfeitoComTextoLongo.java
│   │   │   ├── RegraEventoDialogoVazio.java
│   │   │   ├── RegraQuebrasLinhaExcessivas.java
│   │   │   ├── RegraSobreposicaoTempo.java
│   │   │   ├── RegraTagOverrideNaoFechada.java
│   │   │   └── RegraTimestampInvalido.java
│   │   ├── RegraAlucinacaoQuebraLinha.java
│   │   ├── RegraDanoKaraoke.java
│   │   ├── RegraEfeitoVazado.java
│   │   ├── RegraIntegridadePareamento.java
│   │   ├── RegraMetadadosAss.java
│   │   └── RegraSincroniaEstilos.java
│   ├── AuditorConteudoUseCase.java
│   ├── TelemetriaAuditoriaService.java
│   └── ValidadorParsingLegenda.java
├── domain/
│   ├── AnomaliaConteudo.java
│   ├── AuditoriaConteudoRelatorioJson.java
│   ├── AuditoriaException.java
│   ├── ModoAuditoria.java
│   ├── RegraAuditoriaArquivoUnico.java
│   ├── RegraAuditoriaConteudo.java
│   ├── RelatorioAuditoriaConteudo.java
│   └── TempoEventoUtil.java
├── infrastructure/
│   └── AuditoriaConteudoPersistencia.java
└── presentation/
    └── AuditorConteudoController.java
```

### Tradução

#### `traducao` — 97 classes

```text
traducao/
├── application/
│   ├── AvaliadorTraducaoCache.java
│   ├── ClassificadorPendenciaTelemetria.java
│   ├── ConferenciaDoCacheDaObra.java
│   ├── ContextoCongeladoDaExecucao.java
│   ├── DescarteItalicoUltimoRecurso.java
│   ├── DesfechoDasFalas.java
│   ├── DetectorCorrenteFrasePartida.java
│   ├── DetectorIdiomaFonteService.java
│   ├── EnforcadorGlossarioFala.java
│   ├── EntradasDeAntes.java
│   ├── FalaDeLocutores.java
│   ├── FalhaMaisGrave.java
│   ├── GerarLegendaDoCacheUseCase.java
│   ├── GuardaContextoObraTraducao.java
│   ├── GuardaCorrenteTraduzida.java
│   ├── MesclaDeTresVias.java
│   ├── MontadorTelemetriaTraducao.java
│   ├── NormalizadorAspasService.java
│   ├── NormalizadorCartaoDataService.java
│   ├── PoliticaBackupTraducao.java
│   ├── ProcessarArquivoUseCase.java
│   ├── ProcessarEpisodioUseCase.java
│   ├── PublicadorLegendaMescla.java
│   ├── RecuperarPendenciaFallbackService.java
│   ├── ResolvedorCacheTraducao.java
│   ├── ResolvedorSaidaLegenda.java
│   ├── RestauradorFalaIdenticaSemItalico.java
│   ├── RevisoesDoCache.java
│   ├── SaidaNaLegenda.java
│   ├── SeletorEventosTraduziveis.java
│   ├── SimplificadorItalicoRedundante.java
│   ├── TradutorLotesService.java
│   └── ValoresPorVez.java
├── domain/
│   ├── exceptions/
│   │   ├── DivergenciaLinhasException.java
│   │   ├── EntradaJaTraduzidaException.java
│   │   ├── LegendaDeOcrIncompletaException.java
│   │   ├── MarcadorCorrompidoException.java
│   │   ├── ObraDivergenteDoContextoException.java
│   │   ├── RequisicaoRecusadaPeloLlmException.java
│   │   ├── RespostaLlmTruncadaException.java
│   │   ├── RespostaLlmVaziaException.java
│   │   ├── TraducaoParcialException.java
│   │   └── TradutorException.java
│   ├── fallback/
│   │   ├── ProvedorFallback.java
│   │   ├── ResultadoFallback.java
│   │   ├── ResultadoRecuperacao.java
│   │   └── StatusFallback.java
│   ├── ports/
│   │   ├── FalasOriginaisPort.java
│   │   ├── FallbackTraducaoMaquinaPort.java
│   │   └── TelemetriaTraducaoPort.java
│   ├── AvaliacaoDoFreio.java
│   ├── CategoriaConteudo.java
│   ├── CausaRaizPendencia.java
│   ├── EtapaPendencia.java
│   ├── FalaNaoTraduzida.java
│   ├── FalaPendente.java
│   ├── FalhaPendente.java
│   ├── FreioDaRodada.java
│   ├── NormalizadorNomeEpisodio.java
│   ├── ResultadoTraducaoArquivo.java
│   ├── ResumoPendencia.java
│   ├── SaneadorEnfaseDegenerada.java
│   ├── StatusArquivoTraducao.java
│   ├── StatusLoteTraducao.java
│   ├── TelemetriaTraducao.java
│   └── TelemetriaTraducaoDocumento.java
├── infrastructure/
│   ├── adapters/
│   │   ├── FalasOriginaisNoDisco.java
│   │   ├── GoogleFallbackAdapter.java
│   │   ├── LlmClientAdapter.java
│   │   └── LoreAtivaContextoAdapter.java
│   ├── config/
│   │   ├── FallbackOnlineProperties.java
│   │   ├── LlmProperties.java
│   │   ├── RestClientConfig.java
│   │   └── TradutorProperties.java
│   ├── dtos/
│   │   └── RecordsLlm.java
│   ├── telemetria/
│   │   └── TelemetriaTraducaoAdapter.java
│   └── AvisoSonoroSistema.java
└── presentation/
    ├── bootstrap/
    │   └── TraducaoStartup.java
    ├── ui/
    │   ├── ConsoleUILogger.java
    │   ├── PastasExecucao.java
    │   ├── RelatorioLoteRenderer.java
    │   └── TabelaTraducaoRenderer.java
    ├── web/
    │   ├── BrowserLauncher.java
    │   ├── CatalogoObras.java
    │   ├── ConsoleRedirector.java
    │   ├── ContextoResponse.java
    │   ├── DialogoArquivoController.java
    │   ├── DocumentacaoController.java
    │   ├── LegendaDoCacheController.java
    │   ├── LlmStatusResponse.java
    │   ├── LogStreamResource.java
    │   ├── PipelineController.java
    │   ├── RodadaPausada.java
    │   ├── RodadasPausadas.java
    │   └── TraducaoController.java
    ├── MensagemTraducaoParcial.java
    └── TradutorCLI.java
```

#### `traducaoCorrige` — 30 classes

```text
traducaoCorrige/
├── application/
│   ├── ClassificadorEntradaCacheService.java
│   ├── ContextoManutencaoCacheService.java
│   ├── GuardarFalasDaPessoaUseCase.java
│   ├── LimparCacheUseCase.java
│   ├── ListaDeRevisoes.java
│   ├── ListarFalasSemTraducaoUseCase.java
│   ├── ReforcarTerminologiaCacheUseCase.java
│   └── RegistrarRevisoesNoCacheUseCase.java
├── domain/
│   ├── exceptions/
│   │   └── CorretorCacheException.java
│   ├── ports/
│   │   ├── AuditoriaCorrecaoCachePort.java
│   │   ├── SituacaoDoEpisodioPort.java
│   │   └── TelemetriaCorrecaoPort.java
│   ├── ContagemDeAutoria.java
│   ├── ContextoDoCache.java
│   ├── EntradaAuditoriaCorrecaoCache.java
│   ├── FalaEmTrechos.java
│   ├── FalaEscrita.java
│   ├── FalasGuardadas.java
│   ├── FalasSemTraducao.java
│   ├── ModoReforcoTerminologia.java
│   ├── ResultadoManutencaoCache.java
│   └── ResultadoReforcoTerminologia.java
├── infrastructure/
│   ├── config/
│   │   └── CorrecaoCacheProperties.java
│   ├── CorrecaoCacheAuditoria.java
│   ├── SituacaoDoEpisodioNoDisco.java
│   └── TelemetriaCorrecaoAdapter.java
├── presentation/
│   └── web/
│       ├── CorrecaoCacheController.java
│       └── FalasSemTraducaoController.java
├── CorretorCacheCLI.java
└── RegistrarRevisoesCLI.java
```

#### `raspagemCorrecao` — 11 classes

```text
raspagemCorrecao/
├── application/
│   ├── CorrigirComGoogleUseCase.java
│   └── ProtetorTermosLoreService.java
├── domain/
│   ├── exceptions/
│   │   └── RaspagemCorrecaoException.java
│   ├── ports/
│   │   ├── RecuperacaoExternaPort.java
│   │   └── TelemetriaRaspagemCorrecaoPort.java
│   ├── ResultadoRaspagem.java
│   └── StatusRaspagem.java
├── infrastructure/
│   ├── GoogleTranslateScraper.java
│   └── TelemetriaRaspagemCorrecaoAdapter.java
├── presentation/
│   └── web/
│       └── CorrecaoRaspagemController.java
└── CorretorRaspagemCLI.java
```

#### `correcaoLegendas` — 15 classes

```text
correcaoLegendas/
├── application/
│   ├── CorretorTraducaoLlmService.java
│   ├── CorrigirLegendasUseCase.java
│   ├── MarcacaoDaFala.java
│   ├── PareadorDeLegendas.java
│   ├── PlacarDaCorrecao.java
│   └── SanitizadorTagsService.java
├── domain/
│   ├── ports/
│   │   ├── RelatorioCorrecaoLegendasPort.java
│   │   └── TelemetriaCorrecaoLegendasPort.java
│   ├── CorrecaoLegendasRelatorioJson.java
│   ├── LogEventoCorrecaoLegendas.java
│   ├── ResultadoCorrecaoLegendas.java
│   └── ResumoOperacaoCorrecaoLegendas.java
├── infrastructure/
│   ├── CorrecaoLegendasLogPersistencia.java
│   └── TelemetriaCorrecaoLegendasAdapter.java
└── presentation/
    └── CorrecaoLegendasController.java
```

### Qualidade

#### `raspagemRevisao` — 66 classes

```text
raspagemRevisao/
├── application/
│   ├── concordancia/
│   │   ├── DetectorAgressividadeIntroduzida.java
│   │   ├── DetectorConcordanciaNominal.java
│   │   ├── DetectorParentescoInvertido.java
│   │   ├── LexicoGenero.java
│   │   └── RegraDeRevisao.java
│   ├── ApresentacaoDoCache.java
│   ├── ApresentacaoFalaSuspeita.java
│   ├── ArquivosForaDoAlcance.java
│   ├── AtivadorContextoRevisao.java
│   ├── AuditorProblemasLegendaService.java
│   ├── CadeiaCorrecaoFala.java
│   ├── ComparadorComAPublicacao.java
│   ├── ConferenteCacheDaLegenda.java
│   ├── CorretorDeterministicoConcordanciaService.java
│   ├── DetectorConcordanciaService.java
│   ├── DetectorRetraducaoEmMassaService.java
│   ├── FalasDoCache.java
│   ├── FiltroAuditoriaLinha.java
│   ├── GuardaCorrecaoSegura.java
│   ├── LeitorCacheReferenciaService.java
│   ├── MemoriaCorrecaoArquivo.java
│   ├── ParesPorTempo.java
│   ├── PersistenciaLegendaRevisada.java
│   ├── PortaoEntradaDoCache.java
│   ├── PreparadorFalaRevisao.java
│   ├── PreparadorReferenciaRevisao.java
│   ├── ProvedorCorrecaoFala.java
│   ├── RelatorioRevisaoService.java
│   ├── ResolvedorArtefatosRevisao.java
│   ├── ResultadoRevisaoLegendas.java
│   ├── ResumoAlteracaoPorEstilo.java
│   ├── RevisarCacheUseCase.java
│   ├── RevisarLegendasUseCase.java
│   ├── RevisorPtOnlyService.java
│   ├── RevisorPtOnlyUseCase.java
│   ├── SessaoRevisaoArquivo.java
│   ├── SincronizacaoPreviaRevisao.java
│   ├── SincronizadorLegendaCacheService.java
│   ├── TotaisLoteRevisao.java
│   └── TriagemFalaSuspeita.java
├── domain/
│   ├── exceptions/
│   │   └── RaspagemRevisaoException.java
│   ├── ports/
│   │   ├── RecuperacaoExternaRevisaoPort.java
│   │   └── TelemetriaRevisaoPort.java
│   ├── CacheDoEpisodio.java
│   ├── ConferenciaCacheLegenda.java
│   ├── ContextoRevisao.java
│   ├── DecisaoFala.java
│   ├── DetalheRevisao.java
│   ├── DiagnosticoRetraducao.java
│   ├── FalaComparada.java
│   ├── FrescorCache.java
│   ├── ModoReferenciaRevisao.java
│   ├── ModoRevisaoLegendas.java
│   ├── PoliticaRetraducao.java
│   ├── PreparacaoReferencia.java
│   ├── PublicacaoAnterior.java
│   ├── ReferenciaCacheSegura.java
│   ├── ResultadoDeteccaoConcordancia.java
│   ├── ResultadoRecuperacaoExterna.java
│   └── StatusRecuperacaoExterna.java
├── infrastructure/
│   ├── GoogleRecuperacaoExternaAdapter.java
│   └── TelemetriaRevisaoAdapter.java
├── presentation/
│   └── web/
│       ├── RevisaoCacheController.java
│       └── RevisaoLegendasController.java
├── RevisorLegendasCLI.java
└── RevisorRaspagemCLI.java
```

#### `revisaoLore` — 26 classes

```text
revisaoLore/
├── application/
│   ├── AlcanceRevisaoLore.java
│   ├── CorretorLoreDeterministico.java
│   ├── DetectorTermosLoreService.java
│   ├── GerenciadorPromptRevisaoLore.java
│   ├── LeitorRevisadasDaObra.java
│   ├── LoreDaObraRevisada.java
│   ├── RevisarLoreUseCase.java
│   └── ValidadorCandidatoLoreService.java
├── domain/
│   ├── exceptions/
│   │   └── RevisaoLoreException.java
│   ├── ports/
│   │   └── RevisorLoreLlmPort.java
│   ├── EntradaAuditoriaRevisaoLore.java
│   ├── LogEventoRevisaoLore.java
│   ├── RespostaRevisorLore.java
│   ├── ResultadoDeteccaoLore.java
│   ├── ResultadoRevisaoLore.java
│   ├── RevisaoLoreRelatorioJson.java
│   ├── StatusRevisaoLore.java
│   └── StatusRevisaoLoreLlm.java
├── infrastructure/
│   ├── adapters/
│   │   ├── NormalizadorRespostaRevisaoLore.java
│   │   └── RevisorLoreLlmAdapter.java
│   ├── config/
│   │   └── RevisaoLoreLlmProperties.java
│   ├── dtos/
│   │   └── RevisaoLoreLlmDtos.java
│   ├── http/
│   │   └── RevisaoLoreHttpClient.java
│   ├── RevisaoLoreAuditoriaCache.java
│   └── RevisaoLoreLogPersistencia.java
└── presentation/
    └── RevisaoLoreController.java
```

#### `revisaoConcordancia` — 9 classes

```text
revisaoConcordancia/
├── application/
│   ├── CorretorAcentoDeDicionarioNaFalaService.java
│   ├── CorretorAcentoPorPadraoService.java
│   ├── CorretorAcentoQueColideComVerboService.java
│   ├── CorretorCaractereForaDoPortuguesService.java
│   ├── CorretorConcordanciaGeneroService.java
│   └── RevisarConcordanciaUseCase.java
├── domain/
│   ├── ContagemCorretor.java
│   └── ResultadoConcordancia.java
└── presentation/
    └── RevisaoConcordanciaController.java
```

### Karaokê

#### `traducaoKaraoke` — 38 classes

```text
traducaoKaraoke/
├── application/
│   ├── CacheDoArquivo.java
│   ├── ClassificadorLetraKaraokeService.java
│   ├── LetrasDoCache.java
│   ├── LetrasPorTexto.java
│   ├── LetrasRevisadas.java
│   ├── LinhaVestida.java
│   ├── LocalizadorDoVideoDeOrigem.java
│   ├── MontadorEventoFinal.java
│   ├── PalavrasForaDoDicionario.java
│   ├── PlanoDeClassificacao.java
│   ├── RegistroDaExecucao.java
│   ├── TipografiaDaLetraPortuguesa.java
│   ├── TradutorDeLetraKaraoke.java
│   ├── TraduzirKaraokeUseCase.java
│   └── VersosBilingues.java
├── domain/
│   ├── ports/
│   │   └── FontesEmbutidasPort.java
│   ├── AcentosLetraKaraoke.java
│   ├── ClasseLinhaKaraoke.java
│   ├── CoberturaDeFontes.java
│   ├── DesfechoKaraoke.java
│   ├── EstiloAss.java
│   ├── FalhaArquivoKaraoke.java
│   ├── FontesDoVideo.java
│   ├── GradienteKaraoke.java
│   ├── ResultadoTraducaoKaraoke.java
│   ├── ServidorLlmIndisponivelException.java
│   ├── SinaisDeKaraoke.java
│   ├── StatusExecucaoKaraoke.java
│   ├── TagsNoMeioDaLetra.java
│   ├── TelemetriaKaraoke.java
│   ├── TraducaoKaraokeException.java
│   └── VersosDaLetra.java
├── infrastructure/
│   ├── FontesEmbutidasMkvAdapter.java
│   ├── ImportadorManifestoKaraoke.java
│   ├── TelemetriaKaraokeDataset.java
│   └── TraducaoKaraokePersistencia.java
└── presentation/
    ├── TraducaoKaraokeController.java
    └── TraducaoKaraokeRequest.java
```

#### `novoKaraoke` — 11 classes

```text
novoKaraoke/
├── application/
│   └── ConversorKaraokeUseCase.java
├── domain/
│   ├── ports/
│   │   └── TelemetriaKaraokePort.java
│   ├── EventoAss.java
│   ├── LinhaSimplesKaraoke.java
│   ├── MedicaoEstiloKaraoke.java
│   ├── NovoKaraokeException.java
│   └── ResultadoConversaoKaraoke.java
├── infrastructure/
│   ├── NovoKaraokePersistencia.java
│   └── TelemetriaKaraokeAdapter.java
└── presentation/
    ├── NovoKaraokeController.java
    └── NovoKaraokeRequest.java
```

### Finalização

#### `remuxer` — 22 classes

```text
remuxer/
├── application/
│   ├── AcrescentarFaixaUnicaUseCase.java
│   ├── LocalizadorDaFaixaUnica.java
│   ├── MapeadorMidiaService.java
│   └── RemuxarLoteUseCase.java
├── domain/
│   ├── ports/
│   │   └── TelemetriaRemuxPort.java
│   ├── FaixaUnicaPendenteException.java
│   ├── LegendaComFonteVietnamitaException.java
│   ├── MkvToolNixNaoEncontradoException.java
│   ├── PastaDeLegendaDoRemux.java
│   ├── PlanoRemux.java
│   ├── RelatorioRemux.java
│   ├── RemuxTarefa.java
│   ├── RemuxerException.java
│   ├── RetratoDoMkv.java
│   └── SaidaRemuxJaExisteException.java
├── infrastructure/
│   ├── adapters/
│   │   └── MkvmergeAdapter.java
│   ├── config/
│   │   └── RemuxerProperties.java
│   └── TelemetriaRemuxAdapter.java
└── presentation/
    ├── ui/
    │   └── ConsoleRemuxerLogger.java
    ├── web/
    │   ├── RemuxRequest.java
    │   └── RemuxerController.java
    └── RemuxerCLI.java
```

#### `renomearArquivos` — 9 classes

```text
renomearArquivos/
├── application/
│   ├── ConfirmacaoDaRenomeacao.java
│   ├── EpisodioNoNome.java
│   ├── NumeroSoltoDisputado.java
│   ├── OperacaoRenomeacaoEmAndamentoException.java
│   └── RenomeadorUseCase.java
├── domain/
│   ├── OperacaoRenomeacao.java
│   └── ResultadoRenomeacao.java
└── presentation/
    └── web/
        ├── RenomearArquivosController.java
        └── RenomearArquivosRequest.java
```

### Sistema

#### `telemetria` — 34 classes

```text
telemetria/
├── infrastructure/
│   ├── redislocal/
│   │   ├── AcessoRedisLocal.java
│   │   ├── EstadoRedisLocal.java
│   │   └── LigadorRedisLocal.java
│   └── RedisFluxoTelemetriaAdapter.java
├── presentation/
│   └── web/
│       ├── FluxoTelemetriaController.java
│       ├── TelemetriaController.java
│       └── TelemetriaStreamResource.java
├── AcervoDeOperacoes.java
├── AmbienteExecucaoDataset.java
├── AmbienteExecucaoDatasetService.java
├── CamposOcrDataset.java
├── ConsolidadorTelemetriaPorFatia.java
├── FatiaTelemetria.java
├── FluxoTelemetriaPort.java
├── GuardaDatasetPublico.java
├── IdentificadorPublico.java
├── LimpezaDatasetPublico.java
├── LlmTelemetria.java
├── MidiaTelemetria.java
├── NomeDeArquivoTecnico.java
├── OperacaoHistorico.java
├── OperacaoTelemetria.java
├── PendenciaTelemetria.java
├── PendenciasTelemetriaResumo.java
├── RevisaoLoreTelemetriaResumo.java
├── SanitizadorTelemetria.java
├── StatusFluxoTelemetria.java
├── TelemetriaDatasetCsv.java
├── TelemetriaDatasetProperties.java
├── TelemetriaDatasetService.java
├── TelemetriaResumo.java
├── TelemetriaService.java
├── TelemetriaTraducaoLeitura.java
└── TipoAviso.java
```

#### `mapaProjeto` — 6 classes

```text
mapaProjeto/
├── application/
│   ├── GeradorMapaProjetoUseCase.java
│   └── MapeadorDiretorioUseCase.java
├── domain/
│   └── exceptions/
│       └── MapaProjetoException.java
└── presentation/
    ├── web/
    │   ├── MapaController.java
    │   └── MapaResponse.java
    └── MapaProjetoCLI.java
```

#### `apiDadosAnime` — 11 classes

```text
apiDadosAnime/
├── application/
│   └── ObterMetadataAnimeUseCase.java
├── domain/
│   ├── exceptions/
│   │   ├── AnimeNaoEncontradoException.java
│   │   └── ApiDadosAnimeException.java
│   └── model/
│       ├── AnimeMetadata.java
│       └── CapaDaObra.java
├── infrastructure/
│   ├── adapters/
│   │   ├── AniListApiClientAdapter.java
│   │   ├── JikanApiClientAdapter.java
│   │   └── TmdbApiClientAdapter.java
│   └── config/
│       ├── ApiDadosAnimeHttpProperties.java
│       └── CatalogoCapaPorObra.java
└── presentation/
    └── web/
        └── AnimeMetadataController.java
```

#### `mcp` — 1 classes

```text
mcp/
└── KronosMcpTools.java
```

#### `sistema` — 3 classes

```text
sistema/
├── application/
│   └── EncerrarAplicacaoUseCase.java
└── presentation/
    ├── web/
    │   └── PaginasDeErroNavegador.java
    └── SistemaController.java
```

#### `vitrine` — 5 classes

```text
vitrine/
├── application/
│   ├── IndexacaoVitrine.java
│   └── PoliticaVitrine.java
├── infrastructure/
│   └── DadosDemonstracao.java
└── presentation/
    ├── bootstrap/
    │   └── ConferenciaArranqueVitrine.java
    └── web/
        └── GuardaVitrine.java
```

### Sem grupo declarado no menu

#### `novels` — 60 classes

```text
novels/
├── application/
│   ├── AndamentoDaTraducaoUseCase.java
│   ├── EstanteUseCase.java
│   ├── ExaminarLivroUseCase.java
│   ├── ImportarObraUseCase.java
│   ├── RodadaDeNovel.java
│   └── TraduzirNovelUseCase.java
├── domain/
│   ├── ports/
│   │   ├── AcervoPort.java
│   │   ├── ConferenciaPort.java
│   │   ├── GrafiasOficiaisPort.java
│   │   ├── LeitorDeLivroPort.java
│   │   └── TradutorPort.java
│   ├── traducao/
│   │   ├── Acabamento.java
│   │   ├── Avaliacao.java
│   │   ├── AvaliadorDeTraducao.java
│   │   ├── Base.java
│   │   ├── CapituloEmTraducao.java
│   │   ├── EstadoDoParagrafo.java
│   │   ├── MotivoDaPendencia.java
│   │   ├── NumerosDoIngles.java
│   │   ├── NumerosDoTexto.java
│   │   ├── ParagrafoTraduzido.java
│   │   ├── PromptDeNovel.java
│   │   ├── RespostaEmLinhas.java
│   │   ├── SentidoDoIngles.java
│   │   ├── Suspeita.java
│   │   ├── TermosDoTexto.java
│   │   ├── TextoIngles.java
│   │   ├── TextoJapones.java
│   │   └── TraducaoDoCapitulo.java
│   ├── AcervoMudouException.java
│   ├── Amostra.java
│   ├── Capitulo.java
│   ├── DivisaoCapitulo.java
│   ├── DivisorDeCapitulos.java
│   ├── Estante.java
│   ├── GeneroPessoa.java
│   ├── Glossario.java
│   ├── IdiomaDeOrigem.java
│   ├── JaTraduzindoException.java
│   ├── Leitura.java
│   ├── LivroLido.java
│   ├── NomeDePasta.java
│   ├── NovelException.java
│   ├── Obra.java
│   ├── Paragrafo.java
│   ├── Termo.java
│   └── TipoTermo.java
├── infrastructure/
│   ├── epub/
│   │   ├── LeitorEpub.java
│   │   ├── TextoDaPagina.java
│   │   ├── XmlSeguro.java
│   │   └── ZipDoLivro.java
│   ├── modelo/
│   │   ├── ConferenciaDasLegendas.java
│   │   └── TradutorLocal.java
│   ├── txt/
│   │   └── LeitorTxt.java
│   ├── AcervoEmJson.java
│   ├── GrafiasOficiaisLore.java
│   └── LeitorDeLivro.java
└── presentation/
    └── web/
        ├── NovelsController.java
        ├── RespostaDeNovel.java
        └── TraducaoDeNovelController.java
```

---

## Peers — importáveis por qualquer fatia

Superfície pública **congelada por tipo exato**: cada peer tem o próprio
`Fronteira<Peer>ArchTest`, e um tipo novo cruzando a fronteira reprova o build.

#### `cachetraducao` — 10 classes

```text
cachetraducao/
├── domain/
│   ├── AutoriaDaFala.java
│   ├── CacheDocumento.java
│   ├── EntradaCache.java
│   ├── FalasRevisadas.java
│   └── ProvenienciaCache.java
└── infrastructure/
    ├── CacheManutencaoService.java
    ├── CacheTraducaoService.java
    ├── GravacaoSeguraCache.java
    ├── RegistrosDaPublicacao.java
    └── TextosDoRegistro.java
```

#### `legenda` — 24 classes

```text
legenda/
├── application/
│   ├── DetectorEfeitoKaraokeService.java
│   ├── LetraTraduzidaService.java
│   ├── ProtecaoCamadasMusicaisService.java
│   └── VersoBilingue.java
├── domain/
│   ├── ArquivoLegendaException.java
│   ├── CarimboCabecalhoLegenda.java
│   ├── DocumentoLegenda.java
│   ├── EventoLegenda.java
│   ├── ExcecaoLegenda.java
│   ├── FaixaUnicaPtBr.java
│   ├── ImpressaoDasFalas.java
│   ├── JanelaDoEvento.java
│   ├── LegendaDeOcrPendente.java
│   ├── PadraoEstiloMusical.java
│   ├── PareamentoCamadasMusicais.java
│   ├── PoliticaEstiloMusical.java
│   └── SemLegendaEmPortuguesException.java
└── infrastructure/
    ├── config/
    │   └── PoliticaEstiloMusicalProducer.java
    ├── CopiaDaLegenda.java
    ├── EscritorLegendaAss.java
    ├── EscritorLegendaSrt.java
    ├── LegendaDoVideo.java
    ├── LeitorLegendaAss.java
    └── LeitorLegendaSrt.java
```

#### `llm` — 6 classes

```text
llm/
└── domain/
    ├── FalhaDaFala.java
    ├── LlmPort.java
    ├── Lote.java
    ├── MotivoDaRecusa.java
    ├── StatusLlm.java
    └── TraducaoLote.java
```

#### `lore` — 24 classes

```text
lore/
├── application/
│   └── ValidadorCompatibilidadeObraContexto.java
├── domain/
│   ├── ContextoNaoEncontradoException.java
│   ├── ContextoPrompt.java
│   ├── ExcecaoContexto.java
│   ├── IdentidadeObra.java
│   ├── PromptRevisaoLore.java
│   ├── ProvedorContexto.java
│   ├── ProvedorPromptRevisaoLore.java
│   ├── RegrasConcordanciaPtBr.java
│   ├── SnapshotContexto.java
│   └── VeredictoObraContexto.java
├── infrastructure/
│   ├── config/
│   │   └── ContextoBeansConfig.java
│   ├── CatalogoLoreSqlite.java
│   └── GerenciadorContexto.java
├── macross/
│   ├── ContextoMacross7Filmes.java
│   ├── ContextoMacrossDeltaFilmes.java
│   ├── ContextoMacrossFrontierFilmes.java
│   ├── CorrecoesTerminologiaMacross.java
│   └── CorrecoesTerminologiaMacrossDelta.java
└── revisao/
    ├── ContextoRevisaoLoreMacross7Filmes.java
    ├── ContextoRevisaoLoreMacrossDeltaFilmes.java
    ├── ContextoRevisaoLoreMacrossFrontierFilmes.java
    ├── CorrecoesTerminologiaMacrossDeltaRevisao.java
    └── CorrecoesTerminologiaMacrossRevisao.java
```

#### `qualidadeTraducao` — 21 classes

```text
qualidadeTraducao/
├── application/
│   ├── nomeProprio/
│   │   ├── DetectorNomeProprioTraduzido.java
│   │   ├── ExtratorCandidatosNomeProprio.java
│   │   ├── PalavraInglesaQueENome.java
│   │   ├── PalavrasIntocaveisDaFala.java
│   │   └── VeredictoNomeProprio.java
│   ├── CorretorHomografoComOriginal.java
│   ├── DetectorTraducaoIdenticaService.java
│   ├── EnforcadorTermosLore.java
│   ├── IsoladorQuebraDialogo.java
│   ├── MascaradorTags.java
│   ├── NormalizadorAcentosComuns.java
│   ├── ProtecaoLegendaAssService.java
│   ├── RemovedorItalico.java
│   ├── ReparadorMarcadoresLlm.java
│   ├── ValidadorTraducaoService.java
│   └── VerificadorIdentificadorNumerico.java
└── domain/
    ├── AlucinacaoDetectadaException.java
    ├── ExcecaoQualidadeTraducao.java
    ├── LoreAtivaPort.java
    ├── MarcadorPerdidoException.java
    └── MotivoReprovacao.java
```

---

## Infra transversal

`core` é proibido, por regra permanente, de depender de qualquer fatia funcional.

#### `config` — 2 classes

```text
config/
├── AppConfig.java
└── ModoExecucaoStartup.java
```

#### `core` — 46 classes

```text
core/
├── exception/
│   ├── web/
│   │   └── BasePipelineExceptionMapper.java
│   └── BasePipelineException.java
├── execucao/
│   ├── ExecucaoCli.java
│   ├── FilaExecucaoPipeline.java
│   ├── IdentidadeDaExecucao.java
│   ├── RodadaAtual.java
│   ├── VersaoDoPrograma.java
│   └── VersaoNoBoot.java
├── infrastructure/
│   └── http/
│       └── JsonHttpClient.java
├── io/
│   ├── ArquivosDaPasta.java
│   ├── DiretorioBaseKronos.java
│   ├── FaxinaLogExecucao.java
│   ├── FaxinaLogNoBoot.java
│   ├── GuardaCaminhoEntrada.java
│   ├── GuardaRaizNavegacao.java
│   ├── IntegridadeVideo.java
│   ├── MotivoDaFalha.java
│   └── NavegacaoProperties.java
├── presentation/
│   ├── ui/
│   │   ├── AnsiCores.java
│   │   └── ConsoleEntrada.java
│   └── web/
│       ├── LogStreamService.java
│       ├── NavegadorPastasController.java
│       ├── OperacaoRequest.java
│       ├── PipelineWebSupport.java
│       └── RespostaPadrao.java
├── texto/
│   ├── dicionarioOrtografia/
│   │   ├── ClassificadorQuatroIdiomas.java
│   │   ├── CorretorAcentoPorDicionario.java
│   │   ├── CorretorOrtograficoLegenda.java
│   │   ├── DicionarioOrtograficoPort.java
│   │   ├── HunspellDicionarioAdapter.java
│   │   ├── IdiomaDaLetra.java
│   │   └── VeredictoPalavra.java
│   ├── gramatica/
│   │   ├── AchadoGramatical.java
│   │   ├── LanguageToolRevisorAdapter.java
│   │   └── RevisorGramaticalPort.java
│   ├── FonteVietnamitaLegada.java
│   ├── FronteiraTermoAss.java
│   ├── SoTextoVisivel.java
│   ├── TextoEmUmaLinha.java
│   ├── TextoSemTags.java
│   └── TokenDeControleLlm.java
├── util/
│   ├── ArquivoAtomicoUtil.java
│   ├── DuracaoUtil.java
│   └── ProcessoExternoUtil.java
└── vitrine/
    ├── ModoVitrine.java
    └── OperacaoBloqueadaNaVitrineException.java
```

---

## Testes — 714 classes

O teste pesa quase tanto quanto o código. As `Catraca*` e `Fronteira*` moram aqui.

#### `(raiz do pacote)` — 4 classes

```text
(raiz do pacote)/
├── ApiControllerTest.java
├── ApiEndpointsTest.java
├── SseConsoleDinamicoTest.java
└── WebInterfaceTest.java
```

#### `analisadorMidia` — 9 classes

```text
analisadorMidia/
├── application/
│   ├── AnalisarMidiaClassificacaoTest.java
│   ├── AnalisarMidiaLoteTest.java
│   ├── AnalisarMidiaTelemetriaTest.java
│   ├── LocalizadorVideosServiceTest.java
│   └── TelemetriaMidiaMapperTest.java
├── domain/
│   └── ResultadoAnaliseLoteSerializacaoTest.java
├── infrastructure/
│   └── adapters/
│       └── FfprobeAdapterTest.java
└── presentation/
    ├── web/
    │   └── AnaliseMidiaControllerBannerTest.java
    └── AnalisadorMidiaCLITest.java
```

#### `apiDadosAnime` — 6 classes

```text
apiDadosAnime/
├── application/
│   ├── ConferenciaCapaPorObraTest.java
│   ├── GuardaIdentidadeMetadataTest.java
│   └── ObterMetadataAnimeUseCaseTest.java
└── infrastructure/
    ├── adapters/
    │   └── AniListApiClientAdapterTest.java
    └── config/
        ├── ApiDadosAnimeHttpPropertiesIT.java
        └── CatalogoCapaPorObraTest.java
```

#### `arquitetura` — 38 classes

```text
arquitetura/
├── CatracaAcervoDeNovelsForaDoGitTest.java
├── CatracaAreasDoMenuTest.java
├── CatracaAvisoSonoroNasTelasLongasTest.java
├── CatracaBannerNomeiaOAlvoTest.java
├── CatracaBordaAssincronaConfereCaminhoTest.java
├── CatracaBotoesDesligadosNaRevisaoTest.java
├── CatracaCartaoDoAlvoTemDonoUnicoTest.java
├── CatracaCoberturaFatiaTelemetriaTest.java
├── CatracaConsoleOrfaoNaUiTest.java
├── CatracaContainerPreparadoTest.java
├── CatracaEscritaDeFalaVetaMusicaConcordanciaTest.java
├── CatracaEscritaDeFalaVetaMusicaLoreTest.java
├── CatracaEscritaDeFalaVetaMusicaTest.java
├── CatracaEsqueletoDoProjetoAtualizadoTest.java
├── CatracaFerramentaDeAcervoVetaMusicaTest.java
├── CatracaFerramentaDeMedicaoTest.java
├── CatracaFichaDaOperacaoTest.java
├── CatracaFonteSemByteNuloTest.java
├── CatracaFronteiraQuebraAssTest.java
├── CatracaHarnessDeMedicaoTest.java
├── CatracaI18nAutomaticaTest.java
├── CatracaMenuPadronizadoTest.java
├── CatracaOrdemDocumentacaoTest.java
├── CatracaPadraoMusicalTemDonoUnicoTest.java
├── CatracaPaginaDeDocumentacaoAbreTest.java
├── CatracaPaginasDeErroTest.java
├── CatracaRegraDuplicadaEntreFatiasTest.java
├── CatracaResponsividadeTest.java
├── CatracaSeletorDeObraLigadoTest.java
├── CatracaSeletorDeObraRegistradoTest.java
├── CatracaSuiteSemDriveWindowsTest.java
├── CatracaTelaDestrutivaNasceEmDryRunTest.java
├── CatracaTemaDeCoresTest.java
├── CatracaTokenDeControleEmTodaPortaLlmTest.java
├── ContextoInvalidoC2CaracterizacaoTest.java
├── ContratoJsonRecordsE1Test.java
├── FronteiraCorretorCacheArchTest.java
└── FronteiraEntreFatiasArchTest.java
```

#### `auditorConteudoLegendas` — 8 classes

```text
auditorConteudoLegendas/
├── application/
│   ├── regras/
│   │   ├── RegraAlucinacaoQuebraLinhaTest.java
│   │   ├── RegraDanoKaraokeTest.java
│   │   ├── RegraEfeitoVazadoTest.java
│   │   ├── RegraMetadadosAssTest.java
│   │   └── RegraSincroniaEstilosTest.java
│   ├── AuditorConteudoIntegridadeTest.java
│   └── AuditorConteudoUseCaseTest.java
└── support/
    └── AssAuditoriaFixtures.java
```

#### `auditoria` — 11 classes

```text
auditoria/
├── GoldSetLeituraHumanaIT.java
├── MedicaoAcentuacaoFaltanteIT.java
├── MedicaoAdverbioEntreVerboEParticipioIT.java
├── MedicaoCegueiraQuebraLinhaIT.java
├── MedicaoGeneroImplicitoIT.java
├── MedicaoGeneroTrocadoIT.java
├── MedicaoNegacaoPerdidaIT.java
├── MedicaoPerguntaQueViraAfirmacaoIT.java
├── MedicaoUnicornMistralXAyaIT.java
├── MedicaoZetaMistralXAyaIT.java
└── OndeOAchatamentoValeriaIT.java
```

#### `cachetraducao` — 20 classes

```text
cachetraducao/
├── arquitetura/
│   └── FronteiraCacheTraducaoArchTest.java
├── domain/
│   ├── AutoriaDaFalaTest.java
│   ├── FalasRevisadasTest.java
│   └── ProvenienciaCacheTest.java
└── infrastructure/
    ├── CacheEmVolumeSemData.java
    ├── CacheLegadoPreservaCorrompidoTest.java
    ├── CacheManutencaoServiceTest.java
    ├── CacheQueMudouNoMeioTest.java
    ├── CacheQueNaoAbreTest.java
    ├── CacheTraducaoServiceTest.java
    ├── CarimboDaAutoriaTest.java
    ├── CompatibilidadeCacheJsonLegadoTest.java
    ├── GravacaoSeguraCacheTest.java
    ├── GravacaoSoDaAutoriaTest.java
    ├── InstrucaoDoConflito.java
    ├── ManutencaoCacheEscopoPorObraTest.java
    ├── RegistrosDaPublicacaoTest.java
    ├── RevisaoNoCacheTest.java
    ├── TextosDoRegistroTest.java
    └── TraducaoDaPessoaNoCacheTest.java
```

#### `config` — 1 classes

```text
config/
└── ModoExecucaoDispatcherTest.java
```

#### `core` — 49 classes

```text
core/
├── exception/
│   └── BasePipelineExceptionTest.java
├── execucao/
│   ├── FilaExecucaoPipelineTest.java
│   └── RodadaAtualTest.java
├── io/
│   ├── ArquivosDaPastaTest.java
│   ├── DiretorioBaseKronosTest.java
│   ├── FaxinaLogExecucaoTest.java
│   ├── GuardaCaminhoEntradaTest.java
│   ├── GuardaRaizNavegacaoTest.java
│   ├── GuardaSaidaComoEntradaTest.java
│   ├── IntegridadeVideoTest.java
│   ├── MotivoDaFalhaTest.java
│   ├── PastaNegada.java
│   └── VideosDeTeste.java
├── presentation/
│   └── ui/
│       └── ConsoleEntradaCaracterizacaoTest.java
├── texto/
│   ├── dicionarioOrtografia/
│   │   ├── AcentoSoNoTextoVisivelTest.java
│   │   ├── AquecimentoDoDicionarioTest.java
│   │   ├── ClassificadorQuatroIdiomasTest.java
│   │   ├── ConsultaQueFalhaNoMeioTest.java
│   │   ├── CorretorNoKaraokePreservaTest.java
│   │   ├── CorretorOrtograficoDeTeste.java
│   │   ├── CorretorOrtograficoLegendaMemoriaTest.java
│   │   ├── CorretorPropriedadesTest.java
│   │   ├── DicionarioDeIdiomas.java
│   │   ├── DicionarioNaoAcentuaTermoDeLoreTest.java
│   │   ├── EspanholVazadoTest.java
│   │   ├── FrancesNaoEhNomeProprioTest.java
│   │   ├── HunspellDicionarioAdapterTest.java
│   │   ├── IdiomaDaLetraTest.java
│   │   ├── MedicaoReparoDeDiacriticoIT.java
│   │   ├── MedicaoSugestaoParaPalavraQuebradaIT.java
│   │   ├── PalavraDeTresLetrasTest.java
│   │   ├── PalavrasDeSeparaQuebraAssTest.java
│   │   ├── PortaoDeIdiomaEcandidataUnicaTest.java
│   │   ├── ReparoDeTerminacaoAoTest.java
│   │   ├── RomajiRotulaMasNaoIsentaTest.java
│   │   └── SoPortuguesEInglesTest.java
│   ├── gramatica/
│   │   ├── LanguageToolRevisorAdapterTest.java
│   │   └── RevisorGramaticalMudo.java
│   ├── FonteVietnamitaLegadaTest.java
│   ├── FronteiraTermoAssTest.java
│   ├── SaidaCapturada.java
│   ├── SoTextoVisivelTest.java
│   ├── TextoEmUmaLinhaTest.java
│   ├── TextoSemTagsTest.java
│   └── TokenDeControleLlmTest.java
├── util/
│   ├── ArquivoAtomicoUtilTest.java
│   ├── DrenagemTimeoutNaoViraSaidaVaziaTest.java
│   └── ProcessoExternoUtilTest.java
└── vitrine/
    └── ModoVitrineCamada2Test.java
```

#### `correcaoLegendas` — 8 classes

```text
correcaoLegendas/
├── application/
│   ├── CenaDaCorrecao.java
│   ├── CopiaAntesDeGravarTest.java
│   ├── CorrigirLegendasUseCaseTest.java
│   ├── LetraTraduzidaNaCorrecaoTest.java
│   ├── MarcacaoNaCorrecaoTest.java
│   ├── ParesDaCorrecaoTest.java
│   └── ResumoDaCorrecaoTest.java
└── presentation/
    └── CaminhoDaTelaNaCorrecaoTest.java
```

#### `faixaUnica` — 9 classes

```text
faixaUnica/
├── application/
│   ├── ConferenciaDaFaixaTest.java
│   ├── GerarFaixaUnicaUseCaseTest.java
│   ├── MontadorDeTemposTest.java
│   └── SeletorDeFalasTest.java
├── arquitetura/
│   └── FronteiraFaixaUnicaArchTest.java
├── infrastructure/
│   ├── FonteDaLegendaAdapterTest.java
│   └── IdiomaDaFraseAdapterTest.java
├── presentation/
│   └── FaixaUnicaRotasTest.java
└── LegendaDeTeste.java
```

#### `legenda` — 22 classes

```text
legenda/
├── application/
│   ├── ConjuntoOuroRomajiCaracterizacaoTest.java
│   ├── DetectorEfeitoKaraokeServiceTest.java
│   ├── EstiloMusicalDoAcervoTest.java
│   ├── PadraoMusicaAmploNaoCapturaDialogoTest.java
│   ├── ProtecaoCamadasMusicaisServiceTest.java
│   └── VersoBilingueTest.java
├── arquitetura/
│   └── FronteiraLegendaArchTest.java
├── domain/
│   ├── CarimboCabecalhoLegendaTest.java
│   ├── EventoLegendaTest.java
│   ├── FaixaUnicaPtBrTest.java
│   ├── HierarquiaExcecaoLegendaTest.java
│   ├── ImpressaoDasFalasTest.java
│   ├── JanelaDoEventoTest.java
│   ├── LegendaDeOcrPendenteTest.java
│   ├── PadraoEstiloMusicalTest.java
│   ├── PareamentoCamadasMusicaisTest.java
│   └── PoliticaEstiloMusicalTest.java
└── infrastructure/
    ├── config/
    │   └── PoliticaEstiloMusicalProducerIT.java
    ├── CopiaDaLegendaTest.java
    ├── EscritorLegendaAssTest.java
    ├── LeitorEscritorSrtTest.java
    └── QuebraCruaNaGravacaoTest.java
```

#### `legendasExtracao` — 13 classes

```text
legendasExtracao/
├── application/
│   ├── strategy/
│   │   ├── ExtratorAssStrategyTest.java
│   │   └── ExtratorSrtPgsLetreiroTest.java
│   ├── ExtrairLegendaUseCaseTest.java
│   ├── ExtrairVobSubTest.java
│   ├── MedicaoExtracaoDvdIT.java
│   └── ValidadorSaidaExtracaoTest.java
├── domain/
│   ├── FaixaLegendaTest.java
│   └── FormatoLegendaTest.java
├── infrastructure/
│   ├── adapters/
│   │   ├── FfmpegAdapterTest.java
│   │   └── MkvToolNixAdapterTest.java
│   └── config/
│       └── ExtratoresInjecaoIT.java
└── presentation/
    ├── ui/
    │   └── FechamentoExtracaoRendererTest.java
    └── ExtratorCLITest.java
```

#### `legendasOcr` — 27 classes

```text
legendasOcr/
├── application/
│   ├── BancadaOcr.java
│   ├── ConferenteDeTextoTest.java
│   ├── ConversorDeLegendaEmImagemTest.java
│   ├── ExaminarPastaUseCaseTest.java
│   ├── LegendaEscritaTest.java
│   ├── LeitorDeTextoTest.java
│   ├── LeitorEmLotesTest.java
│   ├── MedicaoConversaoOcrIT.java
│   └── RevisarLegendaUseCaseTest.java
├── domain/
│   ├── BitmapCinzaTest.java
│   ├── ConferenciaDeTintaTest.java
│   ├── EspacosFalsosTest.java
│   ├── FormasDeLeituraTest.java
│   ├── PecasDeTintaTest.java
│   ├── TempoDaLegendaTest.java
│   └── VocabularioTest.java
├── infrastructure/
│   ├── pgs/
│   │   └── LeitorPgsTest.java
│   ├── vobsub/
│   │   └── LeitorVobSubTest.java
│   ├── windows/
│   │   └── OcrWindowsTest.java
│   ├── CorrecoesEmJsonTest.java
│   ├── DicionarioInglesHunspellTest.java
│   ├── GravadorAssTest.java
│   ├── NomesDaObraLoreTest.java
│   └── TelemetriaOcrAdapterTest.java
├── presentation/
│   ├── ui/
│   │   └── FechamentoOcrRendererTest.java
│   └── web/
│       └── LegendasOcrControllerTest.java
└── PastaProibida.java
```

#### `llm` — 1 classes

```text
llm/
└── arquitetura/
    └── FronteiraLlmArchTest.java
```

#### `lore` — 46 classes

```text
lore/
├── application/
│   ├── PastaGenericaNaoIdentificaObraTest.java
│   └── ValidadorCompatibilidadeObraContextoTest.java
├── arquitetura/
│   └── FronteiraContextoArchTest.java
├── domain/
│   ├── EfeitoDasInstrucoesDeRumoNoModeloIT.java
│   ├── HierarquiaExcecaoContextoTest.java
│   ├── IdentidadeObraTest.java
│   ├── InstrucaoProaNoPromptTest.java
│   ├── InstrucaoRumoDeRelogioNoPromptTest.java
│   ├── ReguaUnicaSemLoreTest.java
│   └── SnapshotContextoTest.java
├── eightsix/
│   └── SpearheadMinusculoContinuaTraduzidoTest.java
├── gundam/
│   ├── chars/
│   │   └── TerminologiaCcaFormasMedidasTest.java
│   ├── msteam/
│   │   └── Terminologia08thFormasMedidasTest.java
│   ├── zeta/
│   │   ├── ContextoGundamZetaLoreTest.java
│   │   └── TerminologiaZetaFormasMedidasTest.java
│   ├── CatalogoSegueOReleaseInglesTest.java
│   ├── CorrecoesTerminologiaGundamUcTest.java
│   ├── FourMurasameProtegidaNoZetaTest.java
│   ├── TerminologiaF91FormasMedidasTest.java
│   └── TerminologiaUnicornFormasMedidasTest.java
├── infrastructure/
│   ├── CatalogoLoreSqliteCasosTest.java
│   ├── GerenciadorContextoReconhecimentoObraTest.java
│   └── SqliteEmMemoriaNoJava25Test.java
├── revisao/
│   ├── ContextosRevisaoLoreCatalogoTest.java
│   └── ContextosRevisaoLoreMapaTerminologiaTest.java
├── ApelidoPastaPorTemporadaTest.java
├── BaselineCamposDeLoreIT.java
├── BaselineTerminologiaLoreIT.java
├── CatalogoIdentidadeObraTest.java
├── CatracaAgregadorasForaDoCdiTest.java
├── CatracaCicatrizNaLoreSqlTest.java
├── CatracaParidadeDaLoreTest.java
├── CatracaTerminologiaDeLoreUnificadaTest.java
├── CorrecaoFaEMobileSuitTest.java
├── DanMachiLoreHibridaTest.java
├── EquivalenciaNaoEscondeNomeTrocadoTest.java
├── EquivalenciasChegamDaLoreIT.java
├── LoreDeTeste.java
├── ManifestoCompletoLoreIT.java
├── MedicaoDivergenciaEntreCatalogosDeLoreIT.java
├── MedicaoNomeProprioAusenteNaLoreIT.java
├── ParesInconfundiveisDeclaradosTest.java
├── ParidadeMapasTerminologiaTest.java
├── ProtecaoConteudoLoreTest.java
├── RegistroProvedoresContextoIT.java
└── SeculoUniversalNaLoreUcTest.java
```

#### `mapaProjeto` — 1 classes

```text
mapaProjeto/
└── application/
    └── GeradorMapaProjetoUseCaseTest.java
```

#### `mcp` — 1 classes

```text
mcp/
└── KronosMcpToolsTest.java
```

#### `medicao` — 44 classes

```text
medicao/
├── AlcanceDaMedicao.java
├── AplicarAcentosNoAcervoIT.java
├── AplicarReforcoTerminologiaIT.java
├── AplicarRetraducaoLidaIT.java
├── ComparacaoModeloLlmIT.java
├── CorretorLoreEhIdempotenteIT.java
├── EnsaioReforcoTerminologiaIT.java
├── LeitorAcervoCache.java
├── MedicaoAcentoQueColideComVerboIT.java
├── MedicaoAlcanceDa33NoAcervoIT.java
├── MedicaoAnomaliaIntroduzidaIT.java
├── MedicaoAuditoriaAcervoIT.java
├── MedicaoCamadaOriginalNoInstanteIT.java
├── MedicaoCamadaRepetidaIT.java
├── MedicaoCartazNoAlcanceDaLoreIT.java
├── MedicaoConcordanciaAcervoPtIT.java
├── MedicaoConcordanciaIT.java
├── MedicaoConcordanciaPorDicionarioIT.java
├── MedicaoConferenciaOcrIT.java
├── MedicaoDesempenhoDoPipelineIT.java
├── MedicaoDivergenciaPadraoMusicalIT.java
├── MedicaoEscopoDaRevisaoLoreIT.java
├── MedicaoFalasVaziasIT.java
├── MedicaoGramaticaNoAcervoIT.java
├── MedicaoLeitorPgsIT.java
├── MedicaoLinhaCurtaKaraokeIT.java
├── MedicaoLoreQuebraIT.java
├── MedicaoMusicaDivergenteDoEspelhoIT.java
├── MedicaoNomeCompostoSemPrimeiroNomeIT.java
├── MedicaoOcrWindowsIT.java
├── MedicaoOriginalRepetidoIT.java
├── MedicaoPalavraInventadaKaraokeIT.java
├── MedicaoPalavraQuebradaEidiomaVazadoIT.java
├── MedicaoQuebraAssIT.java
├── MedicaoResiduoNoAcervoIT.java
├── MedicaoTermoPerdidoIT.java
├── MineracaoGlossarioIT.java
├── MisturaKaraokeDiagnosticoIT.java
├── NomesConfirmadosPeloCorpus.java
├── ProvenienciaAindaValeIT.java
├── ReparoDeFalaRealMutadaIT.java
├── RetraduzirFalaComDefeitoIT.java
├── SegundaOpiniaoSobreListaIT.java
└── SpikeLanguageToolContraGoldSetIT.java
```

#### `novels` — 21 classes

```text
novels/
├── application/
│   ├── ImportarObraUseCaseTest.java
│   ├── RodadaDeNovelTest.java
│   └── TraduzirNovelUseCaseTest.java
├── arquitetura/
│   └── FronteiraNovelsArchTest.java
├── domain/
│   ├── traducao/
│   │   ├── AvaliadorDeTraducaoTest.java
│   │   ├── InglesNaNovelTest.java
│   │   ├── NumerosDoTextoTest.java
│   │   ├── TextoDaNovelTest.java
│   │   └── TraducaoDoCapituloTest.java
│   ├── DivisorDeCapitulosTest.java
│   ├── IdiomaDeOrigemTest.java
│   └── RegrasDoAcervoTest.java
├── infrastructure/
│   ├── epub/
│   │   ├── EpubDeTeste.java
│   │   └── LeitorEpubTest.java
│   ├── modelo/
│   │   ├── ConferenciaDasLegendasTest.java
│   │   └── TradutorLocalTest.java
│   ├── txt/
│   │   └── LeitorTxtTest.java
│   ├── AcervoEmJsonTest.java
│   └── GrafiasOficiaisLoreTest.java
└── presentation/
    └── web/
        ├── NovelsControllerTest.java
        └── TraducaoDeNovelControllerTest.java
```

#### `novoKaraoke` — 8 classes

```text
novoKaraoke/
├── application/
│   ├── AchatadorAcervoSemLinhaVaziaIT.java
│   ├── AchatadorAuditoria41Test.java
│   ├── ConversorKaraokeUseCaseTest.java
│   ├── DestinoPorJuncaoNaoRegravaEntradaTest.java
│   └── MedicaoParBilingueAchatadorIT.java
└── presentation/
    ├── AchatarEntraNaFilaTest.java
    ├── CaminhoDaTelaNoAchatarTest.java
    └── DestinoPadraoKaraokeSimplesTest.java
```

#### `qualidadeTraducao` — 48 classes

```text
qualidadeTraducao/
├── application/
│   ├── nomeProprio/
│   │   ├── DetectorNomeProprioTraduzidoTest.java
│   │   ├── ExtratorCandidatosNomeProprioTest.java
│   │   ├── MedicaoNomeProprioAcervoIT.java
│   │   └── PalavrasIntocaveisDaFalaTest.java
│   ├── AcentoDoFuturoComOriginalTest.java
│   ├── AcentosComunsSoNoTextoVisivelTest.java
│   ├── ConectivoDeDiscursoNaoEhLocutorInventadoTest.java
│   ├── CorretorHomografoComOriginalTest.java
│   ├── DetectorTraducaoIdenticaServiceTest.java
│   ├── DoisNomesCertosDaObraTest.java
│   ├── EnforcadorTermosLoreQuebraAssTest.java
│   ├── EnforcadorTermosLoreTest.java
│   ├── HorarioLocalizadoNaoEhNumeroTrocadoTest.java
│   ├── ImaDoNomeFourNaoComeOsVizinhosTest.java
│   ├── IsoladorQuebraDialogoTest.java
│   ├── LeituraDeInstrumentoNaoEhLocutorInventadoTest.java
│   ├── LoreAtivaFake.java
│   ├── MascaradorLinhaSemLetraTest.java
│   ├── MascaradorTagsTest.java
│   ├── MedicaoDiscursoCitadoAindaRecusadoIT.java
│   ├── MedicaoErroFluenteIT.java
│   ├── MedicaoLocutorInventadoNoAcervoIT.java
│   ├── MedicaoRecusaLocutorNoLogIT.java
│   ├── MedicaoTermoDeLorePerdidoIT.java
│   ├── MensagemDaRecusaCitaAPalavraTest.java
│   ├── NormalizadorAcentosComunsTest.java
│   ├── NumeralCurtoDoCartaoDeTituloTest.java
│   ├── OracaoNaoEhRotuloDeFalanteTest.java
│   ├── PalavraEstrangeiraQueOOriginalSustentaTest.java
│   ├── QuebraAssNaoEscondeTermoDeLoreTest.java
│   ├── QuebraAssPropriedadeTest.java
│   ├── QuebraDentroDoNomeNaoInventaTrocaTest.java
│   ├── RecusaAmbiguaPrecisaDoOriginalTest.java
│   ├── RemovedorItalicoTest.java
│   ├── ReparadorMarcadoresLlmTest.java
│   ├── TerminacaoCedilhaSemTilTest.java
│   ├── ValidadorNaoCondenaNomeDaObraTest.java
│   ├── ValidadorParTraducaoTest.java
│   ├── ValidadorReparoTrocaDeEntidadeTest.java
│   ├── ValidadorResiduoOnlyJusteTest.java
│   ├── ValidadorSentidoDaFalaTest.java
│   ├── ValidadorTraducaoServiceTest.java
│   ├── ValidadorTrocaDeEntidadeTest.java
│   ├── ValidadorVerboDeElocucaoTest.java
│   ├── VerificadorIdentificadorNumericoTest.java
│   └── ZeroDeOrdinalEDecimalTest.java
├── arquitetura/
│   └── FronteiraQualidadeTraducaoArchTest.java
└── domain/
    └── HierarquiaExcecaoQualidadeTraducaoTest.java
```

#### `raspagemCorrecao` — 4 classes

```text
raspagemCorrecao/
├── application/
│   ├── CorrigirComGoogleUseCaseTest.java
│   └── ProtetorTermosLoreServiceTest.java
└── infrastructure/
    ├── GoogleScraperAdjacenciaTagTest.java
    └── GoogleTranslateScraperTest.java
```

#### `raspagemRevisao` — 52 classes

```text
raspagemRevisao/
├── application/
│   ├── ApresentacaoDoCacheTest.java
│   ├── ApresentacaoFalaSuspeitaTest.java
│   ├── ArquivoComFalhaNaoParaOLoteTest.java
│   ├── BloqueioRetraducaoEmMassaCaracterizacaoTest.java
│   ├── CacheCertoNaRevisaoTest.java
│   ├── CadeiaCorrecaoFalaTest.java
│   ├── CegueiraDaPastaEnCaracterizacaoTest.java
│   ├── ComentarioNaoMudaNosCorretoresTest.java
│   ├── ComparadorComAPublicacaoTest.java
│   ├── ConferenteCacheDaLegendaTest.java
│   ├── CorrecaoChegaAoArquivoTest.java
│   ├── CorrecaoViaLlmChegaAoArquivoTest.java
│   ├── CorretorDeterministicoConcordanciaServiceTest.java
│   ├── DetectorConcordanciaDuasReferenciasTest.java
│   ├── DetectorConcordanciaServiceTest.java
│   ├── DetectorRetraducaoEmMassaServiceTest.java
│   ├── DrenoLacoFalasCaracterizacaoTest.java
│   ├── FalaRevisadaNaRevisaoDeLegendasTest.java
│   ├── FiltroAuditoriaLinhaEscopoMusicalTest.java
│   ├── GuardaCorrecaoSeguraTest.java
│   ├── GuardaIntegridadeRevisaoLegendasTest.java
│   ├── InterrupcaoRevisaoCaracterizacaoTest.java
│   ├── LegendaComOutraQuantidadeDeLinhasTest.java
│   ├── LegendaMandaNaRevisaoTest.java
│   ├── LeitorCacheReferenciaServiceTest.java
│   ├── LlmCorretorDublado.java
│   ├── MedicaoAlcanceRegraItalicoIT.java
│   ├── MedicaoColisaoCacheEntreObrasIT.java
│   ├── MedicaoFalaQueSobrouEmInglesTest.java
│   ├── MedicaoFalsoPositivoConcordanciaIT.java
│   ├── MedicaoPendenciaZzEscapaDaRevisaoTest.java
│   ├── MedicaoProntidaoTraducaoIT.java
│   ├── ProvedorCorrecaoFalaMarcadoresTest.java
│   ├── RecuperacaoExternaContadora.java
│   ├── RelatorioRevisaoServiceTest.java
│   ├── ResolvedorArtefatosRevisaoTest.java
│   ├── ResultadoRevisaoLegendasTest.java
│   ├── ResumoAlteracaoPorEstiloTest.java
│   ├── RevisaoComDicionarioTest.java
│   ├── RevisarCacheUseCaseTest.java
│   ├── RevisarLegendasCacheIntegracaoTest.java
│   ├── RevisarLegendasCacheSeguroTest.java
│   ├── RevisarLegendasContextoTest.java
│   ├── RevisarLegendasFragmentoCrossEventoTest.java
│   ├── RevisarLegendasProtecaoMassaTest.java
│   ├── RevisorPtOnlyServiceTest.java
│   ├── RevisorPtOnlyUseCaseTest.java
│   ├── SessaoRevisaoArquivoTest.java
│   ├── SincronizadorLegendaCacheServiceTest.java
│   ├── TraducaoRecusadaNaoVaiParaALegendaTest.java
│   └── TriagemFalaSuspeitaTest.java
└── domain/
    └── PoliticaRetraducaoTest.java
```

#### `remuxer` — 11 classes

```text
remuxer/
├── application/
│   ├── AcrescentarFaixaUnicaUseCaseTest.java
│   ├── DestinoEscolhidoDoRemuxTest.java
│   ├── MapeadorMidiaServiceTest.java
│   ├── RemuxarLoteComFaixaUnicaTest.java
│   └── RemuxarLoteUseCaseTest.java
├── domain/
│   └── RetratoDoMkvTest.java
├── infrastructure/
│   └── adapters/
│       ├── FaixaUnicaNoMkvmergeTest.java
│       └── MkvmergeAdapterTest.java
├── presentation/
│   ├── web/
│   │   └── RemuxerControllerTest.java
│   └── RemuxerCLITest.java
└── MkvDeTeste.java
```

#### `renomearArquivos` — 5 classes

```text
renomearArquivos/
├── application/
│   ├── DesfazerComArquivoAusenteTest.java
│   ├── NumeroETemporadaNoNomeTest.java
│   ├── RenomeadorExclusaoMutuaTest.java
│   └── RenomeadorUseCaseTest.java
└── presentation/
    └── web/
        └── RenomearArquivosCaminhoTest.java
```

#### `revisaoConcordancia` — 13 classes

```text
revisaoConcordancia/
├── application/
│   ├── CadeiaEidempotenteTest.java
│   ├── ConsoleDaRevisaoConcordanciaTest.java
│   ├── CorretorAcentoDeDicionarioNaFalaServiceTest.java
│   ├── CorretorAcentoPorPadraoServiceTest.java
│   ├── CorretorAcentoQueColideComVerboServiceTest.java
│   ├── CorretorCaractereForaDoPortuguesServiceTest.java
│   ├── CorretorConcordanciaGeneroServiceTest.java
│   ├── CorretorNaoAcentuaNomeProprioTest.java
│   ├── DiagnosticoCorretorConcordanciaIT.java
│   ├── RevisaoSoNoTextoVisivelTest.java
│   ├── RevisarConcordanciaUseCaseTest.java
│   └── TelemetriaDaCadeiaDeCorretoresTest.java
└── presentation/
    └── FimDaRevisaoConcordanciaTest.java
```

#### `revisaoLore` — 41 classes

```text
revisaoLore/
├── application/
│   ├── AvisoDeObraSemRevisaoMarcadaTest.java
│   ├── CenaDaRevisaoDeLore.java
│   ├── ConsoleDaRevisaoLoreNaoCegaOPortaoTest.java
│   ├── ContrasteDeNomesNaoEhFormaRuimTest.java
│   ├── CorrecaoDaTabelaComSobraTest.java
│   ├── CorrecaoPreservaTudoMenosOTermoTest.java
│   ├── CorretorLoreDeterministicoTest.java
│   ├── DescritorLocalizadoCalaAcusacaoTest.java
│   ├── DetectorTermosLoreServiceTest.java
│   ├── EquivalenciaDaObraCalaAcusacaoTest.java
│   ├── EquivalenciaMedidaNaObraTest.java
│   ├── EscopoDaRevisaoLoreTest.java
│   ├── FalaIgualAoInglesNaRevisaoDeLoreTest.java
│   ├── FalaRevisadaNaRevisaoDeLoreTest.java
│   ├── FaltaDeRespostaDoModeloTest.java
│   ├── LetreiroNaoEhFalaTest.java
│   ├── LlmEmFalaSemIndicioDeLoreEInerteTest.java
│   ├── LoresGallForceCodeGeassMacrossTest.java
│   ├── MaiusculaDeInicioDeFraseNaoEhNomeTest.java
│   ├── NomeTrocadoMedidoNaObraTest.java
│   ├── NomesCitadosNaConferenciaDeLoreTest.java
│   ├── NomesDaObraDecidemPalavraUnicaTest.java
│   ├── PastasIguaisNaoDaoVerdeTest.java
│   ├── PatenteMilitarNaoEhNomeProprioTest.java
│   ├── PossessivoInglesNaoEhNomeProprioTest.java
│   ├── ResiduoDeTransporteNaoVaiParaLegendaTest.java
│   ├── RevisaoDeLoreSemModeloTest.java
│   ├── RevisarLoreUseCaseTest.java
│   ├── RosterSolteiroEhEstreitoDePropositoTest.java
│   ├── SoAcusaOQueALoreConheceTest.java
│   ├── TextoCitadoNaRevisaoDeLoreTest.java
│   └── ValidadorCandidatoLoreServiceTest.java
└── infrastructure/
    ├── adapters/
    │   ├── MensagemComServidorFechadoLoreTest.java
    │   ├── NormalizadorRespostaRevisaoLoreTest.java
    │   ├── RevisorLoreLlmAdapterCaracterizacaoTest.java
    │   ├── RevisorLoreLlmAdapterInterrupcaoTest.java
    │   ├── RevisorLoreLlmCdiIT.java
    │   ├── RevisorLoreLlmDisponibilidadeTest.java
    │   └── ServidorLlmDeTeste.java
    ├── RevisaoLoreAuditoriaCacheTest.java
    └── RevisaoLoreLogPersistenciaTest.java
```

#### `sistema` — 1 classes

```text
sistema/
└── presentation/
    └── web/
        └── PaginasDeErroNavegadorHttpTest.java
```

#### `telemetria` — 23 classes

```text
telemetria/
├── infrastructure/
│   ├── redislocal/
│   │   ├── AcessoRedisLocalTest.java
│   │   └── LigadorRedisLocalTest.java
│   └── StatusSemConexaoTest.java
├── AutoriaDaFalaForaDoDatasetTest.java
├── CatracaTelemetriaKaraokeCompletaTest.java
├── CatracaTelemetriaOcrCompletaTest.java
├── ConsolidadorTelemetriaPorFatiaTest.java
├── DatasetKaraokePublicadoTest.java
├── DatasetOcrPublicadoTest.java
├── FixtureCaminhoWindows.java
├── HistoricoDoDatasetTest.java
├── IsolamentoArtefatosTest.java
├── LicencaDoDatasetTest.java
├── LimpezaDatasetPublicoTest.java
├── PublicacaoNoFluxoPorFatiaTest.java
├── SanitizacaoNaFronteiraDoDatasetTest.java
├── SanitizadorTelemetriaTest.java
├── TelemetriaConsolidacaoTest.java
├── TelemetriaDatasetCsvTest.java
├── TelemetriaDatasetPropertiesTest.java
├── TelemetriaDatasetServiceTest.java
├── TelemetriaServiceCompactacaoTest.java
└── TelemetriaServiceRevisaoLoreTest.java
```

#### `traducao` — 94 classes

```text
traducao/
├── application/
│   ├── AjusteNaLegendaPublicadaTest.java
│   ├── AsDuasTelasDecidemIgualTest.java
│   ├── AvaliadorReparoRevalidaTest.java
│   ├── AvaliadorTraducaoCacheTest.java
│   ├── CadeiaDeCorretoresComLoreRealTest.java
│   ├── CatracaCorretorIndependeDeLoreTest.java
│   ├── CatracaPortaoDistinguePastaGenericaTest.java
│   ├── ClassificadorPendenciaTelemetriaTest.java
│   ├── ConferenciaDoCacheDaObraTest.java
│   ├── CorrecaoNoParcialTest.java
│   ├── DescarteItalicoUltimoRecursoTest.java
│   ├── DetectorCorrenteFrasePartidaTest.java
│   ├── DetectorIdiomaFonteServiceTest.java
│   ├── EnforcadorGlossarioFalaTest.java
│   ├── EntradasDeAntesTest.java
│   ├── ExemploDoPromptCopiadoComLoreRealTest.java
│   ├── FalaDeLocutoresTest.java
│   ├── FonteFrancesaNaoEhPortuguesTest.java
│   ├── GerarLegendaDoCacheUseCaseTest.java
│   ├── GlossarioNaoDevolveOriginalEmInglesTest.java
│   ├── GuardaCorrenteTraduzidaTest.java
│   ├── GuardaLoreNaoExigePalavraComumTest.java
│   ├── MedicaoFonteFrancesaIT.java
│   ├── MedicaoLocutoresPerdidosNoCacheIT.java
│   ├── MontadorTelemetriaTraducaoTest.java
│   ├── NormalizadorAspasServiceTest.java
│   ├── NormalizadorCartaoDataServiceTest.java
│   ├── ParadaNoMeioERevisaoDaLegendaTest.java
│   ├── PoliticaBackupTraducaoTest.java
│   ├── PortaoPosTransformacaoTest.java
│   ├── ProcessarArquivoUseCaseCaracterizacaoTest.java
│   ├── ProcessarArquivoUseCaseGuardTest.java
│   ├── ProcessarEpisodioReparoNaTentativaTest.java
│   ├── ProcessarEpisodioUseCaseAlucinacaoCaracterizacaoTest.java
│   ├── ProcessarEpisodioUseCaseRecusaDoLlmTest.java
│   ├── ProvenienciaNuncaGravaCurrentTest.java
│   ├── PublicacaoDeTeste.java
│   ├── PublicacaoQueGerouALegendaTest.java
│   ├── PublicadorLegendaMesclaTest.java
│   ├── RecuperarPendenciaFallbackServiceTest.java
│   ├── RegistroDaPublicacaoTest.java
│   ├── ResolvedorCacheTraducaoProvenienciaTest.java
│   ├── RespostaRecusadaPedeOutraTentativaTest.java
│   ├── RestauradorFalaIdenticaSemItalicoTest.java
│   ├── ResumoDaPublicacaoTest.java
│   ├── RevisaoIgualAoOriginalSobreviveNaObraTest.java
│   ├── RevisaoNaTraducaoTest.java
│   ├── RevisoesDoCacheTest.java
│   ├── SaidaNaLegendaTest.java
│   ├── SegundaOpiniaoModeloRecuperacaoTest.java
│   ├── SimplificadorItalicoRedundanteTest.java
│   ├── TextoCitadoNumaLinhaSoTest.java
│   ├── TituloDaObraNoCartaoTest.java
│   ├── TradutorLotesServiceTest.java
│   └── ValoresPorVezTest.java
├── arquitetura/
│   ├── FronteiraInboundArchTest.java
│   ├── FronteiraTraducaoArchTest.java
│   └── GrafoCdiTraducaoIT.java
├── domain/
│   ├── FreioDaRodadaTest.java
│   ├── NormalizadorNomeEpisodioTest.java
│   ├── SaneadorEnfaseDegeneradaTest.java
│   ├── StatusLoteTraducaoTest.java
│   └── TelemetriaTraducaoTest.java
├── infrastructure/
│   ├── adapters/
│   │   ├── BenchmarkFallbackProvedoresIT.java
│   │   ├── GoogleFallbackAdapterTest.java
│   │   ├── GoogleFallbackAdjacenciaTagTest.java
│   │   ├── LimpezaTokenDeControleTest.java
│   │   ├── LlmClientAdapterRespostaRevisaoTest.java
│   │   ├── LoreAtivaContextoAdapterTest.java
│   │   ├── MensagemComServidorFechadoTest.java
│   │   ├── RespostaTruncadaNaoEhSucessoTest.java
│   │   └── RevisaoInterrompidaPreservaParadaTest.java
│   ├── config/
│   │   ├── ConfiguracaoSimplesE3bIT.java
│   │   ├── ParidadeBindingEstilosIT.java
│   │   ├── ParidadeBindingVazioIT.java
│   │   └── ParidadeResolucaoCaminhoE4bTest.java
│   └── telemetria/
│       ├── BloqueioNaoApagaTrabalhoTelemetriaTest.java
│       ├── DatasetFalasNaoTraduzidasTest.java
│       ├── HistoricoExecucoesTelemetriaTest.java
│       └── TelemetriaTraducaoAdapterTest.java
└── presentation/
    ├── ui/
    │   ├── ConsoleUILoggerTest.java
    │   └── RelatorioLoteRendererTest.java
    ├── web/
    │   ├── AvisoFimDeLoteTest.java
    │   ├── CatalogoObrasTest.java
    │   ├── CatracaSlotsReservadosLoreTest.java
    │   ├── ConsoleRedirectorNaoEmpilhaTest.java
    │   ├── ConsoleRedirectorTest.java
    │   ├── LegendaDoCacheControllerTest.java
    │   ├── LogStreamServiceTest.java
    │   ├── ParadaDoOperadorNaoEhFalhaTest.java
    │   ├── RodadaPausadaTest.java
    │   └── StatusLlmMostraModeloAtivoTest.java
    ├── MensagemTraducaoParcialTest.java
    └── TradutorCLIAlucinacaoCaracterizacaoTest.java
```

#### `traducaoCorrige` — 11 classes

```text
traducaoCorrige/
├── application/
│   ├── ClassificadorEntradaCacheServiceTest.java
│   ├── ContextoManutencaoCacheServiceGuardaObraTest.java
│   ├── FalasSemTraducaoTest.java
│   ├── LimparCacheUseCaseTest.java
│   ├── ReforcarTerminologiaCacheUseCaseTest.java
│   └── TermoProtegidoMedidoNaObraTest.java
├── domain/
│   ├── FalaEmTrechosTest.java
│   └── ResultadoManutencaoCacheTest.java
├── presentation/
│   └── web/
│       ├── FalasSemTraducaoControllerTest.java
│       └── ProximoPassoDoCacheTest.java
└── RegistrarRevisoesCLITest.java
```

#### `traducaoKaraoke` — 43 classes

```text
traducaoKaraoke/
├── application/
│   ├── AcervoKaraokeCapturado.java
│   ├── CacheDoArquivoBackupTest.java
│   ├── CacheDoArquivoIsolamentoTest.java
│   ├── ClassificadorLetraKaraokeServiceTest.java
│   ├── CorretorNaoAlcancaRomajiDoKaraokeTest.java
│   ├── CriterioDeMusicaCaracterizacaoTest.java
│   ├── EnsaioSegundoTiroPalavraInventadaIT.java
│   ├── EstiloRomajiPeloDonoTest.java
│   ├── JamaisMexerNoJaponesTest.java
│   ├── KaraokeDeTeste.java
│   ├── KaraokeSemDicionarioTest.java
│   ├── KfxSoPortuguesNoLugarTest.java
│   ├── LatentesDaAuditoria41Test.java
│   ├── LetraJaEmPortuguesNaoVaiAoLlmTest.java
│   ├── LetraRevisadaNaTraducaoDeKaraokeTest.java
│   ├── LocalizadorDoVideoDeOrigemTest.java
│   ├── MesmaLetraEmOutroArquivoTest.java
│   ├── MesmaReguaDaLetraInglesaTest.java
│   ├── PalavrasForaDoDicionarioTest.java
│   ├── PlanoDeClassificacaoTest.java
│   ├── PreservacaoCamadaUnicaTest.java
│   ├── RegistroDaExecucaoDatasetTest.java
│   ├── RevisaoDoVersoBilingueTest.java
│   ├── RomajiEmSilabasTest.java
│   ├── SilabaDeFraseIrmaTest.java
│   ├── TemperaturaDeterministicaKaraokeTest.java
│   ├── TipografiaDaLetraPortuguesaTest.java
│   ├── TraducaoDeKaraokeSemRevisaoTest.java
│   ├── TradutorDeLetraDesfechoHonestoTest.java
│   ├── TradutorDeLetraPerdeVersoTest.java
│   ├── TradutorDeLetraSemMarcadorTest.java
│   ├── TraduzirKaraokeUseCaseTest.java
│   └── VersoBilingueNaTraducaoTest.java
├── domain/
│   ├── AcentosLetraKaraokeTest.java
│   ├── EstiloAssTest.java
│   ├── GradienteKaraokeTest.java
│   ├── TagsNoMeioDaLetraTest.java
│   └── VersosDaLetraTest.java
├── infrastructure/
│   ├── CoberturaAwtGlifoVazioTest.java
│   ├── FontesEmbutidasMkvAdapterTest.java
│   ├── ImportadorManifestoKaraokeTest.java
│   └── TelemetriaKaraokeDatasetTest.java
└── presentation/
    └── CaminhoDaTelaNoKaraokeTest.java
```

#### `trocaTipoLegenda` — 12 classes

```text
trocaTipoLegenda/
├── application/
│   ├── AchatadorDescartaSilabaKaraokeTest.java
│   ├── AchatadorEstilosDecorativosServiceTest.java
│   ├── AchatarEstilosUseCaseFalhaTest.java
│   ├── AuditoriaFontesServiceTest.java
│   ├── CorDaFonteUseCaseTest.java
│   └── TrocaTipoLegendaUseCaseTest.java
├── arquitetura/
│   └── FronteiraTrocaTipoLegendaArchTest.java
├── domain/
│   └── CorDaFonteTest.java
├── infrastructure/
│   ├── ClassificadorCamadaMusicalLegendaAdapterTest.java
│   └── LegendaIoCodificacaoTest.java
└── presentation/
    ├── CorDaFonteRotasTest.java
    └── EscanearFontesTest.java
```

#### `vitrine` — 9 classes

```text
vitrine/
├── application/
│   └── PoliticaVitrineTest.java
├── arquitetura/
│   ├── VitrineConteudoPublicoTest.java
│   ├── VitrineIndexacaoArquivosTest.java
│   └── VitrineRotasDoCodigoTest.java
└── presentation/
    ├── bootstrap/
    │   └── ConferenciaArranqueVitrineTest.java
    └── web/
        ├── GuardaVitrineDesligadaTest.java
        ├── GuardaVitrineHttpTest.java
        ├── IndexacaoVitrineHttpTest.java
        └── LeitorRobotsTxt.java
```

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← Catracas & Fronteiras](catracas-e-fronteiras.md) | [Arquitetura →](arquitetura.md) |

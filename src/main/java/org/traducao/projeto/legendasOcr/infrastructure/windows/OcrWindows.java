package org.traducao.projeto.legendasOcr.infrastructure.windows;

import jakarta.enterprise.context.ApplicationScoped;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.core.util.ProcessoExternoUtil;
import org.traducao.projeto.core.vitrine.OperacaoBloqueadaNaVitrineException;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.MotorOcrException;
import org.traducao.projeto.legendasOcr.domain.MotorOcrException.Causa;
import org.traducao.projeto.legendasOcr.domain.ports.MotorOcrPort;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: lê a legenda com o OCR que já vem no Windows, sem instalar nada e sem mandar
 * imagem para fora da máquina.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>Só o Windows PowerShell 5.1 enxerga esse OCR; o PowerShell 7 não serve.</li>
 *   <li>Um processo por lote: o que custa é abrir o programa, não a imagem.</li>
 *   <li>Cada imagem precisa trazer o seu arquivo de resposta. Resposta vazia existe; ausente é falha.</li>
 *   <li>Cada linha da resposta é o texto, uma tabulação e a largura de cada espaço. Se as contas não
 *       fecham, a leitura sai sem as larguras; o texto continua valendo.</li>
 *   <li>O caminho da pasta entra no script codificado, para nome de usuário com aspas não virar
 *       comando.</li>
 *   <li>Os desenhos ficam em pasta temporária própria, apagada no fim, dê certo ou não. O que não der
 *       para apagar não atrapalha a leitura nem segura o resto.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fora do Windows, sem o idioma, com prazo vencido, com o programa
 * quebrado ou com resposta faltando, lança {@link MotorOcrException} com a causa.
 */
@ApplicationScoped
public class OcrWindows implements MotorOcrPort {

    private static final Logger log = LoggerFactory.getLogger(OcrWindows.class);

    private static final String IDIOMA = "en-US";
    private static final int SAIDA_SEM_IDIOMA = 2;
    /** Abrir o programa e carregar o OCR numa máquina ocupada. */
    private static final Duration PRAZO_PARA_ABRIR = Duration.ofSeconds(60);
    private static final Duration PRAZO_POR_IMAGEM = Duration.ofSeconds(1);

    private static final String SCRIPT = """
        $ErrorActionPreference = 'Stop'
        $ProgressPreference = 'SilentlyContinue'
        [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
        try {
            $pasta = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('@PASTA@'))
            Add-Type -AssemblyName System.Runtime.WindowsRuntime
            $null = [Windows.Media.Ocr.OcrEngine, Windows.Foundation, ContentType = WindowsRuntime]
            $null = [Windows.Graphics.Imaging.BitmapDecoder, Windows.Foundation, ContentType = WindowsRuntime]
            $null = [Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
            $null = [Windows.Globalization.Language, Windows.Globalization, ContentType = WindowsRuntime]
            $comoTarefa = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
                $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and
                $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
            function Esperar($operacao, [Type]$tipo) {
                $tarefa = $comoTarefa.MakeGenericMethod($tipo).Invoke($null, @($operacao))
                $tarefa.Wait()
                $tarefa.Result
            }
            $motor = [Windows.Media.Ocr.OcrEngine]::TryCreateFromLanguage(
                (New-Object Windows.Globalization.Language('@IDIOMA@')))
            if (-not $motor) { exit 2 }
            $semBom = New-Object System.Text.UTF8Encoding($false)
            foreach ($png in (Get-ChildItem -LiteralPath $pasta -Filter *.png | Sort-Object Name)) {
                $arquivo = Esperar ([Windows.Storage.StorageFile]::GetFileFromPathAsync($png.FullName)) ([Windows.Storage.StorageFile])
                $fluxo = Esperar ($arquivo.OpenAsync([Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream])
                $imagem = Esperar ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($fluxo)) ([Windows.Graphics.Imaging.BitmapDecoder])
                $pontos = Esperar ($imagem.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap])
                $lido = Esperar ($motor.RecognizeAsync($pontos)) ([Windows.Media.Ocr.OcrResult])
                $texto = ($lido.Lines | ForEach-Object {
                    $caixas = @($_.Words | ForEach-Object { $_.BoundingRect })
                    $folgas = for ($i = 1; $i -lt $caixas.Count; $i++) {
                        ($caixas[$i].X - $caixas[$i - 1].X - $caixas[$i - 1].Width).ToString([Globalization.CultureInfo]::InvariantCulture)
                    }
                    $_.Text + "`t" + ($folgas -join ' ')
                }) -join "`n"
                [IO.File]::WriteAllText([IO.Path]::ChangeExtension($png.FullName, '.txt'), $texto, $semBom)
                $fluxo.Dispose()
            }
            exit 0
        } catch {
            [Console]::Error.WriteLine($_.Exception.ToString())
            exit 1
        }
        """;

    /**
     * PROPÓSITO DE NEGÓCIO: ponto de troca para o teste fazer o programa falhar de cada jeito.
     *
     * <p>INVARIANTES DO DOMÍNIO: recebe o comando pronto e a pasta dos desenhos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: as mesmas exceções de {@link ProcessoExternoUtil}.
     */
    interface Programa {
        ProcessoExternoUtil.Resultado rodar(List<String> comando, Duration prazo, Path pasta)
            throws IOException, InterruptedException, TimeoutException;
    }

    private final Programa programa;
    private final Path powershell;
    private volatile boolean jaRespondeu;

    public OcrWindows() {
        this((comando, prazo, pasta) -> ProcessoExternoUtil.executar(comando, prazo), powershellDoWindows());
    }

    /** {@code powershell} nulo quer dizer que a máquina não tem o Windows PowerShell 5.1. */
    OcrWindows(Programa programa, Path powershell) {
        this.programa = programa;
        this.powershell = powershell;
    }

    @Override
    public String nome() {
        return "Windows.Media.Ocr";
    }

    @Override
    public String idioma() {
        return IDIOMA;
    }

    @Override
    public Optional<String> motivoIndisponivel() throws InterruptedException {
        if (jaRespondeu) {
            return Optional.empty();
        }
        try {
            ler(List.of());
            return Optional.empty();
        } catch (MotorOcrException | OperacaoBloqueadaNaVitrineException e) {
            return Optional.of(e.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê os desenhos de um lote. Lote vazio só confere se o OCR responde.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma leitura por desenho, na mesma ordem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link MotorOcrException}; parar a execução mata o programa,
     * apaga a pasta e propaga {@link InterruptedException}.
     */
    @Override
    public List<Leitura> ler(List<BitmapCinza> desenhos) throws InterruptedException {
        if (powershell == null) {
            throw new MotorOcrException(Causa.INDISPONIVEL,
                "O OCR usado aqui faz parte do Windows, e esta máquina não tem o Windows PowerShell 5.1");
        }
        Path pasta = null;
        try {
            pasta = Files.createTempDirectory("kronos-ocr-");
            for (int i = 0; i < desenhos.size(); i++) {
                if (Thread.interrupted()) {
                    throw new InterruptedException("Leitura das imagens interrompida");
                }
                gravarPng(desenhos.get(i), pasta.resolve(nomeDaImagem(i) + ".png"));
            }
            ProcessoExternoUtil.Resultado resultado = programa.rodar(
                comando(pasta), PRAZO_PARA_ABRIR.plus(PRAZO_POR_IMAGEM.multipliedBy(desenhos.size())), pasta);
            conferirSaida(resultado);
            List<Leitura> leituras = respostas(pasta, desenhos.size());
            jaRespondeu = true;
            return leituras;
        } catch (TimeoutException e) {
            throw new MotorOcrException(Causa.PRAZO_ESGOTADO,
                "O OCR do Windows não terminou " + desenhos.size() + " imagens no prazo", e);
        } catch (IOException e) {
            if (Thread.interrupted()) {
                throw new InterruptedException("Leitura das imagens interrompida");
            }
            throw new MotorOcrException(Causa.FALHA_DO_PROGRAMA,
                "Não foi possível usar o OCR do Windows: " + MotivoDaFalha.doSistema(e), e);
        } finally {
            apagar(pasta);
        }
    }

    private static void conferirSaida(ProcessoExternoUtil.Resultado resultado) {
        if (resultado.codigoSaida() == SAIDA_SEM_IDIOMA) {
            throw new MotorOcrException(Causa.INDISPONIVEL,
                "O Windows desta máquina não tem o OCR em inglês (" + IDIOMA + "). Ele vem com o idioma inglês, "
                    + "em Configurações > Hora e idioma > Idioma e região");
        }
        if (resultado.codigoSaida() != 0) {
            log.warn("OCR do Windows saiu com {}: {}", resultado.codigoSaida(),
                new String(resultado.stderr(), StandardCharsets.UTF_8).strip());
            throw new MotorOcrException(Causa.FALHA_DO_PROGRAMA,
                "O OCR do Windows parou com erro " + resultado.codigoSaida());
        }
    }

    private static List<Leitura> respostas(Path pasta, int quantas) throws IOException {
        List<Leitura> leituras = new ArrayList<>(quantas);
        for (int i = 0; i < quantas; i++) {
            Path resposta = pasta.resolve(nomeDaImagem(i) + ".txt");
            if (!Files.isRegularFile(resposta)) {
                throw new MotorOcrException(Causa.RESPOSTA_INCOMPLETA,
                    "O OCR do Windows não respondeu a imagem " + (i + 1) + " de " + quantas);
            }
            leituras.add(leitura(Files.readString(resposta, StandardCharsets.UTF_8)));
        }
        return leituras;
    }

    private static Leitura leitura(String resposta) {
        List<String> linhas = new ArrayList<>();
        List<Double> folgas = new ArrayList<>();
        for (String linha : resposta.split("\n", -1)) {
            int corte = linha.lastIndexOf('\t');
            linhas.add(corte < 0 ? linha : linha.substring(0, corte));
            if (corte >= 0 && corte < linha.length() - 1) {
                Arrays.stream(linha.substring(corte + 1).split(" ")).map(Double::valueOf).forEach(folgas::add);
            }
        }
        String texto = String.join("\n", linhas);
        boolean fecha = texto.chars().filter(letra -> letra == ' ').count() == folgas.size();
        return new Leitura(texto, fecha ? List.copyOf(folgas) : List.of());
    }

    private List<String> comando(Path pasta) {
        String script = SCRIPT
            .replace("@PASTA@", Base64.getEncoder().encodeToString(pasta.toString().getBytes(StandardCharsets.UTF_8)))
            .replace("@IDIOMA@", IDIOMA);
        return List.of(powershell.toString(), "-NoLogo", "-NoProfile", "-NonInteractive",
            "-ExecutionPolicy", "Bypass", "-EncodedCommand",
            Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE)));
    }

    private static String nomeDaImagem(int i) {
        return String.format(Locale.ROOT, "%06d", i + 1);
    }

    private static void gravarPng(BitmapCinza desenho, Path destino) throws IOException {
        BufferedImage imagem = new BufferedImage(desenho.largura(), desenho.altura(), BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < desenho.altura(); y++) {
            for (int x = 0; x < desenho.largura(); x++) {
                imagem.getRaster().setSample(x, y, 0, desenho.tom(x, y));
            }
        }
        if (!ImageIO.write(imagem, "png", destino.toFile())) {
            throw new IOException("Este Java não grava PNG");
        }
    }

    /** Arquivo preso por outro programa fica para trás com aviso no log; os outros saem assim mesmo. */
    private static void apagar(Path pasta) {
        if (pasta == null) {
            return;
        }
        List<Path> sobras = List.of();
        try (Stream<Path> arquivos = Files.list(pasta)) {
            sobras = arquivos.toList();
        } catch (IOException e) {
            log.warn("Pasta temporária do OCR não abriu para ser apagada: {}", pasta, e);
        }
        sobras.forEach(OcrWindows::apagarUm);
        apagarUm(pasta);
    }

    private static void apagarUm(Path caminho) {
        try {
            Files.deleteIfExists(caminho);
        } catch (IOException e) {
            log.warn("Ficou para trás na pasta temporária do OCR: {}", caminho, e);
        }
    }

    private static Path powershellDoWindows() {
        String raiz = System.getenv("SystemRoot");
        if (raiz == null || raiz.isBlank()) {
            return null;
        }
        Path executavel = Path.of(raiz, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        return Files.isRegularFile(executavel) ? executavel : null;
    }
}

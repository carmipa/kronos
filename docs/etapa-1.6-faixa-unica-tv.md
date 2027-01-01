# 📺 Módulo: Faixa Única para TV

[← Ler Legenda em Imagem](etapa-1.5-legendas-em-imagem.md) | [Tradução Local (LLM) →](etapa-2.1-traducao-llm.md)

---

## Para que serve

Painel **"1.6 Faixa Única para TV"** (grupo **Preparação**). Cria, a partir da legenda em português já pronta, **uma segunda legenda, mais simples**, chamada `pt_br_unica`. Ela é para o televisor que pisca, corta o texto ou mostra códigos na tela quando duas legendas aparecem ao mesmo tempo.

A legenda completa não muda e continua sendo a principal. A `pt_br_unica` é só mais uma opção no menu de legendas do vídeo.

Apesar do número, esta tela se usa **no fim**: depois de traduzir e revisar, e antes de montar o vídeo na [5.1 Remuxer](etapa-5.1-remuxer.md). Está na Preparação porque prepara um arquivo de legenda e não traduz nada.

---

## Por que esta alternativa

Uma legenda de anime costuma mostrar várias coisas juntas: a fala, a letra da música e a tradução de uma placa. No arquivo são legendas separadas, com tempos que se cruzam, cada uma com seus comandos de cor, posição e animação. O computador desenha tudo. Alguns televisores, não.

**O que foi medido**, numa Samsung QN55Q80A, com vídeos de teste filmados na tela:

| Situação no arquivo | O que a TV mostrou |
|---------------------|--------------------|
| Uma legenda por vez, com comandos de cor e posição | O texto certo, mas sem a cor e sem a posição |
| Duas ou mais legendas com comandos ao mesmo tempo | Texto errado: pisca, some ou aparece com os códigos |
| Desenho feito com comandos de legenda | Códigos na tela, sempre |
| Uma legenda por vez, com seis linhas de texto simples | Tudo certo |

Por isso a faixa única obedece a uma regra só: **nunca há duas legendas ao mesmo tempo, e nenhuma tem comando**. Quando duas coisas acontecem juntas, viram um texto só.

**O que foi deixado de lado:**

- **Simplificar a legenda principal.** Resolveria na TV e pioraria em todos os outros aparelhos, que mostram bem o karaokê e as placas no lugar certo.
- **Jogar fora as placas e as músicas.** A TV mostraria só as falas, e a tradução do resto se perderia.
- **Queimar a legenda na imagem.** Exige converter o vídeo inteiro, perde qualidade e não dá para desligar.

**Quando não usar:** se o seu aparelho mostra bem a legenda completa, prefira a completa. Na faixa única não há cor, posição nem efeito, e a placa aparece no alto do texto, não em cima do objeto.

A medição foi em um aparelho. Outro modelo pode errar em outras situações.

---

## Como usar

1. **Termine a legenda antes**: tradução, revisões e karaokê. Se ela mudar depois, a faixa fica velha e precisa ser gerada de novo.
2. **Escolha a pasta** das legendas em português (`.ass` ou `.srt`) ou dos vídeos (`.mkv`) que já têm a legenda em português dentro. As pastas de dentro entram também. Dá para indicar um arquivo só.
3. **Deixe a pasta de saída em branco** para criar `traducao_ptbr_unica` dentro da pasta escolhida, ou indique outra. Não pode ser a mesma das legendas.
4. **Clique em Examinar.** Nada é gravado. A tela mostra, arquivo por arquivo, o que vai acontecer e por quê.
5. **Clique em Gerar as faixas.** Cada episódio ganha um arquivo `nome.unica.ass`. O andamento aparece no console da tela, e no fim toca o aviso sonoro.
6. **Ponha a faixa no vídeo** na [5.1 Remuxer](etapa-5.1-remuxer.md#a-faixa-pt_br_unica-para-televisores). Ela inclui a faixa ao montar o MKV ou a acrescenta a MKVs que já estão prontos.
7. **Na TV**, abra o menu de legendas e escolha a faixa nova. Ela é a **primeira** legenda do arquivo. A Samsung testada não mostra o nome `pt_br_unica`: mostra um nome dela, como "Idioma1".

### O que cada situação quer dizer

| No exame | Depois de gerar | O que é | O que fazer |
|----------|-----------------|---------|-------------|
| **pode gerar** | **gerada** | Passou em todas as conferências | Nada |
| **pode gerar, com aviso** | **gerada com aviso** | A faixa serve, mas há algo para olhar | Ler o aviso (abaixo) |
| **em dia** | **em dia** | A faixa já existe e foi feita desta mesma legenda | Nada: ela não é refeita |
| **Fica de fora** | **recusada** | A legenda não serve, e o motivo aparece ao lado | Corrigir o motivo e examinar de novo |
| **Não deu para verificar** | **não verificada** | Não deu para conferir. **Não quer dizer que está certa** | Resolver o que impediu, como o dicionário ausente |

Motivos de recusa: a legenda não está em português, a tradução está incompleta (`.parcial`), há dois arquivos com o mesmo nome na pasta, o arquivo já é uma faixa única, ou existe na saída um `.unica.ass` sem a marca do KRONOS. Esse arquivo nunca é substituído: foi feito por outro programa, ou salvo num editor que apagou a marca. Para gerar de novo, renomeie ou apague.

Motivos de "não verificada": falta o dicionário, a legenda está numa codificação que não dá para reconhecer (salve em UTF-8), há fala com o tempo ilegível, ou o `.srt` tem um bloco fora do formato — quase sempre uma linha em branco no meio da fala, que faria a fala sumir.

Os avisos são cinco:

- **versos só em inglês, sem tradução ao lado**: a letra não foi traduzida, e vai em inglês;
- **versos em língua não reconhecida**: pode ser letra em japonês que entrou junto com a tradução. Confira;
- **palavras de música em português fora da faixa**: o verso foi desenhado palavra por palavra, e as palavras soltas não entram. Se a tradução da música não aparecer, é isto;
- **falas em inglês, sem tradução**: 5% ou mais das falas continuam em inglês. Um trecho menor que isso pode passar sem aviso;
- **legenda com mais de 6 linhas**: muita coisa ao mesmo tempo. Seis linhas couberam na TV testada, com a letra no tamanho "Pequeno"; acima disso não foi testado.

O console mostra também, para cada arquivo, quantos textos ficaram de fora e por quê: desenhos, sílabas de karaokê, letra original. Placa ou música desenhada letra por letra também fica de fora, e só essa linha conta isso: não há aviso.

---

## O que entra na faixa

- **Falas**: todas, sem cor, fonte, posição nem efeito.
- **Músicas**: a tradução. A letra em japonês fica de fora quando a tradução está ao lado dela. O karaokê que acende sílaba por sílaba vira o verso inteiro, parado.
- **Placas**: o texto. Os desenhos ficam de fora.

Quando tudo aparece junto, a ordem é sempre a mesma: **placa em cima, fala no meio, música embaixo**. A música fica embaixo para não pular de lugar cada vez que uma fala entra ou sai.

---

## Onde está no código

| Parte | Papel |
|-------|-------|
| `static/faixaUnica/` | A tela: formulário, resultado do exame e console |
| `FaixaUnicaController` (`faixaUnica/presentation`) | As duas rotas |
| `GerarFaixaUnicaUseCase` (`faixaUnica/application`) | Examina e gera, arquivo por arquivo |
| `SeletorDeFalas` e `TextoDaFala` | O que entra na faixa, e o texto sem comandos |
| `MontadorDeTempos` | Junta o que acontece ao mesmo tempo num texto só |
| `EscritaDaFaixa` | Escreve o `.ass` com um estilo só |
| `ConferenciaDaFaixa` | Confere a faixa pronta: duas legendas juntas, comando, texto vazio ou frase perdida reprovam |
| `faixaUnica/infrastructure` | Leitura de legenda e vídeo, dicionário, gravação, console e telemetria |

```mermaid
flowchart LR
    A["📄 Legenda completa<br/>.ass, .srt ou .mkv"] --> B["🔎 Escolher o que entra"]
    B --> C["🧩 Juntar o que acontece<br/>ao mesmo tempo"]
    C --> D["💾 Gravar com nome provisório"]
    D --> E{"Ler de volta<br/>e conferir"}
    E -->|"passou"| F["📺 nome.unica.ass"]
    E -->|"reprovou"| G["🗑️ Descartar e<br/>mostrar o motivo"]
    F --> H["📦 5.1 Remuxer"]

    classDef entrada fill:#0c4a6e,stroke:#38BDF8,color:#F9FAFB
    classDef meio fill:#312e81,stroke:#818CF8,color:#F9FAFB
    classDef saida fill:#14532d,stroke:#4ADE80,color:#F9FAFB
    class A entrada
    class B,C,D,E,G meio
    class F,H saida
```

---

## Endpoints REST

| Endpoint | Corpo | Retorno |
|----------|-------|---------|
| `POST /api/faixa-unica/examinar` | `{entrada, saida}` | A situação de cada arquivo. Não grava nada. `409` se houver outra operação rodando |
| `POST /api/faixa-unica/gerar` | `{entrada, saida}` | Entra na fila. Canal SSE `faixa-unica` |

`saida` vazia vale a pasta `traducao_ptbr_unica` dentro da entrada. Os campos da resposta estão na [Referência de API](ref-api-endpoints.md).

---

## Pontos de atenção

- **Os originais não mudam.** A tela só lê as legendas e os vídeos. Não há opção de gravar por cima.
- **Mudou a legenda? Gere de novo.** A faixa guarda no cabeçalho uma impressão das falas de onde saiu. Se elas mudarem, a 5.1 percebe e não monta o episódio com a faixa velha.
- **Precisa do dicionário de português.** É ele que separa a tradução da letra original. Sem ele, o arquivo fica como "não verificada" e nada é gravado. Como instalar está em [Instalação](instalacao.md#pré-requisitos).
- **Letra em japonês pode escapar.** Algumas palavras japonesas escritas com as nossas letras parecem português ou não são reconhecidas. Na dúvida o verso entra, para não perder tradução.
- **Editou a faixa à mão?** Enquanto a legenda de origem for a mesma, ela conta como "em dia" e não é refeita, a não ser que tenha ficado sem nenhuma fala. Se a origem mudar, gerar de novo substitui a sua edição: guarde uma cópia com outro nome. Alguns editores apagam a marca do KRONOS ao salvar; nesse caso a faixa editada é recusada e fica como está.

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← Ler Legenda em Imagem](etapa-1.5-legendas-em-imagem.md) | [Tradução Local (LLM) →](etapa-2.1-traducao-llm.md) |

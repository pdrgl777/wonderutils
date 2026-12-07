<p align="center">
  <img src="assets/logo-352.png" alt="Wonder Utils" width="176" style="image-rendering: pixelated">
</p>

<h1 align="center">Wonder Utils</h1>

<p align="center">
  Utilidades de qualidade de vida para servidores Paper 26.3, num jar só.<br>
  Tudo roda no servidor, então funciona igual para jogadores Java e Bedrock (Geyser).
</p>

## Funções

Cada função liga e desliga em `plugins/WonderUtils/config.yml`.

### Click Through
Clicar com o botão direito numa **placa de parede** ou numa **moldura com item** presa num baú, barril, shulker, funil, fornalha ou baú do ender abre o container.
- Agachado, funciona normal (editar a placa, girar a moldura).
- Tinta, bolsa de tinta e favo de mel continuam funcionando na placa.
- Respeita plugins de proteção e baú com bloco em cima.
- `/ct` liga/desliga só pra você.

### Alcance de baú
Mirando num container, o alcance vai até **6 blocos** (configurável, máx. 10). Para qualquer outro bloco continua o normal, então ninguém quebra ou coloca bloco mais longe.
- Checa para onde cada jogador mira a cada 4 ticks (configurável); é um raio curto por jogador, leve mesmo com muita gente online.

### Proteção de drop
Ao dropar um item valioso, o primeiro drop é cancelado e a barra de ação pede para **dropar de novo em 3 s**.
- **Arco e besta:** só com mais de 2 encantamentos.
- **Ferramentas** (picareta, machado, pá, enxada, espada, lança): de diamante e netherite sempre; das outras, só com mais de 3 encantamentos.
- **Itens renomeados** na bigorna: sempre.
- **Lista fixa:** ovo e cabeça de dragão, élitros, estrela do Nether, sinalizador, conduíte, coração do mar, totem, maçã dourada encantada, núcleo pesado, maça, tridente, chaves de câmara, cristal do End, tudo de netherite, todas as shulkers e todos os moldes de ferraria. Aceita `*` como coringa.

### Blocos portáteis
Segure o bloco e clique com o botão direito **no ar** para usar sem colocar no chão. No Java também dá pra clicar com o botão direito no item **dentro do inventário**.
- **Shulker box**, **baú do ender**, **mesa de trabalho**, **mesa de encantamento**, **bigorna**, **rebolo**, **cortador de pedras**, **mesa de ferraria**, **mesa de cartografia** e **tear**. Cada um liga e desliga separado.
- A shulker salva cada mudança na hora, fica travada enquanto está aberta e não aceita outra shulker dentro. Não perde nem duplica item com queda de internet, morte ou servidor fechando.
- A mesa de encantamento portátil só conta as estantes perto de você; a bigorna portátil não se desgasta.

## Comandos

| Comando | O que faz | Permissão |
|---|---|---|
| `/ct` | Liga/desliga o Click Through só pra você | todos |
| `/wu reload` | Recarrega o `config.yml` | `wonderutils.admin` (OP) |

## Instalar

1. Baixe o `WonderUtils-x.y.z.jar` em Releases.
2. Coloque na pasta `plugins` e reinicie o servidor.

## Compilar

Precisa de Java 25.

```bash
./gradlew build
```

O jar sai em `build/libs/`. Se não tiver o Gradle Wrapper, rode `gradle wrapper` uma vez.

## Versões

| Versão | Mudanças |
|---|---|
| 1.3.0 | Blocos portáteis (shulker, baú do ender e mesas de utilidade) |
| 1.2.0 | Proteção de drop por número de encantamentos (arco/besta e ferramentas); tridente na lista fixa |
| 1.1.0 | Proteção de drop |
| 1.0.0 | Click Through + alcance de baú |

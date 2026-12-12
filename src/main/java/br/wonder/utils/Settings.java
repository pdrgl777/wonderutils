package br.wonder.utils;

import java.util.List;
import org.bukkit.Material;

/**
 * Everything the in-game panel can change. Each option points at a path in config.yml; the
 * default value is always read from the config.yml inside the jar, so it never goes out of sync.
 */
final class Settings {

    enum Type { BOOL, INT, DOUBLE, TEXT, LIST }

    /** One editable value. For numbers: min/max clamp, step = small button, big = big button. */
    record Option(String path, String name, Material icon, Type type, double min, double max, double step, double big,
                  List<String> desc) {}

    /** One function of the plugin, shown as an icon on the panel's first page. */
    record Section(String name, Material icon, String master, List<String> desc, List<Option> options) {}

    private static Option bool(String path, String name, Material icon, String... desc) {
        return new Option(path, name, icon, Type.BOOL, 0, 0, 0, 0, List.of(desc));
    }

    private static Option num(String path, String name, Material icon, double min, double max, double step, double big,
                              String... desc) {
        Type t = step == Math.rint(step) && min == Math.rint(min) ? Type.INT : Type.DOUBLE;
        return new Option(path, name, icon, t, min, max, step, big, List.of(desc));
    }

    private static Option text(String path, String name, Material icon, String... desc) {
        return new Option(path, name, icon, Type.TEXT, 0, 0, 0, 0, List.of(desc));
    }

    private static Option list(String path, String name, Material icon, String... desc) {
        return new Option(path, name, icon, Type.LIST, 0, 0, 0, 0, List.of(desc));
    }

    private static final String CT = "click-through.", AB = "alcance-de-bau.", PD = "protecao-de-drop.",
        BP = "blocos-portateis.", AG = "acoes-na-grade.", BC = "biblioteca-de-cabecas.",
        AT = "atualizacao.", SA = "sensor-de-alarme.",
        RE = "receitas-extras.", AJ = "ajustes.", RV = "reviver.", TU = "tumbas.", PN = "portais-livres.",
        CC = "carregadores-de-chunk.", CB = "carregar-bau.";

    static final List<Section> SECTIONS = List.of(
        new Section("Click Through", Material.OAK_SIGN, CT + "ativado",
            List.of("Placa ou moldura presa num container", "abre o container."),
            List.of(
                bool(CT + "ativado", "Click Through", Material.OAK_SIGN,
                    "Clicar numa placa de parede ou numa", "moldura com item abre o container atrás."),
                bool(AB + "ativado", "Alcance de baú melhorado", Material.SPYGLASS,
                    "Mirando num container, o alcance", "fica maior. Os outros blocos não mudam."),
                num(AB + "alcance", "Alcance de baú (blocos)", Material.ENDER_EYE, 5, 10, 0.5, 1,
                    "Até quantos blocos dá pra abrir", "um container. O normal do jogo é 4,5."),
                num(AB + "intervalo-ticks", "Intervalo da checagem (ticks)", Material.CLOCK, 1, 20, 1, 5,
                    "De quantos em quantos ticks o alcance é checado.", "20 ticks = 1 segundo. Menor = mais pesado."))),

        new Section("Proteção de drop", Material.TOTEM_OF_UNDYING, PD + "ativado",
            List.of("Pede pra dropar de novo antes", "de jogar fora um item valioso."),
            List.of(
                bool(PD + "ativado", "Proteção de drop", Material.TOTEM_OF_UNDYING,
                    "O primeiro drop de um item valioso", "é cancelado e pede confirmação."),
                num(PD + "tempo-para-confirmar", "Tempo para confirmar (segundos)", Material.CLOCK, 1, 10, 0.5, 1,
                    "Quanto tempo o jogador tem", "pra dropar de novo."),
                text(PD + "mensagem", "Mensagem na barra de ação", Material.NAME_TAG,
                    "Use & para cores e {segundos} para o tempo."),
                bool(PD + "arco-e-besta.ativado", "Arco e besta", Material.BOW,
                    "Protege arco e besta com muitos encantamentos."),
                num(PD + "arco-e-besta.mais-de-x-encantamentos", "Arco e besta: mais de X encantamentos",
                    Material.ENCHANTED_BOOK, 0, 10, 1, 2,
                    "Só pede confirmação com MAIS", "encantamentos que esse número."),
                bool(PD + "ferramentas.ativado", "Ferramentas", Material.DIAMOND_PICKAXE,
                    "Picareta, machado, pá, enxada, espada e lança.", "Diamante e netherite: sempre."),
                num(PD + "ferramentas.mais-de-x-encantamentos", "Ferramentas: mais de X encantamentos",
                    Material.ENCHANTED_BOOK, 0, 10, 1, 2,
                    "Ferramentas de outros materiais só pedem", "confirmação com MAIS encantamentos que isso."),
                bool(PD + "itens-renomeados", "Itens renomeados", Material.ANVIL,
                    "Itens renomeados na bigorna", "sempre pedem confirmação."),
                list(PD + "itens", "Itens que sempre pedem confirmação", Material.CHEST,
                    "A lista fixa de itens valiosos.", "Aceita * como coringa."))),

        new Section("Blocos portáteis", Material.SHULKER_BOX, BP + "ativado",
            List.of("Usar blocos de utilidade", "sem colocar no chão."),
            List.of(
                bool(BP + "ativado", "Blocos portáteis", Material.SHULKER_BOX,
                    "Liga ou desliga a função inteira."),
                bool(BP + "clicar-no-ar", "Clicar no ar", Material.FEATHER,
                    "Botão direito no ar com o bloco na mão."),
                bool(BP + "clicar-no-inventario", "Clicar no inventário (Java)", Material.CHEST,
                    "Botão direito no item dentro do inventário."),
                bool(BP + "blocos.shulker-box", "Shulker box", Material.SHULKER_BOX),
                bool(BP + "blocos.bau-do-ender", "Baú do ender", Material.ENDER_CHEST),
                bool(BP + "blocos.mesa-de-trabalho", "Mesa de trabalho", Material.CRAFTING_TABLE),
                bool(BP + "blocos.mesa-de-encantamento", "Mesa de encantamento", Material.ENCHANTING_TABLE,
                    "Só contam as estantes perto do jogador."),
                bool(BP + "blocos.bigorna", "Bigorna", Material.ANVIL, "A bigorna portátil não se desgasta."),
                bool(BP + "blocos.rebolo", "Rebolo", Material.GRINDSTONE),
                bool(BP + "blocos.cortador-de-pedras", "Cortador de pedras", Material.STONECUTTER),
                bool(BP + "blocos.mesa-de-ferraria", "Mesa de ferraria", Material.SMITHING_TABLE),
                bool(BP + "blocos.mesa-de-cartografia", "Mesa de cartografia", Material.CARTOGRAPHY_TABLE),
                bool(BP + "blocos.tear", "Tear", Material.LOOM))),

        new Section("Ações na grade", Material.CRAFTING_TABLE, AG + "ativado",
            List.of("Machado, pá, água, farinha de osso...", "usados direto na grade de criação."),
            List.of(
                bool(AG + "ativado", "Ações na grade", Material.CRAFTING_TABLE,
                    "Liga ou desliga a função inteira."),
                num(AG + "maximo-por-vez", "Máximo por vez", Material.HOPPER, 1, 64, 1, 8,
                    "Quantos itens são convertidos", "num clique só."),
                num(AG + "blocos-por-farinha", "Blocos por farinha de osso", Material.BONE_MEAL, 1, 16, 1, 4,
                    "Quantos blocos 1 farinha de osso", "transforma em musgo ou nylium."),
                bool(AG + "acoes.descascar-madeira", "Machado: descascar madeira", Material.STRIPPED_OAK_LOG,
                    "Troncos, madeira, caules, hifas", "e bloco de bambu."),
                bool(AG + "acoes.raspar-cobre", "Machado: raspar cobre", Material.WEATHERED_COPPER,
                    "Volta um estágio de oxidação."),
                bool(AG + "acoes.tirar-cera", "Machado: tirar cera do cobre", Material.HONEYCOMB),
                bool(AG + "acoes.caminho-de-terra", "Pá: caminho de terra", Material.DIRT_PATH,
                    "Grama, terra, podzol, micélio..."),
                bool(AG + "acoes.terra-grossa", "Enxada: terra grossa vira terra", Material.COARSE_DIRT),
                bool(AG + "acoes.terra-enraizada", "Enxada: terra enraizada", Material.ROOTED_DIRT,
                    "Vira terra e solta raízes pendentes."),
                bool(AG + "acoes.esculpir-abobora", "Tesoura: esculpir abóbora", Material.CARVED_PUMPKIN,
                    "Solta 4 sementes por abóbora."),
                bool(AG + "acoes.teia-em-linha", "Espada: teia vira linha", Material.COBWEB),
                bool(AG + "acoes.quebrar-pedra", "Picareta: pedra vira pedregulho", Material.COBBLESTONE,
                    "Pedra e pedra-funda."),
                bool(AG + "acoes.concreto", "Balde de água: concreto", Material.WHITE_CONCRETE,
                    "Pó de concreto vira concreto.", "O balde não gasta."),
                bool(AG + "acoes.encher-garrafas", "Balde de água: encher garrafas", Material.GLASS_BOTTLE,
                    "1 balde enche 3 garrafas."),
                bool(AG + "acoes.molhar-esponja", "Balde de água: molhar esponja", Material.WET_SPONGE),
                bool(AG + "acoes.obsidiana", "Lava + água: obsidiana", Material.OBSIDIAN,
                    "O balde de lava esvazia, o de água fica."),
                bool(AG + "acoes.lama", "Garrafa de água: lama", Material.MUD,
                    "1 lama por garrafa."),
                bool(AG + "acoes.lavar-itens", "Garrafa de água: lavar itens", Material.LEATHER_CHESTPLATE,
                    "Tira a cor do couro e da shulker,", "e a última estampa do estandarte."),
                bool(AG + "acoes.duplicar-flores", "Farinha de osso: flores altas", Material.SUNFLOWER,
                    "Girassol, lilás, roseira e peônia", "ganham 1 cópia por farinha."),
                bool(AG + "acoes.espalhar-musgo", "Farinha de osso: musgo", Material.MOSS_BLOCK,
                    "Musgo + pedra ou terra.", "O musgo não gasta."),
                bool(AG + "acoes.espalhar-nylium", "Farinha de osso: nylium", Material.CRIMSON_NYLIUM,
                    "Nylium + netherrack.", "O nylium não gasta."))),

        new Section("Biblioteca de cabeças", Material.PLAYER_HEAD, BC + "ativado",
            List.of("Cabeça em branco usada no ar", "abre um catálogo de cabeças."),
            List.of(
                bool(BC + "ativado", "Biblioteca de cabeças", Material.PLAYER_HEAD,
                    "Liga ou desliga a função inteira.", "Precisa do plugin HeadDB."),
                bool(BC + "receita", "Receita da cabeça em branco", Material.CRAFTING_TABLE,
                    "Papel no meio, couro nos lados", "e corante marrom nos cantos."),
                num(BC + "cabecas-por-receita", "Cabeças por receita", Material.LEATHER, 1, 8, 1, 2,
                    "Quantas cabeças em branco", "saem de uma receita."),
                num(BC + "recentes", "Quantas recentes", Material.CLOCK, 1, 45, 1, 9,
                    "Quantas cabeças aparecem", "em Recentes."),
                bool(BC + "traducao.ativado", "Traduzir a pesquisa", Material.WRITABLE_BOOK,
                    "Pesquisa em português é traduzida", "pro inglês antes de procurar."),
                text(BC + "traducao.email", "E-mail do MyMemory", Material.PAPER,
                    "Opcional. Aumenta o limite grátis", "de 5 mil pra 50 mil caracteres por dia."),
                text(BC + "traducao.deepl-chave", "Chave do DeepL", Material.TRIPWIRE_HOOK,
                    "Opcional. Com ela, a tradução usa", "o DeepL em vez do MyMemory."))),

        new Section("Sensor de alarme", Material.CALIBRATED_SCULK_SENSOR, SA + "ativado",
            List.of("Sensor que anota quem passou perto.", "Só o dono lê, indo até ele."),
            List.of(
                bool(SA + "ativado", "Sensor de alarme", Material.CALIBRATED_SCULK_SENSOR,
                    "Liga ou desliga a função inteira.", "Desligado: os alarmes não anotam nada."),
                bool(SA + "receita", "Receita do sensor de alarme", Material.CRAFTING_TABLE,
                    "Sensor calibrado no meio, fragmentos", "de eco nos lados e redstone nos cantos."),
                num(SA + "limite-por-jogador", "Limite de alarmes por jogador", Material.HOPPER, 0, 100, 1, 5,
                    "Quantos alarmes cada um pode ter colocados.", "Pra um jogador só: /alarmes limite."),
                num(SA + "intervalo-da-visita", "Intervalo da visita (segundos)", Material.CLOCK, 5, 600, 5, 30,
                    "Ações do mesmo jogador com menos que", "isso de intervalo viram uma visita só."),
                num(SA + "visitas-por-alarme", "Visitas guardadas por alarme", Material.WRITABLE_BOOK, 10, 500, 10, 50,
                    "As mais antigas saem do livro."),
                num(SA + "raio-localizar", "Distância pra localizar (blocos)", Material.COMPASS, 8, 256, 8, 32,
                    "Até quantos blocos (na horizontal)", "o botão Localizar funciona."),
                text(SA + "fuso-horario", "Fuso horário do livro", Material.CLOCK,
                    "Ex.: America/Sao_Paulo, America/Manaus."))),

        new Section("Receitas extras", Material.STONECUTTER, RE + "ativado",
            List.of("Cortador de pedras e de lã,", "desempacotar, de volta pra bloco..."),
            List.of(
                bool(RE + "ativado", "Receitas extras", Material.STONECUTTER,
                    "Liga ou desliga todas as receitas abaixo."),
                bool(RE + "cortador.madeira", "Cortador: madeira", Material.OAK_LOG,
                    "Tronco e tábua viram escada, laje,", "cerca, porta, alçapão, placa..."),
                bool(RE + "cortador.pedra", "Cortador: pedra", Material.COBBLESTONE,
                    "Pedra vira pedregulho, polido volta", "pro normal, musgoso volta pro comum."),
                bool(RE + "cortador.cobre", "Cortador: cobre", Material.COPPER_BLOCK,
                    "Grades, correntes, portas, alçapões", "e para-raios direto do bloco."),
                bool(RE + "cortador.reciclar", "Cortador: reciclar", Material.OAK_DOOR,
                    "Escada, porta, alçapão e cerca", "viram outras peças."),
                bool(RE + "cortador.cascalho", "Cortador: cascalho e sílex", Material.GRAVEL,
                    "Pedra e pedregulho viram cascalho,", "cascalho vira sílex."),
                bool(RE + "cortador.la", "Cortador: lã", Material.WHITE_WOOL,
                    "Lã vira laje, escada, tapete", "e almofada da mesma cor."),
                bool(RE + "linha-de-la", "Lã vira linha", Material.STRING,
                    "1 lã = 4 linhas."),
                bool(RE + "verruga-do-nether", "Desmontar bloco de verruga", Material.NETHER_WART_BLOCK,
                    "1 bloco = 9 verrugas do Nether."),
                bool(RE + "gelo", "Desmontar gelo", Material.BLUE_ICE,
                    "Gelo azul = 9 compactados,", "compactado = 9 gelos."),
                bool(RE + "cascalho-de-silex", "Cascalho de sílex", Material.FLINT,
                    "4 sílex (2x2) = 1 cascalho."),
                bool(RE + "de-volta-pra-bloco", "De volta pra bloco", Material.OAK_STAIRS,
                    "2 lajes (uma em cima da outra) = 1 bloco,", "4 escadas (2x2) = 3 blocos."),
                bool(RE + "grama-com-semente", "Grama com semente", Material.GRASS_BLOCK,
                    "Terra + semente de trigo = grama."),
                bool(RE + "couro-de-carne-podre", "Couro de carne podre", Material.LEATHER,
                    "Carne podre no defumador vira couro."),
                bool(RE + "moldura-invisivel", "Moldura invisível", Material.ITEM_FRAME,
                    "8 molduras + poção de invisibilidade.", "Aparece quando está vazia."))),

        new Section("Ajustes", Material.MOSS_BLOCK, AJ + "ativado",
            List.of("Cabeças, musgo, XP, shulker,", "folhas, colheita, aldeão..."),
            List.of(
                bool(AJ + "ativado", "Ajustes", Material.MOSS_BLOCK,
                    "Liga ou desliga todos os ajustes abaixo."),
                bool(AJ + "cabecas-guardam-descricao", "Cabeças guardam nome e descrição", Material.PLAYER_HEAD,
                    "Colocar e quebrar uma cabeça", "não perde nada do item."),
                bool(AJ + "musgo-com-vida", "Musgo com vida", Material.GLOW_LICHEN,
                    "Farinha de osso no musgo pode criar líquen,", "flor de esporos e vinhas da caverna."),
                bool(AJ + "xp-direto", "XP direto pro jogador", Material.EXPERIENCE_BOTTLE,
                    "O XP vai direto pro jogador mais perto.", "O remendo continua funcionando."),
                num(AJ + "xp-direto-raio", "XP direto: distância (blocos)", Material.ENDER_EYE, 2, 64, 1, 8,
                    "Até quantos blocos o XP", "vai direto pro jogador."),
                bool(AJ + "cascas-de-shulker", "Shulker solta 1 ou 2 cascas", Material.SHULKER_SHELL,
                    "Nunca vem zero. Pilhagem aumenta", "a chance de vir 2."),
                bool(AJ + "folhas-caem-rapido", "Folhas caem rápido", Material.OAK_LEAVES,
                    "Tirou o tronco, as folhas soltas", "caem em 1 a 2 segundos."),
                bool(AJ + "colheita-com-enxada", "Colheita com enxada", Material.IRON_HOE,
                    "Clique direito com enxada numa plantação", "madura: colhe e já replanta."),
                bool(AJ + "bloco-do-aldeao", "Achar bloco do aldeão", Material.PAPER,
                    "Papel na mão, agachado do lado do", "aldeão por 3 segundos."),
                bool(AJ + "xp-em-frasco", "XP em frasco", Material.GLASS_BOTTLE,
                    "Frasco na mão, agachado, clique na mesa", "de encantamento: 10 de XP vira 1 frasco (9)."))),

        new Section("Portais livres", Material.CRYING_OBSIDIAN, PN + "ativado",
            List.of("Portal do Nether de", "qualquer formato."),
            List.of(
                bool(PN + "ativado", "Portais livres", Material.OBSIDIAN,
                    "Qualquer moldura fechada de obsidiana", "acende com isqueiro ou bola de fogo."),
                num(PN + "tamanho-maximo", "Tamanho máximo (blocos de portal)", Material.NETHER_STAR, 1, 4096, 10, 100,
                    "O maior portal normal (21x21) tem 441."),
                bool(PN + "obsidiana-chorona", "Aceitar obsidiana chorona", Material.CRYING_OBSIDIAN,
                    "A moldura pode ter obsidiana chorona."))),

        new Section("Carregadores de chunk", Material.LODESTONE, CC + "ativado",
            List.of("Mantém a chunk carregada.", "/loaders"),
            List.of(
                bool(CC + "ativado", "Carregadores de chunk", Material.LODESTONE,
                    "Estrela do Nether, magnetita e", "3 blocos de redstone na mesa."),
                num(CC + "limite-por-jogador", "Limite por jogador", Material.HOPPER, 0, 100, 1, 5,
                    "No limite, o carregador", "não é colocado."))),

        new Section("Carregar baú", Material.CHEST, CB + "ativado",
            List.of("Agachado com Toque Suave,", "leva o baú com tudo dentro."),
            List.of(
                bool(CB + "ativado", "Carregar baú", Material.CHEST,
                    "Agachado, quebrar com uma ferramenta", "com Toque Suave guarda o baú cheio.",
                    "Desligado: só não dá pra pegar novos."),
                num(CB + "lentidao", "Nível da lentidão", Material.COBWEB, 1, 5, 1, 1,
                    "Lentidão enquanto o baú", "estiver no inventário (sem pular)."),
                bool(CB + "bau-de-cobre", "Baús de cobre", Material.COPPER_CHEST,
                    "Baú, baú com armadilha e barril", "sempre podem ser carregados."))),

        new Section("Reviver", Material.GOLDEN_APPLE, RV + "ativado",
            List.of("Em vez de morrer você cai,", "e alguém pode te levantar."),
            List.of(
                bool(RV + "ativado", "Reviver", Material.GOLDEN_APPLE,
                    "Fogo, lava, void e /kill", "matam direto, sem cair.",
                    "Caído, só outro jogador pode finalizar."),
                num(RV + "tempo-caido", "Tempo caído (segundos)", Material.CLOCK, 5, 300, 5, 30,
                    "Quanto tempo alguém tem", "pra te levantar."),
                num(RV + "tempo-pra-levantar", "Tempo pra levantar (segundos)", Material.FEATHER, 1, 30, 1, 5,
                    "Quanto tempo agachado do lado", "pra levantar alguém."),
                num(RV + "tempo-pra-desistir", "Tempo pra desistir (segundos)", Material.SKELETON_SKULL, 1, 30, 1, 5,
                    "Quanto tempo segurando agachar", "pra desistir e morrer."),
                num(RV + "vida-ao-levantar", "Vida ao levantar (meio coração = 1)", Material.APPLE, 1, 20, 1, 5,
                    "Com quanto de vida a pessoa levanta.", "20 = vida cheia."),
                num(RV + "coracoes-caido", "Corações caído", Material.RED_DYE, 1, 10, 1, 1,
                    "Vida de quem está caído (não regenera).", "Só outro jogador pode bater e finalizar."))),

        new Section("Tumbas", Material.MOSSY_COBBLESTONE_WALL, TU + "ativado",
            List.of("Seus itens ficam numa tumba", "quando você morre."),
            List.of(
                bool(TU + "ativado", "Tumbas", Material.MOSSY_COBBLESTONE_WALL,
                    "Só o dono, OPs e pedrogl777 abrem.", "No void não tem tumba."),
                num(TU + "limite-por-jogador", "Limite de tumbas por jogador", Material.HOPPER, 1, 100, 1, 3,
                    "No limite, os itens caem no chão", "como no jogo normal."),
                num(TU + "minutos-pra-sumir", "Minutos pra sumir", Material.CLOCK, 1, 1440, 5, 15,
                    "Depois disso a tumba some", "e os itens caem no chão."),
                num(TU + "minutos-por-explosao", "Minutos tirados por explosão", Material.TNT, 0, 60, 1, 5,
                    "Explosão não quebra a tumba,", "mas tira esse tempo dela."),
                num(TU + "minimo-de-itens", "Mínimo de itens pra ter tumba", Material.CHEST, 1, 41, 1, 5,
                    "Com menos itens que isso,", "eles só caem no chão."))),

        new Section("Atualização", Material.COMPASS, AT + "ativado",
            List.of("Baixa as versões novas do GitHub", "e aplica no próximo restart."),
            List.of(
                bool(AT + "ativado", "Atualização automática", Material.COMPASS,
                    "Olha o último release no GitHub.", "Pre-releases são ignorados."),
                bool(AT + "baixar-sozinho", "Baixar sozinho", Material.HOPPER,
                    "Ligado: baixa e entra no próximo restart.", "Desligado: só avisa os OPs."),
                num(AT + "checar-a-cada-horas", "Checar a cada (horas)", Material.CLOCK, 1, 168, 1, 6,
                    "De quantas em quantas horas", "olha o GitHub.")))
    );

    private Settings() {}
}

package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;

/**
 * PROPÓSITO DE NEGÓCIO: garante que localizar um horário não seja confundido com trocar um
 * identificador numérico — e que trocar um identificador continue sendo recusado.
 *
 * <h2>O prejuízo que originou</h2>
 * Retradução completa de 2026-08-21, 184 arquivos. Das 12 recusas desta guarda, DEZ eram
 * tradução correta:
 * <pre>
 *   We'll land at 1500 hours, as planned.  ->  ...às 15h00...        RECUSADA
 *   The mission begins at 2200.            ->  ...às 22h.            RECUSADA
 *   At approximately 3:40 pm,              ->  Às 15:40,             RECUSADA
 * </pre>
 * O efeito é o pior possível: recusada a tradução, a fala inteira volta para o INGLÊS na
 * legenda final. Oito das dez são horário militar e duas são conversão de 12h para 24h.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>O desconto é ARITMÉTICO e conferido contra os valores que a tradução realmente tem:
 *       1500 só é explicado por 15 e 00, e 3 só por 15 quando havia {@code pm}.</li>
 *   <li>A marca textual é obrigatória: {@code hours}, {@code am}/{@code pm}, ou a preposição de
 *       tempo antes dos quatro dígitos ({@code at 2200}). Sem ela, {@code 1500} continua sendo
 *       identificador comum e sua troca continua reprovando.</li>
 *   <li>A cicatriz que criou a guarda — {@code "04th Team!"} publicado como {@code "Equipe
 *       08!"} — continua sendo recusada.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Reprovar num caso doente devolve inglês à legenda. Reprovar num caso-controle é pior: a
 * guarda passou a liberar substituição de número, que é o dano que ela existe para impedir.
 */
@DisplayName("horário localizado não é número trocado")
class HorarioLocalizadoNaoEhNumeroTrocadoTest {

    private final VerificadorIdentificadorNumerico verificador = new VerificadorIdentificadorNumerico(LoreAtivaFake.vazia());

    @Test
    @DisplayName("CASO DOENTE: os horários militares reais de 21/08 passam a ser aceitos")
    void horarioMilitarEhAceito() {
        assertNull(verificador.divergencia(
            "We'll land at 1500 hours, as planned.", "Vamos pousar às 15h00, como planejado."));
        assertNull(verificador.divergencia("1530 hours... Here we go.", "15h30... Lá vamos nós."));
        assertNull(verificador.divergencia(
            "We leave at 1600 hours tomorrow. That is all.", "Partimos às 16h00 amanhã. É tudo."));
        assertNull(verificador.divergencia(
            "Today, at 2100 hours, the Albion will set out...",
            "Hoje, às 21h00, o Albion partirá..."));
        assertNull(verificador.divergencia(
            "Passengers of the Colloid, departing for Hong Kong at 1620 hours,",
            "Passageiros do Colloid, partindo para Hong Kong às 16h20,"));
    }

    @Test
    @DisplayName("CASO DOENTE: a conversão de 12h para 24h passa a ser aceita")
    void conversaoDe12ParaVinteQuatroEhAceita() {
        assertNull(verificador.divergencia("At approximately 3:40 pm,", "Por volta das 15:40,"));
    }

    /** O CASO-CONTROLE. Sem ele a correção viraria licença para trocar número. */
    @Test
    @DisplayName("CASO SÃO: a cicatriz original continua recusada")
    void trocaDeIdentificadorContinuaRecusada() {
        assertNotNull(verificador.divergencia("04th Team!", "Equipe 08!"),
            "a troca que criou esta guarda voltou a passar");
        assertNotNull(verificador.divergencia(
                "Sir. It keeps repeating that they'll show us in 5000.",
                "Senhor. Continua repetindo que nos mostrarão em 5."),
            "5000 virando 5 e uma corrupcao real, nao localizacao de horario");
        assertNotNull(verificador.divergencia(
                "Combined Mechanized Battalion. 08th Mobile Suit Team.",
                "Batalhão Mecanizado Combinado. 8 Time de Mobile Suit."),
            "08th e a designacao oficial da unidade; perder o zero muda o nome");
    }

    /**
     * A marca textual é o que segura a regra. Sem {@code hours}, o mesmo 1500 é identificador
     * comum — altitude, frequência, designação — e trocá-lo continua sendo defeito.
     */
    @Test
    @DisplayName("CASO SÃO: sem a palavra 'hours', 1500 continua sendo identificador comum")
    void semAMarcaTextualNaoDesconta() {
        // "15 00" com ESPACO nao serve de controle: espaco entre digitos e separador de
        // milhar e a traducao volta a valer 1500 — nada sumiria, e a regra nova nem seria
        // alcancada. Foi assim que a primeira versao deste teste reprovou por defeito PROPRIO.
        // Com "15h00" os valores sao 15 e 00 de verdade, e o desconto so nao acontece porque
        // falta a palavra "hours" no original, que e exatamente o que se quer provar.
        assertNotNull(verificador.divergencia("Altitude 1500, holding.", "Altitude 15h00, mantendo."),
            "sem 'hours' no original a guarda nao pode descontar nada");
    }

    /**
     * 28/10/2026: a regra conferia DÍGITOS, não o instante. Recusava o horário brasileiro sem os
     * minutos e o de um dígito, e lia {@code 16.20 hours} como decimal — a fala do 0083 ficou em
     * inglês em 18/09 e 09/10.
     */
    @Test
    @DisplayName("CASO DOENTE (28/10): 15h, 8h00, 13h e 16.20 hours passam a ser aceitos")
    void horaSemMinutoUmDigitoEPonto() {
        assertNull(verificador.divergencia("We'll land at 1500 hours.", "Vamos pousar às 15h."));
        assertNull(verificador.divergencia("We'll land at 1500 hours.", "Vamos pousar às 15 horas."));
        assertNull(verificador.divergencia("Launch at 0800 hours.", "Lançamento às 8h00."));
        assertNull(verificador.divergencia("From 1:00PM today, the hangar is closed.",
            "A partir das 13h de hoje, o hangar fica fechado."));
        assertNull(verificador.divergencia(
            "Passengers of the Colloid, departing for Hong Kong at 16.20 hours,",
            "Passageiros do Colloid, partindo para Hong Kong às 16h20,"));
    }

    /** As mesmas formas, com o INSTANTE trocado: tem de continuar reprovando. */
    @Test
    @DisplayName("CASO SÃO (28/10): hora trocada e número fora da hora continuam reprovando")
    void horaTrocadaContinuaReprovando() {
        assertNotNull(verificador.divergencia("We'll land at 1500 hours.", "Vamos pousar às 16h."));
        assertNotNull(verificador.divergencia("Launch at 0800 hours.", "Lançamento às 18h00."));
        assertNotNull(verificador.divergencia("at 16.20 hours,", "às 16h02,"));
        assertNotNull(verificador.divergencia("The tank holds 16.20 liters.", "O tanque tem 16h20 litros."),
            "sem 'hours', 16.20 é decimal e nao pode ser absolvido como hora");
        assertNotNull(verificador.divergencia("Unit 5, move out at 3 pm.", "Unidade 17, saiam às 15h."),
            "o pm absolve so o numero colado nele; o 5 da unidade continua sob a guarda");
        assertNull(verificador.divergencia("Unit 5, move out at 3 pm.", "Unidade 5, saiam às 15h."),
            "CONTROLE: com o 5 preservado, a hora convertida passa");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda costuma dizer a hora militar sem {@code hours}, e a tradução certa era
     * recusada: a fala ia em inglês para a legenda.
     * <p>INVARIANTES DO DOMÍNIO: com {@code at}, vale toda hora que existe; com as outras preposições, só o
     * número que não pode ser ano. A tradução tem de trazer o mesmo instante em formato de hora.
     * <p>COMPORTAMENTO EM CASO DE FALHA: horário certo recusado reprova, com o par na mensagem.
     */
    @Test
    @DisplayName("CASO DOENTE (16/12): hora militar depois de preposição de tempo, sem 'hours'")
    void horaDepoisDePreposicaoEhAceita() {
        for (String[] par : new String[][] {
                {"Ah! Lieutenant! At 0130!", "Ah! Tenente! Às 01h30!"},
                {"The mission begins at 2200.", "A missão começa às 22h."},
                {"The mission begins at 2200.", "A missão inicia às 22h00."},
                {"We leave at 1945.", "Partimos às 19h45."},
                {"Be there at\\N2200.", "Esteja lá\\Nàs 22h."},
                {"At 2200? Yes, at 2200.", "Às 22h? Sim, às 22h."},
                {"Hold until 0600.", "Aguentem até as 6h."},
                {"Be back before 2200.", "Volte antes das 22h."},
                {"Be back before 2359.", "Volte antes das 23h59."},
                {"Be back by 2100.", "Volte até as 21h."}}) {
            assertNull(verificador.divergencia(par[0], par[1]), par[0] + " -> " + par[1]);
        }
        for (String preposicao : java.util.List.of("at", "by", "until", "till", "before", "after", "from", "since",
                "around")) {
            assertNull(verificador.divergencia("Hold " + preposicao + " 0900.", "Aguentem, 9 horas."), preposicao);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: {@code 1h30min} é hora escrita em português, e a guarda não a lia.
     * <p>INVARIANTES DO DOMÍNIO: vale para toda marca de hora do original; o instante continua conferido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: horário certo recusado, ou trocado aceito, reprova.
     */
    @Test
    @DisplayName("CASO DOENTE (16/12): a hora da tradução escrita com 'min'")
    void horaComMinutosPorExtensoEhLida() {
        assertNull(verificador.divergencia("At 0130!", "À 01h30min!"));
        assertNull(verificador.divergencia("At 0130!", "À 1h30min!"));
        assertNull(verificador.divergencia("At 0130!", "À 1h30 min!"));
        assertNull(verificador.divergencia("The raid is at 0130 hours.", "O ataque é à 1h30min."));
        assertNotNull(verificador.divergencia("At 0130!", "Às 3h10min!"));
        assertNotNull(verificador.divergencia("At 0130!", "À 1h30mina!"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: {@code since 1945} é ano. Aceitar "desde as 19h45" trocaria o sentido da fala.
     * <p>INVARIANTES DO DOMÍNIO: fora de {@code at}, número que pode ser ano (1000 a 2099) nunca é hora, nem
     * quando a tradução parece certa: na dúvida a fala fica pendente.
     * <p>COMPORTAMENTO EM CASO DE FALHA: ano aceito como hora reprova.
     */
    @Test
    @DisplayName("CASO SÃO (16/12): depois das outras preposições, número que pode ser ano não é hora")
    void anoNaoViraHora() {
        for (String[] par : new String[][] {
                {"We've been at war since 1945.", "Estamos em guerra desde as 19h45."},
                {"Nobody lived here before 2010.", "Ninguém morava aqui antes das 20h10."},
                {"It was built around 1830.", "Foi construído por volta das 18h30."},
                {"Finish it by 1800.", "Terminem até as 18h."},
                {"Finish it by 2059.", "Terminem até as 20h59."},
                {"After 1000, they vanished.", "Depois das 10h, sumiram."}}) {
            assertNotNull(verificador.divergencia(par[0], par[1]), par[0] + " -> " + par[1]);
        }
        assertNull(verificador.divergencia("We've been at war since 1945.", "Estamos em guerra desde 1945."),
            "CONTROLE: o ano preservado passa");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a preposição não pode virar licença para trocar número.
     * <p>INVARIANTES DO DOMÍNIO: recusa instante diferente, número sem preposição, hora que não existe,
     * tradução que não é hora e número que aparece também fora da hora.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número trocado aceito reprova.
     */
    @Test
    @DisplayName("CASO SÃO (16/12): outro instante, sem preposição ou sem formato de hora continua reprovando")
    void aPreposicaoNaoAbsolveNumeroTrocado() {
        for (String[] par : new String[][] {
                {"At 0130!", "Às 03h10!"},
                {"At 0130!", "Às 13h30!"},
                {"Universal Century 0001.", "Século Universal 0096."},
                {"Room 12 is over there.", "A sala 21 fica ali."},
                {"Unit 2200, move out.", "Unidade 2300, saiam."},
                {"Unit 2200, move out.", "Unidade, saiam às 22h."},
                {"That 2200 is ours.", "Aquele das 22h é nosso."},
                {"Altitude holding at 1500.", "Altitude mantida em 1600."},
                {"Hold at 1500m.", "Mantenha às 15h."},
                {"Meet at 2560.", "Encontro às 25h60."},
                {"Meet at 2275.", "Encontro às 22h75."},
                {"Meet at 2275.", "Encontro às 23h15."},
                {"Meet at 2430.", "Encontro à 0h30."},
                {"Fire at 2200 targets.", "Atirem em 22 alvos."},
                {"Meet at 22001.", "Encontro às 22h."},
                {"Meet at 2200.5.", "Encontro às 22h."},
                {"Unit 2200, leave at 2200.", "Unidade 2300, saia às 22h."}}) {
            assertNotNull(verificador.divergencia(par[0], par[1]), par[0] + " -> " + par[1]);
        }
        assertNull(verificador.divergencia("Universal Century 0001.", "Século Universal 0001."),
            "CONTROLE: o número preservado passa");
    }
}

package jwtc.android.chess.play;

import static org.junit.Assert.*;

import java.io.File;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public class GameCommandTest {
    @Test
    public void recognizesEveryLocalizedCommandWithDictationPunctuation() throws Exception {
        String[][] examples = {
            {"", "time"}, {"nl", "tijd"}, {"de", "Zeit"}, {"es", "tiempo"},
            {"fr", "temps"}, {"it", "tempo"}, {"pt", "tempo"}, {"ro", "timp"},
            {"ru", "время"}, {"tr", "süre"}, {"ar", "الوقت"}, {"fa", "زمان"},
            {"zh", "时间"}, {"zh-rTW", "時間"}
        };
        for (String[] example : examples) {
            String directory = "values" + (example[0].isEmpty() ? "" : "-" + example[0]);
            NodeList strings =
                    DocumentBuilderFactory.newInstance()
                            .newDocumentBuilder()
                            .parse(
                                    new File(
                                            "src/main/res/"
                                                    + directory
                                                    + "/game_command_strings.xml"))
                            .getElementsByTagName("string");
            String command = null;
            for (int i = 0; i < strings.getLength(); i++) {
                Element element = (Element) strings.item(i);
                if ("game_command_time".equals(element.getAttribute("name"))) {
                    command = element.getTextContent();
                }
            }
            assertNotNull(example[0], command);
            assertEquals(
                    example[0],
                    GameCommand.TIME,
                    GameCommand.parse("  " + example[1] + "。 ", command));
            assertNull(example[0], GameCommand.parse("e2e4", command));
        }
    }

    @Test
    public void requiresWholeCommandInTheSelectedVocabulary() {
        assertEquals(GameCommand.TIME, GameCommand.parse(" TIME! ", "time"));
        assertEquals(GameCommand.TIME, GameCommand.parse("ＴＩＭＥ", "time"));
        assertNull(GameCommand.parse("time e2e4", "time"));
        assertNull(GameCommand.parse("what is the time", "time"));
        assertNull(GameCommand.parse("tijd", "time"));
        assertNull(GameCommand.parse("", "time"));
    }
}

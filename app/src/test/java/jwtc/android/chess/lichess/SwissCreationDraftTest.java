package jwtc.android.chess.lichess;

import static org.junit.Assert.*;

import java.util.Map;
import org.junit.Test;

public class SwissCreationDraftTest {
    private static final long NOW = 1700000000000L;

    @Test
    public void defaultsCreateAnAppPlayableTournamentWithoutOptionalFields() {
        SwissCreationDraft draft = new SwissCreationDraft(NOW);
        assertFalse(draft.isEdited());
        assertTrue(draft.isValid(NOW));
        assertTrue(draft.startsAt > NOW);
        assertTrue(draft.startsAt <= NOW + 600000);
        Map<String, Object> fields = draft.fields(NOW);
        assertEquals(600, fields.get("clock.limit"));
        assertEquals(5, fields.get("clock.increment"));
        assertEquals(7, fields.get("nbRounds"));
        assertEquals("standard", fields.get("variant"));
        assertEquals(true, fields.get("rated"));
        assertEquals(-1, fields.get("roundInterval"));
        assertEquals(draft.startsAt, fields.get("startsAt"));
        assertFalse(fields.containsKey("name"));
        assertFalse(fields.containsKey("description"));
        assertFalse(fields.containsKey("password"));
    }

    @Test
    public void requiresTheRapidBoundaryAndDocumentedClockValues() {
        SwissCreationDraft draft = new SwissCreationDraft(NOW);
        draft.limit = 180;
        draft.increment = 7;
        assertFalse(draft.validClock());
        draft.increment = 8;
        assertTrue(draft.validClock());
        draft.limit = 480;
        draft.increment = 0;
        assertTrue(draft.validClock());
        draft.limit = 479;
        assertFalse(draft.validClock());
        draft.limit = 600;
        draft.increment = 121;
        assertFalse(draft.validClock());
        draft.increment = -1;
        assertFalse(draft.validClock());
        draft.increment = 120;
        assertTrue(draft.validClock());
    }

    @Test
    public void validatesRoundBoundsAndNamesWithoutRejectingAutomaticNames() {
        SwissCreationDraft draft = new SwissCreationDraft(NOW);
        for (String invalid : new String[] {"", "2", "101", "seven", "999999999999999"}) {
            draft.rounds = invalid;
            assertFalse(draft.validRounds());
        }
        for (String valid : new String[] {"3", "100", " 7 "}) {
            draft.rounds = valid;
            assertTrue(draft.validRounds());
        }
        draft.name = " ";
        assertTrue(draft.validName());
        draft.name = "A";
        assertFalse(draft.validName());
        draft.name = "AB";
        assertTrue(draft.validName());
        draft.name = "123456789012345678901234567890";
        assertTrue(draft.validName());
        draft.name += "1";
        assertFalse(draft.validName());
    }

    @Test
    public void preservesExplicitScheduleAndOptionalFields() {
        SwissCreationDraft draft = new SwissCreationDraft(NOW);
        draft.variant = "chess960";
        draft.rated = false;
        draft.startsAt = NOW + 86400000;
        draft.name = " Weekend Swiss ";
        draft.description = " First line\nSecond line ";
        draft.password = " a&b=+ secret ";
        assertTrue(draft.isEdited());
        Map<String, Object> fields = draft.fields(NOW + 100000);
        assertEquals("chess960", fields.get("variant"));
        assertEquals(false, fields.get("rated"));
        assertEquals(NOW + 86400000, fields.get("startsAt"));
        assertEquals("Weekend Swiss", fields.get("name"));
        assertEquals("First line\nSecond line", fields.get("description"));
        assertEquals("a&b=+ secret", fields.get("password"));
        assertFalse(draft.isValid(draft.startsAt));
        assertFalse(draft.isValid(draft.startsAt + 1));
    }

    @Test
    public void clearingAndRestoringAFieldUpdatesTheDiscardDecision() {
        SwissCreationDraft draft = new SwissCreationDraft(NOW);
        draft.rounds = "";
        assertTrue(draft.isEdited());
        draft.rounds = "7";
        assertFalse(draft.isEdited());
        draft.startsAt += 60000;
        assertTrue(draft.isEdited());
    }

    @Test(expected = IllegalStateException.class)
    public void cannotSubmitAnExpiredDraft() {
        SwissCreationDraft draft = new SwissCreationDraft(NOW);
        draft.fields(draft.startsAt);
    }

    @Test
    public void creationRejectsUnsupportedVariants() {
        SwissCreationDraft draft = new SwissCreationDraft(NOW);
        draft.variant = "atomic";
        assertFalse(draft.isValid(NOW));
        draft.variant = "kingOfTheHill";
        assertFalse(draft.isValid(NOW));
    }
}

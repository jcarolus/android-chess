package jwtc.android.chess.lichess;

import static org.junit.Assert.*;

import java.util.HashMap;
import java.util.Map;
import okhttp3.FormBody;
import okhttp3.Request;
import org.junit.Test;

public class SwissCreationRequestTest {
    @Test
    public void encodesSwissCreationAsAnAuthenticatedFormWithoutCorruptingText() {
        SwissCreationDraft draft = new SwissCreationDraft(1700000000000L);
        draft.name = "Club & Friends";
        draft.description = "Line one\nLine two + café";
        draft.password = "a&b=+ secret";
        Map<String, Object> fields = draft.fields(1700000000000L);
        Request request =
                LichessWriteRequestFactory.swissCreate(
                        "https://lichess.org", "test-token", "club-team", fields);
        assertEquals("https://lichess.org/api/swiss/new/club-team", request.url().toString());
        assertEquals("POST", request.method());
        assertEquals("Bearer test-token", request.header("Authorization"));
        FormBody body = (FormBody) request.body();
        assertEquals("application/x-www-form-urlencoded", body.contentType().toString());
        Map<String, String> decoded = new HashMap<>();
        for (int i = 0; i < body.size(); i++) {
            decoded.put(body.name(i), body.value(i));
        }
        assertEquals(fields.size(), decoded.size());
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            assertEquals(String.valueOf(entry.getValue()), decoded.get(entry.getKey()));
        }
        assertFalse(decoded.containsKey("teamId"));
    }
}

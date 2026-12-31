package jwtc.android.chess.services;

import static org.junit.Assert.*;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class SpeechQueueTest {
    @Test
    public void samplesOnlyAfterAllSpeechFinishesAndOnlyOnce() {
        SpeechQueue queue = new SpeechQueue();
        AtomicInteger clock = new AtomicInteger(180);
        queue.start("move", false);
        queue.start("description", false);
        queue.request(() -> Integer.toString(clock.get()));
        assertNull(queue.takeWhenIdle());
        queue.finish("move");
        assertNull(queue.takeWhenIdle());
        clock.set(175);
        queue.finish("description");
        assertEquals("175", queue.takeWhenIdle().get());
        assertNull(queue.takeWhenIdle());
    }

    @Test
    public void coalescesRepeatedRequestsAndWaitsForReplacementSpeech() {
        SpeechQueue queue = new SpeechQueue();
        queue.start("old", false);
        queue.request(() -> "first");
        queue.request(() -> "latest");
        queue.start("replacement", true);
        queue.finish("old");
        assertNull(queue.takeWhenIdle());
        queue.finish("replacement");
        assertEquals("latest", queue.takeWhenIdle().get());
        assertNull(queue.takeWhenIdle());
    }

    @Test
    public void newSpeechBeforeDrainDelaysReading() {
        SpeechQueue queue = new SpeechQueue();
        queue.start("first", false);
        queue.request(() -> "time");
        queue.finish("first");
        queue.start("second", false);
        assertNull(queue.takeWhenIdle());
        queue.finish("second");
        assertEquals("time", queue.takeWhenIdle().get());
    }

    @Test
    public void idleWaitsForEveryQueuedUtteranceAndHandlesFlushing() {
        SpeechQueue queue = new SpeechQueue();
        assertTrue(queue.isIdle());
        queue.start("move", false);
        queue.start("outcome", false);
        queue.finish("move");
        assertFalse(queue.isIdle());
        queue.start("replacement", true);
        queue.finish("outcome");
        assertFalse(queue.isIdle());
        queue.finish("replacement");
        assertTrue(queue.isIdle());
        queue.start("cancelled", false);
        queue.clear();
        assertTrue(queue.isIdle());
    }

    @Test
    public void cancellationAndShutdownDiscardRequests() {
        SpeechQueue queue = new SpeechQueue();
        queue.request(() -> "cancelled");
        queue.cancelRequest();
        assertNull(queue.takeWhenIdle());
        queue.start("speech", false);
        queue.request(() -> "old game");
        queue.clear();
        queue.finish("speech");
        assertNull(queue.takeWhenIdle());
        queue.request(() -> "new game");
        assertEquals("new game", queue.takeWhenIdle().get());
    }
}

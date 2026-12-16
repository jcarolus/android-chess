package jwtc.android.chess.practice;

/** A rush uses a monotonic deadline, including time spent outside the screen. */
public final class PracticeRush {
    public static final long DURATION_MILLIS = 5 * 60 * 1000;
    public static final int MAX_MISTAKES = 3;

    public enum Finish {
        TIME,
        MISTAKES,
        COLLECTION
    }

    private long deadline;
    private int solved;
    private int mistakes;
    private Finish finish;

    public PracticeRush() {}

    public PracticeRush(long deadline, int solved, int mistakes, Finish finish) {
        this.deadline = deadline;
        this.solved = solved;
        this.mistakes = mistakes;
        this.finish = finish;
    }

    public void start(long now) {
        if (deadline == 0 && finish == null) {
            deadline = now + DURATION_MILLIS;
        }
    }

    public boolean expire(long now) {
        if (finish == null && deadline != 0 && now >= deadline) {
            finish = Finish.TIME;
        }
        return finish != null;
    }

    public void solved(long now) {
        if (!expire(now) && deadline != 0) {
            solved++;
        }
    }

    public void mistake(long now) {
        if (!expire(now) && deadline != 0 && ++mistakes >= MAX_MISTAKES) {
            finish = Finish.MISTAKES;
        }
    }

    public void collectionCompleted(long now) {
        if (!expire(now)) {
            finish = Finish.COLLECTION;
        }
    }

    public long remaining(long now) {
        return deadline == 0 ? DURATION_MILLIS : Math.max(0, deadline - now);
    }

    public long deadline() {
        return deadline;
    }

    public int solved() {
        return solved;
    }

    public int mistakes() {
        return mistakes;
    }

    public Finish finish() {
        return finish;
    }
}

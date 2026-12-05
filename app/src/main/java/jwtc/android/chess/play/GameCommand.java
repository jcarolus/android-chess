package jwtc.android.chess.play;

/** Non-move requests accepted by text and dictation input. */
enum GameCommand {
    TIME;

    static GameCommand parse(String text, String timeCommand) {
        return DictatedMove.normalize(text).equals(DictatedMove.normalize(timeCommand))
                ? TIME
                : null;
    }
}

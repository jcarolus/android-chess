package jwtc.android.chess.tools;

import android.content.ContentResolver;
import android.content.ContentValues;
import jwtc.android.chess.engine.RustBoardNative;
import jwtc.android.chess.puzzle.MyPuzzleProvider;
import jwtc.android.chess.services.GameApi;
import jwtc.chess.PGNColumns;

/** Stores only legal PGNs whose starting position has forced mate in exactly two moves. */
public class PuzzleImportHandler implements ImportHandler {
    private final GameApi gameApi;
    private final ContentResolver contentResolver;

    public PuzzleImportHandler(GameApi gameApi, ContentResolver contentResolver) {
        this.gameApi = gameApi;
        this.contentResolver = contentResolver;
    }

    @Override
    public Result handle(ImportItem item) {
        if (!gameApi.loadPGN(item.pgn)) {
            return Result.FAILED;
        }
        gameApi.jumpToBoardNum(0);
        try {
            if (!RustBoardNative.isMateInTwo(gameApi.variant().ordinal(), gameApi.getFEN())) {
                return Result.FAILED;
            }
        } catch (IllegalArgumentException error) {
            return Result.FAILED;
        }
        ContentValues values = new ContentValues();
        values.put(PGNColumns.PGN, gameApi.exportFullPGN());
        return contentResolver.insert(MyPuzzleProvider.CONTENT_URI_PUZZLES, values) == null
                ? Result.DUPLICATE
                : Result.INSERTED;
    }
}

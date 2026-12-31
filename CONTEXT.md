# Chess for Android

A free, open-source chess app (no ads). It plays chess locally against an engine, online against humans on Lichess and FICS, and offers puzzles, practice, analysis and a local game database. This file is the project's domain glossary: use these terms in code, issues and docs.

## Language

### Games

**Game**:
A move sequence (with optional variations) from a Starting Position, plus PGN tags and a result, whatever its source: local play, Online Game, import or Game Database. Puzzles, practice and analysis are Modes that operate on a Game, not kinds of Game.
_Avoid_: match (FICS term only), session

**Position**:
Any board state during a Game, identified by a FEN.

**Starting Position**:
The Position a Game begins from: the standard setup, a Chess 960 arrangement or a custom Setup.

**Variant**:
The rule set a Game is played under: Standard, Chess 960, Duck chess or King of the Hill. Duck chess is supported only by the Local Engine (not OEX Engines, not Lichess). King of the Hill is supported in Play (against the Local Engine or another person on the same device) and in Hotspot Games; it supports PGN persistence and Analysis with the Local Engine, but not Setup. A legal king move onto d4, e4, d5 or e5 wins, after checking the existing 50-move and repetition draw rules. Insufficient material does not draw this Variant.
`jwtc.chess.Variant` in code: it owns the PGN `Variant` tag and answers which features a Variant supports (OEX Engines, Lichess, text move entry, opening book). The opening book applies to Standard only. Decisions that depend on the Mode or Engine stay with their owners and ask the Variant.
_Avoid_: Chess960 (spell it "Chess 960"), except as the PGN tag value `Chess960`, which matches Lichess

**PGN**:
The only interchange format. A saved Game *is* its PGN, including tags and variations.

**ECO Opening**:
A named opening line classified by ECO code, shown by the opening explorer. User-facing label: "Opening".

### Modes

**Mode**:
What the user is doing with a Game: Play, Analyze, Mate-in-Two Puzzle, Practice, Setup, Online play.
_Avoid_: using "Mode" for engine behaviour (see Search Purpose)

**Move intake**:
The rules a Mode applies to decide whether the user's move is played, queued, needs a choice or confirmation, or is rejected. Every input (board, castle choice, text, dictation, premove) goes through it.
_Avoid_: requestMove (the name of one input path, not the concept)

**Move resolver**:
Turns a move written as text into one of the Position's legal moves: a PGN SAN token (import, replay, Lichess), SAN the user typed or dictated, or typed coordinates. Text that matches no legal move, or more than one, resolves to nothing. `jwtc.chess.MoveResolver` in code. What it resolves is then offered to the Move intake.

**Setup**:
The Mode where the user builds a Starting Position by hand.

**Analysis**:
The Mode where an Engine evaluates each move of a Game and shows Move Classifications.

**Mate-in-Two Puzzle**:
A position from the bundled local "Mate in two" collection with a fixed solution, shown in `PuzzleActivity`. Local database only.

**Practice Position**:
A position from the local database where any move sequence that leads to mate counts as solved, shown in `PracticeActivity`.

**Mate Collection**:
One of the two local collections, Mate-in-Two Puzzles or Practice Positions, together with its saved position and solving rule. A reply counts as correct when the Engine scores it as mate within the ply budget; Mate-in-Two Puzzle imports verify that the Starting Position has a forced mate in exactly two moves, excluding mate in one, independently of the recorded solution. Invalid entries are skipped and counted. Practice Position imports validate that the recorded Game ends in checkmate. Only the Practice Positions collection keeps a score (played and solved).
_Avoid_: bare "puzzle collection"

**Lichess Puzzle**:
A puzzle fetched from the Lichess API, separate from Mate-in-Two Puzzles and Practice Positions. Can be **Rated** or unrated.
_Avoid_: bare "puzzle" without saying which kind

### Engines

**Engine**:
A move-search implementation behind `EngineApi`: the **Local Engine** (bundled, native) or an **OEX Engine** (third-party, via the Open Exchange Protocol).

**Engine session**:
What a Mode holds to use Engines: it picks the Engine for that Mode (Play follows the user's choice and Variant, Analysis needs an Engine that supports it, Mate-in-Two Puzzles and Practice Positions always use the Local Engine), owns its lifecycle and listener registration, and takes the search limit per request. Not a Lichess Session.
_Avoid_: bare "session"

**Analysis history**:
Analysis requests preserve the Starting Position and the selected move path, including repetitions. OEX receives the Starting Position plus moves. Cached analysis is keyed by the full path, because equal FENs can have different repetition histories. The built-in Engine is available in Analysis settings and is the fallback when no OEX Engine is installed: the Rust Engine, for Standard, Chess 960 and Duck games alike, replaying the Starting Position plus full move history on a private worker for both current and recorded positions.

**Search Purpose**:
Why an Engine is searching: PLAY (choose a move to play) or ANALYSIS (evaluate a position). `EngineApi.SearchPurpose` in code.
_Avoid_: Mode

**Evaluation**:
An Engine's score for a Position, either centipawns or mate-in-N, always from White's perspective.

**Move Classification**:
The label (Best, Excellent, Okay, Inaccuracy, Mistake, Blunder, Forced) given to a played move by comparing the Evaluation before and after it. `MoveClassifier.Feedback` is the enum name, not the domain term.
_Avoid_: feedback

### Playing against others

**Online Game**:
A Game played against a remote human through a Server.
_Avoid_: live game

**Server**:
Lichess or FICS.

**Hotspot Game**:
A Game played between two devices directly over a local network, with no Server. Not an Online Game.

**Time Control**:
The base time plus increment agreed for a Game, e.g. 5+3. Same term on Lichess and FICS.

**Correspondence Game**:
A Lichess Online Game with a days-per-move Time Control, played over a long period rather than in one sitting. Lichess only.

**Clock**:
The running countdown for each side. On Online Games the Server is authoritative and the local Clock only mirrors it between updates; on local Games `LocalClockApi` is authoritative.

### Lichess

**Lichess Account**:
The user's logged-in identity, proven by an OAuth2 (PKCE) token. The token may be absent. Initial login, token restoration that requires sign-in, and additional broadcast permission all use the same Lichess login screen and redirect explanation; OAuth opens only when the user chooses Login.

**Rated**:
A flag saying whether an outcome counts toward the Lichess Account's rating. For Lichess Puzzles, rated requests send the token and unrated requests send none. Also applies to Challenges and Seeks.

**Broadcast**:
An official Lichess relay of an external chess event, organized into rounds and Games. **Watch games** in the Lichess lobby browses live, upcoming and recent Broadcasts. Its search finds Broadcasts by event name or featured player; a result's status follows the event's dates, because its round may not be the current one, and opening it lists games of matching players first. Swiss Games are browsed from running or finished tournaments in the Swiss section, with ongoing games first and completed games most recent first. Selecting a player filters their Games and opens their ongoing Game when present. Watching owns a separate read-only board and stream, follows new moves only at the end of the move line, and preserves earlier Positions during review. Broadcasts offer optional Engine evaluation using Analysis settings. The Swiss watcher never runs an Engine; its Open in Analysis action becomes available only after Source completion is Finished.

**Source completion**:
Whether the source of a watched Game reports it as Unknown, Ongoing or Finished. It is captured when the Game is received or loaded and is independent of the editable PGN Result. Only Finished watched Games may be saved or shared as full Games, including through Analysis. Exporting the Game Database is not restricted, because it only copies Games that are already stored. Finished Swiss snapshots may be analyzed outside the watcher; ongoing Swiss snapshots stay engine-free regardless of account. `WatchAccess` owns the shared source/completion policy. Older snapshot metadata is normalized at PGN loading, before local edits.

**Rating**:
A player's Lichess rating; the app has no local player ratings. Unrelated to the `rating` of a saved Game in the Game Database, which is the user's own mark for how good that Game is.

**Challenge**, **Seek**, **Swiss**:
Lichess terms for a request to a specific player, a lobby request, and a Swiss tournament. FICS uses different words.

**Lichess Session**:
The connection of one screen to `LichessService`, which owns the single `LichessApi`. Not a user-visible concept.
_Avoid_: session alone

### Storage

**Game Database**:
The on-device store of saved Games, searchable and exportable as PGN. It shares the SQLite database with the puzzle and practice collections but uses a separate namespace and never shows them.

**Import**:
Loading Games from a PGN file into the Game Database.

### Presentation

**Board Theme**:
The combination of color scheme and piece set.

## Principles

- **Accessibility is first-class.** Any new Mode must work with TalkBack and speak its moves.
- **E-ink and Chromecast** are alternative presentations of the same board, not separate features.
- **Child-Safety Filter.** FICS chat lines are filtered out of the response input, so the end user never sees them. No feature may surface FICS chat.

## Flagged ambiguities

- "puzzle" is used for three different things: Mate-in-Two Puzzle, Practice Position and Lichess Puzzle. Always say which.
- "Mode" meant both user activity and engine search purpose in code. Mode is now the user-facing term only.
- "game" also names a Lichess `Game` model and `LichessGameActivity`; these are Online Game representations, not a separate concept.

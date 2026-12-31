# Rust Local Engine

The `core` crate owns Standard, Chess 960, Duck and King of the Hill positions, coordinate move history, legal move
validation/application, game state, static evaluation and search. It has no JNI,
Android, C++ or external crate dependency. `SearchRequest::new` validates and
replays a Starting Position and complete history before search. Requests are
immutable and never borrow a live board. Duck history, best moves and PVs use
complete turns such as `e2e4@d5` and `a7a8q@d5`; terminal piece moves need no
placement. The core exposes no placement-only search. A legal unfinished trailing
piece move is omitted during request preparation, retaining the preceding complete
position in `SearchRequest::position`; unfinished moves earlier in history fail.

Chess 960 FEN accepts both `KQkq` (the outermost rook on each side of the king)
and explicit rook files `A`–`H`/`a`–`h`. Output uses rook files so a promoted
or relocated rook cannot change which rook owns a castling right on reload.
Java infers Chess 960 from explicit file rights, including orthodox piece layouts,
and PGN exports retain the Variant tag after castling rights are gone.

`bridge` exposes an owned search handle and a small C ABI. The separate
`jni/rust-chess-jni.cpp` adapter packages that static Rust library as
`librust-chess-jni.so`. `EngineSession.forRustTesting` is a separate internal Java integration entry
used only by device tests. Rust is the built-in Local Engine for every Mode and
Variant: Play (`EnginePolicy.forPlay`), Analysis (`EnginePolicy.forAnalysis`) and
Mate-in-Two Puzzles and Practice Positions (`EngineSession.forPuzzles`, quiescence
off). OEX Engines are used only when selected and available, and never for Duck or
King of the Hill.

PGN loading retains a native position in a scoped `RustBoard.Replay`, avoiding history replay
on each forward move. Undo or a board reset releases it; the next forward move reconstructs
the position from the Java snapshots and reversible history. Closing the scope releases the
handle on success or failure. Other board operations use the stateless snapshot API.
Legal piece moves and their SAN share one legal-move list, including Duck piece moves without
expanding every possible placement.

King of the Hill is exposed in Play, with the built-in Engine or two humans on one
device, in Hotspot Games and in Analysis with the built-in Engine. PGN uses
`[Variant "King of the Hill"]`; Setup is unavailable.
A legal king move to d4, e4, d5 or e5 wins after the fifty-move and repetition draw
checks. Insufficient material is not a draw. Search bypasses the opening book and
uses a phase-independent 40-centipawn bonus per king step towards the nearest hill
square, with a 10-centipawn penalty per attacked adjacent square instead of the
standard castling/pawn-shelter terms and lone-king mating heuristic.
Interactive pending placement gates all EngineSession search entry points and
RustLocalEngine itself. Snapshots include piece and duck history. Results are
checked against the live position captured at dispatch, even when analyzing a
different recorded position.

Core scores are searched-side centipawns, with +/-100000 indicating mate without a
mate distance. Inside the search a mate score does count the plies to the mating
move, so the winning side prefers the shorter mate and the losing side the longer
defense; the transposition table stores that distance from the entry's own node.
The length of the principal variation gives the distance to callers. A timed search
stops early on a win once no shorter one can exist. Fifty-move and repetition draws
are scored at every node, quiescence included. The C ABI converts scores to White's
perspective. Java adapts analysis callbacks back to the existing side-to-move
listener contract; the Analysis view performs its usual White-perspective
conversion. Fixed-depth limits are 1–15; quiescence has the native five-ply
limit. Timed searches retain only a completed iteration. Stop interrupts the
owned worker; abort also invalidates Java result delivery. A native failure or
invalid request reports an error.

`search_with_progress` emits a typed progress event after each completed depth
and exactly one final event, including terminal and interrupted searches. Events
carry search identity, evaluation availability, completed depth, evaluation count,
principal variation and monotonic elapsed microseconds. The C ABI calls JNI
synchronously on the search worker for progress and returns the final result;
Java posts both to the main thread in order, without polling JNI. N/s and display
text are calculated in Java, never in the core. Evaluation counts include
one initial root count, each quiescence evaluation and terminal alpha-beta leaf.
Duck uses a separate alpha-beta search. Depth counts full turns and quiescence
is unused. Search orders legal placements by king safety, capture and recapture
blockers, king escapes, and the replies they prevent. It learns placement
history from cutoffs and can reuse a legal complete turn from the same piece
position with a different duck square. Narrow child searches can skip late quiet
placements and reuse an already searched opponent reply. Legal turn generation
exposes every valid empty placement square. The JNI result buffers accommodate
promotion-plus-placement coordinates and the longest line: fifteen full turns and a
king capture in Duck, twenty plies in the other variants.

The principal variation tracks the selected line separately from the per-ply
best-move ordering heuristic, without changing move ordering or tie-breaking.
It includes searched main-line plies. A quiescence continuation is included only
when it ends in mate, so that a line with a mate score always reaches the mate.

Stop retains the last completed depth (no move if interrupted before completion).
Abort invalidates the search identity before stopping. A worker destroys its
native handle under the same lock used by cancellation, only after native search
returns. The engine remains busy through main-thread final delivery; completion
callbacks run afterward, when a replacement can safely start. Queued progress and
results check identity and destruction, and Play checks the captured Game position
again before each move listener. Closing EngineSession removes its listener and
invalidates delivery immediately; native teardown finishes on the worker.
FEN fullmove counters are rebased to 1 at the Starting
Position, and the early-queen heuristic counts plies from that position.

## Opening database

`Position::hash_key` is a Zobrist key of pieces, side to move, castling rights and an
en-passant square a pawn stands ready to capture; the duck square is left out. Board
results carry it to Java, where `app/src/main/assets/hashmap.bin` maps it to opening
names. Rebuild that file from the lichess-org/chess-openings list converted to JSON
whenever the key changes:

```sh
cargo run --release --manifest-path native/rust/Cargo.toml -p chess-core --example eco_hashmap -- eco_moves.json app/src/main/assets/hashmap.bin
```

## Build

Install Rust (tested with 1.99.1), Cargo, and the four Android targets:

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
./gradlew :app:assembleFossDebug
```

Gradle invokes `scripts/build-rust-android.sh` using the configured Android NDK.
Cargo must be on PATH, or set `CARGO` to its executable. The build script supports
macOS and Linux and packages all four Android ABIs. Dependencies are entirely
local; `Cargo.lock` is checked in and builds use `--locked`.

## Validation

```sh
scripts/test-rust-engine.sh
./gradlew :app:testFossDebugUnitTest :app:assembleFossDebugAndroidTest
adb install -r app/build/outputs/apk/foss/debug/app-foss-debug.apk
adb install -r app/build/outputs/apk/androidTest/foss/debug/app-foss-debug-androidTest.apk
adb shell am instrument -w jwtc.android.chess.test/jwtc.android.chess.engine.RustEngineInstrumentation
```

The host runner executes the Rust workspace tests, including board queries, variant
rules, evaluation, search, perft and invalid-input validation. Device tests use
the real JNI, EngineSession and GameApi without an Activity or test doubles,
covering progress, stop ordering, abort/restart, pre-depth interruption, stale
navigation, queued results on teardown, terminal positions and errors.

## Known Duck repetition limitation

Repetition does not compare the duck square. Different Duck placements can
therefore count as the same position; the Rust repetition regression records
that behavior.

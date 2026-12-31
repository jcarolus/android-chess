# Chess for Android

A free, open-source chess app — no ads, just chess.

## Features

- Standard chess, Chess 960, Duck chess
- Play online on [Lichess](https://lichess.org) and [FICS](https://freechess.org)
- Lichess puzzles. Mate in two collection
- Cast the board to your Chromecast device
- ECO opening explorer
- Local game database with search
- Screen reader support via TalkBack
- Type or dictate moves in Play, Hotspot Board, Lichess games, and Lichess puzzles
- Manual board setup mode
- Supports the **Open Exchange Protocol (OEX)**, letting you plug in third-party chess engines


## Dictating moves

Enable text move entry in Accessibility preferences. Tap the move field, then
tap the keyboard microphone and say the starting square followed by the
destination square, such as “e two e four”.

If the keyboard mishears a file letter, say its NATO spelling-alphabet word.
For example, say “Echo two Echo four” in English or “Echo twee Echo vier” in
Dutch to enter `e2 e4`. Use the number words for your keyboard’s dictation
language.

| File | A | B | C | D | E | F | G | H |
|---|---|---|---|---|---|---|---|---|
| Say | Alfa | Bravo | Charlie | Delta | Echo | Foxtrot | Golf | Hotel |

## Developer website

[https://jwtc.nl(https://jwtc.nl)

## Demo

[https://youtu.be/oFvqyaLGvq0](https://youtu.be/oFvqyaLGvq0)


## Install

| Store | Link |
|---|---|
| F-Droid | [https://f-droid.org/packages/jwtc.android.chess/](https://f-droid.org/packages/jwtc.android.chess/) |
| Google Play | [https://play.google.com/store/apps/details?id=jwtc.android.chess](https://play.google.com/store/apps/details?id=jwtc.android.chess) |


## Roadmap

- Address open items in the [feature request list](../../issues)
- Improve translation coverage and consistency
- Better screen reader interaction
- **Contributions welcome** — feel free to open a PR or issue


## Support

If you enjoy the app, consider buying me a coffee!

[https://paypal.me/jcaroluschess](https://paypal.me/jcaroluschess)


## Cast receiver development

The ordinary `playStoreDebug` and `playStoreRelease` variants use production receiver
`05EB93C6`. Select `playStoreCastDevelopment` only while working on Cast features; it
uses receiver `36692F77`, configured for `https://development.jwtc.nl/cast/`.
The start screen displays a **CAST DEVELOPMENT · 36692F77** banner, and the version
name ends with `-cast-development`.

```sh
# Work on the development receiver.
./gradlew installPlayStoreCastDevelopment

# Return to the production receiver for everyday development.
./gradlew installPlayStoreDebug
```

In Android Studio, choose the same variants in **Build Variants**. There is no runtime
switch or persistent preference to reset. Both debug variants use the existing package
name and debug signing key, so installing one replaces the other and retains app data.
FOSS builds do not include Cast and have no `castDevelopment` variant.

The sender transmits a complete JSON display snapshot every time its serialized content
changes: `FEN`, `pieceSet`, `colorScheme`, `lastMove` (`from`, `to`, `text`, or null), and `gameState`
(`status`, with `winner` or `side` when required). It captures the Position actually
rendered on Android, including history navigation and previews. Move text comes from
that Position's notation. A new game clears the last move; resignation, clock results,
and piece-set changes are sent even when FEN is unchanged. All 14 receiver piece sets
follow Android's selection; unknown set values fall back to Merida.
`colorScheme` includes the resolved light, dark, and last-move highlight colors, so
custom, desaturated, and e-ink palettes match without duplicating presets in the receiver.
Colors use CSS hex notation with alpha last. Changes in Board preferences are published
without requiring another move or rebuilding the board.
The existing production receiver already accepts JSON with `FEN` and `pieceSet` and
ignores the extra fields; the development receiver also renders the move and state badges.

Release builds check the final merged receiver configuration before building and fail
unless it uses `05EB93C6`. To run these guards without creating a signed release:

```sh
./gradlew :app:verifyPlayStoreReleaseCastReceiver :app:verifyFossReleaseCastReceiver
```

## Linting and formatting

Run from the repository root:

```sh
./scripts/lint.sh
./scripts/format.sh
```

`lint.sh` checks without editing sources and runs every check even if another fails:

- Android Lint defaults for FOSS and Play Store debug variants (errors fail; warnings are reported).
- Java formatting using google-java-format's AOSP style: four-space block indentation and opening braces on the same line.
- Checkstyle's `NeedBraces` rule for Java `if`, `else`, `for`, `while`, and `do` bodies, including single statements.
- Rust formatting using rustfmt defaults, plus default Clippy rules for the entire workspace including test targets. Clippy warnings are not promoted to errors.

All Java sources under `app/src`, including FICS, flavors, and tests, are checked.
Formatting and brace violations fail the command. Android reports are in
`app/build/reports/`; brace reports are in `build/reports/checkstyle/`.

`format.sh` rewrites Java and Rust formatting. It does not insert missing Java
braces; fix those reported by `checkJavaBraces` manually. Existing violations
are reported without a baseline or exclusions.

Use the same JDK and Android SDK required to build the app, plus Rust with
`rustup component add rustfmt clippy`. Initial runs need network access to
download Gradle tooling. Both scripts support `CARGO=/path/to/cargo`.

## License

MIT — see [License.md](License.md) for details.
